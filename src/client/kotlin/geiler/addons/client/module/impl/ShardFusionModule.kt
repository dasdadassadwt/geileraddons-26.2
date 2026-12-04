package geiler.addons.client.module.impl

import geiler.addons.client.fusion.FusionBulkOptimizer
import geiler.addons.client.fusion.FusionCatalog
import geiler.addons.client.fusion.FusionMode
import geiler.addons.client.fusion.FusionRanker
import geiler.addons.client.fusion.FusionSort
import geiler.addons.client.fusion.Opportunity
import geiler.addons.client.fusion.Rankings
import geiler.addons.client.fusion.RouteLine
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.gui.ShardFusionScreen
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hunting.ShardPrice
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.utility.ClientThread
import net.minecraft.client.Minecraft
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shard Fusion: `/ga fusion` ranks shard fusion routes by profit from live bazaar order books, with a shopping list and
 * fusion order for any amount. Display only: it sends nothing to the server. Ranking and planning run on one worker
 * thread; the screen asks for them through [update] and [plan].
 */
class ShardFusionModule private constructor(
    private val mode: ChoiceSetting,
    private val sort: ChoiceSetting,
    private val steps: NumberSetting,
    private val crocodile: BooleanSetting,
    private val tax: NumberSetting,
    private val seconds: NumberSetting,
    private val background: BooleanSetting,
    show: ModuleAction,
) : Module(
    "Shard Fusion",
    "Ranks shard fusion routes by profit from live bazaar prices, with a shopping list for any amount. Open it with /ga fusion.",
    Category.HUNTING,
    false,
    mode, sort, steps, crocodile, tax, seconds, show, background,
) {
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 200L, 400)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-shard-fusion").also { t -> t.isDaemon = true } }

    private data class Key(val prices: Map<String, ShardPrice>, val mode: FusionMode, val tax: Double, val seconds: Int, val input: String, val crocodile: Boolean) {
        // Prices compare by identity: a new fetch is a new map, and deep equality over 325 books is wasted work.
        override fun equals(other: Any?): Boolean = other is Key && other.prices === prices && other.mode == mode && other.tax == tax &&
            other.seconds == seconds && other.input == input && other.crocodile == crocodile
        override fun hashCode(): Int = System.identityHashCode(prices) * 31 + listOf(mode, tax, seconds, input, crocodile).hashCode()
    }

    private data class PlanKey(val route: Opportunity, val target: Int, val key: Key)

    @Volatile private var catalog: FusionCatalog? = null
    @Volatile private var catalogError: String? = null
    private var catalogRequested = false
    @Volatile private var rankings: Rankings? = null
    @Volatile private var rankedKey: Key? = null
    @Volatile private var rankFailed = false
    @Volatile private var lastRankMs = -1L
    private var submittedKey: Key? = null
    private val rankGeneration = AtomicInteger()

    @Volatile private var planned: Pair<PlanKey, FusionBulkOptimizer.Result?>? = null
    private var submittedPlan: PlanKey? = null
    private var planAfter = 0L
    private val planGeneration = AtomicInteger()
    private var shows = 0

    /** The route pinned to the HUD: output, actions and target, with its text as planned when it was pinned. */
    private var pinned: Triple<String, Int, Int>? = null
    private var pinnedLines: List<HudLine> = emptyList()

    val hud = TextLinesPanel(
        "shard_fusion", "Shard Fusion", this, { true }, { pinnedLines },
        listOf(
            HudLine("Grove Shard - target 64", GuiTheme.TEXT_WARN),
            HudLine("Buy cost 1.20M", 0xFFAAAAAA.toInt()),
            HudLine("Materials to buy", GuiTheme.TEXT_PRIMARY),
            HudLine("64× Lapis Zombie Shard", 0xFFAAAAAA.toInt()),
            HudLine("Fusion order", GuiTheme.TEXT_PRIMARY),
            HudLine("1. 32× (5 Lapis Zombie + 5 Pest → 2 Grove)", 0xFFAAAAAA.toInt()),
        ),
        background = { background.value() },
    )

    init {
        group(SettingGroup("Ranking", mode, sort, steps, crocodile, tax, seconds, show), SettingGroup("HUD", background))
    }

    override fun onEnable() {
        diagnostics.enable("mode=${mode.value()} sort=${sort.value()} steps=${stepsFilter()} croc=${crocodile.value()} tax=${taxPercent()} pace=${pace()} background=${background.value()}")
    }

    override fun onDisable() = diagnostics.disable()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val c = catalog
        diagnostics.status {
            "catalog=${c != null} shards=${c?.shardCount ?: 0} recipes=${c?.recipeCount ?: 0} error=${catalogError ?: "-"} " +
                "prices=${ShardPriceFeed.status(System.currentTimeMillis())} books=${ShardPriceFeed.prices().values.count { p -> p.book != null }} " +
                "rankMs=$lastRankMs routes=${rankings?.byProfit?.size ?: 0} mode=${mode.value()} croc=${crocodile.value()} tax=${taxPercent()} pace=${pace()} " +
                "shows=$shows pinned=${pinned?.let { p -> "${p.first}/${p.second}/${p.third}" } ?: "-"} pinLines=${pinnedLines.size} suppressedEvents=$it"
        }
    }

    fun pinnedRoute(route: Opportunity, target: Int): Boolean = pinned == Triple(route.output, route.steps, target)

    /** Shows [lines] for [target] of [route] on the HUD until unpinned; turns the module on so the panel can show. */
    fun pin(route: Opportunity, target: Int, lines: List<RouteLine>) {
        pinned = Triple(route.output, route.steps, target)
        pinnedLines = lines.withIndex().map { (i, line) ->
            HudLine(line.text, if (i == 0) GuiTheme.TEXT_WARN else if (line.heading) GuiTheme.TEXT_PRIMARY else 0xFFAAAAAA.toInt())
        }
        if (!isEnabled()) setEnabled(true)
        note("PIN steps=${route.steps} target=$target lines=${lines.size}")
    }

    fun unpin(source: String) {
        if (pinned == null) return
        pinned = null
        pinnedLines = emptyList()
        note("UNPIN source=$source")
    }

    fun openScreen(source: String) {
        shows++
        ShardPriceFeed.wantDeep(System.currentTimeMillis())
        diagnostics.event("OPEN source=$source")
        val mc = Minecraft.getInstance()
        mc.execute { mc.gui.setScreen(ShardFusionScreen(mc.gui.screen())) }
    }

    /**
     * Called by the open screen every tick: keeps deep prices coming, loads the catalog once and starts a ranking when
     * prices or a setting changed. [input] is the input-shard search.
     */
    fun update(input: String) {
        val now = System.currentTimeMillis()
        ShardPriceFeed.wantDeep(now)
        ShardPriceFeed.tick(now, true)
        if (!catalogRequested) {
            catalogRequested = true
            worker.execute { loadCatalog() }
        }
        val c = catalog ?: return
        if (!ShardPriceFeed.hasDeep()) return
        val key = Key(ShardPriceFeed.prices(), mode(), taxPercent(), pace(), input.trim(), crocodile.value())
        if (key == submittedKey) return
        submittedKey = key
        val generation = rankGeneration.incrementAndGet()
        worker.execute {
            if (generation != rankGeneration.get()) return@execute
            val start = System.nanoTime()
            try {
                val result = FusionRanker.rank(c, key.prices, key.mode, key.tax, key.seconds, key.input, key.crocodile)
                if (generation != rankGeneration.get()) return@execute
                lastRankMs = (System.nanoTime() - start) / 1_000_000
                rankings = result
                rankedKey = key
                rankFailed = false
                note("RANK mode=${key.mode.name} input=${key.input.isNotEmpty()} croc=${key.crocodile} results=${result.byProfit.size} ms=$lastRankMs")
            } catch (e: RuntimeException) {
                if (generation != rankGeneration.get()) return@execute
                rankFailed = true
                note("RANK_FAILED type=${e.javaClass.simpleName}")
            }
        }
    }

    private fun loadCatalog() {
        val start = System.nanoTime()
        try {
            val c = FusionCatalog.load()
            catalog = c
            note("CATALOG shards=${c.shardCount} recipes=${c.recipeCount} ms=${(System.nanoTime() - start) / 1_000_000}")
        } catch (e: Exception) {
            catalogError = e.javaClass.simpleName
            note("CATALOG error=${e.javaClass.simpleName}")
        }
    }

    /** The recipe catalog once the worker has read it. */
    fun catalog(): FusionCatalog? = catalog

    /** The routes for the settings in use right now; null while the first ranking runs. */
    fun rankings(): Rankings? = rankings

    /** True while the shown rankings are older than the current settings or prices. */
    fun ranking(): Boolean = submittedKey != null && submittedKey != rankedKey

    fun failed(): Boolean = rankFailed

    fun catalogMissing(): Boolean = catalogError != null

    /**
     * The optimized shopping list for [target] of [route]: null while it is worked out (debounced 150 ms after a
     * change), or a pair whose result is null when planning failed.
     */
    fun plan(route: Opportunity, target: Int): FusionBulkOptimizer.Result? {
        val key = rankedKey ?: return null
        val c = catalog ?: return null
        val want = PlanKey(route, target, key)
        planned?.let { if (it.first == want) return it.second }
        val now = System.nanoTime()
        if (want != submittedPlan) {
            submittedPlan = want
            planAfter = now + 150_000_000L
            return null
        }
        if (now < planAfter) return null
        planAfter = Long.MAX_VALUE
        val generation = planGeneration.incrementAndGet()
        val inputs = rankings?.inputNames ?: emptySet()
        worker.execute {
            if (generation != planGeneration.get()) return@execute
            val start = System.nanoTime()
            val result = try {
                FusionBulkOptimizer.optimize(c, route, target, key.prices, key.mode, inputs, key.crocodile)
            } catch (e: RuntimeException) {
                note("PLAN_FAILED type=${e.javaClass.simpleName}")
                null
            }
            if (result != null) {
                note("PLAN target=$target actions=${result.batch.actions} cost=${result.purchaseCost.toLong()} ms=${(System.nanoTime() - start) / 1_000_000}")
            }
            if (generation == planGeneration.get()) planned = want to result
        }
        return null
    }

    /** True when [plan] failed for these inputs. */
    fun planFailed(route: Opportunity, target: Int): Boolean = planned?.let { it.first.route == route && it.first.target == target && it.second == null } ?: false

    /** Diagnostics from any thread go through the client thread, like every other module event. */
    fun note(text: String) {
        ClientThread.run { diagnostics.event(text) }
    }

    fun mode(): FusionMode = FusionMode.of(mode.value())
    fun setMode(value: FusionMode) { mode.setValue(value.label); note("UI MODE ${value.name}") }
    fun sort(): FusionSort = FusionSort.of(sort.value())
    fun setSort(value: FusionSort) { sort.setValue(value.label); note("UI SORT ${value.name}") }
    fun stepsFilter(): Int = steps.value().toInt()
    fun setStepsFilter(value: Int) { steps.setValue(value.toFloat()); note("UI STEPS $value") }
    fun crocodile(): Boolean = crocodile.value()
    fun setCrocodile(value: Boolean) { crocodile.setValue(value); note("UI CROC $value") }
    fun taxPercent(): Double = Math.round(tax.value() * 100.0) / 100.0
    fun taxSetting(): NumberSetting = tax
    fun pace(): Int = seconds.value().toInt()
    fun paceSetting(): NumberSetting = seconds

    companion object {
        @JvmField
        val INSTANCE: ShardFusionModule = ShardFusionModule(
            ChoiceSetting("Price Mode", FusionMode.BUY_SELL.label, *FusionMode.entries.map { it.label }.toTypedArray()),
            ChoiceSetting("Sort", FusionSort.PROFIT.label, *FusionSort.entries.map { it.label }.toTypedArray()),
            NumberSetting("Fusion Actions", "Fusion Actions (0 = Any)", 0f, FusionRanker.MAX_STEPS.toFloat(), 0f, true),
            BooleanSetting("Crocodile X", "Crocodile X (20% Double Reptile Yield)", false),
            NumberSetting("Bazaar Tax", "Bazaar Tax %", 0f, 10f, 1.25f, false, true),
            NumberSetting("Seconds Per Fusion", 1f, 120f, 10f, true),
            BooleanSetting("Background", true),
            ModuleAction("Open Shard Fusion", "Open the route ranking (same as /ga fusion).", Runnable { INSTANCE.openScreen("action") }),
        )
    }
}
