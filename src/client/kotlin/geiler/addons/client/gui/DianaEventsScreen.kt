package geiler.addons.client.gui

import geiler.addons.client.profit.DianaRules
import geiler.addons.client.utility.CoinFormat
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.Locale

/**
 * Past Diana Events (`/ga diana events`): one card per mayor term, newest first. Clicking selects a term for its
 * details; a second click on another term compares the two.
 */
class DianaEventsScreen(
    private val terms: List<DianaRules.TermStats>,
    private val currentYear: Int?,
    private val loadFailed: Boolean,
) : Screen(Component.literal("Past Diana Events")) {
    private val selected = ArrayList<Int>(2)
    private var scroll = 0

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val panelX = panelX()
        val panelW = panelW()
        GuiTheme.roundedRectBordered(
            graphics, panelX, TOP, panelW, height - 2 * TOP, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER,
        )
        graphics.centeredText(font, "Past Diana Events", width / 2, TOP + 8, GuiTheme.TEXT_PRIMARY)
        val hint = when {
            loadFailed -> "diana-events.json could not be read; it is left as it is"
            terms.isEmpty() -> "Nothing tracked yet: turn on Diana Profit Tracker and dig"
            else -> "Click a term for details, a second one to compare. Items are priced now."
        }
        graphics.centeredText(font, hint, width / 2, TOP + 20, if (loadFailed) GuiTheme.TEXT_ERROR else GuiTheme.TEXT_MUTED)

        for (row in 0 until visibleRows()) {
            val index = scroll + row
            if (index >= terms.size) break
            val term = terms[index]
            val y = listTop() + row * ROW_H
            val hover = mouseX >= panelX + PAD && mouseX < panelX + panelW - PAD && mouseY >= y && mouseY < y + ROW_H - 2
            GuiTheme.roundedRect(
                graphics, panelX + PAD, y, panelW - 2 * PAD, ROW_H - 2, GuiTheme.RADIUS_SMALL,
                if (index in selected || hover) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG,
            )
            val marker = selected.indexOf(index).let { if (it < 0) "" else "${'A' + it} " }
            graphics.text(font, marker + title(term), panelX + PAD + 6, y + 6, GuiTheme.TEXT_PRIMARY)
            val summary = "${CoinFormat.coins(term.profit)} · ${number(term.burrows)} burrows (${one(term.burrowsPerHour)}/h) · ${number(term.mobs)} mobs"
            graphics.text(font, summary, panelX + panelW - PAD - 6 - font.width(summary), y + 6, GuiTheme.TEXT_MUTED)
        }

        var y = listTop() + visibleRows() * ROW_H + 6
        for ((label, a, b) in detailLines()) {
            if (y > height - TOP - 12) break
            graphics.text(font, label, panelX + PAD + 6, y, GuiTheme.TEXT_SECONDARY)
            graphics.text(font, a, panelX + panelW / 2, y, GuiTheme.TEXT_PRIMARY)
            if (b.isNotEmpty()) graphics.text(font, b, panelX + panelW * 3 / 4, y, GuiTheme.TEXT_PRIMARY)
            y += 11
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    /** Label and one or two value columns for the selected terms. */
    private fun detailLines(): List<Triple<String, String, String>> {
        if (selected.isEmpty()) return emptyList()
        val a = terms[selected[0]]
        if (selected.size == 1) {
            val lines = arrayListOf(
                Triple("Profit", "${CoinFormat.coins(a.profit)} (${CoinFormat.coins(a.profitPerHour)}/h)", ""),
                Triple("Burrows", "${number(a.burrows)} (${one(a.burrowsPerHour)}/h)", ""),
                Triple("Mobs", number(a.mobs), ""),
                Triple("Hours", one(a.activeMs / 3_600_000.0), ""),
            )
            for (share in a.creatures) {
                lines.add(Triple(share.name, "${number(share.count.toDouble())} (${one(share.percent)}%)", ""))
            }
            return lines
        }
        val b = terms[selected[1]]
        val lines = arrayListOf(Triple("", "A: ${title(a)}", "B: ${title(b)}"))
        for (row in DianaRules.compare(a, b)) {
            lines.add(Triple(row.label, value(row.label, row.a), value(row.label, row.b)))
        }
        return lines
    }

    private fun value(label: String, amount: Double): String = when (label) {
        "Profit", "Profit/h" -> CoinFormat.coins(amount)
        "Burrows/h", "Hours" -> one(amount)
        else -> number(amount)
    }

    private fun title(term: DianaRules.TermStats): String =
        "Year ${term.year}" + if (term.year == currentYear) " (current)" else ""

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        if (event.button() != 0) return false
        val x = event.x()
        val y = event.y()
        if (x < panelX() + PAD || x >= panelX() + panelW() - PAD || y < listTop()) return false
        val row = ((y - listTop()) / ROW_H).toInt()
        val index = scroll + row
        if (row >= visibleRows() || index >= terms.size) return false
        if (!selected.remove(index)) {
            if (selected.size == 2) selected.removeAt(0)
            selected.add(index)
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        scroll = (scroll - scrollY.toInt()).coerceIn(0, maxOf(0, terms.size - visibleRows()))
        return true
    }

    private fun panelW(): Int = maxOf(1, minOf(560, width - 16))

    private fun panelX(): Int = (width - panelW()) / 2

    private fun listTop(): Int = TOP + 36

    /** The list takes up to half the panel; details and comparisons use the rest. */
    private fun visibleRows(): Int = maxOf(1, (height / 2 - listTop()) / ROW_H)

    private fun number(value: Double): String = String.format(Locale.ROOT, "%,d", value.toLong())

    private fun one(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    private companion object {
        const val TOP = 16
        const val PAD = 10
        const val ROW_H = 22
    }
}
