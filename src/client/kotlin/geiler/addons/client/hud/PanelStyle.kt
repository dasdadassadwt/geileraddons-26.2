package geiler.addons.client.hud

import geiler.addons.client.gui.GuiTheme
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack

/**
 * The look shared by the profit trackers, the Attribute Menu and Hunting Box panels and the Bazaar panel: no background,
 * a large gold title, amount-first rows (optionally with an item icon before the name), a footer and clickable links.
 * Layout is pure (text widths come in as a function) so it can be checked offline; the draw helpers need a font.
 */
object PanelStyle {
    const val TITLE_SCALE = 1.5f
    const val LINE = 10
    const val ROWS_Y = 22
    const val GAP = 4
    const val OPTION_GAP = 4
    const val MAX_NAME = 170
    const val ICON_ROW = 17

    /** Width of a [Row.compactIcon]: half-size item, drawn in the text line without changing the row height. */
    const val COMPACT_ICON = 9
    const val GOLD = 0xFFFFC915.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val GRAY = 0xFFAAAAAA.toInt()
    const val HIDDEN = 0xFF8A8A8A.toInt()
    const val HOVER = 0xFFFFFF80.toInt()
    const val GREEN = 0xFF55FF55.toInt()
    const val RED = 0xFFFF7B7B.toInt()
    private const val ROW_HOVER = 0x30FFFFFF
    private const val TIP_BG = 0xF0170B1F.toInt()

    /** One list row: [amount] (gray, right-aligned), optional [icon], [name] in [argb], [value] (gold, right-aligned). */
    class Row @JvmOverloads constructor(
        val id: String = "",
        val amount: String,
        val name: String,
        val argb: Int,
        val value: String,
        val hidden: Boolean = false,
        val icon: ItemStack? = null,
        /** Draw [icon] at 8x8 inside the normal text line (rows keep [LINE] height) instead of 16x16 in a taller row. */
        val compactIcon: Boolean = false,
    )

    class ControlOption(val text: String, val action: String, val active: Boolean, val tooltip: String = "")

    class ControlRow(val label: String, val options: List<ControlOption>)

    /** A cycling link: [label] in gray, then [value] clickable; a click moves to the next value ([tooltip] says which). */
    class Link(val label: String, val value: String, val action: String, val tooltip: String = "")

    /**
     * Column positions and size of a panel. Names start at [nameX] plus [iconW] (an icon sits at [nameX]); rows are
     * [rowH] tall; [valueRight] is the right edge of the value column.
     */
    class Layout(
        val nameX: Int,
        val valueRight: Int,
        val footerY: Int,
        val controlsY: Int,
        val width: Int,
        val height: Int,
        val rowH: Int,
        val iconW: Int,
    )

    private var widthFont: Font? = null
    private var widthFn: (String) -> Int = { 0 }

    /** The width function of [font], reused between calls so a frame allocates none. Client thread only. */
    @JvmStatic
    fun widthOf(font: Font): (String) -> Int {
        if (widthFont !== font) {
            widthFont = font
            widthFn = { font.width(it) }
        }
        return widthFn
    }

    /**
     * Column positions and size of a panel: amounts, then names (capped at [MAX_NAME]), then a value column right after
     * the longest name. [extraMinWidth] is the width the open controls need, [controlLines] their line count.
     */
    @JvmStatic
    fun layout(
        rows: List<Row>,
        title: String,
        others: String,
        footer: List<String>,
        extraMinWidth: Int,
        controlLines: Int,
        widthOf: (String) -> Int,
    ): Layout {
        var amountW = 0
        var nameW = 0
        var valueW = 0
        var icons = false
        var compact = false
        for (row in rows) {
            amountW = maxOf(amountW, widthOf(row.amount))
            nameW = maxOf(nameW, widthOf(row.name))
            valueW = maxOf(valueW, widthOf(row.value))
            if (row.icon != null) if (row.compactIcon) compact = true else icons = true
        }
        val iconW = if (icons) ICON_ROW else if (compact) COMPACT_ICON else 0
        val rowH = if (icons) ICON_ROW else LINE
        val nameX = amountW + GAP
        val valueRight = if (rows.isEmpty()) 0 else nameX + iconW + minOf(MAX_NAME, nameW) + 2 * GAP + valueW
        val footerY = ROWS_Y + rows.size * rowH + (if (others.isEmpty()) 0 else LINE) + 1
        val controlsY = footerY + footer.size * LINE + 2
        var width = maxOf(valueRight, (widthOf(title) * TITLE_SCALE).toInt() + 4, footer.maxOfOrNull(widthOf) ?: 0, extraMinWidth)
        if (others.isNotEmpty()) width = maxOf(width, nameX + widthOf(others))
        return Layout(nameX, valueRight, footerY, controlsY, width + 2, controlsY + controlLines * LINE, rowH, iconW)
    }

    @JvmStatic
    fun drawTitle(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, title: String) {
        graphics.pose().pushMatrix()
        graphics.pose().translate((x + 1).toFloat(), y.toFloat())
        graphics.pose().scale(TITLE_SCALE, TITLE_SCALE)
        graphics.text(font, title, 0, 1, GOLD)
        graphics.pose().popMatrix()
    }

    /** Draws [row] at panel offset [rowY]; [x], [y] is the panel origin. */
    @JvmStatic
    fun drawRow(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, row: Row, layout: Layout, rowY: Int, hovered: Boolean) {
        if (hovered) graphics.fill(x, y + rowY - 1, x + layout.width, y + rowY + layout.rowH - 1, ROW_HOVER)
        val textY = y + rowY + (layout.rowH - LINE) / 2
        val strike = if (row.hidden) "§m" else ""
        graphics.text(font, row.amount, x + layout.nameX - GAP - font.width(row.amount) + 1, textY, GRAY)
        row.icon?.let { drawIcon(graphics, it, row.compactIcon, x + layout.nameX, y + rowY) }
        graphics.text(font, strike + GuiTheme.fit(font, row.name, MAX_NAME), x + layout.nameX + layout.iconW, textY, if (row.hidden) HIDDEN else row.argb)
        graphics.text(font, strike + row.value, x + layout.valueRight - font.width(row.value), textY, if (row.hidden) HIDDEN else GOLD)
    }

    private fun drawIcon(graphics: GuiGraphicsExtractor, icon: ItemStack, compact: Boolean, x: Int, y: Int) {
        if (!compact) {
            graphics.item(icon, x, y)
            return
        }
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), y.toFloat())
        graphics.pose().scale(0.5f, 0.5f)
        graphics.item(icon, 0, 0)
        graphics.pose().popMatrix()
    }

    /** A gray label at panel offset ([lx], [ly]); returns its right edge. */
    @JvmStatic
    fun drawLabel(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, text: String, lx: Int, ly: Int): Int {
        graphics.text(font, text, x + lx, y + ly, GRAY)
        return lx + font.width(text)
    }

    /** Link text at panel offset ([lx], [ly]), underlined when [underline]; returns its right edge. */
    @JvmStatic
    fun drawLink(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, text: String, lx: Int, ly: Int, argb: Int, underline: Boolean): Int {
        val w = font.width(text)
        graphics.text(font, text, x + lx, y + ly, argb)
        if (underline) graphics.fill(x + lx, y + ly + 9, x + lx + w, y + ly + 10, argb)
        return lx + w
    }

    /** A hint box with its text at panel offset ([tx], [ty]). */
    @JvmStatic
    fun drawTooltip(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, tx: Int, ty: Int, text: String) {
        graphics.fill(x + tx - 3, y + ty - 3, x + tx + font.width(text) + 3, y + ty + 11, TIP_BG)
        graphics.text(font, text, x + tx, y + ty, WHITE)
    }
}
