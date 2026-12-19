package geiler.addons.client.hud

import net.minecraft.network.chat.Component
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.location.Island
import geiler.addons.client.module.Module
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack

/**
 * One colored row of a [TextLinesPanel]. With [icon] the row is tall enough for the item as the game draws it (model, skull
 * skin, glint), and [label], when set, is drawn in place of [text] with its own styling.
 */
class HudLine(val text: String, val argb: Int, val icon: ItemStack? = null, val label: Component? = null)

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
    /** Draws over an open container screen instead of under it, see [HudElement.drawsOverScreens]. */
    private val overScreens: Boolean = false,
    /** For a panel whose rows come and go: the saved position is its top-left corner, whatever its size. */
    private val fixedCorner: Boolean = false,
    /** The first line is a title drawn in the profit tracker style (large, gold) with the rows starting below it. */
    private val titleStyle: Boolean = false,
) : HudElement {
    override fun drawsOverScreens(): Boolean = overScreens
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
    override fun previewWidth(font: Font?): Int = widthOf(font!!, previewRows())
    override fun previewHeight(font: Font?): Int = heightOf(font!!, previewRows())
    override fun anchorWidth(font: Font?, preview: Boolean): Int = if (fixedCorner) 0 else super.anchorWidth(font, preview)
    override fun anchorHeight(font: Font?, preview: Boolean): Int = if (fixedCorner) 0 else super.anchorHeight(font, preview)
    override fun previewMode(): String = if (visible()) "live" else "sample"
    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = draw(graphics, font, x, y, rows.get())
    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
        draw(graphics, font, x, y, previewRows())

    /** What Move Elements draws, so its box has to be measured from the same rows. */
    private fun previewRows(): List<HudLine> = if (visible()) rows.get() else sample

    private fun pad(): Int = if (background()) 4 else 0

    private fun widthOf(font: Font, lines: List<HudLine>): Int {
        var widest = 0
        for ((index, line) in lines.withIndex()) {
            val width = if (titleStyle && index == 0) (font.width(line.text) * PanelStyle.TITLE_SCALE).toInt() + 4
            else labelWidth(font, line) + if (line.icon != null) ICON_STEP else 0
            widest = maxOf(widest, width)
        }
        return widest + pad() * 2
    }

    private fun labelWidth(font: Font, line: HudLine): Int = line.label?.let { font.width(it) } ?: font.width(line.text)

    private fun step(font: Font, line: HudLine): Int = if (line.icon != null) ICON_STEP else font.lineHeight + 1

    private fun heightOf(font: Font, lines: List<HudLine>): Int {
        var height = pad() * 2
        for ((index, line) in lines.withIndex()) height += if (titleStyle && index == 0) PanelStyle.ROWS_Y else step(font, line)
        return height
    }

    private fun draw(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, lines: List<HudLine>) {
        if (lines.isEmpty()) return
        if (background()) GuiTheme.roundedRect(graphics, x, y, widthOf(font, lines), heightOf(font, lines), 3, GuiTheme.PANEL_TOP)
        var row = y + pad()
        for ((index, line) in lines.withIndex()) {
            if (titleStyle && index == 0) {
                PanelStyle.drawTitle(graphics, font, x + pad(), row, line.text)
                row += PanelStyle.ROWS_Y
                continue
            }
            var textX = x + pad()
            var textY = row
            line.icon?.let {
                graphics.item(it, textX, row)
                textX += ICON_STEP
                textY += (ICON_STEP - font.lineHeight) / 2
            }
            if (line.label != null) graphics.text(font, line.label, textX, textY, line.argb) else graphics.text(font, line.text, textX, textY, line.argb)
            row += step(font, line)
        }
    }

    companion object {
        /** An item icon is 16 px; one more keeps neighbouring icons apart. */
        private const val ICON_STEP = 17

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
