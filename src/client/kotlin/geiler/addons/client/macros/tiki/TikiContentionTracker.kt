package geiler.addons.client.macros.tiki

/**
 * Rolling-window counter for player-contention events (another player actively hunting the same Tiki spot).
 * Returns true once [threshold] events occur within [windowMs], signaling a lobby hop.
 */
class TikiContentionTracker {
    private val timestamps = ArrayDeque<Long>()

    fun record(nowMs: Long, windowMs: Long, threshold: Int): Boolean {
        trim(nowMs, windowMs)
        timestamps.addLast(nowMs)
        return timestamps.size >= threshold.coerceAtLeast(1)
    }

    fun count(nowMs: Long, windowMs: Long): Int {
        trim(nowMs, windowMs)
        return timestamps.size
    }

    fun clear() {
        timestamps.clear()
    }

    private fun trim(nowMs: Long, windowMs: Long) {
        val cutoff = nowMs - windowMs.coerceAtLeast(1_000L)
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
    }
}
