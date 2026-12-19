package geiler.addons.client.hunting

import geiler.addons.client.utility.ActiveTimeClock

/**
 * Session and persistent lifetime (Total) tally for Critter Safari, independent of per-run dex resets.
 *
 * Active time counts time spent on the Safari island, pausing automatically after [SHARD_TIMEOUT_MS] (60 s)
 * without gaining any shards, and pausing immediately when leaving the Safari. Pure so it can be verified offline.
 */
class SafariStats {
    class Data {
        var shards: LinkedHashMap<String, Long> = LinkedHashMap()
        var catches: Long = 0L
        var runs: Long = 0L
        var activeMs: Long = 0L

        fun totalShards(): Long = shards.values.sum()
        fun isEmpty(): Boolean = shards.isEmpty() && catches == 0L && runs == 0L && activeMs == 0L
    }

    var session = Data()
        private set
    var total = Data()
        private set

    private val clock = ActiveTimeClock(MAX_TICK_STEP_MS)
    private var inSafariNow = false
    private var enteredSafariMs = 0L
    private var lastShardMs = 0L
    private var runCounted = false
    private var lastSavedActiveMs = 0L

    /** Increments on every counted change so the backing [geiler.addons.client.profit.ProfitStore] knows when to save. */
    var changes: Long = 0L
        private set

    @Suppress("SENSELESS_COMPARISON")
    fun load(saved: Data) {
        total = saved
        if (total.shards == null) total.shards = LinkedHashMap()
        total.catches = maxOf(0L, total.catches)
        total.runs = maxOf(0L, total.runs)
        total.activeMs = maxOf(0L, total.activeMs)
        clock.restoreTotal(total.activeMs)
        lastSavedActiveMs = total.activeMs
        session = Data()
        inSafariNow = false
        enteredSafariMs = 0L
        lastShardMs = 0L
        runCounted = false
    }

    /** Called whenever a new Safari run opens. Does NOT reset session or total counters. */
    fun onRunStart(nowMs: Long) {
        runCounted = false
        enteredSafariMs = nowMs
    }

    /** Records one Safari chat event into both Session and Total. */
    fun record(event: CritterEvent, nowMs: Long) {
        val critter = event.critter ?: return
        if (!event.isCatch()) return
        if (!runCounted) {
            runCounted = true
            session.runs = ActiveTimeClock.saturatedAdd(session.runs, 1L)
            total.runs = ActiveTimeClock.saturatedAdd(total.runs, 1L)
        }
        session.catches = ActiveTimeClock.saturatedAdd(session.catches, 1L)
        total.catches = ActiveTimeClock.saturatedAdd(total.catches, 1L)
        if (event.shards > 0) {
            lastShardMs = nowMs
            val id = critter.bazaarId()
            val amount = event.shards.toLong()
            session.shards[id] = ActiveTimeClock.saturatedAdd(session.shards[id] ?: 0L, amount)
            total.shards[id] = ActiveTimeClock.saturatedAdd(total.shards[id] ?: 0L, amount)
        }
        changes++
    }

    /** Advances active Safari time while on the Safari island and within [SHARD_TIMEOUT_MS] of entry or last shard. */
    fun tick(inSafari: Boolean, nowMs: Long) {
        if (inSafari && !inSafariNow) {
            enteredSafariMs = nowMs
        }
        inSafariNow = inSafari
        val active = isActive(inSafari, nowMs)
        clock.tick(active, nowMs)
        session.activeMs = clock.sessionTime
        total.activeMs = clock.totalTime
        if (active && total.activeMs - lastSavedActiveMs >= TIME_CHANGE_MARK_MS) {
            lastSavedActiveMs = total.activeMs
            changes++
        }
    }

    fun isActive(inSafari: Boolean, nowMs: Long): Boolean {
        if (!inSafari) return false
        val recentShard = lastShardMs > 0L && (nowMs - lastShardMs) < SHARD_TIMEOUT_MS
        val recentEntry = enteredSafariMs > 0L && (nowMs - enteredSafariMs) < SHARD_TIMEOUT_MS
        return recentShard || recentEntry
    }

    fun isTimedOut(inSafari: Boolean, nowMs: Long): Boolean = inSafari && !isActive(true, nowMs)

    fun view(mode: String): Data = if (mode == TOTAL) total else session

    fun value(mode: String, prices: Map<String, ShardPrice>, offers: Boolean): Double =
        ShardValue.valueById(view(mode).shards, prices, offers)

    fun resetSession(nowMs: Long) {
        session = Data()
        clock.resetSession(nowMs)
        session.activeMs = clock.sessionTime
    }

    fun resetTotal() {
        session = Data()
        total = Data()
        clock.resetTotal()
        lastSavedActiveMs = 0L
        changes++
    }

    companion object {
        const val SESSION = "Session"
        const val TOTAL = "Total"
        const val SHARD_TIMEOUT_MS = 60_000L
        private const val MAX_TICK_STEP_MS = 5_000L
        private const val TIME_CHANGE_MARK_MS = 5_000L
    }
}
