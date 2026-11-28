package geiler.addons.client.cosmetics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-player physics for Pizza on a Stick: the slice is a damped pendulum hanging from the rod tip, driven by how
 * the tip really moves in the world (walking, stopping, turning, jumping); it also twists on its string, and the
 * rod flexes up and down and sideways. Fed once per frame from the player model pose hook; the rig reads [pose].
 * Unknown ids (menu cards, previews) get [Pose.idle], a scripted swing. Render thread only.
 */
object PizzaRodMotion {
    /**
     * @param swingFore slice swing toward the front (rad), [swingSide] toward the player's left (rad)
     * @param twist slice turn on the string (rad), [bend] rod tip pushed down (rad), [bendSide] rod tip to the left
     * @param headPitch the model head's xRot this frame (rad), undone so the string hangs straight down
     * @param flail integrated arm-flail phase (rad), [moving] and [air] smoothed 0..1
     */
    @JvmRecord
    data class Pose(
        val swingFore: Float,
        val swingSide: Float,
        val twist: Float,
        val bend: Float,
        val bendSide: Float,
        val headPitch: Float,
        val flail: Float,
        val moving: Float,
        val air: Float,
    ) {
        companion object {
            /** No swing, no bend, the head pitched by [headPitch]. */
            @JvmStatic
            fun still(headPitch: Float): Pose = Pose(0f, 0f, 0f, 0f, 0f, headPitch, 0f, 0f, 0f)

            /** Scripted idle swing for pictures: a lazy figure-eight, a slow twist and a small rod bob. */
            @JvmStatic
            fun idle(seconds: Float, speed: Float): Pose {
                val t = seconds * speed
                return Pose(
                    0.16f * sin(t * 1.15f) * speed.coerceAtMost(1f), 0.11f * sin(t * 0.8f + 1.1f) * speed.coerceAtMost(1f),
                    0.45f * sin(t * 0.55f + 0.4f), 0.04f * sin(t * 2.3f), 0.03f * sin(t * 0.8f + 2.6f), 0f,
                    t * 2.6f * TAU, 0f, 0f,
                )
            }
        }
    }

    private class State(var seconds: Float, var x: Double, var y: Double, var z: Double, var yaw: Float) {
        var vx = 0.0
        var vy = 0.0
        var vz = 0.0
        var ax = 0.0
        var ay = 0.0
        var az = 0.0
        var fore = 0f
        var foreV = 0f
        var side = 0f
        var sideV = 0f
        var twist = 0f
        var twistV = 0f
        var bend = 0f
        var bendV = 0f
        var bendSide = 0f
        var bendSideV = 0f
        var yawRate = 0f
        var flail = 0f
        var moving = 0f
        var air = 0f
        var headPitch = 0f
        var pose: Pose = Pose.still(0f)
    }

    private val states = HashMap<Int, State>()
    private var lastPrune = 0f

    private const val TAU = (2.0 * PI).toFloat()
    private const val DEG = (PI / 180.0).toFloat()
    private const val SUBSTEP = 1f / 120f
    /** Rod tip ahead of the eyes, in blocks; its world motion drives the pendulum. */
    private const val TIP_FORWARD = 1.05
    /** Cartoon swing: real pivot acceleration would throw the slice horizontal on every stop; this keeps it lively but hanging. */
    private const val DRIVE = 0.45f
    private const val PENDULUM_LENGTH = 0.95f
    private const val SWING_OMEGA = 6.2f
    private const val SWING_ZETA = 0.09f
    private const val TWIST_OMEGA = 3.2f
    private const val TWIST_ZETA = 0.16f
    private const val ROD_OMEGA = 15f
    private const val ROD_ZETA = 0.14f

    @JvmStatic
    fun pose(id: Int): Pose? = states[id]?.pose

    @JvmStatic
    fun size(): Int = states.size

    @JvmStatic
    fun forget(id: Int) {
        states.remove(id)
    }

    /** The head pitch the pose hook ended up with; the rig undoes it so the string hangs plumb. */
    @JvmStatic
    fun setHeadPitch(id: Int, pitch: Float) {
        val s = states[id] ?: return
        s.headPitch = pitch
        s.pose = s.pose.copy(headPitch = pitch)
    }

    /**
     * One step per frame; repeated calls with the same [seconds] (the skin and armor models of one player) are
     * ignored. [headYaw] is the world head yaw in degrees, [rawMoving] the walk animation speed, [airborne] off ground.
     */
    @JvmStatic
    fun update(id: Int, seconds: Float, x: Double, y: Double, z: Double, headYaw: Float, rawMoving: Float, airborne: Boolean) {
        val yawRad = headYaw * DEG
        val tipX = x - sin(yawRad) * TIP_FORWARD
        val tipZ = z + cos(yawRad) * TIP_FORWARD
        val s = states.getOrPut(id) { State(seconds, tipX, y, tipZ, headYaw) }
        var dt = seconds - s.seconds
        val jump = (tipX - s.x) * (tipX - s.x) + (y - s.y) * (y - s.y) + (tipZ - s.z) * (tipZ - s.z)
        if (dt < 0f || dt > 1f || jump > 16.0) {
            // Clock reset, long pause or teleport: start calm where the player is now.
            val keep = s.flail
            val fresh = State(seconds, tipX, y, tipZ, headYaw)
            fresh.flail = keep
            fresh.headPitch = s.headPitch
            fresh.pose = Pose.still(s.headPitch).copy(flail = keep)
            states[id] = fresh
            return
        }
        if (dt < 1e-4f) return
        s.seconds = seconds
        // Smoothed velocity and acceleration of the rod tip (frame positions are interpolated, so this is calm).
        val nvx = (tipX - s.x) / dt
        val nvy = (y - s.y) / dt
        val nvz = (tipZ - s.z) / dt
        val follow = 1.0 - exp(-dt * 30.0)
        val ax = ((nvx - s.vx) / dt).coerceIn(-60.0, 60.0)
        val ay = ((nvy - s.vy) / dt).coerceIn(-60.0, 60.0)
        val az = ((nvz - s.vz) / dt).coerceIn(-60.0, 60.0)
        s.ax += (ax - s.ax) * follow
        s.ay += (ay - s.ay) * follow
        s.az += (az - s.az) * follow
        s.vx += (nvx - s.vx) * follow
        s.vy += (nvy - s.vy) * follow
        s.vz += (nvz - s.vz) * follow
        s.x = tipX
        s.y = y
        s.z = tipZ
        // The pendulum lives in the head-yaw frame: turning the head rotates that frame under the hanging slice.
        val yawDelta = wrapDegrees(headYaw - s.yaw) * DEG
        s.yaw = headYaw
        s.yawRate += ((yawDelta / dt).coerceIn(-30f, 30f) - s.yawRate) * (1f - exp(-dt * 20f))
        rotate(s, -yawDelta)
        s.moving += (rawMoving.coerceIn(0f, 1f) - s.moving) * (1f - exp(-dt * 4f))
        s.air += ((if (airborne) 1f else 0f) - s.air) * (1f - exp(-dt * if (airborne) 5f else 8f))
        s.flail += dt * (2.4f + 1.4f * s.moving + 1.2f * s.air) * TAU
        if (s.flail > TAU * 1000f) s.flail -= TAU * 1000f
        // Tip acceleration split into forward (head facing) and left.
        val fwdX = -sin(yawRad)
        val fwdZ = cos(yawRad)
        val aFore = (s.ax * fwdX + s.az * fwdZ).toFloat()
        val aLeft = (s.ax * fwdZ - s.az * fwdX).toFloat()
        // A faint breeze so the slice is never dead still.
        val breezeF = 0.9f * sin(seconds * 0.9f + id * 0.37f)
        val breezeS = 0.7f * sin(seconds * 0.63f + id * 0.71f + 1.9f)
        dt = min(dt, 0.1f)
        var left = dt
        while (left > 0f) {
            val h = min(left, SUBSTEP)
            left -= h
            val w2 = SWING_OMEGA * SWING_OMEGA
            val damp = 2f * SWING_ZETA * SWING_OMEGA
            s.foreV += (-w2 * sin(s.fore) - damp * s.foreV - (aFore * DRIVE - breezeF) / PENDULUM_LENGTH * cos(s.fore)) * h
            s.fore += s.foreV * h
            s.sideV += (-w2 * sin(s.side) - damp * s.sideV - (aLeft * DRIVE - breezeS) / PENDULUM_LENGTH * cos(s.side)) * h
            s.side += s.sideV * h
            // Twist: a head turn drags the string round; a sideways swing spins it a little.
            val tw2 = TWIST_OMEGA * TWIST_OMEGA
            s.twistV += (-tw2 * s.twist - 2f * TWIST_ZETA * TWIST_OMEGA * s.twistV - s.yawRate * 1.6f + s.sideV * 0.5f) * h
            s.twist += s.twistV * h
            // Rod flex: vertical tip acceleration bends it down, sideways acceleration and turns bend it aside.
            val rw2 = ROD_OMEGA * ROD_OMEGA
            val rd = 2f * ROD_ZETA * ROD_OMEGA
            s.bendV += (-rw2 * s.bend - rd * s.bendV + ay.toFloat() * 0.6f) * h
            s.bend += s.bendV * h
            s.bendSideV += (-rw2 * s.bendSide - rd * s.bendSideV - aLeft * 0.35f - s.yawRate * 2.2f) * h
            s.bendSide += s.bendSideV * h
        }
        s.fore = s.fore.coerceIn(-0.9f, 0.9f)
        s.side = s.side.coerceIn(-0.9f, 0.9f)
        s.twist = s.twist.coerceIn(-2.5f, 2.5f)
        s.bend = s.bend.coerceIn(-0.45f, 0.45f)
        s.bendSide = s.bendSide.coerceIn(-0.4f, 0.4f)
        s.pose = Pose(s.fore, s.side, s.twist, s.bend, s.bendSide, s.headPitch, s.flail, s.moving, s.air)
        if (seconds - lastPrune > 30f || seconds < lastPrune) prune(seconds)
    }

    /** Turns the swing (and its velocity) by [angle] about the vertical axis. */
    private fun rotate(s: State, angle: Float) {
        if (angle == 0f) return
        val c = cos(angle)
        val n = sin(angle)
        val f = s.fore * c - s.side * n
        val l = s.fore * n + s.side * c
        val fv = s.foreV * c - s.sideV * n
        val lv = s.foreV * n + s.sideV * c
        s.fore = f; s.side = l; s.foreV = fv; s.sideV = lv
    }

    private fun prune(now: Float) {
        lastPrune = now
        states.values.removeIf { now - it.seconds > 30f || it.seconds - now > 30f }
    }

    private fun wrapDegrees(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }
}

/**
 * The wearer's acting, as pure angles: arms flailing forward at the slice (up overhead in the air), a forward lean
 * while walking, and the head following the slice while standing. Applied to the player model by [PizzaRodModelPose].
 */
object PizzaRodBody {
    /** Arm rotations (rad, ModelPart convention) and how far each shoulder shoves forward (px). */
    @JvmRecord
    data class Arms(
        val rightX: Float, val rightY: Float, val rightZ: Float, val rightLunge: Float,
        val leftX: Float, val leftY: Float, val leftZ: Float, val leftLunge: Float,
    )

    private const val TAU = (2.0 * PI).toFloat()

    /** Short bursts of extra-desperate grabbing every few flail cycles: 0 calm, up to 1. */
    @JvmStatic
    fun burst(flail: Float): Float {
        val cycle = flail / TAU / 7f
        val t = (cycle - floor(cycle)) * 7f
        if (t > 1.6f) return 0f
        val s = sin(t / 1.6f * PI.toFloat())
        return s * s
    }

    @JvmStatic
    fun arms(flail: Float, moving: Float, air: Float): Arms {
        val b = burst(flail)
        val amp = (0.34f + 0.12f * moving + 0.14f * air) * (1f + 0.45f * b)
        val base = -1.6f + (-0.95f) * air
        fun arm(phase: Float, side: Float): FloatArray {
            val s1 = sin(phase)
            val s2 = sin(phase * 2.3f + 0.7f + side)
            val x = base + amp * s1 + 0.1f * s2
            // side -1 = right arm (at -x): negative yaw turns it inward, toward the slice.
            val y = side * (0.13f + 0.11f * sin(phase + 1.3f)).coerceAtLeast(0.03f)
            val z = side * (0.06f * sin(phase * 1.7f + 2f) - 0.04f * air)
            val lunge = (1.1f + 0.5f * b) * max(0f, -s1)
            return floatArrayOf(x, y, z, lunge)
        }
        val r = arm(flail, -1f)
        val l = arm(flail + PI.toFloat(), 1f)
        return Arms(r[0], r[1], r[2], r[3], l[0], l[1], l[2], l[3])
    }

    /** Forward lean of the torso toward the slice (rad). */
    @JvmStatic
    fun lean(moving: Float, air: Float): Float = (0.04f + 0.2f * moving) * (1f - air)

    /** How strongly the head follows the slice: only while standing on the ground. */
    @JvmStatic
    fun headWeight(moving: Float, air: Float): Float {
        val still = (1f - moving * 2.5f).coerceIn(0f, 1f)
        return 0.6f * still * (1f - air)
    }

    /** Head pitch that looks at the slice (rad): it hangs below eye level, and a forward swing brings it lower. */
    @JvmStatic
    fun headPitch(pose: PizzaRodMotion.Pose): Float = 0.3f + pose.swingFore * 0.5f

    /** Head yaw offset that follows a sideways swing (rad); positive swing is toward the player's left (+x). */
    @JvmStatic
    fun headYaw(pose: PizzaRodMotion.Pose): Float = -sqrtSigned(pose.swingSide) * 0.6f

    private fun sqrtSigned(v: Float): Float = if (v >= 0f) sqrt(v) else -sqrt(-v)
}
