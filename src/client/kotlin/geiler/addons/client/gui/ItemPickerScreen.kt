package geiler.addons.client.gui

import geiler.addons.client.itemlist.Entry
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.impl.rarityItem
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen

/**
 * Searchable multi-select over the mod's item list (the NEU repository the Item List module loads), using the item
 * list's own search syntax. Clicking a row ticks or unticks it; Done hands back the ticked ids in order.
 */
class ItemPickerScreen(
    parent: Screen?,
    heading: String,
    initial: List<String>,
    private val limit: Int,
    private val done: (List<String>) -> Unit,
) : SearchPickerScreen<Entry>(parent, heading, 620, 20, "Search items", 128, true) {
    private val chosen = LinkedHashSet(initial)
    private var cacheFilter: String? = null
    private var cacheSource: Any? = null
    private var cache: List<Entry> = emptyList()

    override fun onOpen() {
        ItemListRepository.request()
    }

    override fun hint(): String = "Click to tick items (${chosen.size}/$limit). Same search as the Item List."

    override fun status(): String? = if (ItemListRepository.compiled == null) "Item list: ${ItemListRepository.status}" else null

    /** Search results, rebuilt only when the text or the loaded repository changes. Ticked items come first when empty. */
    override fun rows(): List<Entry> {
        val compiled = ItemListRepository.compiled ?: return emptyList()
        if (filter == cacheFilter && compiled === cacheSource) return cache
        cacheFilter = filter
        cacheSource = compiled
        cache = if (filter.isBlank()) chosen.mapNotNull { compiled.byId[it] } else compiled.search.search(filter).take(MAX_RESULTS)
        return cache
    }

    override fun drawRow(graphics: GuiGraphicsExtractor, row: Entry, x: Int, y: Int, w: Int, hover: Boolean) {
        val ticked = row.id in chosen
        highlightRow(graphics, x, y, w, ticked, hover)
        ItemListRepository.compiled?.let { graphics.rarityItem(it.stacks.get(row), x + 4, y + 2) }
        val color = if (ticked || hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY
        graphics.text(font, GuiTheme.fit(font, (if (ticked) "✔ " else "") + row.plainName, w - 170), x + 26, y + 6, color)
        graphics.text(font, GuiTheme.fit(font, row.id, 140), x + w - 150, y + 6, if (ticked || hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_MUTED)
    }

    override fun onRowClick(row: Entry) {
        if (!chosen.remove(row.id) && chosen.size < limit) chosen.add(row.id)
    }

    override fun emptyText(): String = "No matching items."

    /** Escape keeps the changes too: the ticks are the edit. */
    override fun onClose() {
        done(chosen.toList())
        super.onClose()
    }

    companion object {
        private const val MAX_RESULTS = 200
    }
}
