package geiler.addons.client.hunting

import geiler.addons.client.utility.CoinFormat
import java.util.Locale

/**
 * Hunting Box value without Minecraft types: reads one shard item (`Owned: 1,329 Shards` and
 * `... SHARD (ID U69)` lore lines) and prices the shards at a sell-side bazaar price after tax.
 */
object HuntingBoxValueRules {
    private val TITLE = Regex("""^(?:\(\d+/\d+\) )?Hunting Box$""")
    private val OWNED = Regex("""Owned: ([\d,]+) Shards?""")
    private val ID = Regex("""SHARD \(ID ([CURELM]\d+)\)""")
    private val RARITY_PREFIX = Regex("""^(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC)\b""")

    @JvmStatic
    fun isBox(title: String): Boolean = TITLE.matches(title.trim())

    /** One shard stack in the box: [shardId] is the catalog id (`U69`). */
    class Entry @JvmOverloads constructor(
        val name: String,
        val shardId: String,
        val owned: Int,
        val rarity: String = rarityFromId(shardId),
    )

    @JvmStatic
    fun rarityFromId(shardId: String): String = when (shardId.firstOrNull()?.uppercaseChar()) {
        'U' -> "UNCOMMON"
        'R' -> "RARE"
        'E' -> "EPIC"
        'L' -> "LEGENDARY"
        'M' -> "MYTHIC"
        else -> "COMMON"
    }

    @JvmStatic
    fun read(hoverName: String, lore: List<String>): Entry? {
        var owned: Int? = null
        var id: String? = null
        var rarity: String? = null
        for (line in lore) {
            if (owned == null) owned = OWNED.find(line)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            if (id == null) {
                val idMatch = ID.find(line)
                if (idMatch != null) {
                    id = idMatch.groupValues[1]
                    rarity = RARITY_PREFIX.find(line.trim().uppercase(Locale.ROOT))?.groupValues?.get(1) ?: rarityFromId(id)
                }
            }
        }
        if (owned == null || id == null || owned <= 0) return null
        return Entry(hoverName.trim(), id, owned, rarity ?: rarityFromId(id))
    }

    /** One priced line; [each] is 0 when the bazaar has no price for it. */
    class Row(val entry: Entry, val each: Double) {
        val total: Double get() = each * entry.owned * (1.0 - ShardValue.TAX)
    }

    /** What a row's panel line says: `x12`, its after-tax total (or `no price`) and whether it is priced. */
    class Display(val amount: String, val value: String, val priced: Boolean)

    @JvmStatic
    fun display(row: Row): Display =
        if (row.each > 0.0) Display("x${row.entry.owned}", CoinFormat.coins(row.total), true) else Display("x${row.entry.owned}", "no price", false)

    /** Sell-side price per shard: the lowest sell offer, or the highest buy order (instant sell). */
    @JvmStatic
    fun each(price: ShardPrice?, offers: Boolean): Double = price?.each(offers) ?: 0.0

    /** Most valuable first; unpriced shards last. */
    @JvmStatic
    fun sorted(rows: List<Row>): List<Row> = rows.sortedByDescending { it.total }

    @JvmStatic
    fun total(rows: List<Row>): Double = rows.sumOf { it.total }
}
