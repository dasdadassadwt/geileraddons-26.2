package geiler.addons.client.inventory

import geiler.addons.client.dungeon.f7.ChestRollRules
import geiler.addons.client.storage.StorageOverlayRules

/** The pure rules behind Container Value: which kind of menu a title is, and the item rows. */
object ContainerValueRules {
    enum class Kind { CHEST, ENDER_CHEST, BACKPACK, DUNGEON, OTHER }

    class Row(val name: String, val count: Int, val value: Double)

    /** Auction House and Bazaar titles: their items are listings and buttons, not a container's contents. */
    private val MARKET = Regex(
        "auction|bazaar|➜|^your bids|^bin |^confirm (purchase|bid|buy order|sell offer|instant)|how many do you want|at what price|^order options",
        RegexOption.IGNORE_CASE,
    )

    /** The kind of the container titled [title], or null for a market menu. */
    @JvmStatic
    fun kind(title: String): Kind? {
        if (MARKET.containsMatchIn(title)) return null
        val page = StorageOverlayRules.indexFromTitle(title)
        return when {
            page in 0 until StorageOverlayRules.ECHEST_PAGES -> Kind.ENDER_CHEST
            page >= 0 -> Kind.BACKPACK
            ChestRollRules.tierOf(title) != null -> Kind.DUNGEON
            title == "Chest" || title == "Large Chest" -> Kind.CHEST
            else -> Kind.OTHER
        }
    }

    /** The [limit] most valuable items, stacks of one name added up; unpriced items are left out. */
    @JvmStatic
    fun top(rows: List<Row>, limit: Int): List<Row> = rows.filter { it.value > 0.0 }
        .groupBy { it.name }
        .map { (name, same) -> Row(name, same.sumOf { it.count }, same.sumOf { it.value }) }
        .sortedByDescending { it.value }
        .take(limit)

    @JvmStatic
    fun total(rows: List<Row>): Double = rows.sumOf { it.value }
}
