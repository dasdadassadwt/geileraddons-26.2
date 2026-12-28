package geiler.addons.client.hunting

import net.minecraft.world.phys.Vec3
import java.util.function.DoubleFunction

/**
 * How a thrown Critter Capsule flies: constant speed along the look direction and constant gravity, no drag.
 *
 * The two numbers were measured by Safari Patron (PatronOG) over 96 throws, 0.02 blocks average error out to about
 * 36 blocks; past that they are an extrapolation. Pure math, so it is checked offline.
 */
object CapsuleFlight {
    /** Blocks per tick. */
    const val SPEED = 0.8482482249942948

    /** Blocks per tick squared. */
    const val GRAVITY = 0.019915

    /** Longest flight looked at. */
    const val MAX_TICKS = 80

    private const val BISECTIONS = 30

    /** Look here to hit; the capsule arrives after [ticks]. */
    class Aim(val direction: Vec3, val ticks: Double)

    /** Where the capsule is [ticks] after leaving [eye] along the unit vector [direction]. */
    @JvmStatic
    fun point(eye: Vec3, direction: Vec3, ticks: Double): Vec3 =
        eye.add(direction.scale(SPEED * ticks)).add(0.0, -drop(ticks), 0.0)

    /**
     * The earliest way to meet a critter that is at [target] (ticks) that long after the throw, or null when none is
     * in reach.
     */
    @JvmStatic
    fun aim(eye: Vec3, target: DoubleFunction<Vec3>): Aim? {
        // Undoing the drop turns the arc into a straight line, so a time fits when that line is SPEED * ticks long.
        fun line(ticks: Double): Vec3 = target.apply(ticks).add(0.0, drop(ticks), 0.0).subtract(eye)
        fun reached(ticks: Double): Boolean = line(ticks).length() <= SPEED * ticks

        val end = (1..MAX_TICKS).firstOrNull { reached(it.toDouble()) } ?: return null
        var low = end - 1.0
        var high = end.toDouble()
        repeat(BISECTIONS) {
            val middle = (low + high) / 2.0
            if (reached(middle)) high = middle else low = middle
        }
        return Aim(line(high).normalize(), high)
    }

    private fun drop(ticks: Double): Double = 0.5 * GRAVITY * ticks * (ticks - 1.0)
}
