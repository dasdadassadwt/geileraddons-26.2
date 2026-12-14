package geiler.addons.client.gui

import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.sign

/**
 * The one searchable picker: a themed panel with a heading, a hint line, a search box, a scrolling list of rows and an
 * optional Done button. The item, mob and sound pickers only say what the rows are and what a click does.
 *
 * @param showDone true adds a Done button and a taller list gap; each picker then ends the pick in [onClose].
 */
abstract class SearchPickerScreen<R : Any>(
    protected val parent: Screen?,
    private val heading: String,
    private val panelWidth: Int,
    private val rowHeight: Int,
    private val searchLabel: String,
    private val searchMaxLength: Int,
    private val showDone: Boolean,
) : Screen(Component.literal(heading)) {
    protected lateinit var search: EditBox
    protected var filter = ""
    private var scroll = 0

    /** The x of the click that [onRowClick] is handling, so a picker can tell a row's button from the row. */
    protected var clickX = 0
        private set
    private var panel = GuiRect(0, 0, 0, 0)

    /** The line under the heading. */
    protected abstract fun hint(): String

    /** The rows for the current [filter], in display order. */
    protected abstract fun rows(): List<R>

    /** Draws one row inside the list: [x] and [w] are the list's, [y] the row's top. */
    protected abstract fun drawRow(graphics: GuiGraphicsExtractor, row: R, x: Int, y: Int, w: Int, hover: Boolean)

    /** A left click on [row]. */
    protected abstract fun onRowClick(row: R)

    /** Text shown in place of the list while the rows cannot be built yet (a repository still loading), else null. */
    protected open fun status(): String? = null

    protected abstract fun emptyText(): String

    /** Runs when the Done button is clicked; only used with [showDone]. */
    protected open fun onDone() = onClose()

    protected open fun onOpen() {}

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        onOpen()
        panel = panelBounds()
        search = EditBox(font, panel.x + 10, panel.y + 34, panel.w - 20, 18, Component.literal(searchLabel))
        search.setMaxLength(searchMaxLength)
        search.setValue(filter)
        search.setResponder { value ->
            filter = value
            scroll = 0
        }
        addRenderableWidget(search)
        setInitialFocus(search)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        panel = panelBounds()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        GuiTheme.roundedRectBordered(graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, GuiTheme.fit(font, heading, panel.w - 20), panel.x + 10, panel.y + 9, GuiTheme.TEXT_PRIMARY)
        graphics.text(font, GuiTheme.fit(font, hint(), panel.w - 20), panel.x + 10, panel.y + 21, GuiTheme.TEXT_MUTED)
        val view = viewRect()
        val status = status()
        if (status != null) {
            graphics.text(font, status, view.x + 8, view.y + 8, GuiTheme.TEXT_MUTED)
        } else {
            val visible = rows()
            val count = maxOf(1, view.h / rowHeight)
            scroll = scroll.coerceIn(0, maxOf(0, visible.size - count))
            graphics.enableScissor(view.x, view.y, view.x + view.w, view.y + view.h)
            for (index in scroll until minOf(visible.size, scroll + count)) {
                val y = view.y + (index - scroll) * rowHeight
                val hover = mouseX >= view.x && mouseX < view.x + view.w && mouseY >= y && mouseY < y + rowHeight
                drawRow(graphics, visible[index], view.x, y, view.w, hover)
            }
            graphics.disableScissor()
            if (visible.isEmpty()) graphics.text(font, emptyText(), view.x + 8, view.y + 8, GuiTheme.TEXT_MUTED)
        }
        if (showDone) {
            val button = doneRect()
            val hoverDone = button.contains(mouseX, mouseY)
            GuiTheme.roundedRect(graphics, button.x, button.y, button.w, button.h, GuiTheme.RADIUS_SMALL,
                if (hoverDone) GuiTheme.CATEGORY_SELECTED else GuiTheme.CATEGORY_HOVER)
            graphics.text(font, "Done", button.x + (button.w - font.width("Done")) / 2, button.y + 5,
                if (hoverDone) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY)
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    /** The row background the pickers share: the selected colour for a ticked row, the hover colour otherwise. */
    protected fun highlightRow(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, ticked: Boolean, hover: Boolean) {
        if (!ticked && !hover) return
        GuiTheme.roundedRect(graphics, x, y, w - 4, rowHeight - 1, GuiTheme.RADIUS_SMALL,
            if (ticked) GuiTheme.CATEGORY_SELECTED else GuiTheme.CATEGORY_HOVER)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = event.x().toInt()
        val y = event.y().toInt()
        if (showDone && event.button() == 0 && doneRect().contains(x, y)) {
            onDone()
            return true
        }
        val view = viewRect()
        if (event.button() == 0 && view.contains(x, y)) {
            clickX = x
            rows().getOrNull(scroll + (y - view.y) / rowHeight)?.let { onRowClick(it) }
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        scroll = maxOf(0, scroll - sign(scrollY).toInt() * 3)
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    /** The right edge of the list, where a row's trailing button sits. */
    protected fun rowRight(): Int = viewRect().let { it.x + it.w }

    private fun panelBounds(): GuiRect {
        val w = minOf(panelWidth, maxOf(1, width - 20))
        val h = minOf(430, maxOf(1, height - 20))
        return GuiRect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun viewRect(): GuiRect = GuiRect(panel.x + 8, panel.y + 58, panel.w - 16, panel.h - if (showDone) 92 else 66)

    private fun doneRect(): GuiRect = GuiRect(panel.x + panel.w - 90, panel.y + panel.h - 28, 80, 18)
}
