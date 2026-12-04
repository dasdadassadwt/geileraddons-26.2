package geiler.addons.client.macros.dojo

import geiler.addons.client.utility.ClientMath
import java.util.function.IntPredicate
import kotlin.math.abs

/**
 * Which of the eight key directions the Dojo Macro holds, as a sector: 0 is W, 2 is D, 4 is S, 6 is A, the odd ones two keys.
 * A pressed direction is kept until it is clearly wrong, the way fingers stay on their keys: the walk is replanned every tick, so
 * a heading a little off corrects itself, while swapping keys tick by tick to average a heading looked like stutter.
 */
object DojoKeys {
    const val NONE = -1

    /** The held keys stay while they are within this many degrees of the heading; past 22.5 the neighbour would be nearer. */
    const val KEEP_DEGREES = 33.0

    /**
     * The sector for a heading [off] degrees to the right of the view, or [NONE] when no direction within [maxDegrees] of it is
     * [safe]. [previous] is the sector held so far.
     */
    @JvmStatic
    fun pick(off: Double, previous: Int, maxDegrees: Double, safe: IntPredicate): Int {
        if (previous != NONE && distance(off, previous) <= KEEP_DEGREES && safe.test(previous)) return previous
        return (0..7).filter { distance(off, it) <= maxDegrees }.sortedBy { distance(off, it) }.firstOrNull { safe.test(it) } ?: NONE
    }

    /** Whether sprint can go with the sector: W is part of it. */
    @JvmStatic
    fun forward(sector: Int): Boolean = sector == 0 || sector == 1 || sector == 7

    private fun distance(off: Double, sector: Int): Double = abs(ClientMath.wrapDegrees(off - sector * 45.0))
}
