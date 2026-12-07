package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.location.TorrhusPresence
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintStore
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.dojo.DojoInputWatch
import geiler.addons.client.macros.dojo.DojoMacro
import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.failsafe.FailsafeEvent
import geiler.addons.client.macros.failsafe.FailsafeVerdict
import geiler.addons.client.macros.failsafe.MacroFailsafeHub
import geiler.addons.client.macros.input.InputSwap
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.TeleportDetect
import geiler.addons.client.macros.killer.AreaKillerMacro
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.macros.navigation.PathfindMacro
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.RotationConfig
import geiler.addons.client.tiki.TikiLobbyState
import geiler.addons.client.tiki.TikiSolver
import geiler.addons.client.tiki.TikiStacks
import geiler.addons.client.tiki.TikiTargetRules
import geiler.addons.client.tree.ChatText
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
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.max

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
        fun puzzleSpamMinMs(): Int
        fun puzzleSpamMaxMs(): Int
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
        fun showOverlay(): Boolean
        fun showHud(): Boolean
    }

    private const val AWAKENED_TEXT = "Looks like you woke the Tiki up!"

    private lateinit var sharedConfig: AreaKillerConfig
    private var settings: Settings? = null
    private var initialized = false

    private val inputSwap = InputSwap()
    private val look = LookControl {
        val base = RotationConfig.current().settings
        val player = Minecraft.getInstance().player
        if (running && state == State.TRAVEL_EDGE && ::curveRunner.isInitialized && curveRunner.needsFastAerialRotation(player)) {
            TikiCurveLogic.aerialRotationSettings(base)
        } else {
            base
        }
    }
    private val items = ItemSwitcher()
    private val lobby = TikiLobbyState()
    private val contention = TikiContentionTracker()
    private lateinit var curveRunner: TikiCurveRunner
    private val puzzleExecutor = TikiPuzzleExecutor { log(it) }
    private lateinit var combatExecutor: TikiCombatExecutor
    private val lobbyHopper = TikiLobbyHopper { log(it) }

    @Volatile
    private var running = false
    private var state = State.IDLE
    private var activeGraph: TikiTransitGraph? = null
    private var startLevel: ClientLevel? = null
    private var lastWorldChangeMs = 0L

    private var activeTargetNode: TikiTransitGraph.Node? = null
    private var activeTikiCoord: BlockPos? = null
    private var activeRoute: List<TikiTransitGraph.Edge> = emptyList()
    private var travelingToExplore = false
    private var liveCountAtExploreStart = 0
    private var exploreStartedMs = 0L
    private var forceContentionHop = false
    private var recoverStrikes = 0
    private var recoverSinceMs = 0L
    private val spotFailCounts = HashMap<Long, Int>()
    private val travelCooldownUntil = HashMap<Long, Long>()
    private var waitLogTick = 0
    private var scanTick = 0

    // Session & persistent stats callbacks.
    private var sessionStartMs = 0L
    private var sessionHunted = 0
    private var sessionShards = 0
    private var sessionLobbyHops = 0
    private var lastWarning = ""
    private var lastWarningMs = 0L

    // Optional manual overlay view (even while stopped) controlled via `/ga tiki route show|hide`.
    private var overlayRouteName: String? = null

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
        combatExecutor = TikiCombatExecutor(config) { log(it) }
        ClientTickEvents.START_CLIENT_TICK.register { tick(it) }
        ClientTickEvents.END_CLIENT_TICK.register { renderOverlay(it) }
    }

    fun bindSettings(provider: Settings) {
        settings = provider
    }

    @JvmStatic
    fun isRunning(): Boolean = running

    /** True during the exact skull right-click send so HuntingAxeBlocker never swallows the macro's click. */
    @JvmStatic
    fun isClickingSkull(): Boolean = running && state == State.SOLVE_PUZZLE && puzzleExecutor.clickingSkullNow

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
            State.HUNT_NEXT_TIKI -> "Picking next Tiki"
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

        val routeKey = TikiRouteStore.clean(cfg.routeName()) ?: "torrhus"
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
        startLevel = level
        val now = Util.getMillis()
        lastWorldChangeMs = now
        running = true
        state = State.HUNT_NEXT_TIKI
        activeTargetNode = null
        activeTikiCoord = null
        activeRoute = emptyList()
        travelingToExplore = false
        liveCountAtExploreStart = 0
        exploreStartedMs = 0L
        forceContentionHop = false
        recoverStrikes = 0
        spotFailCounts.clear()
        travelCooldownUntil.clear()
        scanTick = 0
        waitLogTick = 0
        sessionStartMs = now
        sessionHunted = 0
        sessionShards = 0
        sessionLobbyHops = 0
        lastWarning = ""
        lastWarningMs = 0L
        contention.clear()
        resetLobbyForCurrentWorld()
        // Scan loaded chunks immediately on tick 0 so nearby live Tikis are detected before any Explore decision!
        scanLobbyAndContention(level, player, cfg, now)

        curveRunner.clear(client)
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        lobbyHopper.clear()
        items.clear()
        DojoInputWatch.begin(client)
        MacroFailsafeHub.attach("Tiki Macro", this)

        log("START route='$routeKey' nodes=${graph.nodes().size} edges=${graph.edges().size} coords=${TikiCoords.size()} live=${lobby.liveSpots().size}")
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
        curveRunner.clear(client)
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        lobbyHopper.clear()
        inputSwap.release()
        look.release()
        items.clear()
        activeTargetNode = null
        activeTikiCoord = null
        activeRoute = emptyList()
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
            nowMs - lastWorldChangeMs <= 2_500L

    override fun isExpectingServerSlotSwap(nowMs: Long): Boolean =
        state == State.LOBBY_HOP || nowMs - lastWorldChangeMs <= 2_500L

    override fun onFailsafeEvent(event: FailsafeEvent) {
        lastWarning = event.detail
        lastWarningMs = Util.getMillis()
        if (event.verdict == FailsafeVerdict.STOP) {
            stop("failsafe: ${event.detail}", fromFailsafe = true)
        }
    }

    @JvmStatic
    fun onBlockChange(pos: BlockPos, @Suppress("UNUSED_PARAMETER") newState: BlockState) {
        if (!running) return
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
            sessionShards += shards
            onTikiCaptured(shards)
            log("captured chat shards=$shards totalSession=$sessionHunted")
        }
        combatExecutor.onChatMessage(plain)
    }

    // ------------------------------------------------------------------ Main client-thread tick

    private fun tick(client: Minecraft) {
        if (!running) return
        val cfg = settings ?: return
        val player = client.player
        val level = client.level
        if (player == null || level == null) {
            if (state != State.LOBBY_HOP) stop("disconnected")
            return
        }

        val now = Util.getMillis()
        val fs = FailsafeConfig.current()

        // World change guard: allowed during LOBBY_HOP, stopped otherwise when stopOnWorldChange is enabled.
        if (level !== startLevel) {
            startLevel = level
            lastWorldChangeMs = now
            TeleportDetect.clear()
            if (state != State.LOBBY_HOP) {
                if (fs.enabled && fs.stopOnWorldChange) {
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
            DojoInputWatch.pressed(client)?.let { key ->
                stop("manual input ($key)")
                return
            }
        }

        // Shared Failsafe Engine tick: suppress screen-open during our own LOBBY_HOP (LevelLoadingScreen),
        // ClickGUI startup close grace, and post-world-change load settle.
        val ignoreScreen = TikiLivePlannerLogic.shouldIgnoreScreenOpen(
            inLobbyHop = state == State.LOBBY_HOP,
            nowMs = now,
            sessionStartMs = sessionStartMs,
            lastWorldChangeMs = lastWorldChangeMs,
        )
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
                    forceContentionHop = false
                    contention.clear()
                    resetLobbyForCurrentWorld()
                    scanLobbyAndContention(level, player, cfg, now)
                    state = State.HUNT_NEXT_TIKI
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

        val walk = inputSwap.attach(player)
        if (holdClicks) {
            walk.stand(false)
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
        val resolved = resolveItems(player, cfg)

        when (state) {
            State.HUNT_NEXT_TIKI, State.EXPLORE_MAP -> tickDecideNext(client, player, level, painted, cfg, resolved, now)
            State.TRAVEL_EDGE -> tickTravel(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            State.SOLVE_PUZZLE -> tickSolvePuzzle(client, player, level, walk, cfg, resolved, holdClicks, now)
            State.COMBAT -> tickCombat(client, player, level, painted, walk, cfg, resolved, holdClicks, now)
            State.RECOVER -> tickRecover(client, player, level, painted, walk, cfg, resolved, now)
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
        val fullyExplored = !cfg.exploreUnloaded() || unseenSpots.isEmpty()

        // Lobby hop on repeated player contention or low live Tiki density once explored.
        if (cfg.lobbyHopEnabled() && (forceContentionHop || (fullyExplored && liveSpots.size <= cfg.hopMinTikis().coerceAtLeast(0)))) {
            val why = if (forceContentionHop) "repeated player contention" else "low density (${liveSpots.size} live <= ${cfg.hopMinTikis()})"
            beginLobbyHop(client, why)
            return
        }

        // Priority 1: HUNT known LOADED LIVE Tikis via unified physics-verified multi-modal pathfinder
        // (in-reach -> 1-hop Etherwarp -> multi-modal A* [Walk+Fall+Etherwarp+AotvHop] -> physics Tiki-to-Tiki curve).
        // Separate loaded vs unloaded live Tikis so unloaded ones never outscore loaded ones or trip false LOS failures!
        if (liveSpots.isNotEmpty()) {
            val allLiveCoords = liveSpots.map { BlockPos(it[0], it[1], it[2]) }
            val loadedLive = allLiveCoords.filter { level.isLoaded(it) }
            val freshLoaded = loadedLive.filter { now >= (travelCooldownUntil[it.asLong()] ?: 0L) }
            val huntCandidates = (if (freshLoaded.isNotEmpty()) freshLoaded else loadedLive)
                .sortedBy { player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
                .take(8)

            val budgetEnd = Util.getMillis() + 14L
            var bestLive: Pair<BlockPos, TikiLivePlanner.LivePlan>? = null
            for ((idx, coord) in huntCandidates.withIndex()) {
                if (idx >= 3 && bestLive != null && Util.getMillis() >= budgetEnd) break
                val plan = TikiLivePlanner.planToTiki(level, player, region, graph, coord, resolved.travel, sharedConfig) ?: continue
                if (plan.option.mode == TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH) {
                    bestLive = coord to plan
                    break
                }
                val curBest = bestLive
                if (curBest == null) {
                    bestLive = coord to plan
                } else {
                    val chosen = TikiLivePlannerLogic.pickBest(listOf(curBest.second.option, plan.option))
                    if (chosen === plan.option) bestLive = coord to plan
                }
            }

            if (bestLive != null) {
                val (coord, plan) = bestLive
                activeTikiCoord = coord
                activeTargetNode = graph?.nodeForTiki(coord.x, coord.y, coord.z)
                activeRoute = plan.option.edges
                travelingToExplore = false
                if (plan.option.mode == TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH || plan.option.edges.isEmpty()) {
                    puzzleExecutor.start(coord)
                    state = State.SOLVE_PUZZLE
                    log("HUNT in-reach tiki=${coord.x},${coord.y},${coord.z} -> SOLVE_PUZZLE")
                } else {
                    curveRunner.start(graph, plan.option.edges, client, coord, plan.syntheticNodes)
                    state = State.TRAVEL_EDGE
                    log("HUNT mode=${plan.option.label} tiki=${coord.x},${coord.y},${coord.z} edges=${plan.option.edges.size} cost=${fmt(plan.option.costSeconds)}s dist=${fmt(plan.option.distanceBlocks)}")
                }
                return
            }

            // Priority 1.5: Approach remembered UNLOADED LIVE Tikis in explore mode (so intermediate ridge hops never
            // trigger false "arrived without skull LOS" penalties and immediately pivot into HUNT once chunks load!).
            val unloadedLive = allLiveCoords
                .filter { !level.isLoaded(it) }
                .sortedBy { player.position().distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
            for (remoteLive in unloadedLive.take(4)) {
                val plan = TikiLivePlanner.planToExplore(level, player, region, graph, listOf(remoteLive), resolved.travel, sharedConfig)
                if (plan != null && plan.option.edges.isNotEmpty()) {
                    activeTikiCoord = remoteLive
                    activeTargetNode = graph?.nodeForTiki(remoteLive.x, remoteLive.y, remoteLive.z)
                    activeRoute = plan.option.edges
                    travelingToExplore = true
                    liveCountAtExploreStart = loadedLive.size
                    exploreStartedMs = now
                    curveRunner.start(graph, plan.option.edges, client, null, plan.syntheticNodes)
                    state = State.TRAVEL_EDGE
                    log("APPROACH-LIVE mode=${plan.option.label} toward=${remoteLive.x},${remoteLive.y},${remoteLive.z} cost=${fmt(plan.option.costSeconds)}s")
                    return
                }
            }
        }

        // Priority 2 (separate mode): EXPLORE toward unloaded UNSEEN Tiki clusters via high loaded solid vantages.
        if (cfg.exploreUnloaded() && unseenSpots.isNotEmpty()) {
            val loadedLiveCount = liveSpots.count { level.isLoaded(BlockPos(it[0], it[1], it[2])) }
            val rankedUnseen = rankUnseenTargets(player.position(), unseenSpots)
            for (clusterTarget in rankedUnseen.take(4)) {
                val plan = TikiLivePlanner.planToExplore(level, player, region, graph, listOf(clusterTarget), resolved.travel, sharedConfig)
                if (plan != null && plan.option.edges.isNotEmpty()) {
                    activeTikiCoord = clusterTarget
                    activeTargetNode = graph?.nodeForTiki(clusterTarget.x, clusterTarget.y, clusterTarget.z)
                    activeRoute = plan.option.edges
                    travelingToExplore = true
                    liveCountAtExploreStart = loadedLiveCount
                    exploreStartedMs = now
                    curveRunner.start(graph, plan.option.edges, client, null, plan.syntheticNodes)
                    state = State.TRAVEL_EDGE
                    log("EXPLORE mode=${plan.option.label} unseen=${unseenSpots.size} toward=${clusterTarget.x},${clusterTarget.y},${clusterTarget.z} cost=${fmt(plan.option.costSeconds)}s")
                    return
                }
            }
        }

        if (cfg.lobbyHopEnabled()) {
            beginLobbyHop(client, "no reachable live or unseen Tikis (live=${liveSpots.size} unseen=${unseenSpots.size})")
        } else {
            state = State.HUNT_NEXT_TIKI
            if (++waitLogTick % 40 == 1) log("WAIT waiting for Tiki respawns (live=${liveSpots.size} unseen=${unseenSpots.size})")
        }
    }

    private fun rankUnseenTargets(playerPos: Vec3, unseen: List<IntArray>): List<BlockPos> {
        val scored = ArrayList<Pair<BlockPos, Double>>(unseen.size)
        for (c in unseen) {
            val pos = Vec3(c[0] + 0.5, c[1] + 1.5, c[2] + 0.5)
            val dist = playerPos.distanceTo(pos).coerceAtLeast(8.0)
            var neighbors = 0
            for (other in unseen) {
                val dx = (other[0] - c[0]).toDouble()
                val dy = (other[1] - c[1]).toDouble()
                val dz = (other[2] - c[2]).toDouble()
                if (dx * dx + dy * dy + dz * dz <= 45.0 * 45.0) neighbors++
            }
            val score = dist / (1.0 + neighbors * 0.35)
            scored.add(BlockPos(c[0], c[1], c[2]) to score)
        }
        scored.sortBy { it.second }
        return scored.map { it.first }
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
        // Separated Exploration -> Hunt handoff: while exploring/approaching, yield when a NEW loaded live Tiki loads
        // or a loaded live Tiki becomes directly reachable!
        if (travelingToExplore && player.onGround() && scanTick % 10 == 0 && now - exploreStartedMs >= 1_200L) {
            val currentLoadedLive = lobby.liveSpots().map { BlockPos(it[0], it[1], it[2]) }.filter { level.isLoaded(it) }
            val hasNewLive = currentLoadedLive.size > liveCountAtExploreStart
            val hasDirectLive = !hasNewLive && currentLoadedLive.any { bp ->
                if (player.position().distanceToSqr(bp.x + 0.5, bp.y + 1.5, bp.z + 0.5) > 54.0 * 54.0) return@any false
                if (TikiLivePlanner.canReachTikiSkulls(level, player, bp)) return@any true
                resolved.travel.canEther && TikiLivePlanner.findEtherwarpLandingForTiki(
                    level,
                    player,
                    GateArea.create(IntArray(0), IntArray(0), 0, null, painted),
                    player.position(),
                    bp,
                    resolved.travel.etherReach,
                ) != null
            }
            if (hasNewLive || hasDirectLive) {
                log("explore yielded to loaded live Tiki (loadedLive=${currentLoadedLive.size} was=$liveCountAtExploreStart direct=$hasDirectLive)")
                curveRunner.clear(client)
                state = State.HUNT_NEXT_TIKI
                return
            }
        }

        // If our target Tiki became contested or vanished while traveling, pivot cleanly once on ground.
        val coord = activeTikiCoord
        if (!travelingToExplore && coord != null && player.onGround()) {
            val st = lobby.statusOf(coord.x, coord.y, coord.z)
            if (st == TikiLobbyState.SpotStatus.CONTESTED || st == TikiLobbyState.SpotStatus.EMPTY) {
                log("travel abort: target ${coord.x},${coord.y},${coord.z} became $st")
                curveRunner.clear(client)
                state = State.HUNT_NEXT_TIKI
                return
            }
        }

        val status = curveRunner.tick(client, player, level, painted, walk, look, items, resolved.travel, holdClicks)
        when (status) {
            TikiCurveRunner.Status.RUNNING -> Unit
            TikiCurveRunner.Status.ARRIVED -> {
                recoverStrikes = 0
                val pos = activeTikiCoord ?: activeTargetNode?.takeIf { it.hasTiki }?.let { BlockPos(it.tikiX, it.tikiY, it.tikiZ) }
                if (pos != null && !travelingToExplore) {
                    val live = isSpotLive(level, pos)
                    lobby.observe(pos.x, pos.y, pos.z, live, now)
                    if (live && lobby.statusOf(pos.x, pos.y, pos.z) == TikiLobbyState.SpotStatus.LIVE) {
                        if (TikiLivePlanner.canReachTikiSkulls(level, player, pos)) {
                            activeTikiCoord = pos
                            puzzleExecutor.start(pos)
                            state = State.SOLVE_PUZZLE
                            return
                        }
                        // Never hide real live Tikis from lobby density via markContested! Use local travel backoff only.
                        val dist = player.position().distanceTo(Vec3(pos.x + 0.5, pos.y + 1.5, pos.z + 0.5))
                        val fails = (spotFailCounts[pos.asLong()] ?: 0) + 1
                        spotFailCounts[pos.asLong()] = fails
                        if (fails >= 2) {
                            travelCooldownUntil[pos.asLong()] = now + 10_000L
                            spotFailCounts.remove(pos.asLong())
                            log("arrived without skull LOS dist=${fmt(dist)} at=${pos.x},${pos.y},${pos.z} -> travel backoff 10s (fails=$fails)")
                        } else {
                            log("arrived without skull LOS dist=${fmt(dist)} at=${pos.x},${pos.y},${pos.z} -> re-planning")
                        }
                    }
                }
                state = State.HUNT_NEXT_TIKI
            }
            TikiCurveRunner.Status.FAILED -> {
                curveRunner.clear(client)
                recoverStrikes++
                recoverSinceMs = now
                state = State.RECOVER
                log("travel failed; entering RECOVER strike=$recoverStrikes")
            }
        }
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
        val params = TikiPuzzleExecutor.Params(
            rightClickMode = cfg.rightClickMode(),
            huntaxeSlot = resolved.huntaxeSlot,
            safeEmptySlot = resolved.safeEmptySlot,
            spamIntervalMinMs = cfg.puzzleSpamMinMs(),
            spamIntervalMaxMs = cfg.puzzleSpamMaxMs(),
            switchMinMs = cfg.fastSwapMinMs(),
            switchMaxMs = cfg.fastSwapMaxMs(),
            rule = if (cfg.hypixelRule()) TikiSolver.Rule.WIKI else TikiSolver.Rule.OBSERVED,
        )
        when (puzzleExecutor.tick(client, player, level, walk, look, items, params, holdClicks)) {
            TikiPuzzleExecutor.Status.SOLVING -> Unit
            TikiPuzzleExecutor.Status.AWAKENED -> {
                puzzleExecutor.clear()
                spotFailCounts.remove(coord.asLong())
                lobby.markWoken(coord.x, coord.y, coord.z, now)
                combatExecutor.start(coord, cfg.deployBlackHoleOnWake())
                state = State.COMBAT
                log("puzzle solved -> COMBAT at=${coord.x},${coord.y},${coord.z} bhOnWake=${cfg.deployBlackHoleOnWake()}")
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
                state = State.HUNT_NEXT_TIKI
            }
        }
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
        when (combatExecutor.tick(client, player, level, painted, walk, look, items, params, holdClicks)) {
            TikiCombatExecutor.Status.FIGHTING -> Unit
            TikiCombatExecutor.Status.CAPTURED -> {
                combatExecutor.clear(client)
                if (coord != null) {
                    spotFailCounts.remove(coord.asLong())
                    lobby.observe(coord.x, coord.y, coord.z, false, now)
                }
                state = State.HUNT_NEXT_TIKI
            }
            TikiCombatExecutor.Status.CONTESTED -> {
                combatExecutor.clear(client)
                if (coord != null) {
                    val cd = cfg.playerContestCooldownSec() * 1_000L
                    lobby.markContested(coord.x, coord.y, coord.z, now + cd, now)
                }
                if (contention.record(now, cfg.contentionWindowSec() * 1_000L, cfg.contentionHopCount())) {
                    forceContentionHop = true
                }
                state = State.HUNT_NEXT_TIKI
            }
            TikiCombatExecutor.Status.FAILED -> {
                combatExecutor.clear(client)
                if (coord != null) lobby.markContested(coord.x, coord.y, coord.z, now + 15_000L, now)
                state = State.HUNT_NEXT_TIKI
            }
        }
    }

    private fun tickRecover(
        client: Minecraft,
        player: LocalPlayer,
        @Suppress("UNUSED_PARAMETER") level: ClientLevel,
        @Suppress("UNUSED_PARAMETER") painted: PaintedArea?,
        walk: geiler.addons.client.macros.input.WalkInput,
        cfg: Settings,
        @Suppress("UNUSED_PARAMETER") resolved: ResolvedItems,
        now: Long,
    ) {
        walk.stand(false)
        walk.sneak(false)
        if (!player.onGround() && now - recoverSinceMs < 2_500L) return
        if (recoverStrikes >= 4) {
            recoverStrikes = 0
            if (cfg.lobbyHopEnabled()) {
                beginLobbyHop(client, "repeated travel recovery failures")
            } else {
                val ev = FailsafeEvent(FailsafeVerdict.STOP, "TRAVEL_STUCK", "Could not recover onto Tiki route after 4 attempts")
                MacroFailsafeHub.deliverAlert(ev, "Tiki Macro")
                stop("travel recovery failed", fromFailsafe = true)
            }
            return
        }
        // Temporarily back off from a spot in local travelCooldownUntil (never via lobby.markContested!) so real
        // live Tikis stay counted in lobby density and never cause a false low-density lobby hop!
        activeTikiCoord?.let { c ->
            val key = c.asLong()
            val fails = (spotFailCounts[key] ?: 0) + 1
            spotFailCounts[key] = fails
            if (fails >= 2) {
                travelCooldownUntil[key] = now + 10_000L
                spotFailCounts.remove(key)
                log("recover travel-backed off ${c.x},${c.y},${c.z} for 10s after $fails failures")
            } else {
                log("recover grounded; re-planning closest Tiki from current spot (strike=$recoverStrikes)")
            }
        }
        state = State.HUNT_NEXT_TIKI
    }

    // ------------------------------------------------------------------ Helpers

    private fun beginLobbyHop(client: Minecraft, why: String) {
        curveRunner.clear(client)
        puzzleExecutor.clear()
        combatExecutor.clear(client)
        inputSwap.release()
        look.release()
        lobbyHopper.start(client, why)
        state = State.LOBBY_HOP
    }

    private fun resetLobbyForCurrentWorld() {
        spotFailCounts.clear()
        travelCooldownUntil.clear()
        val list = TikiCoords.all()
            .filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
            .map { intArrayOf(it.x, it.y, it.z) }
        lobby.reset(list)
    }

    private fun scanLobbyAndContention(level: ClientLevel, player: LocalPlayer, cfg: Settings, now: Long) {
        val coords = TikiCoords.all().filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
        lobby.syncCoords(coords.map { intArrayOf(it.x, it.y, it.z) })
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

            if (live && others.isNotEmpty()) {
                val cx = coord.x + 0.5
                val cy = coord.y + 1.5
                val cz = coord.z + 0.5
                val contester = others.firstOrNull { it.distanceToSqr(cx, cy, cz) <= avoidSq }
                if (contester != null) {
                    val wasContested = lobby.statusOf(coord.x, coord.y, coord.z) == TikiLobbyState.SpotStatus.CONTESTED
                    lobby.markContested(coord.x, coord.y, coord.z, now + contestCd, now)
                    if (!wasContested) {
                        log("spot contested by '${contester.name.string}' at=${coord.x},${coord.y},${coord.z}")
                        if (activeTikiCoord == coord) {
                            val hitHop = contention.record(now, cfg.contentionWindowSec() * 1_000L, cfg.contentionHopCount())
                            PlayerAlerts.chat("§6[Tiki Macro] §e${contester.name.string} is at this Tiki — skipping spot.")
                            if (hitHop) {
                                forceContentionHop = true
                                log("contention threshold reached; scheduling lobby hop")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun isSpotLive(level: ClientLevel, coord: BlockPos): Boolean {
        val base = coord.above()
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            if (TikiStacks.isSkull(level, base.above(i))) return true
        }
        return false
    }

    private data class ResolvedItems(
        val huntaxeSlot: Int,
        val blackHoleSlot: Int,
        val safeEmptySlot: Int,
        val travel: TikiCurveRunner.TravelParams,
    )

    private fun resolveItems(player: LocalPlayer, cfg: Settings): ResolvedItems {
        var huntaxe = (cfg.huntaxeSlot() - 1).coerceIn(0, 8)
        var blackHole = (cfg.blackHoleSlot() - 1).coerceIn(0, 8)
        var tpSlot = (cfg.teleportSlot() - 1).coerceIn(0, 8)
        var empty = (cfg.emptySlot() - 1).coerceIn(0, 8)
        var instantReach = cfg.instantReach()
        var etherReach = cfg.etherReach()
        var canInstant = true
        var canEther = true

        if (cfg.autoDetectItems()) {
            val foundTp = TeleportDetect.find(player)
            if (foundTp != null) {
                tpSlot = foundTp.slot
                canInstant = foundTp.info.instant
                canEther = foundTp.info.ether
                if (canInstant) instantReach = foundTp.info.instantReach
                if (canEther) etherReach = foundTp.info.etherReach
            }

            var detectedAxe = -1
            var detectedBh = -1
            var detectedEmpty = -1
            var detectedSafeFallback = -1
            for (slot in 0..8) {
                val stack = player.inventory.getItem(slot)
                if (stack.isEmpty) {
                    if (detectedEmpty < 0) detectedEmpty = slot
                    continue
                }
                val name = SkyblockItems.realName(stack)
                val id = SkyblockItems.skyBlockId(stack)
                val isAxe = TikiTargetRules.isHuntaxeItem(name, id)
                val isBh = TikiTargetRules.isBlackHoleItem(name, id)
                val isTp = foundTp != null && foundTp.slot == slot
                if (isAxe && detectedAxe < 0) detectedAxe = slot
                if (isBh && detectedBh < 0) detectedBh = slot
                if (detectedSafeFallback < 0 && TikiTargetRules.isSafeEmptySlot(false, SkyblockItems.rightClickAbility(stack), isAxe, isBh, isTp)) {
                    detectedSafeFallback = slot
                }
            }
            if (detectedAxe >= 0) huntaxe = detectedAxe
            if (detectedBh >= 0) blackHole = detectedBh
            if (detectedEmpty >= 0) empty = detectedEmpty else if (detectedSafeFallback >= 0) empty = detectedSafeFallback
        }

        val travel = TikiCurveRunner.TravelParams(
            teleportSlot = tpSlot,
            instantReach = instantReach,
            etherReach = etherReach,
            canInstant = canInstant,
            canEther = canEther,
            spamGapMinMs = cfg.spamGapMinMs(),
            spamGapMaxMs = cfg.spamGapMaxMs(),
            curveAimToleranceDeg = cfg.curveAimToleranceDeg(),
            etherGapTicks = cfg.etherGapTicks(),
            varyEtherPad = cfg.varyEtherPad(),
            switchMinMs = cfg.fastSwapMinMs(),
            switchMaxMs = cfg.fastSwapMaxMs(),
        )
        return ResolvedItems(huntaxe, blackHole, empty, travel)
    }

    // ------------------------------------------------------------------ 3D Gizmos Overlay

    private fun renderOverlay(client: Minecraft) {
        val player = client.player ?: return
        if (client.level == null) return
        TikiRouteTrainer.renderOverlay(client)
        val cfg = settings
        val showWhileRunning = running && (cfg?.showOverlay() ?: true)
        val recordingName = if (TikiRouteRecorder.isRecording()) TikiRouteRecorder.activeRouteName() else null
        val graph = when {
            showWhileRunning -> activeGraph
            recordingName != null -> TikiRouteStore.get(recordingName)
            overlayRouteName != null -> TikiRouteStore.get(overlayRouteName!!)
            else -> null
        }

        val pPos = player.position()
        val maxRangeSq = 96.0 * 96.0

        // Draw recorded guideline graph nodes & edges (skipping implausible mid-air WALK edges)
        if (graph != null) {
            for (node in graph.nodes()) {
                val pos = Vec3(node.x, node.y, node.z)
                if (pos.distanceToSqr(pPos) > maxRangeSq) continue
                val color = when (node.kind) {
                    TikiTransitGraph.NodeKind.SPAWN -> COLOR_NODE_SPAWN
                    TikiTransitGraph.NodeKind.JUNCTION -> COLOR_NODE_JUNCTION
                    TikiTransitGraph.NodeKind.TIKI_SPOT -> when (lobby.statusOf(node.tikiX, node.tikiY, node.tikiZ)) {
                        TikiLobbyState.SpotStatus.LIVE -> COLOR_NODE_LIVE
                        TikiLobbyState.SpotStatus.CONTESTED -> COLOR_NODE_CONTESTED
                        TikiLobbyState.SpotStatus.UNSEEN -> COLOR_NODE_UNSEEN
                        else -> COLOR_NODE_EMPTY
                    }
                }
                val box = AABB(node.x - 0.35, node.y + 0.02, node.z - 0.35, node.x + 0.35, node.y + 0.35, node.z + 0.35)
                Gizmos.cuboid(box, GizmoStyle.stroke(color, 1.75f)).setAlwaysOnTop()
            }

            for (edge in graph.edges()) {
                val from = graph.node(edge.fromId) ?: continue
                val to = graph.node(edge.toId) ?: continue
                if (edge.kind == TikiTransitGraph.EdgeKind.WALK && !TikiTransitGraph.isWalkEdgePlausible(from, to)) continue
                val start = Vec3(from.x, from.y + 0.15, from.z)
                val end = Vec3(to.x, to.y + 0.15, to.z)
                if (start.distanceToSqr(pPos) > maxRangeSq && end.distanceToSqr(pPos) > maxRangeSq) continue
                val color = when (edge.kind) {
                    TikiTransitGraph.EdgeKind.WALK -> COLOR_EDGE_WALK
                    TikiTransitGraph.EdgeKind.ETHERWARP -> COLOR_EDGE_ETHER
                    TikiTransitGraph.EdgeKind.AOTV_CHAIN, TikiTransitGraph.EdgeKind.AOTV_HOP -> COLOR_EDGE_CURVE
                    TikiTransitGraph.EdgeKind.FALL -> COLOR_EDGE_FALL
                }
                drawEdgePath(start, end, edge.curve, color, 1.5f)
            }
        }

        // Highlight active planned live route (including synthetic 1/2-hop Etherwarp and live curved AOTV arcs) & combat target
        if (showWhileRunning) {
            for (edge in curveRunner.remainingEdges()) {
                val from = curveRunner.resolveNode(edge.fromId)
                val to = curveRunner.resolveNode(edge.toId) ?: continue
                val start = if (from != null) Vec3(from.x, from.y + 0.25, from.z) else player.position().add(0.0, 0.25, 0.0)
                val end = Vec3(to.x, to.y + 0.25, to.z)
                drawEdgePath(start, end, edge.curve, COLOR_ACTIVE_ROUTE, 3.0f)
            }
            combatExecutor.currentTarget()?.let { target ->
                Gizmos.cuboid(target.boundingBox.inflate(0.05), GizmoStyle.stroke(COLOR_COMBAT_TARGET, 2.5f)).setAlwaysOnTop()
            }
        }
    }

    private fun drawEdgePath(start: Vec3, end: Vec3, curve: List<TikiTransitGraph.CurveSample>, color: Int, width: Float) {
        if (curve.isEmpty()) {
            Gizmos.line(start, end, color, width).setAlwaysOnTop()
            return
        }
        var prev = start
        for (sample in curve) {
            val pt = Vec3(sample.x, sample.y + 0.2, sample.z)
            Gizmos.line(prev, pt, color, width).setAlwaysOnTop()
            prev = pt
        }
        Gizmos.line(prev, end, color, width).setAlwaysOnTop()
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private const val COLOR_NODE_SPAWN = 0xFFFFD24A.toInt()
    private const val COLOR_NODE_JUNCTION = 0xFF60A5FA.toInt()
    private const val COLOR_NODE_LIVE = 0xFF4ADE80.toInt()
    private const val COLOR_NODE_EMPTY = 0xFFEF4444.toInt()
    private const val COLOR_NODE_UNSEEN = 0xFF94A3B8.toInt()
    private const val COLOR_NODE_CONTESTED = 0xFFFACC15.toInt()
    private const val COLOR_EDGE_WALK = 0xAA38BDF8.toInt()
    private const val COLOR_EDGE_ETHER = 0xCC22D3EE.toInt()
    private const val COLOR_EDGE_CURVE = 0xFFE879F9.toInt()
    private const val COLOR_EDGE_FALL = 0xCCFACC15.toInt()
    private const val COLOR_ACTIVE_ROUTE = 0xFF84CC16.toInt()
    private const val COLOR_COMBAT_TARGET = 0xFFFF3B3B.toInt()
}
