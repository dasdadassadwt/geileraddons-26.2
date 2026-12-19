package geiler.addons.client.profit

import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.DurationText
import java.util.Locale

/** The settings every profit tracker has; each module owns its own instances. */
class ProfitSettings(val views: List<String> = ProfitRules.VIEWS) {
    val price = ChoiceSetting("Price", ProfitRules.INSTA_SELL, *ProfitRules.PRICE_MODES.toTypedArray())
    val view = ChoiceSetting("View", ProfitRules.SESSION, *views.toTypedArray())
    val rows = NumberSetting("Item Rows", 1f, 20f, 8f, true)
    val pause = NumberSetting("Pause After (s)", 5f, 600f, 60f, true)
    val hide = NumberSetting("Hide After Idle (s)", 10f, 1800f, 120f, true)
    val icons = BooleanSetting("Item Icons", true)

    fun all(): List<Setting> = listOf(price, view, rows, pause, hide, icons)
}

/**
 * One activity's profit tracker: it records gains into a [ProfitRules.Ledger], saves the total and owns the panel.
 * Subclasses only decide what counts and which footer lines the panel shows.
 */
abstract class ProfitTrackerModule(
    moduleName: String,
    description: String,
    category: Category,
    /** Names the saved total and the `/ga profit` argument. */
    val key: String,
    hudId: String,
    val common: ProfitSettings,
    extra: List<Setting> = emptyList(),
) : Module(moduleName, description, category, false, *(common.all() + extra).toTypedArray()), ItemGainFeed.Consumer {
    protected val diagnostics = moduleDiagnostics(category, 12, 200L, 400)
    private val store = ProfitStore("profit-$key.json", ProfitRules.Data::class.java, ProfitRules::Data)
    private var loaded: ProfitRules.Ledger? = null
    private var lastImportTry = 0L

    val ledger: ProfitRules.Ledger
        get() = loaded ?: ProfitRules.Ledger(store.load()).also { loaded = it }

    @JvmField
    val hud = ProfitHud(this, hudId)

    /** Islands the activity happens on; empty means anywhere. */
    open fun islands(): Set<Island> = emptySet()

    fun onActivityIsland(): Boolean = islands().isEmpty() || HypixelModApi.currentIsland() in islands()

    override fun wantsGains(): Boolean = isEnabled() && onActivityIsland()

    /** The header before anything was counted. */
    abstract val fallbackTitle: String

    /** Extra footer lines under the profit line (Minecraft color codes allowed). */
    open fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> = emptyList()

    /** A reason to show the panel although nothing was counted recently. */
    open fun wantsPanel(nowMs: Long): Boolean = false

    /** The sub-activity shown before the first activity, when [wantsPanel] shows the panel anyway. */
    open fun fallbackBucket(): String? = null

    /** Takes over an old tracker's total into [data]; false: not possible yet, ask again. */
    open fun importOld(data: ProfitRules.Data): Boolean = true

    /** Per tick while enabled. */
    open fun update(nowMs: Long) {}

    open fun diagnosticState(): String = ""

    override fun onSackReport(report: String) = diagnostics.event("SACK $report")

    fun shownKey(): String? = ledger.current ?: fallbackBucket()

    open fun shown(nowMs: Long): Boolean {
        if (!isEnabled()) return false
        if (wantsPanel(nowMs)) return true
        val clock = ledger.clock
        return ledger.current != null && (clock.paused || clock.idle(nowMs) < common.hide.intValue() * 1000L)
    }

    /** Bucket displayed in the panel for [view]; subclasses may aggregate multiple buckets (e.g. floor filters). */
    open fun panelBucket(view: String): ProfitRules.Bucket =
        shownKey()?.let { ledger.view(view).buckets[it] } ?: ProfitRules.Bucket()

    /** Active duration in ms used for `/h` rates and the bottom time line. */
    open fun panelActiveMs(view: String, bucket: ProfitRules.Bucket, nowMs: Long): Long {
        val key = shownKey() ?: return 0L
        return ledger.activeMs(view, key, nowMs)
    }

    /** Whether the Pause/Resume link is shown in Session view. */
    open fun supportsPause(): Boolean = true

    /** Removes an item id on Ctrl+click from the currently shown view. */
    open fun removeItem(view: String, id: String) {
        ledger.remove(view, id)
    }

    /** Optional extra clickable control rows shown when chat or a container screen is open. */
    open fun extraControlRows(): List<PanelStyle.ControlRow> = emptyList()

    /** Handles clicks on an option from [extraControlRows]; returns true if handled. */
    open fun onExtraControlClick(action: String): Boolean = false

    override fun onEnable() {
        ledger.pauseMs = common.pause.intValue() * 1000L
        diagnostics.enable(
            "price=${common.price.value()} view=${common.view.value()} rows=${common.rows.intValue()} " +
                "pauseS=${common.pause.intValue()} buckets=${ledger.total.buckets.size} loadFailed=${store.failed} ${diagnosticState()}",
        )
    }

    override fun onDisable() {
        persistNow()
        diagnostics.event("DISABLE changes=${ledger.changes}")
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        loaded?.let { store.save(it.total, it.changes, System.currentTimeMillis(), true) }
    }

    open fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        val ledger = ledger
        ledger.pauseMs = common.pause.intValue() * 1000L
        if (!ledger.total.imported && !store.failed && now - lastImportTry > IMPORT_RETRY_MS) {
            lastImportTry = now
            if (importOld(ledger.total)) {
                ledger.total.imported = true
                ledger.markChanged()
                diagnostics.event("IMPORT buckets=${ledger.total.buckets.size}")
            }
        }
        update(now)
        if (shown(now)) {
            val shards = ProfitItems.wantsShardPrices(panelBucket(common.view.value()).items.keys)
            if (shards.isNotEmpty()) ShardPriceFeed.tick(now, true, ShardPriceFeed.extraWanted(shards))
        }
        store.save(ledger.total, ledger.changes, now, false)
        diagnostics.statusOnChange {
            "current=${ledger.current ?: "none"} changes=${ledger.changes} paused=${ledger.clock.paused} " +
                "price=${common.price.value()} view=${common.view.value()} island=${HypixelModApi.currentIsland()} " +
                "sackUnresolved=${ItemGainFeed.unresolved} loadFailed=${store.failed} ${diagnosticState()}"
        }
    }

    open fun persistNow() {
        loaded?.let { store.save(it.total, it.changes, System.currentTimeMillis(), true) }
    }

    protected fun record(bucket: String, name: String, id: String, amount: Long, source: String) {
        val sack = source.equals(ItemGainFeed.Source.SACK.name, ignoreCase = true)
        if (ledger.item(bucket, name, id, amount, System.currentTimeMillis(), sack)) {
            diagnostics.event("ITEM bucket=${bucket.take(40)} id=${id.take(48)} amount=$amount source=$source")
        } else {
            diagnostics.event("SKIP id=${id.take(48)} amount=$amount source=$source reason=paused")
        }
    }

    protected fun count(bucket: String, name: String, counter: String, amount: Double = 1.0) {
        if (ledger.count(bucket, name, counter, amount, System.currentTimeMillis())) {
            diagnostics.event("COUNT bucket=${bucket.take(40)} counter=$counter amount=$amount")
        }
    }

    protected fun spend(bucket: String, name: String, coins: Long, source: String) {
        if (ledger.spend(bucket, name, coins, System.currentTimeMillis())) {
            diagnostics.event("COST bucket=${bucket.take(40)} coins=$coins source=$source")
        }
    }

    protected fun use(bucket: String, name: String, id: String, amount: Long) {
        if (ledger.use(bucket, name, id, amount, System.currentTimeMillis())) {
            diagnostics.event("USED bucket=${bucket.take(40)} id=${id.take(48)} amount=$amount")
        }
    }

    fun reset(): Int {
        ledger.resetAllSessions()
        diagnostics.event("RESET")
        return 1
    }

    open fun resetShownSession() {
        ledger.resetSession()
        diagnostics.event("RESET_SHOWN bucket=${ledger.current ?: "none"}")
    }

    fun resetTotal(): Int {
        ledger.resetTotal()
        persistNow()
        diagnostics.event("RESET_TOTAL")
        return 1
    }

    fun panelEvent(event: String) = diagnostics.event(event)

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
                row.id, if (row.id == ProfitRules.COINS) "" else "${grouped(row.amount)}x", display.name, display.argb,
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
        val title = bucket.name.ifEmpty { fallbackTitle }
        return ProfitHud.Panel(title, rows, window.offset, others, footer)
    }

    /** `12 (3.4/h)` for a footer counter. */
    protected fun rated(value: Double, activeMs: Long): String {
        val rate = ProfitRules.perHour(value, activeMs)
        return "§a${grouped(value.toLong())}" + if (rate > 0) " §7(${short(rate)}/h)" else ""
    }

    protected fun grouped(value: Long): String = String.format(Locale.ROOT, "%,d", value)

    protected fun short(value: Double): String =
        if (value >= 1_000) CoinFormat.coins(value) else String.format(Locale.ROOT, "%.1f", value)

    private companion object {
        const val IMPORT_RETRY_MS = 5_000L
    }
}
