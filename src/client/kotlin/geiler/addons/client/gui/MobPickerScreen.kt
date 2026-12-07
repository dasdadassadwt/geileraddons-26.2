package geiler.addons.client.gui

import geiler.addons.client.macros.killer.MobIds
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.MobCategory
import java.util.Locale

/**
 * Searchable multi-select over every mob type in the entity registry (no items, projectiles or the like). Clicking a
 * row ticks or unticks it; Done (or Escape) hands back the ticked type ids, e.g. `minecraft:zombie`.
 */
class MobPickerScreen(
    parent: Screen?,
    heading: String,
    initial: List<String>,
    private val done: (List<String>) -> Unit,
) : SearchPickerScreen<MobPickerScreen.Option>(parent, heading, 520, 20, "Search mobs", 64, true) {
    class Option(val id: String, val label: String)

    private val chosen = LinkedHashSet(initial)
    private val options: List<Option> = BuiltInRegistries.ENTITY_TYPE
        .filter { it.category != MobCategory.MISC }
        .map { BuiltInRegistries.ENTITY_TYPE.getKey(it).toString() }
        .map { Option(it, MobIds.label(it)) }
        .sortedBy { it.label.lowercase(Locale.ROOT) }

    override fun hint(): String = "Click to tick mobs (${chosen.size} ticked). None ticked = every mob."

    /** Ticked mobs first, then the rest; a search matches the name or the id. */
    override fun rows(): List<Option> {
        val needle = filter.trim().lowercase(Locale.ROOT)
        val matching = if (needle.isEmpty()) options
        else options.filter { it.label.lowercase(Locale.ROOT).contains(needle) || it.id.contains(needle) }
        return matching.sortedByDescending { it.id in chosen }
    }

    override fun drawRow(graphics: GuiGraphicsExtractor, row: Option, x: Int, y: Int, w: Int, hover: Boolean) {
        val ticked = row.id in chosen
        highlightRow(graphics, x, y, w, ticked, hover)
        val color = if (ticked || hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY
        graphics.text(font, GuiTheme.fit(font, (if (ticked) "✔ " else "") + row.label, w - 170), x + 8, y + 6, color)
        graphics.text(font, GuiTheme.fit(font, row.id, 140), x + w - 150, y + 6, if (ticked || hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_MUTED)
    }

    override fun onRowClick(row: Option) {
        if (!chosen.remove(row.id)) chosen.add(row.id)
    }

    override fun emptyText(): String = "No matching mobs."

    /** Escape keeps the changes too: the ticks are the edit. */
    override fun onClose() {
        done(chosen.toList())
        super.onClose()
    }
}
