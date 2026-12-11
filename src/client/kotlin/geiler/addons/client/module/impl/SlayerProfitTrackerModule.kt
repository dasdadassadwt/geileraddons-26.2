package geiler.addons.client.module.impl

import geiler.addons.client.farming.SlayerChatParser
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.module.Category
import geiler.addons.client.profit.DropLists
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitImports
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.slayer.SlayerProfitRules
import geiler.addons.client.slayer.SlayerProfitRules.Type
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/**
 * Slayer Profit Tracker: per slayer the bosses killed, quest costs (the purse drop after "SLAYER QUEST STARTED!", or
 * the auto-slayer bank line) and the drops on SkyHanni's per-slayer list plus mob-kill coins, gained while the sidebar
 * shows the quest and you are where that slayer is fought. The panel hides on a new island and 30 s after the last gain.
 */
class SlayerProfitTrackerModule private constructor() : ProfitTrackerModule(
    "Slayer Profit Tracker",
    "Per slayer: bosses per hour, quest costs and the value of your drops, with profit per hour and per boss.",
    Category.SLAYER,
    "slayer",
    "slayer_profit",
    ProfitSettings(),
) {
    private var current: Type? = null
    private var lastGainMs = 0L
    private var areaLogged = false
    private var quest: Type? = null
    private var area: Type? = null
    /** The sidebar's location row, null while none is read. */
    private var place: String? = null
    private var costPendingUntilMs = 0L
    private var tickCount = 0L
    private var ignored = 0

    override val fallbackTitle: String = "Slayer"

    private fun resetTrackingState() {
        lastGainMs = 0L
        areaLogged = false
        quest = null
        area = null
        place = null
        costPendingUntilMs = 0L
    }

    override fun onEnable() {
        resetTrackingState()
        super.onEnable()
    }

    override fun onDisable() {
        resetTrackingState()
        super.onDisable()
    }

    override fun onWorldChanged() {
        resetTrackingState()
        super.onWorldChanged()
    }

    private fun title(type: Type): String = "${type.display} Slayer"

    override fun update(nowMs: Long) {
        // Asking early starts the download before the first drop.
        DropLists.get(LIST)
        if (++tickCount % SIDEBAR_POLL_TICKS == 0L) {
            val level = Minecraft.getInstance().level ?: return
            val sidebar = SlayerSidebar.read(level.scoreboard)
            quest = SlayerProfitRules.questType(sidebar)
            place = ScoreboardSnapshotCapture.locationArea(sidebar)
            area = SlayerProfitRules.areaType(sidebar)
            if (!areaLogged && area == null && quest?.let(::inPlace) == true) {
                areaLogged = true
                diagnostics.event("AREA_UNREAD island=${HypixelModApi.currentIsland()} rows=${sidebar.lines().take(15).map { it.take(40) }}")
            }
            quest?.let {
                if (it != current) diagnostics.event("TYPE ${it.name}")
                current = it
            }
        }
        val type = current ?: return
        if (quest == type && inPlace(type)) ledger.activity(type.name, title(type), nowMs)
    }

    private fun inPlace(type: Type): Boolean = SlayerProfitRules.inPlace(type, area, HypixelModApi.currentIsland(), place != null)

    override fun shown(nowMs: Long): Boolean = isEnabled() && SlayerProfitRules.panelShown(lastGainMs, nowMs)

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        val now = System.currentTimeMillis()
        rareDrop(line)
        when (SlayerChatParser.parse(line)) {
            SlayerChatParser.Event.QUEST_STARTED -> {
                costPendingUntilMs = now + COST_WINDOW_MS
                diagnostics.event("QUEST_STARTED type=${current?.name ?: "unknown"}")
            }
            SlayerChatParser.Event.QUEST_COMPLETE -> {
                current?.let {
                    count(it.name, title(it), "bosses")
                    lastGainMs = now
                }
            }
            SlayerChatParser.Event.QUEST_FAILED -> {
                diagnostics.event("QUEST_FAILED type=${current?.name ?: "unknown"}")
            }
            SlayerChatParser.Event.NONE -> Unit
        }
        SlayerProfitRules.autoSlayerBankCost(line)?.let { cost ->
            costPendingUntilMs = 0L
            current?.let { spend(it.name, title(it), cost, "auto_slayer_bank") }
        }
    }

    override fun onPurseDrop(coins: Long) {
        val type = current ?: return
        if (System.currentTimeMillis() >= costPendingUntilMs || coins > SlayerProfitRules.MAX_QUEST_COST) return
        costPendingUntilMs = 0L
        spend(type.name, title(type), coins, "purse")
    }

    override fun onGain(gain: ItemGainFeed.Gain) {
        val type = current ?: return
        if (quest != type || !inPlace(type)) {
            diagnostics.event("IGNORED type=${type.name} id=${gain.id.take(48)} reason=quest_${quest?.name}_area_${area?.name}_place_${place?.take(24)}_island_${HypixelModApi.currentIsland()}")
            return
        }
        val allowed = if (gain.source == ItemGainFeed.Source.COINS) gain.amount < MAX_KILL_COINS
        else listed(type, gain.id)
        if (!allowed) {
            ignored++
            diagnostics.event("IGNORED type=${type.name} id=${gain.id.take(48)} amount=${gain.amount} source=${gain.source}")
            return
        }
        counted(type, gain.id, gain.amount, gain.source.name)
    }

    private fun listed(type: Type, id: String): Boolean =
        id in DropLists.ids(LIST, "slayers/${type.listName}") || SlayerProfitRules.extraDrop(type, id)

    private fun counted(type: Type, id: String, amount: Long, source: String) {
        record(type.name, title(type), id, amount, source)
        lastGainMs = System.currentTimeMillis()
    }

    /** A rare drop that is not on the list never counts from the inventory or sacks, so its chat line counts it. */
    private fun rareDrop(line: String) {
        val type = current ?: return
        val drop = SlayerProfitRules.rareDrop(line) ?: return
        if (quest != type || !inPlace(type) || DropLists.get(LIST) == null) return
        val id = ProfitItems.id(drop.name)
        if (id == null) diagnostics.event("UNRESOLVED name=${drop.name.take(48)}")
        else if (!listed(type, id)) counted(type, id, drop.amount, "rare_drop")
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val bosses = bucket.counter("bosses")
        val out = ArrayList<String>()
        out.add("§7Bosses: ${rated(bosses, activeMs)}")
        if (bosses > 0) out.add("§7Per boss: §6${CoinFormat.coins(summary.profit / bosses)}")
        if (DropLists.get(LIST) == null) out.add("§8Loading the drop list...")
        return out
    }

    override fun importOld(data: ProfitRules.Data): Boolean {
        val path = ModPaths.fileOrNull(OLD_FILE) ?: return false
        val result = ClientJsonFile.readResult(path, SlayerProfitRules.Data::class.java)
        val old = result.value ?: return !result.exists
        ProfitImports.slayer(data, old)
        return true
    }

    override fun diagnosticState(): String =
        "type=${current?.name ?: "none"} quest=${quest?.name} area=${area?.name} place=${place?.take(24)} ignored=$ignored list=${DropLists.get(LIST) != null}"

    companion object {
        private const val LIST = "SlayerProfitTrackerItems"
        private const val OLD_FILE = "slayer-profit-total.json"
        private const val SIDEBAR_POLL_TICKS = 10L
        private const val COST_WINDOW_MS = 1_500L
        private const val MAX_KILL_COINS = 100_000L

        @JvmField
        val INSTANCE = SlayerProfitTrackerModule()

    }
}
