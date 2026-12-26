package geiler.addons.client.module.impl

import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.DurationText
import geiler.addons.client.dungeon.helpers.ServerTickClock
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.access.PlayerTabOverlayAccess
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGuideSegments
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.dungeon.DungeonQueueFloorTracker
import geiler.addons.client.dungeon.DungeonSplitPersonalBestBook
import geiler.addons.client.dungeon.DungeonSplitPersonalBestStore
import geiler.addons.client.dungeon.DungeonSplitTimeMode
import geiler.addons.client.dungeon.helpers.DungeonBoulderRules
import geiler.addons.client.dungeon.helpers.DungeonLividTracker
import geiler.addons.client.dungeon.helpers.DungeonLividOverlayLabel
import geiler.addons.client.dungeon.helpers.DungeonLividReleaseRules
import geiler.addons.client.dungeon.helpers.DungeonMaskProcTimers
import geiler.addons.client.dungeon.helpers.DungeonBlazeOverlay
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver
import geiler.addons.client.dungeon.helpers.DungeonPuzzleAutoSelectionRules
import geiler.addons.client.dungeon.helpers.DungeonPuzzlePersonalBestStore
import geiler.addons.client.dungeon.helpers.DungeonPuzzleTimingTracker
import geiler.addons.client.dungeon.helpers.DungeonPuzzleVisualRenderer
import geiler.addons.client.dungeon.helpers.DungeonQuizRules
import geiler.addons.client.dungeon.score.DungeonScoreState
import geiler.addons.client.dungeon.score.ScoreTitleTracker
import geiler.addons.client.dungeon.f7.F7Support
import geiler.addons.client.dungeon.helpers.DungeonSoundRules
import geiler.addons.client.dungeon.helpers.DungeonSplitEntryBuffer
import geiler.addons.client.dungeon.helpers.DungeonSplitTracker
import geiler.addons.client.dungeon.helpers.DungeonTerminalBreakdown
import geiler.addons.client.dungeon.helpers.DungeonTpMazeRenderGeometry
import geiler.addons.client.dungeon.helpers.DungeonPlayerRoster
import geiler.addons.client.dungeon.helpers.SpiritLeapArrivalRules
import geiler.addons.client.dungeon.helpers.SpiritLeapIncomingPresentation
import geiler.addons.client.dungeon.helpers.SpiritLeapIncomingRules
import geiler.addons.client.dungeon.helpers.SpiritLeapLayout
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.dungeon.helpers.SpiritLeapSelection
import geiler.addons.client.dungeon.helpers.SpiritLeapMapLogic
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.TextSetting
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.party.PartyMember
import geiler.addons.client.presentation.ComponentWidthLimiter
import geiler.addons.client.presentation.PlayerTabNameSource
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ClientChunks
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.ArrayList
import java.util.HashMap
import java.util.Locale
import java.util.Optional
import java.util.UUID

/** Event-facing, display-only adapter for the Odin-style dungeon helper logic. */
class DungeonAssistModule private constructor() : Module(
    "Dungeon Feature Runtime",
    "Internal event adapter for independent dungeon modules.",
    Category.F7,
    false,
) {
    companion object {
        @JvmField
        val INSTANCE = DungeonAssistModule()

        internal const val PUZZLE_TRACER_DIAGNOSTIC_ORIGIN = "tracerOrigin=main-camera-forward-0.5-y0"
        internal const val LEAP_CARD_TEXT_X = 60
        internal const val LEAP_CARD_RIGHT_PADDING = 8

        @JvmStatic
        fun isLoadedLeapMemberDead(alive: Boolean, health: Float): Boolean =
            SpiritLeapDispatchLogic.isLoadedMemberDead(alive, health)

        @JvmStatic
        fun dispatchSpiritLeapTarget(
            menu: AbstractContainerMenu?,
            target: Optional<SpiritLeapSelection.Target>?,
            dispatcher: ExperimentSolverModule.SlotClickDispatcher?,
        ): Boolean = SpiritLeapDispatchLogic.dispatchTarget(menu, target, dispatcher)

        internal val DIAGNOSTIC_UNSAFE = Regex("[^A-Za-z0-9_ .,:/+-]")

        internal fun diagnosticToken(value: String?, limit: Int): String {
            if (value.isNullOrBlank()) return "none"
            val clean = value.replace(DIAGNOSTIC_UNSAFE, "?").trim()
            return if (clean.length <= limit) clean else clean.substring(0, limit)
        }

        internal fun diagnosticScanCompleteness(status: String?): String = when (status ?: "") {
            "complete" -> "true"
            "incomplete", "partial" -> "false"
            else -> "unknown"
        }

        internal fun playLocalSound(soundId: String?, pitch: Float): String {
            if (!Minecraft.getInstance().isSameThread) return "wrong-thread"
            val outcome = ModuleSounds.outcome(soundId, 1.0f, pitch)
            return if (outcome == ModuleSounds.PLAYED) "submitted" else outcome
        }

        internal fun playWeirdosCorrectClueSound() {
            val id = Identifier.tryParse(DungeonSoundRules.WEIRDOS_CORRECT_CLUE_SOUND) ?: return
            val event = BuiltInRegistries.SOUND_EVENT.getValue(id) ?: return
            val client = Minecraft.getInstance()
            val player = client.player ?: return
            if (!client.isSameThread) return
            player.level().playLocalSound(
                player,
                event,
                SoundSource.PLAYERS,
                DungeonSoundRules.WEIRDOS_CORRECT_CLUE_VOLUME,
                DungeonSoundRules.WEIRDOS_CORRECT_CLUE_PITCH,
            )
        }

        internal fun lividFloorFiveBoss(): Boolean {
            val floor = DungeonContextTracker.currentFloor()
            return DungeonContextTracker.inDungeon() && floor != null && floor.number() == 5
                && !DungeonContextTracker.isMobEspPhase()
        }

        internal fun spiritLeapMenuHeads(screen: AbstractContainerScreen<*>): List<SpiritLeapSelection.MenuHead> =
            screen.menu.slots.stream().map { slot ->
                SpiritLeapSelection.MenuHead(
                    slot.index,
                    if (slot.item.`is`(Items.PLAYER_HEAD)) slot.item.hoverName.string else null,
                    slot.item.`is`(Items.PLAYER_HEAD),
                )
            }.toList()

        internal fun solverEnabled(id: String): Boolean =
            DungeonPuzzleSolversModule.INSTANCE.solverEnabled(id) && DungeonContextTracker.inDungeon()

        internal fun puzzleFeatureActive(): Boolean {
            val module = DungeonPuzzleSolversModule.INSTANCE
            return module.hasEnabledSolvers() && DungeonContextTracker.isMobEspPhase()
        }

        internal fun puzzleRuntimeActive(): Boolean {
            val module = DungeonPuzzleSolversModule.INSTANCE
            return module.isEnabled() && DungeonContextTracker.isMobEspPhase()
                && (module.anySolverEnabled() || DungeonPuzzleSolversModule.puzzleTimers.value() ||
                DungeonPuzzleSolversModule.draftPrompt.value())
        }

        internal fun puzzleTimingActive(): Boolean {
            val module = DungeonPuzzleSolversModule.INSTANCE
            return module.isEnabled() && DungeonPuzzleSolversModule.puzzleTimers.value() &&
                DungeonContextTracker.isMobEspPhase()
        }

        internal fun scorerEnabled(): Boolean = DungeonScorerModule.INSTANCE.isEnabled()
        internal fun runSplitsEnabled(): Boolean = DungeonRunSplitsModule.INSTANCE.isEnabled()
        internal fun splitTimingActive(): Boolean = runSplitsEnabled() || DungeonProfitModule.INSTANCE.isEnabled()
        internal fun lividEnabled(): Boolean = DungeonLividSolverModule.INSTANCE.isEnabled()
        internal fun invincibilityEnabled(): Boolean = DungeonInvincibilityTimerModule.INSTANCE.isEnabled()
        internal fun spiritLeapEnabled(): Boolean =
            SpiritLeapMenuModule.INSTANCE.isEnabled() && SpiritLeapMenuModule.showCardsAndKeys.value()
        internal fun terminalStatsEnabled(): Boolean = DungeonTerminalStatsModule.INSTANCE.isEnabled()
        internal fun terminalTitlesEnabled(): Boolean = DungeonTerminalTitlesModule.INSTANCE.isEnabled()

        internal fun scoreTabLines(client: Minecraft?): List<String> {
            if (client == null || client.gui == null) return emptyList()
            val player = client.player ?: return emptyList()
            if (player.connection == null) return emptyList()
            val overlay: PlayerTabOverlay = client.gui.hud.tabList ?: return emptyList()
            var ordered: List<PlayerInfo> = emptyList()
            try {
                val candidate = (overlay as PlayerTabOverlayAccess).`geileraddons$getPlayerInfos`()
                if (candidate != null && candidate.isNotEmpty()) ordered = candidate
            } catch (_: RuntimeException) {
                // Tab parsing is optional; the scorer remains silent when the vanilla row source is unavailable.
            } catch (_: LinkageError) {
                // Tab parsing is optional; the scorer remains silent when the vanilla row source is unavailable.
            }
            if (ordered.isEmpty()) return emptyList()
            val lines = ArrayList<String>(ordered.size)
            for (info in ordered) lines.add(PlayerTabNameSource.rawLine(info))
            return java.util.List.copyOf(lines)
        }

        internal fun fitLeapCardText(font: Font, text: Component, maximumWidth: Int): Component =
            ComponentWidthLimiter.fit(
                text, maximumWidth,
                java.util.function.ToIntFunction { component -> font.width(component) },
            ) ?: text

        internal fun leapCardName(playerName: String, fallbackColor: Int): Component {
            val base = Component.literal(playerName).withStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(fallbackColor and 0x00FFFFFF)),
            )
            return PlayerPresentationModule.replaceRenderedName(playerName, base) ?: base
        }
    }

    internal val optimizedSolutions: BooleanSetting
    internal val tpMazeSingleCandidateColor: ColorSetting
    internal val tpMazeMultipleCandidateColor: ColorSetting
    internal val tpMazeVisitedColor: ColorSetting
    internal val tpMazeTracer: BooleanSetting
    internal val tpMazeTracerColor: ColorSetting
    internal val scoreAlertsEnabled: BooleanSetting
    internal val scoreChat270: BooleanSetting
    internal val scoreChat300: BooleanSetting
    internal val scoreAlertText: TextSetting
    internal val scoreAlertDurationTicks: NumberSetting
    internal val scoreAlertSound: BooleanSetting
    internal val scoreAlertSoundId: TextSetting
    internal val scorePaulBonus: ChoiceSetting
    internal val showSplits: BooleanSetting
    internal val showCurrentSplit: BooleanSetting
    internal val showTickTime: BooleanSetting
    internal val showRealTime: BooleanSetting
    internal val showPbPace: BooleanSetting
    internal val showCountValue: BooleanSetting
    internal val countSource: ChoiceSetting
    internal val localRunSummary: BooleanSetting
    internal val livid: BooleanSetting
    internal val showBonzo: BooleanSetting
    internal val showSpirit: BooleanSetting
    internal val showPhoenix: BooleanSetting
    internal val creeperBeamHitDing: BooleanSetting
    internal val terminalBreakdownEnabled: BooleanSetting
    internal val terminalTitles: BooleanSetting
    internal val terminalSelfOnly: BooleanSetting
    internal val leapOnMouseRelease: BooleanSetting
    internal val leapAnnouncement: BooleanSetting
    internal val leapSound: BooleanSetting
    internal val incomingLeapTitle: BooleanSetting
    internal val incomingLeapTitleDurationTicks: NumberSetting
    internal val leapSoundId: TextSetting
    internal val leapClassColors: BooleanSetting
    internal val leapSort: ChoiceSetting
    internal val leapKeyMode: ChoiceSetting
    internal val terminalTitleTemplate: TextSetting
    internal val customLeapOrder: TextSetting
    internal val topLeftKey: TextSetting
    internal val topRightKey: TextSetting
    internal val bottomLeftKey: TextSetting
    internal val bottomRightKey: TextSetting
    internal val archerKey: TextSetting
    internal val berserkKey: TextSetting
    internal val healerKey: TextSetting
    internal val mageKey: TextSetting
    internal val tankKey: TextSetting
    internal val scoreTitles = ScoreTitleTracker()
    internal val splitTracker = DungeonSplitTracker()
    internal val splitEntryBuffer = DungeonSplitEntryBuffer()
    internal val lividTracker = DungeonLividTracker()
    @Volatile internal var publishedLividTarget: DungeonLividTracker.TargetSnapshot? = null
    internal var titledLividTargetKey: String? = null
    internal var lividMissingTicks = 0
    internal var lastLividDiagnosticTick = Long.MIN_VALUE
    internal var lastLividDiagnosticStatus: String? = null
    internal var lastLividMarkerEvidence = "unobserved"
    internal var lastLividMarkerSource = "none"
    internal var lastLividCandidateDiagnostic = "not-scanned"
    internal var lastLividRenderDiagnostic = "not-rendered"
    internal var lividHudAnchor: Vec3? = null
    internal var lividHudLabel: DungeonLividOverlayLabel.Snapshot? = null
    internal var lastLividDiagnosticEvent = "startup"
    internal var coalescedLividDiagnosticChanges = 0
    internal val maskTimers = DungeonMaskProcTimers()
    internal val terminals = DungeonTerminalBreakdown()
    internal val leapRoster = SpiritLeapRoster()
    internal val leapCardsCache = SpiritLeapRoster.CardsCache()
    internal val leapCardHover = SpiritLeapLayout.HoverAnimation()
    internal var cachedLeapSkinTextures: Map<String, Identifier> = emptyMap()
    internal var cachedLeapSkinLevel: net.minecraft.client.multiplayer.ClientLevel? = null
    internal var cachedLeapSkinRefreshTick = Long.MIN_VALUE
    internal val leapArrivalCoalescer = SpiritLeapArrivalRules.Coalescer()
    internal val incomingLeapCoalescer = SpiritLeapIncomingRules.Coalescer()
    internal val puzzleObserver = DungeonPuzzleObserver()
    internal var waterBoardHudVisual: DungeonPuzzleObserver.WaterBoardVisual? =
        DungeonPuzzleObserver.WaterBoardVisual.empty()
    internal var cachedTicTacToeFacingLevel: Any? = null
    internal var cachedTicTacToeFacingRoom: String? = null
    internal var cachedTicTacToeFacing: Direction? = null

    internal val puzzleTimingTracker = DungeonPuzzleTimingTracker()
    internal val blazeOverlay = DungeonBlazeOverlay()
    internal var puzzleLines: List<String> = emptyList()
    internal var lastPuzzleDiagnosticTick = Long.MIN_VALUE
    internal var lastPuzzleDiagnosticStatus: String? = null
    internal var lastPuzzleScanStatus = "unknown"
    internal var lastPuzzleScanReason = "No puzzle observation has been recorded."
    internal var lastPuzzleDiagnosticEvent = "startup"
    internal var lastPuzzleDiagnosticRender = "not-rendered"
    internal var lastWaterBoardHudRender = "not-rendered"
    internal var coalescedPuzzleDiagnosticChanges = 0L
    internal var pendingPartyAnnouncement: String? = null
    internal var pendingProcAlert: DungeonMaskProcTimers.Proc? = null
    internal var pendingLeapSound = false
    internal var wasInDungeon = false
    internal var lastClientTick = 0L
    internal var serverPingPacketCount = 0L
    internal var lastPuzzleMapRefreshTick = Long.MIN_VALUE
    internal var puzzleTimingLevel: Any? = null
    internal var puzzlePersonalBestsLoaded = false
    internal var lastPuzzleTimingRoomIdentity: String? = null

    init {
        // This object is only an event/HUD adapter. Visible module state and settings belong to the
        // independently registered modules below; it must never become a second enable gate.
        optimizedSolutions = DungeonPuzzleSolversModule.optimizedSolutions
        tpMazeSingleCandidateColor = DungeonPuzzleSolversModule.tpMazeSingleCandidateColor
        tpMazeMultipleCandidateColor = DungeonPuzzleSolversModule.tpMazeMultipleCandidateColor
        tpMazeVisitedColor = DungeonPuzzleSolversModule.tpMazeVisitedColor
        tpMazeTracer = DungeonPuzzleSolversModule.tpMazeTracer
        tpMazeTracerColor = DungeonPuzzleSolversModule.tpMazeTracerColor
        scoreAlertsEnabled = DungeonScorerModule.alerts
        DungeonScoreState.onScore = { score -> onScoreChanged(score) }
        DungeonScoreState.onReset = { scoreTitles.reset() }
        scoreChat270 = DungeonScorerModule.chat270
        scoreChat300 = DungeonScorerModule.chat300
        scoreAlertText = DungeonScorerModule.alertText
        scoreAlertDurationTicks = DungeonScorerModule.durationTicks
        scoreAlertSound = DungeonScorerModule.playSound
        scoreAlertSoundId = DungeonScorerModule.soundId
        scorePaulBonus = DungeonScorerModule.paulBonus
        showSplits = DungeonRunSplitsModule.showSplits
        showCurrentSplit = DungeonRunSplitsModule.showCurrentSplit
        showTickTime = DungeonRunSplitsModule.showTickTime
        showRealTime = DungeonRunSplitsModule.showRealTime
        showPbPace = DungeonRunSplitsModule.showPbPace
        showCountValue = DungeonRunSplitsModule.showCountValue
        countSource = DungeonRunSplitsModule.countSource
        localRunSummary = DungeonRunSplitsModule.localRunSummary
        livid = DungeonLividSolverModule.highlight
        showBonzo = DungeonInvincibilityTimerModule.bonzo
        showSpirit = DungeonInvincibilityTimerModule.spirit
        showPhoenix = DungeonInvincibilityTimerModule.phoenix
        creeperBeamHitDing = DungeonPuzzleSolversModule.creeperBeamHitSound
        terminalBreakdownEnabled = DungeonTerminalStatsModule.breakdown
        terminalTitles = DungeonTerminalTitlesModule.replaceTitles
        terminalSelfOnly = DungeonTerminalStatsModule.selfOnly
        leapOnMouseRelease = SpiritLeapMenuModule.onMouseRelease
        leapAnnouncement = SpiritLeapMenuModule.announceLeaps
        leapSound = SpiritLeapMenuModule.playSound
        incomingLeapTitle = SpiritLeapMenuModule.incomingTitle
        incomingLeapTitleDurationTicks = SpiritLeapMenuModule.incomingTitleDurationTicks
        leapSoundId = SpiritLeapMenuModule.soundId
        leapClassColors = SpiritLeapMenuModule.classColors
        leapSort = SpiritLeapMenuModule.sort
        leapKeyMode = SpiritLeapMenuModule.keyMode
        terminalTitleTemplate = DungeonTerminalTitlesModule.titleTemplate
        customLeapOrder = SpiritLeapMenuModule.customOrder
        topLeftKey = SpiritLeapMenuModule.topLeftKey
        topRightKey = SpiritLeapMenuModule.topRightKey
        bottomLeftKey = SpiritLeapMenuModule.bottomLeftKey
        bottomRightKey = SpiritLeapMenuModule.bottomRightKey
        archerKey = SpiritLeapMenuModule.archerKey
        berserkKey = SpiritLeapMenuModule.berserkKey
        healerKey = SpiritLeapMenuModule.healerKey
        mageKey = SpiritLeapMenuModule.mageKey
        tankKey = SpiritLeapMenuModule.tankKey
    }

    override fun onDisable() {
        reset()
    }

    /** Called by the client tick hook. All Minecraft reads stay on the client thread. */
    fun tick(clientTick: Long, nowNanos: Long) {
        try {
            tickInternal(clientTick, nowNanos)
        } finally {
            DungeonScorerModule.INSTANCE.tick(clientTick)
            recordPuzzleDiagnostics(clientTick)
            publishHudSnapshots()
        }
    }

    /** Called for incoming chat after Quiz tracking has identified an accepted choice. */
    fun styleQuizChatOption(component: Component?): Component? {
        val module = DungeonPuzzleSolversModule.INSTANCE
        if (component == null || !module.isEnabled() || !DungeonPuzzleSolversModule.quiz.value() ||
            !DungeonContextTracker.inDungeon()
        ) return component
        return puzzleObserver.styleQuizChatOption(component)
    }

    /** Called for received dungeon chat. Returns a queued party line only through takePartyAnnouncement(). */
    fun onChat(rawMessage: String?, nowNanos: Long, clientTick: Long) {
        onChat(rawMessage, nowNanos, clientTick, null)
    }

    /** Optional cooldown override comes from client-observed Bonzo mask item Lore. */
    fun onChat(rawMessage: String?, nowNanos: Long, clientTick: Long, bonzoCooldownSeconds: Int?) {
        if (rawMessage == null) return
        val plain = ChatText.plain(rawMessage).trim()
        val puzzleClient = Minecraft.getInstance()
        if (puzzleRuntimeActive() && puzzleClient.isSameThread) {
            val puzzleRoom = puzzleObserver.currentPuzzleRoomDisplayName(puzzleClient)
            val currentRoomIsPuzzle = puzzleRoom != null
            val puzzlePhase = DungeonContextTracker.isMobEspPhase()
            if (DungeonPuzzleSolversModule.puzzleTimers.value() && puzzlePhase && "Quiz" == puzzleRoom &&
                DungeonQuizRules.isOruoFinalAnswer(plain)
            ) {
                puzzleTimingTracker.onQuizFinalAnswer(puzzleRoom, true, nowNanos, puzzlePhase, true)
                    .ifPresent { showPuzzleCompletion(it) }
            }
            if (DungeonPuzzleSolversModule.draftPrompt.value()) {
                puzzleTimingTracker.onChatMessage(plain, true, puzzlePhase, currentRoomIsPuzzle)
                    .ifPresent { showDraftPrompt(it) }
            }
            if (puzzleFeatureActive()) {
                val correctWeirdosClue = puzzleObserver.onChat(
                    puzzleClient, plain, DungeonPuzzleSolversModule.threeWeirdos.value(),
                    DungeonPuzzleSolversModule.quiz.value(),
                )
                if (correctWeirdosClue) playWeirdosCorrectClueSound()
            }
        }
        val inDungeon = DungeonContextTracker.inDungeon()
        val floor = if (inDungeon) DungeonContextTracker.currentFloor() else null
        DungeonScoreState.onChat(plain)
        val splitPhase = DungeonGuideSegments.fromChat(floor ?: DungeonQueueFloorTracker.currentFloor(), plain)
        if (splitTimingActive() && splitPhase != null && "ENTRY" == splitPhase.segmentId) {
            if (inDungeon && floor != null) {
                val priorState = splitStartPriorState()
                if (splitTracker.observeEvent(
                        floor, splitPhase, nowNanos, clientTick, serverPingPacketCount, ServerTickClock.count(),
                    ) && runSplitsEnabled()
                ) {
                    DungeonRunSplitsModule.INSTANCE.recordEntryStart(clientTick, floor, "direct", priorState)
                }
                DungeonHelperModule.INSTANCE.observePhaseOutput(floor, splitPhase)
            } else {
                val client = Minecraft.getInstance()
                splitEntryBuffer.capture(
                    DungeonQueueFloorTracker.currentFloor(), client.level, client.connection, nowNanos, clientTick,
                    serverPingPacketCount, ServerTickClock.count(),
                )
            }
            return
        }
        if (!inDungeon || floor == null) return
        if (splitTimingActive()) {
            splitTracker.observeChat(floor, plain, nowNanos, clientTick, serverPingPacketCount, ServerTickClock.count())
            val splitsOn = runSplitsEnabled()
            var totalUpdate: DungeonSplitPersonalBestBook.Update? = null
            val nowMs = System.currentTimeMillis()
            for (closed in splitTracker.drainNewlyFinished()) {
                if (splitsOn) {
                    val update = DungeonSplitPersonalBestStore.record(floor, closed, nowMs)
                    if ("COMPLETE" == closed.id) {
                        totalUpdate = update
                        DungeonRunSplitsModule.INSTANCE.recordRunEnd(plain)
                    }
                }
                if ("COMPLETE" == closed.id && DungeonProfitModule.INSTANCE.isEnabled()) {
                    DungeonProfitModule.INSTANCE.onRunCompleted(floor, closed.elapsedNanos / 1_000_000L, nowMs)
                }
            }
            if (splitsOn && totalUpdate != null && localRunSummary.value()) showLocalRunSummary(floor, totalUpdate)
        }
        if (lividEnabled() && livid.value()) {
            lividTracker.observeChat(plain, floor.number() == 5)
            if (DungeonLividReleaseRules.isRunEnd(plain)) releaseLivid("run-end")
        }
        if (invincibilityEnabled()) {
            val proc = maskTimers.observeChat(plain, true, bonzoCooldownSeconds)
            if (proc != null) pendingProcAlert = proc
        }
        if (spiritLeapEnabled()) {
            val arrival = SpiritLeapArrivalRules.parse(plain).orElse(null)
            if (arrival != null && leapArrivalCoalescer.accept(arrival, nowNanos)) {
                if (leapAnnouncement.value()) pendingPartyAnnouncement = SpiritLeapSelection.announcement(arrival.playerName)
                if (leapSound.value()) pendingLeapSound = true
            }
            if (PartyListBackend.hasFreshSnapshot()) {
                val party = PartyListBackend.snapshot()
                val client = Minecraft.getInstance()
                val localName = client.player?.gameProfile?.name
                if (party.inParty() && localName != null) {
                    val partyNames = party.members().mapNotNull { member -> member.name() }
                    val candidate = SpiritLeapIncomingRules.parse(plain, localName, partyNames).orElse(null)
                    if (candidate != null) presentIncomingLeap(candidate, party.members(), nowNanos, clientTick)
                }
            }
        }
    }

    /** Returns a replacement title for the received title hook, or null when no title should change. */
    fun onTerminalTitle(rawTitle: String?, localPlayerName: String?): String? {
        var replacement: String? = null
        if (DungeonContextTracker.inDungeon() && rawTitle != null) {
            val plain = ChatText.plain(rawTitle).trim()
            val completion = if ((terminalStatsEnabled() && terminalBreakdownEnabled.value()) || terminalTitlesEnabled()) {
                terminals.observeTitle(plain, localPlayerName, terminalStatsEnabled() && terminalSelfOnly.value())
            } else null
            if (terminalStatsEnabled() && terminalBreakdownEnabled.value() && completion != null) {
                DungeonTerminalStatsDiagnostics.recordCompletion(
                    lastClientTick, completion.action, completion.type, completion.current, completion.total,
                )
            }
            if (terminalTitlesEnabled() && terminalTitles.value()) {
                replacement = terminals.replacement(terminalTitleTemplate.value(), completion)
            }
        }
        if (terminalTitlesEnabled()) {
            val client = Minecraft.getInstance()
            val tick = client.level?.gameTime ?: 0L
            DungeonTerminalTitlesModule.recordTitleDecision(tick, rawTitle, replacement)
        }
        return replacement
    }

    /** Replaces only the local hit sound at a known endpoint while Creeper Beams guidance is selected. */
    fun replaceCreeperBeamHitSound(original: SoundInstance?): SoundInstance? {
        if (original == null) return null
        val enabled = solverEnabled("CREEPER_BEAMS") && creeperBeamHitDing.value()
        if (!enabled || !DungeonSoundRules.isCreeperBeamHit(original.identifier.toString())) return original
        val client = Minecraft.getInstance()
        val activePuzzle = solverEnabled("CREEPER_BEAMS") && client.isSameThread &&
            client.player != null && client.level != null && puzzleLines.isNotEmpty() &&
            "Creeper Beams" == puzzleLines.first()
        val target = BlockPos.containing(original.x, original.y, original.z)
        val matchedEndpoint = activePuzzle && puzzleObserver.isConfirmedCreeperBeamsEndpoint(client, target)
        if (!DungeonSoundRules.shouldReplaceCreeperBeamHit(
                original.identifier.toString(), enabled, activePuzzle, matchedEndpoint,
            )
        ) return original
        val id = Identifier.tryParse("block.note_block.pling") ?: return original
        val event = BuiltInRegistries.SOUND_EVENT.getValue(id) ?: return original
        notePuzzleDiagnosticEvent("creeper-beam-hit-sound=replaced:block.note_block.pling")
        return SimpleSoundInstance.forUI(event, 1.35f, 1.0f)
    }

    fun playLeapSound() {
        if (spiritLeapEnabled() && leapSound.value()) playLocalSound(leapSoundId.value(), 1.55f)
    }

    /** One-shot outputs are consumed by the event adapter so it cannot announce the same event twice. */
    fun takePartyAnnouncement(): String? {
        val line = pendingPartyAnnouncement
        pendingPartyAnnouncement = null
        return line
    }

    fun takeProcAlert(): DungeonMaskProcTimers.Proc? {
        val proc = pendingProcAlert
        pendingProcAlert = null
        return proc
    }

    fun takeLeapSound(): Boolean {
        val play = pendingLeapSound
        pendingLeapSound = false
        return play
    }

    fun onBloodWorldChanged() {
        maskTimers.reset()
        pendingProcAlert = null
        DungeonInvincibilityTimerModule.INSTANCE.clearSnapshots()
    }

    fun observeLividMarkerEvidence(
        blockState: String?, dyeName: String?, source: String?, available: Boolean,
    ): Boolean {
        if (!lividEnabled() || !livid.value() || !lividFloorFiveBoss()) return false
        val evidence = if (available) diagnosticToken(blockState, 48) else "unloaded"
        val evidenceSource = diagnosticToken(source, 24)
        lastLividMarkerEvidence = evidence
        lastLividMarkerSource = evidenceSource
        if (!available) return false
        if (dyeName.isNullOrBlank()) {
            lividTracker.clearMarker()
            return true
        }
        return lividTracker.observeMarkerWool(dyeName, true)
    }

    fun recordLividCandidateScan(
        scannedEntities: Int,
        namedCandidates: Int,
        markerMatches: Int,
        candidateSamples: List<String>?,
    ) {
        val sample = candidateSamples?.stream()?.limit(6)
            ?.map { name -> diagnosticToken(name, 48) }
            ?.collect(java.util.stream.Collectors.joining(",")) ?: "none"
        lastLividCandidateDiagnostic = "scanned=${maxOf(0, scannedEntities)} named=${maxOf(0, namedCandidates)} " +
            "markerMatches=${maxOf(0, markerMatches)} sample=${if (sample.isBlank()) "none" else sample}"
    }

    fun skipLividCandidateScan(reason: String?) {
        lastLividCandidateDiagnostic = "skip=${diagnosticToken(reason, 48)}"
    }

    fun recordLividRenderDiagnostic(outcome: String?) {
        lastLividRenderDiagnostic = diagnosticToken(outcome, 128)
    }

    fun lividWorldTimerLabel(): DungeonLividOverlayLabel.Snapshot? {
        return DungeonLividOverlayLabel.create(
            DungeonLividSolverModule.showTimer.value(),
            lividFloorFiveBoss(),
            lividTracker.invulnerabilityTicks(),
        ).takeIf { lividEnabled() && livid.value() }
    }

    fun isLividHighlightEnabled(): Boolean = lividEnabled() && livid.value()

    /** Releases the Livid target once its matched entity has been missing or dead for a few ticks. */
    fun observeLividTargetPresence(entities: Map<Int, net.minecraft.world.entity.LivingEntity>) {
        if (!lividEnabled() || !livid.value()) {
            lividMissingTicks = 0
            return
        }
        val id = lividTracker.matchedEntityId()
        if (id < 0) {
            lividMissingTicks = 0
            return
        }
        val entity = entities[id]
        val alive = entity != null && !entity.isRemoved && entity.isAlive && entity.health > 0.0f
        lividMissingTicks = DungeonLividReleaseRules.nextMissingTicks(lividMissingTicks, alive)
        if (DungeonLividReleaseRules.shouldRelease(lividMissingTicks)) {
            releaseLivid(if (entity == null) "entity-missing" else "entity-dead")
        }
    }

    fun observeLividPlayerEntity(uuid: UUID?, entityId: Int, formattedName: String?): Boolean =
        lividEnabled() && livid.value() &&
            lividTracker.observePlayerEntity(uuid, entityId, formattedName, lividFloorFiveBoss())

    fun lividSelectedTarget(blinded: Boolean): DungeonLividTracker.TargetSnapshot? =
        if (lividEnabled() && livid.value()) lividTracker.selectedTarget(lividFloorFiveBoss(), blinded) else null

    /** The immutable target captured for this tick's HUD and world-render snapshot. */
    fun publishedLividTarget(blinded: Boolean): DungeonLividTracker.TargetSnapshot? =
        if (blinded) null else publishedLividTarget

    fun observeWatcherName(observedName: String?): Boolean {
        val floor = DungeonContextTracker.currentFloor()
        return floor != null && splitTracker.observeWatcherName(
            floor, observedName, System.nanoTime(), lastClientTick, serverPingPacketCount, ServerTickClock.count(),
        )
    }

    /** Supply four currently observed teammates from party/class/death signals. */
    fun updateLeapRoster(members: List<SpiritLeapRoster.Member>?, localPlayerName: String?) {
        if (!spiritLeapEnabled()) {
            clearLeapRoster()
            return
        }
        leapRoster.update(members, localPlayerName)
        if (!leapRoster.hasObservedTeammates()) leapCardsCache.clear()
        refreshLeapSkinTexturesIfNeeded()
    }

    fun clearLeapRoster() {
        leapRoster.clear()
        leapCardsCache.clear()
    }

    fun leapCards(): List<SpiritLeapRoster.Card> {
        val sort = try {
            SpiritLeapRoster.Sort.valueOf(leapSort.value())
        } catch (_: IllegalArgumentException) {
            SpiritLeapRoster.Sort.ODIN
        }
        return leapCardsCache.cards(leapRoster, sort, customLeapOrder.value())
    }

    /** Uses the live, validated target heads as the identity source for every open Leap surface. */
    fun leapCards(screen: AbstractContainerScreen<*>?): List<SpiritLeapRoster.Card> {
        if (screen == null || !SpiritLeapSelection.isLeapMenu(screen.title.string)) return emptyList()
        val client = Minecraft.getInstance()
        val player = client.player ?: return emptyList()
        val localName = player.gameProfile.name
        val members = SpiritLeapRoster.resolveMenuHeads(spiritLeapMenuHeads(screen), leapCardMetadata(), localName)
        if (members.isEmpty()) return emptyList()
        val menuRoster = SpiritLeapRoster()
        menuRoster.update(members, localName)
        val sort = try {
            SpiritLeapRoster.Sort.valueOf(leapSort.value())
        } catch (_: IllegalArgumentException) {
            SpiritLeapRoster.Sort.ODIN
        }
        return leapCardsCache.cards(menuRoster, sort, customLeapOrder.value())
    }

    /**
     * Replaces the native container surface for the validated Spirit Leap menu, removing its player
     * inventory and chest slots before drawing the four card quadrants.
     */
    fun renderSpiritLeapScreen(
        graphics: GuiGraphicsExtractor,
        font: Font,
        screenWidth: Int,
        screenHeight: Int,
        screen: AbstractContainerScreen<*>?,
        mouseX: Int,
        mouseY: Int,
    ): Boolean {
        if (!shouldRenderSpiritLeapScreen(screen)) return false
        val cards = leapCards(screen)
        if (cards.isEmpty()) return false
        graphics.nextStratum()
        SpiritLeapPovRenderer.INSTANCE.draw(graphics, screenWidth, screenHeight)
        renderSpiritLeapCards(graphics, font, screenWidth, screenHeight, mouseX, mouseY, cards)
        if (SpiritLeapMenuModule.showMap.value()) {
            val leapMapOn = leapMapShown()
            val drawn = leapMapOn && DungeonRoomOverlayModule.INSTANCE.drawLeapMap(
                graphics, font, screenWidth, leapCardsTop(screenWidth, screenHeight),
                SpiritLeapMenuModule.mapScale.value(),
            )
            val reason = if (!leapMapOn) "hud-map-visible" else if (drawn) "drawn" else "no-live-map"
            if (drawn != leapMapDrawnLast || reason != leapMapReasonLast) {
                leapMapDrawnLast = drawn
                leapMapReasonLast = reason
                SpiritLeapMenuModule.recordEvent(lastClientTick, "LEAP_MAP drawn=$drawn reason=$reason scale=${SpiritLeapMenuModule.mapScale.display()}")
            }
        }
        return true
    }

    internal var leapMapDrawnLast: Boolean? = null
    internal var leapMapReasonLast: String? = null

    internal var leapSkipReasonLast: String? = null

    fun shouldRenderSpiritLeapScreen(screen: AbstractContainerScreen<*>?): Boolean {
        if (screen == null || !SpiritLeapSelection.isLeapMenu(screen.title.string)) return false
        if (!spiritLeapEnabled()) return false
        if (!DungeonContextTracker.inDungeon()) return leapSkipped("not-in-dungeon", screen)
        val client = Minecraft.getInstance()
        if (!client.isSameThread || client.gui.screen() != screen || client.player == null) return false
        val player = client.player ?: return false
        val localName = player.gameProfile.name
        val hasValidMenuHead = SpiritLeapRoster.resolveMenuHeads(spiritLeapMenuHeads(screen), emptyList(), localName)
            .isNotEmpty()
        if (!hasValidMenuHead) return leapSkipped("no-valid-head", screen)
        leapSkipReasonLast = null
        return SpiritLeapMenuModule.shouldRenderLeapCards(true, true, hasValidMenuHead, true)
    }

    /**
     * Direct key action. Only a physical key press in a validated Spirit Leap chest may dispatch a
     * vanilla menu click; callers should invoke this from the client's raw key press hook.
     */
    fun handleSpiritLeapKey(key: String?, dispatcher: ExperimentSolverModule.SlotClickDispatcher?): Boolean {
        if (!spiritLeapEnabled() || !DungeonContextTracker.inDungeon() || key == null || dispatcher == null) return false
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return false
        if (!client.isSameThread || client.player == null) return false
        if (!shouldRenderSpiritLeapScreen(screen)) return false
        val corners = mapOf(
            SpiritLeapSelection.Quadrant.TOP_LEFT to topLeftKey.value(),
            SpiritLeapSelection.Quadrant.TOP_RIGHT to topRightKey.value(),
            SpiritLeapSelection.Quadrant.BOTTOM_LEFT to bottomLeftKey.value(),
            SpiritLeapSelection.Quadrant.BOTTOM_RIGHT to bottomRightKey.value(),
        )
        val classes = mapOf(
            "Archer" to archerKey.value(),
            "Berserk" to berserkKey.value(),
            "Healer" to healerKey.value(),
            "Mage" to mageKey.value(),
            "Tank" to tankKey.value(),
        )
        val mode = if ("CLASS" == leapKeyMode.value()) SpiritLeapSelection.KeyMode.CLASS
            else SpiritLeapSelection.KeyMode.CORNERS
        val target = SpiritLeapSelection.targetForKey(
            true, screen.title.string, key, mode, corners, classes, leapCards(screen), spiritLeapMenuHeads(screen),
        )
        val dispatched = dispatchSpiritLeapTarget(screen.menu, target, dispatcher)
        SpiritLeapMenuModule.recordEvent(
            lastClientTick,
            "LEAP_INPUT type=key mode=$mode mapped=${target.isPresent} " +
                "slot=${target.map { it.containerSlot }.orElse(-1)} dispatched=$dispatched",
        )
        return dispatched
    }

    /** Dispatches a safely mapped teammate card at the configured mouse phase. */
    fun handleSpiritLeapMouseClick(
        screen: AbstractContainerScreen<*>?,
        mouseX: Double,
        mouseY: Double,
        mouseButton: Int,
        dispatcher: ExperimentSolverModule.SlotClickDispatcher?,
    ): Boolean = handleSpiritLeapMouseEvent(
        screen, mouseX, mouseY, mouseButton, SpiritLeapSelection.MousePhase.PRESS, dispatcher,
    )

    /** Handles release-phase leap input when configured, while consuming occupied-card interactions safely. */
    fun handleSpiritLeapMouseRelease(
        screen: AbstractContainerScreen<*>?,
        mouseX: Double,
        mouseY: Double,
        mouseButton: Int,
        dispatcher: ExperimentSolverModule.SlotClickDispatcher?,
    ): Boolean = handleSpiritLeapMouseEvent(
        screen, mouseX, mouseY, mouseButton, SpiritLeapSelection.MousePhase.RELEASE, dispatcher,
    )

    fun clearPuzzleGuidance() {
        puzzleLines = emptyList()
    }

    /** Snapshot used by the packet mixin before Vanilla applies a position correction. */
    fun captureTpMazeCorrectionStart(): Vec3? {
        val client = Minecraft.getInstance()
        val player = client.player ?: return null
        if (!tpMazeCorrectionRoomActive(client) || !client.isSameThread || client.level == null) return null
        return player.position()
    }

    /** Records only a client-thread correction while TP Maze guidance is the selected puzzle. */
    fun onTpMazePositionCorrection(before: Vec3?, packetPosition: Vec3?, packetYaw: Float, packetPitch: Float) {
        val client = Minecraft.getInstance()
        if (before == null || packetPosition == null || !tpMazeCorrectionRoomActive(client)) return
        if (client.isSameThread) {
            val player = client.player ?: return
            val playerBoundsBefore = player.boundingBox.move(before.subtract(player.position()))
            val accepted = puzzleObserver.observeTpMazeCorrection(client, packetPosition, packetYaw, packetPitch, playerBoundsBefore)
            notePuzzleDiagnosticEvent("tp-maze-correction=${if (accepted) "accepted" else "ignored"}")
        }
    }

    /** Forwards a locally observed Boulder target click to display-only route progress tracking. */
    fun observeBoulderClick(position: BlockPos?) {
        if (position == null || !solverEnabled("BOULDER")) return
        val client = Minecraft.getInstance()
        if (client.isSameThread) {
            val accepted = puzzleObserver.observeBoulderClick(client, position)
            notePuzzleDiagnosticEvent("boulder-click=${if (accepted) "accepted" else "ignored"}")
        }
    }

    /** Records one successful main-hand Water Board interaction for the current expected valve. */
    fun observeWaterBoardClick(position: BlockPos?) {
        if (position == null || !solverEnabled("WATER_BOARD")) return
        val client = Minecraft.getInstance()
        if (client.isSameThread) {
            val accepted = puzzleObserver.observeWaterBoardClick(client, position)
            notePuzzleDiagnosticEvent("water-board-click=${if (accepted) "accepted" else "ignored"}")
        }
    }

    /** Set by the Livid world pass every frame; a null anchor means no Livid timer this frame. */
    fun setLividHudLabel(anchor: Vec3?, label: DungeonLividOverlayLabel.Snapshot?) {
        lividHudAnchor = anchor
        lividHudLabel = label
    }

    /** HUD element `livid_timer_labels`: real-font Livid timer projected above the target. */
    fun renderLividHud(graphics: GuiGraphicsExtractor) {
        val anchor = lividHudAnchor ?: return
        val label = lividHudLabel ?: return
        val mc = Minecraft.getInstance()
        ProjectedLabelRenderer.draw(graphics, mc.gameRenderer.mainCamera(), mc.font, anchor,
            label.text, label.colorArgb, DungeonLividOverlayLabel.HUD_SCALE)
    }

    /** Draws current Water Board countdown labels at their projected world positions. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        val client = Minecraft.getInstance()
        if (!client.isSameThread) return
        if (!puzzleFeatureActive()) {
            waterBoardHudVisual = DungeonPuzzleObserver.WaterBoardVisual.empty()
            lastWaterBoardHudRender = "skipped=feature-inactive"
            return
        }
        if (!solverEnabled("WATER_BOARD")) {
            waterBoardHudVisual = DungeonPuzzleObserver.WaterBoardVisual.empty()
            lastWaterBoardHudRender = "skipped=solver-disabled-or-not-dungeon"
            return
        }
        if (client.player == null || client.level == null || client.gameRenderer == null) {
            waterBoardHudVisual = DungeonPuzzleObserver.WaterBoardVisual.empty()
            lastWaterBoardHudRender = "skipped=world-or-renderer-unavailable"
            return
        }
        if (client.gui.hud.isHidden) {
            lastWaterBoardHudRender = "skipped=hud-hidden"
            return
        }
        val water = waterBoardHudVisual
        if (water == null || !water.routeConfirmed()) {
            lastWaterBoardHudRender = "candidates=0 submitted=0 reason=no-confirmed-route"
            return
        }
        val candidates = water.scheduleLabels().size
        var submitted = 0
        val camera = client.gameRenderer.mainCamera()
        for (label in water.scheduleLabels()) {
            if (label == null) continue
            val position = label.position() ?: continue
            val text = label.text() ?: continue
            if (text.isBlank()) continue
            val world = Vec3(position.x() + 0.5, position.y() + 0.5, position.z() + 0.5)
            if (ProjectedLabelRenderer.draw(graphics, camera, client.font, world, text, label.color(), 1.0f))
                submitted++
        }
        lastWaterBoardHudRender = "candidates=$candidates submitted=$submitted"
    }

    /** Draws the remaining route only while every route tile still matches the loaded observation. */
    fun render(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        if (!client.isSameThread) return
        val player = client.player
        val gameRenderer = client.gameRenderer
        if (player == null || client.level == null || gameRenderer == null) {
            waterBoardHudVisual = DungeonPuzzleObserver.WaterBoardVisual.empty()
            lastPuzzleDiagnosticRender = "skipped:world-or-renderer-unavailable"
            return
        }
        waterBoardHudVisual = DungeonPuzzleObserver.WaterBoardVisual.empty()
        val camera = gameRenderer.mainCamera()
        val cameraPosition = camera.position()
        val tracerStart = WorldTracer.startWorld()
        var blazeTargets = -1
        var tpMazeRender = "inactive"
        var boulderTargets = 0
        var ticTacToeTargets = 0
        var visuals = "inactive"
        var icePath = "inactive"
        val iceFill: String
        if (blazeVisualGuidanceActive()) {
            val settings = blazeSettings()
            val blazeFrame = blazeOverlay.render(context, settings)
            blazeTargets = blazeFrame.targetCount()
            if (blazeFrame.targetCount() >= 0 && puzzleTimingActive()) {
                puzzleTimingTracker.onBlazeTrackedTargetCount(
                    blazeFrame.roomName(), blazeFrame.targetCount(), System.nanoTime(),
                    DungeonContextTracker.isMobEspPhase(), true,
                ).ifPresent { showPuzzleCompletion(it) }
            }
            if (settings.shouldSendComplete(blazeFrame) && player.connection != null) {
                geiler.addons.client.chat.OutgoingChat.party("Blaze puzzle solved!")
            }
        } else blazeOverlay.reset()
        if (tpMazeModeActive()) tpMazeRender = renderTpMazeLinks(context, client, cameraPosition, tracerStart)
        if (boulderVisualGuidanceActive()) boulderTargets = renderBoulderTarget(context, client)
        if (solverEnabled("TIC_TAC_TOE")) ticTacToeTargets = renderTicTacToeTarget(context, client)
        if (puzzleFeatureActive()) {
            var snapshot = puzzleObserver.visualSnapshot(client)
            snapshot = DungeonPuzzleObserver.PuzzleVisualSnapshot.of(
                if (DungeonPuzzleSolversModule.waterBoard.value()) snapshot.waterBoard()
                    else DungeonPuzzleObserver.WaterBoardVisual.empty(),
                if (DungeonPuzzleSolversModule.creeperBeams.value()) snapshot.creeperPairs() else emptyList(),
                if (DungeonPuzzleSolversModule.threeWeirdos.value()) snapshot.weirdos() else emptyList(),
                if (DungeonPuzzleSolversModule.quiz.value()) snapshot.quizOptions() else emptyList(),
            )
            waterBoardHudVisual = snapshot.waterBoard()
            DungeonPuzzleVisualRenderer.render(
                context.poseStack(), WorldRenderBuffer.current(), context.submitNodeCollector(), cameraPosition,
                tracerStart, snapshot, puzzleVisualSettings(),
            )
            visuals = "water=${snapshot.waterBoard().orderedUpcomingLevers().size} " +
                "creeper=${snapshot.creeperPairs().size} weirdos=${snapshot.weirdos().size} " +
                "quiz=${snapshot.quizOptions().size}"
        }
        if (puzzleFeatureActive() && solverEnabled("ICE_PATH")) icePath = renderIcePath(context, client)
        if (!client.isSameThread || !solverEnabled("ICE_FILL") || puzzleLines.isEmpty() ||
            "Ice Fill" != puzzleLines.first() || client.player == null || client.level == null || client.gameRenderer == null
        ) {
            lastPuzzleDiagnosticRender = "$PUZZLE_TRACER_DIAGNOSTIC_ORIGIN tttTargets=$ticTacToeTargets " +
                "blazeTargets=$blazeTargets tpMaze=$tpMazeRender boulderTargets=$boulderTargets " +
                "visuals=$visuals iceFill=inactive icePath=$icePath"
            return
        }
        val path = puzzleObserver.iceRenderPath(client)
        val points = path.points()
        iceFill = "points=${points.size} progress=${path.progress()}"
        if (points.size >= 2) {
            val pose = context.poseStack()
            val buffers = WorldRenderBuffer.current()
            for (index in 0 until points.size - 1) {
                val from = points[index]
                val to = points[index + 1]
                val color = DungeonPuzzleSolversModule.iceFillColor.argb()
                val width = if (index == 0) 5.0f else 4.0f
                EspRenderer.renderLine(
                    pose, buffers,
                    from.x - cameraPosition.x(), from.y - cameraPosition.y(), from.z - cameraPosition.z(),
                    to.x - cameraPosition.x(), to.y - cameraPosition.y(), to.z - cameraPosition.z(),
                    color, width, true,
                )
            }
            GeilerAddonsRenderTypes.endBatches(buffers)
        }
        lastPuzzleDiagnosticRender = "$PUZZLE_TRACER_DIAGNOSTIC_ORIGIN tttTargets=$ticTacToeTargets " +
            "blazeTargets=$blazeTargets tpMaze=$tpMazeRender boulderTargets=$boulderTargets " +
            "visuals=$visuals iceFill=$iceFill icePath=$icePath"
    }

    /** Counts nonzero legacy ping events for split diagnostics; the tick clock itself is [ServerTickClock]. */
    fun onServerPingPacket(pingId: Long) {
        val client = Minecraft.getInstance()
        if (!ClientThread.here { onServerPingPacket(pingId) }) return
        if (pingId != 0L && serverPingPacketCount < Long.MAX_VALUE) serverPingPacketCount++
    }

    /** Client-thread callback after the vanilla packet-thread handoff for a block event. */
    fun onPuzzleBlockEvent(packet: ClientboundBlockEventPacket?) {
        if (packet == null || !puzzleTimingActive()) return
        val client = Minecraft.getInstance()
        val level = client.level
        if (!client.isSameThread || client.player == null || level == null || !ClientChunks.isLoaded(level, packet.pos))
            return
        val roomName = puzzleObserver.currentPuzzleRoomDisplayName(client) ?: return
        val local = puzzleObserver.sourceRoomRelativePosition(client, packet.pos) ?: return
        val blockId = BuiltInRegistries.BLOCK.getKey(packet.block).path
        ensurePuzzlePersonalBestsLoaded()
        puzzleTimingTracker.onPuzzleBlockEvent(
            roomName, blockId, local.x, local.y, local.z, System.nanoTime(), DungeonContextTracker.isMobEspPhase(), true,
        ).ifPresent { showPuzzleCompletion(it) }
    }

    /** Client-thread callback for the exact source-observed Creeper Beams block transition. */
    fun onPuzzleBlockChange(
        oldPosition: BlockPos?,
        oldState: BlockState?,
        newPosition: BlockPos?,
        newState: BlockState?,
    ) {
        if (oldPosition == null || newPosition == null || oldState == null || newState == null || oldPosition != newPosition)
            return
        val client = Minecraft.getInstance()
        if (!client.isSameThread || client.player == null || client.level == null) return
        if (solverEnabled("CREEPER_BEAMS")) {
            val recalculated = puzzleObserver.onCreeperBeamBlockUpdate(client, newPosition, oldState, newState)
            if (recalculated) notePuzzleDiagnosticEvent("creeper-beams-block-update=recalculated")
        }
        if (!puzzleTimingActive()) return
        val roomName = puzzleObserver.currentPuzzleRoomDisplayName(client)
        if (roomName != "Creeper Beams") return
        val local = puzzleObserver.sourceRoomRelativePosition(client, newPosition) ?: return
        val oldBlockId = BuiltInRegistries.BLOCK.getKey(oldState.block).path
        val newBlockId = BuiltInRegistries.BLOCK.getKey(newState.block).path
        ensurePuzzlePersonalBestsLoaded()
        puzzleTimingTracker.onPuzzleBlockUpdate(
            roomName, oldBlockId, newBlockId, local.x, local.y, local.z, System.nanoTime(),
            DungeonContextTracker.isMobEspPhase(), true,
        ).ifPresent { showPuzzleCompletion(it) }
    }

    /** Called on the client thread after login/respawn has installed its level. */
    fun onPuzzleLevelLoad() {
        puzzleTimingTracker.onLevelLoad()
        puzzleTimingLevel = Minecraft.getInstance().level
        lastPuzzleTimingRoomIdentity = null
        lastPuzzleMapRefreshTick = Long.MIN_VALUE
        puzzleObserver.reset()
        clearTicTacToeFacing()
        clearPuzzleGuidance()
    }

    /** Reset one visible solver's observations without clearing run-scoped timer/PB state. */
    fun resetPuzzle(solverId: String?) {
        if (solverId == null || solverId !in setOf(
                "WATER_BOARD", "TP_MAZE", "ICE_FILL", "BLAZE", "CREEPER_BEAMS", "THREE_WEIRDOS", "QUIZ",
                "BOULDER", "TIC_TAC_TOE",
            )
        ) return
        puzzleObserver.resetSolver(solverId)
        notePuzzleDiagnosticEvent("manual-reset=$solverId")
        if (solverId == "BLAZE") blazeOverlay.reset()
        val visibleName = when (solverId) {
            "WATER_BOARD" -> "Water Board"
            "TP_MAZE" -> "TP Maze"
            "ICE_FILL" -> "Ice Fill"
            "BLAZE" -> "Blaze"
            "CREEPER_BEAMS" -> "Creeper Beams"
            "THREE_WEIRDOS" -> "Three Weirdos"
            "QUIZ" -> "Quiz"
            "BOULDER" -> "Boulder"
            "TIC_TAC_TOE" -> "Tic Tac Toe"
            else -> ""
        }
        if (puzzleLines.isNotEmpty() && visibleName == puzzleLines.first()) clearPuzzleGuidance()
    }

    /** Resets run-scoped observations from the client disconnect/level load hook. */
    fun reset() {
        notePuzzleDiagnosticEvent("lifecycle-reset=level-load-or-disconnect")
        setPuzzleScanState(Minecraft.getInstance(), "inactive", "Puzzle observation state was reset.")
        SpiritLeapPovRenderer.INSTANCE.close()
        scoreTitles.reset()
        puzzleObserver.reset()
        clearTicTacToeFacing()
        puzzleTimingTracker.onLevelLoad()
        puzzleTimingLevel = null
        lastPuzzleTimingRoomIdentity = null
        blazeOverlay.reset()
        if (splitTracker.running() && runSplitsEnabled()) DungeonRunSplitsModule.INSTANCE.recordReset("session_reset")
        splitTracker.reset()
        splitEntryBuffer.clear()
        lividTracker.reset()
        lividMissingTicks = 0
        publishedLividTarget = null
        maskTimers.reset()
        terminals.reset()
        clearLeapRoster()
        cachedLeapSkinTextures = emptyMap()
        cachedLeapSkinLevel = null
        cachedLeapSkinRefreshTick = Long.MIN_VALUE
        leapArrivalCoalescer.clear()
        incomingLeapCoalescer.clear()
        puzzleLines = emptyList()
        DungeonScorerModule.INSTANCE.clearAlert()
        pendingPartyAnnouncement = null
        pendingProcAlert = null
        pendingLeapSound = false
        wasInDungeon = false
        lastClientTick = 0L
        serverPingPacketCount = 0L
        ServerTickClock.reset()
        lastPuzzleMapRefreshTick = Long.MIN_VALUE
        DungeonRunSplitsModule.INSTANCE.clearSnapshots()
        DungeonLividSolverModule.INSTANCE.clearHudLines()
        DungeonInvincibilityTimerModule.INSTANCE.clearSnapshots()
        DungeonTerminalStatsModule.INSTANCE.clearHudLines()
    }

    /** Apply disconnect resets on the client executor and discard work from an older connection. */
    fun resetAfterDisconnect(disconnectedConnection: ClientPacketListener?, client: Minecraft?) {
        if (client == null) return
        val expectedLevel = client.level
        val resetIfCurrentSession = Runnable {
            if (client.level != expectedLevel && client.level != null) return@Runnable
            val currentConnection = client.connection
            if (currentConnection != null && currentConnection != disconnectedConnection) return@Runnable
            reset()
        }
        ClientThread.run(resetIfCurrentSession)
    }

}

