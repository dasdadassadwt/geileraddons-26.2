package geiler.addons.client.module.impl

import com.mojang.brigadier.builder.LiteralArgumentBuilder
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
import geiler.addons.client.profileviewer.PvConstants
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import kotlin.math.roundToLong

/**
 * Hunting Profit Tracker: counts the shards and mobs every hunting method gives (captures, nets and black holes,
 * fishing, charms; loot share adds shards only) and shows the session's coins after bazaar tax, shards and mobs per
 * hour on a movable panel. After [pauseSetting] seconds without a gain the clock pauses and the panel hides until the
 * next gain. A left click on the panel
 * switches Insta-Sell and Sell Offer (chat open). `/ga huntprofit reset` starts a new session.
 */
class HuntingProfitTrackerModule private constructor() : Module(
    "Hunting Profit Tracker",
    "Counts shards and mobs from every hunting method and shows their bazaar value and rates. Click the panel to switch price.",
    Category.HUNTING,
    false,
    priceSetting, rowsSetting, pauseSetting, hideEmptySetting,
) {
    private val diagnostics = ModuleDiagnostics(Category.HUNTING, { name() }, 8, 200L, 300)
    private var session = HuntingProfitRules.Session(pauseMs())
    private var bazaarIds: Map<String, String> = emptyMap()
    private var gains = 0
    private var unpriced = 0
    private var paused = false

    val hud = TextLinesPanel(
        "hunting_profit", "Hunting Profit", this,
        { (!hideEmptySetting.value() || session.total() > 0) && !session.isPaused(System.currentTimeMillis()) }, ::lines,
        listOf(
            HudLine("Hunting Profit (Insta-Sell)", GuiTheme.TEXT_WARN), HudLine("Time: 12m 05s", 0xFFAAAAAA.toInt()),
            HudLine("Mobs: 42 (210/h)  Shards: 37 (185/h)", 0xFFAAAAAA.toInt()),
            HudLine("Total: 1.24M  (6.15M/h)", 0xFFFFAA00.toInt()), HudLine("Bal x12: 640.2k", 0xFFFFFFFF.toInt()),
        ),
        onClick = ::onHudClick,
    )

    private fun pauseMs(): Long = pauseSetting.intValue() * 1000L

    override fun onEnable() {
        session = HuntingProfitRules.Session(pauseMs())
        gains = 0
        unpriced = 0
        paused = false
        diagnostics.enable("price=${priceSetting.value()} rows=${rowsSetting.intValue()} pauseS=${pauseSetting.intValue()}")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE gains=$gains mobs=${session.mobs} shards=${session.total()}")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        if (bazaarIds.isEmpty()) loadNames()
        if (session.counts.isNotEmpty()) {
            val grew = ShardPriceFeed.extraWanted(session.counts.keys.mapNotNull { bazaarIds[HuntingProfitRules.key(it)] })
            ShardPriceFeed.tick(now, true, grew)
        }
        val nowPaused = session.isPaused(now)
        if (nowPaused != paused) {
            paused = nowPaused
            diagnostics.event(if (paused) "PAUSED after=${pauseSetting.intValue()}s mobs=${session.mobs}" else "RESUMED mobs=${session.mobs}")
        }
        diagnostics.statusOnChange {
            "gains=$gains mobs=${session.mobs} shards=${session.total()} species=${session.counts.size} unpriced=$unpriced " +
                "names=${bazaarIds.size} paused=$paused price=${priceSetting.value()} prices=${ShardPriceFeed.status(now)}"
        }
    }

    private fun loadNames() {
        val json = PvConstants.get("attribute_shards") ?: return
        val out = HashMap<String, String>()
        json.getAsJsonArray("attributes")?.forEach { e ->
            val a = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val name = a.get("displayName")?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
            val id = a.get("bazaarName")?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
            out[HuntingProfitRules.key(name)] = id
        }
        bazaarIds = out
        diagnostics.event("NAMES shards=${out.size}")
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        val gain = HuntingProfitRules.parse(plain) ?: return
        session.add(gain, System.currentTimeMillis())
        gains++
        if (bazaarIds.isNotEmpty() && bazaarIds[HuntingProfitRules.key(gain.shard)] == null) unpriced++
        diagnostics.event(
            "GAIN shard=${gain.shard.take(32)} amount=${gain.amount} mob=${gain.mob} " +
                "known=${bazaarIds.containsKey(HuntingProfitRules.key(gain.shard))} total=${session.total()} mobs=${session.mobs}",
        )
    }

    fun reset(): Int {
        session = HuntingProfitRules.Session(pauseMs())
        paused = false
        diagnostics.event("RESET pauseS=${pauseSetting.intValue()}")
        return 1
    }

    /** Left click switches the price mode; other buttons are left to the rest of the HUD. */
    private fun onHudClick(button: Int): Boolean {
        if (button != 0) return false
        priceSetting.setValue(HuntingProfitRules.nextPrice(priceSetting.value()))
        diagnostics.event("PRICE mode=${priceSetting.value()}")
        return true
    }

    private fun lines(): List<HudLine> {
        val now = System.currentTimeMillis()
        val offers = priceSetting.value() == HuntingProfitRules.SELL_OFFER
        val values = HuntingProfitRules.values(session.counts, { bazaarIds[HuntingProfitRules.key(it)] }, ShardPriceFeed.prices(), offers)
        val total = values.sumOf { it.second }
        val active = session.activeAt(now)
        val out = ArrayList<HudLine>()
        out += HudLine("Hunting Profit (${priceSetting.value()})", GuiTheme.TEXT_WARN)
        out += HudLine("Time: ${ShardValue.duration(active)}", 0xFFAAAAAA.toInt())
        out += HudLine(
            "Mobs: ${session.mobs} (${rate(session.mobs, active)}/h)  Shards: ${session.total()} (${rate(session.total(), active)}/h)",
            0xFFAAAAAA.toInt(),
        )
        val perHour = ShardValue.perHour(total, active)
        out += HudLine("Total: ${ShardValue.coins(total)}" + if (perHour > 0) "  (${ShardValue.coins(perHour)}/h)" else "", 0xFFFFAA00.toInt())
        if (!ShardPriceFeed.hasPrices() && session.total() > 0) out += HudLine("Loading prices...", 0xFF888888.toInt())
        for ((shard, coins) in values.take(rowsSetting.intValue())) {
            out += HudLine("$shard x${session.counts[shard]}: ${ShardValue.coins(coins)}", 0xFFFFFFFF.toInt())
        }
        return out
    }

    private fun rate(count: Int, activeMs: Long): String = HuntingProfitRules.perHour(count, activeMs).roundToLong().toString()

    companion object {
        private val priceSetting = ChoiceSetting("Price", HuntingProfitRules.INSTA_SELL, HuntingProfitRules.INSTA_SELL, HuntingProfitRules.SELL_OFFER)
        private val rowsSetting = NumberSetting("Shard Rows", 0f, 15f, 5f, true)
        private val pauseSetting = NumberSetting("Pause After (s)", 5f, 600f, 30f, true)
        private val hideEmptySetting = BooleanSetting("Hide Until First Shard", true)

        @JvmField
        val INSTANCE = HuntingProfitTrackerModule()

        /** `/ga huntprofit reset`: a client command that starts a new session. */
        @JvmStatic
        fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
            root.then(ClientCommands.literal("huntprofit").then(ClientCommands.literal("reset").executes { INSTANCE.reset() }))
        }
    }
}
