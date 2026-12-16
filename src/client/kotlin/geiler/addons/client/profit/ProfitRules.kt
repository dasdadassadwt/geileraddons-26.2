package geiler.addons.client.profit

/**
 * The universal profit tracker without Minecraft types: what is counted per sub-activity, the pause clock, what it is
 * worth and which rows a panel shows. Behavior follows SkyHanni's item trackers (LGPL-2.1, behavior only).
 */
object ProfitRules {
    /** Pickup and drop coins are an item with this id, worth 1 each. */
    const val COINS = "SKYBLOCK_COIN"

    const val INSTA_SELL = "Insta Sell"
    const val SELL_OFFER = "Sell Offer"
    const val NPC = "NPC"
    val PRICE_MODES = listOf(INSTA_SELL, SELL_OFFER, NPC)

    const val SESSION = "Session"
    const val TOTAL = "Total"
    /** The running mayor term, only where a tracker keeps one ([Ledger.term]). */
    const val MAYOR = "Mayor"
    val VIEWS = listOf(SESSION, TOTAL)

    /** Marks the lootshared part of an item as its own row; priced and named like the item. */
    const val LOOTSHARE_SUFFIX = "@LS"

    private const val MIN_RATE_MS = 1_000L
    /** A sack report covers the last 30 s, so one this soon after a pause is from before it. */
    private const val SACK_WINDOW_MS = 30_000L

    @JvmStatic
    fun next(list: List<String>, current: String): String = list[(list.indexOf(current) + 1) % list.size]

    /** One sub-activity's counts, in a session or all time; saved as JSON for the total. */
    class Bucket {
        var name = ""
        var items: LinkedHashMap<String, Long> = LinkedHashMap()
        /** Items consumed to do the activity (sprays, keys, scraps, eyes); priced as a cost. */
        var used: LinkedHashMap<String, Long> = LinkedHashMap()
        var counters: LinkedHashMap<String, Double> = LinkedHashMap()
        var spent = 0L
        var activeMs = 0L

        fun counter(key: String): Double = counters[key] ?: 0.0

        fun isEmpty(): Boolean = items.isEmpty() && used.isEmpty() && counters.isEmpty() && spent == 0L
    }

    class Data {
        var buckets: LinkedHashMap<String, Bucket> = LinkedHashMap()
        /** Item ids the player clicked away: shown struck through, left out of the profit. */
        var hidden: LinkedHashSet<String> = LinkedHashSet()
        /** Set once old tracker totals were taken over, so it never happens twice. */
        var imported = false

        fun bucket(key: String, name: String): Bucket = buckets.getOrPut(key) { Bucket() }.also { if (name.isNotEmpty()) it.name = name }
    }

    /**
     * Active time: it grows by the gap between two activities, capped at the pause length, so a break does not drag the
     * rates down. A manual pause stops it until resumed.
     */
    class Clock {
        private var lastMs = -1L
        var paused = false
            private set

        /** Marks activity at [nowMs] and returns the time it adds. */
        fun touch(nowMs: Long, pauseMs: Long): Long {
            if (paused) return 0L
            val added = running(nowMs, pauseMs)
            lastMs = nowMs
            return added
        }

        /** The time since the last activity that is not banked yet. */
        fun running(nowMs: Long, pauseMs: Long): Long = if (paused || lastMs < 0) 0L else (nowMs - lastMs).coerceIn(0L, pauseMs)

        /** Milliseconds since the last activity; [Long.MAX_VALUE] before the first. */
        fun idle(nowMs: Long): Long = if (lastMs < 0) Long.MAX_VALUE else nowMs - lastMs

        /** Stops the clock and returns the time to bank. */
        fun pause(nowMs: Long, pauseMs: Long): Long {
            val added = running(nowMs, pauseMs)
            paused = true
            return added
        }

        fun resume(nowMs: Long) {
            if (!paused) return
            paused = false
            if (lastMs >= 0) lastMs = nowMs
        }

        fun reset() {
            lastMs = -1L
            paused = false
        }
    }

    /**
     * A tracker's session and saved total. Every write goes to both. [current] is the sub-activity of the latest
     * activity. A manual pause ends on the next gain, count, cost or use.
     */
    class Ledger(var total: Data) {
        val session = Data()
        val clock = Clock()
        var current: String? = null
            private set
        var pauseMs = 60_000L
        /** A third view every write also goes to (Diana's mayor term); null: none. */
        var term: Data? = null
        private val noTerm = Data()
        /** Grows with every counted change; the owner saves the total when it moved. */
        var changes = 0L
            private set
        private var pausedAtMs = 0L

        /** Time only, for held states (bobber out, quest open): these never end a manual pause. */
        fun activity(key: String, name: String, nowMs: Long): Boolean {
            if (clock.paused) return false
            val added = clock.touch(nowMs, pauseMs)
            current = key
            apply(key, name) { it.activeMs += added }
            return true
        }

        fun markChanged() {
            changes++
        }

        private fun apply(key: String, name: String, change: (Bucket) -> Unit) {
            change(session.bucket(key, name))
            change(total.bucket(key, name))
            term?.let { change(it.bucket(key, name)) }
            changes++
        }

        /** Something the player just did: ends a manual pause. */
        private fun act(key: String, name: String, nowMs: Long): Boolean {
            clock.resume(nowMs)
            return activity(key, name, nowMs)
        }

        /** [sack]: from a sack report, which may still cover the time before a pause. */
        @JvmOverloads
        fun item(key: String, name: String, id: String, amount: Long, nowMs: Long, sack: Boolean = false): Boolean {
            if (amount <= 0 || (sack && clock.paused && nowMs - pausedAtMs < SACK_WINDOW_MS)) return false
            if (!act(key, name, nowMs)) return false
            apply(key, name) { it.items.merge(id, amount, Long::plus) }
            return true
        }

        fun count(key: String, name: String, counter: String, amount: Double, nowMs: Long): Boolean {
            if (!act(key, name, nowMs)) return false
            apply(key, name) { it.counters.merge(counter, amount, Double::plus) }
            return true
        }

        /** Keeps the higher of the counter and [value] (a longest combo). A combo ends by stopping, so no resume. */
        fun best(key: String, name: String, counter: String, value: Double, nowMs: Long): Boolean {
            if (!activity(key, name, nowMs)) return false
            apply(key, name) { it.counters.merge(counter, value, ::maxOf) }
            return true
        }

        /** Restarts a "since the last drop" counter in the session and the total. */
        fun zero(key: String, counter: String) {
            session.buckets[key]?.counters?.remove(counter)
            total.buckets[key]?.counters?.remove(counter)
            term?.buckets?.get(key)?.counters?.remove(counter)
            changes++
        }

        fun spend(key: String, name: String, coins: Long, nowMs: Long): Boolean {
            if (coins <= 0 || !act(key, name, nowMs)) return false
            apply(key, name) { it.spent += coins }
            return true
        }

        fun use(key: String, name: String, id: String, amount: Long, nowMs: Long): Boolean {
            if (amount <= 0 || !act(key, name, nowMs)) return false
            apply(key, name) { it.used.merge(id, amount, Long::plus) }
            return true
        }

        fun view(view: String): Data = when (view) {
            TOTAL -> total
            MAYOR -> term ?: noTerm
            else -> session
        }

        /** [key]'s active time in [view], including the running gap when it is the current sub-activity. */
        fun activeMs(view: String, key: String, nowMs: Long): Long =
            (view(view).buckets[key]?.activeMs ?: 0L) + if (key == current) clock.running(nowMs, pauseMs) else 0L

        fun pause(nowMs: Long) {
            pausedAtMs = nowMs
            val added = clock.pause(nowMs, pauseMs)
            val key = current ?: return
            apply(key, "") { it.activeMs += added }
        }

        fun resume(nowMs: Long) = clock.resume(nowMs)

        /** Clears the shown sub-activity's session. */
        fun resetSession() {
            current?.let { session.buckets.remove(it) }
            clock.reset()
        }

        fun resetAllSessions() {
            session.buckets.clear()
            clock.reset()
            current = null
        }

        fun resetTotal() {
            total.buckets.clear()
            total.hidden.clear()
            changes++
        }

        fun toggleHidden(id: String) {
            if (!total.hidden.remove(id)) total.hidden.add(id)
            changes++
        }

        /** Drops [id] from the shown view of the current sub-activity (and from the session when the total is shown). */
        fun remove(view: String, id: String) {
            val key = current ?: return
            session.buckets[key]?.items?.remove(id)
            if (view == TOTAL) total.buckets[key]?.items?.remove(id)
            if (view == MAYOR) term?.buckets?.get(key)?.items?.remove(id)
            changes++
        }
    }

    /** Amounts already counted from a chat line, so the sack or inventory gain that follows is not counted again. */
    class Pending(private val ttlMs: Long) {
        private val owed = HashMap<String, Pair<Long, Long>>()

        fun add(id: String, amount: Long, nowMs: Long) {
            val left = owed[id]?.takeIf { nowMs < it.second }?.first ?: 0L
            owed[id] = (left + amount) to nowMs + ttlMs
        }

        /** What of [amount] was not counted yet. */
        fun take(id: String, amount: Long, nowMs: Long): Long {
            val (left, until) = owed[id] ?: return amount
            val taken = if (nowMs < until) minOf(left, amount) else 0L
            if (nowMs >= until || left <= taken) owed.remove(id) else owed[id] = (left - taken) to until
            return amount - taken
        }

        fun clear() = owed.clear()
    }

    class Row(val id: String, val amount: Long, val value: Double, val priced: Boolean, val hidden: Boolean)

    class Summary(val rows: List<Row>, val drops: Double, val costs: Double, val missing: Int) {
        val profit: Double get() = drops - costs
    }

    /** Rows highest value first; hidden rows count nothing. [price] is the unit value, null when unknown. */
    @JvmStatic
    fun summarize(bucket: Bucket?, hidden: Set<String>, price: (String) -> Double?): Summary {
        if (bucket == null) return Summary(emptyList(), 0.0, 0.0, 0)
        var missing = 0
        val rows = bucket.items.map { (id, amount) ->
            val unit = if (id == COINS) 1.0 else price(id)
            if (unit == null) missing++
            Row(id, amount, (unit ?: 0.0) * amount, unit != null, id in hidden)
        }.sortedByDescending { it.value }
        val costs = bucket.spent + bucket.used.entries.sumOf { (id, n) -> (price(id) ?: 0.0) * n }
        return Summary(rows, rows.filterNot { it.hidden }.sumOf { it.value }, costs, missing)
    }

    /** The rows a panel draws: [others] and [othersValue] sum what did not fit; [offset] is the clamped scroll. */
    class Window(val rows: List<Row>, val others: Int, val othersValue: Double, val offset: Int)

    /** Closed: the best [limit] rows that are not hidden, the rest summed. Open: any [limit] rows from [offset]. */
    @JvmStatic
    fun window(rows: List<Row>, limit: Int, open: Boolean, offset: Int): Window {
        if (open) {
            val at = offset.coerceIn(0, maxOf(0, rows.size - limit))
            return Window(rows.drop(at).take(limit), 0, 0.0, at)
        }
        val visible = rows.filterNot { it.hidden }
        val rest = visible.drop(limit)
        return Window(visible.take(limit), rest.size, rest.sumOf { it.value }, 0)
    }

    @JvmStatic
    fun perHour(value: Double, activeMs: Long): Double = if (activeMs < MIN_RATE_MS) 0.0 else value * 3_600_000.0 / activeMs
}
