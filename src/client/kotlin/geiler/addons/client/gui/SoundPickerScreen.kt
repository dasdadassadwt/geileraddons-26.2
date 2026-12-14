package geiler.addons.client.gui

import geiler.addons.client.module.TextSetting
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.module.impl.SoundHiderModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.registries.BuiltInRegistries
import java.util.Locale

/**
 * Searchable list of every sound: a "Recent" section (the last sounds played, newest first) above the full registry.
 * Clicking a row hands its id back and returns to [parent]; the play button at the end of a row previews it. The one
 * sound picker: Sound Hider's "Add Sound" and every sound-id setting ([forSetting]) open it.
 */
class SoundPickerScreen(
    parent: Screen?,
    heading: String,
    private val recent: List<String>,
    private val taken: Set<String>,
    private val picked: (String) -> Unit,
) : SearchPickerScreen<SoundPickerScreen.Row>(parent, heading, 520, 18, "Search sounds", 96, false) {
    /** A row is either a section heading (id null) or a sound. */
    class Row(val id: String?, val label: String)

    private val all: List<String> = BuiltInRegistries.SOUND_EVENT.keySet().map { it.toString() }.sorted()

    override fun hint(): String = "Click a sound to pick it, the play button to hear it. Escape goes back."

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
        graphics.text(font, GuiTheme.fit(font, (if (added) "✔ " else "") + row.label, w - 16 - PLAY_WIDTH), x + 8, y + 6, color)
        graphics.text(font, PLAY, x + w - PLAY_WIDTH, y + 6, color)
    }

    override fun onRowClick(row: Row) {
        val id = row.id ?: return
        if (clickX >= rowRight() - PLAY_WIDTH - 8) {
            ModuleSounds.play(id)
            return
        }
        picked(id)
        onClose()
    }

    override fun emptyText(): String = "No matching sounds."

    companion object {
        private const val PLAY = "▶"
        private const val PLAY_WIDTH = 16

        /** The id to store for [id]: a value saved without the `minecraft:` namespace stays without it. */
        @JvmStatic
        fun storedId(current: String?, id: String): String =
            if (current != null && !current.contains(':') && id.startsWith("minecraft:")) id.removePrefix("minecraft:") else id

        /** Opens the picker for a sound-id [setting] on top of the current screen; a pick writes the setting and runs [onPicked]. */
        @JvmStatic
        @JvmOverloads
        fun open(setting: TextSetting, onPicked: Runnable = Runnable {}) {
            val current = setting.value()
            open("Pick Sound • ${setting.displayName()}", current) {
                setting.setValue(storedId(current, it))
                onPicked.run()
            }
        }

        /** Opens the picker for any sound-id field (the macro editor's Sound step); [picked] gets the full registry id. */
        @JvmStatic
        fun open(heading: String, current: String, picked: (String) -> Unit) {
            val mc = Minecraft.getInstance()
            mc.gui.setScreen(SoundPickerScreen(mc.gui.screen(), heading, SoundHiderModule.INSTANCE.recent.list(),
                setOf(current.trim(), "minecraft:" + current.trim()), picked))
        }
    }
}
