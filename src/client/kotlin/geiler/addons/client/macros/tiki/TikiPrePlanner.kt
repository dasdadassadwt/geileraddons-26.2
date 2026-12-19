package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.tiki.TikiLobbyState
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.world.level.ClipContext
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
 * Pass-6 client-thread full-path pre-planner and 3D overhang-escape AOTV solver:
 * - While [TikiMacro] solves the 3-skull puzzle or fights the current Tiki, [step] spends tiny 5 ms slices per tick
 *   pre-computing complete end-to-end routes to up to 8 other loaded live Tikis using a generous deep search budget.
 * - [planOverhangEscapeAotv] plans 3D escape-out -> climb-over-roof -> air-drift/downward-AOTV/Etherwarp trajectories
 *   from under mushroom caps, cliffs, or tree canopies without ever phasing upward into ceilings.
 */
class TikiPrePlanner(private val log: (String) -> Unit) {
    data class PreparedPlan(
        val tikiCoord: BlockPos,
        val plan: TikiLivePlanner.LivePlan,
        val createdMs: Long,
        val originPos: Vec3,
        val candidatesEvaluated: Int,
        val computeMs: Long,
        val debugSummary: String,
    )

    private var active = false
    private var originPos = Vec3.ZERO
    private var startedMs = 0L
    private var elapsedComputeMs = 0L
    private var evaluatedCount = 0
    private val queue = ArrayDeque<BlockPos>()
    private var bestTarget: BlockPos? = null
    private var bestPlan: TikiLivePlanner.LivePlan? = null
    private val optionSummaries = ArrayList<String>(8)

    fun clear() {
        active = false
        queue.clear()
        bestTarget = null
        bestPlan = null
        optionSummaries.clear()
        evaluatedCount = 0
        elapsedComputeMs = 0L
    }

    fun start(origin: Vec3, excludeTiki: BlockPos?, candidates: List<BlockPos>, nowMs: Long) {
        clear()
        val filtered = candidates
            .filter { it != excludeTiki }
            .sortedBy { origin.distanceToSqr(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
            .take(8)
        if (filtered.isEmpty()) return
        originPos = origin
        startedMs = nowMs
        queue.addAll(filtered)
        active = true
    }

    /** Advances pre-planning by a strict `<= 4 ms` per-tick slice using resumable tier slicing while solving/fighting. */
    fun step(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        travel: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig,
        loadedLive: List<BlockPos>,
        budgetMs: Long = 4L,
    ) {
        if (!active || queue.isEmpty()) return
        // If combat moved the player > 3.5m from initial pre-plan origin, re-anchor cleanly.
        if (player.position().distanceToSqr(originPos) > 3.5 * 3.5 && bestPlan == null) {
            originPos = player.position()
        }
        val sliceCapMs = budgetMs.coerceIn(1L, 4L)
        val sliceDeadline = TikiRouteRepairLogic.deadlineAfterMs(sliceCapMs)
        while (queue.isNotEmpty() && !TikiRouteRepairLogic.expired(sliceDeadline)) {
            val coord = queue.peek() ?: break
            if (!level.isLoaded(coord)) {
                queue.poll()
                continue
            }
            val remMs = TikiRouteRepairLogic.capMs(sliceCapMs, sliceDeadline).coerceAtLeast(1L)
            val sliceBudget = TikiLivePlanner.SearchBudget(maxExpansions = 140, maxDepth = 6, maxMs = remMs)
            val t0 = System.nanoTime()
            val rawPlan = TikiLivePlanner.planToTiki(
                level = level,
                player = player,
                region = region,
                graph = graph,
                tikiCoord = coord,
                params = travel,
                sharedConfig = sharedConfig,
                budget = sliceBudget,
                originOverride = originPos,
                deadlineNanos = sliceDeadline,
                resume = true,
            )
            elapsedComputeMs += ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            if (rawPlan == null && TikiLivePlanner.consumeTimedOut()) {
                // Keep this candidate at head of queue and resume its next tier on the next tick.
                break
            }
            queue.poll()
            evaluatedCount++
            if (rawPlan == null) continue

            val nearbyLive = loadedLive.count { other -> other != coord && other.distSqr(coord) <= 38.0 * 38.0 }
            val clusterBonus = minOf(0.24, nearbyLive * 0.08)
            val plan = if (clusterBonus > 0.0) {
                rawPlan.copy(option = rawPlan.option.copy(clusterBonus = clusterBonus))
            } else {
                rawPlan
            }
            optionSummaries.add(
                String.format(
                    Locale.ROOT,
                    "%d,%d,%d:%s(%.1fs,%.0fm)",
                    coord.x, coord.y, coord.z, plan.option.label, plan.option.costSeconds, plan.option.distanceBlocks,
                ),
            )
            val curBest = bestPlan
            if (curBest == null) {
                bestTarget = coord
                bestPlan = plan
            } else {
                val chosen = TikiLivePlannerLogic.pickBestTarget(listOf(curBest.option, plan.option))
                if (chosen === plan.option) {
                    bestTarget = coord
                    bestPlan = plan
                }
            }
        }
        if (queue.isEmpty() && bestTarget != null && bestPlan != null) {
            active = false
            log(
                "preplan ready target=${bestTarget!!.x},${bestTarget!!.y},${bestTarget!!.z} mode=${bestPlan!!.option.label} " +
                    "cost=${String.format(Locale.ROOT, "%.1fs", bestPlan!!.option.costSeconds)} " +
                    "eval=${evaluatedCount} computeMs=${elapsedComputeMs} opts=[${optionSummaries.take(4).joinToString("; ")}]",
            )
        }
    }

    fun isBusy(): Boolean = active && queue.isNotEmpty()

    fun previewPlan(): PreparedPlan? {
        val target = bestTarget ?: return null
        val plan = bestPlan ?: return null
        return PreparedPlan(target, plan, startedMs, originPos, evaluatedCount, elapsedComputeMs, optionSummaries.joinToString("; "))
    }

    /** First aim point of the ready pre-plan so combat can pre-turn smoothly on the lethal blow. */
    fun previewFirstAimPoint(player: LocalPlayer, graph: TikiTransitGraph?): Vec3? {
        val prep = previewPlan() ?: return null
        val fallback = Vec3(prep.tikiCoord.x + 0.5, prep.tikiCoord.y + 1.5, prep.tikiCoord.z + 0.5)
        val edge = prep.plan.option.edges.firstOrNull() ?: return fallback
        return when (edge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> edge.curve.firstOrNull()?.let { Vec3(it.x, it.y + player.eyeHeight, it.z) }
            TikiTransitGraph.EdgeKind.ETHERWARP, TikiTransitGraph.EdgeKind.AOTV_HOP ->
                if (edge.aimX != 0.0 || edge.aimY != 0.0 || edge.aimZ != 0.0) Vec3(edge.aimX, edge.aimY, edge.aimZ)
                else Vec3(edge.targetFloorX + 0.5, edge.targetFloorY + 1.0, edge.targetFloorZ + 0.5)
            else -> prep.plan.syntheticNodes[edge.toId]?.let { Vec3(it.x, it.y + player.eyeHeight, it.z) }
                ?: graph?.node(edge.toId)?.let { Vec3(it.x, it.y + player.eyeHeight, it.z) }
        } ?: fallback
    }

    @JvmOverloads
    fun consumeReady(
        level: ClientLevel,
        player: LocalPlayer,
        lobby: TikiLobbyState,
        cooldowns: Map<Long, Long>,
        nowMs: Long,
        region: GateArea = GateArea.create(IntArray(0), IntArray(0), 0, null, null),
        instantReach: Double = 12.0,
        etherReach: Double = 61.0,
    ): PreparedPlan? {
        val target = bestTarget ?: return null
        val plan = bestPlan ?: return null
        val live = level.isLoaded(target) && lobby.statusOf(target.x, target.y, target.z) == TikiLobbyState.SpotStatus.LIVE
        val onCd = nowMs < (cooldowns[target.asLong()] ?: 0L)
        val cur = player.position()
        var ok = TikiLivePlannerLogic.isPrePlanReusable(
            originPos.x, originPos.y, originPos.z,
            cur.x, cur.y, cur.z,
            live,
            onCd,
            nowMs - startedMs,
        )
        if (ok) {
            ok = isFirstHopValidLive(level, player, region, cur, plan, instantReach, etherReach)
        }
        val result = if (ok) {
            PreparedPlan(target, plan, startedMs, originPos, evaluatedCount, elapsedComputeMs, optionSummaries.joinToString("; "))
        } else {
            null
        }
        clear()
        return result
    }

    private fun isFirstHopValidLive(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        cur: Vec3,
        plan: TikiLivePlanner.LivePlan,
        instantReach: Double,
        etherReach: Double,
    ): Boolean = TikiLiveNavigator.isPrePlanHopsClearLive(level, player, region, cur, plan, instantReach, etherReach)

    companion object {
        /**
         * Plans a full 3D overhang-escape or covered-start AOTV trajectory from beneath mushroom caps, tree foliage,
         * or cliffs (`out -> open-air climb -> air-drift roof landing / final downward AOTV / mid-air Etherwarp`).
         */
        fun planOverhangEscapeAotv(
            level: ClientLevel,
            player: LocalPlayer,
            region: GateArea,
            terrain: Terrain?,
            sharedConfig: AreaKillerConfig?,
            fromPos: Vec3,
            tikiCoord: BlockPos,
            goalFloors: List<BlockPos>,
            params: TikiCurveRunner.TravelParams,
            totalDist: Double,
            startAirborne: Boolean = !player.onGround(),
            deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
        ): TikiLivePlanner.LivePlan? {
            if (!params.canInstant || goalFloors.isEmpty()) return null
            val targetFloor = goalFloors.first()
            val targetStand = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
            val arcs = TikiLivePlannerLogic.buildOverhangEscapeArcs(
                TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                TikiTransitGraph.Point3(targetStand.x, targetStand.y, targetStand.z),
                params.instantReach,
            )

            val probe = TikiLodTerrain.hybridProbe(level)
            val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
            val goalSet = HashSet<Long>(goalFloors.size * 2).also { set -> goalFloors.forEach { set.add(it.asLong()) } }
            val validCandidates = ArrayList<Pair<Double, TikiLivePlanner.LivePlan>>(4)
            var bestCost = Double.POSITIVE_INFINITY

            for (arc in arcs) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                val escapeDeg = TikiLiveNavigatorLogic.parseEscapeAngleDeg(arc.label)
                var cur = fromPos
                var airborne = startAirborne
                val simSamples = ArrayList<TikiTransitGraph.CurveSample>(arc.samples.size + 1)
                var finishEther: Pair<BlockPos, Vec3>? = null
                var landedFloor: BlockPos? = null
                var finalWalkFloor: BlockPos? = null
                var voidHops = 0
                var failed = false

                for (wp in arc.samples) {
                    val launch = if (airborne) cur.add(0.0, -hopDrop, 0.0) else cur
                    if (airborne && TikiTerrainProbes.hasSolidCollisionBetween(level, cur, launch)) {
                        failed = true
                        break
                    }
                    val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
                    val aimEye = Vec3(wp.x, wp.y + InstantTransmission.EYE_HEIGHT + if (airborne) hopDrop else 0.0, wp.z)
                    val delta = aimEye.subtract(eye)
                    val len = delta.length()
                    if (len < 3.0) continue
                    val ux = delta.x / len
                    val uy = delta.y / len
                    val uz = delta.z / len
                    val trace = InstantTransmission.trace(
                        probe,
                        launch.x, launch.y, launch.z,
                        ux, uy, uz,
                        params.instantReach,
                        0.1,
                    )
                    if (!trace.moved || trace.distance < 4.5) {
                        failed = true
                        break
                    }
                    val next = Vec3(trace.x, trace.y, trace.z)
                    if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) {
                        failed = true
                        break
                    }
                    if (simSamples.isEmpty() && !TikiLiveNavigatorLogic.isHopClearWithMargin(probe, launch.x, launch.y, launch.z, ux, uy, uz, trace.distance, 0.32)) {
                        failed = true
                        break
                    }
                    // Void safety: reject backward cliff-edge escapes (e.g. esc_180_roof) launching out over empty void!
                    val hasSolidBelow = TikiLodTerrain.findHybridGroundBelow(
                        level, kotlin.math.floor(next.x).toInt(), next.y, kotlin.math.floor(next.z).toInt(), 36,
                    ) != null
                    if (!hasSolidBelow) {
                        voidHops++
                        if (!TikiLiveNavigatorLogic.isOverhangArcVoidSafe(escapeDeg, voidHops)) {
                            failed = true
                            break
                        }
                    }
                    val angles = SmoothRotation.lookAt(eye, aimEye)
                    simSamples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, angles.yaw, angles.pitch, 95L))
                    cur = next
                    airborne = true

                    // Must escape into open air by the end of hop #1/#2.
                    val openAtCur = TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(cur.x, cur.y + 0.5, cur.z))
                    if (!openAtCur && simSamples.size >= 2) {
                        failed = true
                        break
                    }

                    // Exit A: direct clean vertical drop OR air-drift onto a goal roof floor.
                    val dropFloor = TikiLivePlanner.findClearGroundBelow(level, cur, 14)
                    if (dropFloor != null) {
                        if (dropFloor.asLong() in goalSet) {
                            landedFloor = dropFloor
                            break
                        }
                        val dropStand = Vec3(dropFloor.x + 0.5, dropFloor.y + 1.0, dropFloor.z + 0.5)
                        if (dropStand.distanceTo(targetStand) <= 7.0 &&
                            TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, dropFloor, targetFloor)
                        ) {
                            landedFloor = dropFloor
                            finalWalkFloor = targetFloor
                            break
                        }
                    }

                    findAirDriftRoofGoal(level, player, cur, goalFloors)?.let { gf ->
                        landedFloor = gf
                    }
                    if (landedFloor != null) break

                    // Exit B: 1 final downward AOTV click directly onto a goal floor once in open air above roof height.
                    if (openAtCur && simSamples.size in 1..4) {
                        tryDownwardAotvGoal(level, player, region, probe, cur, hopDrop, goalFloors, goalSet, targetFloor, terrain, sharedConfig, params.instantReach)?.let { res ->
                            simSamples.add(res.first)
                            landedFloor = res.second
                            finalWalkFloor = res.third
                        }
                        if (landedFloor != null) break
                    }

                    // Exit C: gravity-safe mid-air Etherwarp finish.
                    if (openAtCur && simSamples.size >= 2 && params.canEther) {
                        val ewReachFromCur = TikiLivePlannerLogic.effectiveMaxEtherwarpDist(cur.y, targetStand.y, true, params.etherReach)
                        if (cur.distanceTo(targetStand) <= ewReachFromCur - 1.0) {
                            val ew = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(level, player, region, cur, 0.0, goalFloors, ewReachFromCur, 8)
                            if (ew != null) {
                                finishEther = ew
                                break
                            }
                        }
                    }
                }

                if (failed || simSamples.isEmpty()) continue
                if (landedFloor == null && finishEther == null) continue

                val walkCost = if (finalWalkFloor != null && landedFloor != null) {
                    max(0.4, Vec3.atCenterOf(landedFloor).distanceTo(Vec3.atCenterOf(finalWalkFloor)) / 4.6)
                } else {
                    0.0
                }
                val hop0 = simSamples[0]
                val inwardBonus = if (hypot(hop0.x - TikiVoidRescueRules.TORRHUS_CENTER_X, hop0.z - TikiVoidRescueRules.TORRHUS_CENTER_Z) <
                    hypot(fromPos.x - TikiVoidRescueRules.TORRHUS_CENTER_X, fromPos.z - TikiVoidRescueRules.TORRHUS_CENTER_Z)
                ) -0.25 else 0.0
                val voidPenalty = voidHops * 3.5
                val cost = simSamples.size * 0.16 +
                    (if (finishEther != null) 0.78 else 0.12) + walkCost + voidPenalty + inwardBonus
                if (cost < bestCost) bestCost = cost

                val edges = ArrayList<TikiTransitGraph.Edge>(2)
                val synNodes = HashMap<Int, TikiTransitGraph.Node>(3)
                val curveEndId = -1320
                val curveEndPos = if (landedFloor != null) {
                    Vec3(landedFloor.x + 0.5, landedFloor.y + 1.0, landedFloor.z + 0.5)
                } else {
                    cur
                }
                val curveEndNode = TikiTransitGraph.Node(
                    curveEndId, curveEndPos.x, curveEndPos.y, curveEndPos.z,
                    if (landedFloor != null && finalWalkFloor == null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.JUNCTION,
                    tikiCoord.x, tikiCoord.y, tikiCoord.z,
                    landedFloor != null && finalWalkFloor == null,
                )
                synNodes[curveEndId] = curveEndNode
                edges.add(
                    TikiTransitGraph.Edge(
                        id = -320,
                        fromId = -1,
                        toId = curveEndId,
                        kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                        costSeconds = simSamples.size * 0.16,
                        curve = simSamples,
                        corridorRadius = 3.5,
                    ),
                )

                var finalPt = TikiTransitGraph.Point3(curveEndNode.x, curveEndNode.y, curveEndNode.z)
                if (finishEther != null) {
                    val landId = -1321
                    val landNode = TikiLivePlanner.tikiNode(landId, finishEther.first, tikiCoord)
                    synNodes[landId] = landNode
                    edges.add(TikiLivePlanner.etherEdge(-321, curveEndId, landId, finishEther.first, finishEther.second, 0.62))
                    finalPt = TikiTransitGraph.Point3(landNode.x, landNode.y, landNode.z)
                } else if (finalWalkFloor != null) {
                    val walkId = -1322
                    val walkNode = TikiLivePlanner.tikiNode(walkId, finalWalkFloor, tikiCoord)
                    synNodes[walkId] = walkNode
                    edges.add(TikiTransitGraph.Edge(-322, curveEndId, walkId, TikiTransitGraph.EdgeKind.WALK, walkCost))
                    finalPt = TikiTransitGraph.Point3(walkNode.x, walkNode.y, walkNode.z)
                }

                val suffix = when {
                    finishEther != null -> "+ew"
                    finalWalkFloor != null -> "+walk"
                    else -> "+land"
                }
                validCandidates.add(
                    cost to TikiLivePlanner.LivePlan(
                        TikiLivePlannerLogic.PlanOption(
                            TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                            cost,
                            edges,
                            finalPt,
                            "escape-${arc.label}(${simSamples.size}$suffix)",
                            totalDist,
                        ),
                        synNodes,
                    ),
                )
            }
            if (validCandidates.isEmpty()) return null
            val nearBest = validCandidates.filter { it.first <= bestCost + 0.16 }
            return nearBest[ThreadLocalRandom.current().nextInt(nearBest.size)].second
        }

        /** Checks whether horizontal air-drift (Screenshot 4 light-blue arrow) lands cleanly onto any [goalFloors]. */
        fun findAirDriftRoofGoal(level: ClientLevel, player: LocalPlayer, cur: Vec3, goalFloors: List<BlockPos>): BlockPos? {
            for (gf in goalFloors.take(4)) {
                val gx = gf.x + 0.5
                val gy = gf.y + 1.0
                val gz = gf.z + 0.5
                val flat = hypot(gx - cur.x, gz - cur.z)
                val above = cur.y - gy
                if (flat !in 0.3..5.0 || above !in 1.5..8.5) continue
                val startAir = cur.add(0.0, 0.5, 0.0)
                val overGoal = Vec3(gx, cur.y + 0.5, gz)
                if (level.clip(ClipContext(startAir, overGoal, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS) {
                    continue
                }
                if (TikiLivePlanner.findClearGroundBelow(level, Vec3(gx, cur.y, gz), 10) == gf) {
                    return gf
                }
            }
            return null
        }

        private fun tryDownwardAotvGoal(
            level: ClientLevel,
            player: LocalPlayer,
            region: GateArea,
            probe: geiler.addons.client.macros.sim.EtherwarpMath.Probe,
            cur: Vec3,
            hopDrop: Double,
            goalFloors: List<BlockPos>,
            goalSet: Set<Long>,
            targetFloor: BlockPos,
            terrain: Terrain?,
            sharedConfig: AreaKillerConfig?,
            instantReach: Double,
        ): Triple<TikiTransitGraph.CurveSample, BlockPos, BlockPos?>? {
            val launch = cur.add(0.0, -hopDrop, 0.0)
            if (TikiTerrainProbes.hasSolidCollisionBetween(level, cur, launch)) return null
            val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
            val targetStand = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
            for (gf in goalFloors.take(4)) {
                val aimEye = Vec3(gf.x + 0.5, gf.y + 1.0 + 2.0 + InstantTransmission.EYE_HEIGHT, gf.z + 0.5)
                val delta = aimEye.subtract(eye)
                val len = delta.length()
                if (len < 4.0 || len > instantReach + 2.5) continue
                val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, delta.x / len, delta.y / len, delta.z / len, instantReach, 0.1)
                if (!trace.moved || trace.distance < 4.5) continue
                val next = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) continue
                val downFloor = TikiLivePlanner.findClearGroundBelow(level, next, 7) ?: continue
                val angles = SmoothRotation.lookAt(eye, aimEye)
                val sample = TikiTransitGraph.CurveSample(next.x, next.y, next.z, angles.yaw, angles.pitch, 95L)
                if (downFloor.asLong() in goalSet) {
                    return Triple(sample, downFloor, null)
                }
                val downStand = Vec3(downFloor.x + 0.5, downFloor.y + 1.0, downFloor.z + 0.5)
                if (downStand.distanceTo(targetStand) <= 6.5 &&
                    abs(downFloor.y - targetFloor.y) <= 2 &&
                    TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, downFloor, targetFloor)
                ) {
                    return Triple(sample, downFloor, targetFloor)
                }
            }
            return null
        }

        /** A pure Instant Transmission flight toward a scout goal, hugging local corridor terrain instead of empty sky. */
        fun planScoutFlight(
            level: ClientLevel,
            player: LocalPlayer,
            region: GateArea,
            params: TikiCurveRunner.TravelParams,
            goalX: Double,
            goalZ: Double,
            deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
        ): TikiLivePlanner.LivePlan? {
            if (!params.canInstant) return null
            val from = player.position()
            val center = TikiLivePlannerLogic.computeIslandCenter(TikiCoords.all().map { intArrayOf(it.x, it.y, it.z) })
            val refGoalY = (center.y - 12.0).coerceIn(134.0, 152.0)
            val skyY = TikiLodTerrain.recommendedCorridorSkyY(
                from.x, from.z, goalX, goalZ,
                min(from.y, refGoalY), refGoalY,
                clearance = 10.5, hardCapY = 170.0,
            )
            return buildExploreChain(
                level, player, region, from, !player.onGround(), from.y, TikiTransitGraph.Point3(goalX, skyY, goalZ), skyY,
                "scout-aotv", params, -1, -59, -1059, deadlineNanos, endInAir = true,
            )
        }

        /**
         * One continuous explore flight from [startPos]: climbs to [skyY] and re-aims every hop at [goal] until the
         * reach-based hop budget is used or the goal column is reached, then lands on the last hop that had ground
         * below. A blocked hop tries steeper and bent variants before the flight ends. The plan holds a single
         * AOTV_CHAIN edge (id [edgeId], from node [fromNodeId]) ending at synthetic node [synId].
         */
        fun buildExploreChain(
            level: ClientLevel,
            player: LocalPlayer,
            region: GateArea,
            startPos: Vec3,
            startAirborne: Boolean,
            pitReferenceY: Double,
            goal: TikiTransitGraph.Point3,
            skyY: Double,
            labelPrefix: String,
            params: TikiCurveRunner.TravelParams,
            fromNodeId: Int,
            edgeId: Int,
            synId: Int,
            deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
            endInAir: Boolean = false,
        ): TikiLivePlanner.LivePlan? {
            val probe = TikiLodTerrain.hybridProbe(level)
            val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
            val reach = params.instantReach
            val goalVec = Vec3(goal.x, goal.y, goal.z)
            val cap = TikiRouteRepairLogic.exploreHopCap(startPos.distanceTo(goalVec), reach)
            var cur = startPos
            var airborne = startAirborne
            val samples = ArrayList<TikiTransitGraph.CurveSample>(cap)
            var landFloor: BlockPos? = null
            var landCount = 0
            while (samples.size < cap) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) {
                    TikiLivePlanner.noteDeadline("buildExploreChain", System.nanoTime())
                    break
                }
                val launch = if (airborne) cur.add(0.0, -hopDrop, 0.0) else cur
                if (airborne && hasHybridSolidBetween(probe, cur, launch)) break
                val flatNow = hypot(goal.x - cur.x, goal.z - cur.z)
                if (samples.isNotEmpty() && flatNow <= 6.0) break
                val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
                var chosen: Vec3? = null
                var chosenAim: Vec3? = null
                var fallback: Vec3? = null
                var fallbackAim: Vec3? = null
                var fallbackProgress = 3.0
                for (aim in TikiRouteRepairLogic.exploreAimCandidates(launch.x, launch.y, launch.z, goal.x, goal.z, skyY, reach)) {
                    val delta = Vec3(aim[0] - launch.x, aim[1] - launch.y, aim[2] - launch.z)
                    val len = delta.length()
                    if (len < 3.0) continue
                    val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, delta.x / len, delta.y / len, delta.z / len, reach, 0.1)
                    if (!trace.moved || trace.distance < 4.5) continue
                    val next = Vec3(trace.x, trace.y, trace.z)
                    if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) continue
                    val aimVec = Vec3(aim[0], aim[1] + InstantTransmission.EYE_HEIGHT, aim[2])
                    if (!TikiRouteRepairLogic.isBlocked(trace.distance, min(len, reach))) {
                        chosen = next
                        chosenAim = aimVec
                        break
                    }
                    val progress = flatNow - hypot(goal.x - next.x, goal.z - next.z)
                    if (progress > fallbackProgress) {
                        fallbackProgress = progress
                        fallback = next
                        fallbackAim = aimVec
                    }
                }
                val next = chosen ?: fallback ?: break
                val aimEye = chosenAim ?: fallbackAim ?: break
                val angles = SmoothRotation.lookAt(eye, aimEye)
                samples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, angles.yaw, angles.pitch, 95L))
                cur = next
                airborne = true
                val drop = TikiLodTerrain.findHybridGroundBelow(level, kotlin.math.floor(cur.x).toInt(), cur.y, kotlin.math.floor(cur.z).toInt(), 36)
                if (drop != null &&
                    !TikiLivePlannerLogic.isExplorePitDive(pitReferenceY, goal.y - 16.0, drop.y.toDouble()) &&
                    (!level.isLoaded(drop) || TikiTerrainProbes.isNotTrappedFloor(level, drop))
                ) {
                    landFloor = drop
                    landCount = samples.size
                }
            }
            // A scouting leg hands over in the air, so it keeps every hop and needs no ground below (high flights found none
            // within 36 blocks and the player fell while no leg could be planned).
            val airEnd = endInAir && samples.size >= 2
            val finalFloor = landFloor
            if (!airEnd && (finalFloor == null || landCount < 2)) return null
            val flight = if (airEnd) samples.toList() else samples.subList(0, landCount).toList()
            val last = flight.last()
            val finalPos = if (airEnd) Vec3(last.x, last.y, last.z) else Vec3(finalFloor!!.x + 0.5, finalFloor.y + 1.0, finalFloor.z + 0.5)
            if (finalPos.distanceTo(startPos) < 16.0 && startPos.distanceTo(goalVec) > 28.0) return null
            val node = if (airEnd) {
                TikiTransitGraph.Node(synId, last.x, last.y, last.z, TikiTransitGraph.NodeKind.JUNCTION)
            } else {
                TikiLivePlanner.junctionNode(synId, finalFloor!!)
            }
            val cost = flight.size * 0.16 + 0.25
            val edge = TikiTransitGraph.Edge(
                id = edgeId,
                fromId = fromNodeId,
                toId = synId,
                kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                costSeconds = cost,
                curve = flight,
                corridorRadius = 4.0,
            )
            return TikiLivePlanner.LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                    cost,
                    listOf(edge),
                    TikiTransitGraph.Point3(node.x, node.y, node.z),
                    "$labelPrefix(${flight.size})",
                    startPos.distanceTo(finalPos),
                ),
                mapOf(synId to node),
            )
        }

        /** Uses Torrhus Island LOD terrain to plan a collision-free open-air flight toward an unloaded remote live Tiki. */
        fun planApproachUnloadedWithLod(
            level: ClientLevel,
            player: LocalPlayer,
            region: GateArea,
            remoteTiki: BlockPos,
            params: TikiCurveRunner.TravelParams,
            deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
        ): TikiLivePlanner.LivePlan? {
            if (!params.canInstant || !TikiLodTerrain.isAvailable()) return null
            val fromPos = player.position()
            val goalStand = Vec3(remoteTiki.x + 0.5, remoteTiki.y + 1.0, remoteTiki.z + 0.5)
            val totalDist = fromPos.distanceTo(goalStand)
            if (totalDist < 20.0) return null
            val probe = TikiLodTerrain.hybridProbe(level)
            val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
            val arcs = TikiLivePlannerLogic.buildExtendedCurveArcs(
                TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                TikiTransitGraph.Point3(goalStand.x, goalStand.y, goalStand.z),
                params.instantReach,
            )
            for (arc in arcs) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) {
                    TikiLivePlanner.noteDeadline("planApproachUnloadedWithLod", System.nanoTime())
                    return null
                }
                var cur = fromPos
                var airborne = !player.onGround()
                val samples = ArrayList<TikiTransitGraph.CurveSample>(arc.samples.size)
                var bestDrop: BlockPos? = null
                for (wp in arc.samples) {
                    val launch = if (airborne) cur.add(0.0, -hopDrop, 0.0) else cur
                    if (airborne && hasHybridSolidBetween(probe, cur, launch)) break
                    val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
                    val aimEye = Vec3(wp.x, wp.y + InstantTransmission.EYE_HEIGHT + if (airborne) hopDrop else 0.0, wp.z)
                    val delta = aimEye.subtract(eye)
                    val len = delta.length()
                    if (len < 3.0) continue
                    val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, delta.x / len, delta.y / len, delta.z / len, params.instantReach, 0.1)
                    if (!trace.moved || trace.distance < 4.5) break
                    val next = Vec3(trace.x, trace.y, trace.z)
                    if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) break
                    val angles = SmoothRotation.lookAt(eye, aimEye)
                    samples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, angles.yaw, angles.pitch, 95L))
                    cur = next
                    airborne = true
                    val drop = TikiLodTerrain.findHybridGroundBelow(level, kotlin.math.floor(cur.x).toInt(), cur.y, kotlin.math.floor(cur.z).toInt(), 24)
                    if (drop != null && !TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalStand.y, drop.y.toDouble())) {
                        bestDrop = drop
                    }
                    // One continuous flight: land only once near the goal (the arc itself is reach-based, up to 12 hops).
                    if (cur.distanceTo(goalStand) <= 38.0 && bestDrop != null) break
                }
                val finalFloor = bestDrop ?: continue
                if (samples.isEmpty()) continue
                val finalPos = Vec3(finalFloor.x + 0.5, finalFloor.y + 1.0, finalFloor.z + 0.5)
                if (finalPos.distanceTo(goalStand) > totalDist - 12.0) continue
                val synId = -1060
                val node = TikiLivePlanner.junctionNode(synId, finalFloor)
                val cost = samples.size * 0.16 + 0.25
                val edge = TikiTransitGraph.Edge(
                    id = -60,
                    fromId = -1,
                    toId = synId,
                    kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                    costSeconds = cost,
                    curve = samples,
                    corridorRadius = 3.5,
                )
                return TikiLivePlanner.LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                        cost,
                        listOf(edge),
                        TikiTransitGraph.Point3(node.x, node.y, node.z),
                        "lod-approach(${samples.size})",
                        totalDist,
                    ),
                    mapOf(synId to node),
                )
            }
            return null
        }

        private fun hasHybridSolidBetween(probe: geiler.addons.client.macros.sim.EtherwarpMath.Probe, topFeet: Vec3, botFeet: Vec3): Boolean {
            val bx = kotlin.math.floor(topFeet.x).toInt()
            val bz = kotlin.math.floor(topFeet.z).toInt()
            val y0 = kotlin.math.floor(min(topFeet.y, botFeet.y)).toInt()
            val y1 = kotlin.math.floor(max(topFeet.y, botFeet.y) + 1.8).toInt()
            for (y in y0..y1) {
                if (probe.flags(bx, y, bz) and geiler.addons.client.macros.sim.EtherwarpMath.OBSTRUCTS != 0) return true
            }
            return false
        }
    }
}
