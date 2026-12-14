package geiler.addons.client.gui

import geiler.addons.client.bazaar.BazaarMenus
import geiler.addons.client.module.impl.rarityItem
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import kotlin.math.max
import kotlin.math.min

/**
 * The themed view of a chest menu that has no page of its own (AH and Bazaar side pages, the dungeon menus around the
 * Party Finder): every non-filler item as a large card with its name under it, laid out on the menu's own grid but
 * only over the columns and rows in use. The caller turns each returned card into a click on its real slot.
 */
object GenericMenuGrid {
    class Card(val x: Int, val y: Int, val w: Int, val h: Int, val slot: Int) {
        fun contains(px: Double, py: Double) = px >= x && px < x + w && py >= y && py < y + h
    }

    /** Cell size for [cols] by [rows] used cells on a [screenW] by [screenH] screen. */
    class Layout(@JvmField val cellW: Int, @JvmField val cellH: Int, @JvmField val itemScale: Float, @JvmField val nameLines: Int)

    /** Panel bounds of the last draw: x, y, w, h. */
    var panel = IntArray(4)
        private set

    /**
     * Largest cells that fit: wide enough for an item name, items drawn at up to 2x. The width comes from the screen
     * width over the used columns, the height from the screen height over the used rows; both are clamped.
     */
    @JvmStatic
    @JvmOverloads
    fun layout(screenW: Int, screenH: Int, cols: Int, rows: Int, extraLines: Int = 0): Layout {
        val c = max(1, cols)
        val r = max(1, rows)
        val cellW = ((screenW - PANEL_MARGIN * 2 - PANEL_PAD * 2) / c).coerceIn(MIN_CELL_W, MAX_CELL_W)
        val roomH = (screenH - PANEL_MARGIN * 2 - HEADER - PANEL_PAD) / r
        val extra = extraLines * LINE
        val itemScale = when {
            roomH >= 32 + 12 + 2 * LINE + extra && cellW >= 60 -> 2f
            roomH >= 24 + 12 + LINE + extra && cellW >= 44 -> 1.5f
            else -> 1f
        }
        val item = (16 * itemScale).toInt()
        // No name line at all when a cell is too short for one: the item tooltip still names it.
        val nameLines = ((roomH - item - 12 - extra) / LINE).coerceIn(0, 3)
        val cellH = min(max(item + 12 + nameLines * LINE + extra, MIN_CELL_H), max(MIN_CELL_H, roomH))
        return Layout(cellW, cellH, itemScale, nameLines)
    }

    /** The chest's own stacks, without the player inventory; empty for other menus. */
    @JvmStatic
    fun chestItems(screen: AbstractContainerScreen<*>): List<ItemStack> {
        val rows = (screen.menu as? ChestMenu)?.rowCount ?: return emptyList()
        return (0 until min(rows * 9, screen.menu.slots.size)).map { screen.menu.slots[it].item }
    }

    /**
     * Draws the panel, title and cards; returns the cards. The header's right side is left free for the caller's
     * buttons. [items] may be an earlier menu's stacks; [frame] (x, y, w, h) fixes the panel instead of fitting it.
     * Items matching [skip] get no card (and take no room); [extraLines] gives the lines drawn under the name, at most
     * [PRICE_LINES], where there is room, e.g. buy and sell prices.
     */
    fun draw(
        screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, title: String, mouseX: Int, mouseY: Int,
        items: List<ItemStack> = chestItems(screen), frame: IntArray? = null,
        skip: (ItemStack) -> Boolean = { false }, extraLines: ((ItemStack) -> List<String>)? = null,
    ): List<Card> {
        val font = Minecraft.getInstance().font
        val used = items.indices.filter {
            val s = items[it]
            !s.isEmpty && !skip(s) && !BazaarMenus.isFiller(BuiltInRegistries.ITEM.getKey(s.item).toString(), SkyblockItems.realName(s))
        }
        val extra = if (extraLines == null) 0 else used.maxOfOrNull { extraLines(items[it]).size.coerceAtMost(PRICE_LINES) } ?: 0
        val firstRow = used.minOfOrNull { it / 9 } ?: 0
        val lastRow = used.maxOfOrNull { it / 9 } ?: 0
        val firstCol = used.minOfOrNull { it % 9 } ?: 0
        val lastCol = used.maxOfOrNull { it % 9 } ?: 0
        val cols = lastCol - firstCol + 1
        val shownRows = lastRow - firstRow + 1
        val l = if (frame == null) layout(screen.width, screen.height, cols, shownRows, extra)
        else layout(frame[2] + PANEL_MARGIN * 2, frame[3] + PANEL_MARGIN * 2, cols, shownRows, extra)
        val w = frame?.get(2) ?: max(cols * l.cellW + PANEL_PAD * 2, MIN_PANEL_W)
        val h = frame?.get(3) ?: (shownRows * l.cellH + HEADER + PANEL_PAD)
        val x = frame?.get(0) ?: ((screen.width - w) / 2)
        val y = frame?.get(1) ?: max(PANEL_MARGIN, (screen.height - h) / 2)
        val gridX = x + (w - cols * l.cellW) / 2
        val gridY = y + HEADER + max(0, h - HEADER - PANEL_PAD - shownRows * l.cellH) / 2
        panel = intArrayOf(x, y, w, h)
        GuiTheme.roundedRectBordered(graphics, x, y, w, h, GuiTheme.RADIUS_SMALL, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, "§l" + GuiTheme.fit(font, title.replace("➜", "›"), w - 100), x + 8, y + 7, GuiTheme.TEXT_PRIMARY, false)
        val cards = ArrayList<Card>()
        for (slot in used) {
            val s = items[slot]
            val c = Card(gridX + (slot % 9 - firstCol) * l.cellW, gridY + (slot / 9 - firstRow) * l.cellH, l.cellW - GAP, l.cellH - GAP, slot)
            if (c.y + c.h > y + h) continue
            val hover = c.contains(mouseX.toDouble(), mouseY.toDouble())
            GuiTheme.roundedRect(graphics, c.x, c.y, c.w, c.h, 3, if (hover) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
            val size = (16 * l.itemScale).toInt()
            item(graphics, font, s, c.x + (c.w - size) / 2, c.y + 4, l.itemScale)
            val named = if (l.nameLines > 0) label(graphics, font, geiler.addons.client.dungeon.PartyFinderEntries.shortLabel(SkyblockItems.realName(s)), c, c.y + 8 + size, l.nameLines) else 0
            if (extraLines != null) for ((i, line) in extraLines(s).take(PRICE_LINES).withIndex()) {
                val ly = c.y + 8 + size + (named + i) * LINE
                if (ly + 8 <= c.y + c.h) graphics.centeredText(font, GuiTheme.fit(font, line, c.w - 4), c.x + c.w / 2, ly, GuiTheme.TEXT_SECONDARY)
            }
            if (hover) graphics.setTooltipForNextFrame(font, s, mouseX, mouseY)
            cards.add(c)
        }
        return cards
    }

    /** An item and its count and durability at [scale] (1 = the usual 16 px). */
    @JvmStatic
    fun item(graphics: GuiGraphicsExtractor, font: Font, stack: ItemStack, x: Int, y: Int, scale: Float) {
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), y.toFloat())
        graphics.pose().scale(scale, scale)
        graphics.rarityItem(stack, 0, 0)
        graphics.itemDecorations(font, stack, 0, 0)
        graphics.pose().popMatrix()
    }

    /** The item name under a card, wrapped onto up to [maxLines] lines; the last one ends in "…" when more is left. */
    private fun label(graphics: GuiGraphicsExtractor, font: Font, name: String, c: Card, top: Int, maxLines: Int): Int {
        val lines = wrap(font, name, c.w - 4, maxLines)
        for ((i, line) in lines.withIndex()) {
            graphics.centeredText(font, line, c.x + c.w / 2, top + i * LINE, GuiTheme.TEXT_SECONDARY)
        }
        return lines.size
    }

    /** Words onto at most [maxLines] lines of [width]; a word wider than a line, or whatever is left, ends in "…". */
    @JvmStatic
    @JvmOverloads
    fun wrap(font: Font, text: String, width: Int, maxLines: Int = 2): List<String> = wrapBy({ font.width(it) }, text, width, maxLines) { s, w -> GuiTheme.fit(font, s, w) }

    /** [wrap] with the text measure passed in, so it can be checked without a font. */
    @JvmStatic
    fun wrapBy(measure: (String) -> Int, text: String, width: Int, maxLines: Int, fit: (String, Int) -> String): List<String> {
        if (measure(text) <= width || maxLines <= 1) return listOf(fit(text, width))
        val words = text.split(' ').filter { it.isNotEmpty() }
        val lines = ArrayList<String>()
        var i = 0
        while (i < words.size && lines.size < maxLines - 1) {
            var line = words[i++]
            while (i < words.size && measure("$line ${words[i]}") <= width) line = "$line ${words[i++]}"
            lines.add(fit(line, width))
        }
        if (i < words.size) lines.add(fit(words.drop(i).joinToString(" "), width))
        return lines
    }

    private const val PANEL_MARGIN = 8
    private const val PANEL_PAD = 10
    private const val HEADER = 24
    private const val GAP = 4
    private const val LINE = 10
    private const val PRICE_LINES = 2
    private const val MIN_CELL_W = 30
    private const val MAX_CELL_W = 88
    private const val MIN_CELL_H = 26
    private const val MIN_PANEL_W = 220
}
