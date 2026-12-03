package geiler.addons.client.hunting

/**
 * Hunting Box value without Minecraft types: reads one shard item (`Owned: 1,329 Shards` and
 * `... SHARD (ID U69)` lore lines) and prices the page's shards at a sell-side bazaar price after tax.
 */
object HuntingBoxValueRules {
    private val TITLE = Regex("""^(?:\(\d+/\d+\) )?Hunting Box$""")
    private val OWNED = Regex("""Owned: ([\d,]+) Shards?""")
    private val ID = Regex("""SHARD \(ID ([CUREL]\d+)\)""")

    @JvmStatic
    fun isBox(title: String): Boolean = TITLE.matches(title.trim())

    /** One shard stack in the box: [shardId] is the catalog id (`U69`). */
    class Entry(val name: String, val shardId: String, val owned: Int)

    @JvmStatic
    fun read(hoverName: String, lore: List<String>): Entry? {
        var owned: Int? = null
        var id: String? = null
        for (line in lore) {
            if (owned == null) owned = OWNED.find(line)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            if (id == null) id = ID.find(line)?.groupValues?.get(1)
        }
        if (owned == null || id == null || owned <= 0) return null
        return Entry(hoverName.trim(), id, owned)
    }

    /** One priced line; [each] is 0 when the bazaar has no price for it. */
    class Row(val entry: Entry, val each: Double) {
        val total: Double get() = each * entry.owned * (1.0 - ShardValue.TAX)
    }

    /** Sell-side price per shard: the lowest sell offer, or the highest buy order (instant sell). */
    @JvmStatic
    fun each(price: ShardPrice?, offers: Boolean): Double = price?.each(offers) ?: 0.0

    /** Most valuable first; unpriced shards last. */
    @JvmStatic
    fun sorted(rows: List<Row>): List<Row> = rows.sortedByDescending { it.total }

    @JvmStatic
    fun total(rows: List<Row>): Double = rows.sumOf { it.total }
}
