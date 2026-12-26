package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.tiki.TikiSolver
import geiler.addons.client.tiki.TikiStacks
import geiler.addons.client.tiki.TikiTargetRules
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Unified, physics-verified 3D multi-modal pathfinder for Torrhus Canyon:
 * Plans complete, arrival-guaranteed sequences mixing:
 * - **WALK** (cave exits, corner sidesteps, cave-mouth-to-Tiki approaches via [Terrain] + bounded [PathSearch]),
 * - **FALL** (controlled cliff drops onto verified solid lower floors),
 * - **ETHERWARP** (multi-face aim search verified with [TeleportCheck.warp], 1-hop or multi-hop over ray-discovered ledges),
 * - **AOTV_HOP** (single Instant Transmission onto a cliff/overhang + verified vertical landing on solid ground), and
 * - **AOTV_CHAIN** (gravity-simulated Tiki-to-Tiki curves ending strictly on a verified Tiki floor or a gravity-safe mid-air Etherwarp).
 *
 * Every HUNT plan terminates on a LOS-verified standable floor beside the exact target Tiki, and every EXPLORE plan
 * terminates on a real loaded solid vantage floor (never floating mid-air).
 */
object TikiLivePlanner {
    const val SKULL_REACH = 4.25
    private const val ETHER_1_COST = 0.62
    private const val AOTV_HOP_COST = 0.55
    private const val CURVE_HOP_COST = 0.22
    private const val SYNTHETIC_NODE_BASE = -1000
    private const val MAX_SEARCH_EXPANSIONS = 36
    private const val MAX_SEARCH_DEPTH = 5
    private const val MAX_SEARCH_MS = 28L
    private const val EXPLORE_MULTI_MODAL_CAP_MS = 6L
    private const val PHYSICS_CURVE_MAX_MS = 30L

    data class SearchBudget(
        val maxExpansions: Int = MAX_SEARCH_EXPANSIONS,
        val maxDepth: Int = MAX_SEARCH_DEPTH,
        val maxMs: Long = MAX_SEARCH_MS,
    )

    data class LivePlan(
        val option: TikiLivePlannerLogic.PlanOption,
        val syntheticNodes: Map<Int, TikiTransitGraph.Node>,
    )

    // ------------------------------------------------------------------ Skull LOS & sidestepping

    /**
     * True only when the player is at a compatible elevation (never standing on a cave roof above the Tiki) AND
     * has unobstructed block line-of-sight (`OUTLINE` + no solid `COLLIDER` wall in between) to at least one skull.
     */
    @JvmOverloads
    fun canReachTikiSkulls(level: ClientLevel, player: LocalPlayer, tikiCoord: BlockPos, requireSneakLos: Boolean = false): Boolean {
        if (player.y > tikiCoord.y + 3.2 || player.y < tikiCoord.y - 2.6) return false
        if (TikiLivePlannerLogic.isStandingOnTiki(player.x, player.y, player.z, tikiCoord.x, tikiCoord.y, tikiCoord.z)) return false
        if (!requireSneakLos && hypot(player.x - (tikiCoord.x + 0.5), player.z - (tikiCoord.z + 0.5)) > 4.35) return false
        val base = tikiCoord.above()
        val read = IntArray(TikiStacks.STACK_HEIGHT)
        var present = 0
        var hiddenIdx = -1
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            val sp = base.above(i)
            if (TikiStacks.isSkull(level, sp)) present++
            read[i] = TikiStacks.readRotation(level, sp)
            if (read[i] < 0) hiddenIdx = i
        }
        if (present == 0) return false
        val standVis = countVisibleSkulls(level, player, player.eyePosition, tikiCoord)
        val sneakVis = if (requireSneakLos) countVisibleSkulls(level, player, player.position().add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0), tikiCoord) else standVis
        val activeIdx = (if (hiddenIdx < 0) TikiSolver.solve(read, TikiSolver.Rule.OBSERVED)?.index else TikiSolver.solveWithHidden(read, hiddenIdx)?.index) ?: 0
        val activeVis = hasExactSkullLineOfSight(level, player, player.eyePosition, base.above(activeIdx))
        return TikiLivePlannerLogic.acceptsSkullArrival(present, standVis, sneakVis, activeVis, requireSneakLos)
    }

    /** Counts how many present skulls of [tikiCoord] have clean `OUTLINE` + `COLLIDER` line-of-sight from [eye]. */
    fun countVisibleSkulls(level: ClientLevel, player: LocalPlayer, eye: Vec3, tikiCoord: BlockPos): Int {
        val base = tikiCoord.above()
        var visible = 0
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            val skullPos = base.above(i)
            if (!TikiStacks.isSkull(level, skullPos)) continue
            if (hasExactSkullLineOfSight(level, player, eye, skullPos)) visible++
        }
        return visible
    }

    /** True when casting from [eye] to [skullPos] within [SKULL_REACH] hits [skullPos] directly with no grass/wall in front. */
    fun hasExactSkullLineOfSight(level: ClientLevel, player: LocalPlayer, eye: Vec3, skullPos: BlockPos): Boolean {
        val center = Vec3(skullPos.x + 0.5, skullPos.y + 0.32, skullPos.z + 0.5)
        if (eye.distanceTo(center) > SKULL_REACH) return false
        val outline = level.clip(ClipContext(eye, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        if (outline.type != HitResult.Type.MISS && outline.blockPos != skullPos) return false
        val collider = level.clip(ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return collider.type == HitResult.Type.MISS || collider.blockPos == skullPos
    }

    /**
     * Finds the nearest walkable standable floor position around [base] whose eye position has exact unobstructed
     * `OUTLINE` sight to [skullPos] (used by [TikiPuzzleExecutor] to step cleanly around grass, crimson roots, or rock corners).
     */
    fun findClearViewSpotForSkull(
        level: ClientLevel,
        player: LocalPlayer,
        base: BlockPos,
        skullPos: BlockPos,
        sneaking: Boolean = false,
    ): Vec3? {
        val tikiCoord = base.below()
        val pPos = player.position()
        val eyeH = if (sneaking) EtherwarpMath.SNEAK_EYE_HEIGHT else player.eyeHeight.toDouble()
        var best: Vec3? = null
        var bestDistSq = Double.POSITIVE_INFINITY
        for (dx in -3..3) {
            for (dz in -3..3) {
                if (dx == 0 && dz == 0) continue
                if (hypot(dx.toDouble(), dz.toDouble()) > 3.6) continue
                for (dy in -1..1) {
                    val floor = BlockPos(tikiCoord.x + dx, tikiCoord.y + dy, tikiCoord.z + dz)
                    if (!isStandableFloor(level, floor)) continue
                    val standPos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                    if (abs(standPos.y - pPos.y) > 1.25) continue
                    val dSq = pPos.distanceToSqr(standPos)
                    if (dSq < 0.35 * 0.35) continue
                    if (!TikiTerrainProbes.hasWalkableStepBetween(level, player, pPos, standPos)) continue
                    val eye = standPos.add(0.0, eyeH, 0.0)
                    if (!hasExactSkullLineOfSight(level, player, eye, skullPos)) continue
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq
                        best = standPos
                    }
                }
            }
        }
        return best
    }

    // ------------------------------------------------------------------ Public planning entry points

    /**
     * Fast Pass-1 planner for clearly visible or directly reachable live Tikis (`ALREADY_IN_REACH`, `DIRECT_ETHERWARP_1`,
     * `CLOSE_NATURAL` walk/fall/`AOTV_HOP`, or a clean 1-hop front-ledge Etherwarp + short straight walk).
     */
    @JvmOverloads
    fun planDirectToTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        tikiCoord: BlockPos,
        params: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig? = null,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        val fromPos = player.position()
        if (canReachTikiSkulls(level, player, tikiCoord)) {
            return inReachPlan(fromPos)
        }
        if (!level.isLoaded(tikiCoord)) return null
        val goalFloors = collectTikiFloorCandidates(level, player, tikiCoord, fromPos)
        if (goalFloors.isEmpty()) return null
        val tikiCenter = Vec3(tikiCoord.x + 0.5, tikiCoord.y + 1.5, tikiCoord.z + 0.5)
        val dist = fromPos.distanceTo(tikiCenter)
        val terrain = sharedConfig?.let { Terrain(level, player, it, region) }
        val options = collectDirectOptions(
            level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, dist, includeApproachWalk = true, deadlineNanos,
        )
        val best = TikiLivePlannerLogic.pickBest(options.map { it.option }) ?: return null
        return options.firstOrNull { it.option === best }
    }

    private fun collectDirectOptions(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        terrain: Terrain?,
        sharedConfig: AreaKillerConfig?,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        goalFloors: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        dist: Double,
        includeApproachWalk: Boolean,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): MutableList<LivePlan> {
        val options = ArrayList<LivePlan>(4)
        var hasDirectEw = false
        // Each tier costs a few ms of probes: stop between tiers once the tick's planning time is spent.
        fun outOfTime() = TikiRouteRepairLogic.expired(deadlineNanos)

        // Tier 1a: Direct 1-hop Etherwarp straight onto a front-side LOS-verified goal floor (penalized when < 13.5m
        // so walking, dropping off a cliff, or a quick standing AOTV hop wins naturally at close range!).
        if (params.canEther && dist <= params.etherReach + 4.5) {
            TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, fromPos, goalFloors, params.etherReach)?.let { (floor, aim) ->
                hasDirectEw = true
                val ewCost = TikiLivePlannerLogic.etherwarpEffectiveCost(dist, ETHER_1_COST) + etherStyle(fromPos, floor, true, floor.y + 1.0)
                val synId = SYNTHETIC_NODE_BASE - 1
                val node = tikiNode(synId, floor, tikiCoord)
                val edge = etherEdge(-10, -1, synId, floor, aim, ewCost)
                options.add(
                    LivePlan(
                        TikiLivePlannerLogic.PlanOption(
                            TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1,
                            ewCost,
                            listOf(edge),
                            TikiTransitGraph.Point3(node.x, node.y, node.z),
                            "direct-ew1",
                            dist,
                        ),
                        mapOf(synId to node),
                    ),
                )
            }
        }

        if (outOfTime()) return options
        // Front-ledge 1-hop Etherwarp + tiny walk settle when skull LOS is blocked by 1 lip block right in front.
        if (includeApproachWalk && !hasDirectEw && params.canEther && dist in 12.0..(params.etherReach + 4.5)) {
            findDirectFrontLedgeWalkPlan(level, player, region, fromPos, goalFloors, tikiCoord, params.etherReach, dist)?.let {
                options.add(it)
            }
        }

        if (outOfTime()) return options
        // Walk-Out-of-Cover + Teleport: when direct EW is blocked by tree foliage/overhang, step 2..6.5m to a clearing -> 1-hop EW/curve.
        if (includeApproachWalk && !hasDirectEw && dist > 9.0 && (player.onGround() || findClearGroundBelow(level, fromPos, 2) != null)) {
            TikiLiveNavigator.planWalkOutAndTeleport(
                level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, dist, deadlineNanos,
            )?.let { options.add(it) }
        }
        if (outOfTime()) return options
        // Tier 1b: Verified short ground walk (preferred over crouching for tiny <10m Etherwarps and short AOTV hops!).
        var hasNaturalGround = false
        if (dist <= 22.0 && (player.onGround() || findClearGroundBelow(level, fromPos, 2) != null)) {
            findVerifiedWalkToGoal(level, player, terrain, sharedConfig, fromPos, goalFloors, tikiCoord, dist)?.let {
                options.add(it)
                hasNaturalGround = true
            }
        }

        if (outOfTime()) return options
        // Tier 1c: Direct controlled cliff fall onto a goal floor below (walk off nearby ledge instead of Etherwarping around!).
        findDirectFallToGoal(level, player, region, fromPos, goalFloors, tikiCoord, dist)?.let {
            options.add(it)
            hasNaturalGround = true
        }

        // Tier 1d: Direct single standing AOTV_HOP landing cleanly on a front-side goal floor.
        if (params.canInstant && dist in 5.5..(params.instantReach + 4.5) && (!hasNaturalGround || dist >= params.instantReach - 1.5)) {
            findDirectAotvHopToGoal(level, player, region, fromPos, goalFloors, tikiCoord, params.instantReach, dist)?.let { options.add(it) }
        }
        return options
    }

    private fun findDirectFrontLedgeWalkPlan(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos,
        etherReach: Double,
        dist: Double,
    ): LivePlan? {
        val tx = tikiCoord.x + 0.5
        val tz = tikiCoord.z + 0.5
        val ax = fromPos.x - tx
        val az = fromPos.z - tz
        val aLen = hypot(ax, az).coerceAtLeast(1.0)
        val candidates = ArrayList<Pair<BlockPos, Double>>()
        for (dx in -5..5) {
            for (dz in -5..5) {
                val flat = hypot(dx.toDouble(), dz.toDouble())
                if (flat !in 3.8..5.6) continue
                for (dy in -1..2) {
                    val floor = BlockPos(tikiCoord.x + dx, tikiCoord.y + dy, tikiCoord.z + dz)
                    if (!isStandableFloor(level, floor)) continue
                    val dot = ((floor.x + 0.5 - tx) * ax + (floor.z + 0.5 - tz) * az) / (flat * aLen)
                    if (dot < -0.15) continue
                    candidates.add(floor to -dot + abs(dy) * 0.4)
                }
            }
        }
        candidates.sortBy { it.second }
        for ((approachFloor, _) in candidates.take(6)) {
            val aim = findVisibleEtherAimOnBlock(level, player, region, fromPos, approachFloor, etherReach) ?: continue
            val approachFeet = Vec3(approachFloor.x + 0.5, approachFloor.y + 1.0, approachFloor.z + 0.5)
            val nearestGf = goalFloors
                .sortedBy { approachFeet.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) }
                .firstOrNull { gf ->
                    TikiTerrainProbes.hasClearGroundWalkLine(level, player, approachFeet, Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5))
                } ?: continue
            val walkDist = approachFeet.distanceTo(Vec3(nearestGf.x + 0.5, nearestGf.y + 1.0, nearestGf.z + 0.5))
            val ewCost = TikiLivePlannerLogic.etherwarpEffectiveCost(dist, ETHER_1_COST) + etherStyle(fromPos, approachFloor, true, nearestGf.y + 1.0)
            val walkCost = max(0.35, walkDist / 4.8)
            val jId = SYNTHETIC_NODE_BASE - 30
            val gId = SYNTHETIC_NODE_BASE - 31
            val jNode = junctionNode(jId, approachFloor)
            val gNode = tikiNode(gId, nearestGf, tikiCoord)
            val e1 = etherEdge(-30, -1, jId, approachFloor, aim, ewCost)
            val e2 = TikiTransitGraph.Edge(-31, jId, gId, TikiTransitGraph.EdgeKind.WALK, walkCost)
            return LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND,
                    ewCost + walkCost,
                    listOf(e1, e2),
                    TikiTransitGraph.Point3(gNode.x, gNode.y, gNode.z),
                    "plan(ew+walk)",
                    dist,
                ),
                mapOf(jId to jNode, gId to gNode),
            )
        }
        return null
    }

    /**
     * Plans a complete, physics-verified travel path from [player]'s live position to an exact LOS-verified floor
     * beside [tikiCoord], combining direct Etherwarp, multi-modal A* (`WALK` + `FALL` + `ETHERWARP` + `AOTV_HOP`),
     * gravity-simulated Tiki-to-Tiki `AOTV_CHAIN` curves, and verified recorded route hints.
     */
    @JvmOverloads
    fun planToTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        tikiCoord: BlockPos,
        params: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig? = null,
        budget: SearchBudget = SearchBudget(),
        originOverride: Vec3? = null,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
        resume: Boolean = true,
    ): LivePlan? {
        val startedNanos = System.nanoTime()
        val fromPos = originOverride ?: player.position()
        if (originOverride == null && canReachTikiSkulls(level, player, tikiCoord)) {
            return inReachPlan(fromPos)
        }

        val loaded = level.isLoaded(tikiCoord)
        val tikiCenter = Vec3(tikiCoord.x + 0.5, tikiCoord.y + 1.5, tikiCoord.z + 0.5)
        val dist = fromPos.distanceTo(tikiCenter)
        // Never substitute a 1-hop explore step inside HUNT: unloaded live Tikis are approached in explore mode
        // so they never outscore closer loaded Tikis or trigger false "arrived without skull LOS" blacklisting!
        if (!loaded) return null

        val goalFloors = collectTikiFloorCandidates(level, player, tikiCoord, fromPos)
        if (goalFloors.isEmpty()) return null

        val terrain = sharedConfig?.let { Terrain(level, player, it, region) }
        // A call cut by the deadline goes on next tick from the next tier (same plan, spread over ticks — including pre-planner slices).
        val resumable = resume && deadlineNanos != TikiRouteRepairLogic.NO_DEADLINE
        val originSalt = if (originOverride != null) 0x517CC1B727220A95L else 0L
        val jobKey = (tikiCoord.asLong() * 31L + TikiPlanThrottle.packCell(fromPos.x, fromPos.y, fromPos.z)) xor originSalt
        val job = if (resumable) planJobs.get(jobKey, Util.getMillis()) else TikiPlanJob(TikiPlanTiers.COUNT, 0L)
        val options = job.options
        val sliceTotalMs = if (deadlineNanos == TikiRouteRepairLogic.NO_DEADLINE) {
            Long.MAX_VALUE
        } else {
            max(1L, (deadlineNanos - startedNanos) / 1_000_000L)
        }
        var fresh = true
        var outOfTime = false
        lastCallTimedOut = false
        fun tier(index: Int, enabled: Boolean, body: () -> LivePlan?) {
            if (outOfTime || !job.shouldRun(index)) return
            if (!enabled) return job.finished(index, null)
            if (!fresh && TikiRouteRepairLogic.expired(deadlineNanos)) {
                outOfTime = true
                return
            }
            val began = System.nanoTime()
            val found = body()
            val ranMs = (System.nanoTime() - began) / 1_000_000L
            TikiPlanTiers.addTime(index, ranMs)
            if (found == null && TikiRouteRepairLogic.expired(deadlineNanos)) {
                // Only a tier that had a real share of the slice budget earns a strike (two skip it).
                val fairThreshold = min(TikiPlanTiers.FAIR_MS, max(2L, sliceTotalMs - 1L))
                val fair = fresh && ranMs >= fairThreshold
                if (job.overran(index, fair)) TikiPlanTiers.noteSkipped(index)
                if (fair) lastCallProgressed = true
                outOfTime = true
            } else {
                job.finished(index, found)
                lastCallProgressed = true
            }
            fresh = false
        }
        lastCallProgressed = false

        tier(TikiPlanTiers.DIRECT, true) {
            val direct = collectDirectOptions(
                level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, dist, includeApproachWalk = true, deadlineNanos,
            )
            options.addAll(direct.drop(1))
            direct.firstOrNull()
        }
        val openArea = TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(fromPos.x, fromPos.y + 1.0, fromPos.z)) ||
            level.canSeeSky(BlockPos.containing(fromPos.x, fromPos.y + 1.8, fromPos.z))
        val turnDeg = cameraTurnDegreesTo(player, tikiCenter)
        val hasDirectEw1 = options.any { it.option.mode == TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1 }
        val preferEwShortCircuit = TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(dist, turnDeg, openArea, hasDirectEw1)
        val preferOpenAirSpam = openArea && !preferEwShortCircuit && dist >= 14.0
        fun done(): LivePlan? {
            planJobs.drop(jobKey)
            TikiPlanTiers.logTimes()
            return pickBestOf(options, preferOpenAirSpam)
        }

        if (!job.shouldRun(TikiPlanTiers.DIRECT) && options.isNotEmpty()) {
            val bestTier1 = TikiLivePlannerLogic.pickBest(options.map { it.option }, preferOpenAirSpam)
            // A saved pair route and the spam arch beat a single Etherwarp, so only a close natural move returns early.
            if (options.firstOrNull { it.option === bestTier1 }?.option?.mode == TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL) return done()
        }

        // Tier 0.5: saved per-pair trained route (guide, validated live). Never short-circuit when a clean direct
        // 1-hop Etherwarp already exists or within 55 m so 1-hop/2-hop Etherwarps & live curves compete fairly!
        val hasGraph = graph != null && graph.nodes().isNotEmpty()
        val allowPairShortCircuit = !hasDirectEw1 && dist > 55.0
        var pairWins: LivePlan? = null
        tier(TikiPlanTiers.PAIR, hasGraph) {
            planTrainedPair(level, player, region, graph!!, fromPos, tikiCoord, goalFloors, params, dist, deadlineNanos)?.also { pair ->
                if (allowPairShortCircuit && TikiMoveRules.pairShortCircuits(pair.option.costSeconds, dist, params.instantReach)) {
                    pairWins = pair
                }
            }
        }
        pairWins?.let {
            planJobs.drop(jobKey)
            return it
        }

        val skipTwoHop = TikiLivePlannerLogic.shouldSkipTwoHopTier(options.map { it.option })
        // Tier 1.5: Dedicated fast 2-hop Etherwarp solver over corridor Tiki spots, graph nodes, and dynamic ray-fan ledges.
        tier(TikiPlanTiers.TWO_HOP, !skipTwoHop && params.canEther && dist <= params.etherReach * 2.0 - 2.0) {
            planTwoHopEtherwarp(level, player, region, graph, fromPos, goalFloors, tikiCoord, tikiCenter, params, dist, deadlineNanos)
        }

        // Tier 2: Gravity-simulated curved/straight AOTV spam (or obstacle-steering ridge cruise / walk-out / escape).
        tier(TikiPlanTiers.CURVE, params.canInstant && dist in 10.0..145.0) {
            TikiLiveNavigator.planPhysicsCurvedAotv(
                level, player, region, terrain, sharedConfig, graph, fromPos, tikiCoord, goalFloors, params, dist,
                startAirborne = if (originOverride != null) false else !player.onGround(), deadlineNanos = deadlineNanos,
            )
        }

        val skipSlower = TikiLivePlannerLogic.shouldSkipSlowerTiers(options.map { it.option })
        // Tier 3: Unified physics-verified multi-modal A* (WALK + FALL + ETHERWARP + AOTV_HOP + recorded hints).
        tier(TikiPlanTiers.ASTAR, !skipSlower) {
            searchMultiModal(
                level, player, region, terrain, sharedConfig, graph, fromPos, goalFloors, tikiCoord, tikiCenter, params, dist,
                budget.copy(maxMs = TikiRouteRepairLogic.capMs(budget.maxMs, deadlineNanos)),
                deadlineNanos = deadlineNanos,
            )
        }

        // Tier 4: Strict recorded corridor — ONLY if the recorded graph has an exact node for THIS target Tiki!
        tier(TikiPlanTiers.CORRIDOR, hasGraph && !skipSlower) {
            planStrictRecordedCorridor(level, player, region, graph!!, fromPos, tikiCoord, goalFloors, params, dist, deadlineNanos)
        }

        if (outOfTime && !job.allDone()) {
            noteDeadline("planToTiki", startedNanos)
            lastCallTimedOut = resumable
            // Resumed next tick; a one-shot call (no cache) keeps the old behaviour and ranks what it has.
            return if (resumable) null else pickBestOf(options, preferOpenAirSpam)
        }
        // Walking is only the final settle and a single Etherwarp loses to a passing spam arch; both fall back to the full pool.
        return done()
    }

    private val planJobs = TikiPlanJobs<LivePlan>(TikiPlanTiers.COUNT)

    private var lastCallProgressed = false
    private var lastCallTimedOut = false

    /** Whether a resumable [planToTiki] call ran or settled a tier since the last ask (a cut-off still making headway). */
    fun consumeProgress(): Boolean = lastCallProgressed.also { lastCallProgressed = false }

    /** True when the last [planToTiki] call suspended mid-job due to [deadlineNanos] and should resume next tick. */
    fun consumeTimedOut(): Boolean = lastCallTimedOut.also { lastCallTimedOut = false }

    fun clearJobs() {
        planJobs.clear()
        lastCallProgressed = false
        lastCallTimedOut = false
    }

    private fun inReachPlan(fromPos: Vec3) = LivePlan(
        TikiLivePlannerLogic.PlanOption(
            TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH, 0.0, emptyList(), TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z), "in-reach", 0.0,
        ),
        emptyMap(),
    )

    private fun pickBestOf(options: List<LivePlan>, preferOpenAirSpam: Boolean): LivePlan? {
        val pool = options.filter {
            it.option.mode == TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL ||
                TikiLiveNavigatorLogic.isWalkOutPrefix(it.option.label, it.option.edges) ||
                TikiLivePlannerLogic.isWalkOnlyAsSettle(it.option.edges)
        }.ifEmpty { options }
        val archPool = TikiLivePlannerLogic.dropSingleEtherWhenArch(pool.map { it.option })
        val bestOption = TikiLivePlannerLogic.pickBest(archPool, preferOpenAirSpam) ?: return null
        return options.firstOrNull { it.option === bestOption }
    }

    /** Extra cost of an Etherwarp from [from] onto [floor] that the recorded routes avoid (up, tiny, dip then climb). */
    private fun etherStyle(from: Vec3, floor: BlockPos, landsOnTiki: Boolean, goalFeetY: Double): Double {
        val land = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
        return TikiMoveRules.etherwarpStylePenalty(from.y, land.y, from.distanceTo(land), landsOnTiki, goalFeetY)
    }

    /** Logs (at most every 5 s per function) that a planner call ran out of its caller-given time. */
    internal fun noteDeadline(fn: String, startedNanos: Long) {
        if (TikiPairRoutes.shouldLog("deadline|$fn", Util.getMillis())) {
            TikiMacro.diagnostics("plan deadline hit fn=$fn ms=${(System.nanoTime() - startedNanos) / 1_000_000L}")
        }
    }

    /** Single-target overload for exploring toward an unloaded coordinate (always lands on a real loaded solid floor!). */
    @JvmOverloads
    fun planToExplore(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        destCoord: BlockPos,
        params: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig? = null,
        recentVantages: Collection<BlockPos> = emptyList(),
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? = planToExplore(level, player, region, graph, listOf(destCoord), params, sharedConfig, recentVantages, deadlineNanos)

    /**
     * Plans a complete, physics-verified route from [player]'s current position onto a **REAL LOADED SOLID VANTAGE FLOOR**
     * strictly making forward progress toward [unseenCoords] so chunks load cleanly without oscillating or terminating mid-air.
     */
    @JvmOverloads
    fun planToExplore(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        unseenCoords: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig? = null,
        recentVantages: Collection<BlockPos> = emptyList(),
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        if (unseenCoords.isEmpty()) return null
        val startedNanos = System.nanoTime()
        val fromPos = player.position()
        val terrain = sharedConfig?.let { Terrain(level, player, it, region) }

        val primary = unseenCoords.first()
        val goalCenter = Vec3(primary.x + 0.5, primary.y + 1.5, primary.z + 0.5)
        val unseenCenters = unseenCoords.map { Vec3(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
        val startDist = fromPos.distanceTo(goalCenter)

        fun makesProgressTowardAny(pos: Vec3, climb: Double, openSky: Boolean): Boolean = unseenCenters.any { gc ->
            TikiLivePlannerLogic.isForwardExploreStep(fromPos.distanceTo(gc), pos.distanceTo(gc), climb, openSky)
        }

        fun isRecentVantage(floor: BlockPos): Boolean = recentVantages.any { prev ->
            val dx = (prev.x - floor.x).toDouble()
            val dz = (prev.z - floor.z).toDouble()
            dx * dx + dz * dz <= 10.0 * 10.0 && abs(prev.y - floor.y) <= 4
        }

        val vantageSet = LinkedHashSet<BlockPos>()
        val openSkyCache = HashMap<BlockPos, Boolean>(32)
        fun cachedOpenSky(floor: BlockPos): Boolean =
            openSkyCache.getOrPut(floor) { TikiTerrainProbes.hasOpenSkyAbove(level, floor) }

        // Source 1: Loaded Tiki spots strictly making forward progress toward any unseen cluster target (budget-safe).
        for (coord in TikiCoords.all()) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val rawPos = Vec3(coord.x + 0.5, coord.y + 1.0, coord.z + 0.5)
            if (rawPos.distanceToSqr(fromPos) < 9.0 * 9.0) continue
            if (TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalCenter.y, coord.y.toDouble())) continue
            if (!makesProgressTowardAny(rawPos, coord.y + 1.0 - fromPos.y, true)) continue
            if (!level.isLoaded(coord)) continue
            val floor = TikiTerrainProbes.findStandableNearTiki(level, coord) ?: continue
            if (isRecentVantage(floor)) continue
            if (TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalCenter.y, floor.y.toDouble())) continue
            val cPos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
            if (cPos.distanceTo(fromPos) < 10.0) continue
            val openSky = cachedOpenSky(floor)
            if (makesProgressTowardAny(cPos, floor.y + 1.0 - fromPos.y, openSky)) {
                vantageSet.add(floor)
            }
        }

        // Source 2: Loaded grounded recorded graph nodes (cheap 3D distance + progress pre-filter before block lookups).
        if (graph != null && !TikiRouteRepairLogic.expired(deadlineNanos)) {
            for (n in graph.nodes()) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                val nPosRaw = Vec3(n.x, n.y, n.z)
                val distSq = nPosRaw.distanceToSqr(fromPos)
                if (distSq < 10.0 * 10.0 || distSq > 110.0 * 110.0) continue
                if (TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalCenter.y, n.y - 1.0)) continue
                if (!makesProgressTowardAny(nPosRaw, n.y - fromPos.y, true)) continue
                val bp = BlockPos.containing(n.x, n.y, n.z)
                if (!level.isLoaded(bp)) continue
                val floor = findSolidFloorAt(level, bp) ?: continue
                if (isRecentVantage(floor)) continue
                if (TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalCenter.y, floor.y.toDouble())) continue
                if (abs(n.y - (floor.y + 1.0)) > 2.0) continue
                val nPos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                if (nPos.distanceTo(fromPos) < 10.0) continue
                val openSky = cachedOpenSky(floor)
                if (makesProgressTowardAny(nPos, floor.y + 1.0 - fromPos.y, openSky)) {
                    vantageSet.add(floor)
                }
            }
        }

        // Source 3: Ray-cast green Etherwarp landings forward toward the unseen target (budget-sliced <= 4 ms).
        if (params.canEther && !TikiRouteRepairLogic.expired(deadlineNanos)) {
            val rayDeadline = minOf(deadlineNanos, TikiRouteRepairLogic.deadlineAfterMs(4L))
            for ((floor, _) in TikiTerrainProbes.discoverEtherwarpVantages(level, player, region, fromPos, goalCenter, params.etherReach, 14, deadlineNanos = rayDeadline)) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                if (isRecentVantage(floor)) continue
                if (TikiLivePlannerLogic.isExplorePitDive(fromPos.y, goalCenter.y, floor.y.toDouble())) continue
                val lp = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                val openSky = cachedOpenSky(floor)
                if (makesProgressTowardAny(lp, floor.y + 1.0 - fromPos.y, openSky)) {
                    vantageSet.add(floor)
                }
            }
        }

        // Source 4: If inside a cave with no direct forward sightline yet, add cave-exit / open-sky floors nearby!
        if (vantageSet.isEmpty() && !TikiRouteRepairLogic.expired(deadlineNanos)) {
            for (walkFloor in TikiTerrainProbes.discoverLocalWalkAnchors(level, player, fromPos, goalCenter)) {
                if (!isRecentVantage(walkFloor)) vantageSet.add(walkFloor)
            }
        }

        // Prioritize real forward progress toward `goalCenter`, with open-sky / ridge tie-breakers and pit avoidance.
        val rankedVantages = vantageSet.sortedBy { floor ->
            val v = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
            val newDist = v.distanceTo(goalCenter)
            val progress = startDist - newDist
            val openSky = cachedOpenSky(floor)
            val skyBonus = if (openSky) -8.0 else 0.0
            val pitPenalty = if (floor.y < 122) (122 - floor.y) * 3.0 else 0.0
            val ridgeBonus = -((floor.y - 130).coerceIn(0, 20) * 0.35)
            newDist - progress * 0.85 + skyBonus + pitPenalty + ridgeBonus
        }.take(16)

        if (rankedVantages.isNotEmpty() && !TikiRouteRepairLogic.expired(deadlineNanos)) {
            if (params.canInstant) {
                planOpenAirAotvExploreToVantages(level, player, region, fromPos, rankedVantages, params, deadlineNanos)?.let { return it }
            }

            // Multi-modal ground/AOTV-hop escape ONLY when under a cave/roof (capped <= 6 ms to prevent tick spikes).
            val searchCapMs = TikiRouteRepairLogic.capMs(EXPLORE_MULTI_MODAL_CAP_MS, deadlineNanos)
            if (searchCapMs > 0L) {
                searchMultiModal(
                    level = level,
                    player = player,
                    region = region,
                    terrain = terrain,
                    sharedConfig = sharedConfig,
                    graph = graph,
                    fromPos = fromPos,
                    goalFloors = rankedVantages,
                    tikiCoord = null,
                    goalCenter = goalCenter,
                    params = params.copy(canEther = params.canEther && (player.onGround() || fromPos.y <= 155.0)),
                    totalDist = startDist,
                    budget = SearchBudget(maxMs = searchCapMs),
                    deadlineNanos = deadlineNanos,
                )?.let { return it }
            }
        }
        if (TikiRouteRepairLogic.expired(deadlineNanos)) {
            noteDeadline("planToExplore", startedNanos)
            return null
        }

        // Climb-out fallback before ever giving up to a lobby hop.
        val alreadyOnHighOpenRidge = fromPos.y >= 146.0 && level.canSeeSky(BlockPos.containing(fromPos.x, fromPos.y + 1.8, fromPos.z))
        if (alreadyOnHighOpenRidge) return null
        val climbs = TikiTerrainProbes.discoverClimbOutVantages(
            level,
            player,
            region,
            fromPos,
            goalCenter,
            0.0,
            if (params.canInstant) params.instantReach else 0.0,
        )
        for (climb in climbs) {
            if (isRecentVantage(climb.floor)) continue
            val synId = SYNTHETIC_NODE_BASE - 55
            val node = junctionNode(synId, climb.floor)
            val distMove = fromPos.distanceTo(Vec3(node.x, node.y, node.z))
            val edge = when (climb.kind) {
                TikiTransitGraph.EdgeKind.ETHERWARP -> etherEdge(-55, -1, synId, climb.floor, climb.aim, ETHER_1_COST)
                TikiTransitGraph.EdgeKind.AOTV_HOP -> TikiTransitGraph.Edge(
                    id = -56, fromId = -1, toId = synId, kind = TikiTransitGraph.EdgeKind.AOTV_HOP,
                    costSeconds = AOTV_HOP_COST,
                    targetFloorX = climb.floor.x, targetFloorY = climb.floor.y, targetFloorZ = climb.floor.z,
                    aimX = climb.aim.x, aimY = climb.aim.y, aimZ = climb.aim.z,
                )
                else -> TikiTransitGraph.Edge(-57, -1, synId, TikiTransitGraph.EdgeKind.WALK, max(0.45, distMove / 4.4))
            }
            // The climb is only the first hop of one continuous flight: chain onward toward the unseen goal when possible.
            if (params.canInstant && !TikiRouteRepairLogic.expired(deadlineNanos)) {
                val allCoords = TikiCoords.all().map { intArrayOf(it.x, it.y, it.z) }
                val centre = TikiLivePlannerLogic.computeIslandCenter(allCoords)
                val climbStand = Vec3(node.x, node.y, node.z)
                val tgtX = if (hypot(climbStand.x - centre.x, climbStand.z - centre.z) > 34.0 || climbStand.y < 138.0) centre.x else goalCenter.x
                val tgtZ = if (hypot(climbStand.x - centre.x, climbStand.z - centre.z) > 34.0 || climbStand.y < 138.0) centre.z else goalCenter.z
                val skyY = TikiLodTerrain.recommendedCorridorSkyY(climbStand.x, climbStand.z, tgtX, tgtZ, climbStand.y, max(142.0, centre.y - 10.0), 8.5, 165.0)
                val goalPt = TikiTransitGraph.Point3(tgtX, skyY, tgtZ)
                val chain = TikiPrePlanner.buildExploreChain(
                    level, player, region, climbStand, false, fromPos.y, goalPt, skyY, "explore-climb-chain", params,
                    synId, -58, SYNTHETIC_NODE_BASE - 58, deadlineNanos,
                )
                if (chain != null) {
                    val chainEdge = chain.option.edges.first()
                    val chainNode = chain.syntheticNodes[chainEdge.toId]
                    return LivePlan(
                        TikiLivePlannerLogic.PlanOption(
                            TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                            edge.costSeconds + chain.option.costSeconds,
                            listOf(edge, chainEdge),
                            chain.option.targetPos,
                            "explore-climb+${chain.option.label}",
                            distMove + chain.option.distanceBlocks,
                        ),
                        if (chainNode != null) mapOf(synId to node, chainEdge.toId to chainNode) else mapOf(synId to node),
                    )
                }
            }
            // Last resort only: no chain could follow, so the climb alone still gets the player out of the cave.
            return LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    if (climb.kind == TikiTransitGraph.EdgeKind.ETHERWARP) TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1 else TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND,
                    edge.costSeconds,
                    listOf(edge),
                    TikiTransitGraph.Point3(node.x, node.y, node.z),
                    "explore-climb",
                    distMove,
                ),
                mapOf(synId to node),
            )
        }
        return null
    }

    private fun planOpenAirAotvExploreToVantages(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        rankedVantages: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        deadlineNanos: Long,
    ): LivePlan? {
        if (!params.canInstant) return null
        val openStart = level.canSeeSky(BlockPos.containing(fromPos.x, fromPos.y + 1.8, fromPos.z)) ||
            TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(fromPos.x, fromPos.y + 1.0, fromPos.z))
        if (!openStart) return null
        for (vantage in rankedVantages.take(2)) {
            val baseY = vantage.y + 8.0
            val skyY = TikiLodTerrain.recommendedCorridorSkyY(fromPos.x, fromPos.z, vantage.x + 0.5, vantage.z + 0.5, min(fromPos.y, baseY), baseY, 8.0, 165.0)
            TikiPrePlanner.buildExploreChain(
                level, player, region, fromPos, !player.onGround(), fromPos.y,
                TikiTransitGraph.Point3(vantage.x + 0.5, skyY, vantage.z + 0.5), skyY,
                "explore-aotv", params, -1, -57, SYNTHETIC_NODE_BASE - 57, deadlineNanos,
            )?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------------ Unified Multi-Modal A* Pathfinder

    private data class SearchStep(
        val kind: TikiTransitGraph.EdgeKind,
        val fromFloor: BlockPos,
        val toFloor: BlockPos,
        val costSeconds: Double,
        val aim: Vec3 = Vec3.ZERO,
        val curve: List<TikiTransitGraph.CurveSample> = emptyList(),
    )

    private class SearchNode(
        val floor: BlockPos,
        val g: Double,
        val f: Double,
        val depth: Int,
        val parent: SearchNode?,
        val via: SearchStep?,
    )

    private fun searchMultiModal(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        terrain: Terrain?,
        sharedConfig: AreaKillerConfig?,
        graph: TikiTransitGraph?,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos?,
        goalCenter: Vec3,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        budget: SearchBudget = SearchBudget(),
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        val startFloor = findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        val goalSet = HashSet<Long>(goalFloors.size * 2)
        for (gf in goalFloors) goalSet.add(gf.asLong())
        val searchDeadlineNanos = minOf(deadlineNanos, TikiRouteRepairLogic.deadlineAfterMs(budget.maxMs))

        val open = PriorityQueue<SearchNode>(compareBy { it.f })
        val bestG = HashMap<Long, Double>()
        val closedBuckets = HashSet<Long>()

        val h0 = heuristicSeconds(startFloor, goalCenter)
        val root = SearchNode(startFloor, 0.0, h0, 0, null, null)
        open.add(root)
        bestG[startFloor.asLong()] = 0.0

        var expansions = 0
        var bestGoalNode: SearchNode? = null
        var bestGoalSuffix: LivePlan? = null
        var bestGoalCost = Double.POSITIVE_INFINITY

        while (open.isNotEmpty() && expansions < budget.maxExpansions && !TikiRouteRepairLogic.expired(searchDeadlineNanos)) {
            val cur = open.poll()
            if (cur.g >= bestGoalCost) break
            val curKey = cur.floor.asLong()
            if (cur.g > (bestG[curKey] ?: Double.POSITIVE_INFINITY) + 1.0E-6) continue

            if (curKey in goalSet && cur.depth > 0) {
                bestGoalCost = cur.g
                bestGoalNode = cur
                bestGoalSuffix = null
                break
            }

            val bucket = TikiTerrainProbes.spatialBucket(cur.floor)
            if (cur.depth > 0 && !closedBuckets.add(bucket)) continue
            expansions++

            val curFeet = if (cur.depth == 0) fromPos else Vec3(cur.floor.x + 0.5, cur.floor.y + 1.0, cur.floor.z + 0.5)
            val distToGoal = curFeet.distanceTo(goalCenter)

            // 1. Direct finishes from `cur` to ANY goalFloor (re-ranked front-side relative to `curFeet` so we land facing the Tiki!).
            val orientedGoals = if (tikiCoord != null && cur.depth > 0) {
                goalFloors.sortedBy { gf ->
                    val vis = countVisibleSkulls(level, player, Vec3(gf.x + 0.5, gf.y + 1.0 + player.eyeHeight, gf.z + 0.5), tikiCoord)
                    TikiLivePlannerLogic.scoreTikiLanding(
                        curFeet.x, curFeet.z,
                        tikiCoord.x + 0.5, tikiCoord.z + 0.5,
                        gf.x + 0.5, gf.z + 0.5,
                        gf.y - tikiCoord.y,
                        vis,
                    )
                }
            } else {
                goalFloors
            }
            val prevWasEw = cur.via?.kind == TikiTransitGraph.EdgeKind.ETHERWARP
            if (params.canEther && distToGoal <= params.etherReach + 5.0) {
                TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, curFeet, orientedGoals, params.etherReach)?.let { (gf, aim) ->
                    val aboveBonus = if (curFeet.y >= gf.y + 3.0) -0.25 else 0.0
                    val consecPen = if (prevWasEw) 0.75 else 0.0
                    val stepCost = TikiLivePlannerLogic.etherwarpEffectiveCost(distToGoal, ETHER_1_COST) + 0.08 + consecPen + aboveBonus +
                        etherStyle(curFeet, gf, true, gf.y + 1.0)
                    val ng = cur.g + max(0.25, stepCost)
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalSuffix = null
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, gf, stepCost, aim = aim),
                        )
                    }
                }
            }

            // Direct cave/ledge WALK finish from `cur` to any nearby goalFloor (solves Etherwarp-to-ledge -> Walk-to-Tiki!).
            if (distToGoal <= 16.0 && cur.g + distToGoal / 4.5 < bestGoalCost) {
                val nearestGoals = goalFloors.sortedBy { curFeet.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) }.take(3)
                for (gf in nearestGoals) {
                    val gfPos = Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5)
                    val walkDist = curFeet.distanceTo(gfPos)
                    val walkable = TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, cur.floor, gf) ||
                        (walkDist <= 6.5 && TikiTerrainProbes.hasClearGroundWalkLine(level, player, curFeet, gfPos))
                    if (!walkable) continue
                    val stepCost = max(0.35, walkDist / 4.6)
                    val ng = cur.g + stepCost
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalSuffix = null
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.WALK, cur.floor, gf, stepCost),
                        )
                    }
                    break
                }
            }

            // Direct FALL finish from `cur` onto a goalFloor below.
            for (gf in goalFloors) {
                val drop = cur.floor.y - gf.y
                val flat = hypot((cur.floor.x - gf.x).toDouble(), (cur.floor.z - gf.z).toDouble())
                if (drop in 2..22 && flat <= 3.5 && TikiTerrainProbes.isSafeFallPath(level, player, region, cur.floor, gf)) {
                    val stepCost = 0.25 + sqrt(2.0 * drop / 20.0)
                    val ng = cur.g + stepCost
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalSuffix = null
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.FALL, cur.floor, gf, stepCost),
                        )
                    }
                    break
                }
            }

            // Direct AOTV_HOP finish from `cur` onto a goalFloor.
            if (params.canInstant && distToGoal in 4.5..(params.instantReach + 4.5)) {
                TikiTerrainProbes.findAotvHopOntoSet(level, player, region, curFeet, goalFloors, params.instantReach)?.let { (gf, aim, fall) ->
                    val stepCost = AOTV_HOP_COST + fall * 0.06
                    val ng = cur.g + stepCost
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalSuffix = null
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.AOTV_HOP, cur.floor, gf, stepCost, aim = aim),
                        )
                    }
                }
            }

            // Whole-path AOTV_CHAIN finish from a stepping stone (open-air flight OR overhang escape around caps/pillars).
            if (tikiCoord != null && params.canInstant && cur.depth in 1..2 && distToGoal in 10.0..135.0 &&
                cur.g + 0.8 < bestGoalCost && !TikiRouteRepairLogic.expired(searchDeadlineNanos)
            ) {
                val suffixPlan = if (TikiTerrainProbes.hasOpenSkyAbove(level, cur.floor)) {
                    TikiLiveNavigator.planPhysicsCurvedAotv(
                        level, player, region, terrain, sharedConfig, graph,
                        curFeet, tikiCoord, orientedGoals, params, distToGoal, startAirborne = false, deadlineNanos = searchDeadlineNanos,
                    )
                } else {
                    TikiPrePlanner.planOverhangEscapeAotv(
                        level, player, region, terrain, sharedConfig,
                        curFeet, tikiCoord, orientedGoals, params, distToGoal, startAirborne = false, deadlineNanos = searchDeadlineNanos,
                    )
                }
                suffixPlan?.let { curvePlan ->
                    val ng = cur.g + curvePlan.option.costSeconds
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalNode = cur
                        bestGoalSuffix = curvePlan
                    }
                }
            }

            if (cur.depth >= budget.maxDepth - 1) continue

            // Helper to enqueue a discovered stepping-stone neighbor.
            fun push(step: SearchStep) {
                val key = step.toFloor.asLong()
                val ng = cur.g + step.costSeconds
                if (ng >= bestGoalCost) return
                if (ng < (bestG[key] ?: Double.POSITIVE_INFINITY) - 0.05) {
                    bestG[key] = ng
                    val nf = ng + heuristicSeconds(step.toFloor, goalCenter)
                    open.add(SearchNode(step.toFloor, ng, nf, cur.depth + 1, cur, step))
                }
            }

            // 2b. Directional Etherwarp ray-fan + sorted corridor Tiki-ledge hints (prefers downward/above warps, penalizes chaining EW!).
            var pushedEther = 0
            if (params.canEther && !TikiRouteRepairLogic.expired(searchDeadlineNanos)) {
                val consecEwPen = if (cur.via?.kind == TikiTransitGraph.EdgeKind.ETHERWARP) 0.85 else 0.0
                val sightBlocked = level.clip(
                    ClipContext(curFeet.add(0.0, 1.4, 0.0), goalCenter, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player),
                ).type != HitResult.Type.MISS
                for ((floor, aim) in TikiTerrainProbes.discoverEtherwarpVantages(
                    level, player, region, curFeet, goalCenter, params.etherReach, 7,
                    allowLateralBypass = sightBlocked, deadlineNanos = searchDeadlineNanos,
                )) {
                    val hopDist = curFeet.distanceTo(Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5))
                    val pitPen = if (floor.y < min(curFeet.y, goalCenter.y) - 8.0) 0.45 else 0.0
                    val babyPen = if (hopDist < 16.0 && distToGoal > 30.0) 0.35 else 0.0
                    val aboveBonus = if (curFeet.y >= floor.y + 3.0) -0.25 else 0.0
                    push(
                        SearchStep(
                            TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor,
                            max(0.30, ETHER_1_COST + 0.08 + hopDist * 0.004 + pitPen + babyPen + consecEwPen + aboveBonus) +
                                etherStyle(curFeet, floor, false, goalCenter.y - 0.5),
                            aim = aim,
                        ),
                    )
                    pushedEther++
                }
                // Known Torrhus Tiki ledges sorted by corridor vantage score so closest/direct stones are tested first!
                val sortedTikiStones = if (TikiRouteRepairLogic.expired(searchDeadlineNanos)) {
                    emptyList()
                } else {
                    TikiCoords.all().mapNotNull { tc ->
                        val d1Raw = curFeet.distanceTo(Vec3(tc.x + 0.5, tc.y + 1.0, tc.z + 0.5))
                        val d2Raw = hypot3(goalCenter.x - (tc.x + 0.5), goalCenter.y - (tc.y + 1.0), goalCenter.z - (tc.z + 0.5))
                        if (d1Raw > params.etherReach + 5.5 || d1Raw + d2Raw > distToGoal * 1.40 + 25.0) return@mapNotNull null
                        if (!level.isLoaded(tc)) return@mapNotNull null
                        val floor = TikiTerrainProbes.findStandableNearTiki(level, tc) ?: return@mapNotNull null
                        val fVec = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                        val d1 = curFeet.distanceTo(fVec)
                        val openSky = TikiTerrainProbes.hasOpenSkyAbove(level, floor)
                        val openFlatOrDown = curFeet.y >= floor.y + 3.0 || openSky
                        val cappedReach = TikiLivePlannerLogic.effectiveMaxEtherwarpDist(curFeet.y, floor.y + 1.0, openFlatOrDown, params.etherReach)
                        if (d1 !in 8.0..(cappedReach - 0.5)) return@mapNotNull null
                        val d2 = fVec.distanceTo(goalCenter)
                        if (d1 + d2 > distToGoal * 1.40 + 12.0 || d2 + 4.0 >= distToGoal) return@mapNotNull null
                        val score = TikiLivePlannerLogic.scoreVantageStep(
                            curFeet.x, curFeet.y, curFeet.z,
                            fVec.x, fVec.y, fVec.z,
                            goalCenter.x, goalCenter.y, goalCenter.z,
                            openSky,
                            cappedReach,
                        )
                        (floor to d1) to score
                    }.sortedBy { it.second }
                }
                var tikiSteppingStones = 0
                for ((pair, _) in sortedTikiStones) {
                    if (tikiSteppingStones >= 6 || TikiRouteRepairLogic.expired(searchDeadlineNanos)) break
                    val (floor, d1) = pair
                    val aim = findVisibleEtherAimOnBlock(level, player, region, curFeet, floor, params.etherReach) ?: continue
                    val babyPen = if (d1 < 16.0 && distToGoal > 30.0) 0.35 else 0.0
                    val aboveBonus = if (curFeet.y >= floor.y + 3.0) -0.25 else 0.0
                    push(
                        SearchStep(
                            TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor,
                            max(0.30, ETHER_1_COST + 0.06 + d1 * 0.004 + babyPen + consecEwPen + aboveBonus) +
                                etherStyle(curFeet, floor, false, goalCenter.y - 0.5),
                            aim = aim,
                        ),
                    )
                    tikiSteppingStones++
                    pushedEther++
                }
            }

            // 2a. Local WALK steps (cave exits / stepping past a rock lip or tree trunk so Etherwarp opens up!).
            // Skip expensive root walk PathSearch when far away in open canyon and forward Etherwarp options already exist.
            if (!TikiRouteRepairLogic.expired(searchDeadlineNanos) &&
                cur.depth <= 1 && (cur.depth > 0 || distToGoal <= 24.0 || pushedEther < 2)
            ) {
                for (walkTarget in TikiTerrainProbes.discoverLocalWalkAnchors(level, player, curFeet, goalCenter)) {
                    if (TikiRouteRepairLogic.expired(searchDeadlineNanos)) break
                    if (walkTarget == cur.floor) continue
                    val d = curFeet.distanceTo(Vec3(walkTarget.x + 0.5, walkTarget.y + 1.0, walkTarget.z + 0.5))
                    if (TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, cur.floor, walkTarget)) {
                        push(SearchStep(TikiTransitGraph.EdgeKind.WALK, cur.floor, walkTarget, max(0.45, d / 4.4)))
                    }
                }
            }

            // 2c. Upward/lateral AOTV_HOP onto ledges/roofs (climbs overhangs where Etherwarp cannot see top faces!).
            if (!TikiRouteRepairLogic.expired(searchDeadlineNanos) && params.canInstant && cur.depth <= 1) {
                val consecAotvPen = if (cur.via?.kind == TikiTransitGraph.EdgeKind.AOTV_HOP) 1.35 else 0.0
                for ((floor, aim, fall) in TikiTerrainProbes.discoverAotvGroundHops(level, player, region, curFeet, goalCenter, params.instantReach, 3)) {
                    push(SearchStep(TikiTransitGraph.EdgeKind.AOTV_HOP, cur.floor, floor, AOTV_HOP_COST + 0.22 + consecAotvPen + fall * 0.06, aim = aim))
                }
            }

            // 2d. Controlled cliff FALL steps when above the goal.
            if (!TikiRouteRepairLogic.expired(searchDeadlineNanos) && cur.floor.y > goalCenter.y + 3.0) {
                for (dropFloor in TikiTerrainProbes.discoverSafeDrops(level, player, region, cur.floor, goalCenter)) {
                    val drop = cur.floor.y - dropFloor.y
                    push(SearchStep(TikiTransitGraph.EdgeKind.FALL, cur.floor, dropFloor, 0.30 + sqrt(2.0 * drop / 20.0)))
                }
            }

            // 2e. Live-verified recorded graph hints (grounded graph nodes visible by Etherwarp from `cur`).
            if (!TikiRouteRepairLogic.expired(searchDeadlineNanos) && graph != null && params.canEther && cur.depth <= 1) {
                var hints = 0
                for (n in graph.nodes()) {
                    if (hints >= 3 || TikiRouteRepairLogic.expired(searchDeadlineNanos)) break
                    val nPos = Vec3(n.x, n.y, n.z)
                    val dFromCur = curFeet.distanceTo(nPos)
                    if (dFromCur !in 8.0..(params.etherReach - 1.5)) continue
                    if (nPos.distanceTo(goalCenter) + 6.0 >= distToGoal) continue
                    val floor = findSolidFloorAt(level, BlockPos.containing(n.x, n.y, n.z)) ?: continue
                    if (abs(n.y - (floor.y + 1.0)) > 2.0) continue
                    val aim = findVisibleEtherAimOnBlock(level, player, region, curFeet, floor, params.etherReach) ?: continue
                    push(
                        SearchStep(
                            TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor,
                            ETHER_1_COST + 0.10 + etherStyle(curFeet, floor, false, goalCenter.y - 0.5), aim = aim,
                        ),
                    )
                    hints++
                }
            }
        }

        val winner = bestGoalNode ?: return null
        val steps = ArrayList<SearchStep>()
        var cursor: SearchNode? = winner
        while (cursor?.via != null) {
            steps.add(cursor.via)
            cursor = cursor.parent
        }
        steps.reverse()
        if (steps.isEmpty() && bestGoalSuffix == null) return null

        val edges = ArrayList<TikiTransitGraph.Edge>(steps.size + (bestGoalSuffix?.option?.edges?.size ?: 0))
        val synNodes = HashMap<Int, TikiTransitGraph.Node>(steps.size + 4)
        var prevNodeId = -1
        for (i in steps.indices) {
            val s = steps[i]
            val isLast = i == steps.lastIndex && bestGoalSuffix == null
            val toId = SYNTHETIC_NODE_BASE - 100 - i
            val toNode = if (isLast && tikiCoord != null) tikiNode(toId, s.toFloor, tikiCoord) else junctionNode(toId, s.toFloor)
            synNodes[toId] = toNode
            val edgeId = -200 - i
            val edge = when (s.kind) {
                TikiTransitGraph.EdgeKind.ETHERWARP -> etherEdge(edgeId, prevNodeId, toId, s.toFloor, s.aim, s.costSeconds)
                TikiTransitGraph.EdgeKind.AOTV_HOP -> TikiTransitGraph.Edge(
                    id = edgeId, fromId = prevNodeId, toId = toId, kind = TikiTransitGraph.EdgeKind.AOTV_HOP,
                    costSeconds = s.costSeconds,
                    targetFloorX = s.toFloor.x, targetFloorY = s.toFloor.y, targetFloorZ = s.toFloor.z,
                    aimX = s.aim.x, aimY = s.aim.y, aimZ = s.aim.z,
                )
                TikiTransitGraph.EdgeKind.FALL -> TikiTransitGraph.Edge(
                    id = edgeId, fromId = prevNodeId, toId = toId, kind = TikiTransitGraph.EdgeKind.FALL,
                    costSeconds = s.costSeconds,
                    targetFloorX = s.toFloor.x, targetFloorY = s.toFloor.y, targetFloorZ = s.toFloor.z,
                )
                TikiTransitGraph.EdgeKind.WALK -> TikiTransitGraph.Edge(
                    id = edgeId, fromId = prevNodeId, toId = toId, kind = TikiTransitGraph.EdgeKind.WALK,
                    costSeconds = s.costSeconds,
                )
                TikiTransitGraph.EdgeKind.AOTV_CHAIN -> TikiTransitGraph.Edge(
                    id = edgeId, fromId = prevNodeId, toId = toId, kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                    costSeconds = s.costSeconds, curve = s.curve, corridorRadius = 3.0,
                )
            }
            edges.add(edge)
            prevNodeId = toId
        }
        bestGoalSuffix?.let { suffix ->
            synNodes.putAll(suffix.syntheticNodes)
            for ((idx, se) in suffix.option.edges.withIndex()) {
                val fixedEdge = if (idx == 0) se.copy(fromId = prevNodeId) else se
                edges.add(fixedEdge)
                prevNodeId = fixedEdge.toId
            }
        }

        val kindTag = edges.joinToString("+") {
            when (it.kind) {
                TikiTransitGraph.EdgeKind.ETHERWARP -> "ew"
                TikiTransitGraph.EdgeKind.WALK -> "walk"
                TikiTransitGraph.EdgeKind.AOTV_HOP -> "aotv"
                TikiTransitGraph.EdgeKind.FALL -> "fall"
                TikiTransitGraph.EdgeKind.AOTV_CHAIN -> "curve"
            }
        }
        val finalNode = synNodes[prevNodeId] ?: return null
        val mode = when {
            edges.size == 1 && edges[0].kind == TikiTransitGraph.EdgeKind.ETHERWARP -> TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1
            edges.size == 2 && edges.all { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP } -> TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2
            else -> TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND
        }
        return LivePlan(
            TikiLivePlannerLogic.PlanOption(
                mode = mode,
                costSeconds = bestGoalCost,
                edges = edges,
                targetPos = TikiTransitGraph.Point3(finalNode.x, finalNode.y, finalNode.z),
                label = "plan($kindTag)",
                distanceBlocks = totalDist,
            ),
            synNodes,
        )
    }

    // ------------------------------------------------------------------ Tier 1.5: Dedicated 2-hop Etherwarp solver

    private fun planTwoHopEtherwarp(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos,
        goalCenter: Vec3,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        val stones = TikiTerrainProbes.discoverCorridorEtherStones(
            level, player, region, graph, fromPos, goalCenter, params.etherReach, 16, deadlineNanos,
        )
        if (stones.isEmpty() || TikiRouteRepairLogic.expired(deadlineNanos)) return null

        val deadline = Util.getMillis() + TikiRouteRepairLogic.capMs(12L, deadlineNanos)
        val tx = tikiCoord.x + 0.5
        val tz = tikiCoord.z + 0.5
        val candidates = ArrayList<Pair<Double, LivePlan>>(6)

        for ((midFloor, midAim) in stones) {
            if (TikiRouteRepairLogic.expired(deadlineNanos) || Util.getMillis() >= deadline) break
            val midFeet = Vec3(midFloor.x + 0.5, midFloor.y + 1.0, midFloor.z + 0.5)
            val d1 = fromPos.distanceTo(midFeet)
            val d2Est = midFeet.distanceTo(goalCenter)
            if (d2Est > params.etherReach + 3.0) continue

            // All `goalFloors` already passed `collectTikiFloorCandidates` with visible skulls; sort by cheap front-side score!
            val orientedGoals = goalFloors.sortedBy { gf ->
                TikiLivePlannerLogic.scoreTikiLanding(
                    midFeet.x, midFeet.z,
                    tx, tz,
                    gf.x + 0.5, gf.z + 0.5,
                    gf.y - tikiCoord.y,
                    3,
                )
            }.take(8)
            val second = TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, midFeet, orientedGoals, params.etherReach)
                ?: continue
            val (endFloor, endAim) = second
            val endFeet = Vec3(endFloor.x + 0.5, endFloor.y + 1.0, endFloor.z + 0.5)
            val d2 = midFeet.distanceTo(endFeet)
            val cost1 = TikiLivePlannerLogic.etherwarpEffectiveCost(d1, ETHER_1_COST) + etherStyle(fromPos, midFloor, false, endFeet.y)
            val cost2 = TikiLivePlannerLogic.etherwarpEffectiveCost(d2, ETHER_1_COST) + etherStyle(midFeet, endFloor, true, endFeet.y)
            val detourPenalty = ((d1 + d2) - totalDist).coerceAtLeast(0.0) * 0.012
            val totalCost = cost1 + cost2 + 0.06 + detourPenalty

            val midId = SYNTHETIC_NODE_BASE - 20
            val endId = SYNTHETIC_NODE_BASE - 21
            val midNode = junctionNode(midId, midFloor)
            val endNode = tikiNode(endId, endFloor, tikiCoord)
            val e1 = etherEdge(-20, -1, midId, midFloor, midAim, cost1)
            val e2 = etherEdge(-21, midId, endId, endFloor, endAim, cost2)
            candidates.add(
                totalCost to LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        mode = TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2,
                        costSeconds = totalCost,
                        edges = listOf(e1, e2),
                        targetPos = TikiTransitGraph.Point3(endNode.x, endNode.y, endNode.z),
                        label = "plan(ew+ew)",
                        distanceBlocks = totalDist,
                    ),
                    mapOf(midId to midNode, endId to endNode),
                ),
            )
        }
        if (candidates.isEmpty()) return null
        return candidates.minBy { it.first }.second
    }

    // ------------------------------------------------------------------ Tier 4: Strict recorded corridor (exact Tiki match ONLY)

    /** Why [validateRecordedRoute] last said no (client thread only; read right after a null result). */
    private var lastRecordedReject = ""
    private const val OUT_OF_TIME = "out_of_time"

    private fun rejectRecorded(reason: String): LivePlan? {
        lastRecordedReject = reason
        return null
    }

    /**
     * Live checks for a recorded [route] that starts at graph node [entry]: reachable entry from [fromPos], no
     * blind landing mid-air, no non-standable Etherwarp floor, and skull sight at the end. [maxEdges] null = no cap.
     * Shared by the strict corridor tier and saved per-pair trained routes.
     */
    private fun validateRecordedRoute(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph,
        fromPos: Vec3,
        entry: TikiTransitGraph.Node,
        route: TikiTransitGraph.RouteResult,
        destNode: TikiTransitGraph.Node,
        tikiCoord: BlockPos,
        goalFloors: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        maxEdges: Int?,
        labelPrefix: String,
        key: String = labelPrefix,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        val now = Util.getMillis()
        val spawnOrigin = entry.kind == TikiTransitGraph.NodeKind.SPAWN

        // Entry: how the player gets onto a recorded node (stand there, Etherwarp, or a short walk), or null.
        var entryFloorMissing = false
        fun entryTo(node: TikiTransitGraph.Node): Pair<List<TikiTransitGraph.Edge>, Double>? {
            val d = node.distanceTo(fromPos.x, fromPos.y, fromPos.z)
            if (d <= 2.4) return emptyList<TikiTransitGraph.Edge>() to 0.0
            val floor = findSolidFloorAt(level, BlockPos.containing(node.x, node.y, node.z))
            if (floor == null) {
                entryFloorMissing = true
                return null
            }
            if (params.canEther && d in 4.0..params.etherReach) {
                val aim = findVisibleEtherAimOnBlock(level, player, region, fromPos, floor, params.etherReach)
                if (aim != null) return listOf(etherEdge(-15, -1, node.id, floor, aim, ETHER_1_COST)) to ETHER_1_COST
            }
            if (d <= 12.0 && abs(node.y - fromPos.y) <= 2.2 && abs(node.y - (floor.y + 1.0)) <= 1.6) {
                val cost = max(0.4, d / 4.5)
                return listOf(TikiTransitGraph.Edge(-16, -1, node.id, TikiTransitGraph.EdgeKind.WALK, cost)) to cost
            }
            return null
        }

        // Join the recorded route at the first node within reach, dropping the leading edges (spawn never rejects here).
        fun nodeAt(k: Int): TikiTransitGraph.Node? = if (k == 0) entry else graph.node(route.edges[k - 1].toId)
        var entryPair = entryTo(entry)
        var dropped = 0
        if (entryPair == null && spawnOrigin) {
            entryPair = emptyList<TikiTransitGraph.Edge>() to 0.0
        } else if (entryPair == null) {
            val k = TikiRouteRepairLogic.joinRouteAtNode(route.edges.size + 1) { idx ->
                idx > 0 && nodeAt(idx)?.let { entryTo(it) } != null
            }
            if (k == null) return rejectRecorded(if (entryFloorMissing) "entry_floor_missing" else "entry_unreachable")
            entryPair = entryTo(nodeAt(k)!!)
            dropped = k
        }
        val entryEdges = entryPair!!.first
        val entryCost = entryPair.second
        if (dropped > 0 && TikiPairRoutes.shouldLog("join|$key", now)) {
            TikiMacro.diagnostics("trained_pair joined key=$key dropped=$dropped")
        }
        var edgesIn: List<TikiTransitGraph.Edge> = route.edges.drop(dropped)
        if (edgesIn.isEmpty() && entryEdges.isEmpty()) return rejectRecorded("route_empty")

        if (maxEdges != null && entryEdges.size + edgesIn.size > maxEdges) return rejectRecorded("too_many_edges")
        val allRecordedEdges = entryEdges + edgesIn
        val actualPathLen = TikiPairRoutesLogic.routePathLength(
            graph, if (entryEdges.isEmpty()) nodeAt(dropped) else null, allRecordedEdges, fromPos.x, fromPos.y, fromPos.z,
        )
        if (TikiPairRoutesLogic.isRecordedRouteDetour(totalDist, actualPathLen, allRecordedEdges.size)) {
            return rejectRecorded("detour")
        }
        val directRecorded = TikiPairRoutesLogic.isRecordedRouteDirect(totalDist, actualPathLen)

        // A chain that ends before a walk (or the route end) must end on ground; a floor 2.2..4 blocks off is re-grounded.
        val synNodes = HashMap<Int, TikiTransitGraph.Node>(2)
        val grounded = ArrayList<TikiTransitGraph.Edge>(edgesIn.size)
        for ((i, e) in edgesIn.withIndex()) {
            if (e.kind != TikiTransitGraph.EdgeKind.AOTV_CHAIN) {
                grounded.add(e)
                continue
            }
            val endNode = graph.node(e.toId) ?: return rejectRecorded("chain_lands_mid_air")
            val nextKind = edgesIn.getOrNull(i + 1)?.kind
            if (nextKind != TikiTransitGraph.EdgeKind.WALK && nextKind != null) {
                grounded.add(e)
                continue
            }
            val gf = findSolidFloorAt(level, BlockPos.containing(endNode.x, endNode.y, endNode.z))
            val off = if (gf == null) Double.MAX_VALUE else abs(endNode.y - (gf.y + 1.0))
            if (gf != null && off <= 2.2) {
                grounded.add(e)
            } else if (gf != null && off <= 4.0) {
                val synId = SYNTHETIC_NODE_BASE - 400 - i
                synNodes[synId] = junctionNode(synId, gf)
                grounded.add(e.copy(toId = synId))
            } else {
                return rejectRecorded("chain_lands_mid_air")
            }
        }
        edgesIn = grounded

        // Reject any recorded Etherwarp edge whose loaded target floor is non-standable (e.g. tree leaves).
        val hasForbiddenFloor = edgesIn.any { e ->
            if (e.kind != TikiTransitGraph.EdgeKind.ETHERWARP) return@any false
            val floor = BlockPos(e.targetFloorX, e.targetFloorY, e.targetFloorZ)
            level.isLoaded(floor) && !isStandableFloor(level, floor)
        }
        if (hasForbiddenFloor) return rejectRecorded("etherwarp_floor_blocked")

        // Recordings are guidance: re-trace every hop with player-width margin on current terrain and bend blocked hops.
        // When joining mid-corridor (dropped > 0) with empty entryEdges, trace hop 0 from live fromPos and never blind-trust.
        if (params.canInstant && edgesIn.any { it.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN }) {
            // Tracing every hop is the costly part; without time left the next slice starts with this route.
            if (TikiRouteRepairLogic.expired(deadlineNanos)) return rejectRecorded(OUT_OF_TIME)
            val repaired = TikiRouteRepair.repairEdges(
                level, player, region, graph, if (entryEdges.isEmpty()) fromPos else null, edgesIn, params.instantReach,
                allowTrustFirstHop = dropped == 0,
            )
            if (repaired.failedHop >= 0) {
                if (TikiPairRoutes.shouldLog("blocked|$key", now)) {
                    TikiMacro.diagnostics("trained_pair hop_blocked key=$key ${repaired.failNote}")
                }
                return rejectRecorded("hop_blocked")
            }
            if (repaired.repairs.isNotEmpty() && TikiPairRoutes.shouldLog("repair|$key", now)) {
                TikiMacro.diagnostics("trained_pair repaired key=$key ${repaired.repairs.take(4).joinToString(" | ")} count=${repaired.repairs.size}")
            }
            edgesIn = repaired.edges
        }

        // Skull sight at the end is only a warning: the final walk-in settle covers the last metres.
        val destFloor = findSolidFloorAt(level, BlockPos.containing(destNode.x, destNode.y, destNode.z))
        if (destFloor != null && goalFloors.none { it == destFloor } &&
            countVisibleSkulls(level, player, Vec3(destNode.x, destNode.y + player.eyeHeight, destNode.z), tikiCoord) == 0 &&
            TikiPairRoutes.shouldLog("warn|$key", now)
        ) {
            TikiMacro.diagnostics("trained_pair warn no_skull_sight key=$key")
        }

        return LivePlan(
            TikiLivePlannerLogic.PlanOption(
                TikiLivePlannerLogic.PlanMode.GUIDELINE_CORRIDOR,
                // Real travel time: route.totalCost carries Dijkstra's pass-through-Tiki penalty, which must not rank plans.
                entryCost + edgesIn.sumOf { it.costSeconds },
                entryEdges + edgesIn,
                TikiTransitGraph.Point3(destNode.x, destNode.y, destNode.z),
                "$labelPrefix(${entryEdges.size + edgesIn.size})",
                totalDist,
                isDirectRecorded = directRecorded,
            ),
            synNodes,
        )
    }

    /**
     * Tier 0.5: the saved per-pair trained route (origin Tiki or spawn -> this Tiki) as a guide. It is validated live
     * with the same checks as the corridor tier; any rejection is remembered for 20 s and the live planner takes over.
     */
    private fun planTrainedPair(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        goalFloors: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        deadlineNanos: Long,
    ): LivePlan? {
        val destNode = graph.nodeForTiki(tikiCoord.x, tikiCoord.y, tikiCoord.z) ?: return null
        if (!TikiLivePlannerLogic.isArrivalNearTiki(destNode.x, destNode.y, destNode.z, tikiCoord.x, tikiCoord.y, tikiCoord.z)) return null
        val origin = TikiPairRoutesLogic.pickOriginNode(graph, fromPos.x, fromPos.y, fromPos.z) { n ->
            !TikiTargetRules.isSkippedTikiCoord(n.tikiX, n.tikiY, n.tikiZ)
        } ?: return null
        if (origin.id == destNode.id) return null
        val key = TikiPairRoutesLogic.keyFor(origin, intArrayOf(tikiCoord.x, tikiCoord.y, tikiCoord.z))
        val now = Util.getMillis()
        val routeName = graph.name
        if (TikiPairRoutes.isRejected(routeName, key, now)) return null
        val route = TikiPairRoutes.lookup(routeName, graph, key, origin.id, destNode.id)
        if (route == null) {
            // Remembered, so the graph is not searched for it again on every plan.
            TikiPairRoutes.reject(routeName, key, now)
            return null
        }
        val plan = validateRecordedRoute(
            level, player, region, graph, fromPos, origin, route, destNode, tikiCoord, goalFloors, params,
            totalDist, null, "trained_pair", key, deadlineNanos,
        )
        if (plan == null) {
            if (lastRecordedReject == OUT_OF_TIME) return null
            TikiPairRoutes.reject(routeName, key, now, lastRecordedReject)
            TikiMacro.diagnostics("trained_pair_rejected key=$key reason=$lastRecordedReject retryInMs=${TikiPairRoutesLogic.rejectMs(lastRecordedReject)}")
            return null
        }
        if (TikiPairRoutes.shouldLog("ok|$key", now)) {
            TikiMacro.diagnostics("trained_pair key=$key edges=${plan.option.edges.size} cost=${"%.2f".format(java.util.Locale.ROOT, plan.option.costSeconds)}s")
        }
        return plan
    }

    private fun planStrictRecordedCorridor(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        goalFloors: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? {
        // NEVER route to an unrelated node 48 blocks away: must match this EXACT Tiki coordinate!
        val destNode = graph.nodeForTiki(tikiCoord.x, tikiCoord.y, tikiCoord.z) ?: return null
        if (!TikiLivePlannerLogic.isArrivalNearTiki(destNode.x, destNode.y, destNode.z, tikiCoord.x, tikiCoord.y, tikiCoord.z)) {
            return null
        }

        val maxCorridorEdges = if (totalDist > 110.0) 5 else 4
        val entries = graph.nodes()
            .filter { it.distanceTo(fromPos.x, fromPos.y, fromPos.z) <= max(28.0, params.etherReach) }
            .sortedBy { it.distanceTo(fromPos.x, fromPos.y, fromPos.z) }
            .take(6)

        var best: LivePlan? = null
        var bestTotalCost = Double.POSITIVE_INFINITY

        for (entry in entries) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            if (totalDist <= 28.0 && entry.distanceTo(tikiCoord.x + 0.5, tikiCoord.y + 1.5, tikiCoord.z + 0.5) > totalDist + 3.0) {
                continue
            }
            val route = graph.shortestPath(entry.id, destNode.id) ?: continue
            if (TikiPairRoutesLogic.unusableReason(graph, route.edges, entry.id, destNode.id) != null) continue
            val plan = validateRecordedRoute(
                level, player, region, graph, fromPos, entry, route, destNode, tikiCoord, goalFloors, params,
                totalDist, maxCorridorEdges, "corridor", deadlineNanos = deadlineNanos,
            ) ?: continue
            val total = plan.option.costSeconds
            if (total < bestTotalCost) {
                bestTotalCost = total
                best = plan
            }
        }
        return best
    }

    // ------------------------------------------------------------------ Direct single-step helpers

    /** Plans a short local walk-in settle onto the nearest walkable LOS-verified floor beside [tikiCoord]. */
    fun planLocalWalkIn(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        tikiCoord: BlockPos,
        sharedConfig: AreaKillerConfig? = null,
    ): LivePlan? {
        val fromPos = player.position()
        val startFloor = findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        val goalFloors = collectTikiFloorCandidates(level, player, tikiCoord, fromPos)
        if (goalFloors.isEmpty()) return null
        val terrain = sharedConfig?.let { Terrain(level, player, it, region) }
        val sortedFloors = goalFloors
            .sortedBy { gf ->
                val tp = Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5)
                val clearBonus = if (TikiTerrainProbes.hasClearGroundWalkLine(level, player, fromPos, tp)) -100.0 else 0.0
                clearBonus + fromPos.distanceTo(tp)
            }
            .take(6)
        for (targetFloor in sortedFloors) {
            val targetPos = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
            val walkDist = fromPos.distanceTo(targetPos)
            if (walkDist <= 1.15 || walkDist > 14.0) continue
            val walkable = TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, startFloor, targetFloor) ||
                (walkDist <= 6.0 && abs(startFloor.y - targetFloor.y) <= 2 && TikiTerrainProbes.hasWalkableStepBetween(level, player, fromPos, targetPos))
            if (!walkable) continue
            val cost = max(0.30, walkDist / 5.2)
            val synId = SYNTHETIC_NODE_BASE - 95
            val node = tikiNode(synId, targetFloor, tikiCoord)
            val edge = TikiTransitGraph.Edge(-95, -1, synId, TikiTransitGraph.EdgeKind.WALK, cost)
            return LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL,
                    cost,
                    listOf(edge),
                    TikiTransitGraph.Point3(node.x, node.y, node.z),
                    "walk-in",
                    walkDist,
                ),
                mapOf(synId to node),
            )
        }
        return null
    }

    private fun findVerifiedWalkToGoal(
        level: ClientLevel,
        player: LocalPlayer,
        terrain: Terrain?,
        sharedConfig: AreaKillerConfig?,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos,
        dist: Double,
    ): LivePlan? {
        val startFloor = findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        val candidates = goalFloors
            .sortedBy { fromPos.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) }
            .take(4)
        for (targetFloor in candidates) {
            if (targetFloor == startFloor) continue
            val targetPos = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
            val walkDist = fromPos.distanceTo(targetPos)
            if (walkDist <= 0.55) continue
            val walkable = TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, startFloor, targetFloor) ||
                (walkDist <= 10.0 && abs(startFloor.y - targetFloor.y) <= 2 && TikiTerrainProbes.hasClearGroundWalkLine(level, player, fromPos, targetPos)) ||
                (walkDist <= 7.0 && abs(startFloor.y - targetFloor.y) <= 1 && TikiTerrainProbes.hasWalkableStepBetween(level, player, fromPos, targetPos))
            if (!walkable) continue
            val cost = max(0.30, walkDist / 5.2)
            val synId = SYNTHETIC_NODE_BASE - 9
            val node = tikiNode(synId, targetFloor, tikiCoord)
            val edge = TikiTransitGraph.Edge(-19, -1, synId, TikiTransitGraph.EdgeKind.WALK, cost)
            val mode = if (walkDist <= 11.5) TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL else TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND
            return LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    mode,
                    cost,
                    listOf(edge),
                    TikiTransitGraph.Point3(node.x, node.y, node.z),
                    "walk",
                    dist,
                ),
                mapOf(synId to node),
            )
        }
        return null
    }

    private fun findDirectFallToGoal(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos,
        dist: Double,
    ): LivePlan? {
        val startFloor = findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        for (gf in goalFloors) {
            val drop = startFloor.y - gf.y
            val flat = hypot((startFloor.x - gf.x).toDouble(), (startFloor.z - gf.z).toDouble())
            if (drop in 2..24 && flat <= 9.5 && TikiTerrainProbes.isSafeFallPath(level, player, region, startFloor, gf)) {
                if (flat > 3.5) {
                    val lipPos = Vec3(gf.x + 0.5, fromPos.y, gf.z + 0.5)
                    val clearLip = TikiTerrainProbes.hasWalkableStepBetween(level, player, fromPos, lipPos) ||
                        TikiTerrainProbes.hasWalkableStepBetween(level, player, fromPos.add(0.0, 1.0, 0.0), lipPos.add(0.0, 1.0, 0.0))
                    if (!clearLip) continue
                }
                val cost = 0.25 + flat * 0.14 + sqrt(2.0 * drop / 20.0)
                val synId = SYNTHETIC_NODE_BASE - 11
                val node = tikiNode(synId, gf, tikiCoord)
                val edge = TikiTransitGraph.Edge(
                    -21, -1, synId, TikiTransitGraph.EdgeKind.FALL, cost,
                    targetFloorX = gf.x, targetFloorY = gf.y, targetFloorZ = gf.z,
                )
                return LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL,
                        cost,
                        listOf(edge),
                        TikiTransitGraph.Point3(node.x, node.y, node.z),
                        "fall(${drop}m)",
                        dist,
                    ),
                    mapOf(synId to node),
                )
            }
        }
        return null
    }

    private fun findDirectAotvHopToGoal(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        goalFloors: List<BlockPos>,
        tikiCoord: BlockPos,
        instantReach: Double,
        dist: Double,
    ): LivePlan? {
        val (gf, aim, fall) = TikiTerrainProbes.findAotvHopOntoSet(level, player, region, fromPos, goalFloors, instantReach) ?: return null
        val shortHopPenalty = if (dist < instantReach - 2.0) 0.55 else 0.0
        val cost = AOTV_HOP_COST + fall * 0.06 + shortHopPenalty
        val synId = SYNTHETIC_NODE_BASE - 12
        val node = tikiNode(synId, gf, tikiCoord)
        val edge = TikiTransitGraph.Edge(
            -22, -1, synId, TikiTransitGraph.EdgeKind.AOTV_HOP, cost,
            targetFloorX = gf.x, targetFloorY = gf.y, targetFloorZ = gf.z,
            aimX = aim.x, aimY = aim.y, aimZ = aim.z,
        )
        return LivePlan(
            TikiLivePlannerLogic.PlanOption(
                TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL,
                cost,
                listOf(edge),
                TikiTransitGraph.Point3(node.x, node.y, node.z),
                "aotv-hop",
                dist,
            ),
            mapOf(synId to node),
        )
    }

    // ------------------------------------------------------------------ Delegated terrain & Etherwarp probes

    fun findEtherwarpLandingForTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        etherReach: Double,
    ): Pair<BlockPos, Vec3>? =
        TikiTerrainProbes.findEtherwarpLandingForTiki(level, player, region, fromPos, tikiCoord, etherReach)

    fun findAirSafeEtherwarpLandingForTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        initVy: Double,
        candidates: List<BlockPos>,
        etherReach: Double,
        holdTicks: Int = 5,
    ): Pair<BlockPos, Vec3>? =
        TikiTerrainProbes.findAirSafeEtherwarpLandingForTiki(level, player, region, fromFeet, initVy, candidates, etherReach, holdTicks)

    fun findAirSafeEtherAimOnBlock(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        initVy: Double,
        floor: BlockPos,
        etherReach: Double,
        holdTicks: Int = 5,
    ): Vec3? =
        TikiTerrainProbes.findAirSafeEtherAimOnBlock(level, player, region, fromFeet, initVy, floor, etherReach, holdTicks)

    fun findVisibleEtherAimOnBlock(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        floor: BlockPos,
        etherReach: Double,
    ): Vec3? =
        TikiTerrainProbes.findVisibleEtherAimOnBlock(level, player, region, fromPos, floor, etherReach)

    @JvmOverloads
    fun collectTikiFloorCandidates(
        level: ClientLevel,
        player: LocalPlayer,
        tikiCoord: BlockPos,
        approachFrom: Vec3 = player.position(),
        requireSneakLos: Boolean = false,
    ): List<BlockPos> = TikiTerrainProbes.collectTikiFloorCandidates(level, player, tikiCoord, approachFrom, requireSneakLos)

    fun findSolidFloorAt(level: ClientLevel, around: BlockPos): BlockPos? =
        TikiTerrainProbes.findSolidFloorAt(level, around)

    fun findClearGroundBelow(level: ClientLevel, feet: Vec3, maxDrop: Int): BlockPos? =
        TikiTerrainProbes.findClearGroundBelow(level, feet, maxDrop)

    fun planApproachUnloadedWithLod(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        remoteTiki: BlockPos,
        params: TikiCurveRunner.TravelParams,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): LivePlan? = TikiPrePlanner.planApproachUnloadedWithLod(level, player, region, remoteTiki, params, deadlineNanos)

    fun isStandableFloor(level: ClientLevel, floor: BlockPos): Boolean =
        TikiTerrainProbes.isStandableFloor(level, floor)

    private fun cameraTurnDegreesTo(player: LocalPlayer, target: Vec3): Double {
        val angles = SmoothRotation.lookAt(player.eyePosition, target)
        val dYaw = abs(Mth.wrapDegrees(angles.yaw - player.yRot)).toDouble()
        val dPitch = abs(angles.pitch - player.xRot).toDouble()
        return hypot(dYaw, dPitch)
    }

    private fun heuristicSeconds(floor: BlockPos, goalCenter: Vec3): Double =
        Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5).distanceTo(goalCenter) / 48.0

    private fun hypot3(dx: Double, dy: Double, dz: Double): Double = sqrt(dx * dx + dy * dy + dz * dz)

    internal fun tikiNode(id: Int, floor: BlockPos, tikiCoord: BlockPos) = TikiTransitGraph.Node(
        id, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
        TikiTransitGraph.NodeKind.TIKI_SPOT, tikiCoord.x, tikiCoord.y, tikiCoord.z, true,
    )

    internal fun junctionNode(id: Int, floor: BlockPos) = TikiTransitGraph.Node(
        id, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
        TikiTransitGraph.NodeKind.JUNCTION,
    )

    internal fun etherEdge(id: Int, fromId: Int, toId: Int, floor: BlockPos, aim: Vec3, cost: Double) =
        TikiTransitGraph.Edge(
            id = id,
            fromId = fromId,
            toId = toId,
            kind = TikiTransitGraph.EdgeKind.ETHERWARP,
            costSeconds = cost,
            targetFloorX = floor.x,
            targetFloorY = floor.y,
            targetFloorZ = floor.z,
            aimX = aim.x,
            aimY = aim.y,
            aimZ = aim.z,
        )
}
