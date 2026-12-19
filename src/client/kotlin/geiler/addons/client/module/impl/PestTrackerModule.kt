package geiler.addons.client.module.impl

import geiler.addons.client.location.Island
import geiler.addons.client.profit.ActivityRules
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.DurationText
import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.farming.PestCooldownText
import geiler.addons.client.farming.PestCooldownTimer
import geiler.addons.client.farming.PestKind
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import geiler.addons.client.farming.PestFortuneTimer
import geiler.addons.client.farming.PestSpawnChatParser
import geiler.addons.client.farming.HeldTools
import geiler.addons.client.farming.PestWidgetReader
import geiler.addons.client.farming.PersistentHourlyStatsStore
import geiler.addons.client.farming.RareCropRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.network.chat.Component
import java.util.Locale

/**
 * Farming Profit Tracker (formerly Pest Tracker; the saved config name stays "Pest Tracker"): Garden crops, rare
 * crops, pest drops and spray costs on the shared profit panel. The pest timer, spawn alerts, spray and plot
 * teleport live in Pest Timer, Pest Spawn, Spray and Pest Finder.
 * Detection after SkyHanni's pest, rare crop and crop money trackers.
 */
class PestTrackerModule private constructor(private val settings: Settings) : ProfitTrackerModule(
    "Farming Profit Tracker",
    "Crop and pest profit on the Garden.",
    Category.FARMING,
    "farming",
    "pest_tracker",
    settings.common,
    settings.allSettings,
) {
    private val filterByTool = settings.filterByTool
    private val farmingToolFilter = settings.farmingToolFilter
    private val vacuumFilter = settings.vacuumFilter
    private val lassoFilter = settings.lassoFilter
    private val finnegan = settings.finnegan

    private val widgetReader = PestWidgetReader()
    private val cooldown = PestCooldownTimer()
    private var lastLevel: ClientLevel? = null
    private var ticksUntilWidgetRead = 0
    private var ticksWithoutGarden = 0
    private var wasInGarden = false
    private val fortune = PestFortuneTimer()
    private var fortuneLoaded = false
    private var fortuneStartedMs = 0L
    private var pesthunterScreen: Any? = null
    private var bonusRow = ""
    private var lastCropMs = 0L
    private var lastPestKillMs = 0L
    private var cropBucket = FARMING

    private val pending = ProfitRules.Pending(PENDING_MS)

    // Counters for the automatic status line; no raw chat or player data.
    private var widgetReadMisses = 0
    private var lastDiagnosticWidgetState = PestCooldownText.State.UNKNOWN
    private var lastDiagnosticWidgetSeconds = -1
    private var cropActions = 0
    private var ignoredGains = 0

    init {
        val common = settings.common
        group(
            SettingGroup("Tracker", common.price, common.view, common.rows, common.pause, common.hide, common.icons, settings.separatePests),
            SettingGroup("Rates", settings.resetSessionAction),
            SettingGroup(
                "HUD Filter",
                settings.filterByTool,
                settings.farmingToolFilter,
                settings.vacuumFilter,
                settings.lassoFilter,
            ),
            SettingGroup("Pest Fortune", settings.showFortune, settings.fortuneAlert, settings.finnegan),
        )
    }

    override val fallbackTitle: String = "Farming"

    override fun islands(): Set<Island> = setOf(Island.GARDEN)

    override fun fallbackBucket(): String = FARMING

    override fun onDisable() {
        resetTransientState()
        super.onDisable()
    }

    /** Client END tick hook. The Garden context, widget, and timer all advance from real client ticks. */
    override fun tick() {
        super.tick()
        val mc = Minecraft.getInstance()
        val now = System.nanoTime()
        if (isEnabled()) tickFortune(mc)
        val level = mc.level
        if (level !== lastLevel) {
            val previousLevelPresent = lastLevel != null
            lastLevel = level
            resetTransientState()
            if (isEnabled()) {
                diagnosticEvent(
                    "WORLD_CHANGED previousWorldPresent=$previousLevelPresent currentWorldPresent=${level != null}",
                )
            }
        }
        val garden = isEnabled() && level != null && mc.player != null && HypixelModApi.onGarden()
        if (!garden) {
            ticksUntilWidgetRead = 0
            if (wasInGarden && ++ticksWithoutGarden >= CONTEXT_GRACE_TICKS) {
                cooldown.reset()
                wasInGarden = false
                ticksWithoutGarden = 0
                diagnosticEvent("GARDEN_CONTEXT_EXPIRED")
            }
            return
        }
        wasInGarden = true
        ticksWithoutGarden = 0
        if (ticksUntilWidgetRead-- <= 0) {
            ticksUntilWidgetRead = WIDGET_POLL_TICKS - 1
            val observed = widgetReader.readCooldown()
            if (observed.isPresent) {
                val value = observed.get()
                cooldown.observeWidget(value, now)
                val state = value.state()
                val seconds = value.remainingSeconds()
                if (state != lastDiagnosticWidgetState || seconds != lastDiagnosticWidgetSeconds) {
                    diagnosticEvent("WIDGET state=${state.name} remainingSeconds=$seconds")
                    lastDiagnosticWidgetState = state
                    lastDiagnosticWidgetSeconds = seconds
                }
            } else {
                widgetReadMisses++
            }
            widgetReader.readBonusRow().ifPresent {
                if (it != bonusRow) {
                    bonusRow = it
                    diagnosticEvent("WIDGET_BONUS row=${diagnosticToken(it)}")
                }
            }
        }
        // The cooldown stays only for the macro event; the shown timer and warnings are Pest Timer's.
        if (cooldown.consumeReadyEvent(now, false, 0)) {
            diagnosticEvent("COOLDOWN_READY macroEvent=true")
            MacroRunner.triggerExternalEvent(MacroScript.Trigger.PEST_COOLDOWN_READY)
        }
    }

    /** A click in Pesthunter Phillip's menu; handing in a filled Vacuum Bag starts the Farming Fortune countdown. */
    fun onSlotClick(screen: AbstractContainerScreen<*>, slot: Slot?) {
        if (!isEnabled() || !HypixelModApi.onGarden()) return
        val title = screen.title.string
        if (ChatText.stripForMatch(title).trim() != PESTHUNTER) return
        val stack = slot?.item ?: return
        val item = SkyblockItems.realName(stack)
        val lore = SkyblockItems.loreLines(stack)
        diagnosticEvent("PESTHUNTER_CLICK item=${diagnosticToken(item)} lore=${diagnosticLore(lore)}")
        val fallbackMinutes = if (finnegan.value()) 60 else 30
        val handIn = PestFortuneTimer.handIn(title, item, lore, fallbackMinutes) ?: return
        loadFortune()
        fortuneStartedMs = System.currentTimeMillis()
        fortune.start(handIn.fortune, handIn.minutes, fortuneStartedMs)
        saveFortune()
        diagnosticEvent("FORTUNE_STARTED fortune=${handIn.fortune} minutes=${handIn.minutes}")
    }

    private fun tickFortune(mc: Minecraft) {
        loadFortune()
        val now = System.currentTimeMillis()
        if (fortune.consumeExpired(now)) {
            saveFortune()
            diagnosticEvent("FORTUNE_ENDED")
            if (settings.showFortune.value() && settings.fortuneAlert.value()) mc.gui?.hud?.chat?.addClientSystemMessage(Component.literal("[Pests] Pest Farming Fortune has run out."))
        }
        val screen = mc.gui?.screen() as? AbstractContainerScreen<*>
        if (screen == null || ChatText.stripForMatch(screen.title.string).trim() != PESTHUNTER) {
            pesthunterScreen = null
            return
        }
        val items = screen.menu.slots.take((screen.menu.slots.size - 36).coerceAtLeast(0)).map { it.item }.filter { !it.isEmpty }
        val bonus = items.firstOrNull { ChatText.stripForMatch(SkyblockItems.realName(it)).trim() == "Pesthunter Bonus" } ?: return
        val lore = SkyblockItems.loreLines(bonus)
        // The first sight of each menu is logged: it is the live evidence for the names and the remaining-time wording.
        if (pesthunterScreen !== screen) {
            pesthunterScreen = screen
            diagnosticEvent("PESTHUNTER_MENU items=${items.size} bonusLore=${diagnosticLore(lore)}")
        }
        // The menu can still read INACTIVE for a moment after a hand-in.
        if (fortune.remainingMs(now) > 0 && now - fortuneStartedMs > FORTUNE_GRACE_MS &&
            PestFortuneTimer.isInactive(screen.title.string, SkyblockItems.realName(bonus), lore)
        ) {
            fortune.clear()
            saveFortune()
            diagnosticEvent("FORTUNE_CLEARED reason=menu-inactive")
        }
    }

    private fun loadFortune() {
        if (fortuneLoaded) return
        fortuneLoaded = true
        val saved = ClientJsonFile.read(fortunePath(), SavedFortune::class.java) ?: return
        fortune.restore(saved.expiresAtMs, saved.fortune, System.currentTimeMillis())
    }

    private fun saveFortune() {
        val saved = SavedFortune().also { it.expiresAtMs = fortune.expiresAtMs; it.fortune = fortune.fortune }
        ClientJsonFile.writeAsync(fortunePath(), ClientJsonFile.GSON.toJson(saved))
    }

    private fun fortunePath() = ModPaths.dir().resolve("pest-fortune.json")

    private fun fortuneText(): String {
        val left = fortune.remainingMs(System.currentTimeMillis())
        return if (left <= 0) "§7none" else "§6+${fortune.fortune} §f${formatDuration((left + 999) / 1000)}"
    }

    private fun diagnosticLore(lore: List<String>): String =
        lore.map { diagnosticToken(it) }.filter { it != "none" }.joinToString("|").take(300).ifEmpty { "none" }

    private class SavedFortune {
        var expiresAtMs = 0L
        var fortune = 0
    }

    /** Feed raw inbound chat from the one existing client message hook. */
    fun onChatMessage(rawMessage: String?) {
        if (rawMessage == null) return
        val mc = Minecraft.getInstance()
        if (!ClientThread.here { onChatMessage(rawMessage) }) return
        if (!isEnabled() || mc.level == null || mc.player == null || !HypixelModApi.onGarden()) return
        val now = System.nanoTime()
        val spawn = PestSpawnChatParser.parseSpawn(rawMessage)
        if (spawn.isPresent) {
            val event = spawn.get()
            cooldown.onSpawn(now)
            diagnosticEvent(
                "PEST_SPAWN amount=${event.knownAmount()} offline=${event.whileOffline()} plotCount=${event.plotNames().size}",
            )
            MacroRunner.triggerExternalEvent(MacroScript.Trigger.PEST_SPAWNED)
        }
    }

    /** Hook this from accepted crop-block interactions so long idle gaps can be excluded from averages. */
    fun onCropAction() {
        val mc = Minecraft.getInstance()
        if (!ClientThread.here { onCropAction() }) return
        if (!isEnabled() || mc.level == null || mc.player == null || !HypixelModApi.onGarden()) return
        cropActions++
        val now = System.currentTimeMillis()
        lastCropMs = now
        // Counted on the ledger directly: one diagnostic line per broken block would drown the log.
        ledger.count(cropBucket, bucketName(cropBucket), BLOCKS, 1.0, now)
    }

    override fun onDisconnect() {
        lastLevel = null
        resetTransientState()
        super.onDisconnect()
    }

    override fun configName(): String = "Pest Tracker"

    override fun isActive(): Boolean {
        val mc = Minecraft.getInstance()
        return isEnabled() && mc.level != null && mc.player != null && HypixelModApi.onGarden()
    }

    /** The panel also shows whenever a tool the filter selects is held, so the pest timer is there before any gain. */
    override fun wantsPanel(nowMs: Long): Boolean {
        if (!isActive()) return false
        val player = Minecraft.getInstance().player ?: return false
        return HeldTools.shouldShow(
            filterByTool.value(),
            farmingToolFilter.value(),
            vacuumFilter.value(),
            lassoFilter.value(),
            HeldTools.of(player.mainHandItem, useName = true),
            HeldTools.of(player.offhandItem, useName = true),
        )
    }

    private fun bucketName(bucket: String): String = when {
        bucket == PESTS -> "Pest Farming"
        bucket == FARMING -> fallbackTitle
        else -> "${bucket.removePrefix(CROP_PREFIX)} Farming"
    }

    private fun pestBucket(): String = if (settings.separatePests.value()) PESTS else FARMING

    private fun cropBucketOf(crop: String): String =
        if (!settings.separatePests.value()) FARMING else if (crop == "Farming") cropBucket else "$CROP_PREFIX$crop"

    private fun add(bucket: String, id: String, amount: Long, source: String) = record(bucket, bucketName(bucket), id, amount, source)

    private fun holdsPestTool(): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return HeldTools.isPestTool(HeldTools.of(player.mainHandItem, useName = true))
    }

    override fun onGain(gain: ItemGainFeed.Gain) {
        val now = System.currentTimeMillis()
        when (gain.source) {
            ItemGainFeed.Source.SHARD -> if (ActivityRules.isPestShard(gain.id)) add(pestBucket(), gain.id, gain.amount, "shard") else ignoredGains++
            ItemGainFeed.Source.COINS ->
                if (lastPestKillMs > 0 && gain.amount in PEST_COINS) add(pestBucket(), gain.id, gain.amount, "pest_coins")
            else -> {
                // These two books drop without a chat line.
                if (gain.source == ItemGainFeed.Source.INVENTORY && gain.id in ActivityRules.PEST_BOOKS && holdsPestTool()) {
                    add(pestBucket(), gain.id, gain.amount, "pest_book")
                    return
                }
                val amount = pending.take(gain.id, gain.amount, now)
                if (amount <= 0) return
                val crop = ActivityRules.crop(gain.id)
                if (crop == null || now - lastCropMs > CROP_GAIN_WINDOW_MS) {
                    ignoredGains++
                    return
                }
                val bucket = cropBucketOf(crop)
                if (bucket != PESTS) cropBucket = bucket
                add(bucket, gain.id, amount, gain.source.name)
            }
        }
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        val kill = PestSpawnChatParser.parseKill(line).orElse(null)
        if (kill != null) {
            lastPestKillMs = System.currentTimeMillis()
            val id = countedByChat(kill.item, kill.amount, "pest_loot") ?: return
            if (ActivityRules.countsKill(kill.pest, id)) count(pestBucket(), bucketName(pestBucket()), KILLS)
            return
        }
        ActivityRules.pestRareDrop(line)?.let {
            val id = ProfitItems.id(it.name)
            if (id != null && ActivityRules.isPestItem(id)) countedByChat(it.name, it.amount, "pest_rare_drop")
            return
        }
        ActivityRules.spray(line)?.let { (id, amount) ->
            use(pestBucket(), bucketName(pestBucket()), id, amount)
            count(pestBucket(), bucketName(pestBucket()), SPRAYS, amount.toDouble())
            return
        }
        val crop = RareCropRules.name(line) ?: return
        count(cropBucket, bucketName(cropBucket), RARE_CROPS)
        if (holdsPestTool() && ProfitItems.id(crop) in ActivityRules.PEST_RARE_CROPS) countedByChat(crop, 1, "pest_rare_crop")
    }

    private fun countedByChat(item: String, amount: Long, source: String): String? {
        val id = ProfitItems.id(item)
        if (id == null) {
            diagnosticEvent("UNRESOLVED name=${diagnosticToken(ChatText.plain(item))} source=$source")
            return null
        }
        add(pestBucket(), id, amount, source)
        pending.add(id, amount, System.currentTimeMillis())
        return id
    }

    /** The pest kills of the tracker before the shared panel. */
    override fun importOld(data: ProfitRules.Data): Boolean {
        val kills = PersistentHourlyStatsStore.loadPests().kills
        if (kills > 0) data.bucket(pestBucket(), bucketName(pestBucket())).counters.merge(KILLS, kills.toDouble(), Double::plus)
        return true
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = ArrayList<String>()
        val blocks = bucket.counter(BLOCKS)
        if (blocks > 0) {
            val perSecond = if (activeMs >= 60_000L) String.format(Locale.ROOT, " §7(%.1f/s)", blocks * 1000.0 / activeMs) else ""
            out.add("§7Blocks: §a${grouped(blocks.toLong())}$perSecond")
        }
        if (bucket.counter(RARE_CROPS) > 0) out.add("§7Rare crops: ${rated(bucket.counter(RARE_CROPS), activeMs)}")
        out.add("§7Pest kills: ${rated(bucket.counter(KILLS), activeMs)}")
        if (bucket.counter(SPRAYS) > 0) out.add("§7Sprays used: §a${grouped(bucket.counter(SPRAYS).toLong())}")
        if (settings.showFortune.value()) out.add("§7Pest Fortune: ${fortuneText()}")
        return out
    }

    override fun diagnosticState(): String =
        "garden=$wasInGarden widget=${cooldown.widgetState().name} widgetMisses=$widgetReadMisses " +
            "cropActions=$cropActions ignoredGains=$ignoredGains " +
            "separate=${settings.separatePests.value()}"

    private fun resetTransientState() {
        cooldown.reset()
        ticksUntilWidgetRead = 0
        ticksWithoutGarden = 0
        wasInGarden = false
        lastDiagnosticWidgetState = PestCooldownText.State.UNKNOWN
        lastDiagnosticWidgetSeconds = -1
        pending.clear()
        lastCropMs = 0L
        lastPestKillMs = 0L
    }

    private fun diagnosticEvent(event: String) = diagnostics.event(event.replace('\r', ' ').replace('\n', ' '))

    private fun diagnosticToken(value: String): String =
        value.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' || it == '.' }
            .trim()
            .take(MAX_DIAGNOSTIC_TOKEN_CHARS)
            .ifEmpty { "none" }

    companion object {
        private const val PESTHUNTER = "Pesthunter"
        private const val FORTUNE_GRACE_MS = 10_000L
        private const val WIDGET_POLL_TICKS = 10
        private const val CONTEXT_GRACE_TICKS = 40
        private const val MAX_DIAGNOSTIC_TOKEN_CHARS = 48
        private const val FARMING = "farming"
        private const val PESTS = "pest"
        private const val CROP_PREFIX = "crop:"
        private const val BLOCKS = "blocks"
        private const val RARE_CROPS = "rareCrops"
        private const val SPRAYS = "sprays"
        private const val KILLS = "kills"
        private const val CROP_GAIN_WINDOW_MS = 60_000L
        private const val PENDING_MS = 60_000L
        private val PEST_COINS = 1_000L..10_000L

        @JvmField
        val INSTANCE = PestTrackerModule(Settings())

        private fun formatDuration(seconds: Long): String = DurationText.clock(seconds, padMinutes = true)

        private fun resetSession() {
            INSTANCE.reset()
            INSTANCE.diagnosticEvent("SESSION_RESET")
        }

    }

    private class Settings {
        val common = ProfitSettings()
        val separatePests = BooleanSetting("Separate Pests", false)
        val showFortune = BooleanSetting("Show Pest Fortune Timer", true)
        val fortuneAlert = BooleanSetting("Pest Fortune End Alert", true)
        val filterByTool = BooleanSetting("Filter HUD by Held Tool", true)
        val farmingToolFilter = BooleanSetting("Farming Tools", true)
        val vacuumFilter = BooleanSetting("Pest Vacuum", true)
        val lassoFilter = BooleanSetting("Pest Lasso", false)
        val finnegan = BooleanSetting("Finnegan Perk", false)
        val resetSessionAction = ModuleAction(
            "Reset Session Stats",
            Runnable { PestTrackerModule.resetSession() },
        )
        val allSettings: List<Setting> = listOf(
            separatePests,
            showFortune,
            fortuneAlert,
            filterByTool,
            farmingToolFilter,
            vacuumFilter,
            lassoFilter,
            finnegan,
            resetSessionAction,
        )
    }
}
