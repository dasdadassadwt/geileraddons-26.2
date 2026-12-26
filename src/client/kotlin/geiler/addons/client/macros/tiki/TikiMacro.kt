package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.location.TorrhusPresence
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintStore
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.dojo.DojoInputWatch
import geiler.addons.client.macros.dojo.DojoMacro
import geiler.addons.client.macros.failsafe.ExpectedMove
import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.failsafe.FailsafeEvent
import geiler.addons.client.macros.failsafe.FailsafeTracker
import geiler.addons.client.macros.failsafe.FailsafeVerdict
import geiler.addons.client.macros.failsafe.MacroFailsafeHub
import geiler.addons.client.macros.input.InputSwap
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.TeleportDetect
import geiler.addons.client.macros.killer.AreaKillerMacro
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.macros.navigation.PathfindMacro
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.RotationConfig
import geiler.addons.client.performance.PingTracker
import geiler.addons.client.tiki.TikiLobbyState
import geiler.addons.client.tiki.TikiSolver
import geiler.addons.client.tiki.TikiStacks
import geiler.addons.client.tiki.TikiTargetRules
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.util.Util
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Client-thread Tiki hunting macro for Torrhus Canyon (Sneaky, Shrieky and Cheeky Tikis):
 * - Separates hunting known live Tikis ([State.HUNT_NEXT_TIKI]) from exploring unloaded map regions ([State.EXPLORE_MAP]).
 * - Executes recorded transit graphs (curved AOTV Instant Transmission spam, Etherwarp with painted pad variation, and ground walks).
 * - Solves 3-skull puzzles via [TikiPuzzleExecutor] (Huntaxe+Sneak or Empty Hand right-clicks) and executes the exact
 *   Huntaxe -> floor Black Hole -> final Huntaxe capture sequence via [TikiCombatExecutor].
 * - Coordinates with the shared [MacroFailsafeHub] and automatically avoids contested spots / hops lobbies on low density.
 */
object TikiMacro : MacroFailsafeHub.Listener {
    enum class State {
        IDLE,
        HUNT_NEXT_TIKI,
        EXPLORE_MAP,
        TRAVEL_EDGE,
        SOLVE_PUZZLE,
        COMBAT,
        LOBBY_HOP,
        RECOVER,
    }

    interface Settings {
        fun routeName(): String
        fun paintArea(): String
        fun ungrabMouse(): Boolean
        fun allowCameraModules(): Boolean
        fun autoDetectItems(): Boolean
        fun huntaxeSlot(): Int
        fun blackHoleSlot(): Int
        fun teleportSlot(): Int
        fun emptySlot(): Int
        fun instantReach(): Double
        fun etherReach(): Double
        fun spamGapMinMs(): Int
        fun spamGapMaxMs(): Int
        fun curveAimToleranceDeg(): Double
        fun etherGapTicks(): Int
        fun varyEtherPad(): Boolean
        fun rightClickMode(): TikiPuzzleExecutor.RightClickMode
        fun hypixelRule(): Boolean
        fun deployBlackHoleOnWake(): Boolean
        fun maxDamageTwoTap(): Boolean
        fun deployHpPercent(): Double
        fun fastSwapMinMs(): Int
        fun fastSwapMaxMs(): Int
        fun leftCpsMin(): Double
        fun leftCpsMax(): Double
        fun cpsRandomness(): Double
        fun exploreUnloaded(): Boolean
        fun respawnRecheckSec(): Int
        fun playerAvoidRadius(): Double
        fun playerContestCooldownSec(): Int
        fun contentionHopCount(): Int
        fun contentionWindowSec(): Int
        fun lobbyHopEnabled(): Boolean
        fun hopMinTikis(): Int
        fun hopIslandChoice(): String
        fun hopCustomCommand(): String
        fun hopWaitMinMs(): Int
        fun hopWaitMaxMs(): Int
        fun breaks(): TikiSessionBreaks.Plan
        fun sessionLimitMinutes(): Int
        fun showOverlay(): Boolean
        fun showHud(): Boolean
        fun simpleRouteGraph(): Boolean
    }

    private const val SCOUT_REACHED_BLOCKS = 12.0
    private const val ITEM_MISSING_MS = 3_000L
    private const val WORLD_LOAD_MAX_MS = 30_000L
    private const val AWAKENED_TEXT = "Looks like you woke the Tiki up!"

    private lateinit var sharedConfig: AreaKillerConfig
    private var settings: Settings? = null
    private var lastIgnoredKeyLogMs = 0L
    private var initialized = false

    private val inputSwap = InputSwap()
    private val look = LookControl {
        val base = RotationConfig.current().settings
        val player = Minecraft.getInstance().player
        when {
            running && (upLaunch.isActive() || voidRescue.isActive()) -> TikiCurveLogic.aerialRotationSettings(base)
            running && state == State.COMBAT && ::combatExecutor.isInitialized && combatExecutor.isDeployingBlackHole() ->
                TikiCurveLogic.fastChainRotationSettings(base)
            running && state == State.TRAVEL_EDGE && ::curveRunner.isInitialized -> when {
                curveRunner.needsEtherAerialRotation(player) -> TikiCurveLogic.etherAerialRotationSettings(base)
                curveRunner.needsFastAerialRotation(player) -> TikiCurveLogic.aerialRotationSettings(base)
                curveRunner.needsFastChainRotation(player) -> TikiCurveLogic.fastChainRotationSettings(base)
                else -> base
            }
            else -> base
        }
    }
    private val items = ItemSwitcher()
    private val lobby = TikiLobbyState()
    private val contention = TikiContentionTracker()
    private lateinit var curveRunner: TikiCurveRunner
    private val prePlanner = TikiPrePlanner { log(it) }
    private val ownBlackHole = TikiOwnBlackHole()
    private val puzzleExecutor = TikiPuzzleExecutor(ownBlackHole) { log(it) }

    /** The fight started on a predicted wake that the server has not shown yet. */
    private var wakeUnconfirmed = false

    /** The last capture chat, or the start or the last lobby change: no catch for minutes means something is stuck. */
    private var lastCatchMs = 0L
    private var hoppedWithoutCatch = false
    private val breaks = TikiSessionBreaks { Math.random() }
    private var onBreak = false
    private var itemMissingSinceMs = 0L
    private var levelMissingSinceMs = 0L
    private var manaWaitSinceMs = 0L
    private val manaGauge = TikiManaGauge()
    private lateinit var combatExecutor: TikiCombatExecutor
    private val lobbyHopper = TikiLobbyHopper { log(it) }
    private val upLaunch = TikiUpLaunch { log(it) }
    private val voidRescue = TikiVoidRescue { log(it) }
    private val scout = TikiScout()
    private val recovery = TikiRecovery { log(it) }

    @Volatile
    private var running = false
    private var state = State.IDLE
    private var activeGraph: TikiTransitGraph? = null
    private var startLevel: ClientLevel? = null
    private var lastWorldChangeMs = 0L

    private var activeTargetNode: TikiTransitGraph.Node? = null
    private var activeTikiCoord: BlockPos? = null
    private var lockedApproachCoord: BlockPos? = null

    /** The Tiki chosen by the last hunt decision; the macro finishes its route instead of re-ranking mid-way. */
    private var committedTarget: BlockPos? = null
    private var commitSuppressLogMs = 0L
    private var activeRoute: List<TikiTransitGraph.Edge> = emptyList()
    private var travelingToExplore = false
    private var liveCountAtExploreStart = 0
    private var exploreStartedMs = 0L
    private var forceContentionHop = false
    private var recoverStrikes = 0
    private var recoverSinceMs = 0L
    private var firstRecoverMs = 0L
    private var lobbyEnteredMs = 0L
    private var airSettleTicks = 0
    /** Last tick a hunt was running: the empty-lobby hop counts from here. */
    private var lastHuntMs = 0L
    private val spotFailCounts = HashMap<Long, Int>()
    private val spotFailTimestamps = HashMap<Long, Long>()
    private val travelCooldownUntil = HashMap<Long, Long>()
    private val hardBackoffUntil = HashMap<Long, Long>()
    private val recentExploreVantages = ArrayList<Pair<BlockPos, Long>>()
    private var walkInSettleTriedFor: BlockPos? = null
    private var moveBeforePos: Vec3? = null
    private var waitLogTick = 0

    /** When a fight ended by its Tiki despawning (0 = none): the next capture chat within 5 s is that fight's. */
    private var pendingCaptureSinceMs = 0L
    private var pendingCaptureCoord: BlockPos? = null
    private var scanTick = 0
    private val planThrottle = TikiPlanThrottle()
    private var planTickLogMs = 0L

    /** End of the short pause after a capture before the next move is picked. */
    private var decideNotBeforeMs = 0L
    private var offRouteStreak = 0

    // Session & persistent stats callbacks.
    private var sessionStartMs = 0L
    private var sessionHunted = 0
    private var sessionShards = 0
    private var sessionLobbyHops = 0
    private var lastWarning = ""
    private var lastWarningMs = 0L
    private var lastCombatExitMs = 0L
    private var pendingFailsafeLobbyHopReason: String? = null
    private var lastPuzzleAnomalyMs = 0L

    // Optional manual overlay view (even while stopped) controlled via `/ga tiki route show|hide`.
    private var overlayRouteName: String? = null
    private var missingOverlayRoute: String? = null

    @JvmField
    var diagnostics: (String) -> Unit = {}

    @JvmField
    var onStopped: (String) -> Unit = {}

    @JvmField
    var onTikiCaptured: (Int) -> Unit = {}

    private fun log(line: String) = diagnostics(line)

    @JvmStatic
    fun init(config: AreaKillerConfig) {
        if (initialized) return
        initialized = true
        sharedConfig = config
        curveRunner = TikiCurveRunner(config) { log(it) }
        combatExecutor = TikiCombatExecutor(config, ownBlackHole) { log(it) }
        ClientTickEvents.START_CLIENT_TICK.register { tick(it) }
        ClientTickEvents.END_CLIENT_TICK.register { renderOverlay(it) }
    }

    fun bindSettings(provider: Settings) {
        settings = provider
    }

    @JvmStatic
    fun isRunning(): Boolean = running

    /** True during the exact skull right-click tick so HuntingAxeBlocker never swallows the macro's click. */
    @JvmStatic
    fun isClickingSkull(): Boolean = running && state == State.SOLVE_PUZZLE && puzzleExecutor.isClickingSkullNow()

    /** True only during Huntaxe (Block Only) skull right-clicks so only the item-use menu open is cancelled. */
    @JvmStatic
    fun shouldCancelSkullItemUse(): Boolean {
        if (!running || state != State.SOLVE_PUZZLE || !puzzleExecutor.shouldCancelItemUseNow()) return false
        return Minecraft.getInstance().hitResult?.type == HitResult.Type.BLOCK
    }

    /** Hooked from ClientPacketListenerMixin.handleMovePlayer BEFORE vanilla applies the move. */
    @JvmStatic
    fun beforeServerMove() {
        if (!running) return
        moveBeforePos = Minecraft.getInstance().player?.position()
    }

    /** Hooked from ClientPacketListenerMixin.handleMovePlayer AFTER vanilla applies the move. */
    @JvmStatic
    fun afterServerMove() {
        if (!running) {
            moveBeforePos = null
            return
        }
        val before = moveBeforePos ?: return
        moveBeforePos = null
        val after = Minecraft.getInstance().player?.position() ?: return
        if (before.distanceToSqr(after) >= 1.5 * 1.5 && ::curveRunner.isInitialized) {
            curveRunner.onServerTeleportConfirmed(before, after)
        }
    }

    @JvmStatic
    fun sessionMillis(): Long = if (running && sessionStartMs > 0L) Util.getMillis() - sessionStartMs else 0L

    @JvmStatic
    fun sessionHunted(): Int = sessionHunted

    @JvmStatic
    fun sessionShards(): Int = sessionShards

    @JvmStatic
    fun sessionLobbyHops(): Int = sessionLobbyHops

    @JvmStatic
    fun lastWarning(): String = if (Util.getMillis() - lastWarningMs <= 60_000L) lastWarning else ""

    @JvmStatic
    fun lobbySummary(): String = String.format(
        Locale.ROOT,
        "%d live / %d unseen (%.0f%%)",
        lobby.liveSpots().size,
        lobby.unseenSpots().size,
        lobby.exploredFraction() * 100.0,
    )

    @JvmStatic
    fun hudLine(): String? {
        if (!running) return null
        return when (state) {
            State.IDLE -> "Idle"
            State.HUNT_NEXT_TIKI ->
                if (onBreak) "Break (${breaks.remainingMs(Util.getMillis()) / 60_000L + 1} min)" else "Picking next Tiki"
            State.EXPLORE_MAP -> "Exploring map"
            State.TRAVEL_EDGE -> (if (travelingToExplore) "Explore: " else "Hunt: ") + curveRunner.currentPhaseLabel()
            State.SOLVE_PUZZLE -> puzzleExecutor.activeLabel()
            State.COMBAT -> combatExecutor.phaseLabel()
            State.LOBBY_HOP -> lobbyHopper.phaseLabel()
            State.RECOVER -> "Recovering ($recoverStrikes)"
        }
    }

    fun showRouteOverlay(routeName: String?) {
        overlayRouteName = routeName?.let { TikiRouteStore.clean(it) }
    }

    fun start(): Boolean {
        val client = Minecraft.getInstance()
        val player = client.player
        val level = client.level
        val cfg = settings
        if (player == null || level == null || cfg == null) return false
        resolveItems(player, cfg).missing?.let {
            PlayerAlerts.chat("§6[Tiki Macro] §cNot started: no §f$it§c on the hotbar.")
            log("not started: missing item '$it'")
            return false
        }

        val routeKey = TikiRouteStore.clean(cfg.routeName()) ?: TikiRouteStore.DEFAULT_ROUTE
        val graph = TikiRouteStore.get(routeKey) ?: TikiTransitGraph(routeKey)
        if (TikiRouteRecorder.isRecording()) {
            TikiRouteRecorder.stop()
        }
        if (TikiRouteTrainer.isTraining()) {
            TikiRouteTrainer.stop()
        }

        // Strict mutual exclusion with every other macro holding player input.
        AreaKillerMacro.stop("tiki macro started")
        PathfindMacro.stop("tiki macro started")
        DojoMacro.stop("tiki macro started")

        // If started by clicking the toggle inside Click GUI, close the GUI cleanly so Failsafe Engine doesn't stop immediately.
        if (client.gui.screen() != null) {
            client.gui.setScreen(null)
        }

        activeGraph = graph
        missingOverlayRoute = null
        startLevel = level
        val now = Util.getMillis()
        lastWorldChangeMs = now
        running = true
        state = State.HUNT_NEXT_TIKI
        activeTargetNode = null
        activeTikiCoord = null
        lockedApproachCoord = null
        committedTarget = null
        commitSuppressLogMs = 0L
        activeRoute = emptyList()
        travelingToExplore = false
        liveCountAtExploreStart = 0
        exploreStartedMs = 0L
        forceContentionHop = false
        recoverStrikes = 0
        firstRecoverMs = 0L
        airSettleTicks = 0
        lastHuntMs = now
        spotFailCounts.clear()
        travelCooldownUntil.clear()
        hardBackoffUntil.clear()
        recentExploreVantages.clear()
        walkInSettleTriedFor = null
        moveBeforePos = null
        scanTick = 0
        waitLogTick = 0
        pendingCaptureSinceMs = 0L
        pendingCaptureCoord = null
        planThrottle.reset()
        TikiFloorCache.clear()
        TikiLivePlanner.clearJobs()
        TikiLodTerrain.ensureLoadedAsync { log(it) }
        sessionStartMs = now
        sessionHunted = 0
        sessionShards = 0
        sessionLobbyHops = 0
        lastWarning = ""
        lastWarningMs = 0L
        lastCombatExitMs = 0L
        pendingFailsafeLobbyHopReason = null
        lastPuzzleAnomalyMs = 0L
        lastCatchMs = now
        hoppedWithoutCatch = false
        itemMissingSinceMs = 0L
        levelMissingSinceMs = 0L
        manaWaitSinceMs = 0L
        breaks.clear()
        onBreak = false
        contention.clear()
        resetLobbyForCurrentWorld()
        // Scan loaded chunks immediately on tick 0 so nearby live Tikis are detected before any Explore decision!
        scanLobbyAndContention(level, player, cfg, now)

        curveRunner.clear(client)
        prePlanner.clear()
        TikiFloorCache.clear()
        TikiLivePlanner.clearJobs()
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        lobbyHopper.clear()
        items.clear()
        upLaunch.clear()
        voidRescue.clear()
        upLaunch.arm("start", spawnPoint(), now)
        recovery.reset()
        DojoInputWatch.begin(client)
        MacroFailsafeHub.attach("Tiki Macro", this)

        log("START route='$routeKey' nodes=${graph.nodes().size} edges=${graph.edges().size} coords=${TikiCoords.size()} live=${lobby.liveSpots().size} " +
            "stepHeight=${geiler.addons.client.macros.pathing.Terrain.stepHeightFrom(player.maxUpStep().toDouble())}")
        log("pairs loaded=${TikiPairRoutes.count(graph.name)} route='${graph.name}'")
        val modeInfo = if (graph.nodes().isEmpty()) {
            "live 3D teleport planner (no recorded guidelines)"
        } else {
            "live planner + route '§f$routeKey§a' (${graph.nodes().size} nodes, ${graph.edges().size} edges)"
        }
        PlayerAlerts.chat("§6[Tiki Macro] §aStarted using $modeInfo.")
        return true
    }

    @JvmStatic
    @JvmOverloads
    fun stop(reason: String, fromFailsafe: Boolean = false) {
        if (!running) return
        val client = Minecraft.getInstance()
        running = false
        state = State.IDLE
        puzzleExecutor.releaseClick(client)
        curveRunner.clear(client)
        prePlanner.clear()
        TikiFloorCache.clear()
        TikiLivePlanner.clearJobs()
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        lobbyHopper.clear()
        voidRescue.clear()
        inputSwap.release()
        look.release()
        items.clear()
        endCommit("stop")
        activeTargetNode = null
        activeTikiCoord = null
        lockedApproachCoord = null
        activeRoute = emptyList()
        recentExploreVantages.clear()
        walkInSettleTriedFor = null
        moveBeforePos = null
        pendingFailsafeLobbyHopReason = null
        MacroFailsafeHub.detach(this)

        val summary = "reason='$reason' hunted=$sessionHunted shards=$sessionShards hops=$sessionLobbyHops timeMs=${Util.getMillis() - sessionStartMs}"
        log("STOP $summary")
        if (!fromFailsafe) {
            PlayerAlerts.chat("§6[Tiki Macro] §cStopped: §f$reason §7(hunted $sessionHunted)")
        }
        onStopped(reason)
    }

    // ------------------------------------------------------------------ Packet / chat / block callbacks

    override fun isExpectingServerMove(nowMs: Long): Boolean =
        state == State.LOBBY_HOP ||
            nowMs - curveRunner.lastTeleportClickMs <= 950L ||
            nowMs - upLaunch.lastClickMs <= 950L ||
            nowMs - voidRescue.lastClickMs <= 950L ||
            recovery.expectingWarp(nowMs) ||
            nowMs - lastWorldChangeMs <= 2_500L

    override fun isExpectingServerSlotSwap(nowMs: Long): Boolean =
        state == State.LOBBY_HOP || recovery.expectingWarp(nowMs) || nowMs - lastWorldChangeMs <= 2_500L

    override fun onFailsafeFreeze(reason: String) {
        look.release()
        inputSwap.release()
        val client = Minecraft.getInstance()
        if (::combatExecutor.isInitialized) combatExecutor.releaseClicks(client)
        if (::curveRunner.isInitialized) curveRunner.releaseClicks(client)
        SimulatedMouse.release(client, SimulatedMouse.Button.LEFT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        log("failsafe freeze reason=$reason")
    }

    override fun expectedMoveAnchor(nowMs: Long, before: Vec3, after: Vec3): ExpectedMove? {
        if (state == State.LOBBY_HOP || recovery.expectingWarp(nowMs) || nowMs - lastWorldChangeMs <= 2_500L) {
            return null
        }
        // A flight can start while a launch or rescue click is still recent: the landing may belong to either.
        val flight = if (::curveRunner.isInitialized && nowMs - curveRunner.lastTeleportClickMs <= 950L) {
            curveRunner.peekExpectedMove(nowMs, before, after)
        } else {
            null
        }
        return FailsafeTracker.landedMove(
            before.x, before.y, before.z, after.x, after.y, after.z,
            listOfNotNull(upLaunch.expectedMove(nowMs), voidRescue.expectedMove(nowMs), flight), FailsafeConfig.current(),
        )
    }

    override fun isExpectingVelocity(nowMs: Long): Boolean =
        state == State.COMBAT ||
            (lastCombatExitMs > 0L && nowMs - lastCombatExitMs <= 1_500L) ||
            state == State.LOBBY_HOP ||
            recovery.expectingWarp(nowMs) ||
            nowMs - lastWorldChangeMs <= 2_500L

    override fun isExpectingServerTransfer(nowMs: Long): Boolean =
        state == State.LOBBY_HOP || recovery.expectingWarp(nowMs) || nowMs - lastWorldChangeMs <= 2_500L

    override fun isUsingManaAbility(nowMs: Long): Boolean {
        if (!running) return false
        if (upLaunch.isActive() || voidRescue.isActive()) return true
        if (state == State.TRAVEL_EDGE && ::curveRunner.isInitialized) {
            val kind = curveRunner.activeEdge()?.kind
            if (kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN ||
                kind == TikiTransitGraph.EdgeKind.AOTV_HOP ||
                kind == TikiTransitGraph.EdgeKind.ETHERWARP
            ) {
                return true
            }
        }
        return ::curveRunner.isInitialized && nowMs - curveRunner.lastTeleportClickMs <= 1_000L
    }

    override fun activeSpotKey(): Long = activeTikiCoord?.asLong() ?: 0L

    override fun isInSafeSpawnBox(x: Double, y: Double, z: Double): Boolean {
        val sp = spawnPoint()
        return TikiRecoveryRules.inSpawnBox(x, y, z, sp.x, sp.y, sp.z)
    }

    override fun onFailsafeEvent(event: FailsafeEvent) {
        lastWarning = event.detail
        lastWarningMs = Util.getMillis()
        when (event.verdict) {
            FailsafeVerdict.STOP -> stop("failsafe: ${event.detail}", fromFailsafe = true)
            FailsafeVerdict.PAUSE -> onFailsafeFreeze("pause:${event.kind}")
            FailsafeVerdict.LOBBY_HOP -> {
                val cfg = settings
                if (cfg != null && cfg.lobbyHopEnabled()) {
                    pendingFailsafeLobbyHopReason = event.detail
                    log("failsafe scheduled lobby hop: ${event.detail}")
                } else {
                    stop("failsafe (${event.kind}): ${event.detail}", fromFailsafe = true)
                }
            }
            FailsafeVerdict.WARN, FailsafeVerdict.NONE -> Unit
        }
    }

    @JvmStatic
    fun onBlockChange(pos: BlockPos, @Suppress("UNUSED_PARAMETER") newState: BlockState) {
        if (!running) return
        TikiFloorCache.invalidateNear(pos)
        if (state == State.SOLVE_PUZZLE) puzzleExecutor.onBlockChange(pos)
    }

    @JvmStatic
    fun onChatMessage(raw: String?) {
        if (!running || raw.isNullOrBlank()) return
        val plain = ChatText.plain(raw)
        if (plain.contains(AWAKENED_TEXT)) {
            puzzleExecutor.onAwakenedChat()
        }
        if (TikiTargetRules.isCaptureChat(plain)) {
            val shards = TikiTargetRules.extractShardCount(plain)
            sessionHunted++
            lastCatchMs = Util.getMillis()
            hoppedWithoutCatch = false
            sessionShards += shards
            onTikiCaptured(shards)
            log("captured chat shards=$shards totalSession=$sessionHunted")
            // A late message for the fight that already ended must not end the fight now running.
            if (TikiTargetRules.captureChatIsPrevious(Util.getMillis(), pendingCaptureSinceMs)) {
                pendingCaptureSinceMs = 0L
                pendingCaptureCoord = null
                log("capture chat -> previous fight")
                return
            }
        }
        if (state == State.LOBBY_HOP) lobbyHopper.onChatMessage(plain)
        if (TikiTargetRules.isBlackHoleRefusal(plain)) {
            val now = Util.getMillis()
            if (ownBlackHole.refused(now)) {
                val coord = activeTikiCoord
                combatExecutor.onBlackHoleRefused(
                    coord != null && ownBlackHole.isNear(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5, now),
                )
            }
        }
        combatExecutor.onChatMessage(plain)
    }

    // ------------------------------------------------------------------ Main client-thread tick

    private fun tick(client: Minecraft) {
        if (!running) return
        puzzleExecutor.releaseClick(client)
        val cfg = settings ?: return
        val player = client.player
        val level = client.level
        val now = Util.getMillis()
        if (player == null || level == null) {
            // Between two worlds there is neither; only a warp of our own may take that long.
            if (levelMissingSinceMs == 0L) levelMissingSinceMs = now
            val warping = state == State.LOBBY_HOP || recovery.expectingWarp(now)
            if (!warping || now - levelMissingSinceMs > WORLD_LOAD_MAX_MS) stop("disconnected")
            return
        }
        levelMissingSinceMs = 0L
        val fs = FailsafeConfig.current()

        // World change guard: allowed during LOBBY_HOP, stopped otherwise when stopOnWorldChange is enabled.
        if (level !== startLevel) {
            startLevel = level
            lastWorldChangeMs = now
            TeleportDetect.clear()
            TikiItemResolver.clear()
            MacroFailsafeHub.onWorldChanged()
            if (state != State.LOBBY_HOP) {
                if (fs.enabled && fs.stopOnWorldChange && !recovery.expectingWarp(now)) {
                    val ev = FailsafeEvent(FailsafeVerdict.STOP, "WORLD_CHANGE", "Unexpected world change")
                    MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                    stop("unexpected world change", fromFailsafe = true)
                    return
                }
                resetLobbyForCurrentWorld()
            }
        }

        // Death guard.
        if (!player.isAlive && fs.enabled && fs.stopOnDeath) {
            val ev = FailsafeEvent(FailsafeVerdict.STOP, "DEATH", "Player died")
            MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
            stop("player died", fromFailsafe = true)
            return
        }

        // Manual physical key takeover stops cleanly.
        if (fs.enabled && fs.stopOnManualInput) {
            val ignoreMovement = TikiCurveLogic.shouldIgnoreMovementKeys(
                settings?.allowCameraModules() ?: false,
                geiler.addons.client.module.impl.FreecamModule.INSTANCE.isEnabled(),
                geiler.addons.client.module.impl.ThirdPersonCameraModule.INSTANCE.holdingFreeLook(),
            )
            val raw = if (ignoreMovement) DojoInputWatch.pressed(client) else null
            DojoInputWatch.pressed(client, ignoreMovement)?.let { key ->
                stop("manual input ($key)")
                return
            }
            val nowMs = net.minecraft.util.Util.getMillis()
            if (raw != null && nowMs - lastIgnoredKeyLogMs >= 5_000L) {
                lastIgnoredKeyLogMs = nowMs
                log("manual movement key ignored for freecam/freelook key=$raw")
            }
        }

        // Shared Failsafe Engine tick: suppress screen-open during our own LOBBY_HOP (LevelLoadingScreen),
        // ClickGUI startup close grace, and post-world-change load settle.
        val ignoreScreen = TikiLivePlannerLogic.shouldIgnoreScreenOpen(
            inLobbyHop = state == State.LOBBY_HOP || recovery.expectingWarp(now),
            nowMs = now,
            sessionStartMs = sessionStartMs,
            lastWorldChangeMs = lastWorldChangeMs,
        )
        PingTracker.request(client.connection, System.nanoTime())
        MacroFailsafeHub.tick(client, player, level, ignoreScreenOpen = ignoreScreen)
        if (!running) return

        // If a transient rotation/slot snap-back grace window is open, freeze clicks & movement until it resolves.
        val holdClicks = MacroFailsafeHub.isPendingHold()

        // Lobby hopping runs without taking walk/look input.
        if (state == State.LOBBY_HOP) {
            inputSwap.release()
            look.release()
            val hopParams = TikiLobbyHopper.Params(
                islandChoice = cfg.hopIslandChoice(),
                customCommand = cfg.hopCustomCommand(),
                waitBetweenMinMs = cfg.hopWaitMinMs(),
                waitBetweenMaxMs = cfg.hopWaitMaxMs(),
            )
            when (lobbyHopper.tick(client, hopParams)) {
                TikiLobbyHopper.Status.RUNNING -> return
                TikiLobbyHopper.Status.ARRIVED_NEW_LOBBY -> {
                    sessionLobbyHops++
                    lastCatchMs = now
                    forceContentionHop = false
                    recoverStrikes = 0
                    firstRecoverMs = 0L
                    contention.clear()
                    resetLobbyForCurrentWorld()
                    scanLobbyAndContention(level, player, cfg, now)
                    state = State.HUNT_NEXT_TIKI
                    upLaunch.arm("new lobby", spawnPoint(), now)
                    log("new Torrhus lobby ready; resuming hunt (live=${lobby.liveSpots().size} unseen=${lobby.unseenSpots().size})")
                    return
                }
                TikiLobbyHopper.Status.FAILED -> {
                    val ev = FailsafeEvent(FailsafeVerdict.STOP, "LOBBY_HOP_FAILED", "Failed to hop into a fresh Torrhus lobby")
                    MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                    stop("lobby hop failed", fromFailsafe = true)
                    return
                }
            }
        }

        // Not on Torrhus? Trigger a lobby hop into Torrhus if enabled, otherwise stop safely.
        if (!TorrhusPresence.isPresent()) {
            if (cfg.lobbyHopEnabled()) {
                beginLobbyHop(client, "not in Torrhus Canyon")
            } else {
                stop("left Torrhus Canyon")
            }
            return
        }

        // WP-2D: Same-world Torrhus bounding-box + hard Y-floor/ceiling guard (catches floating check platforms).
        if (fs.enabled && fs.outOfBoundsGuard && !recovery.expectingWarp(now) && now - lastWorldChangeMs > 2_500L) {
            val coords = nonSkippedCoords().second
            if (!TikiRecoveryRules.isWithinTorrhusBounds(player.x, player.y, player.z, coords)) {
                onFailsafeFreeze("out_of_bounds")
                val ev = FailsafeEvent(
                    FailsafeVerdict.STOP,
                    "out_of_bounds",
                    String.format(Locale.ROOT, "player outside Torrhus bounds (%.1f, %.1f, %.1f)", player.x, player.y, player.z),
                )
                MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                stop("out of Torrhus bounds", fromFailsafe = true)
                return
            }
        }

        if (state != State.COMBAT && !checkProgress(client, cfg, now)) return

        val walk = inputSwap.attach(player)
        if (holdClicks) {
            look.release()
            walk.stand(false)
            walk.sneak(false)
            combatExecutor.releaseClicks(client)
            return
        }

        // Cooperative failsafe LOBBY_HOP (e.g., Scheduled Reboot / Game Update / stalker escalation):
        // respects active combat & pending capture deferral before hopping.
        val failsafeHopWhy = pendingFailsafeLobbyHopReason
        if (failsafeHopWhy != null && state != State.COMBAT) {
            val resolvedForHop = resolveItems(player, cfg)
            if (TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(pendingCaptureSinceMs, now)) {
                holdCalmlyForPendingCapture(player, resolvedForHop)
                return
            }
            pendingFailsafeLobbyHopReason = null
            if (cfg.lobbyHopEnabled()) {
                beginLobbyHop(client, "failsafe: $failsafeHopWhy")
            } else {
                stop("failsafe: $failsafeHopWhy", fromFailsafe = true)
            }
            return
        }
        items.tick(player)

        // Periodic lobby scan + player-contention check.
        if (++scanTick % 5 == 0) {
            scanLobbyAndContention(level, player, cfg, now)
            if (forceContentionHop && cfg.lobbyHopEnabled() && state != State.COMBAT) {
                beginLobbyHop(client, "repeated player contention")
                return
            }
        }

        val painted: PaintedArea? = cfg.paintArea().takeIf { it.isNotBlank() }?.let { PaintStore.get(it) }
        var resolved = resolveItems(player, cfg)
        if (!checkItems(resolved, now)) return
        MacroFailsafeHub.freshMana()?.let { manaGauge.observe(it.current, curveRunner.teleportUnits) }
        // Never Etherwarp out of the spawn: the warp there is refused. Straight up with Instant Transmission instead.
        val spawn = spawnPoint()
        if (resolved.travel.canInstant && TikiRecoveryRules.inSpawnBox(player.x, player.y, player.z, spawn.x, spawn.y, spawn.z)) {
            resolved = resolved.copy(travel = resolved.travel.copy(canEther = false))
        }
        if (recovery.arrivedFromWarp(player)) upLaunch.arm("warp", spawn, now)
        if ((state == State.HUNT_NEXT_TIKI || state == State.EXPLORE_MAP) &&
            upLaunch.tick(client, player, level, walk, look, items, resolved.travel, holdClicks, now)
        ) {
            return
        }

        if (pauses(player, walk, cfg, now)) return

        if (state == State.SOLVE_PUZZLE || state == State.COMBAT || (state == State.TRAVEL_EDGE && !travelingToExplore)) {
            lastHuntMs = now
        }

        when (state) {
            State.HUNT_NEXT_TIKI, State.EXPLORE_MAP -> {
                // Never freeze dead-still if a pre-plan is ready or airborne; allow only subtle pre-turning jitter otherwise.
                if (now < decideNotBeforeMs && player.onGround() && prePlanner.previewPlan() == null) {
                    walk.stand(false)
                    return
                }
                if (ownTeleportUnderWay(now)) {
                    walk.stand(false)
                    return
                }
                val decideStart = System.nanoTime()
                tickDecideNext(client, player, level, painted, cfg, resolved, now)
                val decideMs = (System.nanoTime() - decideStart) / 1_000_000L
                if (decideMs > 20L && now - planTickLogMs >= 500L) {
                    planTickLogMs = now
                    log("plan tick ms=$decideMs phase=${planThrottle.phase} idx=${planThrottle.index}")
                }
                if (state != State.HUNT_NEXT_TIKI && state != State.EXPLORE_MAP) {
                    planThrottle.planFound()
                    if (state != State.LOBBY_HOP) recovery.planFound(player)
                }
            }
            State.TRAVEL_EDGE -> tickTravel(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            State.SOLVE_PUZZLE -> tickSolvePuzzle(client, player, level, walk, cfg, resolved, holdClicks, now)
            State.COMBAT -> tickCombat(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            State.RECOVER -> tickRecover(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            State.IDLE, State.LOBBY_HOP -> Unit
        }
    }

    private fun tickDecideNext(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        cfg: Settings,
        resolved: ResolvedItems,
        now: Long,
    ) {
        val graph = activeGraph
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
        val liveSpots = lobby.liveSpots()
        val unseenSpots = lobby.unseenSpots()
        val neverSeen = if (cfg.exploreUnloaded()) lobby.neverSeenSpots().size else 0
        val fullyExplored = neverSeen == 0
        // Everything seen once: the side of the island nobody has watched for longest is where a Tiki may be back.
        val scoutSpots = when {
            !cfg.exploreUnloaded() -> emptyList()
            unseenSpots.isNotEmpty() -> unseenSpots
            else -> lobby.longestUnwatched { x, y, z -> ClientChunks.isLoaded(level, BlockPos(x, y, z)) }
        }

        val allLiveCoords = liveSpots.map { BlockPos(it[0], it[1], it[2]) }
        val loadedLive = allLiveCoords.filter { level.isLoaded(it) }
        val freshLoaded = loadedLive.filter { now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
        val notHardBackedOff = loadedLive.filter { now >= (hardBackoffUntil[it.asLong()] ?: 0L) }
        val hasOtherTarget = allLiveCoords.any { it !in loadedLive || now >= (hardBackoffUntil[it.asLong()] ?: 0L) } ||
            (cfg.exploreUnloaded() && unseenSpots.isNotEmpty())
        val activeLoaded = TikiDecideLogic.selectActiveLoadedTargets(freshLoaded, notHardBackedOff, loadedLive, hasOtherTarget)
            .sortedBy { player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }

        if (!player.onGround() && activeLoaded.any {
                player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) <= 7.0 * 7.0
            } && airSettleTicks < 10
        ) {
            inputSwap.attach(player).stand(false)
            airSettleTicks++
            return
        }
        if (player.onGround()) airSettleTicks = 0

        fun withClusterBonus(coord: BlockPos, rawPlan: TikiLivePlanner.LivePlan): TikiLivePlanner.LivePlan {
            val nearbyLive = loadedLive.count { other -> other != coord && other.distSqr(coord) <= 38.0 * 38.0 }
            val clusterBonus = min(0.24, nearbyLive * 0.08)
            return if (clusterBonus > 0.0) {
                rawPlan.copy(option = rawPlan.option.copy(clusterBonus = clusterBonus))
            } else {
                rawPlan
            }
        }

        // One shared planning budget for the whole decide step; a saved cursor resumes where it ran out.
        val planDeadline = TikiRouteRepairLogic.deadlineAfterMs(TikiPlanThrottle.TICK_BUDGET_MS)
        val planPos = player.position()
        planThrottle.observe(loadedLive.size, scoutSpots.size, planPos.x, planPos.y, planPos.z)
        val backoffActive = planThrottle.backingOff(now)
        fun budgetOut(phase: Int, idx: Int) = TikiRouteRepairLogic.expired(planDeadline) && !planThrottle.isStuck(phase, idx)

        // Nearby Tiki wins: a loaded, live, off-cooldown Tiki within 8 blocks that has a plan is taken before any ranking.
        val reqSneakLos = cfg.rightClickMode() == TikiPuzzleExecutor.RightClickMode.HUNTAXE_SNEAK
        val nearby = activeLoaded.filter { c ->
            now >= (travelCooldownUntil[c.asLong()] ?: 0L) &&
                lobby.statusOf(c.x, c.y, c.z) == TikiLobbyState.SpotStatus.LIVE &&
                (committedTarget == null || committedTarget == c || TikiLivePlanner.canReachTikiSkulls(level, player, c, reqSneakLos))
        }
        if (nearby.isNotEmpty()) {
            val dists = nearby.map { planPos.distanceTo(Vec3(it.x + 0.5, it.y + 1.5, it.z + 0.5)) }
            val tried = HashSet<Int>()
            while (true) {
                val pick = TikiDecideLogic.pickNearbyTarget(dists, TikiDecideLogic.NEARBY_MAX_DIST, tried)
                if (pick < 0) break
                tried.add(pick)
                val coord = nearby[pick]
                if (planThrottle.isFailed(coord.asLong(), TikiPlanThrottle.PHASE_NEARBY, now)) continue
                val rawPlan = TikiLivePlanner.planDirectToTiki(level, player, region, coord, resolved.travel, sharedConfig, planDeadline)
                    ?: TikiLivePlanner.planToTiki(level, player, region, graph, coord, resolved.travel, sharedConfig, deadlineNanos = planDeadline)
                if (rawPlan == null) {
                    if (!TikiRouteRepairLogic.expired(planDeadline)) planThrottle.markFailed(coord.asLong(), TikiPlanThrottle.PHASE_NEARBY, now)
                    continue
                }
                log("HUNT nearby-first tiki=${coord.x},${coord.y},${coord.z} dist=${fmt(dists[pick])}")
                beginLoadedHunt(client, player, graph, coord, withClusterBonus(coord, rawPlan), activeLoaded, emptyList(), "nearby", resolved, now)
                return
            }
        }

        // Fast-consume full-path pre-plan BEFORE PHASE_DIRECT so zero-latency post-kill dispatch never burns 12ms scanning!
        if (committedTarget == null && !forceContentionHop) {
            prePlanner.consumeReady(level, player, lobby, travelCooldownUntil, now, region, resolved.travel.instantReach, resolved.travel.etherReach)?.let { prep ->
                beginLoadedHunt(
                    client, player, graph, prep.tikiCoord, prep.plan, activeLoaded, emptyList(), "preplanned", resolved, now,
                    note = "[preplanned ${prep.computeMs}ms ${prep.candidatesEvaluated}cand] ",
                )
                return
            }
        }

        // Pass 1: fast direct scan (in-reach, walk/fall/aotv_hop, 1-hop EW, 1-hop front-ledge EW+walk) across ALL loaded live Tikis
        // so clearly visible 1-click Tikis are NEVER skipped behind multi-hop detours or prematurely dropped by a lobby hop!
        var bestDirect: Pair<BlockPos, TikiLivePlanner.LivePlan>? = null
        val directStart = if (backoffActive) -1 else planThrottle.startIndex(TikiPlanThrottle.PHASE_DIRECT)
        if (directStart >= 0) {
            for (i in directStart until activeLoaded.size) {
                if (budgetOut(TikiPlanThrottle.PHASE_DIRECT, i)) {
                    if (bestDirect != null) break
                    planThrottle.save(TikiPlanThrottle.PHASE_DIRECT, i)
                    return
                }
                val coord = activeLoaded[i]
                if (planThrottle.isFailed(coord.asLong(), TikiPlanThrottle.PHASE_DIRECT, now)) continue
                val callDeadline = planThrottle.deadlineFor(TikiPlanThrottle.PHASE_DIRECT, i, planDeadline)
                val rawPlan = TikiLivePlanner.planDirectToTiki(level, player, region, coord, resolved.travel, sharedConfig, callDeadline)
                if (rawPlan == null) {
                    if (TikiRouteRepairLogic.expired(callDeadline)) {
                        if (bestDirect != null) break
                        if (cutOff(TikiPlanThrottle.PHASE_DIRECT, i, coord.asLong(), now)) continue
                        return
                    }
                    planThrottle.markFailed(coord.asLong(), TikiPlanThrottle.PHASE_DIRECT, now)
                    continue
                }
                val plan = withClusterBonus(coord, rawPlan)
                if (plan.option.mode == TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH) {
                    bestDirect = coord to plan
                    break
                }
                val curBest = bestDirect
                if (curBest == null) {
                    bestDirect = coord to plan
                } else {
                    val chosen = TikiLivePlannerLogic.pickBestTarget(listOf(curBest.second.option, plan.option))
                    if (chosen === plan.option) bestDirect = coord to plan
                }
            }
        }

        val nearestLoadedDist = activeLoaded.minOfOrNull {
            player.position().distanceTo(Vec3(it.x + 0.5, it.y + 1.5, it.z + 0.5))
        } ?: Double.POSITIVE_INFINITY
        val hasDirectNearby = bestDirect != null && (
            bestDirect.second.option.mode == TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH ||
                bestDirect.second.option.distanceBlocks <= 42.0
            )
        val blockHop = TikiLivePlannerLogic.shouldBlockLobbyHop(
            liveSpots.size,
            cfg.hopMinTikis().coerceAtLeast(0),
            nearestLoadedDist,
            hasDirectNearby,
            now - lobbyEnteredMs,
            neverSeen,
        )

        // Lobby hop on repeated player contention, or low live Tiki density once explored & settled (never mid-capture or near live Tikis!).
        if (cfg.lobbyHopEnabled() && (forceContentionHop || (fullyExplored && !blockHop))) {
            if (!forceContentionHop && TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(pendingCaptureSinceMs, now)) {
                holdCalmlyForPendingCapture(player, resolved)
                return
            }
            val why = if (forceContentionHop) "repeated player contention" else "low density (${liveSpots.size} live <= ${cfg.hopMinTikis()})"
            beginLobbyHop(client, why)
            return
        }

        // A stalled route (recover, missed skull LOS, yield) retries the same Tiki before any re-ranking.
        if (committedTarget != null &&
            tryResumeCommit(client, player, level, graph, region, resolved, activeLoaded, loadedLive.size, now, planDeadline)
        ) {
            return
        }

        // Priority 1: HUNT known LOADED LIVE Tikis via unified physics-verified multi-modal pathfinder.
        if (!backoffActive && liveSpots.isNotEmpty()) {
            val evaluatedDbg = ArrayList<String>(4)
            var bestLive: Pair<BlockPos, TikiLivePlanner.LivePlan>? = bestDirect
            if (bestDirect != null) {
                evaluatedDbg.add("${bestDirect.first.x},${bestDirect.first.y},${bestDirect.first.z}:${bestDirect.second.option.label}(${fmt(bestDirect.second.option.costSeconds)}s)")
            }
            if (bestLive != null &&
                bestLive.second.option.mode == TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1 &&
                bestLive.second.option.distanceBlocks > 44.0
            ) {
                // Only an upgrade that fits this tick: the direct warp is taken now either way.
                TikiLivePlanner.planToTiki(
                    level, player, region, graph, bestLive.first, resolved.travel, sharedConfig, deadlineNanos = planDeadline, resume = false,
                )?.let { upgraded ->
                    bestLive = bestLive.first to withClusterBonus(bestLive.first, upgraded)
                }
            }
            if (bestLive?.second?.option?.mode != TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH) {
                val multiCandidates = when {
                    bestDirect == null -> activeLoaded.take(10)
                    bestDirect.second.option.distanceBlocks > 22.0 -> activeLoaded.filter { it != bestDirect.first }.take(6)
                    else -> {
                        val thresholdSq = max(0.0, bestDirect.second.option.distanceBlocks - 18.0).let { it * it }
                        activeLoaded
                            .filter { it != bestDirect.first && player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) < thresholdSq }
                            .take(3)
                    }
                }
                val multiStart = planThrottle.startIndex(TikiPlanThrottle.PHASE_MULTI)
                if (multiStart >= 0) for (idx in multiStart until multiCandidates.size) {
                    if (budgetOut(TikiPlanThrottle.PHASE_MULTI, idx)) {
                        if (bestLive != null && idx >= 2) break
                        if (bestLive == null) {
                            planThrottle.save(TikiPlanThrottle.PHASE_MULTI, idx)
                            return
                        }
                    }
                    val coord = multiCandidates[idx]
                    if (planThrottle.isFailed(coord.asLong(), TikiPlanThrottle.PHASE_MULTI, now)) continue
                    val callDeadline = planThrottle.deadlineFor(TikiPlanThrottle.PHASE_MULTI, idx, planDeadline)
                    val rawPlan = TikiLivePlanner.planToTiki(level, player, region, graph, coord, resolved.travel, sharedConfig, deadlineNanos = callDeadline)
                    if (rawPlan == null) {
                        if (TikiRouteRepairLogic.expired(callDeadline)) {
                            if (bestLive != null) continue
                            if (cutOff(TikiPlanThrottle.PHASE_MULTI, idx, coord.asLong(), now)) continue
                            return
                        }
                        planThrottle.markFailed(coord.asLong(), TikiPlanThrottle.PHASE_MULTI, now)
                        continue
                    }
                    val plan = withClusterBonus(coord, rawPlan)
                    if (evaluatedDbg.size < 4) {
                        evaluatedDbg.add("${coord.x},${coord.y},${coord.z}:${plan.option.label}(${fmt(plan.option.costSeconds)}s)")
                    }
                    val curBest = bestLive
                    if (curBest == null) {
                        bestLive = coord to plan
                    } else {
                        val chosen = TikiLivePlannerLogic.pickBestTarget(listOf(curBest.second.option, plan.option))
                        if (chosen === plan.option) bestLive = coord to plan
                    }
                }
            }

            if (bestLive != null) {
                beginLoadedHunt(client, player, graph, bestLive.first, bestLive.second, activeLoaded, evaluatedDbg, "hunt", resolved, now)
                return
            } else if (loadedLive.isNotEmpty() && ++waitLogTick % 20 == 1) {
                log("HUNT no-plan loadedLive=${loadedLive.size} nearest=${fmt(nearestLoadedDist)}")
            }

            // Priority 1.5: Approach remembered UNLOADED LIVE Tikis with target locking (prevents two-way ping-pong!).
            recentExploreVantages.removeAll { now - it.second > 15_000L }
            val recentFloors = recentExploreVantages.map { it.first }
            val unloadedLive = allLiveCoords
                .filter { !level.isLoaded(it) }
                .sortedBy { player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
            val freshUnloaded = unloadedLive.filter { now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
            val locked = lockedApproachCoord?.takeIf { c -> c in freshUnloaded }
            val approachTargets = if (locked != null) {
                listOf(locked) + freshUnloaded.filter { it != locked }
            } else {
                freshUnloaded
            }
            val approachList = approachTargets.take(4)
            val approachStart = planThrottle.startIndex(TikiPlanThrottle.PHASE_APPROACH)
            if (approachStart >= 0) for (i in approachStart until approachList.size) {
                if (budgetOut(TikiPlanThrottle.PHASE_APPROACH, i)) {
                    planThrottle.save(TikiPlanThrottle.PHASE_APPROACH, i)
                    return
                }
                val remoteLive = approachList[i]
                if (planThrottle.isFailed(remoteLive.asLong(), TikiPlanThrottle.PHASE_APPROACH, now)) continue
                val callDeadline = planThrottle.deadlineFor(TikiPlanThrottle.PHASE_APPROACH, i, planDeadline)
                val plan = planApproach(level, player, region, graph, remoteLive, resolved, recentFloors, callDeadline)
                if (plan != null && plan.option.edges.isNotEmpty()) {
                    beginApproach(client, graph, remoteLive, plan, loadedLive.size, now, locked == remoteLive)
                    return
                }
                if (TikiRouteRepairLogic.expired(callDeadline)) {
                    if (cutOff(TikiPlanThrottle.PHASE_APPROACH, i, remoteLive.asLong(), now)) continue
                    return
                }
                planThrottle.markFailed(remoteLive.asLong(), TikiPlanThrottle.PHASE_APPROACH, now)
            }
            lockedApproachCoord = null
        }

        // Nothing to hunt and nothing to approach: after 20 s of that, another lobby is faster than more scouting.
        if (!backoffActive && TikiLivePlannerLogic.shouldLobbyHopEmpty(
                cfg.lobbyHopEnabled(), now - lobbyEnteredMs, liveSpots.isEmpty(), neverSeen, now - lastHuntMs,
            )
        ) {
            if (TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(pendingCaptureSinceMs, now)) {
                holdCalmlyForPendingCapture(player, resolved)
                return
            }
            beginLobbyHop(client, "no hunt for ${(now - lastHuntMs) / 1_000L} s (live=${liveSpots.size} unseen=${unseenSpots.size})")
            return
        }

        // Priority 2 (separate mode): fly to the side of the island that is not loaded.
        if (!backoffActive && scoutSpots.isNotEmpty()) {
            var goal = scout.goal(player.x, player.z, scoutSpots) ?: return
            if (hypot(goal.x - player.x, goal.z - player.z) < SCOUT_REACHED_BLOCKS) {
                scout.reached()
                goal = scout.goal(player.x, player.z, scoutSpots) ?: return
            }
            val goalSpots = goal.spots.map { BlockPos(it[0], it[1], it[2]) }
            var plan: TikiLivePlanner.LivePlan? = null
            if (planThrottle.startIndex(TikiPlanThrottle.PHASE_ORBIT) >= 0) {
                if (budgetOut(TikiPlanThrottle.PHASE_ORBIT, 0)) {
                    planThrottle.save(TikiPlanThrottle.PHASE_ORBIT, 0)
                    return
                }
                val callDeadline = planThrottle.deadlineFor(TikiPlanThrottle.PHASE_ORBIT, 0, planDeadline)
                plan = TikiPrePlanner.planScoutFlight(level, player, region, resolved.travel, goal.x, goal.z, callDeadline)
                if (plan == null && TikiRouteRepairLogic.expired(callDeadline) && !cutOff(TikiPlanThrottle.PHASE_ORBIT, 0, null, now)) {
                    return
                }
            }
            if (plan == null && planThrottle.startIndex(TikiPlanThrottle.PHASE_CLUSTER) >= 0) {
                if (budgetOut(TikiPlanThrottle.PHASE_CLUSTER, 0)) {
                    planThrottle.save(TikiPlanThrottle.PHASE_CLUSTER, 0)
                    return
                }
                recentExploreVantages.removeAll { now - it.second > 15_000L }
                val callDeadline = planThrottle.deadlineFor(TikiPlanThrottle.PHASE_CLUSTER, 0, planDeadline)
                plan = TikiLivePlanner.planToExplore(
                    level, player, region, graph, goalSpots, resolved.travel, sharedConfig,
                    recentExploreVantages.map { it.first }, callDeadline,
                )
                if (plan == null && TikiRouteRepairLogic.expired(callDeadline) && !cutOff(TikiPlanThrottle.PHASE_CLUSTER, 0, null, now)) {
                    return
                }
            }
            if (plan != null && plan.option.edges.isNotEmpty()) {
                activeTikiCoord = null
                activeTargetNode = null
                activeRoute = plan.option.edges
                travelingToExplore = true
                liveCountAtExploreStart = loadedLive.size
                exploreStartedMs = now
                curveRunner.start(graph, plan.option.edges, client, null, plan.syntheticNodes, endMidAir = true)
                state = State.TRAVEL_EDGE
                log(
                    "scout goal=${goal.x.toInt()},${goal.z.toInt()} spots=${goal.spots.size} side=${goal.side} unseen=${unseenSpots.size} " +
                        "mode=${plan.option.label} cost=${fmt(plan.option.costSeconds)}s",
                )
                return
            }
            scout.legFailed()
        }

        // While there is somewhere to scout, it is retried quickly instead of backing off to 2 s.
        if (!backoffActive) {
            val waitMs = planThrottle.noPlan(now, if (scoutSpots.isNotEmpty()) TikiPlanThrottle.BACKOFF_FIRST_MS else TikiPlanThrottle.BACKOFF_MAX_MS)
            log("plan backoff ms=$waitMs reason=no-plan")
        }
        state = State.HUNT_NEXT_TIKI
        if (++waitLogTick % 40 == 1) log("WAIT waiting for Tiki respawns (live=${liveSpots.size} unseen=${unseenSpots.size})")
        recover(client, player, level, region, graph, resolved, liveSpots.isNotEmpty() || scoutSpots.isNotEmpty(), now)
    }

    /**
     * Saves the planning cursor at a candidate the deadline cut off. True when that candidate was cut off too often and
     * is dropped instead ([TikiPlanThrottle.STUCK_LIMIT]), so the pass goes on rather than retrying it every tick.
     */
    private fun cutOff(phase: Int, idx: Int, coord: Long?, now: Long): Boolean {
        planThrottle.save(phase, idx)
        // A planner call that still finished a tier is making headway (it resumes there): only a dead loop is dropped.
        if (!planThrottle.overStuckLimit(phase, idx) || TikiLivePlanner.consumeProgress()) return false
        if (coord != null) planThrottle.markFailed(coord, phase, now)
        log("plan drop stuck phase=$phase idx=$idx")
        return true
    }

    /** No plan from here: straight up, back to a known place, one warp to the spawn, then another lobby. */
    private fun recover(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        graph: TikiTransitGraph?,
        resolved: ResolvedItems,
        spotsLeft: Boolean,
        now: Long,
    ) {
        when (recovery.next(level, player, spotsLeft, resolved.travel, now)) {
            TikiRecoveryRules.Action.NONE -> Unit
            TikiRecoveryRules.Action.LAUNCH_UP -> upLaunch.arm("stuck", null, now)
            TikiRecoveryRules.Action.GO_KNOWN -> {
                val plan = recovery.planBack(level, player, region, graph, resolved.travel) ?: return
                activeTikiCoord = null
                activeTargetNode = null
                activeRoute = plan.option.edges
                travelingToExplore = true
                liveCountAtExploreStart = lobby.liveSpots().count { level.isLoaded(BlockPos(it[0], it[1], it[2])) }
                exploreStartedMs = now
                curveRunner.start(graph, plan.option.edges, client, null, plan.syntheticNodes, endMidAir = true)
                state = State.TRAVEL_EDGE
            }
            TikiRecoveryRules.Action.WARP -> PlayerAlerts.command("warp ${TikiLobbyHopperRules.TORRHUS_WARP_TARGET}")
            TikiRecoveryRules.Action.LOBBY_HOP ->
                if (settings?.lobbyHopEnabled() == true) beginLobbyHop(client, "no plan after warp")
        }
    }

    /** False when the run was ended or moved to another lobby because nothing was caught for minutes. */
    private fun checkProgress(client: Minecraft, cfg: Settings, now: Long): Boolean {
        when (TikiGuardRules.noCatchAction(now - lastCatchMs, hoppedWithoutCatch, cfg.lobbyHopEnabled())) {
            TikiGuardRules.NoCatchAction.NONE -> return true
            TikiGuardRules.NoCatchAction.HOP -> {
                hoppedWithoutCatch = true
                log("watchdog no catch for ${(now - lastCatchMs) / 1000}s state=$state -> lobby hop")
                beginLobbyHop(client, "no catch for 3 minutes")
            }
            TikiGuardRules.NoCatchAction.STOP -> {
                val detail = "no Tiki caught for ${(now - lastCatchMs) / 60_000} minutes"
                MacroFailsafeHub.deliverAlert(FailsafeEvent(FailsafeVerdict.STOP, "tiki_no_catch", detail), "Tiki Macro")
                stop(detail, fromFailsafe = true)
            }
        }
        return false
    }

    /** True while a break runs or the session limit ended the run; both wait until nothing is under way. */
    private fun pauses(player: LocalPlayer, walk: geiler.addons.client.macros.input.WalkInput, cfg: Settings, now: Long): Boolean {
        val idle = (state == State.HUNT_NEXT_TIKI || state == State.EXPLORE_MAP) && player.onGround() &&
            committedTarget == null && pendingCaptureSinceMs == 0L
        if (idle && TikiSessionBreaks.limitReached(now - sessionStartMs, cfg.sessionLimitMinutes())) {
            stop("session limit of ${cfg.sessionLimitMinutes()} minutes reached")
            return true
        }
        val pausing = breaks.tick(cfg.breaks(), now, idle)
        if (pausing != onBreak) {
            onBreak = pausing
            log(if (pausing) "break start ms=${breaks.remainingMs(now)}" else "break end")
            if (pausing) {
                prePlanner.clear()
                look.release()
            }
        }
        if (!pausing) return false
        state = State.HUNT_NEXT_TIKI
        lastCatchMs = now
        lastHuntMs = now
        walk.stand(false)
        walk.sneak(false)
        return true
    }

    /** False when an item the macro needs has been gone for longer than an inventory update takes. */
    private fun checkItems(resolved: ResolvedItems, now: Long): Boolean {
        val missing = resolved.missing
        if (missing == null) {
            itemMissingSinceMs = 0L
            return true
        }
        if (itemMissingSinceMs == 0L) itemMissingSinceMs = now
        if (now - itemMissingSinceMs < ITEM_MISSING_MS) return true
        val detail = "no $missing on the hotbar"
        MacroFailsafeHub.deliverAlert(FailsafeEvent(FailsafeVerdict.STOP, "tiki_item_missing", detail), "Tiki Macro")
        stop(detail, fromFailsafe = true)
        return false
    }

    /** Waits on the ground until the next flight can be paid for, instead of running dry in the air. */
    private fun waitsForMana(player: LocalPlayer, resolved: ResolvedItems, now: Long): Boolean {
        val mana = MacroFailsafeHub.freshMana()
        val units = curveRunner.takeoffUnits(player, resolved.travel.instantReach)
        if (mana == null || units == 0) {
            manaWaitSinceMs = 0L
            return false
        }
        val need = manaGauge.need(units)
        val waited = if (manaWaitSinceMs == 0L) 0L else now - manaWaitSinceMs
        if (!TikiGuardRules.waitForMana(mana.current, mana.max, need, waited)) {
            // A wait that ran out stays run out until this flight has started.
            if (waited < TikiGuardRules.MANA_WAIT_MAX_MS) manaWaitSinceMs = 0L
            return false
        }
        if (manaWaitSinceMs == 0L) {
            manaWaitSinceMs = now
            log("mana wait before takeoff mana=${mana.current}/${mana.max} need=$need units=$units")
        }
        return true
    }

    // ------------------------------------------------------------------ Committed target

    private fun startCommit(coord: BlockPos, via: String) {
        val old = committedTarget
        if (old != null && old != coord) endCommit("superseded")
        if (committedTarget != coord) log("commit target=${coord.x},${coord.y},${coord.z} via=$via")
        committedTarget = coord
        if (lockedApproachCoord != coord) lockedApproachCoord = null
    }

    private fun endCommit(reason: String) {
        val c = committedTarget ?: return
        committedTarget = null
        lockedApproachCoord = null
        commitSuppressLogMs = 0L
        log("commit end target=${c.x},${c.y},${c.z} reason=$reason")
    }

    /** One line per 2 s at most: a switch or yield was blocked because the committed route is unfinished. */
    private fun logCommitSuppressed(what: String, now: Long) {
        val c = committedTarget ?: return
        if (now - commitSuppressLogMs < 2_000L) return
        commitSuppressLogMs = now
        log("commit suppressed $what target=${c.x},${c.y},${c.z} edgesLeft=${curveRunner.remainingEdges().size}")
    }

    private fun planApproach(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        remoteLive: BlockPos,
        resolved: ResolvedItems,
        recentFloors: List<BlockPos>,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): TikiLivePlanner.LivePlan? {
        val lodPlan = if (TikiLodTerrain.isAvailable()) {
            TikiLivePlanner.planApproachUnloadedWithLod(level, player, region, remoteLive, resolved.travel, deadlineNanos)
        } else {
            null
        }
        return lodPlan ?: TikiLivePlanner.planToExplore(level, player, region, graph, listOf(remoteLive), resolved.travel, sharedConfig, recentFloors, deadlineNanos)
    }

    private fun beginApproach(
        client: Minecraft,
        graph: TikiTransitGraph?,
        remoteLive: BlockPos,
        plan: TikiLivePlanner.LivePlan,
        loadedLiveCount: Int,
        now: Long,
        resumed: Boolean,
    ) {
        startCommit(remoteLive, "approach-live")
        lockedApproachCoord = remoteLive
        activeTikiCoord = remoteLive
        activeTargetNode = graph?.nodeForTiki(remoteLive.x, remoteLive.y, remoteLive.z)
        activeRoute = plan.option.edges
        travelingToExplore = true
        liveCountAtExploreStart = loadedLiveCount
        exploreStartedMs = now
        curveRunner.start(graph, plan.option.edges, client, null, plan.syntheticNodes)
        state = State.TRAVEL_EDGE
        log("APPROACH-LIVE mode=${plan.option.label} toward=${remoteLive.x},${remoteLive.y},${remoteLive.z} locked=${lockedApproachCoord == remoteLive} resumed=$resumed cost=${fmt(plan.option.costSeconds)}s")
    }

    private fun beginLoadedHunt(
        client: Minecraft,
        player: LocalPlayer,
        graph: TikiTransitGraph?,
        coord: BlockPos,
        plan: TikiLivePlanner.LivePlan,
        activeLoaded: List<BlockPos>,
        evaluatedDbg: List<String>,
        via: String,
        resolved: ResolvedItems,
        now: Long,
        note: String = "",
    ) {
        lastHuntMs = now
        activeTikiCoord = coord
        activeTargetNode = graph?.nodeForTiki(coord.x, coord.y, coord.z)
        activeRoute = plan.option.edges
        travelingToExplore = false
        lockedApproachCoord = null
        walkInSettleTriedFor = null
        if (plan.option.mode == TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH || plan.option.edges.isEmpty()) {
            endCommit("reached")
            puzzleExecutor.start(coord)
            prePlanner.start(player.position(), coord, activeLoaded, now)
            state = State.SOLVE_PUZZLE
            log("HUNT in-reach tiki=${coord.x},${coord.y},${coord.z} -> SOLVE_PUZZLE")
            return
        }
        val lastEdge = plan.option.edges.lastOrNull()
        val chosenFloor = if (lastEdge != null && lastEdge.kind == TikiTransitGraph.EdgeKind.ETHERWARP) {
            BlockPos(lastEdge.targetFloorX, lastEdge.targetFloorY, lastEdge.targetFloorZ)
        } else {
            BlockPos.containing(plan.option.targetPos.x, plan.option.targetPos.y - 0.5, plan.option.targetPos.z)
        }
        TikiTerrainProbes.recordTikiLanding(coord, chosenFloor)
        curveRunner.start(graph, plan.option.edges, client, coord, plan.syntheticNodes)
        // Also when the plan starts with a walk: the item is then in hand at the takeoff.
        val teleports = plan.option.edges.any { it.kind != TikiTransitGraph.EdgeKind.WALK && it.kind != TikiTransitGraph.EdgeKind.FALL }
        if (teleports && resolved.travel.teleportSlot in 0..8) {
            items.want(player, resolved.travel.teleportSlot, resolved.travel.switchMinMs, resolved.travel.switchMaxMs)
        }
        state = State.TRAVEL_EDGE
        startCommit(coord, via)
        log("HUNT ${note}mode=${plan.option.label} tiki=${coord.x},${coord.y},${coord.z} edges=${plan.option.edges.size} cost=${fmt(plan.option.costSeconds)}s dist=${fmt(plan.option.distanceBlocks)}" + TikiLivePlannerLogic.describePlanProfile(plan.option.label, plan.option.edges))
        if (evaluatedDbg.isNotEmpty()) {
            log("HUNT-DBG target=${coord.x},${coord.y},${coord.z} winners=[${evaluatedDbg.joinToString("; ")}]")
        }
    }

    /** Re-plans the committed Tiki first; false (commit ended) means the caller falls back to the normal ranking. */
    private fun tryResumeCommit(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        graph: TikiTransitGraph?,
        region: GateArea,
        resolved: ResolvedItems,
        activeLoaded: List<BlockPos>,
        loadedLiveCount: Int,
        now: Long,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): Boolean {
        val c = committedTarget ?: return false
        val key = c.asLong()
        val live = lobby.statusOf(c.x, c.y, c.z) == TikiLobbyState.SpotStatus.LIVE
        val onCooldown = now < (travelCooldownUntil[key] ?: 0L)
        val fails = spotFailCounts[key] ?: 0
        if (!TikiLivePlannerLogic.shouldRetryCommittedTarget(live, onCooldown, fails)) {
            endCommit(if (!live) "not-live" else "backoff")
            return false
        }
        if (level.isLoaded(c)) {
            val plan = TikiLivePlanner.planToTiki(
                level, player, region, graph, c, resolved.travel, sharedConfig, deadlineNanos = deadlineNanos,
            )
            if (plan == null) {
                if (TikiRouteRepairLogic.expired(deadlineNanos) && TikiLivePlanner.consumeTimedOut()) return true
                endCommit("no-plan")
                return false
            }
            log("commit retry target=${c.x},${c.y},${c.z} loaded=true fails=$fails mode=${plan.option.label}")
            beginLoadedHunt(client, player, graph, c, plan, activeLoaded, emptyList(), "retry", resolved, now)
            return true
        }
        recentExploreVantages.removeAll { now - it.second > 15_000L }
        val plan = planApproach(level, player, region, graph, c, resolved, recentExploreVantages.map { it.first }, deadlineNanos)
        if (plan == null || plan.option.edges.isEmpty()) {
            endCommit("no-plan")
            return false
        }
        log("commit retry target=${c.x},${c.y},${c.z} loaded=false fails=$fails mode=${plan.option.label}")
        beginApproach(client, graph, c, plan, loadedLiveCount, now, true)
        return true
    }

    private fun tickTravel(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        walk: geiler.addons.client.macros.input.WalkInput,
        cfg: Settings,
        resolved: ResolvedItems,
        holdClicks: Boolean,
        now: Long,
    ) {
        // Separated Exploration -> Hunt handoff: yield IMMEDIATELY (even mid-air!) the moment a live Tiki loads in reach!
        val reqSneakLos = cfg.rightClickMode() == TikiPuzzleExecutor.RightClickMode.HUNTAXE_SNEAK
        if (travelingToExplore && scanTick % 5 == 0 && now - exploreStartedMs >= 600L) {
            val currentLoadedLive = lobby.liveSpots().map { BlockPos(it[0], it[1], it[2]) }.filter { level.isLoaded(it) }
            val hasNewLive = currentLoadedLive.size > liveCountAtExploreStart
            val hasDirectLive = !hasNewLive && currentLoadedLive.any { bp ->
                if (player.position().distanceToSqr(bp.x + 0.5, bp.y + 1.5, bp.z + 0.5) > 54.0 * 54.0) return@any false
                if (TikiLivePlanner.canReachTikiSkulls(level, player, bp, reqSneakLos)) return@any true
                resolved.travel.canEther && TikiLivePlanner.findEtherwarpLandingForTiki(
                    level,
                    player,
                    GateArea.create(IntArray(0), IntArray(0), 0, null, painted),
                    player.position(),
                    bp,
                    resolved.travel.etherReach,
                ) != null
            }
            val committed = committedTarget
            val committedLoaded = committed != null && level.isLoaded(committed)
            if ((hasNewLive || hasDirectLive) && committed != null && !committedLoaded) {
                logCommitSuppressed("yield", now)
            }
            val wantYield = TikiLivePlannerLogic.shouldYieldCommittedApproach(committed != null, committedLoaded, hasNewLive, hasDirectLive)
            if (wantYield) {
                val airborne = !player.onGround()
                if (airborne) {
                    val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
                    val deadline = TikiRouteRepairLogic.deadlineAfterMs(6L)
                    val yieldCandidates = (if (committedLoaded) listOfNotNull(committed) else currentLoadedLive)
                        .filter { now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
                        .sortedBy { player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
                        .take(3)
                    var replacement: Pair<BlockPos, TikiLivePlanner.LivePlan>? = null
                    for (cand in yieldCandidates) {
                        if (TikiRouteRepairLogic.expired(deadline)) break
                        val p = TikiLivePlanner.planDirectToTiki(level, player, region, cand, resolved.travel, sharedConfig, deadline)
                            ?: TikiLivePlanner.planToTiki(level, player, region, activeGraph, cand, resolved.travel, sharedConfig, deadlineNanos = deadline)
                        if (p != null) {
                            replacement = cand to p
                            break
                        }
                    }
                    if (TikiLivePlannerLogic.shouldYieldExploreLeg(true, true, replacement != null) && replacement != null) {
                        log("explore yielded mid-air with verified plan -> ${replacement.first.x},${replacement.first.y},${replacement.first.z} mode=${replacement.second.option.label}")
                        beginLoadedHunt(client, player, activeGraph, replacement.first, replacement.second, currentLoadedLive, emptyList(), "air-yield", resolved, now)
                        return
                    }
                } else if (TikiLivePlannerLogic.shouldYieldExploreLeg(false, true, false)) {
                    log("explore yielded to loaded live Tiki air=false (loadedLive=${currentLoadedLive.size} was=$liveCountAtExploreStart direct=$hasDirectLive)")
                    curveRunner.clear(client)
                    state = State.HUNT_NEXT_TIKI
                    tickDecideNext(client, player, level, painted, cfg, resolved, now)
                    return
                }
            }
        }

        // Opportunistic mid-route Tiki switch: if grounded right next to or on the same platform as a different LIVE Tiki, take it now!
        val coord = activeTikiCoord
        if (!travelingToExplore && coord != null && player.onGround() && scanTick % 4 == 0) {
            val distCur = player.position().distanceTo(Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5))
            val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
            for (c in lobby.liveSpots()) {
                val other = BlockPos(c[0], c[1], c[2])
                if (other == coord || !level.isLoaded(other)) continue
                if (now < (travelCooldownUntil[other.asLong()] ?: 0L)) continue
                if (lobby.statusOf(other.x, other.y, other.z) != TikiLobbyState.SpotStatus.LIVE) continue
                val inReach = TikiLivePlanner.canReachTikiSkulls(level, player, other, reqSneakLos)
                val distOther = player.position().distanceTo(Vec3(other.x + 0.5, other.y + 1.5, other.z + 0.5))
                val samePlatform = kotlin.math.abs(player.y - (other.y + 1.0)) <= 2.2
                if (!TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(
                        distOther, distCur, inReach, samePlatform,
                        committedTarget != null, curveRunner.remainingEdges().size,
                    )
                ) {
                    if (committedTarget != null && TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(distOther, distCur, inReach, samePlatform)) {
                        logCommitSuppressed("switch->${other.x},${other.y},${other.z}", now)
                    }
                    continue
                }
                if (inReach) {
                    endCommit("switched")
                    curveRunner.clear(client)
                    activeTikiCoord = other
                    activeTargetNode = activeGraph?.nodeForTiki(other.x, other.y, other.z)
                    walkInSettleTriedFor = null
                    puzzleExecutor.start(other)
                    val otherLoaded = lobby.liveSpots()
                        .map { BlockPos(it[0], it[1], it[2]) }
                        .filter { it != other && level.isLoaded(it) && now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
                    prePlanner.start(player.position(), other, otherLoaded, now)
                    state = State.SOLVE_PUZZLE
                    log("opportunistic switch -> in-reach live tiki ${other.x},${other.y},${other.z}")
                    return
                }
                val walkPlan = TikiLivePlanner.planLocalWalkIn(level, player, region, other, sharedConfig)
                if (walkPlan != null) {
                    startCommit(other, "opportunistic")
                    activeTikiCoord = other
                    activeTargetNode = activeGraph?.nodeForTiki(other.x, other.y, other.z)
                    walkInSettleTriedFor = null
                    curveRunner.start(activeGraph, walkPlan.option.edges, client, other, walkPlan.syntheticNodes)
                    log("opportunistic switch -> same-platform live tiki ${other.x},${other.y},${other.z} (dist=${fmt(distOther)})")
                    return
                }
            }
        }

        // If our target Tiki became contested or vanished while traveling, pivot cleanly once on ground.
        if (!travelingToExplore && coord != null && player.onGround()) {
            val st = lobby.statusOf(coord.x, coord.y, coord.z)
            if (st == TikiLobbyState.SpotStatus.CONTESTED || st == TikiLobbyState.SpotStatus.EMPTY) {
                log("travel abort: target ${coord.x},${coord.y},${coord.z} became $st")
                endCommit(st.name.lowercase(Locale.ROOT))
                curveRunner.clear(client)
                state = State.HUNT_NEXT_TIKI
                return
            }
        }

        if (waitsForMana(player, resolved, now)) {
            walk.stand(false)
            walk.sneak(false)
            return
        }
        val status = curveRunner.tick(client, player, level, painted, walk, look, items, resolved.travel, holdClicks)
        when (status) {
            TikiCurveRunner.Status.RUNNING -> Unit
            TikiCurveRunner.Status.ARRIVED -> {
                val midAirExploreEnd = travelingToExplore && !player.onGround()
                if (!midAirExploreEnd) look.release() // never freeze staring at empty sky on mid-air explore handover
                offRouteStreak = 0
                recoverStrikes = 0
                firstRecoverMs = 0L
                if (travelingToExplore) {
                    TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(player.x, player.y, player.z))?.let { floor ->
                        recentExploreVantages.add(floor to now)
                        if (recentExploreVantages.size > 10) recentExploreVantages.removeAt(0)
                    }
                }
                val pos = activeTikiCoord ?: activeTargetNode?.takeIf { it.hasTiki }?.let { BlockPos(it.tikiX, it.tikiY, it.tikiZ) }
                if (pos != null && !travelingToExplore) {
                    val live = isSpotLive(level, pos)
                    lobby.observe(pos.x, pos.y, pos.z, live, now)
                    if (live && lobby.statusOf(pos.x, pos.y, pos.z) == TikiLobbyState.SpotStatus.LIVE) {
                        if (TikiLivePlanner.canReachTikiSkulls(level, player, pos, reqSneakLos)) {
                            activeTikiCoord = pos
                            walkInSettleTriedFor = null
                            puzzleExecutor.start(pos)
                            val otherLoaded = lobby.liveSpots()
                                .map { BlockPos(it[0], it[1], it[2]) }
                                .filter { it != pos && level.isLoaded(it) && now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
                            prePlanner.start(player.position(), pos, otherLoaded, now)
                            state = State.SOLVE_PUZZLE
                            tickSolvePuzzle(client, player, level, walk, cfg, resolved, holdClicks, now)
                            return
                        }
                        val dist = player.position().distanceTo(Vec3(pos.x + 0.5, pos.y + 1.5, pos.z + 0.5))
                        if (dist <= 12.5 && walkInSettleTriedFor != pos) {
                            val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
                            val walkPlan = TikiLivePlanner.planLocalWalkIn(level, player, region, pos, sharedConfig)
                            if (walkPlan != null) {
                                walkInSettleTriedFor = pos
                                activeTikiCoord = pos
                                curveRunner.start(activeGraph, walkPlan.option.edges, client, pos, walkPlan.syntheticNodes)
                                state = State.TRAVEL_EDGE
                                log("arrived near tiki dist=${fmt(dist)} at=${pos.x},${pos.y},${pos.z} -> local walk-in settle")
                                return
                            }
                        }
                        // Never hide real live Tikis from lobby density via markContested! Use local travel backoff only.
                        val fails = (spotFailCounts[pos.asLong()] ?: 0) + 1
                        spotFailCounts[pos.asLong()] = fails
                        if (fails >= 2) {
                            travelCooldownUntil[pos.asLong()] = now + 10_000L
                            hardBackoffUntil[pos.asLong()] = now + TikiDecideLogic.HARD_BACKOFF_MS
                            spotFailCounts.remove(pos.asLong())
                            log("arrived without skull LOS dist=${fmt(dist)} at=${pos.x},${pos.y},${pos.z} -> travel backoff 10s (fails=$fails)")
                        } else {
                            log("arrived without skull LOS dist=${fmt(dist)} at=${pos.x},${pos.y},${pos.z} -> re-planning")
                        }
                    }
                }
                state = State.HUNT_NEXT_TIKI
                if (midAirExploreEnd) {
                    tickDecideNext(client, player, level, painted, cfg, resolved, now)
                    if (state == State.HUNT_NEXT_TIKI && !player.onGround()) {
                        val center = TikiLivePlannerLogic.computeIslandCenter(nonSkippedCoords().second)
                        look.lookAt(Vec3(center.x, (player.y - 14.0).coerceAtLeast(130.0), center.z))
                    }
                }
            }
            TikiCurveRunner.Status.FAILED -> {
                val offRoute = curveRunner.consumeOffRoute()
                curveRunner.clear(client)
                if (travelingToExplore) scout.legFailed()
                if (offRoute && ++offRouteStreak <= 3) {
                    // Count off-route aborts on the same target so 2 failures within 15 s back off immediately.
                    if (!travelingToExplore) {
                        (activeTikiCoord ?: committedTarget)?.let { recordSpotTravelFailure(it, now, "off-route") }
                    }
                    state = State.HUNT_NEXT_TIKI
                    return
                }
                if (recoverStrikes == 0) firstRecoverMs = now
                recoverStrikes++
                recoverSinceMs = now
                voidRescue.clear()
                state = State.RECOVER
                log("travel failed; entering RECOVER strike=$recoverStrikes")
            }
        }
    }

    private fun stepBackgroundPrePlanner(
        player: LocalPlayer,
        level: ClientLevel,
        cfg: Settings,
        resolved: ResolvedItems,
        excludeCoord: BlockPos?,
        now: Long,
    ) {
        val loadedLive = lobby.liveSpots()
            .map { BlockPos(it[0], it[1], it[2]) }
            .filter { it != excludeCoord && level.isLoaded(it) && now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
        if (loadedLive.isEmpty()) return
        if (!prePlanner.isBusy() && prePlanner.previewPlan() == null) {
            prePlanner.start(player.position(), excludeCoord, loadedLive, now)
        }
        val painted = cfg.paintArea().takeIf { it.isNotBlank() }?.let { PaintStore.get(it) }
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
        prePlanner.step(level, player, region, activeGraph, resolved.travel, sharedConfig, loadedLive, budgetMs = 4L)
    }

    private fun tickSolvePuzzle(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        walk: geiler.addons.client.macros.input.WalkInput,
        cfg: Settings,
        resolved: ResolvedItems,
        holdClicks: Boolean,
        now: Long,
    ) {
        val coord = activeTikiCoord ?: run {
            state = State.HUNT_NEXT_TIKI
            return
        }
        endCommit("reached")
        if (lobby.statusOf(coord.x, coord.y, coord.z) == TikiLobbyState.SpotStatus.CONTESTED) {
            log("puzzle left: another player hunts ${coord.x},${coord.y},${coord.z}")
            puzzleExecutor.clear()
            walk.stand(false)
            walk.sneak(false)
            state = State.HUNT_NEXT_TIKI
            return
        }
        stepBackgroundPrePlanner(player, level, cfg, resolved, coord, now)
        val params = TikiPuzzleExecutor.Params(
            rightClickMode = cfg.rightClickMode(),
            huntaxeSlot = resolved.huntaxeSlot,
            safeEmptySlot = resolved.safeEmptySlot,
            switchMinMs = cfg.fastSwapMinMs(),
            switchMaxMs = cfg.fastSwapMaxMs(),
            rule = if (cfg.hypixelRule()) TikiSolver.Rule.WIKI else TikiSolver.Rule.OBSERVED,
            blackHoleSlot = resolved.blackHoleSlot,
        )
        val status = puzzleExecutor.tick(client, player, level, walk, look, items, params, holdClicks)
        when (status) {
            TikiPuzzleExecutor.Status.SOLVING -> Unit
            TikiPuzzleExecutor.Status.AWAKENED, TikiPuzzleExecutor.Status.PREDICTED -> {
                val preDeployedBh = puzzleExecutor.wasBlackHolePreDeployed(coord, now)
                wakeUnconfirmed = status == TikiPuzzleExecutor.Status.PREDICTED
                if (!wakeUnconfirmed) confirmWake(coord, now)
                combatExecutor.start(coord, cfg.deployBlackHoleOnWake(), preDeployedBh, puzzleExecutor.aimPoint)
                state = State.COMBAT
                log("puzzle solved -> COMBAT at=${coord.x},${coord.y},${coord.z} bhOnWake=${cfg.deployBlackHoleOnWake()} preDeployedBh=$preDeployedBh predicted=$wakeUnconfirmed")
                val painted = cfg.paintArea().takeIf { it.isNotBlank() }?.let { PaintStore.get(it) }
                tickCombat(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            }
            TikiPuzzleExecutor.Status.MISSING -> {
                puzzleExecutor.clear()
                spotFailCounts.remove(coord.asLong())
                lobby.observe(coord.x, coord.y, coord.z, false, now)
                state = State.HUNT_NEXT_TIKI
            }
            TikiPuzzleExecutor.Status.OBSTRUCTED -> {
                puzzleExecutor.clear()
                val fails = (spotFailCounts[coord.asLong()] ?: 0) + 1
                spotFailCounts[coord.asLong()] = fails
                if (fails >= 2) {
                    travelCooldownUntil[coord.asLong()] = now + 10_000L
                    hardBackoffUntil[coord.asLong()] = now + TikiDecideLogic.HARD_BACKOFF_MS
                    spotFailCounts.remove(coord.asLong())
                    log("puzzle obstructed twice at=${coord.x},${coord.y},${coord.z} -> travel backoff 10s")
                } else {
                    log("puzzle obstructed at=${coord.x},${coord.y},${coord.z} -> re-planning clearer vantage")
                }
                state = State.HUNT_NEXT_TIKI
            }
            TikiPuzzleExecutor.Status.FAILED -> {
                puzzleExecutor.clear()
                spotFailCounts.remove(coord.asLong())
                travelCooldownUntil[coord.asLong()] = now + 12_000L
                hardBackoffUntil[coord.asLong()] = now + TikiDecideLogic.HARD_BACKOFF_MS
                state = State.HUNT_NEXT_TIKI
            }
            TikiPuzzleExecutor.Status.ANOMALY -> {
                val detail = puzzleExecutor.lastAnomalyDetail().ifEmpty { "unresponsive puzzle skull" }
                puzzleExecutor.clear()
                look.release()
                if (lastPuzzleAnomalyMs > 0L && now - lastPuzzleAnomalyMs <= 60_000L) {
                    val ev = FailsafeEvent(FailsafeVerdict.STOP, "tiki_puzzle_unresponsive", "$detail (2nd in 60s)")
                    MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                    stop("failsafe: ${ev.detail}", fromFailsafe = true)
                    return
                }
                lastPuzzleAnomalyMs = now
                travelCooldownUntil[coord.asLong()] = now + 30_000L
                hardBackoffUntil[coord.asLong()] = now + 30_000L
                val ev = FailsafeEvent(FailsafeVerdict.WARN, "tiki_puzzle_unresponsive", "$detail — backing off spot 30s")
                MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                state = State.HUNT_NEXT_TIKI
            }
        }
    }

    private fun confirmWake(coord: BlockPos, now: Long) {
        wakeUnconfirmed = false
        puzzleExecutor.clear()
        spotFailCounts.remove(coord.asLong())
        lobby.markWoken(coord.x, coord.y, coord.z, now)
    }

    private fun tickCombat(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        walk: geiler.addons.client.macros.input.WalkInput,
        cfg: Settings,
        resolved: ResolvedItems,
        holdClicks: Boolean,
        now: Long,
    ) {
        val coord = activeTikiCoord
        if (wakeUnconfirmed && coord != null) {
            when (puzzleExecutor.checkWake(level, now)) {
                TikiPuzzleExecutor.WakeCheck.PENDING -> Unit
                TikiPuzzleExecutor.WakeCheck.CONFIRMED -> confirmWake(coord, now)
                TikiPuzzleExecutor.WakeCheck.MISPREDICTED -> {
                    wakeUnconfirmed = false
                    puzzleExecutor.resume(combatExecutor.hasPlacedBlackHole(), now)
                    combatExecutor.clear(client)
                    state = State.SOLVE_PUZZLE
                    log("mispredicted wake at=${coord.x},${coord.y},${coord.z} -> back to the skulls")
                    tickSolvePuzzle(client, player, level, walk, cfg, resolved, holdClicks, now)
                    return
                }
            }
        }
        endCommit("combat")
        stepBackgroundPrePlanner(player, level, cfg, resolved, coord, now)
        val params = TikiCombatExecutor.Params(
            huntaxeSlot = resolved.huntaxeSlot,
            blackHoleSlot = resolved.blackHoleSlot,
            deployBlackHoleOnWake = cfg.deployBlackHoleOnWake(),
            maxDamageTwoTap = cfg.maxDamageTwoTap(),
            deployHpPercent = cfg.deployHpPercent(),
            fastSwapMinMs = cfg.fastSwapMinMs(),
            fastSwapMaxMs = cfg.fastSwapMaxMs(),
            leftCpsMin = cfg.leftCpsMin(),
            leftCpsMax = cfg.leftCpsMax(),
            cpsRandomness = cfg.cpsRandomness(),
        )
        when (combatExecutor.tick(client, player, level, painted, walk, look, items, params, holdClicks, prePlanner.previewFirstAimPoint(player, activeGraph))) {
            TikiCombatExecutor.Status.FIGHTING -> {
                lastCombatExitMs = now
            }
            TikiCombatExecutor.Status.CAPTURED -> {
                lastCombatExitMs = now
                val byDespawn = combatExecutor.endedByDespawn()
                pendingCaptureSinceMs = if (byDespawn) now else 0L
                pendingCaptureCoord = if (byDespawn) coord else null
                combatExecutor.clear(client)
                if (coord != null) {
                    spotFailCounts.remove(coord.asLong())
                    lobby.observe(coord.x, coord.y, coord.z, false, now)
                }
                decideNotBeforeMs = if (prePlanner.previewPlan() != null) 0L
                else now + TikiMoveRules.reactionPauseMs(java.util.concurrent.ThreadLocalRandom.current().nextDouble())
                state = State.HUNT_NEXT_TIKI
                if (decideNotBeforeMs <= now) {
                    tickDecideNext(client, player, level, painted, cfg, resolved, now)
                    if (state == State.TRAVEL_EDGE) {
                        planThrottle.planFound()
                        recovery.planFound(player)
                        tickTravel(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
                    }
                }
            }
            TikiCombatExecutor.Status.CONTESTED -> {
                lastCombatExitMs = now
                combatExecutor.clear(client)
                if (coord != null) {
                    val cd = cfg.playerContestCooldownSec() * 1_000L
                    lobby.markContested(coord.x, coord.y, coord.z, now + cd, now)
                }
                recordContention(cfg, now)
                state = State.HUNT_NEXT_TIKI
            }
            TikiCombatExecutor.Status.FAILED -> {
                lastCombatExitMs = now
                combatExecutor.clear(client)
                if (coord != null) lobby.markContested(coord.x, coord.y, coord.z, now + 15_000L, now)
                state = State.HUNT_NEXT_TIKI
            }
            TikiCombatExecutor.Status.ANOMALY -> {
                lastCombatExitMs = now
                val kind = combatExecutor.lastAnomalyKind().ifEmpty { "tiki_combat_anomaly" }
                val detail = combatExecutor.lastAnomalyDetail().ifEmpty { "combat entity anomaly" }
                combatExecutor.clear(client)
                look.release()
                inputSwap.release()
                val fs = FailsafeConfig.current()
                if (fs.stopOnTikiAnomaly) {
                    val ev = FailsafeEvent(FailsafeVerdict.STOP, kind, detail)
                    MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                    stop("failsafe: $detail", fromFailsafe = true)
                    return
                }
                val ev = FailsafeEvent(FailsafeVerdict.WARN, kind, detail)
                MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                if (coord != null) lobby.markContested(coord.x, coord.y, coord.z, now + 30_000L, now)
                state = State.HUNT_NEXT_TIKI
            }
        }
    }

    private fun tickRecover(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        walk: geiler.addons.client.macros.input.WalkInput,
        cfg: Settings,
        resolved: ResolvedItems,
        holdClicks: Boolean,
        now: Long,
    ) {
        // Active airborne void/fall rescue AND high-ground ridge-climb recovery (Y >= 152, 360 deg sight).
        if (voidRescue.tick(client, player, level, painted, walk, look, items, resolved.travel, activeTikiCoord, recoverSinceMs, holdClicks, now, recoverStrikes)) {
            return
        }
        val ridgeClimbed = voidRescue.consumeRidgeClimbed()
        walk.stand(false)
        walk.sneak(false)
        if (recoverStrikes >= 8 && firstRecoverMs > 0L && now - firstRecoverMs >= 12_000L) {
            val allLiveOnCooldown = lobby.liveSpots().isEmpty() || lobby.liveSpots().all { c ->
                now < (travelCooldownUntil[BlockPos(c[0], c[1], c[2]).asLong()] ?: 0L)
            }
            recoverStrikes = 0
            firstRecoverMs = 0L
            if (cfg.lobbyHopEnabled() && allLiveOnCooldown) {
                beginLobbyHop(client, "repeated travel recovery failures")
                return
            } else if (!cfg.lobbyHopEnabled()) {
                val ev = FailsafeEvent(FailsafeVerdict.STOP, "TRAVEL_STUCK", "Could not recover onto Tiki route after 8 attempts")
                MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                stop("travel recovery failed", fromFailsafe = true)
                return
            }
        }
        activeTikiCoord?.let { c ->
            if (!recordSpotTravelFailure(c, now, "recover strike=$recoverStrikes")) {
                log("recover ready (climbed=$ridgeClimbed); re-planning closest Tiki (strike=$recoverStrikes)")
            }
        }
        state = State.HUNT_NEXT_TIKI
        if (ridgeClimbed && !ownTeleportUnderWay(now)) {
            tickDecideNext(client, player, level, painted, cfg, resolved, now)
        }
    }

    /** The last launch or rescue click has not landed yet, so the player is not where the next route would start. */
    private fun ownTeleportUnderWay(now: Long): Boolean =
        now - max(upLaunch.lastClickMs, voidRescue.lastClickMs) <
            TikiRecoveryRules.landingWaitMs(PingTracker.medianMs(System.nanoTime()))

    private fun recordSpotTravelFailure(coord: BlockPos, now: Long, reason: String): Boolean {
        val key = coord.asLong()
        val lastMs = spotFailTimestamps[key] ?: 0L
        val base = if (lastMs > 0L && now - lastMs > TikiLivePlannerLogic.SPOT_FAIL_BACKOFF_MS) 0 else (spotFailCounts[key] ?: 0)
        val fails = base + 1
        spotFailTimestamps[key] = now
        if (TikiLivePlannerLogic.shouldBackoffSpotAfterFailure(fails)) {
            travelCooldownUntil[key] = now + TikiLivePlannerLogic.SPOT_FAIL_BACKOFF_MS
            hardBackoffUntil[key] = now + TikiDecideLogic.HARD_BACKOFF_MS
            spotFailCounts.remove(key)
            spotFailTimestamps.remove(key)
            if (committedTarget == coord) endCommit("backoff")
            log("spot backoff ${coord.x},${coord.y},${coord.z} for 15s after $fails failures ($reason)")
            return true
        }
        spotFailCounts[key] = fails
        return false
    }

    // ------------------------------------------------------------------ Helpers

    private fun spawnPoint(): TikiTransitGraph.Point3 =
        activeGraph?.spawnNode()
            ?.let { TikiTransitGraph.Point3(it.x, it.y, it.z) }
            ?: TikiTransitGraph.Point3(TikiRecoveryRules.SPAWN_X, TikiRecoveryRules.SPAWN_Y, TikiRecoveryRules.SPAWN_Z)

    private fun beginLobbyHop(client: Minecraft, why: String) {
        log("hop reason=$why")
        endCommit("lobby-hop")
        curveRunner.clear(client)
        prePlanner.clear()
        TikiFloorCache.clear()
        TikiLivePlanner.clearJobs()
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        voidRescue.clear()
        inputSwap.release()
        look.release()
        lobbyHopper.start(client, why)
        state = State.LOBBY_HOP
    }

    private fun holdCalmlyForPendingCapture(player: LocalPlayer, resolved: ResolvedItems) {
        val walk = inputSwap.attach(player)
        walk.stand(false)
        walk.sneak(false)
        if (resolved.huntaxeSlot in 0..8) {
            items.want(player, resolved.huntaxeSlot, resolved.travel.switchMinMs, resolved.travel.switchMaxMs)
        }
        pendingCaptureCoord?.let { c ->
            look.lookAt(Vec3(c.x + 0.5, c.y + 1.4, c.z + 0.5))
        }
    }

    private fun nonSkippedCoords(): Pair<List<BlockPos>, List<IntArray>> =
        TikiFloorCache.nonSkippedCoords(TikiCoords.all(), TikiTargetRules::isSkippedTikiCoord)

    private fun resetLobbyForCurrentWorld() {
        spotFailCounts.clear()
        spotFailTimestamps.clear()
        travelCooldownUntil.clear()
        hardBackoffUntil.clear()
        pendingCaptureSinceMs = 0L
        pendingCaptureCoord = null
        lastPuzzleAnomalyMs = 0L
        recentExploreVantages.clear()
        prePlanner.clear()
        TikiFloorCache.clear()
        TikiLivePlanner.clearJobs()
        endCommit("lobby-reset")
        lockedApproachCoord = null
        walkInSettleTriedFor = null
        lobbyEnteredMs = Util.getMillis()
        firstRecoverMs = 0L
        airSettleTicks = 0
        lastHuntMs = Util.getMillis()
        scout.reset()
        TikiTerrainProbes.clearLandingHistory()
        ownBlackHole.clear()
        lobby.reset(nonSkippedCoords().second)
    }

    private fun scanLobbyAndContention(level: ClientLevel, player: LocalPlayer, cfg: Settings, now: Long) {
        val (coords, coordArrays) = nonSkippedCoords()
        lobby.syncCoords(coordArrays)
        lobby.expire(now, cfg.respawnRecheckSec() * 1_000L)

        val avoidSq = cfg.playerAvoidRadius() * cfg.playerAvoidRadius()
        val contestCd = cfg.playerContestCooldownSec() * 1_000L
        val others = level.players().filter { it !== player && it.isAlive && !it.isRemoved && MobNames.isRealPlayer(it) }

        for (coord in coords) {
            if (!level.isLoaded(coord)) continue
            val live = isSpotLive(level, coord)
            // Every Tiki waypoint coord is the solid pedestal block beneath the 3 skulls; if it still reads as air,
            // the chunk section has not finished streaming from Hypixel yet — never falsely mark it EMPTY!
            if (!live && level.getBlockState(coord).isAir) continue
            lobby.observe(coord.x, coord.y, coord.z, live, now)

            // A fight that has begun is finished; only the game itself can say the Tiki is someone else's.
            if (live && others.isNotEmpty() && !(state == State.COMBAT && coord == activeTikiCoord)) {
                val cx = coord.x + 0.5
                val cy = coord.y + 1.5
                val cz = coord.z + 0.5
                var reason: String? = null
                var hologramNear: Boolean? = null
                val contester = others.firstOrNull { other ->
                    if (other.distanceToSqr(cx, cy, cz) > avoidSq) return@firstOrNull false
                    val hand = other.mainHandItem
                    val name = if (hand.isEmpty) null else SkyblockItems.realName(hand)
                    val id = if (hand.isEmpty) null else SkyblockItems.skyBlockIdOrNull(hand)
                    val toTiki = Vec3(cx, cy, cz).subtract(other.eyePosition)
                    val look = if (toTiki.lengthSqr() < 1.0E-6) 0.0
                    else Math.toDegrees(kotlin.math.acos(other.getViewVector(1f).dot(toTiki.normalize()).coerceIn(-1.0, 1.0)))
                    val near = hologramNear ?: level.getEntitiesOfClass(ArmorStand::class.java, AABB(coord).inflate(4.0)) {
                        TikiTargetRules.isBlackHoleHologram(it.customName?.string)
                    }.isNotEmpty() && !ownBlackHole.isNear(cx, cy, cz, now)
                    hologramNear = near
                    reason = TikiTargetRules.contestReason(
                        look,
                        TikiTargetRules.isHuntaxeItem(name, id),
                        TikiTargetRules.isBlackHoleItem(name, id),
                        other.swinging,
                        near,
                    )
                    reason != null
                }
                if (contester != null) {
                    val wasContested = lobby.statusOf(coord.x, coord.y, coord.z) == TikiLobbyState.SpotStatus.CONTESTED
                    lobby.markContested(coord.x, coord.y, coord.z, now + contestCd, now)
                    if (!wasContested) {
                        log("spot contested by '${contester.name.string}' at=${coord.x},${coord.y},${coord.z} reason=$reason")
                        if (activeTikiCoord == coord) {
                            recordContention(cfg, now)
                            PlayerAlerts.chat("§6[Tiki Macro] §e${contester.name.string} is at this Tiki — skipping spot.")

                        }
                    }
                }
            }
        }
    }

    private fun recordContention(cfg: Settings, now: Long) {
        if (!contention.record(now, cfg.contentionWindowSec() * 1_000L, cfg.contentionHopCount())) return
        // Without lobby hopping the request would never be served and would block the pre-planned next Tiki for good.
        forceContentionHop = cfg.lobbyHopEnabled()
        log("contention threshold reached hop=$forceContentionHop")
    }

    private fun isSpotLive(level: ClientLevel, coord: BlockPos): Boolean {
        val base = coord.above()
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            if (TikiStacks.isSkull(level, base.above(i))) return true
        }
        return false
    }

    private typealias ResolvedItems = TikiItemResolver.ResolvedItems

    private fun resolveItems(player: LocalPlayer, cfg: Settings): ResolvedItems = TikiItemResolver.resolve(player, cfg)

    // ------------------------------------------------------------------ 3D Gizmos Overlay

    /** The configured route for the simple graph; a missing file is remembered so it is not looked up every tick. */
    private fun configuredRouteGraph(name: String): TikiTransitGraph? {
        val key = TikiRouteStore.clean(name) ?: return null
        if (key == missingOverlayRoute) return null
        val graph = TikiRouteStore.get(key)
        missingOverlayRoute = if (graph == null) key else null
        return graph
    }

    private fun renderOverlay(client: Minecraft) {
        val player = client.player ?: return
        if (client.level == null) return
        TikiRouteTrainer.renderOverlay(client)
        val cfg = settings
        val showWhileRunning = running && (cfg?.showOverlay() ?: true)
        val isTraining = TikiRouteTrainer.isTraining()
        val recordingName = if (!isTraining && TikiRouteRecorder.isRecording()) TikiRouteRecorder.activeRouteName() else null
        val graph = when {
            isTraining -> null
            recordingName != null -> TikiRouteStore.get(recordingName)
            overlayRouteName != null -> TikiRouteStore.get(overlayRouteName!!)
            // The simple graph also shows on its own: the running route, else the configured one.
            cfg?.simpleRouteGraph() == true -> activeGraph?.takeIf { running } ?: configuredRouteGraph(cfg.routeName())
            else -> null
        }

        val pPos = player.position()
        val maxRangeSq = 96.0 * 96.0

        if (graph != null) {
            TikiOverlayRenderer.drawRecordedGraph(graph, lobby, pPos, maxRangeSq, cfg?.simpleRouteGraph() == true)
        }

        // Highlight full committed live route (color-coded by Walk/AOTV/Etherwarp/Fall, waypoint boxes, floor pads) & active target Tiki
        if (showWhileRunning) {
            val walkPts = curveRunner.activeWalkPathPoints()
            val chainIdx = curveRunner.activeChainIndex()
            for ((idx, edge) in curveRunner.remainingEdges().withIndex()) {
                val from = curveRunner.resolveNode(edge.fromId)
                val to = curveRunner.resolveNode(edge.toId) ?: continue
                val forwardCurve = if (edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN && idx == 0 && chainIdx > 0) {
                    edge.curve.subList(chainIdx.coerceIn(0, edge.curve.size), edge.curve.size)
                } else {
                    edge.curve
                }
                val start = if (from != null && !(idx == 0 && edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN && chainIdx > 0)) {
                    Vec3(from.x, from.y + 0.25, from.z)
                } else {
                    player.position().add(0.0, 0.25, 0.0)
                }
                val end = Vec3(to.x, to.y + 0.25, to.z)
                val color = TikiOverlayRenderer.edgeColor(edge.kind)
                if (edge.kind == TikiTransitGraph.EdgeKind.WALK && idx == 0 && walkPts.size >= 2) {
                    var prev = start
                    for (wp in walkPts) {
                        val pt = Vec3(wp.x, wp.y + 0.2, wp.z)
                        Gizmos.line(prev, pt, color, 3.0f).setAlwaysOnTop()
                        prev = pt
                    }
                    Gizmos.line(prev, end, color, 3.0f).setAlwaysOnTop()
                } else {
                    TikiOverlayRenderer.drawEdgePath(start, end, forwardCurve, color, 3.0f)
                }
                if (edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN) {
                    for (sample in forwardCurve) {
                        val sBox = AABB(sample.x - 0.18, sample.y + 0.02, sample.z - 0.18, sample.x + 0.18, sample.y + 0.38, sample.z + 0.18)
                        Gizmos.cuboid(sBox, GizmoStyle.stroke(TikiOverlayRenderer.COLOR_EDGE_CURVE, 2.0f)).setAlwaysOnTop()
                    }
                }
                if (edge.kind == TikiTransitGraph.EdgeKind.ETHERWARP || edge.kind == TikiTransitGraph.EdgeKind.FALL) {
                    val fx = edge.targetFloorX.toDouble()
                    val fy = edge.targetFloorY.toDouble()
                    val fz = edge.targetFloorZ.toDouble()
                    if (fx != 0.0 || fy != 0.0 || fz != 0.0) {
                        val floorBox = AABB(fx, fy + 0.02, fz, fx + 1.0, fy + 1.02, fz + 1.0)
                        Gizmos.cuboid(floorBox, GizmoStyle.stroke(color, 2.5f)).setAlwaysOnTop()
                    }
                }
            }
            activeTikiCoord?.let { tiki ->
                val tBox = AABB(tiki.x.toDouble(), tiki.y.toDouble(), tiki.z.toDouble(), tiki.x + 1.0, tiki.y + 3.2, tiki.z + 1.0)
                Gizmos.cuboid(tBox, GizmoStyle.stroke(TikiOverlayRenderer.COLOR_ACTIVE_ROUTE, 3.0f)).setAlwaysOnTop()
                val base = Vec3(tiki.x + 0.5, tiki.y + 1.0, tiki.z + 0.5)
                Gizmos.line(base, base.add(0.0, 24.0, 0.0), TikiOverlayRenderer.COLOR_ACTIVE_ROUTE, 2.0f).setAlwaysOnTop()
            }
            combatExecutor.currentTarget()?.let { target ->
                Gizmos.cuboid(target.boundingBox.inflate(0.05), GizmoStyle.stroke(TikiOverlayRenderer.COLOR_COMBAT_TARGET, 2.5f)).setAlwaysOnTop()
            }
            // Preview pre-planned next Tiki route while solving/fighting so full upfront plans stay visible.
            if (state == State.SOLVE_PUZZLE || state == State.COMBAT) {
                prePlanner.previewPlan()?.let { prep ->
                    TikiOverlayRenderer.drawPrePlanPreview(player.position(), activeGraph, prep)
                }
            }
            // Empirical predicted-vs-actual teleport verification debug markers (cyan = predicted, green/red = actual).
            for (mark in curveRunner.recentTeleportVerifications()) {
                val pBox = AABB(mark.predicted.x - 0.18, mark.predicted.y, mark.predicted.z - 0.18, mark.predicted.x + 0.18, mark.predicted.y + 0.36, mark.predicted.z + 0.18)
                val aBox = AABB(mark.actual.x - 0.22, mark.actual.y + 0.02, mark.actual.z - 0.22, mark.actual.x + 0.22, mark.actual.y + 0.38, mark.actual.z + 0.22)
                val actColor = if (mark.err <= 1.5) TikiOverlayRenderer.COLOR_VERIFY_OK else TikiOverlayRenderer.COLOR_VERIFY_ERR
                Gizmos.cuboid(pBox, GizmoStyle.stroke(COLOR_EDGE_ETHER, 2.0f)).setAlwaysOnTop()
                Gizmos.cuboid(aBox, GizmoStyle.stroke(actColor, 2.0f)).setAlwaysOnTop()
                Gizmos.line(mark.predicted.add(0.0, 0.18, 0.0), mark.actual.add(0.0, 0.18, 0.0), actColor, 1.75f).setAlwaysOnTop()
            }
        }
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private const val COLOR_EDGE_ETHER = TikiOverlayRenderer.COLOR_EDGE_ETHER
}
