package geiler.addons.client.macros.dojo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/**
 * Swiftness parkour: one step toward the newest wool block. The view stays pitched down with the yaw mostly fixed and the keys
 * do the steering (diagonals included); only a gap that needs a sprint jump turns the yaw toward the block first, since sprint
 * works on W alone. The jump goes off when the feet reach the edge of the block they stand on, not on a fixed tick.
 */
object ParkourPlanner {
    /** What to do this tick: walk toward [yaw] with these keys, and turn the view to [faceYaw] first unless it is NaN. */
    data class Move(val yaw: Float, val sprint: Boolean, val jump: Boolean, val faceYaw: Float, val stand: Boolean)

    /** Feet this near the target block's middle are on it. */
    const val ARRIVED = 0.25

    /** Jump when the feet are this near the edge of their block toward a gap. */
    const val JUMP_EDGE = 0.35

    /** And this near for a step up onto a block one higher with no gap. */
    const val STEP_UP_EDGE = 0.6

    private val STAND = Move(Float.NaN, false, false, Float.NaN, true)

    /** The yaw that faces dx, dz (Minecraft: 0 is +z, -90 is +x). */
    @JvmStatic
    fun yawTo(dx: Double, dz: Double): Float = Math.toDegrees(atan2(-dx, dz)).toFloat()

    /**
     * @param px feet x, [pz] feet z, [feetY] feet y
     * @param bx the x of the block that holds the player ([bz] its z): with the feet over its edge that is not the one under them
     * @param tx the target wool block's x, [ty] its y (its top is ty + 1), [tz] its z
     */
    @JvmStatic
    @JvmOverloads
    fun plan(
        px: Double, pz: Double, feetY: Double, onGround: Boolean, tx: Int, ty: Int, tz: Int,
        bx: Int = floor(px).toInt(), bz: Int = floor(pz).toInt(),
    ): Move {
        val dx = tx + 0.5 - px
        val dz = tz + 0.5 - pz
        val dist = hypot(dx, dz)
        if (dist < ARRIVED) return STAND
        val gap = max(abs(tx - bx), abs(tz - bz)) - 1
        val stepUp = ty + 1.0 > feetY + 0.5
        val yaw = yawTo(dx, dz)
        val longJump = gap >= 2
        val edge = edgeAlong(px, pz, bx, bz, dx / dist, dz / dist)
        val jump = onGround && when {
            gap >= 1 -> edge <= JUMP_EDGE
            stepUp -> edge <= STEP_UP_EDGE
            else -> false
        }
        return Move(yaw, longJump, jump, if (longJump) yaw else Float.NaN, false)
    }

    /** How far the feet at px, pz go along (ux, uz, a unit vector) before leaving the block they stand on. */
    @JvmStatic
    fun edgeAhead(px: Double, pz: Double, ux: Double, uz: Double): Double = edgeAlong(px, pz, floor(px).toInt(), floor(pz).toInt(), ux, uz)

    /** How far the feet go along (ux, uz) before leaving block bx, bz. */
    @JvmStatic
    fun edgeAlong(px: Double, pz: Double, bx: Int, bz: Int, ux: Double, uz: Double): Double {
        fun exit(p: Double, lo: Int, u: Double): Double = when {
            u > 1e-9 -> (lo + 1 - p) / u
            u < -1e-9 -> (lo - p) / u
            else -> Double.POSITIVE_INFINITY
        }
        return minOf(exit(px, bx, ux), exit(pz, bz, uz)).coerceAtLeast(0.0)
    }
}
