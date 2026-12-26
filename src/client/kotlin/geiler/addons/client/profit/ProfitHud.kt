package geiler.addons.client.profit

import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudFrameMemo
import geiler.addons.client.hud.HudManager
import geiler.addons.client.hud.PanelStyle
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
class ProfitHud(private val module: ProfitPanelSource, private val hudId: String) : HudElement {
    class Panel(val title: String, val rows: List<PanelStyle.Row>, val offset: Int, val others: String, val footer: List<String>)

    private class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: String, val tooltip: String = "")

    private var offset = 0
    private var hits: List<Hit> = emptyList()
    private var confirmUntilMs = 0L

    private val memo = HudFrameMemo(build = { module.panel(controlsOpen(), offset) })

    override fun id(): String = hudId

    override fun displayName(): String = module.hudName()

    override fun module(): Module = module.hudModule()

    override fun editorListed(): Boolean = module.editorListed()

    override fun hudIslands(): Set<Island> = module.hudIslands()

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

    private fun layout(font: Font, panel: Panel, open: Boolean): PanelStyle.Layout {
        val extraRows = if (open) module.extraControlRows() else emptyList()
        var extraMinWidth = 0
        if (open) {
            extraMinWidth = maxOf(font.width("Price: ${module.common.price.value()}  View: ${module.common.view.value()}"), font.width("Resume  Click again to reset"))
            for (row in extraRows) {
                var rowWidth = 1 + font.width(row.label)
                for ((idx, opt) in row.options.withIndex()) {
                    if (idx > 0) rowWidth += PanelStyle.OPTION_GAP
                    rowWidth += font.width(opt.text)
                }
                extraMinWidth = maxOf(extraMinWidth, rowWidth)
            }
        }
        val controlLines = if (!open) 0 else maxOf(2, 1 + extraRows.size + if (module.common.view.value() == ProfitRules.SESSION) 1 else 0)
        return PanelStyle.layout(panel.rows, panel.title, panel.others, panel.footer, extraMinWidth, controlLines, PanelStyle.widthOf(font))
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

        PanelStyle.drawTitle(graphics, font, x, y, panel.title)

        var row = PanelStyle.ROWS_Y
        for (item in panel.rows) {
            val over = open && hit(0, row, width, row + layout.rowH, ROW + item.id)
            PanelStyle.drawRow(graphics, font, x, y, item, layout, row, over)
            row += layout.rowH
        }
        if (panel.others.isNotEmpty()) graphics.text(font, panel.others, x + layout.nameX, y + row, PanelStyle.WHITE)
        var line = layout.footerY
        for (text in panel.footer) {
            graphics.text(font, text, x + 1, y + line, PanelStyle.WHITE)
            line += PanelStyle.LINE
        }

        fun link(text: String, lx: Int, ly: Int, argb: Int, action: String, underline: Boolean = true, tooltip: String = ""): Int {
            val over = hit(lx, ly - 1, lx + font.width(text), ly + PanelStyle.LINE, action, tooltip)
            return PanelStyle.drawLink(graphics, font, x, y, text, lx, ly, if (over) PanelStyle.HOVER else argb, underline || over)
        }

        if (open) {
            var rowY = layout.controlsY
            var at = link(module.common.price.value(), PanelStyle.drawLabel(graphics, font, x, y, "Price: ", 1, rowY), rowY, PanelStyle.WHITE, PRICE)
            link(module.common.view.value(), PanelStyle.drawLabel(graphics, font, x, y, "View: ", at + 8, rowY), rowY, PanelStyle.WHITE, VIEW)
            rowY += PanelStyle.LINE
            for (extraRow in module.extraControlRows()) {
                var ox = PanelStyle.drawLabel(graphics, font, x, y, extraRow.label, 1, rowY)
                for ((idx, opt) in extraRow.options.withIndex()) {
                    if (idx > 0) ox += PanelStyle.OPTION_GAP
                    val argb = if (opt.active) PanelStyle.GOLD else PanelStyle.GRAY
                    ox = link(opt.text, ox, rowY, argb, opt.action, underline = opt.active, tooltip = opt.tooltip)
                }
                rowY += PanelStyle.LINE
            }
            if (module.common.view.value() == ProfitRules.SESSION) {
                var sx = 1
                if (module.supportsPause()) {
                    val paused = module.ledger.clock.paused
                    sx = link(if (paused) "Resume" else "Pause", sx, rowY, if (paused) PanelStyle.GREEN else PanelStyle.WHITE, PAUSE) + 10
                }
                val confirming = System.currentTimeMillis() < confirmUntilMs
                link(if (confirming) "Click again to reset" else "Reset session", sx, rowY, PanelStyle.RED, RESET)
            }
        }
        val over = hovered
        val tip = when {
            over == null -> null
            over.action == PRICE -> "Click for ${ProfitRules.next(ProfitRules.PRICE_MODES, module.common.price.value())}"
            over.action == VIEW -> "Click for ${ProfitRules.next(module.common.views, module.common.view.value())}"
            over.action.startsWith(ROW) -> "Click: hide or show. Ctrl+click: remove."
            over.tooltip.isNotEmpty() -> over.tooltip
            else -> null
        }
        if (tip != null && over != null) {
            // Row hints go under the panel so they never cover the next row.
            val ty = if (over.action.startsWith(ROW)) layout.height + 3 else over.y1 + 3
            val tx = if (over.action.startsWith(ROW)) 1 else over.x0
            PanelStyle.drawTooltip(graphics, font, x, y, tx, ty, tip)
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
                common.view.setValue(ProfitRules.next(common.views, common.view.value()))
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
        if (!controlsOpen() || amount == 0.0 || localY < PanelStyle.ROWS_Y || localY >= PanelStyle.ROWS_Y + memo.get().rows.size * PanelStyle.LINE) return false
        offset = maxOf(0, offset + if (amount < 0) 1 else -1)
        memo.invalidate()
        return true
    }

    private fun sample(): Panel = Panel(
        module.fallbackTitle,
        listOf(
            PanelStyle.Row("A", "1x", "Mythic Drop", 0xFFFF55FF.toInt(), "3.20M", false),
            PanelStyle.Row("B", "1,240x", "Enchanted Item", 0xFF55FF55.toInt(), "2.40M", false),
            PanelStyle.Row("C", "5,310x", "Common Item", 0xFFFFFFFF.toInt(), "190.0k", false),
        ),
        0, "§7+3 others: §6171.0k",
        listOf("§6Profit: 5.96M §7(8.92M/h)", "§7Session: 40m 05s"),
    )

    private companion object {
        const val CONFIRM_MS = 3_000L
        const val PRICE = "price"
        const val VIEW = "view"
        const val PAUSE = "pause"
        const val RESET = "reset"
        const val ROW = "row:"
    }
}
