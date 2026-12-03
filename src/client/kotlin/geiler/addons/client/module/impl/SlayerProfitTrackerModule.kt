package geiler.addons.client.module.impl

import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.DurationText
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.SkyblockItems
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.collection.CollectionPricing
import geiler.addons.client.collection.CollectionTracker
import geiler.addons.client.collection.InventoryGains
import geiler.addons.client.collection.SackChangeParser
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.farming.SlayerChatParser
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.slayer.SlayerProfitRules
import geiler.addons.client.slayer.SlayerProfitRules.Type
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.tree.ChatText
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import java.nio.file.Path
import java.util.Locale

/**
 * Slayer Profit Tracker: per slayer (Revenant ... Riftstalker), the bosses killed, the quest costs (the purse drop
 * after "SLAYER QUEST STARTED!", or the auto-slayer bank line), and every item that reached the inventory or sacks
 * while the quest ran (or up to 15 s after the kill), valued with the Collection Tracker prices. Session and all-time
 * total; the total is saved to `slayer-profit-total.json`.
 *
 * shortcut: every item gained during a quest counts (no per-slayer drop allowlist like SkyHanni's repo list), so
 * buying or crafting mid-quest outside a menu is counted too; add an allowlist if reports show junk.
 */
class SlayerProfitTrackerModule private constructor() : Module(
    "Slayer Profit Tracker",
    "Per slayer: bosses killed, quest costs and the value of drops gained during your quests, with profit per hour and per boss.",
    Category.SLAYER,
    false,
    priceSetting, viewSetting, rowsSetting, hideIdleSetting,
) {
    private val diagnostics = moduleDiagnostics(Category.SLAYER, 8, 200L, 360)
    private val gains = InventoryGains()
    private val session = SlayerProfitRules.Data()
    private var total: SlayerProfitRules.Data? = null
    private var totalDirty = false
    private var lastTotalSaveMs = 0L

    private var current: Type? = null
    private var questActive = false
    private var lastKillMs = 0L
    private var lastTickMs = 0L
    private var tickCount = 0L
    private var purse: Long? = null
    private var purseBeforeStart: Long? = null
    private var costPendingUntilMs = 0L
    private var lastGainMs = 0L
    private var lastSackScreenMs = 0L
    private var unresolved = 0

    val hud = TextLinesPanel(
        "slayer_profit", "Slayer Profit", this,
        { current != null && (!hideIdleSetting.value() || System.currentTimeMillis() - maxOf(lastGainMs, lastKillMs) < IDLE_MS || questActive) },
        ::lines,
        listOf(
            HudLine("Slayer Profit: Revenant (Session)", GuiTheme.TEXT_WARN),
            HudLine("Time: 24m 10s  Bosses: 18 (44.7/h)", 0xFFAAAAAA.toInt()),
            HudLine("Drops: 2.41M  Quest cost: -900.0k", 0xFFAAAAAA.toInt()),
            HudLine("Profit: 1.51M  (3.75M/h, 83.9k/boss)", 0xFFFFAA00.toInt()),
            HudLine("Revenant Flesh x1,240: 620.0k", 0xFFFFFFFF.toInt()),
        ),
    )

    private fun resetTrackingState() {
        questActive = false
        lastKillMs = 0L
        lastTickMs = 0L
        costPendingUntilMs = 0L
        purse = null
        purseBeforeStart = null
    }

    override fun onEnable() {
        resetTrackingState()
        gains.suppress(System.currentTimeMillis())
        diagnostics.enable("price=${priceSetting.value()} view=${viewSetting.value()} totalTypes=${total().types.size}")
    }

    override fun onDisable() {
        saveTotal(force = true)
        resetTrackingState()
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.SLAYER, false)
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        gains.suppress(System.currentTimeMillis())
        resetTrackingState()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        tickCount++
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val now = System.currentTimeMillis()
        if (tickCount % SIDEBAR_POLL_TICKS == 0L) readSidebar(SlayerSidebar.read(level.scoreboard), now)
        if (tickCount % INVENTORY_POLL_TICKS == 0L) scanInventory(mc, now)
        val type = current
        val counting = SlayerProfitRules.countsGain(questActive, lastKillMs, now)
        if (type != null && counting && lastTickMs > 0) {
            val step = now - lastTickMs
            session.of(type).addTime(step)
            total().of(type).addTime(step)
            totalDirty = true
        }
        lastTickMs = now
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.SLAYER, type != null)
        if (totalDirty && now - lastTotalSaveMs > TOTAL_SAVE_MS) saveTotal(force = false)
        diagnostics.statusOnChange(200L) {
            "type=${type?.name ?: "none"} quest=$questActive counting=$counting purseKnown=${purse != null} " +
                "costPending=${now < costPendingUntilMs} sessionTypes=${session.types.size} totalTypes=${total().types.size} " +
                "unresolvedSackItems=$unresolved itemList=${ItemListRepository.compiled != null}"
        }
    }

    private fun readSidebar(text: String, now: Long) {
        SlayerProfitRules.questType(text)?.let { if (it != current) diagnostics.event("TYPE ${it.name}"); current = it }
        val newPurse = SlayerProfitRules.purse(text) ?: return
        if (now < costPendingUntilMs) {
            val cost = SlayerProfitRules.questCost(purseBeforeStart, newPurse)
            if (cost != null) {
                addCost(cost, "purse")
                costPendingUntilMs = 0L
            }
        }
        purse = newPurse
    }

    private fun addCost(cost: Long, source: String) {
        val type = current ?: return
        session.of(type).questCost += cost
        total().of(type).questCost += cost
        totalDirty = true
        diagnostics.event("COST type=${type.name} coins=$cost source=$source")
    }

    /** Raw inbound game chat (component, for the sack hover rows). */
    fun onChat(message: Component) {
        if (!isEnabled()) return
        val plain = ChatText.plain(message.string).trim()
        val now = System.currentTimeMillis()
        when (SlayerChatParser.parse(plain)) {
            SlayerChatParser.Event.QUEST_STARTED -> {
                questActive = true
                purseBeforeStart = purse
                costPendingUntilMs = now + COST_WINDOW_MS
                diagnostics.event("QUEST_STARTED type=${current?.name ?: "unknown"} purseKnown=${purse != null}")
            }
            SlayerChatParser.Event.QUEST_COMPLETE -> {
                questActive = false
                lastKillMs = now
                current?.let {
                    session.of(it).bosses++
                    total().of(it).bosses++
                    totalDirty = true
                }
                diagnostics.event("BOSS type=${current?.name ?: "unknown"} bosses=${current?.let { session.get(it)?.bosses } ?: 0}")
            }
            SlayerChatParser.Event.QUEST_FAILED -> {
                questActive = false
                diagnostics.event("QUEST_FAILED type=${current?.name ?: "unknown"}")
            }
            SlayerChatParser.Event.NONE -> Unit
        }
        SlayerProfitRules.autoSlayerBankCost(plain)?.let {
            costPendingUntilMs = 0L
            addCost(it, "auto_slayer_bank")
        }
        if (SackChangeParser.isSackMessage(plain) && SlayerProfitRules.countsGain(questActive, lastKillMs, now)
            && now - lastSackScreenMs >= SACK_MENU_GRACE_MS
        ) {
            for (change in SackChangeParser.parseHover(CollectionTrackerModule.INSTANCE.hoverText(message)).changes) {
                if (change.delta <= 0) continue
                val id = CollectionTrackerModule.INSTANCE.itemId(change.itemName)
                if (id == null) unresolved++ else addItem(id, change.delta.toLong(), now, "sack")
            }
        }
    }

    private fun scanInventory(mc: Minecraft, now: Long) {
        val player = mc.player ?: return
        if (!SkyblockItems.inSkyblock()) return
        val screen = mc.gui.screen()
        if (screen is AbstractContainerScreen<*>) {
            if (ChatText.plain(screen.title.string).contains("Sack")) lastSackScreenMs = now
            gains.suppress(now)
            return
        }
        if (screen != null && screen !is ChatScreen) {
            gains.suppress(now)
            return
        }
        val counts = HashMap<String, Long>()
        for (slot in 0 until PLAYER_SLOTS) {
            val stack = player.inventory.getItem(slot)
            if (stack.isEmpty) continue
            val tag = SkyblockItems.readTag(stack) ?: continue
            counts.merge(SkyblockItemIds.neuName(tag), stack.count.toLong(), Long::plus)
        }
        val gained = gains.observe(counts, now)
        if (!SlayerProfitRules.countsGain(questActive, lastKillMs, now)) return
        for ((id, amount) in gained) addItem(id, amount, now, "inventory")
    }

    private fun addItem(id: String, amount: Long, now: Long, source: String) {
        val type = current ?: return
        session.of(type).addItem(id, amount)
        total().of(type).addItem(id, amount)
        totalDirty = true
        lastGainMs = now
        diagnostics.event("ITEM type=${type.name} id=${id.take(40)} amount=$amount source=$source")
    }

    fun reset(): Int {
        session.clear()
        diagnostics.event("RESET")
        return 1
    }

    fun resetTotal(): Int {
        total().clear()
        saveTotal(force = true)
        diagnostics.event("RESET_TOTAL")
        return 1
    }

    private fun lines(): List<HudLine> {
        val type = current ?: return emptyList()
        val all = viewSetting.value() == VIEW_TOTAL
        val stats = (if (all) total() else session).get(type) ?: SlayerProfitRules.Stats()
        val prices = PriceDisplayModule.INSTANCE.prices()
        val mode = CollectionTracker.PriceMode.of(priceSetting.value())
        val profit = SlayerProfitRules.profit(stats) { CollectionPricing.quote(it, mode, prices.bazaar, prices.lowestBin).price }
        val names = ItemListRepository.compiled
        val out = ArrayList<HudLine>()
        out += HudLine("Slayer Profit: ${type.display} (${viewSetting.value()})", GuiTheme.TEXT_WARN)
        val bossRate = SlayerProfitRules.perHour(stats.bosses.toDouble(), stats.activeMs)
        out += HudLine(
            "Time: ${DurationText.padded(stats.activeMs)}  Bosses: ${stats.bosses}" +
                if (bossRate > 0) " (${"%.1f".format(Locale.ROOT, bossRate)}/h)" else "",
            0xFFAAAAAA.toInt(),
        )
        out += HudLine("Drops: ${CoinFormat.coins(profit.dropValue)}  Quest cost: -${CoinFormat.coins(stats.questCost.toDouble())}", 0xFFAAAAAA.toInt())
        val perHour = SlayerProfitRules.perHour(profit.profit, stats.activeMs)
        val perBoss = if (stats.bosses > 0) ", ${CoinFormat.coins(profit.profit / stats.bosses)}/boss" else ""
        out += HudLine(
            "Profit: ${CoinFormat.coins(profit.profit)}" + if (perHour != 0.0) "  (${CoinFormat.coins(perHour)}/h$perBoss)" else "",
            if (profit.profit >= 0) 0xFFFFAA00.toInt() else 0xFFFF5555.toInt(),
        )
        if (prices.bazaar == null && stats.items.isNotEmpty()) out += HudLine("Loading prices...", 0xFF888888.toInt())
        for ((id, value) in profit.values.take(rowsSetting.intValue())) {
            val name = names?.byId?.get(id)?.plainName ?: id
            out += HudLine("$name x${"%,d".format(Locale.ROOT, stats.items[id] ?: 0L)}: ${CoinFormat.coins(value)}", 0xFFFFFFFF.toInt())
        }
        if (profit.missingPrices > 0) out += HudLine("${profit.missingPrices} item(s) without a price", 0xFF888888.toInt())
        return out
    }

    private var totalLoadFailed = false

    private fun total(): SlayerProfitRules.Data {
        total?.let { return it }
        val path = totalPath()
        val loaded = if (path == null) {
            SlayerProfitRules.Data()
        } else {
            val result = ClientJsonFile.readResult(path, SlayerProfitRules.Data::class.java)
            if (result.exists && !result.valid()) {
                totalLoadFailed = true
                SlayerProfitRules.Data()
            } else {
                totalLoadFailed = false
                result.value ?: SlayerProfitRules.Data()
            }
        }
        total = loaded
        return loaded
    }

    private fun saveTotal(force: Boolean) {
        if (totalLoadFailed || (!force && !totalDirty)) return
        val path = totalPath() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(total()))
        totalDirty = false
        lastTotalSaveMs = System.currentTimeMillis()
    }

    /** Called at game exit so the last totals reach disk. */
    fun persistNow() = saveTotal(force = false)

    private fun totalPath(): Path? = ModPaths.fileOrNull("slayer-profit-total.json")

    companion object {
        private const val VIEW_SESSION = "Session"
        private const val VIEW_TOTAL = "Total"
        private const val PLAYER_SLOTS = 36
        private const val INVENTORY_POLL_TICKS = 5L
        private const val SIDEBAR_POLL_TICKS = 10L
        private const val COST_WINDOW_MS = 3_000L
        private const val SACK_MENU_GRACE_MS = 10_000L
        private const val TOTAL_SAVE_MS = 60_000L
        private const val IDLE_MS = 60_000L

        private val priceSetting = ChoiceSetting(
            "Price Mode", CollectionTracker.PriceMode.AUTO.label, *CollectionTracker.PriceMode.entries.map { it.label }.toTypedArray(),
        )
        private val viewSetting = ChoiceSetting("View", VIEW_SESSION, VIEW_SESSION, VIEW_TOTAL)
        private val rowsSetting = NumberSetting("Item Rows", 0f, 15f, 5f, true)
        private val hideIdleSetting = BooleanSetting("Hide When Not Slaying", true)

        @JvmField
        val INSTANCE = SlayerProfitTrackerModule()

        /** `/ga slayerprofit reset` starts a new session; `/ga slayerprofit reset total` clears the all-time total. */
        @JvmStatic
        fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
            root.then(
                ClientCommands.literal("slayerprofit").then(
                    ClientCommands.literal("reset").executes { INSTANCE.reset() }
                        .then(ClientCommands.literal("total").executes { INSTANCE.resetTotal() }),
                ),
            )
        }
    }
}
