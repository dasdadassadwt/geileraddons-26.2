package geiler.addons.client.gui

import geiler.addons.client.config.ModConfig
import geiler.addons.client.fusion.FusionBatch
import geiler.addons.client.fusion.FusionBulkOptimizer
import geiler.addons.client.fusion.FusionGroup
import geiler.addons.client.fusion.FusionMode
import geiler.addons.client.fusion.FusionRanker
import geiler.addons.client.fusion.FusionRows
import geiler.addons.client.fusion.FusionSort
import geiler.addons.client.fusion.Ingredient
import geiler.addons.client.fusion.Opportunity
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.impl.ShardFusionModule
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
import net.minecraft.world.item.ItemStack
import org.lwjgl.glfw.GLFW
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * The Shard Fusion screen (`/ga fusion`): one row per output shard with its best route for the active sort; the
 * chevron opens that shard's other routes (one per number of fusion actions), ranked the same way. The panel on the
 * right shows the clicked route as a shopping list and fusion order for a target amount. Display only.
 */
class ShardFusionScreen(private val parent: Screen?) : Screen(Component.literal("Shard Fusion")) {
    private val module = ShardFusionModule.INSTANCE
    private lateinit var input: EditBox
    private lateinit var output: EditBox
    private lateinit var target: EditBox
    private lateinit var tax: EditBox
    private lateinit var pace: EditBox

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        val right get() = x + w
        val bottom get() = y + h
    }

    /** One drawn table line: a shard's head row, or one of its other routes ([rank] inside the group). */
    private class Line(val group: FusionGroup, val route: Opportunity, val rank: Int, val sub: Boolean)

    /** A details line; [count] set means a material drawn with its head. */
    private class DetailLine(val text: String, val color: Int, val count: String? = null)

    private val targets = ArrayList<Pair<Rect, () -> Unit>>()
    private var copied = 0L

    override fun isPauseScreen(): Boolean = false

    private fun panel(): Rect {
        // max(1, ...) keeps every derived rect (and its scissor) positive on tiny windows.
        val w = max(1, min(width - 24, 720))
        val h = max(1, min(height - 24, 400))
        return Rect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun detailsWidth(panel: Rect): Int = min(220, panel.w / 3)

    private fun table(panel: Rect): Rect = Rect(panel.x + 10, panel.y + 86, max(1, panel.w - 28 - detailsWidth(panel)), max(1, panel.h - 96))

    private fun details(panel: Rect): Rect {
        val w = detailsWidth(panel)
        return Rect(panel.right - 10 - w, panel.y + 86, max(1, w), max(1, panel.h - 96))
    }

    override fun init() {
        val panel = panel()
        input = box(panel.x + 10, panel.y + 50, 90, "Input shard", "Any input", 32, inputQuery) { inputQuery = it; scroll = 0 }
        output = box(panel.x + 106, panel.y + 50, 90, "Output shard", "Any output", 32, outputQuery) { outputQuery = it; scroll = 0 }
        tax = box(0, panel.y + 50, 34, "Bazaar tax", "1.25", 5, trim(module.taxPercent())) { text ->
            text.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..10.0 }?.let { module.taxSetting().setValue(it.toFloat()) }
        }
        pace = box(0, panel.y + 50, 28, "Seconds per fusion", "10", 3, module.pace().toString()) { text ->
            text.toIntOrNull()?.takeIf { it in 1..120 }?.let { module.paceSetting().setValue(it.toFloat()) }
        }
        val d = details(panel)
        target = box(d.right - 66, d.y + 22, 60, "Target amount", "1", 6, targetText) { targetText = it }
        setInitialFocus(output)
        ItemListRepository.request()
    }

    private fun box(x: Int, y: Int, w: Int, name: String, hint: String, length: Int, value: String, onChange: (String) -> Unit): EditBox =
        EditBox(font, x, y, w, 16, Component.literal(name)).also {
            it.setHint(Component.literal(hint))
            it.setMaxLength(length)
            it.setValue(value)
            it.setResponder(onChange)
            addRenderableWidget(it)
        }

    override fun tick() {
        module.update(inputQuery)
    }

    // ---- drawing --------------------------------------------------------------------------------

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        targets.clear()
        ItemListRepository.compiled?.stacks?.beginFrame()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val panel = panel()
        GuiTheme.roundedRectBordered(graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        val back = Rect(panel.x + 10, panel.y + 8, 18 + font.width("Shard Fusion"), 14)
        graphics.text(font, "‹  Shard Fusion", back.x, back.y + 3, if (hover(back, mouseX, mouseY)) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
        targets.add(back to { onClose() })
        val status = statusText()
        graphics.text(font, status, panel.right - 10 - font.width(status), back.y + 3, GuiTheme.TEXT_MUTED, false)

        drawControls(graphics, panel, mouseX, mouseY)
        val rankings = module.rankings()
        val groups = if (rankings == null) emptyList() else FusionRows.group(rankings, module.sort(), module.stepsFilter(), outputQuery)
        val lines = lines(groups)
        keepSelection(groups)
        drawTable(graphics, table(panel), lines, mouseX, mouseY)
        drawDetails(graphics, details(panel), mouseX, mouseY)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    private fun statusText(): String {
        val feed = ShardPriceFeed.status(System.currentTimeMillis()).substringBefore(" products")
        return when {
            module.ranking() && module.rankings() != null -> "Recalculating… · $feed"
            module.ranking() -> "Calculating… · $feed"
            else -> "Prices: $feed"
        }
    }

    private fun drawControls(graphics: GuiGraphicsExtractor, panel: Rect, mouseX: Int, mouseY: Int) {
        var x = panel.x + 10
        for (mode in FusionMode.entries) {
            x = chip(graphics, x, panel.y + 30, mode.label, module.mode() == mode, mouseX, mouseY) { module.setMode(mode) }
        }
        x = output.x + output.width + 12
        graphics.text(font, "Actions", x, panel.y + 54, GuiTheme.TEXT_SECONDARY, false)
        x += font.width("Actions") + 6
        for (steps in 0..FusionRanker.MAX_STEPS) {
            x = chip(graphics, x, panel.y + 51, if (steps == 0) "Any" else steps.toString(), module.stepsFilter() == steps, mouseX, mouseY) {
                module.setStepsFilter(steps)
                scroll = 0
            }
        }
        x = chip(graphics, x + 6, panel.y + 51, "Crocodile X", module.crocodile(), mouseX, mouseY) { module.setCrocodile(!module.crocodile()) }
        graphics.text(font, "Tax %", x + 6, panel.y + 54, GuiTheme.TEXT_SECONDARY, false)
        tax.setX(x + 12 + font.width("Tax %"))
        graphics.text(font, "s/fusion", tax.x + tax.width + 6, panel.y + 54, GuiTheme.TEXT_SECONDARY, false)
        pace.setX(tax.x + tax.width + 12 + font.width("s/fusion"))
        val note = "After ${trim(module.taxPercent())}% tax · Profit/h uses your pace, the inputs' and the output's 7-day bazaar volume"
        graphics.text(font, GuiTheme.fit(font, note, panel.w - 20), panel.x + 10, panel.y + 72, GuiTheme.TEXT_MUTED, false)
    }

    /** A toggle chip at ([x], [y]); returns the x after it. */
    private fun chip(graphics: GuiGraphicsExtractor, x: Int, y: Int, label: String, on: Boolean, mouseX: Int, mouseY: Int, action: () -> Unit): Int {
        val r = Rect(x, y, font.width(label) + 12, 14)
        GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 4, if (on) GuiTheme.SLIDER_FILL else if (hover(r, mouseX, mouseY)) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, label, r.x + 6, r.y + 3, if (on) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY, false)
        targets.add(r to { action(); click() })
        return r.right + 4
    }

    private fun lines(groups: List<FusionGroup>): List<Line> {
        val out = ArrayList<Line>()
        for ((i, g) in groups.withIndex()) {
            out.add(Line(g, g.best, i + 1, false))
            if (g.output in expanded) for ((j, route) in g.routes.withIndex().drop(1)) out.add(Line(g, route, j + 1, true))
        }
        return out
    }

    /** After a new ranking the same route (output and action count) stays selected; otherwise the top row is. */
    private fun keepSelection(groups: List<FusionGroup>) {
        val all = groups.asSequence().flatMap { it.routes }
        val current = selected
        selected = current?.let { s -> all.firstOrNull { it.output == s.output && it.steps == s.steps } } ?: if (current == null) groups.firstOrNull()?.best else null
    }

    /** Numeric columns, right to left from the table's right edge. */
    private enum class Column(val label: String, val sort: FusionSort?) {
        STEPS("Actions", null), PROFIT("Profit", FusionSort.PROFIT), HOURLY("Profit/h", FusionSort.HOURLY),
        PERCENT("Profit %", FusionSort.PERCENT), SALES("Sales/7d", FusionSort.SALES)
    }

    private fun columnRects(box: Rect): Pair<Rect, List<Pair<Column, Rect>>> {
        val w = max(1, min(58, (box.w - 130) / Column.entries.size))
        val shardW = max(1, box.w - w * Column.entries.size)
        return Rect(box.x, 0, shardW, 0) to Column.entries.mapIndexed { i, c -> c to Rect(box.x + shardW + i * w, 0, w, 0) }
    }

    private fun drawTable(graphics: GuiGraphicsExtractor, box: Rect, lines: List<Line>, mouseX: Int, mouseY: Int) {
        val (shardCol, cols) = columnRects(box)
        graphics.text(font, "Shard", shardCol.x + 34, box.y + 2, GuiTheme.TEXT_MUTED, false)
        for ((column, r) in cols) {
            val cell = Rect(r.x, box.y, r.w, 12)
            val active = column.sort == module.sort()
            val text = GuiTheme.fit(font, column.label + if (active) " ▼" else "", cell.w - 4)
            val color = if (active) GuiTheme.TEXT_PRIMARY else if (column.sort != null && hover(cell, mouseX, mouseY)) GuiTheme.TEXT_SECONDARY else GuiTheme.TEXT_MUTED
            graphics.text(font, text, cell.right - 4 - font.width(text), cell.y + 2, color, false)
            column.sort?.let { sort -> targets.add(cell to { module.setSort(sort); click() }) }
        }
        graphics.fill(box.x, box.y + 12, box.right, box.y + 13, GuiTheme.BORDER)
        val body = Rect(box.x, box.y + 14, box.w, max(1, box.h - 14))
        scroll = scroll.coerceIn(0, max(0, lines.size * ROW_H - body.h))
        graphics.enableScissor(body.x, body.y, body.right, body.bottom)
        for ((index, line) in lines.withIndex()) {
            val y = body.y + index * ROW_H - scroll
            if (y + ROW_H < body.y || y > body.bottom) continue
            val row = Rect(body.x, y, body.w, ROW_H)
            val rowHover = mouseY >= body.y && mouseY < body.bottom && hover(row, mouseX, mouseY)
            when {
                line.route == selected -> GuiTheme.roundedRect(graphics, row.x, y, row.w, ROW_H - 1, GuiTheme.RADIUS_SMALL, GuiTheme.CATEGORY_SELECTED)
                rowHover -> GuiTheme.roundedRect(graphics, row.x, y, row.w, ROW_H - 1, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG_HOVER)
                !line.sub && index % 2 == 0 -> graphics.fill(row.x, y, row.right, y + ROW_H - 1, GuiTheme.CARD_BG)
            }
            drawLine(graphics, shardCol, cols, y, line, mouseX, mouseY, rowHover)
            val visible = Rect(row.x, max(y, body.y), row.w, min(y + ROW_H, body.bottom) - max(y, body.y))
            targets.add(visible to { select(line.route); click() })
        }
        graphics.disableScissor()
        if (lines.isEmpty()) graphics.text(font, emptyText(), body.x + 6, body.y + 6, GuiTheme.TEXT_MUTED, false)
    }

    private fun emptyText(): String = when {
        module.catalogMissing() -> "Could not read the fusion recipes."
        module.failed() -> "Could not calculate fusion routes."
        inputQuery.isNotBlank() && module.rankings()?.inputNames?.isEmpty() == true && !module.ranking() -> "No shard matches the input name."
        module.rankings() == null && ShardPriceFeed.status(System.currentTimeMillis()).startsWith("failed") -> "Could not load Bazaar prices."
        module.rankings() == null -> "Loading recipes and Bazaar prices…"
        else -> "No profitable routes match these filters."
    }

    private fun drawLine(graphics: GuiGraphicsExtractor, shardCol: Rect, cols: List<Pair<Column, Rect>>, y: Int, line: Line,
                         mouseX: Int, mouseY: Int, rowHover: Boolean) {
        val route = line.route
        val indent = if (line.sub) 14 else 0
        if (!line.sub && line.group.routes.size > 1) {
            val open = line.group.output in expanded
            val chevron = Rect(shardCol.x, y, 12, ROW_H)
            graphics.text(font, if (open) "▾" else "▸", chevron.x + 3, y + 6, if (hover(chevron, mouseX, mouseY)) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
            // Added after the row target so the chevron wins (targets are searched last-added first).
            pendingChevrons.add(chevron to {
                if (!expanded.remove(line.group.output)) expanded.add(line.group.output)
                click()
            })
        }
        if (line.sub) graphics.fill(shardCol.x + 16, y, shardCol.x + 17, y + ROW_H - 1, GuiTheme.BORDER)
        graphics.rarityItem(icon(route.output), shardCol.x + 14 + indent, y + 1)
        val rank = if (line.sub) "${line.rank}. ${route.steps}× route" else "${line.rank}. ${route.output}"
        val extra = if (!line.sub && line.group.routes.size > 1) " §8(${line.group.routes.size})" else ""
        graphics.text(font, GuiTheme.fit(font, rank + extra, shardCol.w - 36 - indent), shardCol.x + 34 + indent, y + 6,
            if (line.sub) GuiTheme.TEXT_SECONDARY else GuiTheme.TEXT_PRIMARY, false)
        for ((column, r) in cols) {
            val text = when (column) {
                Column.STEPS -> route.steps.toString()
                Column.PROFIT -> CoinFormat.coins(route.profit)
                Column.HOURLY -> CoinFormat.coins(route.profitPerHour)
                Column.PERCENT -> percent(route.profitPercent)
                Column.SALES -> CoinFormat.coins(route.weeklySales.toDouble())
            }
            val color = if (column.sort == module.sort()) GuiTheme.SLIDER_FILL else GuiTheme.TEXT_SECONDARY
            graphics.text(font, text, r.right - 4 - font.width(text), y + 6, color, false)
        }
        if (rowHover && Rect(shardCol.x + 14, y, shardCol.w - 14, ROW_H).contains(mouseX.toDouble(), mouseY.toDouble())) {
            val tip = ArrayList<Component>()
            tip.add(Component.literal("${route.output} Shard · ${route.steps} fusion action" + if (route.steps == 1) "" else "s"))
            for ((i, step) in route.route.withIndex()) tip.add(Component.literal("§7${i + 1}. ${stepText(step.first, step.second, step.output, step.repeats)}"))
            tip.add(Component.literal("§8Cost ${CoinFormat.coins(route.cost)} · sells for ${CoinFormat.coins(route.revenue)}"))
            graphics.setTooltipForNextFrame(font, tip, java.util.Optional.empty(), mouseX, mouseY)
        }
    }

    private val pendingChevrons = ArrayList<Pair<Rect, () -> Unit>>()

    private fun drawDetails(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int) {
        targets.addAll(pendingChevrons)
        pendingChevrons.clear()
        GuiTheme.roundedRect(graphics, box.x, box.y, box.w, box.h, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG)
        val route = selected
        target.visible = route != null
        if (route == null) {
            graphics.text(font, GuiTheme.fit(font, "Click a route to see its recipe.", box.w - 12), box.x + 6, box.y + 8, GuiTheme.TEXT_MUTED, false)
            return
        }
        graphics.rarityItem(icon(route.output), box.x + 4, box.y + 3)
        graphics.text(font, GuiTheme.fit(font, "${route.output} Shard", box.w - 30), box.x + 24, box.y + 8, GuiTheme.TEXT_PRIMARY, false)
        graphics.text(font, "Target amount", box.x + 6, box.y + 26, GuiTheme.TEXT_SECONDARY, false)
        target.setX(box.right - 66)
        target.setY(box.y + 22)
        val amount = targetAmount()
        val result = if (amount == null) null else module.plan(route, amount)
        val out = ArrayList<DetailLine>()
        when {
            amount == null -> out.add(DetailLine("Type an amount from 1 to ${FusionBatch.MAX_TARGET}.", GuiTheme.TEXT_WARN))
            result == null && module.planFailed(route, amount) -> out.add(DetailLine("Could not plan this amount.", GuiTheme.TEXT_WARN))
            result == null -> out.add(DetailLine("Working out the shopping list…", GuiTheme.TEXT_MUTED))
            else -> {
                val batch = result.batch
                out.add(DetailLine((if (route.boostedOutput) "Avg. ${trim(batch.expectedOutput)}× ${route.output}" else "Makes ${batch.output}× ${route.output}"), GuiTheme.TEXT_PRIMARY))
                out.add(DetailLine("${batch.actions} fusion action" + (if (batch.actions == 1L) "" else "s"), GuiTheme.TEXT_SECONDARY))
                if (result.purchaseCost.isFinite()) out.add(DetailLine("Buy cost  ${CoinFormat.coins(result.purchaseCost)}", GuiTheme.TEXT_SECONDARY))
                else out.add(DetailLine("The visible book runs out for this amount.", GuiTheme.TEXT_WARN))
                val saved = result.originalCost - result.purchaseCost
                if (result.originalCost.isFinite() && saved > 0.5) out.add(DetailLine("Saves ${CoinFormat.coins(saved)} vs. the base route", GuiTheme.SLIDER_FILL))
                out.add(DetailLine("", 0))
                out.add(DetailLine((if (module.crocodile()) "Estimated materials to buy" else "Materials to buy"), GuiTheme.TEXT_PRIMARY))
                for (m in batch.materials) out.add(DetailLine(m.name, GuiTheme.TEXT_SECONDARY, "${m.amount}×"))
                out.add(DetailLine("", 0))
                out.add(DetailLine("Fusion order", GuiTheme.TEXT_PRIMARY))
                for ((i, step) in batch.steps.withIndex()) {
                    out.add(DetailLine("${i + 1}. ${step.output.name}  ×${step.repeats} (${step.output.amount} each)", GuiTheme.TEXT_SECONDARY))
                    out.add(DetailLine("    ${step.first.amount} ${step.first.name} + ${step.second.amount} ${step.second.name}", GuiTheme.TEXT_MUTED))
                }
            }
        }
        val list = Rect(box.x + 4, box.y + 42, max(1, box.w - 8), max(1, box.h - 62))
        detailsScroll = detailsScroll.coerceIn(0, max(0, out.size * DETAIL_H - list.h))
        graphics.enableScissor(list.x, list.y, list.right, list.bottom)
        for ((i, line) in out.withIndex()) {
            if (line.text.isEmpty()) continue
            val y = list.y + i * DETAIL_H - detailsScroll
            if (y + DETAIL_H < list.y || y > list.bottom) continue
            val count = line.count
            if (count != null) {
                graphics.rarityItem(icon(line.text), list.x, y - 2)
                graphics.text(font, GuiTheme.fit(font, line.text, list.w - 30 - font.width(count)), list.x + 20, y + 2, line.color, false)
                graphics.text(font, count, list.right - 2 - font.width(count), y + 2, GuiTheme.TEXT_PRIMARY, false)
            } else graphics.text(font, GuiTheme.fit(font, line.text, list.w - 4), list.x + 2, y + 2, line.color, false)
        }
        graphics.disableScissor()
        if (result != null) {
            val label = if (System.currentTimeMillis() - copied < 1500) "Copied!" else "Copy route"
            val copy = Rect(box.x + 6, box.bottom - 18, font.width(label) + 12, 14)
            GuiTheme.roundedRect(graphics, copy.x, copy.y, copy.w, copy.h, 4, if (hover(copy, mouseX, mouseY)) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG)
            graphics.text(font, label, copy.x + 6, copy.y + 3, GuiTheme.TEXT_PRIMARY, false)
            targets.add(copy to { copyRoute(route, amount!!, result); click() })
            val pinned = module.pinnedRoute(route, amount!!)
            val pinLabel = if (pinned) "Unpin HUD" else "Pin to HUD"
            val pin = Rect(copy.right + 4, copy.y, font.width(pinLabel) + 12, 14)
            GuiTheme.roundedRect(graphics, pin.x, pin.y, pin.w, pin.h, 4, if (hover(pin, mouseX, mouseY)) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG)
            graphics.text(font, pinLabel, pin.x + 6, pin.y + 3, if (pinned) GuiTheme.SLIDER_FILL else GuiTheme.TEXT_PRIMARY, false)
            targets.add(pin to {
                if (pinned) module.unpin("screen") else module.pin(route, amount, routeText(route, amount, result))
                click()
            })
        }
    }

    private fun routeText(route: Opportunity, amount: Int, result: FusionBulkOptimizer.Result) =
        FusionRows.routeText(route.output, amount, result.batch, module.crocodile(), result.purchaseCost)

    private fun copyRoute(route: Opportunity, amount: Int, result: FusionBulkOptimizer.Result) {
        // A blank line before each section heading after the title, as the clipboard text always had.
        val text = routeText(route, amount, result).withIndex().joinToString("\n") { (i, line) -> if (line.heading && i > 0) "\n${line.text}" else line.text }
        minecraft.keyboardHandler.setClipboard(text)
        copied = System.currentTimeMillis()
        module.note("UI COPY steps=${result.batch.steps.size}")
    }

    private fun stepText(first: Ingredient, second: Ingredient, output: Ingredient, repeats: Int): String = FusionRows.stepText(first, second, output, repeats)

    private fun targetAmount(): Int? = (if (targetText.isBlank()) "1" else targetText.trim()).toIntOrNull()?.takeIf { it in 1..FusionBatch.MAX_TARGET }

    private fun select(route: Opportunity) {
        if (selected != route) detailsScroll = 0
        selected = route
    }

    private fun icon(name: String): ItemStack {
        val c = module.catalog()
        val id = c?.index(name)?.takeIf { it >= 0 }?.let { c.ids[it] } ?: ("SHARD_" + name.uppercase(Locale.ROOT).replace(' ', '_'))
        return ShardIcons.icon(id, name)
    }

    private fun percent(value: Double): String = if (value >= 100_000) CoinFormat.coins(value) + "%" else String.format(Locale.ROOT, "%.1f%%", value)

    private fun trim(value: Double): String = FusionRows.trim(value)

    private fun hover(r: Rect, mouseX: Int, mouseY: Int): Boolean = r.contains(mouseX.toDouble(), mouseY.toDouble())

    // ---- input ----------------------------------------------------------------------------------

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) {
            for (box in listOf(input, output, tax, pace, target)) if (box.visible && box.isMouseOver(event.x(), event.y())) return super.mouseClicked(event, doubleClick)
            for ((rect, action) in targets.asReversed()) {
                if (rect.contains(event.x(), event.y())) {
                    action()
                    return true
                }
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val panel = panel()
        if (table(panel).contains(mouseX, mouseY)) {
            scroll = max(0, scroll - (scrollY * ROW_H).toInt())
            return true
        }
        if (details(panel).contains(mouseX, mouseY)) {
            detailsScroll = max(0, detailsScroll - (scrollY * DETAIL_H * 2).toInt())
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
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

    override fun removed() {
        ModConfig.save()
        super.removed()
    }

    private fun click() {
        minecraft.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
    }

    private companion object {
        /** Remembered for the game session. */
        var inputQuery = ""
        var outputQuery = ""
        var targetText = "1"
        var scroll = 0
        var detailsScroll = 0
        var selected: Opportunity? = null
        val expanded = HashSet<String>()

        const val ROW_H = 20
        const val DETAIL_H = 12
    }
}
