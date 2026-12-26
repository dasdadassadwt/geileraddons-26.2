package geiler.addons.client.profit

import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.location.Island
import geiler.addons.client.module.Module
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.DurationText
import java.util.Locale

/** What one [ProfitHud] draws and clicks: a profit tracker module, or one Collection Tracker. */
interface ProfitPanelSource {
    val common: ProfitSettings
    val ledger: ProfitRules.Ledger

    /** The header before anything was counted. */
    val fallbackTitle: String

    fun hudName(): String
    fun hudModule(): Module
    fun hudIslands(): Set<Island> = emptySet()

    /** False once the source is gone, so the HUD editor drops it. */
    fun editorListed(): Boolean = true

    fun shown(nowMs: Long): Boolean

    /** Bucket displayed in the panel for [view]. */
    fun panelBucket(view: String): ProfitRules.Bucket

    fun panelTitle(bucket: ProfitRules.Bucket): String = bucket.name.ifEmpty { fallbackTitle }

    /** Active duration in ms used for `/h` rates and the bottom time line. */
    fun panelActiveMs(view: String, bucket: ProfitRules.Bucket, nowMs: Long): Long

    /** Extra footer lines under the profit line (Minecraft color codes allowed). */
    fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> = emptyList()

    /** Whether the Pause/Resume link is shown in Session view. */
    fun supportsPause(): Boolean = true

    /** Removes an item id on Ctrl+click from the currently shown view. */
    fun removeItem(view: String, id: String) {
        ledger.remove(view, id)
    }

    /** Optional extra clickable control rows shown when chat or a container screen is open. */
    fun extraControlRows(): List<PanelStyle.ControlRow> = emptyList()

    /** Handles clicks on an option from [extraControlRows]; returns true if handled. */
    fun onExtraControlClick(action: String): Boolean = false

    fun resetShownSession()

    fun panelEvent(event: String)

    /** What the panel draws now; [open]: chat or an inventory is open. */
    fun panel(open: Boolean, offset: Int): ProfitHud.Panel {
        val now = System.currentTimeMillis()
        val view = common.view.value()
        val bucket = panelBucket(view)
        val mode = common.price.value()
        val summary = ProfitRules.summarize(bucket, ledger.total.hidden) { ProfitItems.price(it, mode) }
        val window = ProfitRules.window(summary.rows, common.rows.intValue(), open, offset)
        val rows = window.rows.map { row ->
            val display = ProfitItems.display(row.id)
            PanelStyle.Row(
                row.id, if (row.id == ProfitRules.COINS) "" else "${String.format(Locale.ROOT, "%,d", row.amount)}x", display.name, display.argb,
                if (row.priced) CoinFormat.coins(row.value) else "?", row.hidden,
                icon = if (common.icons.value()) ProfitItems.icon(row.id) else null, compactIcon = true,
            )
        }
        val activeMs = panelActiveMs(view, bucket, now)
        val others = when {
            window.others > 0 -> "§7+${window.others} others: §6${CoinFormat.coins(window.othersValue)}"
            open && summary.rows.size > window.rows.size -> "§7Scroll for more items"
            else -> ""
        }
        val footer = ArrayList<String>()
        val perHour = ProfitRules.perHour(summary.profit, activeMs)
        footer.add(
            (if (summary.profit >= 0) "§6" else "§c") + "Profit: ${CoinFormat.coins(summary.profit)}" +
                if (perHour != 0.0) " §7(${CoinFormat.coins(perHour)}/h)" else "",
        )
        if (summary.costs > 0) footer.add("§7Costs: §c-${CoinFormat.coins(summary.costs)}")
        footer.addAll(footer(bucket, summary, activeMs, view == ProfitRules.TOTAL))
        footer.add(
            "§7$view: ${DurationText.padded(activeMs, true)}" +
                if (supportsPause() && ledger.clock.paused) " §c(Paused)" else "",
        )
        return ProfitHud.Panel(panelTitle(bucket), rows, window.offset, others, footer)
    }
}
