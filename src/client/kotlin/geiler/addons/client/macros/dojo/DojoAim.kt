package geiler.addons.client.macros.dojo

import net.minecraft.world.phys.Vec3
import java.util.Random

/** Aim helpers: a fresh random spot inside a target box every shot or turn, and the Control skeleton's predicted point. */
object DojoAim {
    /** A random point in the box shrunk by [shrink] of its size on every side (0.2 keeps the middle 60 percent). */
    @JvmStatic
    fun pointIn(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double, shrink: Double, random: Random): Vec3 {
        fun pick(lo: Double, hi: Double): Double {
            val pad = (hi - lo) * shrink
            return lo + pad + random.nextDouble() * (hi - lo - 2 * pad)
        }
        return Vec3(pick(minX, maxX), pick(minY, maxY), pick(minZ, maxZ))
    }

    /** The lead in seconds: the slider, or 150 ms plus ping when on auto (the helper's one update plus ping). */
    @JvmStatic
    fun leadSeconds(auto: Boolean, sliderMs: Int, pingMs: Long): Double =
        (if (auto) 150.0 + pingMs.coerceAtLeast(0L) else sliderMs.toDouble()) / 1000.0

    /** Where a target moving from [previous] to [current] over [dtSeconds] will be [leadSeconds] on; vertical motion damped. */
    @JvmStatic
    fun predict(previous: Vec3, current: Vec3, dtSeconds: Double, leadSeconds: Double): Vec3 {
        if (leadSeconds <= 0.0 || dtSeconds <= 0.0) return current
        val v = current.subtract(previous).scale(1.0 / dtSeconds)
        return current.add(v.x * leadSeconds, v.y * VERTICAL_DAMP * leadSeconds, v.z * leadSeconds)
    }

    /**
     * The nearest an arrow at [pos] flying [velocity] (blocks a tick, straight) comes to the middle of a player standing at
     * [player] within the next [ticks] ticks.
     */
    @JvmStatic
    fun closestApproach(pos: Vec3, velocity: Vec3, player: Vec3, ticks: Int): Double {
        val body = player.add(0.0, 0.9, 0.0)
        val rel = body.subtract(pos)
        val v2 = velocity.lengthSqr()
        val t = if (v2 < 1e-9) 0.0 else (rel.dot(velocity) / v2).coerceIn(0.0, ticks.toDouble())
        return pos.add(velocity.scale(t)).distanceTo(body)
    }

    /** Eases the aim from [previous] toward [next] over [dtMs] with time constant [tauMs]; a late update then glides, not flicks. */
    @JvmStatic
    fun smooth(previous: Vec3?, next: Vec3, dtMs: Long, tauMs: Double): Vec3 {
        if (previous == null) return next
        val share = 1.0 - Math.exp(-dtMs.coerceAtLeast(0L) / tauMs)
        return previous.add(next.subtract(previous).scale(share))
    }

    /** Skyblocker's Control damping of vertical motion. */
    const val VERTICAL_DAMP = 0.1
}
