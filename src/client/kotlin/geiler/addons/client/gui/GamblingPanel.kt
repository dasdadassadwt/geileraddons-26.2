package geiler.addons.client.gui

import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.spin.SpinEntry
import geiler.addons.client.spin.SpinWheelRules
import geiler.addons.client.spin.SpinWheelStore
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.lwjgl.glfw.GLFW
import java.util.Locale

/**
 * The entry editor beside every gambling game (`/ga spin`, `/ga roulette`, `/ga plinko`, `/ga coinflip`): names, chances,
 * add, remove and the colour style. All games share one saved list, so editing it in one shows in the others.
 */
internal class GamblingPanel(private val diagnostics: ModuleDiagnostics, private val onChanged: (String) -> Unit) {
    val data = SpinWheelStore.load()
    val entries: MutableList<SpinEntry> get() = data.entries

    private var scroll = 0
    private var editRow = -1
    private var editChance = false
    private var dragTextX = 0
    private var dragTextWidth = 0
    private val field = TextFieldModel(SpinWheelRules.MAX_NAME)

    val editing: Boolean get() = editRow >= 0

    fun pastel(): Boolean = data.style != CLICK_GUI

    fun height(screenHeight: Int): Int = minOf(screenHeight - 20, 260)

    private fun visibleRows(panelH: Int): Int = maxOf(1, (panelH - 66) / ROW)

    /** [highlight] is the entry to outline (or -1) in [highlightColor]; [locked] greys out the buttons while a game runs. */
    fun draw(
        graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, h: Int, mouseX: Int, mouseY: Int,
        locked: Boolean, highlight: Int, highlightColor: Int,
    ) {
        GuiTheme.roundedRectBordered(graphics, x, y, PANEL_W, h, GuiTheme.RADIUS, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, "Entries (${entries.size}/${SpinWheelRules.MAX_ENTRIES})", x + 8, y + 8, GuiTheme.TEXT_PRIMARY)
        val rows = visibleRows(h)
        scroll = scroll.coerceIn(0, maxOf(0, entries.size - rows))
        for (row in 0 until minOf(rows, entries.size - scroll)) {
            val index = scroll + row
            val top = y + 22 + row * ROW
            if (index == highlight) GuiTheme.roundedRectOutline(graphics, x + 4, top - 2, PANEL_W - 8, 18, 4, highlightColor)
            drawField(graphics, font, x + 6, top, NAME_W, index, false, entries[index].name)
            drawField(graphics, font, x + CHANCE_X, top, CHANCE_W, index, true, percent(entries[index].chance))
            button(graphics, font, "x", x + REMOVE_X, top, 14, 14, mouseX, mouseY, locked)
        }
        button(graphics, font, "Add Entry", x + 6, y + h - 40, PANEL_W - 12, 16, mouseX, mouseY, locked)
        button(graphics, font, "Style: ${data.style}", x + 6, y + h - 21, PANEL_W - 12, 16, mouseX, mouseY, locked)
    }

    private fun drawField(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, w: Int, index: Int, chance: Boolean, value: String) {
        val focused = editRow == index && editChance == chance
        // Fill, then outline: a bordered rect would show a solid border colour through the faint card fill.
        GuiTheme.roundedRect(graphics, x, y, w, 14, 3, GuiTheme.CARD_BG)
        GuiTheme.roundedRectOutline(graphics, x, y, w, 14, 3, if (focused) GuiTheme.SELECTION_OUTLINE else GuiTheme.BORDER)
        if (focused) {
            TextFieldInput.draw(graphics, font, field, x + 3, y + 3, w - 6, GuiTheme.TEXT_PRIMARY, SELECTION, true)
        } else {
            graphics.text(font, GuiTheme.fit(font, value, w - 6), x + 3, y + 3, GuiTheme.TEXT_PRIMARY, false)
        }
    }

    private fun button(graphics: GuiGraphicsExtractor, font: Font, label: String, x: Int, y: Int, w: Int, h: Int, mouseX: Int, mouseY: Int, locked: Boolean) {
        val hover = !locked && inside(mouseX.toDouble(), mouseY.toDouble(), x, y, w, h)
        GuiTheme.roundedRect(graphics, x, y, w, h, GuiTheme.RADIUS_SMALL, if (hover) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG)
        graphics.centeredText(font, GuiTheme.fit(font, label, w - 4), x + w / 2, y + (h - font.lineHeight) / 2 + 1,
            if (hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY)
    }

    /** True when the click was on the panel (a control or its background); other clicks are the game's. */
    fun mouseClicked(event: MouseButtonEvent, font: Font, x: Int, y: Int, h: Int): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()
        val rows = visibleRows(h)
        for (row in 0 until minOf(rows, entries.size - scroll)) {
            val index = scroll + row
            val top = y + 22 + row * ROW
            if (inside(mouseX, mouseY, x + 6, top, NAME_W, 14)) return focus(index, false, event, font, x + 9, NAME_W - 6)
            if (inside(mouseX, mouseY, x + CHANCE_X, top, CHANCE_W, 14)) return focus(index, true, event, font, x + CHANCE_X + 3, CHANCE_W - 6)
            if (inside(mouseX, mouseY, x + REMOVE_X, top, 14, 14)) {
                commit()
                SpinWheelRules.remove(entries, index)
                changed("REMOVE")
                return true
            }
        }
        commit()
        if (inside(mouseX, mouseY, x + 6, y + h - 40, PANEL_W - 12, 16)) {
            if (SpinWheelRules.add(entries, "Entry ${entries.size + 1}")) {
                scroll = maxOf(0, entries.size - rows)
                changed("ADD")
            }
            return true
        }
        if (inside(mouseX, mouseY, x + 6, y + h - 21, PANEL_W - 12, 16)) {
            data.style = if (pastel()) CLICK_GUI else PASTEL_STYLE
            SpinWheelStore.save(data)
            diagnostics.event("STYLE ${data.style}")
            onChanged("STYLE")
            return true
        }
        return inside(mouseX, mouseY, x, y, PANEL_W, h)
    }

    private fun focus(index: Int, chance: Boolean, event: MouseButtonEvent, font: Font, textX: Int, textWidth: Int): Boolean {
        if (editRow != index || editChance != chance) {
            commit()
            editRow = index
            editChance = chance
            field.reset(if (chance) percent(entries[index].chance).removeSuffix("%") else entries[index].name)
        }
        dragTextX = textX
        dragTextWidth = textWidth
        TextFieldInput.mousePressed(field, font, event.x(), event.y(), textX, textWidth, event.hasShiftDown())
        return true
    }

    fun mouseDragged(event: MouseButtonEvent, font: Font): Boolean {
        if (editRow < 0 || event.button() != 0) return false
        TextFieldInput.mouseDragged(field, font, event.x(), dragTextX, dragTextWidth)
        return true
    }

    /** Writes the focused field into its entry and drops the focus. */
    fun commit() {
        val index = editRow
        editRow = -1
        val entry = entries.getOrNull(index) ?: return
        if (editChance) {
            val value = field.text.trim().removeSuffix("%").replace(',', '.').toDoubleOrNull() ?: return
            if (!value.isFinite() || entries.size <= 1 || percent(value) == percent(entry.chance)) return
            SpinWheelRules.setChance(entries, index, value)
        } else {
            val name = field.text.trim()
            if (name.isEmpty() || name == entry.name) return
            entry.name = name
        }
        changed(if (editChance) "CHANCE" else "NAME")
    }

    private fun changed(what: String) {
        SpinWheelStore.save(data)
        diagnostics.event("$what entries=${entries.size} chances=${entries.joinToString(",") { percent(it.chance) }}")
        onChanged(what)
    }

    /** True when the key went to the focused field. */
    fun keyPressed(event: KeyEvent): Boolean {
        if (editRow < 0) return false
        when (event.key()) {
            GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_ESCAPE -> commit()
            else -> TextFieldInput.handleKey(field, event, "gambling")
        }
        return true
    }

    fun charTyped(event: CharacterEvent): Boolean {
        if (editRow < 0) return false
        TextFieldInput.handleChar(field, event, "gambling")
        return true
    }

    fun scrolled(scrollY: Double) {
        commit()
        scroll -= Math.signum(scrollY).toInt()
    }

    private fun inside(mouseX: Double, mouseY: Double, x: Int, y: Int, w: Int, h: Int): Boolean =
        mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h

    private fun percent(chance: Double): String = String.format(Locale.ROOT, "%.1f%%", chance)

    companion object {
        const val PANEL_W = 168
        private const val ROW = 17
        private const val NAME_W = 98
        private const val CHANCE_X = 107
        private const val CHANCE_W = 40
        private const val REMOVE_X = 149
        const val PASTEL_STYLE = "Pastel"
        const val CLICK_GUI = "Click GUI"
        private const val SELECTION = 0x804080FF.toInt()

        // Blue, green, yellow, purple.
        val PASTEL = intArrayOf(0xFFA9CDF2.toInt(), 0xFFB6E7B0.toInt(), 0xFFFBEFA3.toInt(), 0xFFD2BBF2.toInt())

        /** The colour of every entry's slice, bucket or face, in entry order. */
        fun colors(entries: List<SpinEntry>, pastel: Boolean): IntArray {
            val panel = GuiTheme.opaque(GuiTheme.PANEL_TOP)
            val palette = if (pastel) PASTEL else intArrayOf(
                GuiTheme.SWITCH_ON, GuiTheme.compositeOver(GuiTheme.CARD_BG, panel), GuiTheme.BUTTON_BG, panel)
            val used = IntArray(entries.size) { palette[it % palette.size] }
            // With 5, 9, ... entries the last would match its neighbour, the first.
            if (entries.size > 1 && (entries.size - 1) % palette.size == 0) used[entries.size - 1] = palette[1]
            return used
        }
    }
}
