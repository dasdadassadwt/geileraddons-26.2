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

    /**
     * Right-clicking a shard extracts it, and the slot is empty until the server sends the rest of the stack. A clicked
     * slot keeps its last entry for [graceMillis] (or until an item shows in that slot again) instead of dropping out.
     */
    class SlotHold @JvmOverloads constructor(private val graceMillis: Long = 3000L) {
        private class Held(val entry: Entry, val since: Long)

        private val held = HashMap<Int, Held>()

        /** A click on [slot]; [entry] is what the slot showed at that moment (null for an empty or non-shard slot). */
        fun click(slot: Int, entry: Entry?, now: Long) {
            if (entry != null) held[slot] = Held(entry, now)
        }

        /** The entries of one page: what each slot shows now, or the held entry of a clicked slot that is still empty. */
        fun resolve(read: List<Entry?>, now: Long): List<Entry> {
            val out = ArrayList<Entry>()
            for ((slot, entry) in read.withIndex()) {
                if (entry != null) {
                    held.remove(slot)
                    out.add(entry)
                    continue
                }
                val h = held[slot] ?: continue
                if (now - h.since < graceMillis) out.add(h.entry) else held.remove(slot)
            }
            held.keys.removeAll { it >= read.size }
            return out
        }

        fun clear() = held.clear()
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
