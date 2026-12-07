package geiler.addons.client.gui

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.registries.BuiltInRegistries
import java.util.Locale

/**
 * Searchable list of every sound: a "Recent" section (the last sounds played, newest first) above the full registry.
 * Clicking a row hands its id back and returns to [parent]. A [SearchPickerScreen] like the mob and item pickers.
 */
class SoundPickerScreen(
    parent: Screen?,
    private val recent: List<String>,
    private val taken: Set<String>,
    private val picked: (String) -> Unit,
) : SearchPickerScreen<SoundPickerScreen.Row>(parent, "Add Sound", 520, 18, "Search sounds", 96, false) {
    /** A row is either a section heading (id null) or a sound. */
    class Row(val id: String?, val label: String)

    private val all: List<String> = BuiltInRegistries.SOUND_EVENT.keySet().map { it.toString() }.sorted()

    override fun hint(): String = "Click a sound to add it. Escape goes back."

    override fun rows(): List<Row> {
        val needle = filter.trim().lowercase(Locale.ROOT)
        fun matches(id: String) = needle.isEmpty() || id.contains(needle)
        val out = ArrayList<Row>()
        val recentHits = recent.filter(::matches)
        if (recentHits.isNotEmpty()) {
            out += Row(null, "Recent")
            recentHits.forEach { out += Row(it, it) }
            out += Row(null, "All sounds")
        }
        all.filter(::matches).forEach { out += Row(it, it) }
        return out
    }

    override fun drawRow(graphics: GuiGraphicsExtractor, row: Row, x: Int, y: Int, w: Int, hover: Boolean) {
        if (row.id == null) {
            graphics.text(font, row.label, x + 4, y + 6, GuiTheme.TEXT_SECONDARY)
            return
        }
        val added = row.id in taken
        highlightRow(graphics, x, y, w, false, hover)
        val color = if (hover) GuiTheme.TEXT_ON_ACCENT else if (added) GuiTheme.TEXT_MUTED else GuiTheme.TEXT_PRIMARY
        graphics.text(font, GuiTheme.fit(font, (if (added) "✔ " else "") + row.label, w - 16), x + 8, y + 6, color)
    }

    override fun onRowClick(row: Row) {
        val id = row.id ?: return
        picked(id)
        onClose()
    }

    override fun emptyText(): String = "No matching sounds."
}
