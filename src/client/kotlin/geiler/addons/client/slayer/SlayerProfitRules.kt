package geiler.addons.client.slayer

import geiler.addons.client.location.Island
import geiler.addons.client.profit.ProfitText
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure rules for the Slayer Profit Tracker: which slayer a quest is, what it cost (the purse drop right after
 * "SLAYER QUEST STARTED!", or SkyHanni's auto-slayer bank line), and the per-slayer counts it keeps. Facts follow
 * SkyHanni's `SlayerProfitTracker` (LGPL-2.1, behavior only; no code copied).
 */
object SlayerProfitRules {
    /** [listName]: the slayer's key on the downloaded drop list. */
    enum class Type(val display: String, val listName: String) {
        REVENANT("Revenant", "Revenant Horror"),
        TARANTULA("Tarantula", "Tarantula Broodfather"),
        SVEN("Sven", "Sven Packmaster"),
        VOIDGLOOM("Voidgloom", "Voidgloom Seraph"),
        BLAZE("Inferno", "Inferno Demonlord"),
        VAMPIRE("Riftstalker", "Riftstalker Bloodfiend");

        val questName: String = listName.lowercase(Locale.ROOT)
    }

    private val RARE_DROP = Regex("""^(?:(?:VERY |CRAZY )?RARE|INSANE) DROP! \(?(?:([\d,]+)x )?([^()]+?)\)? \(\+[\d,]+[^()]*Magic Find[^()]*\)$""")

    /** The item of a rare drop line with its Magic Find. */
    @JvmStatic
    fun rareDrop(line: String): ProfitText.Reward? = RARE_DROP.matchEntire(line.trim())?.let {
        ProfitText.Reward(it.groupValues[2].trim(), it.groupValues[1].replace(",", "").toLongOrNull() ?: 1L)
    }

    // shortcut: Tier V drops missing from the downloaded list, kept here until SkyHanni's list has them.
    private val EXTRA_DROPS = mapOf(Type.SVEN to setOf("PET_ITEM_FORAGING_SKILL_BOOST_RARE", "HOUND;0"))

    /** A drop of [type] that the downloaded list does not know yet (Rare Foraging Growth Boost, the common Hound pet). */
    @JvmStatic
    fun extraDrop(type: Type, id: String): Boolean = EXTRA_DROPS[type]?.contains(id) == true

    /** SkyHanni ignores a quest cost above this; the dearest quest (Inferno IV) is 150k. */
    const val MAX_QUEST_COST = 350_000L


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

    // shortcut: SkyHanni's Graveyard / Dragon's Nest / "no area in The End" options are fixed at its defaults.
    private val AREAS = mapOf(
        Type.REVENANT to listOf("Graveyard", "Revenant Cave", "Crypts"),
        Type.TARANTULA to listOf("Spider Mound", "Arachne's Burrow", "Arachne's Sanctuary", "Burning Desert"),
        Type.SVEN to listOf("Ruins", "Howling Cave", "Soul Cave", "Spirit Cave", "Restless Cave"),
        Type.VOIDGLOOM to listOf("Void Sepulture", "Zealot Bruiser Hideout", "The End"),
        Type.BLAZE to listOf("Stronghold", "The Wasteland", "Smoldering Tomb"),
        Type.VAMPIRE to listOf("Stillgore Château", "Oubliette"),
    ).flatMap { (type, names) -> names.map { letters(it) to type } }.toMap()

    private fun letters(text: String): String = text.filter(Char::isLetter).lowercase(Locale.ROOT)

    /** The slayer fought where the sidebar's location row (`⏣ Graveyard`, `ф Oubliette`) says you are, or null. */
    @JvmStatic
    fun areaType(sidebar: String?): Type? = ScoreboardSnapshotCapture.locationArea(sidebar)?.let { AREAS[letters(it)] }

    // shortcut: the whole island counts when the location row names no listed area; narrow it once the logged
    // AREA_UNREAD rows show what Hypixel calls the place.
    private val HOMES = mapOf(
        Type.REVENANT to setOf(Island.HUB),
        Type.TARANTULA to setOf(Island.SPIDERS_DEN, Island.CRIMSON_ISLE),
        Type.SVEN to setOf(Island.HUB, Island.THE_PARK),
        Type.VOIDGLOOM to setOf(Island.THE_END),
        Type.BLAZE to setOf(Island.CRIMSON_ISLE),
        Type.VAMPIRE to setOf(Island.THE_RIFT),
    )
    private const val PANEL_MS = 30_000L

    /**
     * Whether you are where [type] is fought: its area, or its island when no location row was read ([areaRead]
     * false). A read row naming another place (`Village`) never counts, so an old quest left open does not track there.
     */
    @JvmStatic
    @JvmOverloads
    fun inPlace(type: Type, area: Type?, island: Island?, areaRead: Boolean = false): Boolean =
        area == type || (area == null && !areaRead && island in HOMES.getValue(type))

    /** The panel stays 30 s after the last gain; [lastGainMs] 0: nothing gained on this island yet. */
    @JvmStatic
    fun panelShown(lastGainMs: Long, nowMs: Long): Boolean = lastGainMs != 0L && nowMs - lastGainMs < PANEL_MS

    /** Whole coins in the sidebar's Purse (or Piggy) row. */
    @JvmStatic
    fun purse(sidebar: String?): Long? {
        if (sidebar.isNullOrEmpty()) return null
        val match = PURSE.find(ChatText.stripForMatch(sidebar)) ?: return null
        return match.groupValues[1].replace(",", "").toDoubleOrNull()?.toLong()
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

    /** One slayer's counts in the total saved before the shared profit panel, read once by the import. */
    class Stats {
        var bosses = 0
        var questCost = 0L
        var activeMs = 0L
        var items: MutableMap<String, Long> = LinkedHashMap()
    }

    /** All slayers. */
    class Data {
        var types: MutableMap<String, Stats> = LinkedHashMap()

        fun of(type: Type): Stats = types.getOrPut(type.name) { Stats() }
        fun get(type: Type): Stats? = types[type.name]
    }
}
