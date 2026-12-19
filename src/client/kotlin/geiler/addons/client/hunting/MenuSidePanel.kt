package geiler.addons.client.hunting

import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.inventory.SkyblockRarity
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

/**
 * The scrollable panel beside a container screen (Hunting Box Value, Attribute Menu Helper), drawn in the profit tracker
 * look through [PanelStyle]: gold title, amount-first rows with a shard skull, footer lines and cycling links.
 */
class MenuSidePanel {
    /** The rows shown from a list of [total]: where it starts, how many, and how far it can scroll. */
    class Window(val offset: Int, val count: Int, val maxScroll: Int)

    private class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: String, val tooltip: String, val isRow: Boolean = false)

    private var scrollOffset = 0
    private var maxScroll = 0
    private var boundsX0 = 0
    private var boundsY0 = 0
    private var boundsX1 = 0
    private var boundsY1 = 0
    private var hits: List<Hit> = emptyList()
    private var visible = false

    fun resetScroll() {
        scrollOffset = 0
    }

    fun hide() {
        visible = false
        hits = emptyList()
    }

    fun render(
        screen: AbstractContainerScreen<*>,
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        title: String,
        rows: List<PanelStyle.Row>,
        footer: List<String>,
        links: List<PanelStyle.Link>,
        rowTooltips: ((PanelStyle.Row) -> String)? = null,
        interactiveRows: Boolean = false,
    ) {
        val access = screen as AbstractContainerScreenAccess
        val font = Minecraft.getInstance().font
        val widthOf = PanelStyle.widthOf(font)
        val topPos = access.`geileraddons$getTopPos`().coerceAtLeast(4)
        val availHeight = (graphics.guiHeight() - topPos - 6).coerceAtLeast(60)
        val rowH = if (rows.any { it.icon != null }) PanelStyle.ICON_ROW else PanelStyle.LINE
        // One line is kept for the scroll note whether or not it is needed, so the panel does not jump.
        val fixed = PanelStyle.ROWS_Y + 1 + (footer.size + 1) * PanelStyle.LINE + 2 + links.size * PanelStyle.LINE
        val win = window(rows.size, slots(availHeight, fixed, rowH), scrollOffset)
        scrollOffset = win.offset
        maxScroll = win.maxScroll
        val shown = rows.subList(win.offset, win.offset + win.count)
        val lines = ArrayList<String>(footer.size + 1)
        if (maxScroll > 0) {
            val up = if (win.offset > 0) "▲ " else ""
            val down = if (win.offset < maxScroll) " ▼" else ""
            lines += "§7$up${win.offset + 1}-${win.offset + win.count} of ${rows.size} (scroll)$down"
        }
        lines.addAll(footer)
        var linkWidth = 0
        for (link in links) linkWidth = maxOf(linkWidth, 1 + widthOf(link.label) + widthOf(link.value))

        // Columns come from every row so the panel keeps its width while scrolling; heights come from the shown rows.
        val cols = PanelStyle.layout(rows, title, "", lines, linkWidth, 0, widthOf)
        val vertical = PanelStyle.layout(shown, title, "", lines, linkWidth, links.size, widthOf)
        val layout = PanelStyle.Layout(cols.nameX, cols.valueRight, vertical.footerY, vertical.controlsY, cols.width, vertical.height, cols.rowH, cols.iconW)

        val x = (access.`geileraddons$getLeftPos`() - layout.width - 4).coerceAtLeast(2)
        val y = topPos
        boundsX0 = x
        boundsY0 = y
        boundsX1 = x + layout.width
        boundsY1 = y + layout.height
        visible = true

        val found = ArrayList<Hit>(links.size + if (interactiveRows || rowTooltips != null) shown.size else 0)
        var hovered: Hit? = null

        PanelStyle.drawTitle(graphics, font, x, y, title)
        var rowY = PanelStyle.ROWS_Y
        for (row in shown) {
            val rowOver = if ((interactiveRows || rowTooltips != null) && row.id.isNotEmpty()) {
                val tip = rowTooltips?.invoke(row) ?: ""
                val area = Hit(x, y + rowY - 1, x + layout.width, y + rowY + layout.rowH - 1, row.id, tip, isRow = true)
                found.add(area)
                val over = mouseX >= area.x0 && mouseX < area.x1 && mouseY >= area.y0 && mouseY < area.y1
                if (over) hovered = area
                over
            } else {
                false
            }
            PanelStyle.drawRow(graphics, font, x, y, row, layout, rowY, rowOver && interactiveRows)
            rowY += layout.rowH
        }
        var lineY = layout.footerY
        for (text in lines) {
            graphics.text(font, text, x + 1, y + lineY, PanelStyle.WHITE)
            lineY += PanelStyle.LINE
        }

        var linkY = layout.controlsY
        for (link in links) {
            val valueX = PanelStyle.drawLabel(graphics, font, x, y, link.label, 1, linkY)
            val area = Hit(x + valueX, y + linkY - 1, x + valueX + font.width(link.value), y + linkY + PanelStyle.LINE, link.action, link.tooltip)
            found.add(area)
            val over = mouseX >= area.x0 && mouseX < area.x1 && mouseY >= area.y0 && mouseY < area.y1
            if (over) hovered = area
            PanelStyle.drawLink(graphics, font, x, y, link.value, valueX, linkY, if (over) PanelStyle.HOVER else PanelStyle.WHITE, true)
            linkY += PanelStyle.LINE
        }
        hits = found

        val over = hovered
        if (over != null && over.tooltip.isNotEmpty()) {
            val tipLines = over.tooltip.split('\n')
            val tipW = tipLines.maxOf { font.width(it) }
            val tipH = tipLines.size * PanelStyle.LINE
            val tx = over.x0.coerceAtMost((graphics.guiWidth() - tipW - 8).coerceAtLeast(4))
            val ty = (over.y1 + 3).coerceAtMost((graphics.guiHeight() - tipH - 6).coerceAtLeast(4))
            if (tipLines.size == 1) {
                PanelStyle.drawTooltip(graphics, font, 0, 0, tx, ty, over.tooltip)
            } else {
                val bg = 0xF0170B1F.toInt()
                graphics.fill(tx - 3, ty - 2, tx + tipW + 3, ty + tipH + 1, bg)
                for ((idx, t) in tipLines.withIndex()) {
                    graphics.text(font, t, tx, ty + idx * PanelStyle.LINE, PanelStyle.WHITE)
                }
            }
        }
    }

    fun onMouseClick(
        mouseX: Double,
        mouseY: Double,
        button: Int,
        onRowClick: ((id: String, button: Int) -> Boolean)? = null,
        onAction: (String) -> Boolean,
    ): Boolean {
        if (!visible) return false
        val hit = hits.lastOrNull { mouseX >= it.x0 && mouseX < it.x1 && mouseY >= it.y0 && mouseY < it.y1 } ?: return false
        if (hit.isRow) return onRowClick?.invoke(hit.action, button) ?: false
        if (button != 0) return false
        return onAction(hit.action)
    }

    fun onMouseScroll(mouseX: Double, mouseY: Double, vertical: Double): Boolean {
        if (!visible || vertical == 0.0 || maxScroll <= 0) return false
        if (mouseX < boundsX0 || mouseX >= boundsX1 || mouseY < boundsY0 || mouseY >= boundsY1) return false
        scrollOffset = (scrollOffset + if (vertical < 0) 1 else -1).coerceIn(0, maxScroll)
        return true
    }

    companion object {
        /** Rows shown from [total] with [slots] free: all of them when they fit, else one slot less for the scroll note. */
        @JvmStatic
        fun window(total: Int, slots: Int, offset: Int): Window {
            if (total <= slots) return Window(0, total.coerceAtLeast(0), 0)
            val count = (slots - 1).coerceAtLeast(1)
            val maxScroll = (total - count).coerceAtLeast(0)
            return Window(offset.coerceIn(0, maxScroll), count, maxScroll)
        }

        /** How many rows of [rowHeight] fit in [availHeight] after [fixedHeight]; at least one. */
        @JvmStatic
        fun slots(availHeight: Int, fixedHeight: Int, rowHeight: Int): Int = ((availHeight - fixedHeight) / rowHeight).coerceAtLeast(1)

        fun rarityArgb(rarity: String?): Int {
            val found = SkyblockRarity.entries.firstOrNull { it.display.equals(rarity, ignoreCase = true) } ?: SkyblockRarity.COMMON
            return 0xFF000000.toInt() or found.color(true)
        }
    }
}
