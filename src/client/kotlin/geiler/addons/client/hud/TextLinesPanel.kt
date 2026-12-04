package geiler.addons.client.hud

import net.minecraft.network.chat.Component
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.location.Island
import geiler.addons.client.module.Module
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

/** One colored row of a [TextLinesPanel]. */
class HudLine(val text: String, val argb: Int)

/**
 * A movable panel of colored text rows owned by a module. It shows only while [wanted] holds and there is content,
 * so a feature's panel disappears when the feature is not running.
 */
class TextLinesPanel(
    private val panelId: String,
    private val title: String,
    private val owner: Module,
    private val wanted: () -> Boolean,
    private val content: () -> List<HudLine>,
    private val sample: List<HudLine>,
    private val islands: Set<Island> = emptySet(),
    private val background: () -> Boolean = { true },
    /**
     * Offered a click on the panel (chat open) at panel point (localX, localY), in unscaled panel pixels; returns true
     * when the click was used. Null: the panel takes no clicks.
     */
    private val onClick: ((localX: Double, localY: Double, button: Int) -> Boolean)? = null,
    /** The islands when they depend on a setting that can change; overrides [islands] when set. */
    private val islandsProvider: (() -> Set<Island>)? = null,
) : HudElement {
    override fun mouseClicked(localX: Double, localY: Double, button: Int): Boolean = onClick?.invoke(localX, localY, button) ?: false

    /** The inner margin and line height rows are drawn with, so a click handler can find a line. */
    fun padding(): Int = pad()
    override fun id(): String = panelId
    override fun displayName(): String = title
    override fun module(): Module = owner
    override fun hudIslands(): Set<Island> = islandsProvider?.invoke() ?: islands
    /** `visible`, `width`, `height` and `render` each need the rows; build them once per draw pass (C-16). */
    private val rows = HudFrameMemo(build = content)

    override fun visible(): Boolean = owner.isEnabled() && wanted() && rows.get().isNotEmpty()
    override fun width(font: Font?): Int = widthOf(font!!, rows.get())
    override fun height(font: Font?): Int = heightOf(font!!, rows.get())
    override fun previewWidth(font: Font?): Int = widthOf(font!!, sample)
    override fun previewHeight(font: Font?): Int = heightOf(font!!, sample)
    override fun previewMode(): String = if (visible()) "live" else "sample"
    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = draw(graphics, font, x, y, rows.get())
    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
        draw(graphics, font, x, y, if (visible()) rows.get() else sample)

    private fun pad(): Int = if (background()) 4 else 0

    private fun widthOf(font: Font, lines: List<HudLine>): Int = (lines.maxOfOrNull { font.width(it.text) } ?: 0) + pad() * 2

    private fun heightOf(font: Font, lines: List<HudLine>): Int = lines.size * (font.lineHeight + 1) + pad() * 2

    private fun draw(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, lines: List<HudLine>) {
        if (lines.isEmpty()) return
        if (background()) GuiTheme.roundedRect(graphics, x, y, widthOf(font, lines), heightOf(font, lines), 3, GuiTheme.PANEL_TOP)
        var row = y + pad()
        for (line in lines) {
            graphics.text(font, line.text, x + pad(), row, line.argb)
            row += font.lineHeight + 1
        }
    }

    companion object {
        /**
         * The tracker panel look shared by modules that draw their own [HudElement]: optional rounded background, a
         * dimmed header line, then primary text. [width] and [height] are the panel size the module reports.
         */
        @JvmStatic
        @JvmOverloads
        fun drawHeaderLines(
            graphics: GuiGraphicsExtractor,
            font: Font,
            x: Int,
            y: Int,
            lines: Array<String>,
            background: Boolean,
            width: Int,
            height: Int,
            padX: Int = 5,
            padY: Int = 4,
        ) {
            if (background) GuiTheme.roundedRect(graphics, x, y, width, height, 3, GuiTheme.PANEL_TOP)
            var row = y + padY
            for (i in lines.indices) {
                // The header is dimmed so the numbers under it are what the eye lands on first.
                graphics.text(font, lines[i], x + padX, row, if (i == 0) GuiTheme.TEXT_SECONDARY else GuiTheme.TEXT_PRIMARY)
                row += font.lineHeight + 1
            }
        }

        /**
         * Scaled lines on an optional rounded box in [background] (null: no box), for panels with their own text
         * scale and colors (Tab Widget, Crop Fever). [width] and [height] are the panel size the module reports.
         */
        @JvmStatic
        @JvmOverloads
        fun drawScaledLines(
            graphics: GuiGraphicsExtractor,
            font: Font,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            lines: List<Component>,
            scale: Float,
            background: Int?,
            textColor: Int,
            pad: Int = 4,
            lineStep: Int = font.lineHeight + 2,
        ) {
            if (background != null) GuiTheme.roundedRect(graphics, x, y, width, height, 3, background)
            graphics.pose().pushMatrix()
            graphics.pose().translate((x + pad).toFloat(), (y + pad).toFloat())
            graphics.pose().scale(scale, scale)
            for ((index, line) in lines.withIndex()) graphics.text(font, line, 0, index * lineStep, textColor)
            graphics.pose().popMatrix()
        }
    }
}
