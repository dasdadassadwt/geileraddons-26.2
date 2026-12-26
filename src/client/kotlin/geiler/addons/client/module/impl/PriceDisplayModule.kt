package geiler.addons.client.module.impl

import geiler.addons.client.utility.SkyblockItems
import geiler.addons.GeilerAddons
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.Setting
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.net.BoundedHttpBodyReader
import geiler.addons.client.pricing.NetworthSupport
import geiler.addons.client.pricing.NeuRecipes
import geiler.addons.client.pricing.PriceLines
import geiler.addons.client.pricing.PriceItem
import geiler.addons.client.pricing.PriceOptions
import geiler.addons.client.pricing.PriceParsing
import geiler.addons.client.pricing.PriceSnapshot
import geiler.addons.client.pricing.Recipe
import geiler.addons.client.pricing.SkyblockItemIds
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Price lines in item tooltips: NPC, George, Bazaar, Lowest BIN, average BIN and Motes prices (Skyblocker's Item
 * Tooltip, LGPL-3.0). Settings, defaults, line wording and the hysky.de data sets follow Skyblocker; the code is
 * written independently. Crafting Cost reads recipes from the NotEnoughUpdates item repository. Estimated Item Value
 * is not part of this module yet.
 */
class PriceDisplayModule private constructor(private val s: Settings) : Module(
    "Price Display",
    "Shows NPC, George, Motes, Bazaar and auction house prices in item tooltips.",
    Category.VISUAL,
    false,
    s.npcPrice, s.georgePrice, s.motesPrice, s.averageBin, s.averageType, s.lowestBin, s.bazaarPrice,
    s.craftingCost, s.essenceCost, s.estimatedValue, s.refresh,
) {
    private enum class Dataset(val url: String, val cacheable: Boolean) {
        NPC("https://hysky.de/api/npcprice", true),
        BAZAAR("https://hysky.de/api/bazaar", false),
        LOWEST_BIN("https://hysky.de/api/auctions/lowestbins", false),
        ONE_DAY("https://hysky.de/api/auctions/lowestbins/average?days=1", false),
        THREE_DAY("https://hysky.de/api/auctions/lowestbins/average?days=3", false),
        MOTES("https://hysky.de/api/motesprice", true),
        GEORGE("https://hysky.de/api/georgeprices", true),
        ITEMS(NetworthSupport.ITEMS_URL, true),
        SHARDS("https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/attribute_shards.json", true),
    }

    @Volatile
    private var data = PriceSnapshot()

    /** Attribute shard display name -> Bazaar id; the Bazaar lists each shard under its own id, not `ATTRIBUTE_SHARD`. */
    @Volatile
    private var shardNames: Map<String, String> = emptyMap()
    private var shardsResolved = 0L
    private var shardsUnresolved = 0L

    @Volatile
    private var recipes: Map<String, Recipe> = emptyMap()

    /** The modules that currently need prices even with this module off (a copy-on-write set, so any thread reads it). */
    @Volatile
    private var demands: Set<Demand> = emptySet()

    private var calculator: NeuRecipes.Calculator? = null
    private var calculatorMode: String? = null
    private var recipeStatus = "not loaded"
    private val fetching = HashSet<Dataset>()
    private val loadedAt = HashMap<Dataset, Long>()
    private val status = HashMap<Dataset, String>()
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "geileraddons-price-display").also { it.isDaemon = true }
    }
    private var ticksSinceRefresh = REFRESH_TICKS
    private var linesAdded = 0L
    private var rngLines = 0L
    private var rngUnknown = 0L
    private var lastRngUnknown = ""
    private var menuIdsSource: ItemListRepository.Compiled? = null
    private var menuIds: Map<String, String> = emptyMap()
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 100L, 320)

    override fun isSettingVisible(setting: Setting): Boolean = setting !== s.averageType || s.averageBin.value()

    override fun onEnable() {
        ticksSinceRefresh = REFRESH_TICKS
        diagnostics.enable(
            "npc=${s.npcPrice.value()} george=${s.georgePrice.value()} motes=${s.motesPrice.value()} " +
                "avg=${s.averageBin.value()}/${s.averageType.value()} lbin=${s.lowestBin.value()} bz=${s.bazaarPrice.value()}",
        )
    }

    override fun onDisable() {
        diagnostics.disable()
    }

    private fun onSkyblock(): Boolean {
        val island = HypixelModApi.currentIsland()
        return island != Island.NONE && island != Island.OTHER
    }

    /** The price data downloaded so far (empty maps until a data set arrives). */
    fun prices(): PriceSnapshot = data

    /** Attribute shard display name -> Bazaar id map downloaded so far. */
    fun shardNames(): Map<String, String> = shardNames

    /** The modules that can ask for prices. Item List needs Bazaar, Lowest BIN and NPC; Visitor Shopping List, Hunting Methods and Missing Enchants only the Bazaar; Container Value also the item, 3-day average and shard data; the others Bazaar and Lowest BIN. */
    enum class Demand(val lowestBin: Boolean) {
        ITEM_LIST(true),
        VISITOR_SHOPPING(false),
        PROFIT(true),
        CROESUS(true),
        HUNTING(false),
        CONTAINER_VALUE(true),
        MARKET_AUTOFILL(true),
        ACCESSORY_HELPER(true),
        ENCHANT_UPGRADES(false),
        CURRENCY_VALUE(true),
        SUPERPAIRS(true),
    }

    /** Turns [source]'s price demand on or off; switching it on asks for a refresh on the next tick. */
    @Synchronized
    fun setDemand(source: Demand, on: Boolean) {
        val current = demands
        if (on == (source in current)) return
        demands = if (on) current + source else current - source
        if (on) ticksSinceRefresh = REFRESH_TICKS
    }

    /** Milliseconds since the Bazaar data last arrived, or null before it has. */
    @Synchronized
    fun bazaarAgeMillis(): Long? = loadedAt[Dataset.BAZAAR]?.let { System.currentTimeMillis() - it }

    /** Milliseconds since the lowest BIN data last arrived, or null before it has. */
    @Synchronized
    fun lowestBinAgeMillis(): Long? = loadedAt[Dataset.LOWEST_BIN]?.let { System.currentTimeMillis() - it }

    private fun wanted(dataset: Dataset): Boolean = when (dataset) {
        Dataset.NPC -> s.npcPrice.value() || Demand.ITEM_LIST in demands || Demand.PROFIT in demands || Demand.CURRENCY_VALUE in demands
        Dataset.BAZAAR -> s.bazaarPrice.value() || demands.isNotEmpty() || craftingOn() || s.essenceCost.value() || s.estimatedValue.value()
        Dataset.LOWEST_BIN -> s.lowestBin.value() || demands.any { it.lowestBin } || craftingOn() || s.estimatedValue.value()
        Dataset.ONE_DAY -> s.averageBin.value() && s.averageType.value() != "THREE_DAY"
        Dataset.THREE_DAY -> (s.averageBin.value() && s.averageType.value() != "ONE_DAY") || estimating() || Demand.ACCESSORY_HELPER in demands
        Dataset.MOTES -> s.motesPrice.value() && HypixelModApi.currentIsland() == Island.THE_RIFT
        Dataset.GEORGE -> s.georgePrice.value()
        Dataset.ITEMS -> estimating() || Demand.ACCESSORY_HELPER in demands
        Dataset.SHARDS -> s.bazaarPrice.value() || estimating() || Demand.MARKET_AUTOFILL in demands
    }

    private fun estimating() = s.estimatedValue.value() || Demand.CONTAINER_VALUE in demands

    private fun craftingOn() = s.craftingCost.value() != "OFF"

    fun tick() {
        val enabled = isEnabled()
        if (!enabled && demands.isEmpty()) return
        if (enabled) diagnostics.advance()
        if (!onSkyblock()) return
        if (++ticksSinceRefresh >= REFRESH_TICKS) {
            ticksSinceRefresh = 0
            calculator = null
            refresh(force = false)
        }
        if (craftingOn() && recipes.isEmpty()) {
            ItemListRepository.craftTable()?.let { recipes = it; recipeStatus = "ok shared ${it.size}" } ?: ItemListRepository.request()
        }
        diagnostics.status {
            "island=${HypixelModApi.currentIsland()} loaded=${statusText()} " +
                "recipes=${recipes.size}($recipeStatus) shards=${shardNames.size} shardsResolved=$shardsResolved " +
                "shardsUnresolved=$shardsUnresolved linesAdded=$linesAdded rngLines=$rngLines rngUnknown=$rngUnknown " +
                "lastRngUnknown=$lastRngUnknown suppressedEvents=$it"
        }
    }

    /** Starts a download for every wanted data set that is stale; [force] also refreshes the cacheable ones. */
    @Synchronized
    private fun refresh(force: Boolean) {
        val now = System.currentTimeMillis()
        for (dataset in Dataset.entries) {
            if (!wanted(dataset) || dataset in fetching) continue
            val age = now - (loadedAt[dataset] ?: 0L)
            if (!force && dataset.cacheable && loadedAt.containsKey(dataset) && age < CACHEABLE_MILLIS) continue
            fetching.add(dataset)
            executor.execute { download(dataset) }
        }
    }

    private fun download(dataset: Dataset) {
        var outcome: String
        try {
            val request = HttpRequest.newBuilder(URI.create(dataset.url))
                .timeout(Duration.ofSeconds(20)).header("User-Agent", GeilerAddons.MOD_ID).GET().build()
            val response = BoundedHttpBodyReader.send(client, request, MAX_BYTES, Duration.ofSeconds(25))
            outcome = if (response.statusCode() != 200) {
                "HTTP ${response.statusCode()}"
            } else {
                apply(dataset, String(response.body(), StandardCharsets.UTF_8))
            }
        } catch (exception: Exception) {
            outcome = "failed ${exception.javaClass.simpleName}"
        }
        synchronized(this) {
            fetching.remove(dataset)
            status[dataset] = outcome
            if (outcome.startsWith("ok")) loadedAt[dataset] = System.currentTimeMillis()
        }
        Minecraft.getInstance().execute { diagnostics.event("DOWNLOAD ${dataset.name} $outcome") }
    }

    @Synchronized
    private fun statusText(): String = status.entries.joinToString(",") { "${it.key}:${it.value}" }

    /** Runs only on the single price-display worker, the one writer of [data], so parsing needs no lock. */
    private fun apply(dataset: Dataset, body: String): String {
        val current = data
        fun doubles() = PriceParsing.doubleMap(body)
        return when (dataset) {
            Dataset.NPC -> doubles()?.let { data = copy(current, npc = it); "ok ${it.size}" }
            Dataset.GEORGE -> doubles()?.let { data = copy(current, george = it); "ok ${it.size}" }
            Dataset.LOWEST_BIN -> doubles()?.let { data = copy(current, lowestBin = it); "ok ${it.size}" }
            Dataset.ONE_DAY -> doubles()?.let { data = copy(current, oneDay = it); "ok ${it.size}" }
            Dataset.THREE_DAY -> doubles()?.let { data = copy(current, threeDay = it); "ok ${it.size}" }
            Dataset.MOTES -> PriceParsing.intMap(body)?.let { data = copy(current, motes = it); "ok ${it.size}" }
            Dataset.BAZAAR -> PriceParsing.bazaar(body)?.let { data = copy(current, bazaar = it); "ok ${it.size}" }
            Dataset.ITEMS -> NetworthSupport.load(body)?.let { "ok $it" }
            Dataset.SHARDS -> PriceParsing.shardNames(body)?.takeIf { it.isNotEmpty() }?.let { shardNames = it; "ok ${it.size}" }
        } ?: "invalid data"
    }

    private fun copy(
        c: PriceSnapshot,
        npc: Map<String, Double>? = c.npc,
        george: Map<String, Double>? = c.george,
        motes: Map<String, Int>? = c.motes,
        bazaar: Map<String, geiler.addons.client.pricing.BazaarProduct>? = c.bazaar,
        lowestBin: Map<String, Double>? = c.lowestBin,
        oneDay: Map<String, Double>? = c.oneDayAverage,
        threeDay: Map<String, Double>? = c.threeDayAverage,
    ) = PriceSnapshot(npc, george, motes, bazaar, lowestBin, oneDay, threeDay)

    /** The id [tag]'s item is priced under; an attribute shard is looked up by its [name] (and counted for the diagnostics). */
    fun marketId(tag: net.minecraft.nbt.CompoundTag, name: String): String {
        if (SkyblockItemIds.id(tag) == "ATTRIBUTE_SHARD") {
            val shard = SkyblockItemIds.shardApiId(name, shardNames)
            if (shard != null) {
                shardsResolved++
                return shard
            }
            shardsUnresolved++
        }
        return SkyblockItemIds.apiId(tag)
    }

    /** Appends the price lines for [stack] to a tooltip being built. */
    fun addToTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (!isEnabled() || !onSkyblock() || lines.isEmpty()) return
        val tag = SkyblockItems.readTag(stack)
        val id = tag?.let { SkyblockItemIds.id(it) }.orEmpty()
        if (tag == null || id.isEmpty()) {
            addRngDropLines(stack, lines)
            return
        }
        val lore = SkyblockItems.loreLines(stack)
        val count = maxOf(PriceLines.displayedCount(geiler.addons.client.utility.SkyblockItems.realName(stack), lore, lines.first().string) ?: stack.count, 1)
        val options = options()
        val apiId = marketId(tag, geiler.addons.client.utility.SkyblockItems.realName(stack))
        val built = ArrayList(PriceLines.build(data, options, PriceItem(id, apiId, count, SkyblockItemIds.pet(tag))))
        val extras = ArrayList<String>()
        if (s.essenceCost.value() && inEssenceShop()) {
            val sell = HashMap<String, Long>()
            for (type in PriceLines.ESSENCE_TYPES) {
                data.bazaar?.get("ESSENCE_$type")?.sellPrice?.let { sell[type] = it.toLong() }
            }
            PriceLines.essenceLine(lines.joinToString(" ") { it.string }, sell)?.let { extras.add(it) }
        }
        if (craftingOn()) craftCost(SkyblockItemIds.neuName(tag))?.let { cost -> PriceLines.craftLine(cost, count)?.let { extras.add(it) } }
        if (s.estimatedValue.value() && data.bazaar?.containsKey(apiId) != true) {
            val value = NetworthSupport.estimate(data, tag, count)
            if (value > 0) extras.add("§6Est. Item Value: §r" + PriceLines.coins(value, count, true))
        }
        if (extras.isNotEmpty()) {
            val at = built.indexOfFirst { it.startsWith("§dMotes") }.let { if (it < 0) built.size else it }
            built.addAll(at, extras)
        }
        if (built.isEmpty()) return
        linesAdded += built.size
        for (text in built) lines.add(Component.literal(text))
    }

    private fun options() = PriceOptions(
        s.npcPrice.value(), s.georgePrice.value(), s.motesPrice.value(), s.averageBin.value(),
        s.averageType.value(), s.lowestBin.value(), s.bazaarPrice.value(),
    )

    /** Price lines for one drop of the Experimentation Table RNG menu, whose icons are named but carry no item data. */
    private fun addRngDropLines(stack: ItemStack, lines: MutableList<Component>) {
        if (!SkyblockItemIds.isRngDrop(screenTitle(), SkyblockItems.loreLines(stack))) return
        val name = SkyblockItems.realName(stack)
        val apiId = menuApiId(name)
        if (apiId == null) {
            if (ItemListRepository.compiled != null) {
                rngUnknown++
                lastRngUnknown = name
            }
            return
        }
        // Always one: the menu shows the enchant level as the stack size.
        val built = PriceLines.build(data, options(), PriceItem(apiId, apiId, 1, null))
        rngLines += built.size
        for (text in built) lines.add(Component.literal(text))
    }

    /** The price id of a menu icon known only by its display [name] (NEU item list), or null until the list loads or when unknown. */
    fun menuApiId(name: String): String? {
        val compiled = ItemListRepository.compiled
        if (compiled == null) {
            ItemListRepository.request()
            return null
        }
        if (compiled !== menuIdsSource) {
            menuIds = SkyblockItemIds.menuIds(compiled.entries)
            menuIdsSource = compiled
        }
        return menuIds[name]?.let { SkyblockItemIds.priceId(it, false) }
    }

    private fun screenTitle(): String = Minecraft.getInstance().gui.screen()?.title?.string.orEmpty()

    private fun inEssenceShop(): Boolean = ESSENCE_SHOP.matches(screenTitle())

    /** The crafting cost of one item, or null while data is missing or there is no recipe. */
    private fun craftCost(neuId: String): Double? {
        val bazaar = data.bazaar ?: return null
        val lowestBin = data.lowestBin ?: return null
        if (recipes.isEmpty()) return null
        val mode = s.craftingCost.value()
        var calc = calculator
        if (calc == null || calculatorMode != mode) {
            calc = NeuRecipes.Calculator(recipes, bazaar, lowestBin, mode == "BUY_ORDER")
            calculator = calc
            calculatorMode = mode
        }
        return calc.itemCost(neuId).takeIf { it > 0 }
    }

    class Settings {
        val npcPrice = BooleanSetting("Enable NPC Price", true)
        val georgePrice = BooleanSetting("Enable George Pet Sell Price", true)
        val motesPrice = BooleanSetting("Enable Motes Price", true)
        val averageBin = BooleanSetting("Enable Avg. BIN Price", true)
        val averageType = ChoiceSetting(
            "Average Type", "THREE_DAY",
            mapOf("ONE_DAY" to "1-day price", "THREE_DAY" to "3-day price", "BOTH" to "Both"),
            "ONE_DAY", "THREE_DAY", "BOTH",
        )
        val lowestBin = BooleanSetting("Enable Lowest BIN Price", true)
        val bazaarPrice = BooleanSetting("Enable Bazaar buy/sell Price", true)
        val craftingCost = ChoiceSetting(
            "Crafting Cost", "OFF",
            mapOf("SELL_ORDER" to "Buy Order", "BUY_ORDER" to "Buy Instantly", "OFF" to "Off"),
            "SELL_ORDER", "BUY_ORDER", "OFF",
        )
        val essenceCost = BooleanSetting("Show Essence Cost", true)
        val estimatedValue = BooleanSetting("Enable Estimated Item Value", true)
        val refresh = ModuleAction("Refresh Prices", "Downloads the price data again.", Runnable { INSTANCE.refresh(true) })
    }

    companion object {
        private const val REFRESH_TICKS = 1200
        private const val CACHEABLE_MILLIS = 3_600_000L
        private const val MAX_BYTES = 16_000_000
        private val ESSENCE_SHOP = Regex("\\S+ Essence Shop")

        @JvmField
        val INSTANCE = PriceDisplayModule(Settings())
    }
}
