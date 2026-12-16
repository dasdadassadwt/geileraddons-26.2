package geiler.addons.client.profit

import geiler.addons.client.utility.SkyblockCalendar
import java.util.Locale

/**
 * The Diana Profit Tracker without Minecraft types: dug-out mobs, lootshares, since counters, mayor terms and their
 * comparison. Facts from SBO (Apache-2.0: mayor reset, since stats) and SkyHanni (LGPL-2.1, behavior only).
 */
object DianaRules {
    const val BUCKET = "diana"
    const val NAME = "Diana"
    const val BURROWS = "burrows"
    /** Counter prefixes in the Diana bucket: dug-out mobs by name, lootshared items by id, since stats by key. */
    const val MOB = "mob:"
    const val LOOTSHARE = "ls:"
    const val SINCE_PREFIX = "since:"
    /** A rare drop this soon after a LOOT SHARE line was lootshared; inventory gains come a little after the line. */
    const val LOOTSHARE_MS = 5_000L

    private val MOB_DUG = Regex("""^(?:Oh|Uh oh|Yikes|Oi|Good Grief|Danger|Woah)! You dug out (?:an? )?([A-Za-z ]+)!$""")
    private val LOOT_SHARE = Regex("""^LOOT SHARE You received .+ for assisting .+""")

    /** The drops SBO keeps apart when they were lootshared. */
    private val LOOTSHARE_ITEMS = setOf(
        "ULTIMATE_CHIMERA;1", "SHIMMERING_WOOL", "MANTI_CORE", "FATEFUL_STINGER", "BRAIN_FOOD", "LOOTING_NEW;7",
    )

    @JvmStatic
    fun dugMob(line: String): String? = MOB_DUG.find(line)?.groupValues?.get(1)

    @JvmStatic
    fun isLootShare(line: String): Boolean = LOOT_SHARE.containsMatchIn(line)

    @JvmStatic
    fun isLootshareItem(id: String): Boolean = id in LOOTSHARE_ITEMS

    /** A since stat: grows with each [per] mob (null: every mob) and restarts at [until], a mob name or an item id. */
    class Since(val key: String, val label: String, val per: String?, val until: String)

    @JvmField
    val SINCE = listOf(
        Since("mobsSinceKing", "Mobs since King", null, "King Minos"),
        Since("kingsSinceWool", "Kings since Wool", "King Minos", "SHIMMERING_WOOL"),
        Since("mobsSinceManti", "Mobs since Manticore", null, "Manticore"),
        Since("mantisSinceCore", "Manticores since Core", "Manticore", "MANTI_CORE"),
        Since("mantisSinceStinger", "Manticores since Stinger", "Manticore", "FATEFUL_STINGER"),
        Since("mobsSinceInq", "Mobs since Inquisitor", null, "Minos Inquisitor"),
        Since("inqsSinceChim", "Inquisitors since Chimera", "Minos Inquisitor", "ULTIMATE_CHIMERA;1"),
        Since("mobsSinceSphinx", "Mobs since Sphinx", null, "Sphinx"),
        Since("sphinxesSinceFood", "Sphinxes since Brain Food", "Sphinx", "BRAIN_FOOD"),
        Since("sphinxesSinceLooting", "Sphinxes since Looting 7", "Sphinx", "LOOTING_NEW;7"),
        Since("champsSinceRelic", "Champions since Relic", "Minos Champion", "MINOS_RELIC"),
        Since("minotaursSinceStick", "Minotaurs since Stick", "Minotaur", "DAEDALUS_STICK"),
    )

    /** What a dug-out [mob] does to each since stat: true adds one, false restarts it. */
    @JvmStatic
    fun sinceOnMob(mob: String): List<Pair<String, Boolean>> = SINCE.mapNotNull {
        when {
            it.until == mob -> it.key to false
            it.per == null || it.per == mob -> it.key to true
            else -> null
        }
    }

    /** The since stats an own (not lootshared) drop of [id] restarts. */
    @JvmStatic
    fun sinceOnDrop(id: String): List<String> = SINCE.filter { it.until == id }.map { it.key }

    /** [list]: ids or names, comma separated, any case. */
    @JvmStatic
    fun excluded(id: String, list: String): Boolean {
        if (list.isBlank()) return false
        val wanted = id.uppercase(Locale.ROOT)
        return list.split(',').any { it.trim().uppercase(Locale.ROOT).replace(' ', '_') == wanted }
    }

    /** The bucket with lootshared rare drops on their own rows; the same bucket when merged or none were lootshared. */
    @JvmStatic
    fun lootshareRows(bucket: ProfitRules.Bucket, merge: Boolean): ProfitRules.Bucket {
        if (merge || bucket.counters.keys.none { it.startsWith(LOOTSHARE) }) return bucket
        val split = ProfitRules.Bucket()
        split.name = bucket.name
        split.used = bucket.used
        split.counters = bucket.counters
        split.spent = bucket.spent
        split.activeMs = bucket.activeMs
        for ((id, amount) in bucket.items) {
            val shared = bucket.counter(LOOTSHARE + id).toLong().coerceIn(0L, amount)
            if (amount > shared) split.items[id] = amount - shared
            if (shared > 0) split.items[id + ProfitRules.LOOTSHARE_SUFFIX] = shared
        }
        return split
    }

    class Share(val name: String, val count: Long, val percent: Double)

    /** Dug-out mobs, most first, with their share of all mobs. */
    @JvmStatic
    fun creatures(bucket: ProfitRules.Bucket?): List<Share> {
        val mobs = bucket?.counters?.filterKeys { it.startsWith(MOB) } ?: return emptyList()
        val total = mobs.values.sum()
        if (total <= 0) return emptyList()
        return mobs.map { (key, n) -> Share(key.removePrefix(MOB), n.toLong(), n * 100.0 / total) }.sortedByDescending { it.count }
    }

    /** One mayor term: the SkyBlock year its election ended and what was counted in it. */
    class Term(var year: Int = 0) {
        var data = ProfitRules.Data()
    }

    /** `diana-events.json`: the running term, the past ones and the saved session (when it is kept over a restart). */
    class Events {
        var current: Term? = null
        var past: ArrayList<Term> = ArrayList()
        var session: ProfitRules.Data? = null
    }

    /**
     * Starts a new term once an election ended after the current one began; a term with anything counted goes to the
     * past events. A clock behind the term's year keeps it, like SBO. True when [events] changed.
     */
    @JvmStatic
    fun rollover(events: Events, nowMs: Long): Boolean {
        val year = SkyblockCalendar.electionYear(nowMs)
        val term = events.current
        if (term != null && term.year >= year) return false
        if (term != null && term.data.buckets.values.any { !it.isEmpty() }) events.past.add(term)
        events.current = Term(year)
        return true
    }

    class TermStats(
        val year: Int,
        val profit: Double,
        val burrows: Double,
        val mobs: Double,
        val activeMs: Long,
        val creatures: List<Share>,
    ) {
        val burrowsPerHour: Double get() = ProfitRules.perHour(burrows, activeMs)
        val profitPerHour: Double get() = ProfitRules.perHour(profit, activeMs)
    }

    /** A term's totals; items are valued at [price] now, the term keeps counts only. */
    @JvmStatic
    fun stats(term: Term, hidden: Set<String>, price: (String) -> Double?): TermStats {
        val bucket = term.data.buckets[BUCKET]
        val creatures = creatures(bucket)
        return TermStats(
            term.year, ProfitRules.summarize(bucket, hidden, price).profit, bucket?.counter(BURROWS) ?: 0.0,
            creatures.sumOf { it.count }.toDouble(), bucket?.activeMs ?: 0L, creatures,
        )
    }

    class Compared(val label: String, val a: Double, val b: Double)

    /** Two terms side by side: totals and rates, then every creature either of them dug. */
    @JvmStatic
    fun compare(a: TermStats, b: TermStats): List<Compared> {
        val rows = arrayListOf(
            Compared("Profit", a.profit, b.profit),
            Compared("Profit/h", a.profitPerHour, b.profitPerHour),
            Compared("Burrows", a.burrows, b.burrows),
            Compared("Burrows/h", a.burrowsPerHour, b.burrowsPerHour),
            Compared("Mobs", a.mobs, b.mobs),
            Compared("Hours", a.activeMs / 3_600_000.0, b.activeMs / 3_600_000.0),
        )
        val names = LinkedHashSet<String>()
        a.creatures.mapTo(names) { it.name }
        b.creatures.mapTo(names) { it.name }
        for (name in names) {
            rows.add(Compared(name, count(a, name), count(b, name)))
        }
        return rows
    }

    private fun count(stats: TermStats, name: String): Double =
        stats.creatures.firstOrNull { it.name == name }?.count?.toDouble() ?: 0.0
}
