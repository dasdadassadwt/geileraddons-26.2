package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.InstantTransmission
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Pure geometry, canopy-clearance, void-safety, and steering rules for [TikiLiveNavigator], free of Minecraft types. */
object TikiLiveNavigatorLogic {
    /** `(yawOffsetDeg, pitchOffsetDeg)` steering offsets tried when a live ridge AOTV hop clips foliage or a cliff. */
    val STEER_OFFSETS: List<Pair<Float, Float>> = listOf(
        0f to 0f,
        18f to 0f,
        -18f to 0f,
        0f to -12f,
        35f to 0f,
        -35f to 0f,
        18f to -12f,
        -18f to -12f,
        50f to -10f,
        -50f to -10f,
    )

    /**
     * Player-width canopy & foliage clearance along an Instant Transmission hop from `(lx, ly, lz)` along unit vector
     * `(ux, uy, uz)` for [dist] blocks: samples center + lateral `±halfWidth` lanes at both feet and head height so
     * overhanging leaves or tree trunks cannot be grazed into mid-air crashes.
     */
    @JvmStatic
    @JvmOverloads
    fun isHopClearWithMargin(
        probe: EtherwarpMath.Probe,
        lx: Double,
        ly: Double,
        lz: Double,
        ux: Double,
        uy: Double,
        uz: Double,
        dist: Double,
        halfWidth: Double = 0.35,
    ): Boolean {
        if (dist < 1.5) return false
        val flat = hypot(ux, uz)
        val rx = if (flat < 1.0E-5) 1.0 else -uz / flat
        val rz = if (flat < 1.0E-5) 0.0 else ux / flat
        var t = 0.85
        val endT = max(0.85, dist - 0.45)
        while (t <= endT) {
            val px = lx + ux * t
            val py = ly + uy * t
            val pz = lz + uz * t
            for (side in doubleArrayOf(-halfWidth, 0.0, halfWidth)) {
                val sx = floor(px + rx * side).toInt()
                val sz = floor(pz + rz * side).toInt()
                val fy = floor(py + 0.20).toInt()
                val hy = floor(py + 1.65).toInt()
                if ((probe.flags(sx, fy, sz) and EtherwarpMath.OBSTRUCTS) != 0) return false
                if (hy != fy && (probe.flags(sx, hy, sz) and EtherwarpMath.OBSTRUCTS) != 0) return false
            }
            t += 0.80
        }
        val ex = floor(lx + ux * dist).toInt()
        val ez = floor(lz + uz * dist).toInt()
        val efy = floor(ly + uy * dist + 0.10).toInt()
        val ehy = floor(ly + uy * dist + 1.65).toInt()
        if ((probe.flags(ex, efy, ez) and EtherwarpMath.OBSTRUCTS) != 0) return false
        if (ehy != efy && (probe.flags(ex, ehy, ez) and EtherwarpMath.OBSTRUCTS) != 0) return false
        return true
    }

    /** Extracts the escape angle in degrees from an overhang arc label like `esc_180_roof` or `esc_-45_high`. */
    @JvmStatic
    fun parseEscapeAngleDeg(arcLabel: String): Double {
        if (!arcLabel.startsWith("esc_")) return 0.0
        val part = arcLabel.removePrefix("esc_").substringBefore('_')
        return part.toDoubleOrNull() ?: 0.0
    }

    /**
     * Forbids overhang-escape arcs that launch backwards (`>= 135°`, e.g. `esc_180_roof`) over empty void, or chain
     * two or more intermediate hops with no solid ground below.
     */
    @JvmStatic
    fun isOverhangArcVoidSafe(escapeDeg: Double, voidHops: Int): Boolean {
        if (voidHops <= 0) return true
        if (voidHops >= 2) return false
        return abs(escapeDeg) < 135.0
    }

    /** True when a route is a short walk-out-of-cover prefix (`walk-out+ew` / `walk-out+curve`). */
    @JvmStatic
    fun isWalkOutPrefix(label: String, edges: List<TikiTransitGraph.Edge>): Boolean =
        label.startsWith("walk-out+") &&
            edges.size >= 2 &&
            edges[0].kind == TikiTransitGraph.EdgeKind.WALK &&
            edges[0].costSeconds <= 2.2

    /** Minimum height above target stand for ridge-cruise Etherwarp finish (allows flat and up to 2.5 m upward finishes). */
    const val RIDGE_EW_MIN_HEIGHT_ABOVE = -2.5

    /** True when a mid-air ridge cruise waypoint is within valid Etherwarp finish altitude & range. */
    @JvmStatic
    fun canFinishRidgeCruiseWithEtherwarp(distToTarget: Double, heightAboveTarget: Double, ewCap: Double): Boolean =
        distToTarget in 12.0..ewCap && heightAboveTarget >= RIDGE_EW_MIN_HEIGHT_ABOVE

    /** Modest penalty for flat/slightly-upward ridge-cruise Etherwarp finishes so downward dives still win when available. */
    @JvmStatic
    fun ridgeCruiseEtherAltitudePenalty(heightAboveTarget: Double): Double = when {
        heightAboveTarget >= 3.0 -> 0.0
        heightAboveTarget >= 0.0 -> (3.0 - heightAboveTarget) * 0.06
        else -> 0.18 + (-heightAboveTarget) * 0.14
    }

    /**
     * Live pre-plan hop clearance check: hop 0 requires `>= 6.0 m` live clearance with player-width margin so
     * post-combat drift never launches into a nearby pillar or canopy lip.
     */
    @JvmStatic
    fun isPrePlanHopClear(
        hopIndex: Int,
        plannedDist: Double,
        traceMoved: Boolean,
        traceDist: Double,
        marginClear: Boolean,
    ): Boolean {
        if (!traceMoved || !marginClear) return false
        val minClear = if (hopIndex == 0) 6.0 else 4.5
        if (traceDist < minClear) return false
        return traceDist >= plannedDist - 2.5
    }

    /**
     * Scores a walk-out-of-cover clearing tile: strongly prefers forward tiles (`dot >= -0.25` toward the Tiki) over
     * sideways/backward `canSeeSky` detours that cause 120-deg camera reversals.
     */
    @JvmStatic
    fun scoreWalkOutTile(
        fromX: Double,
        fromZ: Double,
        tileX: Double,
        tileZ: Double,
        tikiX: Double,
        tikiZ: Double,
        walkDist: Double,
        newDist: Double,
        totalDist: Double,
        sky: Boolean,
        openAir: Boolean,
    ): Double {
        val tx = tikiX - fromX
        val tz = tikiZ - fromZ
        val tLen = hypot(tx, tz)
        val wx = tileX - fromX
        val wz = tileZ - fromZ
        val wLen = hypot(wx, wz)
        val dot = if (tLen > 0.25 && wLen > 0.25) ((wx * tx + wz * tz) / (wLen * tLen)).coerceIn(-1.0, 1.0) else 0.0
        val dirPenalty = when {
            dot >= 0.25 -> 0.0
            dot >= -0.25 -> (0.25 - dot) * 3.0
            else -> 1.5 + (-0.25 - dot) * 10.0
        }
        return walkDist * 0.75 + (newDist - totalDist) * 0.85 + dirPenalty -
            (if (sky) 2.5 else 0.0) - (if (openAir) 2.0 else 0.0)
    }
}

/**
 * No-training 3D live navigator implementing the human Torrhus movement primitive:
 * 1. **Walk-Out-of-Cover + Teleport** (`WALK 2..6.5 m` into clearing -> `1-hop EW` or canopy-clear `AOTV_CHAIN`),
 * 2. **Canopy-Width Pre-Plan 2-Hop Re-Verification** from live `player.position()`,
 * 3. **Obstacle-Steering Ridge Cruise + Elevated Downward Etherwarp Finish** (`Y=145..165` over solid terrain,
 *    steering `±18° / ±35° / +12° pitch` around leaves/cliffs and finishing with a clean downward Etherwarp).
 */
internal object TikiLiveNavigator {
    private const val WALK_OUT_NODE_ID = -1340
    private const val WALK_OUT_EDGE_ID = -340
    private const val STEER_CURVE_NODE_ID = -1350
    private const val STEER_CURVE_EDGE_ID = -350
    private const val STEER_EW_NODE_ID = -1351
    private const val STEER_EW_EDGE_ID = -351
    private const val STEER_WALK_NODE_ID = -1352
    private const val STEER_WALK_EDGE_ID = -352

    /**
     * Re-verifies the first **2** hops of a pre-planned `AOTV_CHAIN` from live [cur] with player-width canopy
     * clearance + gravity drop so post-combat drift next to red trees never launches into foliage.
     */
    fun isPrePlanHopsClearLive(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        cur: Vec3,
        plan: TikiLivePlanner.LivePlan,
        instantReach: Double,
        etherReach: Double,
    ): Boolean {
        val firstEdge = plan.option.edges.firstOrNull() ?: return true
        val probe = TikiLodTerrain.hybridProbe(level)
        val halfW = max(0.32, player.bbWidth * 0.5)
        return when (firstEdge.kind) {
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> {
                if (firstEdge.curve.isEmpty()) return false
                val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
                var pos = cur
                var airborne = !player.onGround()
                val checkCount = min(2, firstEdge.curve.size)
                for (i in 0 until checkCount) {
                    val wp = firstEdge.curve[i]
                    val launch = if (airborne) pos.add(0.0, -hopDrop, 0.0) else pos
                    if (airborne && TikiTerrainProbes.hasSolidCollisionBetween(level, pos, launch)) return false
                    val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
                    val aimEye = Vec3(wp.x, wp.y + InstantTransmission.EYE_HEIGHT + if (airborne) hopDrop else 0.0, wp.z)
                    val delta = aimEye.subtract(eye)
                    val len = delta.length()
                    if (len < 2.0) return false
                    val ux = delta.x / len
                    val uy = delta.y / len
                    val uz = delta.z / len
                    val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, ux, uy, uz, instantReach, 0.1)
                    val plannedDist = min(len, instantReach)
                    val marginClear = trace.moved &&
                        TikiLiveNavigatorLogic.isHopClearWithMargin(probe, launch.x, launch.y, launch.z, ux, uy, uz, trace.distance, 0.35)
                    if (!TikiLiveNavigatorLogic.isPrePlanHopClear(i, plannedDist, trace.moved, trace.distance, marginClear)) {
                        return false
                    }
                    val next = Vec3(trace.x, trace.y, trace.z)
                    if (region.crossesShut(launch, next, halfW, 1.8)) return false
                    pos = next
                    airborne = true
                }
                true
            }
            TikiTransitGraph.EdgeKind.AOTV_HOP -> {
                val eye = cur.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
                val delta = Vec3(firstEdge.aimX, firstEdge.aimY, firstEdge.aimZ).subtract(eye)
                val len = delta.length()
                if (len < 2.0) return false
                val ux = delta.x / len; val uy = delta.y / len; val uz = delta.z / len
                val trace = InstantTransmission.trace(probe, cur.x, cur.y, cur.z, ux, uy, uz, instantReach, 0.1)
                val minHop = min(6.0, max(3.5, len - 1.0))
                trace.moved && trace.distance >= minHop &&
                    !region.crossesShut(cur, Vec3(trace.x, trace.y, trace.z), halfW, 1.8) &&
                    TikiLiveNavigatorLogic.isHopClearWithMargin(probe, cur.x, cur.y, cur.z, ux, uy, uz, trace.distance, 0.35)
            }
            TikiTransitGraph.EdgeKind.ETHERWARP -> {
                val floor = BlockPos(firstEdge.targetFloorX, firstEdge.targetFloorY, firstEdge.targetFloorZ)
                TikiLivePlanner.findVisibleEtherAimOnBlock(level, player, region, cur, floor, etherReach) != null
            }
            TikiTransitGraph.EdgeKind.WALK, TikiTransitGraph.EdgeKind.FALL -> true
        }
    }

    /**
     * Walk-Out-of-Cover + Teleport tier: when standing under tree leaves, trunks, or cliff overhangs where direct
     * Etherwarp/AOTV is blocked, walks `2..6.5 m` onto an open-sky/clear-LOS tile on the same platform, then fires
     * a clean 1-hop Etherwarp (`walk-out+ew`) or canopy-clear ridge cruise (`walk-out+curve`).
     */
    fun planWalkOutAndTeleport(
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
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): TikiLivePlanner.LivePlan? {
        if (goalFloors.isEmpty() || totalDist < 9.0) return null
        if (!params.canEther && !params.canInstant) return null
        val startFloor = TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        val tikiCenter = Vec3(tikiCoord.x + 0.5, tikiCoord.y + 1.5, tikiCoord.z + 0.5)

        val clearTiles = ArrayList<Pair<BlockPos, Double>>(16)
        val seenBuckets = HashSet<Long>()
        for (dx in -6..6) {
            for (dz in -6..6) {
                val flat = hypot(dx.toDouble(), dz.toDouble())
                if (flat !in 2.0..6.5) continue
                for (dy in -1..1) {
                    val floor = BlockPos(startFloor.x + dx, startFloor.y + dy, startFloor.z + dz)
                    if (!TikiLivePlanner.isStandableFloor(level, floor)) continue
                    val stand = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                    if (!TikiTerrainProbes.hasClearGroundWalkLine(level, player, fromPos, stand)) continue
                    val sky = level.canSeeSky(floor.above(2))
                    val openAir = TikiTerrainProbes.isOpenAirWaypoint(level, floor.above())
                    val openAbove = TikiTerrainProbes.hasOpenSkyAbove(level, floor)
                    if (!sky && !openAir && !openAbove) continue
                    val bucket = BlockPos.asLong(Math.floorDiv(floor.x, 2), floor.y, Math.floorDiv(floor.z, 2))
                    if (!seenBuckets.add(bucket)) continue
                    val walkDist = fromPos.distanceTo(stand)
                    val newDist = stand.distanceTo(tikiCenter)
                    val score = TikiLiveNavigatorLogic.scoreWalkOutTile(
                        fromPos.x, fromPos.z,
                        stand.x, stand.z,
                        tikiCenter.x, tikiCenter.z,
                        walkDist, newDist, totalDist,
                        sky, openAir,
                    )
                    clearTiles.add(floor to score)
                }
            }
        }
        if (clearTiles.isEmpty()) return null
        clearTiles.sortBy { it.second }

        // Pass 1: WALK -> 1-hop Direct Etherwarp (solves 10..50m blocked-by-tree hops in 1 walk + 1 click!).
        if (params.canEther && totalDist <= params.etherReach + 6.5) {
            for ((tile, _) in clearTiles.take(6)) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                val tileStand = Vec3(tile.x + 0.5, tile.y + 1.0, tile.z + 0.5)
                val ew = TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, tileStand, goalFloors, params.etherReach)
                    ?: continue
                val walkDist = fromPos.distanceTo(tileStand)
                val walkCost = max(0.40, walkDist / 4.8)
                val hopDist = tileStand.distanceTo(Vec3(ew.first.x + 0.5, ew.first.y + 1.0, ew.first.z + 0.5))
                val ewCost = TikiLivePlannerLogic.etherwarpEffectiveCost(hopDist, 0.62) +
                    TikiMoveRules.etherwarpStylePenalty(tileStand.y, ew.first.y + 1.0, hopDist, true, ew.first.y + 1.0)
                val walkNode = TikiLivePlanner.junctionNode(WALK_OUT_NODE_ID, tile)
                val goalNode = TikiLivePlanner.tikiNode(WALK_OUT_NODE_ID - 1, ew.first, tikiCoord)
                val e1 = TikiTransitGraph.Edge(WALK_OUT_EDGE_ID, -1, WALK_OUT_NODE_ID, TikiTransitGraph.EdgeKind.WALK, walkCost)
                val e2 = TikiLivePlanner.etherEdge(WALK_OUT_EDGE_ID - 1, WALK_OUT_NODE_ID, WALK_OUT_NODE_ID - 1, ew.first, ew.second, ewCost)
                return TikiLivePlanner.LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        mode = TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND,
                        costSeconds = walkCost + ewCost,
                        edges = listOf(e1, e2),
                        targetPos = TikiTransitGraph.Point3(goalNode.x, goalNode.y, goalNode.z),
                        label = "walk-out+ew",
                        distanceBlocks = totalDist,
                    ),
                    mapOf(WALK_OUT_NODE_ID to walkNode, (WALK_OUT_NODE_ID - 1) to goalNode),
                )
            }
        }

        // Pass 2: WALK -> Obstacle-steering ridge AOTV cruise (+ downward EW finish).
        if (params.canInstant && totalDist in 12.0..145.0) {
            for ((tile, _) in clearTiles.take(3)) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                val tileStand = Vec3(tile.x + 0.5, tile.y + 1.0, tile.z + 0.5)
                val cruise = planSteeringRidgeCruise(
                    level, player, region, terrain, sharedConfig,
                    tileStand, tikiCoord, goalFloors, params, tileStand.distanceTo(tikiCenter),
                    startAirborne = false, deadlineNanos = deadlineNanos,
                ) ?: continue
                val walkDist = fromPos.distanceTo(tileStand)
                val walkCost = max(0.40, walkDist / 4.8)
                val walkNode = TikiLivePlanner.junctionNode(WALK_OUT_NODE_ID, tile)
                val e1 = TikiTransitGraph.Edge(WALK_OUT_EDGE_ID, -1, WALK_OUT_NODE_ID, TikiTransitGraph.EdgeKind.WALK, walkCost)
                val suffixEdges = cruise.option.edges.mapIndexed { idx, edge ->
                    if (idx == 0) edge.copy(fromId = WALK_OUT_NODE_ID) else edge
                }
                val syn = HashMap(cruise.syntheticNodes)
                syn[WALK_OUT_NODE_ID] = walkNode
                return TikiLivePlanner.LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        mode = TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                        costSeconds = walkCost + cruise.option.costSeconds,
                        edges = listOf(e1) + suffixEdges,
                        targetPos = cruise.option.targetPos,
                        label = "walk-out+${cruise.option.label}",
                        distanceBlocks = totalDist,
                    ),
                    syn,
                )
            }
        }
        return null
    }

    /**
     * Terrain-adaptive obstacle-steering ridge cruise (`Y=145..165` over solid terrain) modeled on `train_2.json`:
     * steers `±18°`, `±35°`, `+12°` pitch around tree canopies/cliffs per hop instead of failing the whole arc,
     * stays over solid Torrhus terrain, and terminates with 1 clean downward Etherwarp as soon as an elevated vantage opens.
     */
    fun planSteeringRidgeCruise(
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
        if (!params.canInstant || goalFloors.isEmpty() || totalDist < 10.0) return null
        val targetFloor = goalFloors.first()
        val targetStand = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
        val probe = TikiLodTerrain.hybridProbe(level)
        val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
        val halfW = max(0.32, player.bbWidth * 0.5)
        val goalSet = HashSet<Long>(goalFloors.size * 2).also { set -> goalFloors.forEach { set.add(it.asLong()) } }

        val cruiseY = TikiLodTerrain.recommendedCorridorSkyY(
            fromPos.x, fromPos.z, targetStand.x, targetStand.z,
            fromPos.y, targetStand.y, clearance = 9.0, hardCapY = 165.0,
        ).coerceIn(max(142.0, min(fromPos.y, targetStand.y) + 5.0), 182.0)

        val maxHops = TikiLivePlannerLogic.computeMaxCurveHops(totalDist, params.instantReach).coerceAtMost(14)
        var cur = fromPos
        var airborne = startAirborne
        val simSamples = ArrayList<TikiTransitGraph.CurveSample>(maxHops)
        var finishEther: Pair<BlockPos, Vec3>? = null
        var landedFloor: BlockPos? = null
        var finalWalkFloor: BlockPos? = null
        var voidHops = 0

        for (step in 0 until maxHops) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val launch = if (airborne) cur.add(0.0, -hopDrop, 0.0) else cur
            if (airborne && TikiTerrainProbes.hasSolidCollisionBetween(level, cur, launch)) break
            val eye = launch.add(0.0, InstantTransmission.EYE_HEIGHT, 0.0)
            val remFlat = hypot(targetStand.x - launch.x, targetStand.z - launch.z)
            val desiredY = when {
                remFlat <= 14.0 -> targetStand.y + 3.5
                launch.y < cruiseY - 2.0 -> min(cruiseY, launch.y + params.instantReach * 0.48)
                launch.y > cruiseY + 6.0 -> max(cruiseY, launch.y - params.instantReach * 0.30)
                else -> cruiseY
            }
            val baseTarget = Vec3(targetStand.x, desiredY + InstantTransmission.EYE_HEIGHT + if (airborne) hopDrop else 0.0, targetStand.z)
            val baseAngles = SmoothRotation.lookAt(eye, baseTarget)
            val curDistToGoal = launch.distanceTo(targetStand)

            var bestNext: Vec3? = null
            var bestAngles: SmoothRotation.LookAngles? = null
            var bestScore = Double.NEGATIVE_INFINITY
            var bestHadGround = false

            for ((yawOff, pitchOff) in TikiLiveNavigatorLogic.STEER_OFFSETS) {
                val candYaw = baseAngles.yaw + yawOff
                val candPitch = Mth.clamp(baseAngles.pitch + pitchOff, -72f, 55f)
                val dir = Vec3.directionFromRotation(candPitch, candYaw)
                val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, dir.x, dir.y, dir.z, params.instantReach, 0.1)
                if (!trace.moved || trace.distance < 5.2) continue
                val next = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(launch, next, halfW, 1.8)) continue
                if (!TikiLiveNavigatorLogic.isHopClearWithMargin(probe, launch.x, launch.y, launch.z, dir.x, dir.y, dir.z, trace.distance, 0.35)) {
                    continue
                }
                val newDist = next.distanceTo(targetStand)
                val progress = curDistToGoal - newDist
                if (step >= 1 && progress < -3.0) continue
                val hasGround = TikiLodTerrain.findHybridGroundBelow(level, floor(next.x).toInt(), next.y, floor(next.z).toInt(), 40) != null
                if (!hasGround && voidHops >= 1 && abs(yawOff) > 20f) continue
                val score = progress * 1.6 + trace.distance * 0.55 - abs(yawOff) * 0.08 - abs(pitchOff) * 0.06 +
                    (if (hasGround) 12.0 else -14.0)
                if (score > bestScore) {
                    bestScore = score
                    bestNext = next
                    bestAngles = SmoothRotation.LookAngles(candYaw, candPitch)
                    bestHadGround = hasGround
                }
                // Early accept when straight nominal hop is completely clear and over solid ground!
                if (yawOff == 0f && pitchOff == 0f && hasGround && trace.distance >= min(params.instantReach - 2.0, curDistToGoal)) {
                    break
                }
            }

            val next = bestNext ?: break
            val ang = bestAngles ?: break
            if (!bestHadGround) voidHops++
            if (voidHops > 2) break
            simSamples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, ang.yaw, ang.pitch, 95L))
            cur = next
            airborne = true

            // Exit A: direct vertical drop or air-drift onto a goal floor.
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
            TikiPrePlanner.findAirDriftRoofGoal(level, player, cur, goalFloors)?.let { gf ->
                landedFloor = gf
            }
            if (landedFloor != null) break

            // Exit B (Human Phase C): Etherwarp finish onto target Tiki (prefers elevated dives, allows flat / up to 2.5m upward).
            val distNow = cur.distanceTo(targetStand)
            val heightAbove = cur.y - targetStand.y
            val ewCap = min(44.0, params.etherReach - 1.0)
            if (params.canEther && TikiLiveNavigatorLogic.canFinishRidgeCruiseWithEtherwarp(distNow, heightAbove, ewCap) &&
                TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(cur.x, cur.y + 0.5, cur.z))
            ) {
                val ew = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(level, player, region, cur, 0.0, goalFloors, ewCap, 8)
                if (ew != null) {
                    finishEther = ew
                    break
                }
            }
        }

        if (simSamples.isEmpty() || (landedFloor == null && finishEther == null)) return null

        val walkCost = if (finalWalkFloor != null && landedFloor != null) {
            max(0.4, Vec3.atCenterOf(landedFloor).distanceTo(Vec3.atCenterOf(finalWalkFloor)) / 4.6)
        } else {
            0.0
        }
        val ewAltPenalty = if (finishEther != null) TikiLiveNavigatorLogic.ridgeCruiseEtherAltitudePenalty(cur.y - targetStand.y) else 0.0
        val cost = simSamples.size * 0.16 + (if (finishEther != null) 0.72 + ewAltPenalty else 0.10) + walkCost + voidHops * 0.35
        val synNodes = HashMap<Int, TikiTransitGraph.Node>(3)
        val edges = ArrayList<TikiTransitGraph.Edge>(2)
        val endPos = landedFloor?.let { Vec3(it.x + 0.5, it.y + 1.0, it.z + 0.5) } ?: cur
        val endNode = TikiTransitGraph.Node(
            STEER_CURVE_NODE_ID, endPos.x, endPos.y, endPos.z,
            if (landedFloor != null && finalWalkFloor == null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.JUNCTION,
            tikiCoord.x, tikiCoord.y, tikiCoord.z,
            landedFloor != null && finalWalkFloor == null,
        )
        synNodes[STEER_CURVE_NODE_ID] = endNode
        edges.add(
            TikiTransitGraph.Edge(
                id = STEER_CURVE_EDGE_ID,
                fromId = -1,
                toId = STEER_CURVE_NODE_ID,
                kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                costSeconds = simSamples.size * 0.16,
                curve = simSamples,
                corridorRadius = 3.5,
            ),
        )
        var finalPt = TikiTransitGraph.Point3(endNode.x, endNode.y, endNode.z)
        if (finishEther != null) {
            val landNode = TikiLivePlanner.tikiNode(STEER_EW_NODE_ID, finishEther.first, tikiCoord)
            synNodes[STEER_EW_NODE_ID] = landNode
            edges.add(TikiLivePlanner.etherEdge(STEER_EW_EDGE_ID, STEER_CURVE_NODE_ID, STEER_EW_NODE_ID, finishEther.first, finishEther.second, 0.62))
            finalPt = TikiTransitGraph.Point3(landNode.x, landNode.y, landNode.z)
        } else if (finalWalkFloor != null) {
            val walkNode = TikiLivePlanner.tikiNode(STEER_WALK_NODE_ID, finalWalkFloor, tikiCoord)
            synNodes[STEER_WALK_NODE_ID] = walkNode
            edges.add(TikiTransitGraph.Edge(STEER_WALK_EDGE_ID, STEER_CURVE_NODE_ID, STEER_WALK_NODE_ID, TikiTransitGraph.EdgeKind.WALK, walkCost))
            finalPt = TikiTransitGraph.Point3(walkNode.x, walkNode.y, walkNode.z)
        }
        val suffix = when {
            finishEther != null -> "+ew"
            finalWalkFloor != null -> "+walk"
            else -> "+land"
        }
        return TikiLivePlanner.LivePlan(
            TikiLivePlannerLogic.PlanOption(
                TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                cost,
                edges,
                finalPt,
                "curve-ridge(${simSamples.size}$suffix)",
                totalDist,
            ),
            synNodes,
        )
    }

    /**
     * Tier 2 physics-simulated Tiki-to-Tiki curved AOTV solver: combines recorded-profile arcs, canopy-width margin
     * checks on hops 0–1, obstacle-steering ridge cruise fallback, walk-out-of-cover, and void-safe overhang escape.
     */
    fun planPhysicsCurvedAotv(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        terrain: Terrain?,
        sharedConfig: AreaKillerConfig?,
        graph: TikiTransitGraph?,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        goalFloors: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        totalDist: Double,
        startAirborne: Boolean = !player.onGround(),
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): TikiLivePlanner.LivePlan? {
        if (!params.canInstant || totalDist < 10.0) return null
        val startedNanos = System.nanoTime()
        val stopNanos = minOf(TikiRouteRepairLogic.deadlineAfterMs(30L, startedNanos), deadlineNanos)
        val startOpen = TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(fromPos.x, fromPos.y + 1.0, fromPos.z)) ||
            level.canSeeSky(BlockPos.containing(fromPos.x, fromPos.y + 1.8, fromPos.z))
        if (!startOpen) {
            if (!startAirborne) {
                planWalkOutAndTeleport(
                    level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, totalDist, stopNanos,
                )?.let { return it }
            }
            return TikiPrePlanner.planOverhangEscapeAotv(
                level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, totalDist, startAirborne, stopNanos,
            )
        }
        val targetFloor = goalFloors.firstOrNull() ?: return null
        val targetStand = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
        val arcs = ArrayList<TikiLivePlannerLogic.ArcCandidate>(16)

        if (graph != null) {
            val destNode = graph.nodeForTiki(tikiCoord.x, tikiCoord.y, tikiCoord.z)
            if (destNode != null) {
                for (edge in graph.edges()) {
                    if (edge.kind != TikiTransitGraph.EdgeKind.AOTV_CHAIN || edge.curve.isEmpty()) continue
                    val fromNode = graph.node(edge.fromId) ?: continue
                    val toNode = graph.node(edge.toId) ?: continue
                    if (fromNode.distanceTo(fromPos.x, fromPos.y, fromPos.z) <= 8.0 &&
                        toNode.distanceTo(targetStand.x, targetStand.y, targetStand.z) <= 12.0
                    ) {
                        arcs.add(TikiLivePlannerLogic.ArcCandidate("rec_curve", edge.curve))
                        break
                    }
                }
            }
        }

        if (targetStand.y > fromPos.y + 2.5 && totalDist <= 42.0) {
            arcs.addAll(
                TikiLivePlannerLogic.buildUpAndOverArcs(
                    TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                    TikiTransitGraph.Point3(targetStand.x, targetStand.y, targetStand.z),
                    params.instantReach,
                ),
            )
        }

        arcs.addAll(
            TikiLivePlannerLogic.buildExtendedCurveArcs(
                TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                TikiTransitGraph.Point3(targetStand.x, targetStand.y, targetStand.z),
                params.instantReach,
            ),
        )

        val probe = TikiLodTerrain.hybridProbe(level)
        val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
        val goalSet = HashSet<Long>(goalFloors.size * 2).also { set -> goalFloors.forEach { set.add(it.asLong()) } }
        val maxHops = TikiLivePlannerLogic.computeMaxCurveHops(totalDist, params.instantReach)
        val validCandidates = ArrayList<Pair<Double, TikiLivePlanner.LivePlan>>(6)

        fun evalArcs(list: List<TikiLivePlannerLogic.ArcCandidate>) {
            for (arc in list) {
                if (TikiRouteRepairLogic.expired(stopNanos)) {
                    TikiLivePlanner.noteDeadline("planPhysicsCurvedAotv", startedNanos)
                    break
                }
                var cur = fromPos
                var airborne = startAirborne
                val simSamples = ArrayList<TikiTransitGraph.CurveSample>(arc.samples.size)
                var finishEther: Pair<BlockPos, Vec3>? = null
                var landedFloor: BlockPos? = null
                var finalWalkFloor: BlockPos? = null
                var prevDistToGoal = fromPos.distanceTo(targetStand)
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
                    val dir = delta.scale(1.0 / len)
                    val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, dir.x, dir.y, dir.z, params.instantReach, 0.1)
                    if (!trace.moved || trace.distance < 4.5) {
                        failed = true
                        break
                    }
                    val next = Vec3(trace.x, trace.y, trace.z)
                    if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) {
                        failed = true
                        break
                    }
                    if (simSamples.size < 2 &&
                        !TikiLiveNavigatorLogic.isHopClearWithMargin(probe, launch.x, launch.y, launch.z, dir.x, dir.y, dir.z, trace.distance, 0.35)
                    ) {
                        failed = true
                        break
                    }
                    val angles = SmoothRotation.lookAt(eye, aimEye)
                    simSamples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, angles.yaw, angles.pitch, 95L))
                    val newDistToGoal = next.distanceTo(targetStand)
                    if (simSamples.size >= 2 && newDistToGoal > prevDistToGoal + 4.0) {
                        failed = true
                        break
                    }
                    prevDistToGoal = min(prevDistToGoal, newDistToGoal)
                    cur = next
                    airborne = true

                    val dropFloor = TikiLivePlanner.findClearGroundBelow(level, cur, 14)
                    if (dropFloor != null) {
                        if (dropFloor.asLong() in goalSet) {
                            landedFloor = dropFloor
                            break
                        }
                        val dropStand = Vec3(dropFloor.x + 0.5, dropFloor.y + 1.0, dropFloor.z + 0.5)
                        if (dropStand.distanceTo(targetStand) <= 7.5 &&
                            TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, dropFloor, targetFloor)
                        ) {
                            landedFloor = dropFloor
                            finalWalkFloor = targetFloor
                            break
                        }
                    }
                    TikiPrePlanner.findAirDriftRoofGoal(level, player, cur, goalFloors)?.let { gf ->
                        landedFloor = gf
                    }
                    if (landedFloor != null) break

                    if (!TikiTerrainProbes.isOpenAirWaypoint(level, BlockPos.containing(next.x, next.y + 0.5, next.z))) {
                        failed = true
                        break
                    }

                    val ewReachFromCur = TikiLivePlannerLogic.effectiveMaxEtherwarpDist(cur.y, targetStand.y, true, params.etherReach)
                    if (params.canEther && cur.distanceTo(targetStand) <= ewReachFromCur - 1.0 &&
                        TikiLivePlannerLogic.shouldFinishWithEther(cur.y - targetStand.y, cur.distanceTo(targetStand), targetStand.y - fromPos.y, totalDist)
                    ) {
                        val ew = TikiLivePlanner.findAirSafeEtherwarpLandingForTiki(level, player, region, cur, 0.0, goalFloors, ewReachFromCur, 10)
                        if (ew != null) {
                            finishEther = ew
                            break
                        }
                    }
                    if (simSamples.size >= maxHops) break
                }

                if (failed || simSamples.isEmpty()) continue
                if (landedFloor == null && finishEther == null) continue

                val walkCost = if (finalWalkFloor != null && landedFloor != null) {
                    max(0.4, Vec3.atCenterOf(landedFloor).distanceTo(Vec3.atCenterOf(finalWalkFloor)) / 4.6)
                } else {
                    0.0
                }
                val notDownPenalty = if (finishEther != null && cur.y < finishEther.first.y + 2.0) 0.35 else 0.0
                val cost = simSamples.size * 0.16 +
                    (if (finishEther != null) (0.62 + 0.12 + notDownPenalty) else 0.10) + walkCost

                val edges = ArrayList<TikiTransitGraph.Edge>(2)
                val synNodes = HashMap<Int, TikiTransitGraph.Node>(3)
                val curveEndId = -1300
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
                        id = -300,
                        fromId = -1,
                        toId = curveEndId,
                        kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
                        costSeconds = simSamples.size * 0.16,
                        curve = simSamples,
                        corridorRadius = 3.2,
                    ),
                )

                var finalPt = TikiTransitGraph.Point3(curveEndNode.x, curveEndNode.y, curveEndNode.z)
                if (finishEther != null) {
                    val landId = -1301
                    val landNode = TikiLivePlanner.tikiNode(landId, finishEther.first, tikiCoord)
                    synNodes[landId] = landNode
                    edges.add(TikiLivePlanner.etherEdge(-301, curveEndId, landId, finishEther.first, finishEther.second, 0.62))
                    finalPt = TikiTransitGraph.Point3(landNode.x, landNode.y, landNode.z)
                } else if (finalWalkFloor != null) {
                    val walkId = -1302
                    val walkNode = TikiLivePlanner.tikiNode(walkId, finalWalkFloor, tikiCoord)
                    synNodes[walkId] = walkNode
                    edges.add(TikiTransitGraph.Edge(-302, curveEndId, walkId, TikiTransitGraph.EdgeKind.WALK, walkCost))
                    finalPt = TikiTransitGraph.Point3(walkNode.x, walkNode.y, walkNode.z)
                }

                val suffix = when {
                    finishEther != null -> "+ew"
                    finalWalkFloor != null -> "+walk"
                    else -> "+land"
                }
                val candidatePlan = TikiLivePlanner.LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
                        cost,
                        edges,
                        finalPt,
                        "curve-${arc.label}(${simSamples.size}$suffix)",
                        totalDist,
                    ),
                    synNodes,
                )
                validCandidates.add(cost to candidatePlan)
            }
        }

        val segCeiling = TikiLodTerrain.world()?.maxSurfaceYAlongSegment(fromPos.x, fromPos.z, targetStand.x, targetStand.z, 6)?.toDouble() ?: Double.NaN
        evalArcs(listOf(TikiLivePlannerLogic.buildUserProfileArc(
            TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
            TikiTransitGraph.Point3(targetStand.x, targetStand.y, targetStand.z),
            segCeiling,
        )))
        if (validCandidates.isEmpty()) evalArcs(arcs)
        else if (TikiLivePlannerLogic.wantsBigCurves(totalDist)) evalArcs(arcs.filter { TikiLivePlannerLogic.arcBend(it.label) >= 18.0 })
        if (validCandidates.isEmpty() && !TikiRouteRepairLogic.expired(stopNanos)) {
            planSteeringRidgeCruise(
                level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, totalDist, startAirborne, stopNanos,
            )?.let { validCandidates.add(it.option.costSeconds to it) }
        }
        if (validCandidates.isEmpty()) {
            if (TikiRouteRepairLogic.expired(stopNanos)) return null
            return TikiPrePlanner.planOverhangEscapeAotv(
                level, player, region, terrain, sharedConfig, fromPos, tikiCoord, goalFloors, params, totalDist, startAirborne, stopNanos,
            )
        }
        return validCandidates[TikiLivePlannerLogic.pickPreferringBends(
            DoubleArray(validCandidates.size) { validCandidates[it].first },
            DoubleArray(validCandidates.size) { TikiLivePlannerLogic.arcBend(validCandidates[it].second.option.label) },
            totalDist, java.util.concurrent.ThreadLocalRandom.current().nextInt(),
        )].second
    }
}
