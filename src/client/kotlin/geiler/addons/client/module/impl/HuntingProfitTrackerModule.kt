package geiler.addons.client.module.impl

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.hunting.ShardValue
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.DurationText
import geiler.addons.client.utility.ModPaths
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import java.nio.file.Path
import kotlin.math.roundToLong

/**
 * Hunting Profit Tracker: counts the shards and mobs every hunting method gives (captures, nets and black holes,
 * fishing, charms; loot share adds shards only) and shows their coins after bazaar tax, shards and mobs per hour on a
 * movable panel. After [pauseSetting] seconds without a gain the clock pauses and the panel hides until the next gain.
 * Only shards in the `/ga hunting` list count; others are skipped. The group name (or mob) of the shard gained last
 * is shown under the header. The panel
 * shows either the session or the all-time total (time, mobs, shards, profit): a left click on the time line (chat
 * open) switches them, a left click on the price text in the header switches Insta-Sell and Sell Offer. The session
 * resets with `/ga huntprofit reset`; the total is saved to `hunting-profit-total.json` and resets only with
 * `/ga huntprofit reset total`.
 */
class HuntingProfitTrackerModule private constructor() : Module(
    "Hunting Profit Tracker",
    "Counts shards and mobs from every hunting method and shows their bazaar value and rates for the session or all time. Click the price or time text to switch.",
    Category.HUNTING,
    false,
    priceSetting, viewSetting, rowsSetting, pauseSetting, hideEmptySetting,
) {
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 200L, 300)
    private var session = HuntingProfitRules.Session(pauseMs())
    private var bazaarIds: Map<String, String> = emptyMap()
    private var gains = 0
    private var skipped = 0
    private var paused = false

    /** The `/ga hunting` method or group of the shard gained last. */
    private var currentMethod: HuntingProfitRules.MethodRef? = null

    /** The time line as drawn last frame, for the click hit test. */
    private var lastTimeText = ""

    private var total: HuntingProfitRules.TotalTime? = null
    private var totalDirty = false
    private var lastTotalSaveMs = 0L

    val hud = TextLinesPanel(
        "hunting_profit", "Hunting Profit", this,
        { (!hideEmptySetting.value() || session.total() > 0) && !session.isPaused(System.currentTimeMillis()) }, ::lines,
        listOf(
            HudLine("Hunting Profit (Insta-Sell)", GuiTheme.TEXT_WARN),
            HudLine("Tiki", 0xFF55FFFF.toInt()),
            HudLine("Session: 12m 05s", 0xFFAAAAAA.toInt()),
            HudLine("Mobs: 42 (210/h)  Shards: 37 (185/h)", 0xFFAAAAAA.toInt()),
            HudLine("Profit: 1.24M  (6.15M/h)", 0xFFFFAA00.toInt()), HudLine("Bal x12: 640.2k", 0xFFFFFFFF.toInt()),
        ),
        onClick = ::onHudClick,
    )

    private fun pauseMs(): Long = pauseSetting.intValue() * 1000L

    override fun onEnable() {
        session = HuntingProfitRules.Session(pauseMs())
        currentMethod = null
        gains = 0
        skipped = 0
        paused = false
        diagnostics.enable(
            "price=${priceSetting.value()} view=${viewSetting.value()} rows=${rowsSetting.intValue()} " +
                "pauseS=${pauseSetting.intValue()} totalMs=${total().activeMs} totalShards=${total().total()}",
        )
    }

    override fun onDisable() {
        saveTotal(force = true)
        diagnostics.event("DISABLE gains=$gains mobs=${session.mobs} shards=${session.total()} totalMs=${total().activeMs}")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        if (bazaarIds.isEmpty()) loadNames()
        val shown = if (viewSetting.value() == HuntingProfitRules.VIEW_TOTAL) total().counts else session.counts
        if (shown.isNotEmpty()) {
            val grew = ShardPriceFeed.extraWanted(shown.keys.mapNotNull { bazaarIds[HuntingProfitRules.key(it)] })
            ShardPriceFeed.tick(now, true, grew)
        }
        val nowPaused = session.isPaused(now)
        if (nowPaused != paused) {
            paused = nowPaused
            diagnostics.event(if (paused) "PAUSED after=${pauseSetting.intValue()}s mobs=${session.mobs}" else "RESUMED mobs=${session.mobs}")
            if (paused) saveTotal(force = true)
        }
        if (totalDirty && now - lastTotalSaveMs > TOTAL_SAVE_MS) saveTotal(force = false)
        diagnostics.statusOnChange {
            "gains=$gains mobs=${session.mobs} shards=${session.total()} species=${session.counts.size} skipped=$skipped " +
                "names=${bazaarIds.size} paused=$paused price=${priceSetting.value()} view=${viewSetting.value()} " +
                "method=${currentMethod?.key ?: "none"} totalMs=${total().activeMs} totalShards=${total().total()} " +
                "prices=${ShardPriceFeed.status(now)}"
        }
    }

    private fun loadNames() {
        val cat = geiler.addons.client.hunting.AttributeShards.catalog() ?: return
        bazaarIds = cat.bazaarByDisplayKey
        diagnostics.event("NAMES shards=${bazaarIds.size}")
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        val gain = HuntingProfitRules.parse(plain) ?: return
        val bazaarId = bazaarIds[HuntingProfitRules.key(gain.shard)]
        val methods = HuntingMethodsModule.INSTANCE
        // Only shards added in `/ga hunting` count; anything else is ignored.
        val ref = HuntingProfitRules.methodOf(bazaarId, methods.methodList(), methods.groupList())
        if (ref == null) {
            skipped++
            diagnostics.event("SKIP shard=${gain.shard.take(32)} amount=${gain.amount} known=${bazaarId != null} reason=not_in_hunting_list")
            return
        }
        val now = System.currentTimeMillis()
        total().add(session.add(gain, now))
        total().add(gain)
        totalDirty = true
        gains++
        currentMethod = ref
        diagnostics.event(
            "GAIN shard=${gain.shard.take(32)} amount=${gain.amount} mob=${gain.mob} known=${bazaarId != null} " +
                "method=${ref?.key?.take(40) ?: "none"} total=${session.total()} mobs=${session.mobs}",
        )
    }

    fun reset(): Int {
        session = HuntingProfitRules.Session(pauseMs())
        currentMethod = null
        paused = false
        diagnostics.event("RESET pauseS=${pauseSetting.intValue()}")
        return 1
    }

    fun resetTotal(): Int {
        total().clear()
        saveTotal(force = true)
        diagnostics.event("RESET_TOTAL")
        return 1
    }

    /**
     * Left click on the price text switches the price mode, on the time text the session/total view; other clicks are
     * left to the rest of the HUD.
     */
    private fun onHudClick(localX: Double, localY: Double, button: Int): Boolean {
        if (button != 0) return false
        val font = Minecraft.getInstance().font
        val step = font.lineHeight + 1
        val prefix = font.width(HEADER_PREFIX)
        val end = prefix + font.width("(${priceSetting.value()})")
        if (HuntingProfitRules.hitsSpan(localX, localY, hud.padding(), step, prefix, end)) {
            priceSetting.setValue(HuntingProfitRules.nextPrice(priceSetting.value()))
            diagnostics.event("PRICE mode=${priceSetting.value()}")
            return true
        }
        val timeLine = if (currentMethod != null) 2 else 1
        if (HuntingProfitRules.hitsSpan(localX, localY, hud.padding(), step, 0, font.width(lastTimeText), timeLine)) {
            viewSetting.setValue(HuntingProfitRules.nextView(viewSetting.value()))
            diagnostics.event("VIEW mode=${viewSetting.value()}")
            return true
        }
        return false
    }

    private fun lines(): List<HudLine> {
        val now = System.currentTimeMillis()
        val offers = priceSetting.value() == HuntingProfitRules.SELL_OFFER
        val all = viewSetting.value() == HuntingProfitRules.VIEW_TOTAL
        val counts = if (all) total().counts else session.counts
        val mobs = if (all) total().mobs else session.mobs
        val shards = if (all) total().total() else session.total()
        val active = if (all) total().activeMs + session.runningMs(now) else session.activeAt(now)
        val values = valuesOf(counts, offers)
        val coins = values.sumOf { it.second }
        val out = ArrayList<HudLine>()
        out += HudLine("$HEADER_PREFIX(${priceSetting.value()})", GuiTheme.TEXT_WARN)
        currentMethod?.let { out += HudLine(it.name.take(40), 0xFF55FFFF.toInt()) }
        lastTimeText = "${viewSetting.value()}: ${DurationText.padded(active, true)}"
        out += HudLine(lastTimeText, 0xFFAAAAAA.toInt())
        out += HudLine("Mobs: $mobs (${rate(mobs, active)}/h)  Shards: $shards (${rate(shards, active)}/h)", 0xFFAAAAAA.toInt())
        val perHour = ShardValue.perHour(coins, active)
        out += HudLine("Profit: ${CoinFormat.coins(coins)}" + if (perHour > 0) "  (${CoinFormat.coins(perHour)}/h)" else "", 0xFFFFAA00.toInt())
        if (!ShardPriceFeed.hasPrices() && shards > 0) out += HudLine("Loading prices...", 0xFF888888.toInt())
        for ((shard, value) in values.take(rowsSetting.intValue())) {
            out += HudLine("$shard x${counts[shard]}: ${CoinFormat.coins(value)}", 0xFFFFFFFF.toInt())
        }
        return out
    }

    private fun valuesOf(counts: Map<String, Int>, offers: Boolean) =
        HuntingProfitRules.values(counts, { bazaarIds[HuntingProfitRules.key(it)] }, ShardPriceFeed.prices(), offers)

    private fun rate(count: Int, activeMs: Long): String = HuntingProfitRules.perHour(count, activeMs).roundToLong().toString()

    private fun total(): HuntingProfitRules.TotalTime = total
        ?: (totalPath()?.let { ClientJsonFile.read(it, HuntingProfitRules.TotalTime::class.java) } ?: HuntingProfitRules.TotalTime())
            .also { total = it }

    private fun saveTotal(force: Boolean) {
        if (!force && !totalDirty) return
        val path = totalPath() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(total()))
        totalDirty = false
        lastTotalSaveMs = System.currentTimeMillis()
    }

    private fun totalPath(): Path? = ModPaths.fileOrNull("hunting-profit-total.json")

    companion object {
        private const val HEADER_PREFIX = "Hunting Profit "
        private const val TOTAL_SAVE_MS = 60_000L

        private val priceSetting = ChoiceSetting("Price", HuntingProfitRules.INSTA_SELL, HuntingProfitRules.INSTA_SELL, HuntingProfitRules.SELL_OFFER)
        private val viewSetting = ChoiceSetting("View", HuntingProfitRules.VIEW_SESSION, HuntingProfitRules.VIEW_SESSION, HuntingProfitRules.VIEW_TOTAL)
        private val rowsSetting = NumberSetting("Shard Rows", 0f, 15f, 5f, true)
        private val pauseSetting = NumberSetting("Pause After (s)", 5f, 600f, 30f, true)
        private val hideEmptySetting = BooleanSetting("Hide Until First Shard", true)

        @JvmField
        val INSTANCE = HuntingProfitTrackerModule()

        /** `/ga huntprofit reset` starts a new session; `/ga huntprofit reset total` clears the all-time total. */
        @JvmStatic
        fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
            root.then(
                ClientCommands.literal("huntprofit").then(
                    ClientCommands.literal("reset").executes { INSTANCE.reset() }
                        .then(ClientCommands.literal("total").executes { INSTANCE.resetTotal() }),
                ),
            )
        }
    }
}
