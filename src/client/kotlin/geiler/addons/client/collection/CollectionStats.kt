package geiler.addons.client.collection

import geiler.addons.client.utility.ActiveTimeClock

/**
 * Counts and active time of one tracker, for the session and across sessions. Rates divide by active time, which
 * only runs while the tracker is active (allowed island and a tracked gain within the idle window), so AFK time and
 * time elsewhere do not dilute items per hour.
 */
class CollectionStats {
    private val session = LinkedHashMap<String, Long>()
    private val total = LinkedHashMap<String, Long>()
    private val clock = ActiveTimeClock(MAX_STEP_MS)
    val sessionActiveMs: Long get() = clock.sessionTime
    val totalActiveMs: Long get() = clock.totalTime

    fun record(itemId: String, amount: Long) {
        if (amount <= 0) return
        session.merge(itemId, amount, Long::plus)
        total.merge(itemId, amount, Long::plus)
    }

    /** Advances active time by the wall-clock time since the last active call; gaps over 5 s are not counted. */
    fun tick(active: Boolean, nowMs: Long) {
        clock.tick(active, nowMs)
    }

    fun count(itemId: String, totals: Boolean): Long = (if (totals) total[itemId] else session[itemId]) ?: 0L

    fun activeMs(totals: Boolean): Long = if (totals) totalActiveMs else sessionActiveMs

    /** Items per hour, or null before a minute of active time (the 30 s sack batches make earlier rates jumpy). */
    fun perHour(itemId: String, totals: Boolean): Double? = perHour(count(itemId, totals).toDouble(), activeMs(totals))

    fun resetSession() {
        session.clear()
        clock.clearSession()
    }

    fun resetTotal() {
        resetSession()
        total.clear()
        clock.resetTotal()
    }

    fun totals(): Map<String, Long> = LinkedHashMap(total)

    fun restoreTotal(counts: Map<String, Long>?, activeMs: Long) {
        total.clear()
        counts?.forEach { (id, n) -> if (n > 0) total[id] = n }
        clock.setTotal(activeMs)
    }

    companion object {
        const val MIN_RATE_MS = 60_000L
        private const val MAX_STEP_MS = 5_000L

        @JvmStatic
        fun perHour(amount: Double, activeMs: Long): Double? =
            if (activeMs < MIN_RATE_MS) null else ActiveTimeClock.perHour(amount, activeMs, ActiveTimeClock.MILLIS_PER_HOUR)
    }
}
