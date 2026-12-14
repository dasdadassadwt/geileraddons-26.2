package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.navigation.PathWalker
import geiler.addons.client.macros.navigation.TeleportCheck
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-modal step executor for [TikiLivePlanner] routes:
 * - [TikiTransitGraph.EdgeKind.AOTV_CHAIN]: closed-loop Tiki-to-Tiki curved Instant Transmission spam with forward-progress
 *   advancement, gravity-compensated aim, and instant seamless pivot into a finishing mid-air Etherwarp.
 * - [TikiTransitGraph.EdgeKind.ETHERWARP]: sneak + right-click onto the target floor (or painted etherpad block) with
 *   fast aerial rotation + gravity lead prediction when airborne and automatic rescue ledge re-pick if falling.
 * - [TikiTransitGraph.EdgeKind.AOTV_HOP]: single Instant Transmission hop onto a cliff/ledge + clean vertical landing.
 * - [TikiTransitGraph.EdgeKind.FALL]: controlled walk-off cliff drop onto a verified lower floor.
 * - [TikiTransitGraph.EdgeKind.WALK]: local ground pathing via [PathSearch] + [PathWalker] bounded by optional [PaintedArea].
 */
class TikiCurveRunner(
    private val sharedConfig: AreaKillerConfig,
    private val log: (String) -> Unit,
) {
    enum class Status {
        RUNNING,
        ARRIVED,
        FAILED,
    }

    data class TravelParams(
        val teleportSlot: Int,
        val instantReach: Double,
        val etherReach: Double,
        val canInstant: Boolean,
        val canEther: Boolean,
        val spamGapMinMs: Int,
        val spamGapMaxMs: Int,
        val curveAimToleranceDeg: Double,
        val etherGapTicks: Int,
        val varyEtherPad: Boolean,
        val switchMinMs: Int,
        val switchMaxMs: Int,
    )

    data class TeleportVerifyMark(
        val kind: String,
        val predicted: Vec3,
        val actual: Vec3,
        val err: Double,
        val timestampMs: Long,
    )

    private data class PendingPrediction(
        val kind: String,
        val fromPos: Vec3,
        val predictedPos: Vec3,
        val predictedGain: Double,
        val yaw: Float,
        val pitch: Float,
        val sentMs: Long,
    )

    private var graph: TikiTransitGraph? = null
    private var syntheticNodes: Map<Int, TikiTransitGraph.Node> = emptyMap()
    private var targetTikiCoord: BlockPos? = null
    private var edges: List<TikiTransitGraph.Edge> = emptyList()
    private var edgeIndex = 0
    private var edgeStartedMs = 0L
    private var shortcutTick = 0

    // Active WALK state
    private val pathWalker = PathWalker()
    private var walkSearch: PathSearch? = null
    private var walkFailStrikes = 0
    private var walkDirectFallback = false
    private var walkLastProgressPos: Vec3? = null
    private var walkStuckTicks = 0

    /** The straight-walk fallback already got stuck or met a wall on this edge: not again (no back-and-forth). */
    private var walkDirectSpent = false
    private var walkLookPoint: Vec3? = null
    private var closeLookLoggedFor: BlockPos? = null

    // Active ETHERWARP state
    private var chosenEtherFloor: BlockPos? = null
    private var chosenEtherAim: Vec3? = null
    private var etherBounceAim: Vec3? = null
    private var etherSneakTicks = 0
    private var etherStepStartMs = 0L
    private var etherDwellMs = 0L
    private var etherSettledTicks = 0
    private var etherWaitingLanding = false
    private var etherClickedFrom: Vec3? = null
    private var etherWaitTicks = 0
    private var etherAimWaitTicks = 0
    private var etherInvalidWhileAimedTicks = 0
    private var etherRescueUsed = false
    private var etherRescueTicks = 0
    private var etherRescueLockTicks = 0
    private var etherClickRetries = 0
    private var lastEtherClickMs = 0L
    private var chainedFromAotv = false
    private var chainedEther = false

    // Active AOTV_CHAIN curved spam state
    private var chainPoints: List<TikiTransitGraph.CurveSample> = emptyList()
    private var chainIndex = 0
    private var chainLastClickMs = 0L
    private var chainNextGapMs = 105L
    private var chainInFlight = 0
    private var chainClicksSent = 0
    private var chainHopsLanded = 0
    private var chainLastPos: Vec3? = null
    private var chainPredictedPos: Vec3? = null
    private var chainStallTicks = 0

    /** Drawn once per route: some legs click calmer than others (0 = fastest, 1 = calmest). */
    private var legTempoBias = 0.5
    private var lookSkipLogged = false

    /** Another aim for a hop whose live trace is blocked, kept until the next hop. */
    private var unblockAim: Vec3? = null
    private var blockedAimedTicks = 0
    private var chainLandingWaitTicks = 0
    private var chainSettlingWalk = false
    private val pendingPredictions = ArrayDeque<PendingPrediction>()
    private val verifyMarks = ArrayDeque<TeleportVerifyMark>()

    // Active AOTV_HOP state
    private var hopClicked = false
    private var hopClickedFrom: Vec3? = null
    private var hopMoved = false
    private var hopRetries = 0
    private var hopClickedMs = 0L
    private var hopWaitTicks = 0

    // Active FALL state
    private var fallAirborne = false
    private var fallTicks = 0
    private var fallStartY = Double.NaN

    /** Timestamp of the most recent intentional teleport click (so Failsafe Engine ignores the matching server move). */
    var lastTeleportClickMs = 0L
        private set

    fun activeEdge(): TikiTransitGraph.Edge? = edges.getOrNull(edgeIndex)

    fun remainingEdges(): List<TikiTransitGraph.Edge> =
        if (edgeIndex in edges.indices) edges.subList(edgeIndex, edges.size) else emptyList()

    fun activeChainIndex(): Int = chainIndex

    fun activeWalkPathPoints(): List<Vec3> =
        pathWalker.path()?.steps()?.map { it.position } ?: emptyList()

    fun recentTeleportVerifications(): List<TeleportVerifyMark> = ArrayList(verifyMarks)

    /**
     * True strictly when the player is airborne on a mid-air AOTV curve or mid-air Etherwarp catch;
     * standalone grounded Etherwarps and AOTV hops use the user's configured Rotation Engine preset directly.
     */
    fun needsFastAerialRotation(player: LocalPlayer?): Boolean {
        val edge = activeEdge() ?: return false
        val airborne = player != null && !player.onGround()
        return when (edge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> !chainSettlingWalk && airborne
            TikiTransitGraph.EdgeKind.ETHERWARP, TikiTransitGraph.EdgeKind.AOTV_HOP,
            TikiTransitGraph.EdgeKind.WALK, TikiTransitGraph.EdgeKind.FALL -> false
        }
    }

    /** Sneak already down on arriving at the target Tiki stays down (the puzzle takes it over); otherwise it is let go. */
    private fun keepSneakAtTiki(player: LocalPlayer): Boolean = targetTikiCoord != null && player.isShiftKeyDown

    /** A mid-air Etherwarp aim: quicker than the preset, calmer than an AOTV flick. */
    fun needsEtherAerialRotation(player: LocalPlayer?): Boolean =
        activeEdge()?.kind == TikiTransitGraph.EdgeKind.ETHERWARP && player != null && !player.onGround()

    /** True on back-to-back grounded Etherwarps AND grounded AOTV curve liftoff (curved fast turn without pause). */
    fun needsFastChainRotation(player: LocalPlayer?): Boolean {
        val edge = activeEdge() ?: return false
        if (edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN && !chainSettlingWalk && (player == null || player.onGround())) {
            return true
        }
        return edge.kind == TikiTransitGraph.EdgeKind.ETHERWARP && chainedEther && (player == null || player.onGround())
    }

    fun currentPhaseLabel(): String {
        val edge = activeEdge() ?: return "Traveling"
        return when (edge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> when {
                chainSettlingWalk -> "Settling"
                chainLandingWaitTicks > 0 -> "Landing"
                else -> "AOTV Curve (${min(chainIndex + 1, max(1, chainPoints.size))}/${max(1, chainPoints.size)})"
            }
            TikiTransitGraph.EdgeKind.ETHERWARP -> "Etherwarping"
            TikiTransitGraph.EdgeKind.AOTV_HOP -> if (hopClicked) "AOTV Landing" else "AOTV Hop"
            TikiTransitGraph.EdgeKind.FALL -> "Dropping"
            TikiTransitGraph.EdgeKind.WALK -> "Walking"
        }
    }

    fun resolveNode(id: Int): TikiTransitGraph.Node? = syntheticNodes[id] ?: graph?.node(id)

    fun start(
        graph: TikiTransitGraph?,
        route: List<TikiTransitGraph.Edge>,
        client: Minecraft,
        targetTiki: BlockPos? = null,
        synNodes: Map<Int, TikiTransitGraph.Node> = emptyMap(),
        endMidAir: Boolean = false,
    ) {
        clear(client)
        offRouteFailed = false
        this.endMidAir = endMidAir
        this.graph = graph
        this.syntheticNodes = synNodes
        this.targetTikiCoord = targetTiki?.immutable()
        this.edges = route
        this.edgeIndex = 0
        this.shortcutTick = 0
        legTempoBias = ThreadLocalRandom.current().nextDouble()
        lookSkipLogged = false
        beginCurrentEdge()
    }

    /** Scouting legs only: once the last hop lands, hand back mid-air instead of waiting to touch ground. */
    private var endMidAir = false

    /** Set when a teleport landed too far from its prediction; the next tick fails the route so the macro re-plans. */
    private var offRouteErr = -1.0
    private var offRouteFailed = false

    /** True once after a route was stopped because a teleport landed off-route. */
    fun consumeOffRoute(): Boolean {
        val v = offRouteFailed
        offRouteFailed = false
        return v
    }

    fun clear(@Suppress("UNUSED_PARAMETER") client: Minecraft? = null) {
        offRouteErr = -1.0
        pathWalker.clear()
        walkSearch = null
        walkFailStrikes = 0
        walkDirectFallback = false
        walkDirectSpent = false
        walkLastProgressPos = null
        walkStuckTicks = 0
        walkLookPoint = null
        chosenEtherFloor = null
        chosenEtherAim = null
        etherBounceAim = null
        etherSneakTicks = 0
        etherSettledTicks = 0
        etherWaitingLanding = false
        etherClickedFrom = null
        etherWaitTicks = 0
        etherAimWaitTicks = 0
        etherInvalidWhileAimedTicks = 0
        etherRescueUsed = false
        etherRescueTicks = 0
        etherRescueLockTicks = 0
        etherClickRetries = 0
        chainedFromAotv = false
        chainedEther = false
        chainPoints = emptyList()
        chainIndex = 0
        chainInFlight = 0
        chainClicksSent = 0
        chainHopsLanded = 0
        chainLastPos = null
        chainPredictedPos = null
        chainStallTicks = 0
        clearUnblock()
        chainLandingWaitTicks = 0
        chainSettlingWalk = false
        pendingPredictions.clear()
        verifyMarks.clear()
        hopClicked = false
        hopClickedFrom = null
        hopMoved = false
        hopRetries = 0
        hopClickedMs = 0L
        hopWaitTicks = 0
        fallAirborne = false
        fallTicks = 0
        edges = emptyList()
        syntheticNodes = emptyMap()
        targetTikiCoord = null
        edgeIndex = 0
        shortcutTick = 0
    }

    /** Called when a server position packet confirms a teleport jump while a route is running. */
    fun onServerTeleportConfirmed(before: Vec3? = null, after: Vec3? = null) {
        if (chainInFlight > 0) chainInFlight--
        chainStallTicks = 0
        clearUnblock()
        if (after != null) {
            chainLastPos = after
            if (chainInFlight == 0) chainPredictedPos = after
            val pred = if (pendingPredictions.isNotEmpty()) pendingPredictions.removeFirst() else null
            if (pred != null) {
                val err = after.distanceTo(pred.predictedPos)
                val actGain = before?.distanceTo(after) ?: pred.fromPos.distanceTo(after)
                val off = when (pred.kind) {
                    // AOTV: judged by the click ray, so a longer flight than the client trace predicted stays on route.
                    "AOTV" -> TikiDecideLogic.tpOffRay(
                        pred.fromPos.x, pred.fromPos.y, pred.fromPos.z,
                        pred.predictedPos.x, pred.predictedPos.y, pred.predictedPos.z, after.x, after.y, after.z,
                    )
                    "EW" -> TikiDecideLogic.tpOffRoute(err)
                    else -> false
                }
                if (off) offRouteErr = err
                if (pred.kind == "AOTV" && actGain > pred.predictedGain + 2.0) logGainMismatch(pred)
                verifyMarks.addLast(TeleportVerifyMark(pred.kind, pred.predictedPos, after, err, Util.getMillis()))
                while (verifyMarks.size > 8) verifyMarks.removeFirst()
                log(
                    "tp-verify kind=${pred.kind} pred=${fmtVec(pred.predictedPos)} act=${fmtVec(after)} " +
                        "err=${fmt(err)}m gain=${fmt(pred.predictedGain)}->${fmt(actGain)} pitch=${fmt(pred.pitch.toDouble())}",
                )
            }
        }
        if (hopClicked && !hopMoved && before != null && after != null &&
            TikiLivePlannerLogic.hasTeleportDeparted(before.x, before.y, before.z, after.x, after.y, after.z)
        ) {
            hopMoved = true
            hopWaitTicks = 0
        }
    }

    fun tick(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TravelParams,
        holdClicks: Boolean,
    ): Status {
        if (edgeIndex >= edges.size) return Status.ARRIVED
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)

        // Natural skull-reach arrival: stop traveling the instant we stand within unobstructed skull reach of our EXACT target Tiki!
        val tikiGoal = targetTikiCoord
        if (tikiGoal != null && player.onGround() && TikiLivePlanner.canReachTikiSkulls(level, player, tikiGoal)) {
            input.stand(false)
            input.sneak(keepSneakAtTiki(player))
            log("arrived naturally within skull reach of ${tikiGoal.x},${tikiGoal.y},${tikiGoal.z}")
            return Status.ARRIVED
        }

        if (offRouteErr >= 0.0) {
            log("tp off-route err=${fmt(offRouteErr)} -> replan")
            offRouteErr = -1.0
            offRouteFailed = true
            input.stand(false)
            input.sneak(false)
            return Status.FAILED
        }

        // Dynamic direct-Etherwarp OR direct-walk exit while grounded on a multi-edge route when already close to Tiki!
        if (tikiGoal != null && player.onGround() && ++shortcutTick % 5 == 0) {
            val curKind = edges[edgeIndex].kind
            val remaining = edges.size - edgeIndex
            val distToTiki = player.position().distanceTo(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.5, tikiGoal.z + 0.5))
            if (remaining > 1 && distToTiki <= 9.5) {
                val directFloor = TikiLivePlanner.collectTikiFloorCandidates(level, player, tikiGoal, player.position())
                    .firstOrNull { gf ->
                        abs(gf.y + 1.0 - player.y) <= 2.0 &&
                            TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5))
                    }
                if (directFloor != null) {
                    pivotToDirectWalk(directFloor, tikiGoal)
                    log("corridor early-exit -> direct walk to ${directFloor.x},${directFloor.y},${directFloor.z}")
                }
            }
            if (curKind != TikiTransitGraph.EdgeKind.AOTV_CHAIN &&
                (remaining > 1 || (curKind == TikiTransitGraph.EdgeKind.WALK && distToTiki > 8.5)) &&
                distToTiki in 8.5..min(params.etherReach, 30.0)
            ) {
                val direct = TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, player.position(), tikiGoal, min(params.etherReach, 30.0))
                    ?.takeIf { (floor, _) ->
                        // Only a shortcut a player would take: no warping up, no tiny warp.
                        val land = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                        TikiMoveRules.etherwarpStylePenalty(player.y, land.y, player.position().distanceTo(land), true, land.y) == 0.0
                    }
                if (direct != null) {
                    pivotToDirectEtherwarp(direct.first, direct.second, tikiGoal)
                    log("corridor early-exit -> direct 1-hop Etherwarp to ${direct.first.x},${direct.first.y},${direct.first.z}")
                }
            }
        }

        var immediateDispatched = false
        while (edgeIndex < edges.size) {
            val edge = edges[edgeIndex]
            val toNode = resolveNode(edge.toId) ?: return Status.FAILED
            if (edge.kind != TikiTransitGraph.EdgeKind.WALK) {
                input.turnFirst(0.0)
            }

            val stepStatus = when (edge.kind) {
                TikiTransitGraph.EdgeKind.AOTV_CHAIN -> tickAotvChain(client, player, level, region, toNode, edge, input, look, items, params, holdClicks)
                TikiTransitGraph.EdgeKind.ETHERWARP -> tickEtherwarp(client, player, level, painted, region, toNode, edge, input, look, items, params, holdClicks)
                TikiTransitGraph.EdgeKind.AOTV_HOP -> tickAotvHop(client, player, level, region, toNode, edge, input, look, items, params, holdClicks)
                TikiTransitGraph.EdgeKind.FALL -> tickFall(player, level, toNode, input, look)
                TikiTransitGraph.EdgeKind.WALK -> tickWalk(client, player, level, region, toNode, input, look, items, params)
            }

            when (stepStatus) {
                Status.RUNNING -> return Status.RUNNING
                Status.ARRIVED -> {
                    val secs = (Util.getMillis() - edgeStartedMs) / 1000.0
                    if (edge.id > 0) graph?.recordEdgeOutcome(edge.id, true, secs)
                    log("edge ok id=${edge.id} kind=${edge.kind} to=${edge.toId} secs=${fmt(secs)}")
                    val prevKind = edge.kind
                    edgeIndex++
                    if (edgeIndex >= edges.size) {
                        input.stand(false)
                        input.sneak(keepSneakAtTiki(player))
                        return Status.ARRIVED
                    }
                    beginCurrentEdge(prevKind)
                    val nextKind = edges[edgeIndex].kind
                    if (!immediateDispatched && nextKind == TikiTransitGraph.EdgeKind.ETHERWARP) {
                        immediateDispatched = true
                        continue
                    }
                    return Status.RUNNING
                }
                Status.FAILED -> {
                    if (edge.id > 0) graph?.recordEdgeOutcome(edge.id, false)
                    log("edge failed id=${edge.id} kind=${edge.kind} from=${edge.fromId} to=${edge.toId}")
                    input.stand(false)
                    input.sneak(false)
                    return Status.FAILED
                }
            }
        }
        return Status.ARRIVED
    }

    /** Whether sprinting toward the first hop is safe: clear trace from a block ahead, level floor there, aim not steeply down. */
    private fun sprintLaunchSafe(level: ClientLevel, player: LocalPlayer, angles: SmoothRotation.LookAngles, reach: Double): Boolean {
        val rad = Math.toRadians(angles.yaw.toDouble())
        val ahead = player.position().add(-kotlin.math.sin(rad), 0.0, kotlin.math.cos(rad))
        val dir = Vec3.directionFromRotation(angles.pitch, angles.yaw)
        val trace = InstantTransmission.trace(EtherwarpSim.probe(level), ahead.x, ahead.y, ahead.z, dir.x, dir.y, dir.z, reach, 0.1)
        val here = TikiLivePlanner.findSolidFloorAt(level, player.blockPosition())
        val there = TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(ahead.x, player.y, ahead.z))
        val level0 = here != null && there != null && here.y == there.y
        return TikiCurveLogic.shouldSprintBeforeLaunch(trace.moved && trace.distance >= 4.0, level0, angles.pitch.toDouble())
    }

    private fun pivotToDirectEtherwarp(floor: BlockPos, aim: Vec3, tikiGoal: BlockPos) {
        val synId = -99
        val destNode = TikiTransitGraph.Node(
            synId, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
            TikiTransitGraph.NodeKind.TIKI_SPOT, tikiGoal.x, tikiGoal.y, tikiGoal.z, true,
        )
        val synMap = HashMap(syntheticNodes)
        synMap[synId] = destNode
        syntheticNodes = synMap
        edges = listOf(
            TikiTransitGraph.Edge(
                id = -99, fromId = -1, toId = synId, kind = TikiTransitGraph.EdgeKind.ETHERWARP,
                costSeconds = 0.55,
                targetFloorX = floor.x, targetFloorY = floor.y, targetFloorZ = floor.z,
                aimX = aim.x, aimY = aim.y, aimZ = aim.z,
            ),
        )
        edgeIndex = 0
        beginCurrentEdge()
    }

    private fun pivotToDirectWalk(floor: BlockPos, tikiGoal: BlockPos) {
        val synId = -98
        val destNode = TikiTransitGraph.Node(
            synId, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
            TikiTransitGraph.NodeKind.TIKI_SPOT, tikiGoal.x, tikiGoal.y, tikiGoal.z, true,
        )
        val synMap = HashMap(syntheticNodes)
        synMap[synId] = destNode
        syntheticNodes = synMap
        edges = listOf(
            TikiTransitGraph.Edge(
                id = -98, fromId = -1, toId = synId, kind = TikiTransitGraph.EdgeKind.WALK,
                costSeconds = 0.6,
            ),
        )
        edgeIndex = 0
        beginCurrentEdge()
    }

    private fun beginCurrentEdge(prevKind: TikiTransitGraph.EdgeKind? = null) {
        pathWalker.clear()
        walkSearch = null
        walkFailStrikes = 0
        walkDirectFallback = false
        walkDirectSpent = false
        walkLastProgressPos = null
        walkStuckTicks = 0
        walkLookPoint = null
        chosenEtherFloor = null
        chosenEtherAim = null
        etherBounceAim = null
        etherSneakTicks = 0
        etherSettledTicks = 0
        etherWaitingLanding = false
        etherClickedFrom = null
        etherWaitTicks = 0
        etherAimWaitTicks = 0
        etherInvalidWhileAimedTicks = 0
        etherRescueUsed = false
        etherRescueTicks = 0
        etherRescueLockTicks = 0
        etherClickRetries = 0
        chainedFromAotv = prevKind == TikiTransitGraph.EdgeKind.AOTV_CHAIN || prevKind == TikiTransitGraph.EdgeKind.AOTV_HOP
        chainedEther = prevKind == TikiTransitGraph.EdgeKind.ETHERWARP
        chainIndex = 0
        chainInFlight = 0
        chainClicksSent = 0
        chainHopsLanded = 0
        chainLastPos = null
        chainPredictedPos = null
        chainStallTicks = 0
        clearUnblock()
        chainLandingWaitTicks = 0
        chainSettlingWalk = false
        pendingPredictions.clear()
        hopClicked = false
        hopClickedFrom = null
        hopMoved = false
        hopRetries = 0
        hopClickedMs = 0L
        hopWaitTicks = 0
        fallAirborne = false
        fallTicks = 0
        fallStartY = Double.NaN
        edgeStartedMs = Util.getMillis()

        val edge = activeEdge() ?: return
        walkShortTeleport(edge)
        if (edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN) {
            val dest = resolveNode(edge.toId)
            val list = ArrayList<TikiTransitGraph.CurveSample>(edge.curve.size + 1)
            list.addAll(edge.curve)
            val nextIsEther = edgeIndex + 1 < edges.size && edges[edgeIndex + 1].kind == TikiTransitGraph.EdgeKind.ETHERWARP
            if (edge.id > 0 && !nextIsEther && dest != null &&
                (list.isEmpty() || hypot(list.last().x - dest.x, list.last().z - dest.z) > 6.0)
            ) {
                list.add(TikiTransitGraph.CurveSample(dest.x, dest.y, dest.z, 0f, 0f, 130L))
            }
            chainPoints = list
        }
    }

    /** A warp of a few blocks over level ground becomes a walk, whichever planner or recording asked for it. */
    private fun walkShortTeleport(edge: TikiTransitGraph.Edge) {
        if (edge.kind != TikiTransitGraph.EdgeKind.ETHERWARP && edge.kind != TikiTransitGraph.EdgeKind.AOTV_HOP) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val node = resolveNode(edge.toId) ?: return
        val from = player.position()
        val to = Vec3(node.x, node.y, node.z)
        val flat = hypot(to.x - from.x, to.z - from.z)
        if (!TikiMoveRules.walkInsteadOfTeleport(
                player.onGround(), flat, to.y - from.y, TikiTerrainProbes.hasClearGroundWalkLine(level, player, from, to),
            )
        ) {
            return
        }
        val updated = edges.toMutableList()
        updated[edgeIndex] = edge.copy(kind = TikiTransitGraph.EdgeKind.WALK)
        edges = updated
        log("walk instead of ${edge.kind} dist=${fmt(flat)}")
    }

    // ------------------------------------------------------------------ AOTV curved spam (Tiki-to-Tiki)

    private fun tickAotvChain(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        edge: TikiTransitGraph.Edge,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TravelParams,
        holdClicks: Boolean,
    ): Status {
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        val distToDest = player.position().distanceTo(destVec)
        val nextEdge = edges.getOrNull(edgeIndex + 1)
        val nextIsEther = nextEdge?.kind == TikiTransitGraph.EdgeKind.ETHERWARP

        // Seamless mid-air early pivot: if this curve finishes with an Etherwarp and the target Etherwarp floor
        // is ALREADY green AND gravity-safe across the next 4 ticks from our live position, pivot IMMEDIATELY!
        if (nextIsEther && params.canEther && chainClicksSent >= 1 && chainInFlight == 0) {
            val nextFloor = BlockPos(nextEdge.targetFloorX, nextEdge.targetFloorY, nextEdge.targetFloorZ)
            // The aim must stay visible for the whole sneak + wand switch + turn, or an edge floor drops out of sight.
            val handoffHold = TikiMoveRules.etherHandoffHoldTicks(
                turnDegrees(player, Vec3(nextFloor.x + 0.5, nextFloor.y + 1.0, nextFloor.z + 0.5)),
                items.holding(player, params.teleportSlot),
            )
            val liveAim = TikiLivePlanner.findAirSafeEtherAimOnBlock(
                level, player, region, player.position(), player.deltaMovement.y, nextFloor, params.etherReach, handoffHold,
            )
            if (liveAim != null) {
                log("aotv curve early handoff -> Etherwarp floor=${nextFloor.x},${nextFloor.y},${nextFloor.z} after $chainClicksSent hops")
                return Status.ARRIVED
            }
            val tikiGoal = targetTikiCoord
            if (tikiGoal != null && player.position().distanceTo(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.5, tikiGoal.z + 0.5)) <= params.etherReach - 1.5) {
                val goalCandidates = TikiLivePlanner.collectTikiFloorCandidates(level, player, tikiGoal, player.position())
                val alt = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(
                    level, player, region, player.position(), player.deltaMovement.y, goalCandidates, params.etherReach, handoffHold,
                )
                if (alt != null) {
                    val altFloor = alt.first
                    val altAim = alt.second
                    val altId = -1399
                    val altNode = TikiTransitGraph.Node(
                        altId, altFloor.x + 0.5, altFloor.y + 1.0, altFloor.z + 0.5,
                        TikiTransitGraph.NodeKind.TIKI_SPOT, tikiGoal.x, tikiGoal.y, tikiGoal.z, true,
                    )
                    val synMap = HashMap(syntheticNodes)
                    synMap[altId] = altNode
                    syntheticNodes = synMap
                    val replacedEdge = TikiTransitGraph.Edge(
                        id = nextEdge.id,
                        fromId = nextEdge.fromId,
                        toId = altId,
                        kind = TikiTransitGraph.EdgeKind.ETHERWARP,
                        costSeconds = nextEdge.costSeconds,
                        targetFloorX = altFloor.x,
                        targetFloorY = altFloor.y,
                        targetFloorZ = altFloor.z,
                        aimX = altAim.x,
                        aimY = altAim.y,
                        aimZ = altAim.z,
                    )
                    val updated = edges.toMutableList()
                    updated[edgeIndex + 1] = replacedEdge
                    edges = updated
                    log("aotv curve early handoff -> alt Etherwarp floor=${altFloor.x},${altFloor.y},${altFloor.z}")
                    return Status.ARRIVED
                }
            }
        }

        if (nextIsEther && chainInFlight == 0 && distToDest <= 6.5) return Status.ARRIVED
        if (!nextIsEther && player.onGround() && distToDest <= ARRIVAL_RADIUS) return Status.ARRIVED

        // Scouting (no target Tiki): the last hop has landed, so hand back mid-air and let the macro plan the next leg.
        if (!nextIsEther && endMidAir && chainIndex >= chainPoints.size && chainInFlight == 0 &&
            edgeIndex >= edges.size - 1 && !player.onGround()
        ) {
            input.sneak(false)
            log("aotv explore leg done mid-air y=${"%.1f".format(Locale.ROOT, player.y)}")
            return Status.ARRIVED
        }

        // If all curve hops completed and we're waiting to touch down on the verified landing floor:
        if (!nextIsEther && chainIndex >= chainPoints.size) {
            input.sneak(false)
            if (!player.onGround()) {
                val flatErr = hypot(destVec.x - player.x, destVec.z - player.z)
                val tikiGoal = targetTikiCoord
                if (tikiGoal != null && params.canEther &&
                    (flatErr > 4.5 || TikiLivePlanner.findClearGroundBelow(level, player.position(), 14) == null)
                ) {
                    val goalCandidates = TikiLivePlanner.collectTikiFloorCandidates(level, player, tikiGoal, player.position())
                    val alt = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(
                        level, player, region, player.position(), player.deltaMovement.y, goalCandidates, params.etherReach, MIN_FALL_HOLD_TICKS,
                    )
                    if (alt != null) {
                        pivotToDirectEtherwarp(alt.first, alt.second, tikiGoal)
                        log("aotv curve mid-air rescue -> Etherwarp ${alt.first.x},${alt.first.y},${alt.first.z}")
                        return Status.RUNNING
                    }
                }
                if (flatErr in 0.65..6.5 && player.y >= destVec.y - 0.5) {
                    val steerYaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                    input.walk(steerYaw, sprint = false, jump = false)
                    look.lookAt(destVec.add(0.0, 0.8, 0.0))
                } else {
                    input.stand(false)
                }
                if (++chainLandingWaitTicks > 65) {
                    input.stand(false)
                    log("aotv curve landing timeout while airborne")
                    return Status.FAILED
                }
                return Status.RUNNING
            }
            input.stand(false)
            if (targetTikiCoord == null || distToDest <= 4.0) return Status.ARRIVED
            chainSettlingWalk = true
            return tickWalk(client, player, level, region, toNode, input, look, items, params)
        }

        if (!nextIsEther && (chainSettlingWalk || (distToDest <= 4.5 && player.onGround()))) {
            chainSettlingWalk = true
            return tickWalk(client, player, level, region, toNode, input, look, items, params)
        }

        if (!params.canInstant || params.teleportSlot !in 0..8) {
            return tickWalk(client, player, level, region, toNode, input, look, items, params)
        }

        val now = Util.getMillis()
        if (now - edgeStartedMs > MAX_CHAIN_DURATION_MS || chainClicksSent > MAX_CHAIN_CLICKS) {
            return Status.FAILED
        }

        // Release in-flight latch on actual teleport movement OR after lag timeout so server lag never deadlocks!
        val prevPos = chainLastPos
        if (prevPos != null && TikiCurveLogic.isHopLanding(player.position().distanceTo(prevPos), chainInFlight)) {
            chainInFlight = max(0, chainInFlight - 1)
            chainStallTicks = 0
            clearUnblock()
            // Planned landing vs where the hop really ended: shows blocks that appeared or vanished since planning.
            val expected = chainPoints.getOrNull(chainHopsLanded)
            if (expected != null && chainHopsLanded < 24) {
                val err = player.position().distanceTo(Vec3(expected.x, expected.y, expected.z))
                log("aotv hop landed hop=${chainHopsLanded + 1}/${chainPoints.size} exp=${fmt(expected.x)},${fmt(expected.y)},${fmt(expected.z)} act=${fmt(player.x)},${fmt(player.y)},${fmt(player.z)} err=${fmt(err)}")
            }
            chainHopsLanded++
        } else if (chainInFlight > 0 && now - chainLastClickMs > 380L) {
            chainInFlight = 0
        }
        chainLastPos = player.position()

        // Advance curve index using forward-progress segment projection so gravity drop NEVER traps us on idx=0!
        chainIndex = TikiCurveLogic.advanceIndex(chainPoints, chainIndex, player.x, player.y, player.z, 4.6)
        if (chainIndex >= chainPoints.size) {
            if (nextIsEther) {
                if (chainInFlight == 0) return Status.ARRIVED
                val nowWait = Util.getMillis()
                input.sneak(nowWait - chainLastClickMs >= 45L)
                val aimPt = Vec3(nextEdge.aimX, nextEdge.aimY, nextEdge.aimZ)
                if (aimPt.lengthSqr() > 1.0 && chainPoints.isNotEmpty()) {
                    val crouchOrigin = Vec3(chainPoints.last().x, chainPoints.last().y + EtherwarpMath.SNEAK_EYE_HEIGHT, chainPoints.last().z)
                    val angles = SmoothRotation.lookAt(crouchOrigin, aimPt)
                    look.lookAlong(angles.yaw, angles.pitch, true)
                }
                if (++chainStallTicks > 20) return Status.ARRIVED
                return Status.RUNNING
            }
            chainLandingWaitTicks = 0
            return Status.RUNNING
        }

        // Check corridor drift: if knocked far off the arc, fail cleanly so TikiMacro can recover/re-plan.
        if (TikiCurveLogic.isOffCorridor(chainPoints, chainIndex, player.x, player.y, player.z, max(18.0, edge.corridorRadius * 6.5))) {
            log("aotv curve off-corridor idx=$chainIndex distDest=${fmt(distToDest)}")
            return Status.FAILED
        }

        // Start switching hotbar early (zero 200ms idle pause before turning).
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)

        // If all planned AOTV clicks have already been sent: never fire an unplanned N+1 click!
        // When an Etherwarp follows, pre-sweep camera toward the Etherwarp aim while the last AOTV packet lands,
        // and pre-sneak once one client tick (45ms) has elapsed after the unsneaked final AOTV click.
        if (chainClicksSent >= chainPoints.size) {
            if (nextIsEther) {
                if (now - chainLastClickMs >= 45L) {
                    input.sneak(true)
                } else {
                    input.sneak(false)
                }
                val nextFloor = BlockPos(nextEdge.targetFloorX, nextEdge.targetFloorY, nextEdge.targetFloorZ)
                val aimPt = Vec3(nextEdge.aimX, nextEdge.aimY, nextEdge.aimZ)
                if (aimPt.lengthSqr() > 1.0) {
                    if (chainInFlight > 0 && chainPoints.isNotEmpty()) {
                        val crouchOrigin = Vec3(chainPoints.last().x, chainPoints.last().y + EtherwarpMath.SNEAK_EYE_HEIGHT, chainPoints.last().z)
                        val angles = SmoothRotation.lookAt(crouchOrigin, aimPt)
                        look.lookAlong(angles.yaw, angles.pitch, true)
                    } else {
                        look.lookAtWarpPoint(aimPt)
                    }
                }
                if (chainInFlight == 0) {
                    log("aotv curve complete (${chainClicksSent}/${chainPoints.size}) -> Etherwarp ${nextFloor.x},${nextFloor.y},${nextFloor.z}")
                    return Status.ARRIVED
                }
            } else {
                input.sneak(false)
                if (chainInFlight == 0) {
                    chainIndex = chainPoints.size
                    chainLandingWaitTicks = 0
                    return Status.RUNNING
                }
            }
            if (++chainStallTicks > 20) {
                if (nextIsEther) return Status.ARRIVED
                log("aotv curve lag-wait timeout clicks=$chainClicksSent idx=$chainIndex")
                return Status.FAILED
            }
            return Status.RUNNING
        }
        input.sneak(false)

        // Smooth continuous eye-height lookahead sweep from live or predicted position so 8-10 CPS AOTV hops pipeline cleanly.
        val traceOrigin = if (chainInFlight > 0 && chainPredictedPos != null) chainPredictedPos!! else player.position()
        val aimOrigin = traceOrigin.add(0.0, player.eyeHeight.toDouble(), 0.0)
        val rawSweep = TikiCurveLogic.effectiveSweepIndex(chainIndex, chainClicksSent, chainPoints.size)
        val sweepIdx = TikiCurveLogic.forwardIndex(chainPoints, rawSweep, traceOrigin.x, traceOrigin.z)
        if (sweepIdx != rawSweep && !lookSkipLogged) {
            lookSkipLogged = true
            log("look skip-back idx=$rawSweep->$sweepIdx")
        }
        val targetPt = TikiCurveLogic.lookaheadTarget(chainPoints, sweepIdx, traceOrigin.x, traceOrigin.y, traceOrigin.z)
        val aimTarget = TikiCurveLogic.computeEyeAimTarget(
            targetPt.x, targetPt.y, targetPt.z,
            player.eyeHeight.toDouble(),
            player.deltaMovement.y,
            !player.onGround(),
        )
        var wantedAngles = SmoothRotation.lookAt(aimOrigin, Vec3(aimTarget.x, aimTarget.y, aimTarget.z))
        // Nothing in flight (ground or air): if the look-ahead aim runs into a block, aim at the plan's own next
        // point (then that point raised 1 or 2 blocks) so the teleport is not fired into a wall or the floor.
        if (chainInFlight == 0 && chainIndex < chainPoints.size &&
            aimGain(level, traceOrigin, wantedAngles, params.instantReach) < 4.0
        ) {
            val next = chainPoints[chainIndex]
            for (up in doubleArrayOf(0.0, 1.0, 2.0)) {
                val alt = SmoothRotation.lookAt(aimOrigin, Vec3(next.x, next.y + player.eyeHeight + up, next.z))
                if (aimGain(level, traceOrigin, alt, params.instantReach) >= 4.0) {
                    wantedAngles = alt
                    break
                }
            }
        }
        unblockAim?.let { wantedAngles = SmoothRotation.lookAt(aimOrigin, it) }
        look.lookAlong(wantedAngles.yaw, wantedAngles.pitch, false)

        // Before the first hop the sprint only runs where it is safe; otherwise stand and aim (no running along a
        // bridge or into the floor while a downward hop cannot fire).
        if (player.onGround() && (chainClicksSent > 0 || sprintLaunchSafe(level, player, wantedAngles, params.instantReach))) {
            input.walk(wantedAngles.yaw, true, false)
        } else {
            input.stand(false)
        }

        if (holdClicks || !items.holding(player, params.teleportSlot)) return Status.RUNNING

        // Safety trace along the player's LIVE look direction from traceOrigin before clicking.
        val aimErr = look.residualDegrees(player)
        val liveDir = player.getViewVector(1.0f)
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level),
            traceOrigin.x, traceOrigin.y, traceOrigin.z,
            liveDir.x, liveDir.y, liveDir.z,
            params.instantReach,
            0.1,
        )
        val crossesShut = trace.moved && region.crossesShut(traceOrigin, Vec3(trace.x, trace.y, trace.z), player.bbWidth * 0.5, 1.8)
        val elapsed = now - chainLastClickMs
        val effectiveGap = chainNextGapMs.coerceIn(params.spamGapMinMs.toLong(), max(params.spamGapMinMs.toLong(), params.spamGapMaxMs.toLong()))
        val maxPipe = TikiCurveLogic.maxPipelineForSegment(chainPoints, sweepIdx, traceOrigin.x, traceOrigin.y, traceOrigin.z)
        val tol = TikiCurveLogic.clickToleranceDeg(player.onGround(), chainClicksSent, params.curveAimToleranceDeg, maxPipe)

        if (TikiCurveLogic.shouldFireClick(
                aimErrorDeg = aimErr,
                toleranceDeg = tol,
                elapsedMs = elapsed,
                gapMs = effectiveGap,
                inFlight = chainInFlight,
                maxInFlight = maxPipe,
                traceGain = if (trace.moved) trace.distance else 0.0,
                minGain = 4.0,
                crossesShut = crossesShut,
            )
        ) {
            val picked = player.raycastHitResult(1.0f, player)
            val blockedByInteractive = when (picked) {
                is BlockHitResult -> level.getBlockState(picked.blockPos).block is AbstractSkullBlock
                else -> picked.type != HitResult.Type.MISS
            }
            if (!blockedByInteractive) {
                SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
                SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
                chainLastClickMs = now
                lastTeleportClickMs = now
                chainInFlight++
                chainClicksSent++
                chainStallTicks = 0
                clearUnblock()
                val predLanding = Vec3(trace.x, trace.y, trace.z)
                chainPredictedPos = predLanding
                pushPendingPrediction("AOTV", traceOrigin, predLanding, trace.distance, player.yRot, player.xRot, now)
                chainNextGapMs = TikiMoveRules.spamGapMs(
                    params.spamGapMinMs, params.spamGapMaxMs, legTempoBias, ThreadLocalRandom.current().nextDouble(),
                )
                log("aotv curve click #$chainClicksSent idx=$sweepIdx/${chainPoints.size} err=${fmt(aimErr)} gain=${fmt(trace.distance)} pipe=$chainInFlight/$maxPipe")
                if (nextIsEther && chainClicksSent >= chainPoints.size && chainPoints.isNotEmpty()) {
                    val aimPt = Vec3(nextEdge.aimX, nextEdge.aimY, nextEdge.aimZ)
                    if (aimPt.lengthSqr() > 1.0) {
                        val crouchOrigin = Vec3(predLanding.x, predLanding.y + EtherwarpMath.SNEAK_EYE_HEIGHT, predLanding.z)
                        val angles = SmoothRotation.lookAt(crouchOrigin, aimPt)
                        look.lookAlong(angles.yaw, angles.pitch, true)
                    }
                }
            }
        } else if (chainInFlight == 0 && elapsed >= effectiveGap) {
            // Idle with nothing in flight: turning counts too, an aim into a wall or the floor counts most.
            val blocked = !trace.moved || trace.distance < 4.0
            val wallHit = !trace.moved || trace.distance < 1.0
            chainStallTicks += TikiCurveLogic.chainStallWeight(aimErr, blocked, wallHit)
            // Aimed but into a block: turning more will not help, so aim around it now or give the route up.
            if (blocked && aimErr <= tol) {
                if (++blockedAimedTicks >= BLOCKED_AIM_TICKS) tryUnblock(level, player, traceOrigin, aimTarget.x, aimTarget.y, aimTarget.z, params)
            } else {
                blockedAimedTicks = 0
            }
        }

        if (TikiCurveLogic.chainStalled(chainStallTicks)) {
            log("aotv curve stalled points=$chainStallTicks idx=$chainIndex err=${fmt(aimErr)} gain=${fmt(trace.distance)} shut=$crossesShut hold=$holdClicks air=${!player.onGround()}")
            val tikiGoal = targetTikiCoord
            if (!player.onGround() && tikiGoal != null && params.canEther) {
                val goalCandidates = TikiLivePlanner.collectTikiFloorCandidates(level, player, tikiGoal, player.position())
                val alt = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(
                    level, player, region, player.position(), player.deltaMovement.y, goalCandidates, params.etherReach, MIN_FALL_HOLD_TICKS,
                )
                if (alt != null) {
                    pivotToDirectEtherwarp(alt.first, alt.second, tikiGoal)
                    log("aotv curve stall rescue -> Etherwarp ${alt.first.x},${alt.first.y},${alt.first.z}")
                    return Status.RUNNING
                }
            }
            // Re-plan from where the player is (also mid-air) instead of a recover strike.
            offRouteFailed = true
            return Status.FAILED
        }
        return Status.RUNNING
    }

    // ------------------------------------------------------------------ Etherwarp (fast aerial + lead-compensated + rescue)

    private fun tickEtherwarp(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        edge: TikiTransitGraph.Edge,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TravelParams,
        holdClicks: Boolean,
    ): Status {
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        if (player.onGround() && player.position().distanceTo(destVec) <= ARRIVAL_RADIUS) {
            input.sneak(edgeIndex == edges.lastIndex && keepSneakAtTiki(player))
            return Status.ARRIVED
        }
        if (!params.canEther || params.teleportSlot !in 0..8) return Status.FAILED

        if (etherWaitingLanding) {
            input.stand(false)
            // Hold the view where the click was made: a warp-point target recomputed from the teleported position would swing it back.
            look.lookAlong(player.yRot, player.xRot, true)
            etherWaitTicks++
            val from = etherClickedFrom ?: player.position()
            val cur = player.position()
            val expectedLand = chosenEtherFloor?.let { Vec3(it.x + 0.5, it.y + 1.05, it.z + 0.5) } ?: destVec
            if (TikiLivePlannerLogic.isEtherwarpLanded(
                    from.x, from.y, from.z, cur.x, cur.y, cur.z, expectedLand.x, expectedLand.y, expectedLand.z,
                )
            ) {
                etherWaitingLanding = false
                // The last warp onto the Tiki keeps sneak down for the walk-in and the sneaking clicks.
                input.sneak(edgeIndex == edges.lastIndex && keepSneakAtTiki(player))
                log("etherwarp landed errToNode=${fmt(cur.distanceTo(expectedLand))} ticks=$etherWaitTicks rescue=$etherRescueUsed")
                if (!etherRescueUsed) return Status.ARRIVED
                val tikiGoal = targetTikiCoord
                val nearGoal = tikiGoal != null && cur.distanceTo(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.5, tikiGoal.z + 0.5)) <= 12.0
                return if (nearGoal) Status.ARRIVED else Status.FAILED
            }
            // Lag-eaten Etherwarp retry: if motionless at click origin after 10 ticks (~500ms) and still aimed green, retry once!
            val moved = cur.distanceTo(from)
            if (TikiLivePlannerLogic.shouldRetryLaggedTeleport(etherWaitTicks, etherClickRetries, moved)) {
                val floor = chosenEtherFloor
                if (floor != null && player.isShiftKeyDown && items.holding(player, params.teleportSlot)) {
                    val v = TeleportCheck.warp(level, player, region, cur, player.getViewVector(1.0f), params.etherReach, expectedLand)
                    if (v.ok) {
                        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
                        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
                        val nowRetry = Util.getMillis()
                        lastEtherClickMs = nowRetry
                        lastTeleportClickMs = nowRetry
                        etherClickRetries++
                        etherWaitTicks = 0
                        log("etherwarp lag-retry click floor=${floor.x},${floor.y},${floor.z}")
                        return Status.RUNNING
                    }
                }
            }
            val maxWait = if (player.onGround()) 30 else 24
            if (etherWaitTicks > maxWait) {
                etherWaitingLanding = false
                input.sneak(false)
                log("etherwarp timeout waiting for landing errToNode=${fmt(cur.distanceTo(expectedLand))} ticks=$etherWaitTicks")
                return Status.FAILED
            }
            return Status.RUNNING
        }

        input.stand(false)
        val airborne = !player.onGround()
        // Engage sneak AND hotbar switch AND camera rotation simultaneously (saves ~150-200ms every Etherwarp!).
        input.sneak(true)
        if (++etherSneakTicks == 1) {
            etherStepStartMs = Util.getMillis()
            etherDwellMs = TikiMoveRules.etherClickDwellMs(ThreadLocalRandom.current().nextDouble(), airborne, MIN_FALL_HOLD_TICKS)
        }
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)

        // Always aim from the player's LIVE crouch eye position so lookAlong matches TeleportCheck.warp and Hypixel!
        val livePos = player.position()

        // If airborne recovery picked an AOTV right-click bounce instead of a second Etherwarp: execute it cleanly without sneaking!
        etherBounceAim?.let { bounceAim ->
            input.sneak(false)
            items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)
            val angles = SmoothRotation.lookAt(player.eyePosition, bounceAim)
            look.lookAlong(angles.yaw, angles.pitch, true)
            if (++etherAimWaitTicks > 12) {
                log("etherwarp fall recovery AOTV bounce timeout")
                return Status.FAILED
            }
            if (holdClicks || player.isShiftKeyDown || !items.holding(player, params.teleportSlot) || look.residualDegrees(player) > 10.0) {
                return Status.RUNNING
            }
            SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
            SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
            lastTeleportClickMs = Util.getMillis()
            log("etherwarp fall recovery -> AOTV right-click bounce")
            etherBounceAim = null
            return Status.FAILED
        }

        if (chosenEtherFloor == null || chosenEtherAim == null) {
            val baseFloor = BlockPos(edge.targetFloorX, edge.targetFloorY, edge.targetFloorZ)
            val chosen = pickEtherFloor(level, player, painted, region, livePos, baseFloor, edge, params.etherReach, params.varyEtherPad)
            if (chosen != null) {
                chosenEtherFloor = chosen.first
                chosenEtherAim = chosen.second
                etherInvalidWhileAimedTicks = 0
                etherRescueUsed = false
                etherRescueTicks = 0
            } else if (airborne) {
                // Lost the planned floor while falling: any other floor beside the target Tiki still in sight wins over a bounce.
                val tikiGoal = targetTikiCoord
                if (tikiGoal != null && edgeIndex == edges.lastIndex) {
                    val goalCandidates = TikiLivePlanner.collectTikiFloorCandidates(level, player, tikiGoal, livePos)
                    TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(
                        level, player, region, livePos, player.deltaMovement.y, goalCandidates, params.etherReach, MIN_FALL_HOLD_TICKS,
                    )?.let { (altFloor, altAim) ->
                        chosenEtherFloor = altFloor
                        chosenEtherAim = altAim
                        etherInvalidWhileAimedTicks = 0
                        log("etherwarp re-pick airborne floor=${altFloor.x},${altFloor.y},${altFloor.z}")
                        return Status.RUNNING
                    }
                }
                if (params.canInstant && params.teleportSlot in 0..8) {
                    val bounce = pickOpenAirAotvBounceAim(level, player, region, livePos, destVec, params.instantReach)
                    if (bounce != null) {
                        etherBounceAim = bounce
                        etherAimWaitTicks = 0
                        input.sneak(false)
                        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)
                        val angles = SmoothRotation.lookAt(player.eyePosition, bounce)
                        look.lookAlong(angles.yaw, angles.pitch, true)
                        return Status.RUNNING
                    }
                }
                log("etherwarp no visible aim to floor=${baseFloor.x},${baseFloor.y},${baseFloor.z} (airborne)")
                log("tp off-route err=n/a -> replan")
                offRouteFailed = true
                input.sneak(false)
                return Status.FAILED
            } else {
                log("etherwarp no visible aim to floor=${baseFloor.x},${baseFloor.y},${baseFloor.z}")
                log("tp off-route err=n/a -> replan")
                offRouteFailed = true
                input.sneak(false)
                return Status.FAILED
            }
        }

        if (etherRescueUsed) {
            etherRescueTicks++
            etherRescueLockTicks++
        }
        val floor = chosenEtherFloor!!
        val aim = chosenEtherAim!!
        look.lookAtWarpPoint(aim)

        if (!items.holding(player, params.teleportSlot)) return Status.RUNNING

        val maxAimTicks = if (airborne) 24 else 30
        if (++etherAimWaitTicks > maxAimTicks) {
            val dbgVerdict = TeleportCheck.warp(level, player, region, livePos, player.getViewVector(1.0f), params.etherReach, chosenEtherFloor?.let { Vec3(it.x + 0.5, it.y + 1.05, it.z + 0.5) })
            input.sneak(false)
            log("etherwarp aim timeout airborne=$airborne residual=${fmt(look.residualDegrees(player))} sneak=${player.isShiftKeyDown} hold=${items.holding(player, params.teleportSlot)} reason='${dbgVerdict.reason}'")
            return Status.FAILED
        }
        val minSneakTicks = 1
        if (holdClicks || etherSneakTicks < minSneakTicks || !player.isShiftKeyDown) return Status.RUNNING

        val now = Util.getMillis()
        if (!airborne && !chainedFromAotv && now - lastEtherClickMs < params.etherGapTicks * 50L) return Status.RUNNING
        // A player lets the crosshair settle on the floor before clicking: two settled ticks and the drawn dwell.
        if (look.residualDegrees(player) <= (if (airborne) 12.0 else 6.0)) etherSettledTicks++ else etherSettledTicks = 0
        if (etherSettledTicks < 2 || now - etherStepStartMs < etherDwellMs) return Status.RUNNING

        val lookVec = player.getViewVector(1.0f)
        var clickFloor = floor
        var clickLanding = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
        var airAccept = false
        val verdict = TeleportCheck.warp(level, player, region, livePos, lookVec, params.etherReach, clickLanding)
        if (!verdict.ok) {
            var acceptedLive = false
            if (airborne) {
                val liveVerdict = TeleportCheck.warp(level, player, region, livePos, lookVec, params.etherReach, null)
                val liveLand = liveVerdict.landing
                if (liveVerdict.ok && liveLand != null) {
                    val liveFloor = BlockPos.containing(liveLand.x, liveLand.y - 1.0, liveLand.z)
                    if (TikiLivePlanner.isStandableFloor(level, liveFloor)) {
                        val tikiGoal = targetTikiCoord
                        val withinPlatform = when {
                            etherRescueUsed -> liveLand.distanceTo(clickLanding) <= 4.5
                            tikiGoal != null && edgeIndex == edges.lastIndex ->
                                TikiLivePlannerLogic.isArrivalNearTiki(liveLand.x, liveLand.y, liveLand.z, tikiGoal.x, tikiGoal.y, tikiGoal.z) ||
                                    liveLand.distanceTo(clickLanding) <= 3.5
                            else -> liveLand.distanceTo(clickLanding) <= 2.2
                        }
                        if (withinPlatform) {
                            clickFloor = liveFloor
                            clickLanding = liveLand
                            chosenEtherFloor = liveFloor
                            airAccept = true
                            acceptedLive = true
                        }
                    }
                }
            }
            if (!acceptedLive) {
                val rePickThreshold = if (etherRescueUsed) 8 else 2
                val lockOk = !etherRescueUsed || etherRescueLockTicks >= 8
                val residualGate = if (airborne) 12.0 else 6.0
                val aimBrokenLive = airborne && !TeleportCheck.warp(level, player, region, livePos, TeleportCheck.lookTo(livePos, aim), params.etherReach, clickLanding).ok
                if (lockOk && (aimBrokenLive || look.residualDegrees(player) <= residualGate) && ++etherInvalidWhileAimedTicks >= rePickThreshold) {
                    log("etherwarp aim lost floor=${floor.x},${floor.y},${floor.z} air=$airborne reason='${verdict.reason}'")
                    chosenEtherFloor = null
                    chosenEtherAim = null
                    etherInvalidWhileAimedTicks = 0
                }
                return Status.RUNNING
            }
        }
        etherInvalidWhileAimedTicks = 0

        val picked = player.raycastHitResult(1.0f, player)
        val hitsInteractive = picked is BlockHitResult &&
            picked.blockPos != clickFloor &&
            level.getBlockState(picked.blockPos).block is AbstractSkullBlock
        if (hitsInteractive) {
            if (++etherInvalidWhileAimedTicks >= 4) {
                chosenEtherFloor = null
                chosenEtherAim = null
                etherInvalidWhileAimedTicks = 0
            }
            return Status.RUNNING
        }

        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        lastEtherClickMs = now
        lastTeleportClickMs = now
        etherClickedFrom = player.position()
        etherWaitingLanding = true
        etherWaitTicks = 0
        etherClickRetries = 0
        look.lookAlong(player.yRot, player.xRot, true)
        log("look frozen on etherwarp landing yaw=${fmt(player.yRot.toDouble())} pitch=${fmt(player.xRot.toDouble())}")
        pushPendingPrediction("EW", livePos, clickLanding, livePos.distanceTo(clickLanding), player.yRot, player.xRot, now)
        log("etherwarp click floor=${clickFloor.x},${clickFloor.y},${clickFloor.z} dist=${fmt(player.position().distanceTo(clickLanding))} air=$airborne${if (airAccept) " airAccept=true" else ""}")
        return Status.RUNNING
    }

    private fun pickEtherFloor(
        level: ClientLevel,
        player: LocalPlayer,
        painted: PaintedArea?,
        region: GateArea,
        fromFeet: Vec3,
        baseFloor: BlockPos,
        edge: TikiTransitGraph.Edge,
        range: Double,
        varyPad: Boolean,
    ): Pair<BlockPos, Vec3>? {
        val candidates = ArrayList<BlockPos>()
        if (varyPad && painted != null && painted.etherPadCount() > 0) {
            val pads = painted.etherPadsNear(baseFloor.x + 0.5, baseFloor.y + 1.0, baseFloor.z + 0.5, 4.0)
            for (cell in pads) candidates.add(BlockPos(cell[0], cell[1] - 1, cell[2]))
            candidates.shuffle(ThreadLocalRandom.current())
        }
        candidates.add(baseFloor)
        val hasStoredAim = edge.aimX != 0.0 || edge.aimY != 0.0 || edge.aimZ != 0.0
        for (floor in candidates) {
            if (floor == baseFloor && hasStoredAim && TikiLivePlanner.isStandableFloor(level, baseFloor)) {
                val storedAim = Vec3(edge.aimX, edge.aimY, edge.aimZ)
                val landing = Vec3(baseFloor.x + 0.5, baseFloor.y + 1.05, baseFloor.z + 0.5)
                if (TeleportCheck.warp(level, player, region, fromFeet, TeleportCheck.lookTo(fromFeet, storedAim), range, landing).ok) {
                    return baseFloor to storedAim
                }
            }
            TikiLivePlanner.findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, range)?.let { aim ->
                return floor to aim
            }
        }
        val tikiGoal = targetTikiCoord
        if (tikiGoal != null && edgeIndex == edges.lastIndex) {
            return TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, fromFeet, tikiGoal, range)
        }
        return null
    }

    // ------------------------------------------------------------------ Single AOTV_HOP onto verified solid floor

    private fun tickAotvHop(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        edge: TikiTransitGraph.Edge,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TravelParams,
        holdClicks: Boolean,
    ): Status {
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        if (player.onGround() && player.position().distanceTo(destVec) <= 2.6) {
            input.stand(false)
            input.sneak(false)
            return Status.ARRIVED
        }
        if (!params.canInstant || params.teleportSlot !in 0..8) return Status.FAILED

        if (hopClicked) {
            input.stand(false)
            input.sneak(false)
            hopWaitTicks++
            val from = hopClickedFrom ?: player.position()
            val cur = player.position()
            if (!hopMoved && TikiLivePlannerLogic.hasTeleportDeparted(from.x, from.y, from.z, cur.x, cur.y, cur.z)) {
                hopMoved = true
                hopWaitTicks = 0
            }
            if (!hopMoved) {
                // Server has not processed the AOTV click yet! Retry once if eaten by lag after 10 ticks, wait up to 34 ticks.
                if (TikiLivePlannerLogic.shouldRetryLaggedTeleport(hopWaitTicks, hopRetries, cur.distanceTo(from)) &&
                    items.holding(player, params.teleportSlot) && !holdClicks
                ) {
                    SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
                    SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
                    val nowRetry = Util.getMillis()
                    lastTeleportClickMs = nowRetry
                    hopRetries++
                    hopWaitTicks = 0
                    log("aotv_hop lag-retry click toward=${edge.targetFloorX},${edge.targetFloorY},${edge.targetFloorZ}")
                    return Status.RUNNING
                }
                if (hopWaitTicks > 34) {
                    log("aotv_hop timeout waiting for server teleport")
                    return Status.FAILED
                }
                return Status.RUNNING
            }
            if (player.onGround()) {
                val err = cur.distanceTo(destVec)
                val tikiGoal = targetTikiCoord
                val inSkullReach = tikiGoal != null && TikiLivePlanner.canReachTikiSkulls(level, player, tikiGoal)
                log("aotv_hop landed err=${fmt(err)} ticks=$hopWaitTicks inReach=$inSkullReach")
                return if (inSkullReach || err <= 6.5) Status.ARRIVED else Status.FAILED
            }
            if (hopWaitTicks > 45) {
                log("aotv_hop landing timeout after departure")
                return Status.FAILED
            }
            return Status.RUNNING
        }

        input.stand(false)
        input.sneak(false)
        // Rotate and switch slot simultaneously so we don't stall 200ms before turning!
        val aimPt = Vec3(edge.aimX, edge.aimY, edge.aimZ)
        val angles = SmoothRotation.lookAt(player.eyePosition, aimPt)
        look.lookAlong(angles.yaw, angles.pitch, false)
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)
        if (!items.holding(player, params.teleportSlot)) return Status.RUNNING

        if (++hopWaitTicks > 26) {
            log("aotv_hop aim timeout residual=${fmt(look.residualDegrees(player))} hold=$holdClicks slot=${items.holding(player, params.teleportSlot)}")
            return Status.FAILED
        }
        if (holdClicks || look.residualDegrees(player) > 3.2) return Status.RUNNING

        val liveDir = player.getViewVector(1.0f)
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level),
            player.x, player.y, player.z,
            liveDir.x, liveDir.y, liveDir.z,
            params.instantReach,
            0.1,
        )
        if (!trace.moved || trace.distance < 3.0) {
            log("aotv_hop blocked trace gain=${fmt(trace.distance)}")
            return Status.FAILED
        }
        val liveFloor = TikiLivePlanner.findClearGroundBelow(level, Vec3(trace.x, trace.y, trace.z), 9)
        if (liveFloor == null || Vec3(liveFloor.x + 0.5, liveFloor.y + 1.0, liveFloor.z + 0.5).distanceTo(destVec) > 3.2) {
            log("aotv_hop overshoot guard gain=${fmt(trace.distance)} liveFloor=${liveFloor?.let { "${it.x},${it.y},${it.z}" } ?: "void"}")
            return Status.FAILED
        }
        if (region.crossesShut(player.position(), Vec3(trace.x, trace.y, trace.z), player.bbWidth * 0.5, 1.8)) {
            return Status.FAILED
        }

        val now = Util.getMillis()
        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        lastTeleportClickMs = now
        hopClicked = true
        hopClickedFrom = player.position()
        hopMoved = false
        hopRetries = 0
        hopClickedMs = now
        hopWaitTicks = 0
        pushPendingPrediction("HOP", player.position(), Vec3(trace.x, trace.y, trace.z), trace.distance, player.yRot, player.xRot, now)
        log("aotv_hop click gain=${fmt(trace.distance)} toward=${edge.targetFloorX},${edge.targetFloorY},${edge.targetFloorZ}")
        return Status.RUNNING
    }

    // ------------------------------------------------------------------ Controlled cliff FALL

    private fun pickOpenAirAotvBounceAim(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        livePos: Vec3,
        destVec: Vec3,
        instantReach: Double,
    ): Vec3? {
        val probe = EtherwarpSim.probe(level)
        val eye = player.eyePosition
        val bearing = Math.toDegrees(kotlin.math.atan2(-(destVec.x - livePos.x), destVec.z - livePos.z)).toFloat()
        val pitches = floatArrayOf(-45f, -32f, -60f, -18f)
        val yaws = floatArrayOf(0f, -25f, 25f, -55f, 55f)
        for (pitch in pitches) {
            for (dyaw in yaws) {
                val dir = Vec3.directionFromRotation(pitch, bearing + dyaw)
                val trace = InstantTransmission.trace(probe, livePos.x, livePos.y, livePos.z, dir.x, dir.y, dir.z, instantReach, 0.25)
                if (trace.moved && trace.distance >= 6.0 &&
                    !region.crossesShut(livePos, Vec3(trace.x, trace.y, trace.z), player.bbWidth * 0.5, 1.8)
                ) {
                    return eye.add(dir.scale(10.0))
                }
            }
        }
        return null
    }

    private fun tickFall(
        player: LocalPlayer,
        level: ClientLevel,
        toNode: TikiTransitGraph.Node,
        input: WalkInput,
        look: LookControl,
    ): Status {
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        if (fallStartY.isNaN()) fallStartY = player.y
        val flatDist = hypot(toNode.x - player.x, toNode.z - player.z)
        val dy = abs(player.y - toNode.y)
        if (player.onGround() && flatDist <= 2.6 && dy <= 1.6) {
            input.stand(false)
            input.sneak(false)
            return Status.ARRIVED
        }
        if (++fallTicks > 80) {
            input.stand(false)
            log("fall timeout flat=${fmt(flatDist)} dy=${fmt(dy)}")
            return Status.FAILED
        }

        input.sneak(false)
        val tikiGoal = if (edgeIndex == edges.lastIndex) targetTikiCoord else null
        if (tikiGoal != null) {
            look.lookAt(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 2.2, tikiGoal.z + 0.5))
        } else {
            look.lookAt(destVec.add(0.0, 0.8, 0.0))
        }
        if (!player.onGround() && (fallStartY - player.y >= 1.5 || player.deltaMovement.y < -0.22)) {
            fallAirborne = true
        }
        if (fallAirborne && player.onGround()) {
            if (player.y <= toNode.y + 2.6 || fallStartY - player.y >= 2.2) {
                input.stand(false)
                return if (flatDist <= 4.0 && dy <= 2.4) Status.ARRIVED else Status.FAILED
            }
            fallAirborne = false
        }
        if (flatDist > 0.65) {
            val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
            if (wallAhead(level, player, yaw)) {
                input.stand(false)
                log("wall ahead stops fall walk flat=${fmt(flatDist)} dy=${fmt(dy)} yaw=${fmt(yaw.toDouble())}")
                return Status.FAILED
            }
            input.walk(yaw, false, player.horizontalCollision && player.onGround())
        } else {
            input.stand(false)
        }
        return Status.RUNNING
    }

    // ------------------------------------------------------------------ Local ground WALK

    /** True when the player's body, moved 0.4 along [yaw] and lifted over a one-block step, would sit inside a wall. */
    private fun wallAhead(level: ClientLevel, player: LocalPlayer, yaw: Float): Boolean {
        val rad = Math.toRadians(yaw.toDouble())
        val box = player.boundingBox
        val ahead = net.minecraft.world.phys.AABB(box.minX, box.minY + 1.1, box.minZ, box.maxX, box.maxY, box.maxZ)
            .move(-Math.sin(rad) * 0.4, 0.0, Math.cos(rad) * 0.4)
        return !level.noCollision(player, ahead)
    }

    /** Looks at [target] and keeps the previous walk look point while the change is inside the close-range dead zone. */
    private fun walkLook(player: LocalPlayer, look: LookControl, target: Vec3, exact: Boolean) {
        var point = target
        val prev = walkLookPoint
        if (prev != null) {
            val eye = player.eyePosition
            val delta = Mth.wrapDegrees(SmoothRotation.lookAt(eye, target).yaw - SmoothRotation.lookAt(eye, prev).yaw).toDouble()
            if (!TikiCurveLogic.shouldRetargetLook(delta, hypot(target.x - eye.x, target.z - eye.z))) point = prev
        }
        walkLookPoint = point
        if (exact) look.lookAtExact(point, steady = true) else look.lookAt(point)
    }

    private fun aimWalkCamera(
        player: LocalPlayer,
        level: ClientLevel,
        destVec: Vec3,
        fallbackAhead: Vec3?,
        look: LookControl,
        input: WalkInput,
    ) {
        val tikiGoal = if (edgeIndex == edges.lastIndex) targetTikiCoord else null
        if (tikiGoal != null) {
            val tikiEye = Vec3(tikiGoal.x + 0.5, tikiGoal.y + 2.2, tikiGoal.z + 0.5)
            val flat = hypot(player.x - tikiEye.x, player.z - tikiEye.z)
            val clip = level.clip(ClipContext(player.eyePosition, tikiEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
            val visible = clip.type == HitResult.Type.MISS ||
                (clip.blockPos.x == tikiGoal.x && clip.blockPos.z == tikiGoal.z && clip.blockPos.y in tikiGoal.y..(tikiGoal.y + 3))
            if (TikiMoveRules.lockOnTarget(flat, visible)) {
                if (closeLookLoggedFor != tikiGoal) {
                    closeLookLoggedFor = tikiGoal
                    log("tiki look lock tiki=${tikiGoal.x},${tikiGoal.y},${tikiGoal.z} dist=${fmt(flat)}")
                }
                input.viewElsewhere()
                walkLook(player, look, tikiEye, true)
                return
            }
        }
        val distNow = player.position().distanceTo(destVec)
        if (distNow <= 7.0 && TikiTerrainProbes.hasWalkableStepBetween(level, player, player.position(), destVec)) {
            walkLook(player, look, destVec.add(0.0, player.eyeHeight - 0.25, 0.0), false)
            return
        }
        val target = fallbackAhead ?: destVec
        walkLook(player, look, target.add(0.0, player.eyeHeight - 0.25, 0.0), false)
    }

    private fun tickWalk(
        @Suppress("UNUSED_PARAMETER") client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        input: WalkInput,
        look: LookControl,
        @Suppress("UNUSED_PARAMETER") items: ItemSwitcher,
        @Suppress("UNUSED_PARAMETER") params: TravelParams,
    ): Status {
        val destPos = BlockPos.containing(toNode.x, toNode.y + 0.1, toNode.z)
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        val distNow = player.position().distanceTo(destVec)
        val finalTikiWalk = targetTikiCoord != null && edgeIndex == edges.lastIndex
        // A short last walk onto the Tiki keeps a held sneak; any other walk goes at full speed.
        input.sneak(finalTikiWalk && distNow <= 4.5 && player.isShiftKeyDown)
        val arrivedWalk = if (finalTikiWalk) {
            TikiLivePlanner.canReachTikiSkulls(level, player, targetTikiCoord!!) || distNow <= 0.75
        } else {
            distNow <= ARRIVAL_RADIUS
        }
        if (arrivedWalk) {
            pathWalker.clear()
            walkSearch = null
            walkDirectFallback = false
            input.stand(false)
            return Status.ARRIVED
        }
        if (level.isLoaded(destPos)) {
            val floor = TikiLivePlanner.findSolidFloorAt(level, destPos)
            if (floor == null || abs(toNode.y - (floor.y + 1.0)) > 2.4) {
                log("walk aborted: destination ${destPos.x},${destPos.y},${destPos.z} has no grounded floor")
                return Status.FAILED
            }
        }
        if (Util.getMillis() - edgeStartedMs > MAX_WALK_DURATION_MS) return Status.FAILED

        val curPos = player.position()
        val lastProg = walkLastProgressPos
        if (lastProg == null || hypot(curPos.x - lastProg.x, curPos.z - lastProg.z) >= 0.35) {
            walkLastProgressPos = curPos
            walkStuckTicks = 0
        } else {
            walkStuckTicks++
        }

        if (walkDirectFallback) {
            if (walkStuckTicks >= TikiCurveLogic.WALK_STUCK_FALLBACK_TICKS) {
                log("walk stuck at=${fmtVec(player.position())} dist=${fmt(distNow)} -> path search")
                walkDirectFallback = false
                walkDirectSpent = true
                walkStuckTicks = 0
            } else {
                if (Util.getMillis() - edgeStartedMs > 6_000L) return Status.FAILED
                input.turnFirst(55.0)
                aimWalkCamera(player, level, destVec, null, look, input)
                val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                if (wallAhead(level, player, yaw)) {
                    log("wall ahead stops direct walk dist=${fmt(distNow)} yaw=${fmt(yaw.toDouble())}")
                    walkDirectFallback = false
                    walkDirectSpent = true
                    walkStuckTicks = 0
                    input.stand(false)
                    return Status.RUNNING
                }
                val sprint = distNow > SPRINT_ABOVE_BLOCKS
                val needJump = player.onGround() && player.horizontalCollision && destVec.y > player.y + 0.35
                input.walk(yaw, sprint, needJump)
                return Status.RUNNING
            }
        }

        if (pathWalker.path() == null) {
            if (walkSearch == null) {
                if (!walkDirectSpent && distNow <= 6.0 && abs(destVec.y - player.y) <= 0.6 &&
                    TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec)
                ) {
                    walkDirectFallback = true
                    input.turnFirst(55.0)
                    aimWalkCamera(player, level, destVec, null, look, input)
                    val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                    input.walk(yaw, distNow > SPRINT_ABOVE_BLOCKS, player.onGround() && player.horizontalCollision && destVec.y > player.y + 0.35)
                    return Status.RUNNING
                }
                val terrain = Terrain(level, player, sharedConfig, region)
                val start = terrain.standUnder(player)
                if (start == null) {
                    input.stand(player.isInWater)
                    return Status.RUNNING
                }
                walkSearch = PathSearch(terrain, start, PositionGoal(destPos, terrain), sharedConfig)
            }
            val running = walkSearch!!
            val s = running.step()
            if (s == PathSearch.Status.RUNNING) {
                input.stand(player.isInWater)
                return Status.RUNNING
            }
            walkSearch = null
            val path = running.path()
            if (path == null || path.length() < 0.35) {
                if (!finalTikiWalk && distNow <= 2.4) return Status.ARRIVED
                // No path found: walk straight only on a clear ground line, never into a wall the loose step check misses.
                if (!walkDirectSpent && distNow <= 6.5 && TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec)) {
                    walkDirectFallback = true
                    aimWalkCamera(player, level, destVec, null, look, input)
                    val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                    input.walk(yaw, distNow > SPRINT_ABOVE_BLOCKS, destVec.y > player.y + 0.35 && player.onGround())
                    return Status.RUNNING
                }
                if (walkDirectSpent) log("walk aborted: no path and the straight walk already failed at=${fmtVec(player.position())}")
                return Status.FAILED
            }
            pathWalker.follow(path, player.position())
        }

        input.turnFirst(55.0)
        val step = pathWalker.tick(player, input, sharedConfig)
        aimWalkCamera(player, level, destVec, pathWalker.cameraPoint(), look, input)
        if (walkStuckTicks >= 24) {
            pathWalker.clear()
            input.stand(false)
            log("walk aborted: stalled against obstacle")
            return Status.FAILED
        }
        return when (step) {
            PathWalker.Status.WALKING -> Status.RUNNING
            PathWalker.Status.ARRIVED -> {
                pathWalker.clear()
                val curDist = player.position().distanceTo(destVec)
                val ok = if (finalTikiWalk) {
                    TikiLivePlanner.canReachTikiSkulls(level, player, targetTikiCoord!!) || curDist <= 1.2
                } else {
                    curDist <= 2.6
                }
                if (ok) {
                    Status.ARRIVED
                } else if (!walkDirectSpent && curDist <= 5.5 && TikiTerrainProbes.hasWalkableStepBetween(level, player, player.position(), destVec)) {
                    walkDirectFallback = true
                    Status.RUNNING
                } else {
                    if (++walkFailStrikes >= 3) Status.FAILED else Status.RUNNING
                }
            }
            PathWalker.Status.STUCK, PathWalker.Status.OFF_PATH, PathWalker.Status.NO_PATH -> {
                pathWalker.clear()
                if (++walkFailStrikes >= 3) Status.FAILED else Status.RUNNING
            }
        }
    }

    /** How far a teleport aimed along [angles] from [feet] would carry, by the live client trace. */
    private fun clearUnblock() {
        unblockAim = null
        blockedAimedTicks = 0
    }

    private fun tryUnblock(
        level: ClientLevel,
        player: LocalPlayer,
        feet: Vec3,
        x: Double,
        y: Double,
        z: Double,
        params: TravelParams,
    ) {
        blockedAimedTicks = 0
        val eye = feet.add(0.0, player.eyeHeight.toDouble(), 0.0)
        val alt = if (unblockAim != null) {
            null
        } else {
            TikiCurveLogic.unblockAims(eye.x, eye.z, x, y, z)
                .map { Vec3(it[0], it[1], it[2]) }
                .firstOrNull {
                    aimGain(level, feet, SmoothRotation.lookAt(eye, it), params.instantReach) >= TikiRecoveryRules.LAUNCH_MIN_GAIN
                }
        }
        if (alt == null) {
            chainStallTicks = TikiCurveLogic.STALLED_NOW
            return
        }
        unblockAim = alt
        log("hop unblocked aim ${fmt(alt.x)},${fmt(alt.y)},${fmt(alt.z)} idx=$chainIndex")
    }

    /** Degrees the camera still has to turn to look at [target]. */
    private fun turnDegrees(player: LocalPlayer, target: Vec3): Double {
        val angles = SmoothRotation.lookAt(player.eyePosition, target)
        return hypot(Mth.wrapDegrees(angles.yaw - player.yRot).toDouble(), (angles.pitch - player.xRot).toDouble())
    }

    private fun aimGain(level: ClientLevel, feet: Vec3, angles: SmoothRotation.LookAngles, reach: Double): Double {
        val dir = Vec3.directionFromRotation(angles.pitch, angles.yaw)
        val t = InstantTransmission.trace(EtherwarpSim.probe(level), feet.x, feet.y, feet.z, dir.x, dir.y, dir.z, reach, 0.1)
        return if (t.moved) t.distance else 0.0
    }

    /** Names the block the client trace stopped on when the server flew further, so the probe can be corrected. */
    private fun logGainMismatch(pred: PendingPrediction) {
        val level = Minecraft.getInstance().level ?: return
        val dir = pred.predictedPos.subtract(pred.fromPos)
        if (dir.lengthSqr() < 1.0E-6) return
        val stop = pred.predictedPos.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0).add(dir.normalize().scale(0.6))
        val pos = BlockPos.containing(stop)
        val feet = BlockPos.containing(pred.predictedPos.add(dir.normalize().scale(0.6)))
        log(
            "tp gain mismatch stop=${pos.x},${pos.y},${pos.z} block=${BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block)} " +
                "feetBlock=${BuiltInRegistries.BLOCK.getKey(level.getBlockState(feet).block)} gain=${fmt(pred.predictedGain)}",
        )
    }

    private fun pushPendingPrediction(kind: String, from: Vec3, pred: Vec3, gain: Double, yaw: Float, pitch: Float, nowMs: Long) {
        pendingPredictions.addLast(PendingPrediction(kind, from, pred, gain, yaw, pitch, nowMs))
        while (pendingPredictions.size > 6) pendingPredictions.removeFirst()
    }

    private fun fmtVec(v: Vec3): String = String.format(Locale.ROOT, "%.1f,%.1f,%.1f", v.x, v.y, v.z)

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    companion object {
        private const val ARRIVAL_RADIUS = 1.9
        /** Fewest ticks a mid-air Etherwarp aim must stay valid: sneak, settle and click (see [TikiMoveRules.etherHandoffHoldTicks]). */
        private const val MIN_FALL_HOLD_TICKS = 6
        // Long explore chains take ~3.2 s; the stall watchdog catches hangs well before this cap.
        private const val MAX_CHAIN_DURATION_MS = 6_000L
        private const val BLOCKED_AIM_TICKS = 3
        private const val SPRINT_ABOVE_BLOCKS = 5.0
        private const val MAX_CHAIN_CLICKS = 20
        private const val MAX_WALK_DURATION_MS = 18_000L
    }
}
