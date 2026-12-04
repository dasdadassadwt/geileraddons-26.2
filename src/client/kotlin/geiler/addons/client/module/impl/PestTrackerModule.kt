package geiler.addons.client.module.impl

import geiler.addons.client.hud.TitleAlertStack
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
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.farming.GardenCurrentPlotParser
import geiler.addons.client.farming.GardenPlotGrid
import geiler.addons.client.farming.InfestedPlotTracker
import geiler.addons.client.farming.PestCooldownText
import geiler.addons.client.farming.PestCooldownTimer
import geiler.addons.client.farming.PestKind
import geiler.addons.client.farming.PestSpawnAverage
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import geiler.addons.client.farming.PestFortuneTimer
import geiler.addons.client.farming.PestSprayText
import geiler.addons.client.farming.PestSpawnChatParser
import geiler.addons.client.farming.PestToolFilter
import geiler.addons.client.farming.PestWidgetReader
import geiler.addons.client.farming.PersistentHourlyStatsStore
import geiler.addons.client.farming.RareCropRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.KeyMappingMirror
import geiler.addons.client.module.ClientKeyMappingRegistrar
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.scores.DisplaySlot
import java.util.Locale
import java.util.Optional
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Farming Profit Tracker (formerly Pest Tracker; the saved config name stays "Pest Tracker"): Garden crops, rare
 * crops, pest drops and spray costs on the shared profit panel, plus the pest cooldown, alerts and infested-plot warp.
 * Detection after SkyHanni's pest, rare crop and crop money trackers.
 */
class PestTrackerModule private constructor(private val settings: Settings) : ProfitTrackerModule(
    "Farming Profit Tracker",
    "Crop and pest profit on the Garden, with pest cooldown, spawn timing, alerts and infested-plot warp.",
    Category.FARMING,
    "farming",
    "pest_tracker",
    settings.common,
    settings.allSettings,
) {
    private val showSpray = settings.showSpray
    private val filterByTool = settings.filterByTool
    private val farmingToolFilter = settings.farmingToolFilter
    private val vacuumFilter = settings.vacuumFilter
    private val lassoFilter = settings.lassoFilter
    private val excludeAfk = settings.excludeAfk
    private val afkGapLimitSeconds = settings.afkGapLimitSeconds
    private val useCustomCooldown = settings.useCustomCooldown
    private val customCooldownSeconds = settings.customCooldownSeconds
    private val cooldownWarningLeadSeconds = settings.cooldownWarningLeadSeconds
    private val finnegan = settings.finnegan
    private val spawnAlert = settings.spawnAlert
    private val cooldownWarningAlert = settings.cooldownWarningAlert
    private val cooldownReadyAlert = settings.cooldownReadyAlert
    private val alertChat = settings.alertChat
    private val alertTitle = settings.alertTitle
    private val alertSound = settings.alertSound

    private val widgetReader = PestWidgetReader()
    private val spawnAverage = PestSpawnAverage()
    private val cooldown = PestCooldownTimer()
    private val infestedPlots = InfestedPlotTracker()
    private var lastLevel: ClientLevel? = null
    private var ticksUntilWidgetRead = 0
    private var ticksWithoutGarden = 0
    private var wasInGarden = false
    private var spray: PestSprayText.Observation? = null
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
            SettingGroup("Tracker", common.price, common.view, common.rows, common.pause, common.hide, settings.separatePests),
            SettingGroup("Rates", settings.resetSessionAction),
            SettingGroup(
                "Pest Timer",
                settings.useCustomCooldown,
                settings.customCooldownSeconds,
                settings.cooldownWarningLeadSeconds,
                settings.finnegan,
                settings.excludeAfk,
                settings.afkGapLimitSeconds,
            ),
            SettingGroup(
                "HUD Filter",
                settings.filterByTool,
                settings.farmingToolFilter,
                settings.vacuumFilter,
                settings.lassoFilter,
                settings.showSpray,
            ),
            SettingGroup("Pest Fortune", settings.showFortune, settings.fortuneAlert),
            SettingGroup(
                "Alerts",
                settings.spawnAlert,
                settings.cooldownWarningAlert,
                settings.cooldownReadyAlert,
                settings.alertChat,
                settings.alertTitle,
                settings.alertSound,
            ),
            SettingGroup("Infested Plots", settings.warpToInfestedAction, settings.warpKey.setting),
        )
    }

    override val fallbackTitle: String = "Farming"

    override fun islands(): Set<Island> = setOf(Island.GARDEN)

    override fun fallbackBucket(): String = FARMING

    override fun onDisable() {
        resetTransientState()
        super.onDisable()
    }

    fun spawnAverage(): PestSpawnAverage = spawnAverage

    fun infestedPlots(): InfestedPlotTracker = infestedPlots

    /** Client END tick hook. The Garden context, widget, and timer all advance from real client ticks. */
    override fun tick() {
        super.tick()
        val mc = Minecraft.getInstance()
        val now = System.nanoTime()
        settings.warpKey.sync()
        while (registeredWarpKey.consumeClick()) {
            if (isEnabled() && mc.gui.screen() == null) warpToLatestInfestedPlot()
        }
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
                spawnAverage.reset()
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
            if (showSpray.value()) {
                widgetReader.readSpray().ifPresent {
                    if (it != spray) {
                        diagnosticEvent("SPRAY name=${it.name ?: "none"} remainingSeconds=${it.remainingSeconds}")
                        spray = it
                    }
                }
            }
        }
        val customCooldown = useCustomCooldown.value()
        val customSeconds = effectiveCustomCooldownSeconds()
        if (cooldownWarningAlert.value() && cooldown.consumeWarningEvent(
                now,
                customCooldown,
                customSeconds,
                cooldownWarningLeadSeconds.intValue(),
            )
        ) {
            val remaining = ceil(cooldown.remainingSeconds(now, customCooldown, customSeconds)).toInt()
            diagnosticEvent("COOLDOWN_WARNING remainingSeconds=$remaining")
            emitTrackingAlert("Pest cooldown is ready in $remaining seconds.")
        }
        if (cooldown.consumeReadyEvent(now, customCooldown, customSeconds)) {
            diagnosticEvent("COOLDOWN_READY macroEvent=true alertEnabled=${cooldownReadyAlert.value()}")
            MacroRunner.triggerExternalEvent(MacroScript.Trigger.PEST_COOLDOWN_READY)
            if (cooldownReadyAlert.value()) emitTrackingAlert("Pest cooldown is ready.")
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
            if (settings.showFortune.value() && settings.fortuneAlert.value()) emitTrackingAlert("Pest Farming Fortune has run out.")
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
            infestedPlots.observeSpawn(event, now)
            cooldown.onSpawn(now)
            val afkLimit = afkGapLimitSeconds.intValue().toLong() * SECOND_NANOS
            spawnAverage.onSpawn(now, afkLimit, excludeAfk.value(), !event.whileOffline())
            diagnosticEvent(
                "PEST_SPAWN amount=${event.knownAmount()} offline=${event.whileOffline()} " +
                    "plotCount=${event.plotNames().size} plots=${diagnosticPlots(event.plotNames())}",
            )
            MacroRunner.triggerExternalEvent(MacroScript.Trigger.PEST_SPAWNED)
            if (spawnAlert.value()) emitTrackingAlert(formatSpawnAlert(event))
            return
        }
        val cleanPlot = PestSpawnChatParser.parseCleanPlot(rawMessage)
        if (cleanPlot.isPresent) {
            val plot = cleanPlot.get()
            infestedPlots.observeCleanPlot(plot)
            diagnosticEvent("PLOT_CLEAN plot=${diagnosticToken(plot)}")
        }
    }

    /** Hook this from accepted crop-block interactions so long idle gaps can be excluded from averages. */
    fun onCropAction() {
        val mc = Minecraft.getInstance()
        if (!ClientThread.here { onCropAction() }) return
        if (!isEnabled() || mc.level == null || mc.player == null || !HypixelModApi.onGarden()) return
        spawnAverage.onCropAction(System.nanoTime())
        cropActions++
        val now = System.currentTimeMillis()
        lastCropMs = now
        // Counted on the ledger directly: one diagnostic line per broken block would drown the log.
        ledger.count(cropBucket, bucketName(cropBucket), BLOCKS, 1.0, now)
    }

    override fun onDisconnect() {
        lastLevel = null
        resetTransientState()
        infestedPlots.onDisconnect()
        if (isEnabled()) diagnosticEvent("DISCONNECT_SESSION_PLOTS_CLEARED")
        super.onDisconnect()
    }

    /** Chooses the newest known infested plot other than the current one when an alternative exists. */
    fun warpToLatestInfestedPlot(): Boolean {
        val mc = Minecraft.getInstance()
        if (!mc.isSameThread) {
            mc.execute { warpToLatestInfestedPlot() }
            return false
        }
        if (!isEnabled() || mc.level == null || mc.player == null || !HypixelModApi.onGarden()) {
            diagnosticEvent("WARP_REJECTED reason=not-on-garden")
            alert("Join the Garden before warping to an infested plot.")
            return false
        }
        val current = readCurrentPlotName(mc).orElse("")
        val target = infestedPlots.newestWarpTarget(current)
        if (target.isEmpty) {
            diagnosticEvent("WARP_REJECTED reason=no-known-infested-plot")
            alert("No infested plot name has been learned from chat yet.")
            return false
        }
        val targetPlot = target.get()
        val commandName = if (targetPlot.name.equals("The Barn", ignoreCase = true)) "barn" else targetPlot.name
        val connection = mc.player?.connection
        if (connection == null) {
            diagnosticEvent("WARP_REJECTED reason=disconnected")
            alert("Cannot warp while disconnected.")
            return false
        }
        connection.sendCommand("plottp $commandName")
        diagnosticEvent("WARP_SUBMITTED plot=${diagnosticToken(targetPlot.name)} current=${diagnosticToken(current)}")
        return true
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
        return PestToolFilter.shouldShow(
            filterByTool.value(),
            farmingToolFilter.value(),
            vacuumFilter.value(),
            lassoFilter.value(),
            SkyblockItems.realName(player.mainHandItem),
            SkyblockItems.realName(player.offhandItem),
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
        return PestToolFilter.shouldShow(true, false, true, true, SkyblockItems.realName(player.mainHandItem), "")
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
        val now = System.nanoTime()
        val out = ArrayList<String>()
        val blocks = bucket.counter(BLOCKS)
        if (blocks > 0) {
            val perSecond = if (activeMs >= 60_000L) String.format(Locale.ROOT, " §7(%.1f/s)", blocks * 1000.0 / activeMs) else ""
            out.add("§7Blocks: §a${grouped(blocks.toLong())}$perSecond")
        }
        if (bucket.counter(RARE_CROPS) > 0) out.add("§7Rare crops: ${rated(bucket.counter(RARE_CROPS), activeMs)}")
        out.add("§7Pest kills: ${rated(bucket.counter(KILLS), activeMs)}")
        if (bucket.counter(SPRAYS) > 0) out.add("§7Sprays used: §a${grouped(bucket.counter(SPRAYS).toLong())}")
        val seconds = cooldown.remainingSeconds(now, useCustomCooldown.value(), effectiveCustomCooldownSeconds())
        val cooldownText = when {
            cooldown.widgetState() == PestCooldownText.State.MAX_PESTS -> "§cMAX PESTS"
            seconds < 0 -> "§8unknown"
            seconds == 0.0 && cooldown.widgetState() == PestCooldownText.State.READY -> "§aREADY"
            seconds == 0.0 -> "§eWaiting"
            else -> "§f" + formatDuration(ceil(seconds).toLong())
        }
        out.add("§7Pest cooldown: $cooldownText")
        val average = spawnAverage.averageSeconds()
        if (spawnAverage.hasSpawn()) {
            out.add(
                "§7Last spawn: §f${formatDuration((now - spawnAverage.lastSpawnNanos()) / SECOND_NANOS)}" +
                    if (average > 0) " §7Average gap: §f${formatDuration(average.roundToLong())}" else "",
            )
        }
        if (showSpray.value()) out.add("§7Spray: §f${PestSprayText.text(spray)}")
        if (settings.showFortune.value()) out.add("§7Pest Fortune: ${fortuneText()}")
        val plots = infestedPlots.snapshot()
        if (plots.isNotEmpty()) out.add("§7Infested: §f${formatPlotLocations(plots.map { it.name })}")
        return out
    }

    override fun diagnosticState(): String =
        "garden=$wasInGarden widget=${cooldown.widgetState().name} widgetMisses=$widgetReadMisses " +
            "cropActions=$cropActions ignoredGains=$ignoredGains " +
            "plots=${infestedPlots.snapshot().size} separate=${settings.separatePests.value()}"

    private fun effectiveCustomCooldownSeconds(): Int = if (finnegan.value()) 75 else customCooldownSeconds.intValue()

    private fun resetTransientState() {
        spawnAverage.reset()
        cooldown.reset()
        ticksUntilWidgetRead = 0
        ticksWithoutGarden = 0
        wasInGarden = false
        lastDiagnosticWidgetState = PestCooldownText.State.UNKNOWN
        lastDiagnosticWidgetSeconds = -1
        spray = null
        pending.clear()
        lastCropMs = 0L
        lastPestKillMs = 0L
    }

    private fun formatSpawnAlert(spawn: PestSpawnChatParser.Spawn): String {
        val locations = formatPlotLocations(spawn.plotNames())
        if (spawn.whileOffline()) return "Pests spawned while you were offline in $locations."

        val amount = spawn.knownAmount()
        if (amount <= 0) return "Pests spawned in $locations."
        val pest = if (amount == 1) "pest" else "pests"
        return "$amount $pest spawned in $locations."
    }

    private fun formatPlotLocations(plotNames: List<String>): String {
        val distinctLocations = plotNames.asSequence().map(::displayPlotName).distinct()
        val locations = distinctLocations.take(MAX_SPAWN_TITLE_PLOTS).toList()
        if (locations.isEmpty()) return "an unknown plot"
        val distinctCount = plotNames.asSequence().map(::displayPlotName).distinct().count()
        val joined = when (locations.size) {
            1 -> locations[0]
            2 -> "${locations[0]} and ${locations[1]}"
            else -> locations.dropLast(1).joinToString(", ") + ", and ${locations.last()}"
        }
        val remaining = distinctCount - locations.size
        return if (remaining > 0) "$joined and $remaining more" else joined
    }

    private fun displayPlotName(name: String): String {
        val id = name.toIntOrNull()
        return if (id != null && GardenPlotGrid.isValidId(id)) "Plot $id" else name
    }

    private fun alert(text: String) {
        val mc = Minecraft.getInstance()
        val gui = mc.gui ?: return
        gui.hud.chat.addClientSystemMessage(Component.literal("[Pests] $text"))
    }

    private fun emitTrackingAlert(text: String) {
        val mc = Minecraft.getInstance()
        val gui = mc.gui
        if (gui != null) {
            if (alertChat.value()) gui.hud.chat.addClientSystemMessage(Component.literal("[Pests] $text"))
            if (alertTitle.value()) {
                TitleAlertStack.show(Component.literal(text), stayTicks = 40)
            }
        }
        if (alertSound.value()) {
            mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f))
        }
        diagnosticEvent(
            "ALERT_SUBMITTED guiAvailable=${gui != null} chat=${alertChat.value()} " +
                "title=${alertTitle.value()} sound=${alertSound.value()}",
        )
    }

    private fun diagnosticEvent(event: String) = diagnostics.event(event.replace('\r', ' ').replace('\n', ' '))

    private fun diagnosticPlots(plots: List<String>): String {
        val sample = plots.take(MAX_DIAGNOSTIC_PLOT_SAMPLES).joinToString(",") { diagnosticToken(it) }
        return if (plots.size > MAX_DIAGNOSTIC_PLOT_SAMPLES) "$sample,+${plots.size - MAX_DIAGNOSTIC_PLOT_SAMPLES}" else sample
    }

    private fun diagnosticToken(value: String): String =
        value.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' || it == '.' }
            .trim()
            .take(MAX_DIAGNOSTIC_TOKEN_CHARS)
            .ifEmpty { "none" }

    companion object {
        private const val SECOND_NANOS = 1_000_000_000L
        private const val PESTHUNTER = "Pesthunter"
        private const val FORTUNE_GRACE_MS = 10_000L
        private const val WIDGET_POLL_TICKS = 10
        private const val CONTEXT_GRACE_TICKS = 40
        private const val MAX_AFK_GAP_SECONDS = 3600
        private const val MAX_DIAGNOSTIC_PLOT_SAMPLES = 4
        private const val MAX_DIAGNOSTIC_TOKEN_CHARS = 48
        private const val MAX_SPAWN_TITLE_PLOTS = 5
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

        private val registeredWarpKey = ClientKeyMappingRegistrar.register(
            KeyMapping(
                "key.geileraddons.warp_to_latest_infested_plot",
                com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                com.mojang.blaze3d.platform.InputConstants.KEY_G,
                KeyMapping.Category.GAMEPLAY,
            ),
        )

        @JvmField
        val INSTANCE = PestTrackerModule(Settings())

        @JvmStatic
        fun warpToInfestedPlotKeybind(): KeyMapping = registeredWarpKey

        private fun formatDuration(seconds: Long): String = DurationText.clock(seconds, padMinutes = true)

        private fun resetSession() {
            INSTANCE.reset()
            INSTANCE.diagnosticEvent("SESSION_RESET")
        }

        private fun readCurrentPlotName(mc: Minecraft): Optional<String> {
            val level = mc.level ?: return Optional.empty()
            val player = mc.player ?: return Optional.empty()
            val scoreboard = level.scoreboard
            if (scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) != null) {
                val text = ScoreboardSnapshotCapture.sidebarText(scoreboard)
                val scoreName = GardenCurrentPlotParser.parse(text)
                if (scoreName.isPresent) return scoreName
            }
            return GardenPlotGrid.plotAt(player.x, player.y, player.z).map { plot -> "Plot ${plot.id}" }
        }
    }

    private class Settings {
        val common = ProfitSettings()
        val separatePests = BooleanSetting("Separate Pests", false)
        val showSpray = BooleanSetting("Show Spray Timer", true)
        val showFortune = BooleanSetting("Show Pest Fortune Timer", true)
        val fortuneAlert = BooleanSetting("Pest Fortune End Alert", true)
        val filterByTool = BooleanSetting("Filter HUD by Held Tool", true)
        val farmingToolFilter = BooleanSetting("Farming Tools", true)
        val vacuumFilter = BooleanSetting("Pest Vacuum", true)
        val lassoFilter = BooleanSetting("Pest Lasso", false)
        val excludeAfk = BooleanSetting("Exclude AFK Gaps", true)
        val afkGapLimitSeconds = NumberSetting("AFK Gap Limit (s)", 5f, MAX_AFK_GAP_SECONDS.toFloat(), 30f, true)
        val useCustomCooldown = BooleanSetting("Use Custom Cooldown", false)
        val customCooldownSeconds = NumberSetting("Custom Cooldown (s)", 30f, 600f, 135f, true)
        val cooldownWarningLeadSeconds = NumberSetting("Cooldown Warning Lead (s)", 1f, 30f, 5f, true)
        val finnegan = BooleanSetting("Finnegan Perk", false)
        val spawnAlert = BooleanSetting("Pest Spawn Alert", false)
        val cooldownWarningAlert = BooleanSetting("Cooldown Warning Alert", false)
        val cooldownReadyAlert = BooleanSetting("Cooldown Ready Alert", false)
        val alertChat = BooleanSetting("Chat Alert", true)
        val alertTitle = BooleanSetting("Title Alert", false)
        val alertSound = BooleanSetting("Sound Alert", false)
        val resetSessionAction = ModuleAction(
            "Reset Session Stats",
            Runnable { PestTrackerModule.resetSession() },
        )
        val warpToInfestedAction = ModuleAction(
            "Warp to Latest Infested Plot",
            Runnable { INSTANCE.warpToLatestInfestedPlot() },
        )
        /** Not persisted: the vanilla key mapping stays the source of truth. */
        val warpKey = KeyMappingMirror(registeredWarpKey, "Warp Key")
        val allSettings: List<Setting> = listOf(
            separatePests,
            showSpray,
            showFortune,
            fortuneAlert,
            filterByTool,
            farmingToolFilter,
            vacuumFilter,
            lassoFilter,
            excludeAfk,
            afkGapLimitSeconds,
            useCustomCooldown,
            customCooldownSeconds,
            cooldownWarningLeadSeconds,
            finnegan,
            spawnAlert,
            cooldownWarningAlert,
            cooldownReadyAlert,
            alertChat,
            alertTitle,
            alertSound,
            resetSessionAction,
            warpToInfestedAction,
        )
    }
}
