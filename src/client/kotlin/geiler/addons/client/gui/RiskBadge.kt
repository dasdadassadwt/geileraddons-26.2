package geiler.addons.client.gui

import geiler.addons.client.module.Risk
import net.minecraft.client.gui.GuiGraphicsExtractor

/** The small warning triangle with an exclamation mark, drawn with fills so it needs no font glyph. */
object RiskBadge {
    const val WIDTH = 9
    const val HEIGHT = 8
    private const val MARK = 0xFF202020.toInt()

    /** Widths of the eight rows, top to bottom: 1, 3, 3, 5, 5, 7, 7, 9. */
    @JvmStatic
    fun rowWidth(row: Int): Int = 1 + 2 * ((row + 1) / 2)

    @JvmStatic
    fun draw(graphics: GuiGraphicsExtractor, x: Int, y: Int, risk: Risk) {
        if (risk == Risk.NONE) return
        val center = x + WIDTH / 2
        for (row in 0 until HEIGHT) {
            val half = rowWidth(row) / 2
            graphics.fill(center - half, y + row, center + half + 1, y + row + 1, risk.argb)
        }
        graphics.fill(center, y + 3, center + 1, y + 6, MARK)
        graphics.fill(center, y + 7, center + 1, y + 8, MARK)
    }

    @JvmStatic
    fun contains(x: Int, y: Int, mouseX: Int, mouseY: Int): Boolean =
        mouseX >= x && mouseX < x + WIDTH && mouseY >= y && mouseY < y + HEIGHT
}
