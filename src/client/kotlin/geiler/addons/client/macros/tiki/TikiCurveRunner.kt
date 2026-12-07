package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.navigation.HopPlanner
import geiler.addons.client.macros.navigation.RouteRunner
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
import net.minecraft.util.Util
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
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
 * - [TikiTransitGraph.EdgeKind.WALK]: local ground pathing via [PathSearch] + [RouteRunner] bounded by optional [PaintedArea].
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

    private var graph: TikiTransitGraph? = null
    private var syntheticNodes: Map<Int, TikiTransitGraph.Node> = emptyMap()
    private var targetTikiCoord: BlockPos? = null
    private var edges: List<TikiTransitGraph.Edge> = emptyList()
    private var edgeIndex = 0
    private var edgeStartedMs = 0L
    private var shortcutTick = 0

    // Active WALK state
    private val routeRunner = RouteRunner(sharedConfig).also { it.log = { s -> log("walk $s") } }
    private var walkSearch: PathSearch? = null
    private var walkFailStrikes = 0

    // Active ETHERWARP state
    private var chosenEtherFloor: BlockPos? = null
    private var chosenEtherAim: Vec3? = null
    private var etherSneakTicks = 0
    private var etherWaitingLanding = false
    private var etherClickedFrom: Vec3? = null
    private var etherWaitTicks = 0
    private var etherAimWaitTicks = 0
    private var etherInvalidWhileAimedTicks = 0
    private var etherRescueUsed = false
    private var etherRescueTicks = 0
    private var etherClickRetries = 0
    private var lastEtherClickMs = 0L

    // Active AOTV_CHAIN curved spam state
    private var chainPoints: List<TikiTransitGraph.CurveSample> = emptyList()
    private var chainIndex = 0
    private var chainLastClickMs = 0L
    private var chainNextGapMs = 105L
    private var chainInFlight = 0
    private var chainClicksSent = 0
    private var chainLastPos: Vec3? = null
    private var chainStallTicks = 0
    private var chainLandingWaitTicks = 0
    private var chainSettlingWalk = false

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

    /** Timestamp of the most recent intentional teleport click (so Failsafe Engine ignores the matching server move). */
    var lastTeleportClickMs = 0L
        private set

    fun activeEdge(): TikiTransitGraph.Edge? = edges.getOrNull(edgeIndex)

    fun remainingEdges(): List<TikiTransitGraph.Edge> =
        if (edgeIndex in edges.indices) edges.subList(edgeIndex, edges.size) else emptyList()

    /**
     * True whenever fast aerial rotation should engage (mid-air AOTV curve, mid-air Etherwarp catch, or AOTV hop)
     * so flicks finish in ~75-150 ms before gravity drops the player past the target ledge.
     */
    fun needsFastAerialRotation(player: LocalPlayer?): Boolean {
        val edge = activeEdge() ?: return false
        return when (edge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> !chainSettlingWalk
            TikiTransitGraph.EdgeKind.AOTV_HOP -> !hopClicked
            TikiTransitGraph.EdgeKind.ETHERWARP -> player != null && !player.onGround()
            TikiTransitGraph.EdgeKind.WALK, TikiTransitGraph.EdgeKind.FALL -> false
        }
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
    ) {
        clear(client)
        this.graph = graph
        this.syntheticNodes = synNodes
        this.targetTikiCoord = targetTiki?.immutable()
        this.edges = route
        this.edgeIndex = 0
        this.shortcutTick = 0
        beginCurrentEdge()
    }

    fun clear(client: Minecraft? = null) {
        if (client != null) routeRunner.release(client)
        routeRunner.clear()
        walkSearch = null
        walkFailStrikes = 0
        chosenEtherFloor = null
        chosenEtherAim = null
        etherSneakTicks = 0
        etherWaitingLanding = false
        etherClickedFrom = null
        etherWaitTicks = 0
        etherAimWaitTicks = 0
        etherInvalidWhileAimedTicks = 0
        etherRescueUsed = false
        etherRescueTicks = 0
        etherClickRetries = 0
        chainPoints = emptyList()
        chainIndex = 0
        chainInFlight = 0
        chainClicksSent = 0
        chainLastPos = null
        chainStallTicks = 0
        chainLandingWaitTicks = 0
        chainSettlingWalk = false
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

    /** Called when a server position packet confirms movement while a curved AOTV chain is running. */
    fun onServerTeleportConfirmed() {
        if (chainInFlight > 0) chainInFlight--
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
            input.sneak(false)
            log("arrived naturally within skull reach of ${tikiGoal.x},${tikiGoal.y},${tikiGoal.z}")
            return Status.ARRIVED
        }

        // Dynamic direct-Etherwarp exit while grounded on a multi-edge route: if a crisp 1-hop Etherwarp opens up, take it!
        if (tikiGoal != null && params.canEther && player.onGround() && ++shortcutTick % 5 == 0) {
            val curKind = edges[edgeIndex].kind
            val remaining = edges.size - edgeIndex
            val distToTiki = player.position().distanceTo(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.5, tikiGoal.z + 0.5))
            if ((remaining > 1 || (curKind == TikiTransitGraph.EdgeKind.WALK && distToTiki > 8.5)) &&
                distToTiki in 6.5..params.etherReach
            ) {
                val direct = TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, player.position(), tikiGoal, params.etherReach)
                if (direct != null) {
                    pivotToDirectEtherwarp(direct.first, direct.second, tikiGoal)
                    log("corridor early-exit -> direct 1-hop Etherwarp to ${direct.first.x},${direct.first.y},${direct.first.z}")
                }
            }
        }

        val edge = edges[edgeIndex]
        val toNode = resolveNode(edge.toId) ?: return Status.FAILED

        val stepStatus = when (edge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> tickAotvChain(client, player, level, region, toNode, edge, input, look, items, params, holdClicks)
            TikiTransitGraph.EdgeKind.ETHERWARP -> tickEtherwarp(client, player, level, painted, region, toNode, edge, input, look, items, params, holdClicks)
            TikiTransitGraph.EdgeKind.AOTV_HOP -> tickAotvHop(client, player, level, region, toNode, edge, input, look, items, params, holdClicks)
            TikiTransitGraph.EdgeKind.FALL -> tickFall(player, level, toNode, input, look)
            TikiTransitGraph.EdgeKind.WALK -> tickWalk(client, player, level, region, toNode, input, look, items, params)
        }

        return when (stepStatus) {
            Status.RUNNING -> Status.RUNNING
            Status.ARRIVED -> {
                val secs = (Util.getMillis() - edgeStartedMs) / 1000.0
                if (edge.id > 0) graph?.recordEdgeOutcome(edge.id, true, secs)
                log("edge ok id=${edge.id} kind=${edge.kind} to=${edge.toId} secs=${fmt(secs)}")
                edgeIndex++
                if (edgeIndex >= edges.size) {
                    input.stand(false)
                    input.sneak(false)
                    Status.ARRIVED
                } else {
                    beginCurrentEdge()
                    Status.RUNNING
                }
            }
            Status.FAILED -> {
                if (edge.id > 0) graph?.recordEdgeOutcome(edge.id, false)
                log("edge failed id=${edge.id} kind=${edge.kind} from=${edge.fromId} to=${edge.toId}")
                input.stand(false)
                input.sneak(false)
                Status.FAILED
            }
        }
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

    private fun beginCurrentEdge() {
        routeRunner.clear()
        walkSearch = null
        walkFailStrikes = 0
        chosenEtherFloor = null
        chosenEtherAim = null
        etherSneakTicks = 0
        etherWaitingLanding = false
        etherClickedFrom = null
        etherWaitTicks = 0
        etherAimWaitTicks = 0
        etherInvalidWhileAimedTicks = 0
        etherRescueUsed = false
        etherRescueTicks = 0
        etherClickRetries = 0
        chainIndex = 0
        chainInFlight = 0
        chainClicksSent = 0
        chainLastPos = null
        chainStallTicks = 0
        chainLandingWaitTicks = 0
        chainSettlingWalk = false
        hopClicked = false
        hopClickedFrom = null
        hopMoved = false
        hopRetries = 0
        hopClickedMs = 0L
        hopWaitTicks = 0
        fallAirborne = false
        fallTicks = 0
        edgeStartedMs = Util.getMillis()

        val edge = activeEdge() ?: return
        if (edge.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN) {
            val dest = resolveNode(edge.toId)
            val list = ArrayList<TikiTransitGraph.CurveSample>(edge.curve.size + 1)
            list.addAll(edge.curve)
            val nextIsEther = edgeIndex + 1 < edges.size && edges[edgeIndex + 1].kind == TikiTransitGraph.EdgeKind.ETHERWARP
            if (!nextIsEther && dest != null &&
                (list.isEmpty() || Vec3(list.last().x, list.last().y, list.last().z).distanceTo(Vec3(dest.x, dest.y, dest.z)) > 3.5)
            ) {
                list.add(TikiTransitGraph.CurveSample(dest.x, dest.y, dest.z, 0f, 0f, 130L))
            }
            chainPoints = list
        }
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
        // is ALREADY green from our live position (after at least 1 hop or near the apex), pivot IMMEDIATELY!
        if (nextIsEther && params.canEther && chainClicksSent >= 1 && chainInFlight == 0) {
            val nextFloor = BlockPos(nextEdge.targetFloorX, nextEdge.targetFloorY, nextEdge.targetFloorZ)
            val liveAim = TikiLivePlanner.findVisibleEtherAimOnBlock(level, player, region, player.position(), nextFloor, params.etherReach)
            if (liveAim != null) {
                log("aotv curve early handoff -> Etherwarp floor=${nextFloor.x},${nextFloor.y},${nextFloor.z} after $chainClicksSent hops")
                return Status.ARRIVED
            }
            val tikiGoal = targetTikiCoord
            if (tikiGoal != null && player.position().distanceTo(Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.5, tikiGoal.z + 0.5)) <= params.etherReach - 1.5) {
                val alt = TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, player.position(), tikiGoal, params.etherReach)
                if (alt != null) {
                    log("aotv curve early handoff -> alt Etherwarp floor=${alt.first.x},${alt.first.y},${alt.first.z}")
                    return Status.ARRIVED
                }
            }
        }

        if (nextIsEther && distToDest <= 6.5) return Status.ARRIVED
        if (!nextIsEther && player.onGround() && distToDest <= ARRIVAL_RADIUS) return Status.ARRIVED

        // If all curve hops completed and we're waiting to touch down on the verified landing floor:
        if (!nextIsEther && chainIndex >= chainPoints.size) {
            input.sneak(false)
            input.stand(false)
            if (!player.onGround()) {
                if (++chainLandingWaitTicks > 36) {
                    log("aotv curve landing timeout while airborne")
                    return Status.FAILED
                }
                return Status.RUNNING
            }
            if (distToDest <= 3.2) return Status.ARRIVED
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
        if (prevPos != null && player.position().distanceTo(prevPos) > 1.5) {
            chainInFlight = max(0, chainInFlight - 1)
            chainStallTicks = 0
        } else if (chainInFlight > 0 && now - chainLastClickMs > 380L) {
            chainInFlight = 0
        }
        chainLastPos = player.position()

        // Advance curve index using forward-progress segment projection so gravity drop NEVER traps us on idx=0!
        chainIndex = TikiCurveLogic.advanceIndex(chainPoints, chainIndex, player.x, player.y, player.z, 4.6)
        if (chainIndex >= chainPoints.size) {
            if (nextIsEther) return Status.ARRIVED
            chainLandingWaitTicks = 0
            return Status.RUNNING
        }

        // Check corridor drift: if knocked far off the arc, fail cleanly so TikiMacro can recover/re-plan.
        if (TikiCurveLogic.isOffCorridor(chainPoints, chainIndex, player.x, player.y, player.z, max(18.0, edge.corridorRadius * 6.5))) {
            log("aotv curve off-corridor idx=$chainIndex distDest=${fmt(distToDest)}")
            return Status.FAILED
        }

        // Start switching hotbar AND smoothly sweeping camera simultaneously (zero 200ms idle pause before turning!).
        input.sneak(false)
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)

        // Smooth continuous lookahead sweep: leads monotonically into the next waypoint as soon as each click fires!
        val sweepIdx = TikiCurveLogic.effectiveSweepIndex(chainIndex, chainClicksSent, chainPoints.size)
        val targetPt = TikiCurveLogic.lookaheadTarget(chainPoints, sweepIdx, player.x, player.y, player.z)
        val airLift = if (player.onGround()) 0.85 else 1.45
        val eye = player.eyePosition
        val wantedAngles = SmoothRotation.lookAt(eye, Vec3(targetPt.x, targetPt.y + airLift, targetPt.z))
        look.lookAlong(wantedAngles.yaw, wantedAngles.pitch, false)

        if (player.onGround()) {
            input.walk(wantedAngles.yaw, true, false)
        } else {
            input.stand(false)
        }

        if (holdClicks || !items.holding(player, params.teleportSlot)) return Status.RUNNING

        // If we already pipelined all planned curve clicks and are waiting for the final packet(s) under lag:
        if (chainClicksSent >= chainPoints.size + 1) {
            if (++chainStallTicks > 45) {
                log("aotv curve lag-wait timeout clicks=$chainClicksSent idx=$chainIndex")
                return Status.FAILED
            }
            return Status.RUNNING
        }

        // Safety trace along the player's LIVE look direction before clicking.
        val aimErr = look.residualDegrees(player)
        val liveDir = player.getViewVector(1.0f)
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level),
            player.x, player.y, player.z,
            liveDir.x, liveDir.y, liveDir.z,
            params.instantReach,
            0.25,
        )
        val crossesShut = trace.moved && region.crossesShut(player.position(), Vec3(trace.x, trace.y, trace.z), player.bbWidth * 0.5, 1.8)
        val elapsed = now - chainLastClickMs
        val recordedGap = chainPoints.getOrNull(sweepIdx)?.deltaMs ?: params.spamGapMinMs.toLong()
        val effectiveGap = chainNextGapMs.coerceIn(params.spamGapMinMs.toLong(), max(params.spamGapMinMs.toLong(), params.spamGapMaxMs.toLong()))
        val maxPipe = if (chainPoints.size >= 2) 2 else 1

        if (TikiCurveLogic.shouldFireClick(
                aimErrorDeg = aimErr,
                toleranceDeg = max(params.curveAimToleranceDeg, if (!player.onGround()) 11.5 else params.curveAimToleranceDeg),
                elapsedMs = elapsed,
                gapMs = min(effectiveGap, max(params.spamGapMinMs.toLong(), recordedGap)),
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
                chainNextGapMs = drawRange(params.spamGapMinMs, params.spamGapMaxMs)
                log("aotv curve click #$chainClicksSent idx=$sweepIdx/${chainPoints.size} err=${fmt(aimErr)} gain=${fmt(trace.distance)} pipe=$chainInFlight")
            }
        } else if (aimErr <= 14.0 && chainInFlight == 0) {
            // Only count stall ticks when actually aimed and idle (not while turning or waiting on server ping!).
            chainStallTicks++
        }

        if (chainStallTicks > 45) {
            log("aotv curve stalled ticks=$chainStallTicks idx=$chainIndex")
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
            input.sneak(false)
            return Status.ARRIVED
        }
        if (!params.canEther || params.teleportSlot !in 0..8) return Status.FAILED

        if (etherWaitingLanding) {
            input.stand(false)
            etherWaitTicks++
            val from = etherClickedFrom ?: player.position()
            val cur = player.position()
            val expectedLand = chosenEtherFloor?.let { Vec3(it.x + 0.5, it.y + 1.05, it.z + 0.5) } ?: destVec
            if (TikiLivePlannerLogic.isEtherwarpLanded(
                    from.x, from.y, from.z, cur.x, cur.y, cur.z, expectedLand.x, expectedLand.y, expectedLand.z,
                )
            ) {
                etherWaitingLanding = false
                input.sneak(false)
                log("etherwarp landed errToNode=${fmt(cur.distanceTo(expectedLand))} ticks=$etherWaitTicks rescue=$etherRescueUsed")
                return if (etherRescueUsed) Status.FAILED else Status.ARRIVED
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
        etherSneakTicks++
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)

        // Lead feet position by 2 ticks of Minecraft gravity when airborne so our aim intercepts our falling eyes!
        val aimFeet = if (airborne) {
            val terrain = Terrain(level, player, sharedConfig, region)
            HopPlanner.predictFeet(player, terrain, 2)
        } else {
            player.position()
        }

        if (chosenEtherFloor == null || chosenEtherAim == null) {
            val baseFloor = BlockPos(edge.targetFloorX, edge.targetFloorY, edge.targetFloorZ)
            val chosen = pickEtherFloor(level, player, painted, region, aimFeet, baseFloor, params.etherReach, params.varyEtherPad)
            if (chosen != null) {
                chosenEtherFloor = chosen.first
                chosenEtherAim = chosen.second
                etherInvalidWhileAimedTicks = 0
                etherRescueUsed = false
                etherRescueTicks = 0
            } else if (airborne) {
                val terrain = Terrain(level, player, sharedConfig, region)
                val rescue = HopPlanner.planToward(level, player, terrain, region, aimFeet, destVec, params.etherReach)
                if (rescue != null) {
                    chosenEtherFloor = rescue.floor
                    chosenEtherAim = rescue.aimPoint
                    etherInvalidWhileAimedTicks = 0
                    etherRescueUsed = true
                    etherRescueTicks = 0
                    log("etherwarp mid-air rescue catch -> ledge ${rescue.floor.x},${rescue.floor.y},${rescue.floor.z}")
                } else {
                    log("etherwarp no visible aim to floor=${baseFloor.x},${baseFloor.y},${baseFloor.z} (airborne)")
                    input.sneak(false)
                    return Status.FAILED
                }
            } else {
                log("etherwarp no visible aim to floor=${baseFloor.x},${baseFloor.y},${baseFloor.z}")
                input.sneak(false)
                return Status.FAILED
            }
        }

        if (etherRescueUsed) etherRescueTicks++
        val floor = chosenEtherFloor!!
        val aim = chosenEtherAim!!
        val crouchOrigin = aimFeet.add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0)
        val angles = SmoothRotation.lookAt(crouchOrigin, aim)
        look.lookAlong(angles.yaw, angles.pitch, true)

        if (!items.holding(player, params.teleportSlot)) return Status.RUNNING

        val maxAimTicks = if (airborne) 30 else 50
        if (++etherAimWaitTicks > maxAimTicks) {
            input.sneak(false)
            log("etherwarp aim timeout airborne=$airborne residual=${fmt(look.residualDegrees(player))}")
            return Status.FAILED
        }
        val minSneakTicks = if (airborne) 1 else 2
        if (holdClicks || etherSneakTicks < minSneakTicks || !player.isShiftKeyDown) return Status.RUNNING

        val now = Util.getMillis()
        if (!airborne && now - lastEtherClickMs < params.etherGapTicks * 50L) return Status.RUNNING

        val landing = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
        val verdict = TeleportCheck.warp(level, player, region, player.position(), player.getViewVector(1.0f), params.etherReach, landing)
        if (!verdict.ok) {
            val rePickThreshold = if (etherRescueUsed) 5 else if (airborne) 2 else 3
            if (look.residualDegrees(player) <= 4.0 && ++etherInvalidWhileAimedTicks >= rePickThreshold) {
                chosenEtherFloor = null
                chosenEtherAim = null
                etherInvalidWhileAimedTicks = 0
            }
            return Status.RUNNING
        }
        etherInvalidWhileAimedTicks = 0

        val picked = player.raycastHitResult(1.0f, player)
        val hitsInteractive = picked is BlockHitResult &&
            picked.blockPos != floor &&
            level.getBlockState(picked.blockPos).block is AbstractSkullBlock
        if (hitsInteractive) return Status.RUNNING

        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        lastEtherClickMs = now
        lastTeleportClickMs = now
        etherClickedFrom = player.position()
        etherWaitingLanding = true
        etherWaitTicks = 0
        etherClickRetries = 0
        log("etherwarp click floor=${floor.x},${floor.y},${floor.z} dist=${fmt(player.position().distanceTo(landing))} air=$airborne")
        return Status.RUNNING
    }

    private fun pickEtherFloor(
        level: ClientLevel,
        player: LocalPlayer,
        painted: PaintedArea?,
        region: GateArea,
        fromFeet: Vec3,
        baseFloor: BlockPos,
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
        for (floor in candidates) {
            TikiLivePlanner.findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, range)?.let { aim ->
                return floor to aim
            }
            // Also check from live position in case predicted feet slightly missed a tight lip.
            if (fromFeet !== player.position()) {
                TikiLivePlanner.findVisibleEtherAimOnBlock(level, player, region, player.position(), floor, range)?.let { aim ->
                    return floor to aim
                }
            }
        }
        val tikiGoal = targetTikiCoord
        if (tikiGoal != null && edgeIndex == edges.lastIndex) {
            return TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, fromFeet, tikiGoal, range)
                ?: TikiLivePlanner.findEtherwarpLandingForTiki(level, player, region, player.position(), tikiGoal, range)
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

        if (++hopWaitTicks > 40) {
            log("aotv_hop aim timeout residual=${fmt(look.residualDegrees(player))}")
            return Status.FAILED
        }
        if (holdClicks || look.residualDegrees(player) > 5.0) return Status.RUNNING

        val liveDir = player.getViewVector(1.0f)
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level),
            player.x, player.y, player.z,
            liveDir.x, liveDir.y, liveDir.z,
            params.instantReach,
            0.25,
        )
        if (!trace.moved || trace.distance < 3.0) {
            log("aotv_hop blocked trace gain=${fmt(trace.distance)}")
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
        log("aotv_hop click gain=${fmt(trace.distance)} toward=${edge.targetFloorX},${edge.targetFloorY},${edge.targetFloorZ}")
        return Status.RUNNING
    }

    // ------------------------------------------------------------------ Controlled cliff FALL

    private fun tickFall(
        player: LocalPlayer,
        @Suppress("UNUSED_PARAMETER") level: ClientLevel,
        toNode: TikiTransitGraph.Node,
        input: WalkInput,
        look: LookControl,
    ): Status {
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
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
        look.lookAt(destVec.add(0.0, 0.8, 0.0))
        if (!player.onGround()) {
            fallAirborne = true
        }
        if (fallAirborne && player.onGround()) {
            input.stand(false)
            return if (flatDist <= 4.0 && dy <= 2.4) Status.ARRIVED else Status.FAILED
        }
        if (flatDist > 0.65) {
            val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
            input.walk(yaw, false, false)
        } else {
            input.stand(false)
        }
        return Status.RUNNING
    }

    // ------------------------------------------------------------------ Local ground WALK

    private fun tickWalk(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TravelParams,
    ): Status {
        val destPos = BlockPos.containing(toNode.x, toNode.y + 0.1, toNode.z)
        if (player.position().distanceTo(Vec3(toNode.x, toNode.y, toNode.z)) <= ARRIVAL_RADIUS) {
            routeRunner.clear()
            walkSearch = null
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

        if (routeRunner.path() == null) {
            if (walkSearch == null) {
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
                return if (player.position().distanceTo(Vec3(toNode.x, toNode.y, toNode.z)) <= 2.4) Status.ARRIVED else Status.FAILED
            }
            routeRunner.follow(path, player.position())
        }

        val slot = routeRunner.desiredItem(player)
        if (slot >= 0) items.want(player, slot, params.switchMinMs, params.switchMaxMs)

        val step = routeRunner.tick(client, player, level, region, input, look, items)
        if (!routeRunner.controlsView()) {
            val ahead = routeRunner.cameraPoint()
            if (ahead != null) look.lookAt(ahead.add(0.0, player.eyeHeight - 0.25, 0.0))
        }
        return when (step) {
            RouteRunner.Step.WALKING, RouteRunner.Step.HOPPING -> Status.RUNNING
            RouteRunner.Step.ARRIVED -> {
                routeRunner.clear()
                if (player.position().distanceTo(Vec3(toNode.x, toNode.y, toNode.z)) <= 2.6) Status.ARRIVED else {
                    if (++walkFailStrikes >= 3) Status.FAILED else Status.RUNNING
                }
            }
            RouteRunner.Step.STUCK, RouteRunner.Step.OFF_PATH, RouteRunner.Step.NO_PATH -> {
                routeRunner.clear()
                if (++walkFailStrikes >= 3) Status.FAILED else Status.RUNNING
            }
        }
    }

    private fun drawRange(low: Int, high: Int): Long {
        val lo = max(40, low)
        val hi = max(lo, high)
        return lo.toLong() + (ThreadLocalRandom.current().nextDouble() * (hi - lo)).toLong()
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    companion object {
        private const val ARRIVAL_RADIUS = 1.9
        private const val MAX_CHAIN_DURATION_MS = 10_000L
        private const val MAX_CHAIN_CLICKS = 20
        private const val MAX_WALK_DURATION_MS = 18_000L
    }
}
