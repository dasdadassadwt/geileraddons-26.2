package geiler.addons.client.gui

import geiler.addons.client.hunting.HuntingShards
import geiler.addons.client.hunting.HuntingShards.Column
import geiler.addons.client.hunting.HuntingShards.Method
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.impl.HuntingMethodsModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.module.impl.rarityItem
import geiler.addons.client.utility.CoinFormat
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import org.lwjgl.glfw.GLFW
import kotlin.math.max
import kotlin.math.min

/**
 * The Shards menu (Shards button in Hunting Methods): every shard caught with a Black Hole, Lasso or Fishing Net, how
 * it is caught and its bazaar prices, with a mob search, obtain-method filters and a sort per price. Display only.
 */
class HuntingShardsScreen(private val parent: Screen?) : Screen(Component.literal("Shards")) {
    private val module = HuntingMethodsModule.INSTANCE
    private val shardIds = HuntingShards.all().map { it.shardId }
    private var rows: List<HuntingShards.Row> = emptyList()

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        val right get() = x + w
        val bottom get() = y + h
    }

    private val targets = ArrayList<Pair<Rect, () -> Unit>>()

    override fun isPauseScreen(): Boolean = false

    private fun panel(): Rect {
        // max(1, ...) keeps every derived rect (and its scissor) positive on tiny windows.
        val w = max(1, min(width - 24, 660))
        val h = max(1, min(height - 24, 380))
        return Rect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun table(panel: Rect): Rect = Rect(panel.x + 10, panel.y + 70, max(1, panel.w - 20), max(1, panel.h - 80))

    override fun init() {
        val panel = panel()
        val search = EditBox(font, panel.x + 10, panel.y + 28, 170, 16, Component.literal("Search shards"))
        search.setHint(Component.literal("Search mob or shard"))
        search.setMaxLength(48)
        search.setValue(query)
        search.setResponder { query = it; scroll = 0; refresh() }
        addRenderableWidget(search)
        setInitialFocus(search)
        ItemListRepository.request()
        refresh()
    }

    override fun tick() {
        module.requestPrices(shardIds)
        refresh()
    }

    private fun refresh() {
        rows = HuntingShards.view(HuntingShards.all(), module.shardPrices(shardIds), query, methods, sortColumn, descending)
    }

    // ---- drawing --------------------------------------------------------------------------------

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        targets.clear()
        ItemListRepository.compiled?.stacks?.beginFrame()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val panel = panel()
        GuiTheme.roundedRectBordered(graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        val back = Rect(panel.x + 10, panel.y + 8, font.width("‹  Shards"), 14)
        graphics.text(font, "‹  Shards", back.x, back.y + 3, if (hover(back, mouseX, mouseY)) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
        targets.add(back to { onClose() })
        val status = "Prices: " + module.priceStatus(System.currentTimeMillis())
        graphics.text(font, status, panel.right - 10 - font.width(status), back.y + 3, GuiTheme.TEXT_MUTED, false)
        val count = "${rows.size} shards"
        graphics.text(font, count, panel.right - 10 - font.width(count), panel.y + 32, GuiTheme.TEXT_MUTED, false)
        var x = panel.x + 10
        for (method in Method.entries) x = chip(graphics, x, panel.y + 50, method, mouseX, mouseY)
        drawTable(graphics, table(panel), mouseX, mouseY)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    /** An obtain-method filter toggle at ([x], [y]); returns the x after it. */
    private fun chip(graphics: GuiGraphicsExtractor, x: Int, y: Int, method: Method, mouseX: Int, mouseY: Int): Int {
        val on = method in methods
        val r = Rect(x, y, font.width(method.label) + 12, 14)
        GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 4, if (on) GuiTheme.SLIDER_FILL else if (hover(r, mouseX, mouseY)) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, method.label, r.x + 6, r.y + 3, if (on) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY, false)
        targets.add(r to {
            if (!methods.remove(method)) methods.add(method)
            scroll = 0
            refresh()
            click()
        })
        return r.right + 4
    }

    private fun drawTable(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int) {
        val priceW = min(80, box.w / 5)
        val toolsW = (box.w - 2 * priceW) / 2
        val toolsX = box.right - 2 * priceW - toolsW
        val shardW = toolsX - box.x
        header(graphics, Column.SHARD, Rect(box.x, box.y, shardW, 12), box.x + 22, mouseX, mouseY)
        graphics.text(font, GuiTheme.fit(font, "Caught with", toolsW - 4), toolsX, box.y + 2, GuiTheme.TEXT_MUTED, false)
        header(graphics, Column.OFFER, Rect(box.right - 2 * priceW, box.y, priceW, 12), null, mouseX, mouseY)
        header(graphics, Column.INSTA, Rect(box.right - priceW, box.y, priceW, 12), null, mouseX, mouseY)
        graphics.fill(box.x, box.y + 12, box.right, box.y + 13, GuiTheme.BORDER)

        val body = Rect(box.x, box.y + 14, box.w, max(1, box.h - 14))
        scroll = scroll.coerceIn(0, max(0, rows.size * ROW_H - body.h))
        graphics.enableScissor(body.x, body.y, body.right, body.bottom)
        for ((index, row) in rows.withIndex()) {
            val y = body.y + index * ROW_H - scroll
            if (y + ROW_H < body.y || y > body.bottom) continue
            val shard = row.shard
            if (hover(body, mouseX, mouseY) && hover(Rect(body.x, y, body.w, ROW_H), mouseX, mouseY)) {
                GuiTheme.roundedRect(graphics, body.x, y, body.w, ROW_H - 1, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG_HOVER)
                graphics.setTooltipForNextFrame(font, tooltip(shard), java.util.Optional.empty(), mouseX, mouseY)
            } else if (index % 2 == 0) graphics.fill(body.x, y, body.right, y + ROW_H - 1, GuiTheme.CARD_BG)
            graphics.rarityItem(ShardIcons.icon(shard.shardId, shard.name), body.x + 2, y + 1)
            graphics.text(font, GuiTheme.fit(font, shard.name, shardW - 26), body.x + 22, y + 6, GuiTheme.TEXT_PRIMARY, false)
            graphics.text(font, GuiTheme.fit(font, shard.tools.joinToString(", "), toolsW - 4), toolsX, y + 6, GuiTheme.TEXT_SECONDARY, false)
            price(graphics, row.sellOffer, body.right - priceW, y)
            price(graphics, row.instantSell, body.right, y)
        }
        if (rows.isEmpty()) graphics.text(font, "No shard matches.", body.x + 6, body.y + 6, GuiTheme.TEXT_MUTED, false)
        graphics.disableScissor()
    }

    /** A sortable column title, right-aligned unless [textX] is set. */
    private fun header(graphics: GuiGraphicsExtractor, column: Column, cell: Rect, textX: Int?, mouseX: Int, mouseY: Int) {
        val active = column == sortColumn
        val text = GuiTheme.fit(font, column.label + if (active) (if (descending) " ▼" else " ▲") else "", cell.w - 4)
        val color = if (active) GuiTheme.TEXT_PRIMARY else if (hover(cell, mouseX, mouseY)) GuiTheme.TEXT_SECONDARY else GuiTheme.TEXT_MUTED
        graphics.text(font, text, textX ?: (cell.right - 4 - font.width(text)), cell.y + 2, color, false)
        targets.add(cell to {
            descending = if (active) !descending else column != Column.SHARD
            sortColumn = column
            refresh()
            click()
        })
    }

    private fun price(graphics: GuiGraphicsExtractor, value: Double, right: Int, y: Int) {
        val text = if (value.isNaN()) "—" else CoinFormat.coins(value)
        graphics.text(font, text, right - 4 - font.width(text), y + 6, if (value.isNaN()) GuiTheme.TEXT_MUTED else GuiTheme.SLIDER_FILL, false)
    }

    private fun tooltip(shard: HuntingShards.Shard): List<Component> = buildList {
        add(Component.literal("${shard.name} Shard"))
        if (shard.mobs.isNotEmpty()) add(Component.literal("§7Mobs: §f" + shard.mobs.joinToString(", ")))
        add(Component.literal("§7Caught with: §f" + shard.tools.joinToString(", ")))
        if (shard.other.isNotEmpty()) {
            add(Component.literal("§7Other sources:"))
            shard.other.forEach { add(Component.literal("§8- $it")) }
        }
    }

    private fun hover(rect: Rect, mouseX: Int, mouseY: Int): Boolean = rect.contains(mouseX.toDouble(), mouseY.toDouble())

    // ---- input ----------------------------------------------------------------------------------

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) targets.firstOrNull { it.first.contains(event.x(), event.y()) }?.let { it.second(); return true }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (!table(panel()).contains(mouseX, mouseY)) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        scroll = max(0, scroll - (scrollY * ROW_H).toInt())
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    private fun click() {
        minecraft.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
    }

    private companion object {
        /** Remembered for the game session. */
        var query = ""
        var scroll = 0
        val methods = HashSet<Method>()
        var sortColumn = Column.OFFER
        var descending = true

        const val ROW_H = 20
    }
}
