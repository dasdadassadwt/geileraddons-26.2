package geiler.addons.client.profit

import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudFrameMemo
import geiler.addons.client.hud.HudManager
import geiler.addons.client.location.Island
import geiler.addons.client.module.Module
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

/**
 * The profit panel: no background, a big activity header, amount-first rows in rarity colors and a
 * footer, packed to its content. While chat or an inventory is open it adds the clickable price and view texts, pause
 * and reset below the footer, and rows can be scrolled, hidden (click) or removed (Ctrl+click). Its position is a
 * fraction of the whole screen, so it does not move as it grows until it meets an edge.
 */
class ProfitHud(private val module: ProfitTrackerModule, private val hudId: String) : HudElement {
    class Row(val id: String, val amount: String, val name: String, val argb: Int, val value: String, val hidden: Boolean)

    class Panel(val title: String, val rows: List<Row>, val offset: Int, val others: String, val footer: List<String>)

    class ControlOption(val text: String, val action: String, val active: Boolean, val tooltip: String = "")

    class ControlRow(val label: String, val options: List<ControlOption>)

    private class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: String, val tooltip: String = "")

    private var offset = 0
    private var hits: List<Hit> = emptyList()
    private var confirmUntilMs = 0L

    private val memo = HudFrameMemo(build = { module.panel(controlsOpen(), offset) })

    override fun id(): String = hudId

    override fun displayName(): String = module.name()

    override fun module(): Module = module

    override fun hudIslands(): Set<Island> = module.islands()

    override fun drawsOverScreens(): Boolean = true

    override fun visible(): Boolean = module.shown(System.currentTimeMillis())

    override fun previewMode(): String = if (visible()) "live" else "sample"

    private fun shownPanel(): Panel = if (visible()) memo.get() else sample()

    override fun width(font: Font?): Int = layout(font!!, shownPanel(), controlsOpen()).width

    override fun height(font: Font?): Int = layout(font!!, shownPanel(), controlsOpen()).height

    override fun previewWidth(font: Font?): Int = layout(font!!, shownPanel(), false).width

    override fun previewHeight(font: Font?): Int = layout(font!!, shownPanel(), false).height

    // No reserved size: reserving one kept the panel away from the right and bottom edges.
    override fun anchorWidth(font: Font?, preview: Boolean): Int = 0

    override fun anchorHeight(font: Font?, preview: Boolean): Int = 0

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        val panel = memo.get()
        offset = if (controlsOpen()) panel.offset else 0
        draw(graphics, font, x, y, panel, controlsOpen())
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        draw(graphics, font, x, y, shownPanel(), false)
    }

    private fun controlsOpen(): Boolean {
        val screen = Minecraft.getInstance().gui.screen()
        return screen is ChatScreen || screen is AbstractContainerScreen<*>
    }

    /** Column positions and size of [panel]: amounts, then names, then a value column right after the longest name. */
    private class Layout(val nameX: Int, val valueRight: Int, val footerY: Int, val controlsY: Int, val width: Int, val height: Int)

    private fun layout(font: Font, panel: Panel, open: Boolean): Layout {
        val nameX = (panel.rows.maxOfOrNull { font.width(it.amount) } ?: 0) + GAP
        val nameWidth = minOf(MAX_NAME, panel.rows.maxOfOrNull { font.width(it.name) } ?: 0)
        val valueRight = if (panel.rows.isEmpty()) 0 else nameX + nameWidth + 2 * GAP + panel.rows.maxOf { font.width(it.value) }
        val footerY = ROWS_Y + (panel.rows.size + if (panel.others.isEmpty()) 0 else 1) * LINE + 1
        val controlsY = footerY + panel.footer.size * LINE + 2
        var width = maxOf(valueRight, (font.width(panel.title) * TITLE_SCALE).toInt() + 4, panel.footer.maxOfOrNull { font.width(it) } ?: 0)
        if (panel.others.isNotEmpty()) width = maxOf(width, nameX + font.width(panel.others))
        val extraRows = if (open) module.extraControlRows() else emptyList()
        if (open) {
            width = maxOf(width, font.width("Price: ${module.common.price.value()}  View: ${module.common.view.value()}"), font.width("Resume  Click again to reset"))
            for (row in extraRows) {
                var rowWidth = 1 + font.width(row.label)
                for ((idx, opt) in row.options.withIndex()) {
                    if (idx > 0) rowWidth += OPTION_GAP
                    rowWidth += font.width(opt.text)
                }
                width = maxOf(width, rowWidth)
            }
        }
        val controlLines = if (!open) 0 else maxOf(2, 1 + extraRows.size + if (module.common.view.value() == ProfitRules.SESSION) 1 else 0)
        return Layout(nameX, valueRight, footerY, controlsY, width + 2, controlsY + controlLines * LINE)
    }

    private fun draw(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, panel: Panel, open: Boolean) {
        val layout = layout(font, panel, open)
        val width = layout.width
        val mouse = if (open) mouseLocal(font) else null
        val found = ArrayList<Hit>()
        var hovered: Hit? = null
        fun hit(x0: Int, y0: Int, x1: Int, y1: Int, action: String, tooltip: String = ""): Boolean {
            val area = Hit(x0, y0, x1, y1, action, tooltip)
            found.add(area)
            val over = mouse != null && mouse.first >= x0 && mouse.first < x1 && mouse.second >= y0 && mouse.second < y1
            if (over) hovered = area
            return over
        }

        graphics.pose().pushMatrix()
        graphics.pose().translate((x + 1).toFloat(), y.toFloat())
        graphics.pose().scale(TITLE_SCALE, TITLE_SCALE)
        graphics.text(font, panel.title, 0, 1, GOLD)
        graphics.pose().popMatrix()

        var row = ROWS_Y
        for (item in panel.rows) {
            val over = open && hit(0, row, width, row + LINE, ROW + item.id)
            if (over) graphics.fill(x, y + row - 1, x + width, y + row + LINE - 1, 0x30FFFFFF)
            val strike = if (item.hidden) "§m" else ""
            graphics.text(font, item.amount, x + layout.nameX - GAP - font.width(item.amount) + 1, y + row, GRAY)
            val name = geiler.addons.client.gui.GuiTheme.fit(font, item.name, MAX_NAME)
            graphics.text(font, strike + name, x + layout.nameX, y + row, if (item.hidden) HIDDEN else item.argb)
            graphics.text(font, strike + item.value, x + layout.valueRight - font.width(item.value), y + row, if (item.hidden) HIDDEN else GOLD)
            row += LINE
        }
        if (panel.others.isNotEmpty()) graphics.text(font, panel.others, x + layout.nameX, y + row, WHITE)
        var line = layout.footerY
        for (text in panel.footer) {
            graphics.text(font, text, x + 1, y + line, WHITE)
            line += LINE
        }

        fun link(text: String, lx: Int, ly: Int, argb: Int, action: String, underline: Boolean = true, tooltip: String = ""): Int {
            val w = font.width(text)
            val over = hit(lx, ly - 1, lx + w, ly + LINE, action, tooltip)
            val color = if (over) HOVER else argb
            graphics.text(font, text, x + lx, y + ly, color)
            if (underline || over) graphics.fill(x + lx, y + ly + 9, x + lx + w, y + ly + 10, color)
            return lx + w
        }

        fun label(text: String, lx: Int, ly: Int): Int {
            graphics.text(font, text, x + lx, y + ly, GRAY)
            return lx + font.width(text)
        }

        if (open) {
            var rowY = layout.controlsY
            var at = link(module.common.price.value(), label("Price: ", 1, rowY), rowY, WHITE, PRICE)
            link(module.common.view.value(), label("View: ", at + 8, rowY), rowY, WHITE, VIEW)
            rowY += LINE
            for (extraRow in module.extraControlRows()) {
                var ox = label(extraRow.label, 1, rowY)
                for ((idx, opt) in extraRow.options.withIndex()) {
                    if (idx > 0) ox += OPTION_GAP
                    val argb = if (opt.active) GOLD else GRAY
                    ox = link(opt.text, ox, rowY, argb, opt.action, underline = opt.active, tooltip = opt.tooltip)
                }
                rowY += LINE
            }
            if (module.common.view.value() == ProfitRules.SESSION) {
                var sx = 1
                if (module.supportsPause()) {
                    val paused = module.ledger.clock.paused
                    sx = link(if (paused) "Resume" else "Pause", sx, rowY, if (paused) GREEN else WHITE, PAUSE) + 10
                }
                val confirming = System.currentTimeMillis() < confirmUntilMs
                link(if (confirming) "Click again to reset" else "Reset session", sx, rowY, RED, RESET)
            }
        }
        val over = hovered
        val tip = when {
            over == null -> null
            over.action == PRICE -> "Click for ${ProfitRules.next(ProfitRules.PRICE_MODES, module.common.price.value())}"
            over.action == VIEW -> "Click for ${ProfitRules.next(ProfitRules.VIEWS, module.common.view.value())}"
            over.action.startsWith(ROW) -> "Click: hide or show. Ctrl+click: remove."
            over.tooltip.isNotEmpty() -> over.tooltip
            else -> null
        }
        if (tip != null && over != null) {
            // Row hints go under the panel so they never cover the next row.
            val ty = if (over.action.startsWith(ROW)) layout.height + 3 else over.y1 + 3
            val tx = if (over.action.startsWith(ROW)) 1 else over.x0
            graphics.fill(x + tx - 3, y + ty - 3, x + tx + font.width(tip) + 3, y + ty + 11, 0xF0170B1F.toInt())
            graphics.text(font, tip, x + tx, y + ty, WHITE)
        }
        hits = found
    }

    private fun mouseLocal(font: Font): Pair<Double, Double> {
        val mc = Minecraft.getInstance()
        val scale = HudManager.scale(this).toDouble()
        val x = HudManager.x(this, font, mc.window.guiScaledWidth)
        val y = HudManager.y(this, font, mc.window.guiScaledHeight)
        return (mc.mouseHandler.getScaledXPos(mc.window) - x) / scale to (mc.mouseHandler.getScaledYPos(mc.window) - y) / scale
    }

    override fun mouseClicked(localX: Double, localY: Double, button: Int): Boolean {
        if (button != 0 || !controlsOpen()) return false
        val action = hits.lastOrNull { localX >= it.x0 && localX < it.x1 && localY >= it.y0 && localY < it.y1 }?.action ?: return false
        val now = System.currentTimeMillis()
        val common = module.common
        when {
            action == PRICE -> common.price.setValue(ProfitRules.next(ProfitRules.PRICE_MODES, common.price.value()))
            action == VIEW -> {
                common.view.setValue(ProfitRules.next(ProfitRules.VIEWS, common.view.value()))
                confirmUntilMs = 0L
                offset = 0
            }
            action == PAUSE -> if (module.ledger.clock.paused) module.ledger.resume(now) else module.ledger.pause(now)
            action == RESET -> if (now < confirmUntilMs) {
                module.resetShownSession()
                confirmUntilMs = 0L
            } else {
                confirmUntilMs = now + CONFIRM_MS
            }
            action.startsWith(ROW) -> {
                val id = action.removePrefix(ROW)
                if (Minecraft.getInstance().hasControlDown()) module.removeItem(common.view.value(), id) else module.ledger.toggleHidden(id)
            }
            else -> {
                if (!module.onExtraControlClick(action)) return false
                confirmUntilMs = 0L
                offset = 0
            }
        }
        module.panelEvent("CLICK action=${action.take(56)} price=${common.price.value()} view=${common.view.value()} paused=${module.ledger.clock.paused}")
        memo.invalidate()
        return true
    }

    override fun mouseScrolled(localX: Double, localY: Double, amount: Double): Boolean {
        if (!controlsOpen() || amount == 0.0 || localY < ROWS_Y || localY >= ROWS_Y + memo.get().rows.size * LINE) return false
        offset = maxOf(0, offset + if (amount < 0) 1 else -1)
        memo.invalidate()
        return true
    }

    private fun sample(): Panel = Panel(
        module.fallbackTitle,
        listOf(
            Row("A", "1x", "Mythic Drop", 0xFFFF55FF.toInt(), "3.20M", false),
            Row("B", "1,240x", "Enchanted Item", 0xFF55FF55.toInt(), "2.40M", false),
            Row("C", "5,310x", "Common Item", 0xFFFFFFFF.toInt(), "190.0k", false),
        ),
        0, "§7+3 others: §6171.0k",
        listOf("§6Profit: 5.96M §7(8.92M/h)", "§7Session: 40m 05s"),
    )

    private companion object {
        const val TITLE_SCALE = 1.5f
        const val LINE = 10
        const val ROWS_Y = 22
        const val GAP = 4
        const val OPTION_GAP = 4
        const val MAX_NAME = 170
        const val CONFIRM_MS = 3_000L
        const val GOLD = 0xFFFFC915.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val GRAY = 0xFFAAAAAA.toInt()
        const val HIDDEN = 0xFF8A8A8A.toInt()
        const val HOVER = 0xFFFFFF80.toInt()
        const val GREEN = 0xFF55FF55.toInt()
        const val RED = 0xFFFF7B7B.toInt()
        const val PRICE = "price"
        const val VIEW = "view"
        const val PAUSE = "pause"
        const val RESET = "reset"
        const val ROW = "row:"
    }
}
