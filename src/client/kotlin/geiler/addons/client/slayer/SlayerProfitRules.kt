package geiler.addons.client.slayer

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure rules for the Slayer Profit Tracker: which slayer a quest is, what it cost (the purse drop right after
 * "SLAYER QUEST STARTED!", or SkyHanni's auto-slayer bank line), and the per-slayer counts it keeps. Facts follow
 * SkyHanni's `SlayerProfitTracker` (LGPL-2.1, behavior only; no code copied).
 */
object SlayerProfitRules {
    enum class Type(val display: String, val questName: String) {
        REVENANT("Revenant", "revenant horror"),
        TARANTULA("Tarantula", "tarantula broodfather"),
        SVEN("Sven", "sven packmaster"),
        VOIDGLOOM("Voidgloom", "voidgloom seraph"),
        BLAZE("Inferno", "inferno demonlord"),
        VAMPIRE("Riftstalker", "riftstalker bloodfiend"),
    }

    /** SkyHanni ignores a quest cost above this; the dearest quest (Inferno IV) is 150k. */
    const val MAX_QUEST_COST = 350_000L

    /** A step longer than this (pause, frozen client) adds no active time. */
    const val MAX_TIME_STEP_MS = 5_000L

    /** Gains still count this long after the boss dies (drops land in the inventory a moment later). */
    const val AFTER_KILL_MS = 15_000L

    private val PURSE = Regex("(?:purse|piggy): ([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val AUTO_BANK = Regex("^Took (.+) coins from your bank for auto-slayer\\.\\.\\.$")

    /** The quest's slayer from the sidebar rows under "Slayer Quest", or null when no quest is shown. */
    @JvmStatic
    fun questType(sidebar: String?): Type? {
        if (sidebar.isNullOrEmpty()) return null
        val lines = sidebar.lines().map { ChatText.stripForMatch(it).lowercase(Locale.ROOT).trim() }
        val header = lines.indexOfFirst { it.contains("slayer quest") }
        if (header < 0) return null
        val block = lines.subList(header, minOf(lines.size, header + 4)).joinToString(" ")
        return Type.entries.firstOrNull { block.contains(it.questName) }
    }

    /** Whole coins in the sidebar's Purse (or Piggy) row. */
    @JvmStatic
    fun purse(sidebar: String?): Long? {
        if (sidebar.isNullOrEmpty()) return null
        val match = PURSE.find(ChatText.stripForMatch(sidebar)) ?: return null
        return match.groupValues[1].replace(",", "").toDoubleOrNull()?.toLong()
    }

    /** The quest cost from the purse before and after the start line, or null when the drop is not a quest cost. */
    @JvmStatic
    fun questCost(before: Long?, after: Long?): Long? {
        if (before == null || after == null) return null
        val cost = before - after
        return if (cost in 1..MAX_QUEST_COST) cost else null
    }

    /** Coins from "Took 1.9k coins from your bank for auto-slayer...", or null for any other line. */
    @JvmStatic
    fun autoSlayerBankCost(plain: String?): Long? {
        val match = AUTO_BANK.matchEntire(plain?.trim() ?: return null) ?: return null
        return shortCoins(match.groupValues[1])?.takeIf { it in 1..MAX_QUEST_COST }
    }

    /** "1,234", "1.9k", "2.5m" to coins. */
    @JvmStatic
    fun shortCoins(text: String): Long? {
        val t = text.trim().replace(",", "").lowercase(Locale.ROOT)
        val scale = when {
            t.endsWith("k") -> 1_000.0
            t.endsWith("m") -> 1_000_000.0
            else -> 1.0
        }
        val number = (if (scale == 1.0) t else t.dropLast(1)).toDoubleOrNull() ?: return null
        return Math.round(number * scale)
    }

    /** Whether an item gain belongs to the current slayer: during the quest, or shortly after the boss died. */
    @JvmStatic
    fun countsGain(questActive: Boolean, lastKillMs: Long, nowMs: Long): Boolean =
        questActive || (lastKillMs > 0 && nowMs - lastKillMs in 0..AFTER_KILL_MS)

    /** One slayer's counts; saved as JSON for the all-time view. */
    class Stats {
        var bosses = 0
        var questCost = 0L
        var activeMs = 0L
        var items: MutableMap<String, Long> = LinkedHashMap()

        fun addItem(id: String, amount: Long) {
            items[id] = (items[id] ?: 0L) + amount
        }

        fun addTime(stepMs: Long) {
            if (stepMs in 1..MAX_TIME_STEP_MS) activeMs += stepMs
        }
    }

    /** All slayers; the session and the saved total each hold one. */
    class Data {
        var types: MutableMap<String, Stats> = LinkedHashMap()

        fun of(type: Type): Stats = types.getOrPut(type.name) { Stats() }
        fun get(type: Type): Stats? = types[type.name]
        fun clear() = types.clear()
    }

    class Profit(val dropValue: Double, val profit: Double, val missingPrices: Int, val values: List<Pair<String, Double>>)

    /** Drop value minus quest cost; items without a price count as zero and are reported in [Profit.missingPrices]. */
    @JvmStatic
    fun profit(stats: Stats, unitPrice: (String) -> Double?): Profit {
        var missing = 0
        val values = ArrayList<Pair<String, Double>>()
        for ((id, count) in stats.items) {
            val unit = unitPrice(id)
            if (unit == null) missing++ else values += id to unit * count
        }
        values.sortByDescending { it.second }
        val drops = values.sumOf { it.second }
        return Profit(drops, drops - stats.questCost, missing, values)
    }

    @JvmStatic
    fun perHour(value: Double, activeMs: Long): Double = if (activeMs < 60_000L) 0.0 else value * 3_600_000.0 / activeMs
}
