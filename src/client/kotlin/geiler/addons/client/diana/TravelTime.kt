package geiler.addons.client.diana

import kotlin.math.sign

/**
 * How fast this player flies (facts from SBO `TravelTime`): against a default of 1.02 s plus 0.0061 s per block, a
 * scale each trip between digs moves a small step toward what that trip took.
 *
 * shortcut: no Hub surface (high ground, tree tops) is learned; add it if routes feel off.
 */
class TravelTime {
    var scale = 1.0
        private set

    /** A flight of [blocks] between two digs took [ms]. */
    fun onTrip(blocks: Double, ms: Long) {
        if (blocks < MIN_LEARN_BLOCKS || ms > MAX_TRIP_MS || ms <= 0) return
        val ratio = ms / 1000.0 / (FLY_SECONDS + SECONDS_PER_BLOCK * blocks)
        scale = (scale + SCALE_STEP * sign(ratio - scale)).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    fun reset() {
        scale = 1.0
    }

    companion object {
        private const val FLY_SECONDS = 1.02
        private const val SECONDS_PER_BLOCK = 0.0061
        private const val SCALE_STEP = 0.02
        private const val MIN_SCALE = 0.5
        private const val MAX_SCALE = 3.0
        private const val MIN_LEARN_BLOCKS = 40.0
        private const val MAX_TRIP_MS = 20_000L
    }
}
