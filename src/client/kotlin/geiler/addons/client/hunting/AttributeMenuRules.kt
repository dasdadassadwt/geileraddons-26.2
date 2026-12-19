package geiler.addons.client.hunting

import geiler.addons.client.utility.RomanNumerals
import java.util.Locale

/**
 * Attribute Menu helper without Minecraft types: reads one attribute item (name with a Roman level, `Source:`,
 * `Rarity:` and `Syphon N shards to level up!` lore lines, the formats Skyblocker and SkyHanni read) and prices the
 * shards to the next level, to max and to unlock. Level costs are NEU's `attribute_levelling` table: entry i is the
 * shards for level i to i+1. The Syphon line, when present, is the exact count left for the next level.
 */
object AttributeMenuRules {
    private val TITLE = Regex("""^(?:\(\d+/\d+\) )?Attribute Menu$""")
    private val SOURCE = Regex("""Source: ([A-Za-z' -]+?) Shard \(([CUREL]\d+)\)""")
    private val RARITY = Regex("""Rarity: (\w+)""")
    private val SYPHON = Regex("""Syphon (\d+) shards? to (?:level up|unlock)!""")

    @JvmStatic
    fun isMenu(title: String): Boolean = TITLE.matches(title.trim())

    /** One attribute item. [level] is 0 when the name has no Roman numeral (not unlocked yet). */
    class Reading @JvmOverloads constructor(
        val name: String, val shardName: String, val shardId: String, val rarity: String, val level: Int,
        /** Shards left for the next level from the Syphon line; null when the lore has none (maxed or unknown). */
        val syphonLeft: Int? = null,
    )

    @JvmStatic
    fun read(hoverName: String, lore: List<String>): Reading? {
        var source: MatchResult? = null
        var rarity: String? = null
        var syphon: Int? = null
        for (line in lore) {
            if (syphon == null) syphon = SYPHON.find(line)?.groupValues?.get(1)?.toIntOrNull()
            if (source == null) source = SOURCE.find(line)
            if (rarity == null) rarity = RARITY.find(line)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        }
        val src = source ?: return null
        val words = hoverName.trim().split(' ')
        val level = roman(words.last())
        val name = if (level != null && words.size > 1) words.dropLast(1).joinToString(" ") else hoverName.trim()
        return Reading(name, src.groupValues[1].trim(), src.groupValues[2], rarity ?: "COMMON", level ?: 0, syphon)
    }

    /** I to X as 1 to 10; anything else is null. */
    @JvmStatic
    fun roman(text: String): Int? = RomanNumerals.parse(text.trim())?.takeIf { it in 1..MAX_LEVEL }

    private const val MAX_LEVEL = 10

    /** Shards from [level] to the next level, or null when maxed. */
    @JvmStatic
    fun toNext(costs: List<Int>, level: Int): Int? = costs.getOrNull(level)

    /** Shards from [level] to the last level; 0 when maxed. */
    @JvmStatic
    fun toMax(costs: List<Int>, level: Int): Int = costs.drop(level.coerceAtLeast(0)).sum()

    /** One priced attribute: [unit] is the cheapest per-shard price, 0 when the bazaar has none. */
    class Row @JvmOverloads constructor(
        val reading: Reading,
        val bazaarId: String?,
        val next: Int?,
        val max: Int,
        val unit: Double,
        val rarity: String = reading.rarity,
    ) {
        val nextCoins: Double get() = (next ?: 0) * unit
        val maxCoins: Double get() = max * unit
        val priced: Boolean get() = unit > 0.0
    }

    /** The cheapest per-shard price: instant buy (the lowest sell offer), else a buy order (the highest one). */
    @JvmStatic
    fun unit(price: ShardPrice?): Double = when {
        price == null -> 0.0
        price.sellOffer > 0.0 -> price.sellOffer
        else -> price.instantSell
    }

    /** The Syphon count replaces the table entry for the current level; later levels come from the table. */
    @JvmStatic
    @JvmOverloads
    fun row(reading: Reading, bazaarId: String?, costs: List<Int>, price: ShardPrice?, rarity: String = reading.rarity): Row {
        val next = reading.syphonLeft ?: toNext(costs, reading.level)
        val max = if (next == null) 0 else next + toMax(costs, reading.level + 1)
        return Row(reading, bazaarId, next, max, unit(price), rarity)
    }

    const val LIST_NEXT = "Next Level"
    const val LIST_MAX = "To Max"
    const val LIST_UNLOCK = "To Unlock"

    /** The cheapest attributes of the chosen list; an unknown value is the Next Level list. */
    @JvmStatic
    fun cheapest(rows: List<Row>, list: String, limit: Int): List<Row> = when (list) {
        LIST_MAX -> cheapestMax(rows, limit)
        LIST_UNLOCK -> cheapestUnlock(rows, limit)
        else -> cheapestNext(rows, limit)
    }

    /** The shards a row needs for the chosen list: all the way to max, or the next level (or the unlock). */
    @JvmStatic
    fun shards(row: Row, list: String): Int = if (list == LIST_MAX) row.max else row.next ?: 0

    /** Cheapest unlocked attributes to raise one level. */
    @JvmStatic
    fun cheapestNext(rows: List<Row>, limit: Int): List<Row> =
        rows.filter { it.priced && it.reading.level >= 1 && it.next != null }.sortedBy { it.nextCoins }.take(limit)

    /** Cheapest unlocked attributes to finish. */
    @JvmStatic
    fun cheapestMax(rows: List<Row>, limit: Int): List<Row> =
        rows.filter { it.priced && it.reading.level >= 1 && it.max > 0 }.sortedBy { it.maxCoins }.take(limit)

    /** Cheapest locked attributes to unlock (one level). */
    @JvmStatic
    fun cheapestUnlock(rows: List<Row>, limit: Int): List<Row> =
        rows.filter { it.priced && it.reading.level == 0 && it.next != null }.sortedBy { it.nextCoins }.take(limit)
}
