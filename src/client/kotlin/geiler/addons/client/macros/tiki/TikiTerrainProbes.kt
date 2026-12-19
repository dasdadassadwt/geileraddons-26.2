package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.navigation.TeleportCheck
import geiler.addons.client.macros.navigation.WarpVerdict
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.tiki.TikiStacks
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * World-geometry probes, multi-face Etherwarp aim discovery, gravity-safe aerial landing checks,
 * stepping-stone ray fans, and floor standability helpers used by [TikiLivePlanner].
 */
internal object TikiTerrainProbes {
    private val RAY_YAW_OFFSETS = floatArrayOf(0f, -6f, 6f, -13f, 13f, -22f, 22f, -35f, 35f, -52f, 52f, -75f, 75f, -110f, 110f)
    private val GOAL_PITCH_OFFSETS = floatArrayOf(0f, -4f, 4f, -10f, 10f, -18f, 18f, -30f, 30f)
    private val RIDGE_PITCHES = floatArrayOf(-38f, -22f, -10f)
    private val AOTV_FAN_YAWS = floatArrayOf(0f, -28f, 28f, -60f, 60f)
    private val AOTV_FAN_PITCHES = floatArrayOf(-68f, -48f, -28f, -12f, 2f)
    private val AIM_HEIGHT_OFFSETS = doubleArrayOf(0.75, 0.55, 0.88)
    private val PERTURB_DYAW = floatArrayOf(0.75f, -0.75f, 0f, 0f)
    private val PERTURB_DPITCH = floatArrayOf(0f, 0f, 0.65f, -0.65f)
    private val lastLandingByTiki = ConcurrentHashMap<Long, Long>()

    fun recordTikiLanding(tikiCoord: BlockPos, floor: BlockPos) {
        lastLandingByTiki[tikiCoord.asLong()] = floor.asLong()
    }

    fun clearLandingHistory() {
        lastLandingByTiki.clear()
    }

    // ------------------------------------------------------------------ Multi-face & gravity-safe Etherwarp aim

    /** Finds a green front-side direct 1-hop Etherwarp landing block within unobstructed skull sight of [tikiCoord]. */
    fun findEtherwarpLandingForTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        tikiCoord: BlockPos,
        etherReach: Double,
    ): Pair<BlockPos, Vec3>? =
        findEtherwarpLandingFromSet(level, player, region, fromPos, collectTikiFloorCandidates(level, player, tikiCoord, fromPos), etherReach)

    fun findEtherwarpLandingFromSet(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        candidates: List<BlockPos>,
        etherReach: Double,
    ): Pair<BlockPos, Vec3>? {
        for (floor in candidates) {
            findVisibleEtherAimOnBlock(level, player, region, fromPos, floor, etherReach)?.let { aim ->
                return floor to aim
            }
        }
        return null
    }

    /**
     * Finds an Etherwarp landing in [candidates] that stays GREEN (`TeleportCheck.warp.ok`) across the full aerial
     * turn/sneak drop window (`0..holdTicks` ticks of Minecraft gravity from [fromFeet] at velocity [initVy]).
     */
    fun findAirSafeEtherwarpLandingForTiki(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        initVy: Double,
        candidates: List<BlockPos>,
        etherReach: Double,
        holdTicks: Int = 5,
    ): Pair<BlockPos, Vec3>? {
        for (floor in candidates) {
            findAirSafeEtherAimOnBlock(level, player, region, fromFeet, initVy, floor, etherReach, holdTicks)?.let { aim ->
                return floor to aim
            }
        }
        return null
    }

    /**
     * Tests whether [floor] stays green via [TeleportCheck.warp] at `t = 0`, mid-drop (`t = holdTicks / 2`), and
     * end-drop (`t = holdTicks`) so a mid-air Etherwarp never turns red halfway through the aerial rotation!
     */
    fun findAirSafeEtherAimOnBlock(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        initVy: Double,
        floor: BlockPos,
        etherReach: Double,
        holdTicks: Int = 5,
    ): Vec3? {
        val dropMid = TikiLivePlannerLogic.simulateGravityDrop(initVy, max(1, holdTicks / 2))
        val dropEnd = TikiLivePlannerLogic.simulateGravityDrop(initVy, holdTicks)
        val endFeet = fromFeet.add(0.0, -dropEnd, 0.0)
        if (hasSolidCollisionBetween(level, fromFeet, endFeet)) return null
        val aim0 = findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, etherReach) ?: return null
        val midFeet = fromFeet.add(0.0, -dropMid, 0.0)
        val landing = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
        val midOk = TeleportCheck.warp(level, player, region, midFeet, TeleportCheck.lookTo(midFeet, aim0), etherReach, landing).ok ||
            findVisibleEtherAimOnBlock(level, player, region, midFeet, floor, etherReach) != null
        if (!midOk) return null
        val endOk = TeleportCheck.warp(level, player, region, endFeet, TeleportCheck.lookTo(endFeet, aim0), etherReach, landing).ok ||
            findVisibleEtherAimOnBlock(level, player, region, endFeet, floor, etherReach) != null
        return if (endOk) aim0 else null
    }

    /**
     * Interior-target Etherwarp aim finder on [floor]: respects [TikiLivePlannerLogic.effectiveMaxEtherwarpDist]
     * (`<= 30`m normally, up to `44`m when teleporting downward from above or over open flat terrain) and rejects
     * razor-thin 2-pixel peeks via [hasComfortableEtherVisibility].
     */
    fun findVisibleEtherAimOnBlock(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromPos: Vec3,
        floor: BlockPos,
        etherReach: Double,
    ): Vec3? {
        if (!isStandableFloor(level, floor)) return null
        val dist = fromPos.distanceTo(Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5))
        val openFlatOrDown = fromPos.y >= floor.y + 2.5 || (abs(fromPos.y - (floor.y + 1.0)) <= 4.0 && hasOpenSkyAbove(level, floor))
        val effectiveReach = TikiLivePlannerLogic.effectiveMaxEtherwarpDist(fromPos.y, floor.y + 1.0, openFlatOrDown, etherReach)
        if (dist < 2.2 || dist > effectiveReach + 0.5) return null

        val landing = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
        val shape = level.getBlockState(floor).getShape(level, floor)
        val topY = if (shape.isEmpty) 1.0 else shape.max(Direction.Axis.Y)
        val crouchEye = fromPos.add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0)
        val probe = EtherwarpSim.probe(level)
        val halfWidth = player.bbWidth * 0.5

        fun acceptAim(aim: Vec3): Boolean {
            val look = TeleportCheck.lookTo(fromPos, aim)
            val trace = EtherwarpMath.trace(probe, crouchEye.x, crouchEye.y, crouchEye.z, look.x, look.y, look.z, effectiveReach)
            if (!trace.valid) return false
            val verdict = WarpVerdict.decide(
                true, trace.reason, trace.landX, trace.landY, trace.landZ,
                landing.x, landing.y, landing.z,
                region.crossesShut(fromPos, Vec3(trace.landX, trace.landY, trace.landZ), halfWidth, 1.8),
            )
            return verdict == "ok" && hasComfortableEtherVisibility(probe, level, fromPos, floor, aim, effectiveReach)
        }

        // 1. Subtly varied comfortable interior aim first, then deterministic solid-interior heights.
        val rng = ThreadLocalRandom.current()
        val jx = 0.36 + rng.nextDouble() * 0.28
        val jz = 0.36 + rng.nextDouble() * 0.28
        val jy = min(topY - 0.06, 0.52 + rng.nextDouble() * 0.36)
        if (jy > 0.14) {
            val variedAim = Vec3(floor.x + jx, floor.y + jy, floor.z + jz)
            if (acceptAim(variedAim)) return variedAim
        }
        for (yOff in AIM_HEIGHT_OFFSETS) {
            val cy = min(topY - 0.06, yOff)
            if (cy <= 0.14) continue
            val aim = Vec3(floor.x + 0.5, floor.y + cy, floor.z + 0.5)
            if (acceptAim(aim)) return aim
        }

        // 2. Clean inset side/top points (never razor-thin 0.04/0.96 2-pixel edges!).
        val dx = crouchEye.x - (floor.x + 0.5)
        val dz = crouchEye.z - (floor.z + 0.5)
        val sx = if (dx >= 0.0) 0.84 else 0.16
        val sz = if (dz >= 0.0) 0.84 else 0.16
        val facePoints = arrayOf(
            Vec3(floor.x + sx, floor.y + topY * 0.55, floor.z + 0.5),
            Vec3(floor.x + 0.5, floor.y + topY * 0.55, floor.z + sz),
            Vec3(floor.x + (if (dx >= 0.0) 0.72 else 0.28), floor.y + min(topY - 0.08, 0.88), floor.z + 0.5),
            Vec3(floor.x + 0.5, floor.y + min(topY - 0.08, 0.88), floor.z + (if (dz >= 0.0) 0.72 else 0.28)),
        )
        for (aim in facePoints) {
            if (acceptAim(aim)) return aim
        }
        return null
    }

    /**
     * Rejects tiny 2-pixel peeks by requiring >= 3 of 4 small angle perturbations (`±1.1°` yaw, `±0.9°` pitch)
     * from live crouch eye height to land cleanly on [floor] or its immediate adjacent standable platform tile.
     */
    fun hasComfortableEtherVisibility(
        level: ClientLevel,
        fromPos: Vec3,
        floor: BlockPos,
        aim: Vec3,
        cappedReach: Double,
    ): Boolean = hasComfortableEtherVisibility(EtherwarpSim.probe(level), level, fromPos, floor, aim, cappedReach)

    private fun hasComfortableEtherVisibility(
        probe: EtherwarpMath.Probe,
        level: ClientLevel,
        fromPos: Vec3,
        floor: BlockPos,
        aim: Vec3,
        cappedReach: Double,
    ): Boolean {
        val eye = fromPos.add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0)
        val baseAngles = SmoothRotation.lookAt(eye, aim)
        var hits = 0
        var misses = 0
        for (i in PERTURB_DYAW.indices) {
            val pDir = Vec3.directionFromRotation(
                Mth.clamp(baseAngles.pitch + PERTURB_DPITCH[i], -89.5f, 89.5f),
                baseAngles.yaw + PERTURB_DYAW[i],
            )
            val trace = EtherwarpMath.trace(
                probe,
                fromPos.x, fromPos.y + EtherwarpMath.SNEAK_EYE_HEIGHT, fromPos.z,
                pDir.x, pDir.y, pDir.z,
                cappedReach + 0.5,
            )
            val ok = if (!trace.valid) {
                false
            } else {
                val hit = BlockPos(trace.blockX, trace.blockY, trace.blockZ)
                hit == floor ||
                    (abs(hit.x - floor.x) <= 1 && abs(hit.y - floor.y) <= 1 && abs(hit.z - floor.z) <= 1 && isStandableFloor(level, hit))
            }
            if (ok) {
                if (++hits >= 3) return true
            } else {
                if (++misses >= 2) return false
            }
        }
        return false
    }

    // ------------------------------------------------------------------ Stepping-stone discovery helpers

    /**
     * Casts a dynamic goal-centered ray fan using [EtherwarpSim.traceFrom] to discover green standable non-leaf
     * Etherwarp vantages making forward progress toward [goalCenter], spatially deduplicated.
     */
    @JvmOverloads
    fun discoverEtherwarpVantages(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        goalCenter: Vec3,
        etherReach: Double,
        limit: Int,
        allowLateralBypass: Boolean = false,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): List<Pair<BlockPos, Vec3>> {
        val bearing = Math.toDegrees(atan2(-(goalCenter.x - fromFeet.x), goalCenter.z - fromFeet.z)).toFloat()
        val flatGoal = max(1.0, hypot(goalCenter.x - fromFeet.x, goalCenter.z - fromFeet.z))
        val goalPitch = Mth.clamp(
            Math.toDegrees(-atan2(goalCenter.y - (fromFeet.y + EtherwarpMath.SNEAK_EYE_HEIGHT), flatGoal)),
            -75.0,
            75.0,
        ).toFloat()
        val pitches = ArrayList<Float>(GOAL_PITCH_OFFSETS.size + RIDGE_PITCHES.size)
        for (off in GOAL_PITCH_OFFSETS) {
            val p = Mth.clamp(goalPitch + off, -82f, 82f)
            if (pitches.none { abs(it - p) < 2.5f }) pitches.add(p)
        }
        for (rp in RIDGE_PITCHES) {
            if (pitches.none { abs(it - rp) < 2.5f }) pitches.add(rp)
        }

        val seenFloors = HashSet<Long>(64)
        val rawCandidates = ArrayList<Triple<BlockPos, Double, Long>>(32)
        val fromGoalDist = fromFeet.distanceTo(goalCenter)
        val probe = EtherwarpSim.probe(level)
        val crouchEyeY = fromFeet.y + EtherwarpMath.SNEAK_EYE_HEIGHT
        val halfW = player.bbWidth * 0.5

        val rayReach = min(etherReach, 44.0)
        for (yawOff in RAY_YAW_OFFSETS) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val yaw = bearing + yawOff
            for (pitch in pitches) {
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val trace = EtherwarpMath.trace(probe, fromFeet.x, crouchEyeY, fromFeet.z, dir.x, dir.y, dir.z, rayReach)
                if (!trace.valid || trace.distance < 6.0) continue
                val floor = BlockPos(trace.blockX, trace.blockY, trace.blockZ)
                if (!seenFloors.add(floor.asLong())) continue
                val land = Vec3(trace.landX, trace.landY, trace.landZ)
                val newDist = land.distanceTo(goalCenter)
                val totalLeg = fromFeet.distanceTo(land) + newDist
                val mayClimb = floor.y >= fromFeet.y + 6.0 && newDist <= fromGoalDist + 6.0
                val lateralBypass = allowLateralBypass &&
                    newDist <= fromGoalDist + 6.0 &&
                    floor.y >= min(fromFeet.y, goalCenter.y) - 12.0 &&
                    totalLeg <= fromGoalDist * 1.85 + 22.0
                if (newDist > fromGoalDist - 4.0 && !mayClimb && !lateralBypass) continue
                if (!isStandableFloor(level, floor) || !isNotTrappedFloor(level, floor)) continue
                if (region.crossesShut(fromFeet, land, halfW, 1.8)) continue
                val openSky = hasOpenSkyAbove(level, floor)
                val climbClimb = openSky && mayClimb
                if (newDist > fromGoalDist - 4.0 && !climbClimb && !lateralBypass) continue
                if (totalLeg > fromGoalDist * 1.55 + 16.0 && !openSky && !lateralBypass) continue
                val bypassPenalty = if (lateralBypass && newDist > fromGoalDist - 4.0) 6.0 else 0.0
                val score = bypassPenalty + TikiLivePlannerLogic.scoreVantageStep(
                    fromFeet.x, fromFeet.y, fromFeet.z,
                    land.x, land.y, land.z,
                    goalCenter.x, goalCenter.y, goalCenter.z,
                    openSky,
                    etherReach,
                )
                rawCandidates.add(Triple(floor, score, spatialBucket(floor)))
            }
        }
        if (rawCandidates.isEmpty()) return emptyList()
        rawCandidates.sortBy { it.second }
        val verifiedBuckets = HashSet<Long>(limit * 2)
        val out = ArrayList<Pair<BlockPos, Vec3>>(limit)
        for ((floor, _, bucket) in rawCandidates) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            if (bucket in verifiedBuckets) continue
            val aim = findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, etherReach) ?: continue
            verifiedBuckets.add(bucket)
            out.add(floor to aim)
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * Collects and ranks corridor stepping-stone floors (`d1` and `d2` both within 1-hop Etherwarp reach) from loaded
     * [TikiCoords], grounded recorded graph nodes, and forward ray-fan ledges for fast 2-hop Etherwarps.
     */
    @JvmOverloads
    fun discoverCorridorEtherStones(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        fromFeet: Vec3,
        goalCenter: Vec3,
        etherReach: Double,
        limit: Int,
        deadlineNanos: Long = TikiRouteRepairLogic.NO_DEADLINE,
    ): List<Pair<BlockPos, Vec3>> {
        val straightDist = fromFeet.distanceTo(goalCenter)
        val maxEllipsoid = straightDist * 1.48 + 14.0
        val candidates = HashMap<Long, Triple<BlockPos, Double, Boolean>>()

        fun considerFloor(floor: BlockPos) {
            val pos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
            val d1 = fromFeet.distanceTo(pos)
            if (d1 !in 8.0..(etherReach - 1.5)) return
            val d2 = pos.distanceTo(goalCenter)
            if (d2 > etherReach - 1.0 || d1 + d2 > maxEllipsoid) return
            if (!isStandableFloor(level, floor)) return
            val openSky = hasOpenSkyAbove(level, floor)
            val score = TikiLivePlannerLogic.scoreVantageStep(
                fromFeet.x, fromFeet.y, fromFeet.z,
                pos.x, pos.y, pos.z,
                goalCenter.x, goalCenter.y, goalCenter.z,
                openSky,
                etherReach,
            )
            val bucket = spatialBucket(floor)
            val prev = candidates[bucket]
            if (prev == null || score < prev.second) {
                candidates[bucket] = Triple(floor, score, openSky)
            }
        }

        for (tc in TikiCoords.all()) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val tx = tc.x + 0.5
            val ty = tc.y + 1.0
            val tz = tc.z + 0.5
            val d1Raw = hypot3(tx - fromFeet.x, ty - fromFeet.y, tz - fromFeet.z)
            if (d1Raw > etherReach + 5.5) continue
            val d2Raw = hypot3(goalCenter.x - tx, goalCenter.y - ty, goalCenter.z - tz)
            if (d2Raw > etherReach + 6.0 || d1Raw + d2Raw > maxEllipsoid + 14.0) continue
            if (!level.isLoaded(tc)) continue
            findStandableNearTiki(level, tc)?.let { considerFloor(it) }
        }
        if (graph != null && !TikiRouteRepairLogic.expired(deadlineNanos)) {
            for (n in graph.nodes()) {
                if (TikiRouteRepairLogic.expired(deadlineNanos)) break
                val d1n = hypot3(n.x - fromFeet.x, n.y - fromFeet.y, n.z - fromFeet.z)
                if (d1n < 4.5 || d1n > etherReach + 2.0) continue
                val d2n = hypot3(goalCenter.x - n.x, goalCenter.y - n.y, goalCenter.z - n.z)
                if (d2n > etherReach + 2.5 || d1n + d2n > maxEllipsoid + 7.0) continue
                val bp = BlockPos.containing(n.x, n.y, n.z)
                if (!level.isLoaded(bp)) continue
                val floor = findSolidFloorAt(level, bp) ?: continue
                if (abs(n.y - (floor.y + 1.0)) <= 2.0) considerFloor(floor)
            }
        }

        val out = HashMap<Long, Triple<BlockPos, Vec3, Double>>()
        for ((floor, score, _) in candidates.values.sortedBy { it.second }.take(16)) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val aim = findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, etherReach) ?: continue
            out[spatialBucket(floor)] = Triple(floor, aim, score)
        }
        if (!TikiRouteRepairLogic.expired(deadlineNanos)) {
            for ((floor, aim) in discoverEtherwarpVantages(level, player, region, fromFeet, goalCenter, etherReach, 14, deadlineNanos = deadlineNanos)) {
                val pos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                val d2 = pos.distanceTo(goalCenter)
                if (d2 > etherReach - 1.0) continue
                val bucket = spatialBucket(floor)
                if (!out.containsKey(bucket)) {
                    val score = TikiLivePlannerLogic.scoreVantageStep(
                        fromFeet.x, fromFeet.y, fromFeet.z,
                        pos.x, pos.y, pos.z,
                        goalCenter.x, goalCenter.y, goalCenter.z,
                        hasOpenSkyAbove(level, floor),
                        etherReach,
                    )
                    out[bucket] = Triple(floor, aim, score)
                }
            }
        }
        // Midpoint-ridge ray fan catches elevated canyon rims/bridges between `fromFeet` and `goalCenter`.
        val midBase = Vec3((fromFeet.x + goalCenter.x) * 0.5, (fromFeet.y + goalCenter.y) * 0.5, (fromFeet.z + goalCenter.z) * 0.5)
        val probe = EtherwarpSim.probe(level)
        val crouchEyeY = fromFeet.y + EtherwarpMath.SNEAK_EYE_HEIGHT
        val halfW = player.bbWidth * 0.5
        for (yOff in doubleArrayOf(0.0, 8.0, 16.0)) {
            if (TikiRouteRepairLogic.expired(deadlineNanos)) break
            val target = midBase.add(0.0, yOff, 0.0)
            val midBearing = Math.toDegrees(atan2(-(target.x - fromFeet.x), target.z - fromFeet.z)).toFloat()
            val flatMid = max(1.0, hypot(target.x - fromFeet.x, target.z - fromFeet.z))
            val midPitch = Mth.clamp(
                Math.toDegrees(-atan2(target.y - crouchEyeY, flatMid)),
                -78.0,
                78.0,
            ).toFloat()
            for (yawOff in floatArrayOf(0f, -14f, 14f, -28f, 28f)) {
                val dir = Vec3.directionFromRotation(midPitch, midBearing + yawOff)
                val trace = EtherwarpMath.trace(probe, fromFeet.x, crouchEyeY, fromFeet.z, dir.x, dir.y, dir.z, etherReach)
                if (!trace.valid || trace.distance < 8.0) continue
                val floor = BlockPos(trace.blockX, trace.blockY, trace.blockZ)
                val land = Vec3(trace.landX, trace.landY, trace.landZ)
                val d2 = land.distanceTo(goalCenter)
                if (d2 > etherReach - 1.0 || trace.distance + d2 > maxEllipsoid) continue
                val bucket = spatialBucket(floor)
                if (out.containsKey(bucket)) continue
                if (!isStandableFloor(level, floor)) continue
                if (region.crossesShut(fromFeet, land, halfW, 1.8)) continue
                val aim = findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, etherReach) ?: continue
                val score = TikiLivePlannerLogic.scoreVantageStep(
                    fromFeet.x, fromFeet.y, fromFeet.z,
                    land.x, land.y, land.z,
                    goalCenter.x, goalCenter.y, goalCenter.z,
                    hasOpenSkyAbove(level, floor),
                    etherReach,
                )
                out[bucket] = Triple(floor, aim, score)
            }
        }
        return out.values.sortedBy { it.third }.take(limit).map { it.first to it.second }
    }

    data class ClimbOutOption(
        val kind: TikiTransitGraph.EdgeKind,
        val floor: BlockPos,
        val aim: Vec3,
        val openSky: Boolean,
        val score: Double,
    )

    /**
     * Cave/pit climb-out fallback for exploration: casts a 360° upward Etherwarp fan plus AOTV ground hops and
     * cave-exit walk anchors to lift the player onto open-sky canyon ridges before any false lobby hop triggers.
     */
    fun discoverClimbOutVantages(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        goalCenter: Vec3,
        etherReach: Double,
        instantReach: Double,
    ): List<ClimbOutOption> {
        val out = HashMap<Long, ClimbOutOption>()
        if (etherReach >= 10.0) {
            val pitches = floatArrayOf(-65f, -50f, -35f, -20f)
            var yaw = 0f
            while (yaw < 360f) {
                for (pitch in pitches) {
                    val dir = Vec3.directionFromRotation(pitch, yaw)
                    val trace = EtherwarpSim.traceFrom(level, fromFeet.x, fromFeet.y, fromFeet.z, EtherwarpMath.SNEAK_EYE_HEIGHT, dir, etherReach)
                    if (!trace.valid || trace.distance < 5.0) continue
                    val floor = BlockPos(trace.blockX, trace.blockY, trace.blockZ)
                    if (floor.y < fromFeet.y + 3.0 || !isStandableFloor(level, floor)) continue
                    val land = Vec3(trace.landX, trace.landY, trace.landZ)
                    if (region.crossesShut(fromFeet, land, player.bbWidth * 0.5, 1.8)) continue
                    val aim = findVisibleEtherAimOnBlock(level, player, region, fromFeet, floor, etherReach) ?: continue
                    val openSky = hasOpenSkyAbove(level, floor)
                    val skyBonus = if (openSky) -40.0 else 0.0
                    val score = skyBonus - (floor.y - fromFeet.y) * 1.4 + land.distanceTo(goalCenter) * 0.25
                    val key = spatialBucket(floor)
                    val prev = out[key]
                    if (prev == null || score < prev.score) {
                        out[key] = ClimbOutOption(TikiTransitGraph.EdgeKind.ETHERWARP, floor, aim, openSky, score)
                    }
                }
                yaw += 30f
            }
        }
        if (instantReach >= 6.0) {
            for ((floor, aim, _) in discoverAotvGroundHops(level, player, region, fromFeet, goalCenter, instantReach, 4)) {
                if (floor.y < fromFeet.y + 3.0) continue
                val openSky = hasOpenSkyAbove(level, floor)
                val land = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                val skyBonus = if (openSky) -30.0 else 0.0
                val score = skyBonus - (floor.y - fromFeet.y) * 1.2 + land.distanceTo(goalCenter) * 0.25 + 6.0
                val key = spatialBucket(floor)
                if (!out.containsKey(key)) {
                    out[key] = ClimbOutOption(TikiTransitGraph.EdgeKind.AOTV_HOP, floor, aim, openSky, score)
                }
            }
        }
        val baseFloor = findSolidFloorAt(level, BlockPos.containing(fromFeet.x, fromFeet.y, fromFeet.z))
        for (walkFloor in discoverLocalWalkAnchors(level, player, fromFeet, goalCenter)) {
            val openSky = hasOpenSkyAbove(level, walkFloor)
            if (!openSky && walkFloor.y < fromFeet.y + 1.0) continue
            if (baseFloor != null && !canQuickWalk(level, player, null, null, baseFloor, walkFloor)) continue
            val land = Vec3(walkFloor.x + 0.5, walkFloor.y + 1.0, walkFloor.z + 0.5)
            val skyBonus = if (openSky) -25.0 else 0.0
            val score = skyBonus - (walkFloor.y - fromFeet.y) + land.distanceTo(goalCenter) * 0.25 + 12.0
            val key = spatialBucket(walkFloor)
            if (!out.containsKey(key)) {
                out[key] = ClimbOutOption(TikiTransitGraph.EdgeKind.WALK, walkFloor, Vec3.ZERO, openSky, score)
            }
        }
        return out.values.sortedBy { it.score }
    }

    /**
     * Discovers single `AOTV_HOP` moves (Instant Transmission + verified vertical drop onto solid ground) that reach
     * elevated cliff tops, cave roofs, or ledges where Etherwarp cannot see a block's top face.
     */
    fun discoverAotvGroundHops(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        goalCenter: Vec3,
        instantReach: Double,
        limit: Int,
    ): List<Triple<BlockPos, Vec3, Double>> {
        val probe = EtherwarpSim.probe(level)
        val bearing = Math.toDegrees(atan2(-(goalCenter.x - fromFeet.x), goalCenter.z - fromFeet.z)).toFloat()
        val eye = fromFeet.add(0.0, player.eyeHeight.toDouble(), 0.0)
        val buckets = HashMap<Long, Pair<Triple<BlockPos, Vec3, Double>, Double>>()
        val startDist = fromFeet.distanceTo(goalCenter)
        val startOpenSky = hasOpenSkyAbove(level, BlockPos.containing(fromFeet.x, fromFeet.y - 0.5, fromFeet.z))

        for (yawOff in AOTV_FAN_YAWS) {
            val yaw = bearing + yawOff
            for (pitch in AOTV_FAN_PITCHES) {
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val trace = InstantTransmission.trace(probe, fromFeet.x, fromFeet.y, fromFeet.z, dir.x, dir.y, dir.z, instantReach, 0.1)
                if (!trace.moved || trace.distance < 6.5) continue
                val end = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(fromFeet, end, player.bbWidth * 0.5, 1.8)) continue
                val floor = findClearGroundBelow(level, end, 9) ?: continue
                if (!isNotTrappedFloor(level, floor)) continue
                if (floor.y < 126 && floor.y < min(fromFeet.y, goalCenter.y) - 6.0) continue
                val landStand = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                if (landStand.distanceTo(fromFeet) < 6.5) continue
                val fall = max(0.0, end.y - (floor.y + 1.0))
                val openSky = hasOpenSkyAbove(level, floor)
                val skyBonus = if (openSky) -9.0 else 0.0
                val climbBonus = -((floor.y - fromFeet.y).coerceIn(0.0, 14.0) * 0.8)
                val newDist = landStand.distanceTo(goalCenter)
                val escapeClimb = !startOpenSky && openSky && floor.y >= fromFeet.y + 3.0 && newDist <= startDist + 6.0
                if (newDist > startDist - 4.0 && !escapeClimb) continue
                val score = newDist + fall * 0.25 + skyBonus + climbBonus
                val aimPoint = eye.add(dir.scale(10.0))
                val bucket = spatialBucket(floor)
                val prev = buckets[bucket]
                if (prev == null || score < prev.second) {
                    buckets[bucket] = Triple(floor, aimPoint, fall) to score
                }
            }
        }
        return buckets.values.sortedBy { it.second }.take(limit).map { it.first }
    }

    /** Finds a single `AOTV_HOP` whose verified vertical drop lands directly on one of [goalFloors] and resists ±2° pitch jitter. */
    fun findAotvHopOntoSet(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        goalFloors: List<BlockPos>,
        instantReach: Double,
    ): Triple<BlockPos, Vec3, Double>? {
        val probe = EtherwarpSim.probe(level)
        val eye = fromFeet.add(0.0, player.eyeHeight.toDouble(), 0.0)
        val goalSet = HashSet<Long>(goalFloors.size * 2).also { s -> goalFloors.forEach { s.add(it.asLong()) } }
        for (gf in goalFloors.take(6)) {
            for (yLift in doubleArrayOf(1.5, 3.0, 5.0, 7.5)) {
                val aimPt = Vec3(gf.x + 0.5, gf.y + yLift, gf.z + 0.5)
                val dir = aimPt.subtract(eye)
                val len = dir.length()
                if (len < 3.5 || len > instantReach + 3.5) continue
                val u = dir.scale(1.0 / len)
                val trace = InstantTransmission.trace(probe, fromFeet.x, fromFeet.y, fromFeet.z, u.x, u.y, u.z, instantReach, 0.1)
                if (!trace.moved || trace.distance < 3.5) continue
                val end = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(fromFeet, end, player.bbWidth * 0.5, 1.8)) continue
                val landFloor = findClearGroundBelow(level, end, 9) ?: continue
                if (landFloor.asLong() !in goalSet) continue

                // Reject fragile hops where a ±2° pitch jitter overshoots off the platform.
                val yaw = Math.toDegrees(atan2(-u.x, u.z)).toFloat()
                val pitch = Math.toDegrees(-asin(Mth.clamp(u.y, -1.0, 1.0))).toFloat()
                var robust = true
                for (dp in floatArrayOf(-2.0f, 2.0f)) {
                    val pDir = Vec3.directionFromRotation(Mth.clamp(pitch + dp, -89f, 89f), yaw)
                    val pTrace = InstantTransmission.trace(probe, fromFeet.x, fromFeet.y, fromFeet.z, pDir.x, pDir.y, pDir.z, instantReach, 0.1)
                    if (!pTrace.moved) {
                        robust = false
                        break
                    }
                    val pFloor = findClearGroundBelow(level, Vec3(pTrace.x, pTrace.y, pTrace.z), 9)
                    if (pFloor == null || hypot((pFloor.x - landFloor.x).toDouble(), (pFloor.z - landFloor.z).toDouble()) > 2.8) {
                        robust = false
                        break
                    }
                }
                if (!robust) continue

                val fall = max(0.0, end.y - (landFloor.y + 1.0))
                return Triple(landFloor, aimPt, fall)
            }
        }
        return null
    }

    /** Discovers nearby walkable standable floors (5-9 blocks out) to step out of caves or around pillars. */
    fun discoverLocalWalkAnchors(
        level: ClientLevel,
        @Suppress("UNUSED_PARAMETER") player: LocalPlayer,
        fromFeet: Vec3,
        goalCenter: Vec3,
    ): List<BlockPos> {
        val base = BlockPos.containing(fromFeet.x, fromFeet.y, fromFeet.z)
        val candidates = ArrayList<Pair<BlockPos, Double>>()
        val angles = doubleArrayOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0)
        val radii = doubleArrayOf(5.0, 9.0)
        for (r in radii) {
            for (deg in angles) {
                val rad = Math.toRadians(deg)
                val px = Mth.floor(fromFeet.x + cos(rad) * r)
                val pz = Mth.floor(fromFeet.z + sin(rad) * r)
                val floor = findSolidFloorAt(level, BlockPos(px, base.y, pz)) ?: continue
                if (abs(floor.y + 1.0 - fromFeet.y) > 3.5) continue
                val pos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                val skyBonus = if (hasOpenSkyAbove(level, floor)) -14.0 else 0.0
                val score = pos.distanceTo(goalCenter) + skyBonus
                candidates.add(floor to score)
            }
        }
        return candidates.sortedBy { it.second }.distinctBy { spatialBucket(it.first) }.take(4).map { it.first }
    }

    /** Discovers safe controlled drops from a high cliff onto lower solid ledges closer to [goalCenter]. */
    fun discoverSafeDrops(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFloor: BlockPos,
        goalCenter: Vec3,
    ): List<BlockPos> {
        val out = ArrayList<Pair<BlockPos, Double>>()
        val bearing = atan2(goalCenter.z - (fromFloor.z + 0.5), goalCenter.x - (fromFloor.x + 0.5))
        for (angOff in doubleArrayOf(0.0, -0.7, 0.7, 1.4, -1.4)) {
            val a = bearing + angOff
            for (step in intArrayOf(2, 3)) {
                val tx = fromFloor.x + Mth.floor(cos(a) * step + 0.5)
                val tz = fromFloor.z + Mth.floor(sin(a) * step + 0.5)
                val dropFloor = findClearGroundBelow(level, Vec3(tx + 0.5, fromFloor.y + 1.0, tz + 0.5), 22) ?: continue
                val drop = fromFloor.y - dropFloor.y
                if (drop !in 3..22) continue
                if (!isSafeFallPath(level, player, region, fromFloor, dropFloor)) continue
                val score = Vec3(dropFloor.x + 0.5, dropFloor.y + 1.0, dropFloor.z + 0.5).distanceTo(goalCenter)
                out.add(dropFloor to score)
            }
        }
        return out.sortedBy { it.second }.distinctBy { spatialBucket(it.first) }.take(2).map { it.first }
    }

    /** Fast local walkability verification using real [Terrain] + budgeted [PathSearch] (or unobstructed collider check). */
    fun canQuickWalk(
        level: ClientLevel,
        player: LocalPlayer,
        terrain: Terrain?,
        sharedConfig: AreaKillerConfig?,
        fromFloor: BlockPos,
        toFloor: BlockPos,
    ): Boolean {
        val fromPos = Vec3(fromFloor.x + 0.5, fromFloor.y + 1.0, fromFloor.z + 0.5)
        val toPos = Vec3(toFloor.x + 0.5, toFloor.y + 1.0, toFloor.z + 0.5)
        val dist = fromPos.distanceTo(toPos)
        if (dist <= 2.2 && abs(fromFloor.y - toFloor.y) <= 1) return true
        if (dist > 22.0 || abs(fromFloor.y - toFloor.y) > 7) return false
        if (terrain != null && sharedConfig != null) {
            val startStand = terrain.standAt(fromFloor.x, fromFloor.y + 1, fromFloor.z) ?: return false
            val search = PathSearch(terrain, startStand, PositionGoal(toFloor.above(), terrain), sharedConfig, 0.5, true)
            val deadlineNs = System.nanoTime() + 3_000_000L
            var status = search.step()
            var steps = 1
            while (status == PathSearch.Status.RUNNING && steps < 10 && System.nanoTime() < deadlineNs) {
                status = search.step()
                steps++
            }
            return status == PathSearch.Status.FOUND && search.path() != null
        }
        return abs(fromFloor.y - toFloor.y) <= 2 && hasWalkableStepBetween(level, player, fromPos, toPos)
    }

    fun isSafeFallPath(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFloor: BlockPos,
        toFloor: BlockPos,
    ): Boolean {
        val start = Vec3(fromFloor.x + 0.5, fromFloor.y + 1.0, fromFloor.z + 0.5)
        val overDrop = Vec3(toFloor.x + 0.5, fromFloor.y + 1.0, toFloor.z + 0.5)
        val end = Vec3(toFloor.x + 0.5, toFloor.y + 1.0, toFloor.z + 0.5)
        if (region.crossesShut(start, overDrop, player.bbWidth * 0.5, 1.8)) return false
        if (region.crossesShut(overDrop, end, player.bbWidth * 0.5, 1.8)) return false
        val eyeStart = start.add(0.0, 0.9, 0.0)
        val eyeOver = overDrop.add(0.0, 0.9, 0.0)
        if (level.clip(ClipContext(eyeStart, eyeOver, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS) {
            return false
        }
        for (y in (toFloor.y + 1)..(fromFloor.y + 2)) {
            val bp = BlockPos(toFloor.x, y, toFloor.z)
            if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty) return false
        }
        return isStandableFloor(level, toFloor)
    }

    // ------------------------------------------------------------------ Floor & geometry utilities

    /**
     * Collects standable floor blocks around [tikiCoord] that have REAL unobstructed line-of-sight (`OUTLINE` + `COLLIDER`)
     * to the Tiki skulls (rejecting cave roofs, behind-wall ledges, and grass-blocked positions).
     * Ranks spots seeing all 3 skulls cleanly AND positioned IN FRONT of the Tiki relative to [approachFrom]
     * (so the camera lands facing the skulls without a 180-deg spin!).
     */
    fun collectTikiFloorCandidates(
        level: ClientLevel,
        player: LocalPlayer,
        tikiCoord: BlockPos,
        approachFrom: Vec3 = player.position(),
        requireSneakLos: Boolean = false,
    ): List<BlockPos> {
        val nowMs = Util.getMillis()
        val base = tikiCoord.above()
        var skullMask = 0
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            if (TikiStacks.isSkull(level, base.above(i))) skullMask = skullMask or (1 shl i)
        }
        val canCache = skullMask != 0 &&
            level.isLoaded(tikiCoord.offset(-5, 0, -5)) &&
            level.isLoaded(tikiCoord.offset(5, 0, -5)) &&
            level.isLoaded(tikiCoord.offset(-5, 0, 5)) &&
            level.isLoaded(tikiCoord.offset(5, 0, 5))
        val cached = if (canCache) {
            TikiFloorCache.getTikiFloors(level, tikiCoord, requireSneakLos, skullMask, player.eyeHeight, nowMs)
        } else {
            null
        }
        val staticEntries = cached ?: run {
            val built = ArrayList<TikiFloorCache.CachedTikiFloor>(32)
            for (dx in -4..4) {
                for (dz in -4..4) {
                    if (dx == 0 && dz == 0) continue
                    val flat = hypot(dx.toDouble(), dz.toDouble())
                    if (flat > 4.35) continue
                    for (dy in -2..2) {
                        val floor = BlockPos(tikiCoord.x + dx, tikiCoord.y + dy, tikiCoord.z + dz)
                        if (!isStandableFloor(level, floor)) continue
                        val standEye = Vec3(floor.x + 0.5, floor.y + 1.0 + player.eyeHeight, floor.z + 0.5)
                        val standVis = TikiLivePlanner.countVisibleSkulls(level, player, standEye, tikiCoord)
                        val visible = if (requireSneakLos) {
                            val sneakEye = Vec3(floor.x + 0.5, floor.y + 1.0 + EtherwarpMath.SNEAK_EYE_HEIGHT, floor.z + 0.5)
                            min(standVis, TikiLivePlanner.countVisibleSkulls(level, player, sneakEye, tikiCoord))
                        } else {
                            standVis
                        }
                        if (visible <= 0) continue
                        val openNeighbors = countOpenFloorNeighbors(level, floor)
                        built.add(TikiFloorCache.CachedTikiFloor(floor, dy, visible, openNeighbors))
                    }
                }
            }
            if (canCache) {
                TikiFloorCache.putTikiFloors(level, tikiCoord, requireSneakLos, skullMask, player.eyeHeight, nowMs, built)
            }
            built
        }

        val out = ArrayList<Pair<BlockPos, Double>>(staticEntries.size)
        for (entry in staticEntries) {
            val score = TikiLivePlannerLogic.scoreTikiLanding(
                approachFrom.x, approachFrom.z,
                tikiCoord.x + 0.5, tikiCoord.z + 0.5,
                entry.floor.x + 0.5, entry.floor.z + 0.5,
                entry.dy,
                entry.visibleSkulls,
                entry.openNeighbors,
            )
            out.add(entry.floor to score)
        }
        val multiVisIdeal = out.filter {
            val f = hypot((it.first.x - tikiCoord.x).toDouble(), (it.first.z - tikiCoord.z).toDouble())
            f in 1.4..3.65 && it.second < 8.5
        }
        val ideal = if (multiVisIdeal.isNotEmpty()) {
            multiVisIdeal
        } else {
            out.filter {
                val f = hypot((it.first.x - tikiCoord.x).toDouble(), (it.first.z - tikiCoord.z).toDouble())
                f in 1.25..3.65
            }
        }
        val pool = when {
            ideal.isNotEmpty() -> ideal
            else -> out.filter {
                val f = hypot((it.first.x - tikiCoord.x).toDouble(), (it.first.z - tikiCoord.z).toDouble())
                f in 1.0..4.15
            }.ifEmpty { out }
        }.sortedBy { it.second }
        val top = pool.take(16)
        if (top.size <= 1) return top.map { it.first }
        val bestScore = top[0].second
        var splitIdx = 1
        while (splitIdx < top.size && splitIdx < 6 && top[splitIdx].second <= bestScore + 3.2) {
            splitIdx++
        }
        val nearTieKeys = top.subList(0, splitIdx).map { it.first.asLong() }
        val orderedNear = TikiLivePlannerLogic.orderLandingCandidatesWithVariation(
            nearTieKeys,
            lastLandingByTiki[tikiCoord.asLong()],
            ThreadLocalRandom.current(),
        )
        val result = ArrayList<BlockPos>(top.size)
        for (key in orderedNear) result.add(BlockPos.of(key))
        for (i in splitIdx until top.size) result.add(top[i].first)
        return result
    }

    fun findSolidFloorAt(level: ClientLevel, around: BlockPos): BlockPos? {
        if (!level.isLoaded(around)) return null
        for (dy in listOf(0, -1, -2, 1, -3, -4, 2, -5, -6)) {
            val pos = around.above(dy)
            if (isStandableFloor(level, pos)) return pos
        }
        return null
    }

    /**
     * Finds a standable floor at or directly adjacent to a Tiki pedestal (since `tikiCoord.above()` holds a skull,
     * [findSolidFloorAt] on the pedestal itself rejects live Tikis; checking neighboring ledge blocks fixes that!).
     */
    fun findStandableNearTiki(level: ClientLevel, tikiCoord: BlockPos): BlockPos? {
        findSolidFloorAt(level, tikiCoord)?.let { return it }
        val offsets = arrayOf(
            2 to 0, -2 to 0, 0 to 2, 0 to -2,
            1 to 1, -1 to -1, 1 to -1, -1 to 1,
        )
        for ((dx, dz) in offsets) {
            findSolidFloorAt(level, BlockPos(tikiCoord.x + dx, tikiCoord.y, tikiCoord.z + dz))?.let { return it }
        }
        return null
    }

    /**
     * True when walking straight from [from] to [to] has clear knee/head collider sightline AND continuous solid
     * non-leaf ground underneath (so short direct walks look toward the Tiki and walk straight without detours).
     */
    fun hasClearGroundWalkLine(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): Boolean {
        val flat = hypot(to.x - from.x, to.z - from.z)
        if (flat > 11.0 || abs(to.y - from.y) > 1.8) return false
        val lowFrom = from.add(0.0, 0.9, 0.0)
        val lowTo = to.add(0.0, 0.9, 0.0)
        if (!sweepClear(level, player, lowFrom, lowTo)) return false
        val highFrom = from.add(0.0, 1.55, 0.0)
        val highTo = to.add(0.0, 1.55, 0.0)
        if (!sweepClear(level, player, highFrom, highTo)) return false
        val steps = ceil(flat).toInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toDouble() / steps.toDouble()
            val sx = from.x + (to.x - from.x) * t
            val sy = from.y + (to.y - from.y) * t
            val sz = from.z + (to.z - from.z) * t
            val g = findClearGroundBelow(level, Vec3(sx, sy + 1.1, sz), 3) ?: return false
            val standY = g.y + 1.0
            if (standY < sy - 1.8 || standY > sy + 1.2) return false
        }
        return true
    }

    /** Traces straight downward from [feet] up to [maxDrop] blocks and returns the first standable solid floor, or null if blocked/void. */
    fun findClearGroundBelow(level: ClientLevel, feet: Vec3, maxDrop: Int): BlockPos? {
        val bx = floor(feet.x).toInt()
        val bz = floor(feet.z).toInt()
        val startY = floor(feet.y + 0.25).toInt()
        val probePos = BlockPos(bx, startY, bz)
        if (!level.isLoaded(probePos)) return null
        for (drop in 0..maxDrop) {
            val feetPos = BlockPos(bx, startY - drop, bz)
            val floorPos = feetPos.below()
            if (isStandableFloor(level, floorPos)) return floorPos
            if (!level.getBlockState(feetPos).getCollisionShape(level, feetPos).isEmpty) return null
        }
        return null
    }

    fun isForbiddenLandingBlock(level: ClientLevel, floor: BlockPos, state: BlockState): Boolean {
        val isLeaves = state.`is`(BlockTags.LEAVES) || state.block is LeavesBlock || state.block is AbstractSkullBlock
        val shape = state.getCollisionShape(level, floor)
        val topY = if (shape.isEmpty) 0.0 else shape.max(Direction.Axis.Y)
        val belowState = if (!isLeaves && topY in 0.001..0.35) level.getBlockState(floor.below()) else null
        val thinOnLeaves = belowState != null && (belowState.`is`(BlockTags.LEAVES) || belowState.block is LeavesBlock)
        return TikiLivePlannerLogic.isForbiddenLandingMaterial(isLeaves, thinOnLeaves)
    }

    fun isStandableFloor(level: ClientLevel, floor: BlockPos): Boolean =
        TikiFloorCache.memoStandable(level, floor, Util.getMillis()) {
            if (!level.isLoaded(floor)) return@memoStandable false
            val state = level.getBlockState(floor)
            if (state.isAir || state.getCollisionShape(level, floor).isEmpty) return@memoStandable false
            if (isForbiddenLandingBlock(level, floor, state)) return@memoStandable false
            val a1 = level.getBlockState(floor.above())
            val a2 = level.getBlockState(floor.above(2))
            if (!a1.getCollisionShape(level, floor.above()).isEmpty || !a2.getCollisionShape(level, floor.above(2)).isEmpty) {
                return@memoStandable false
            }
            a1.fluidState.isEmpty && a2.fluidState.isEmpty
        }

    fun hasOpenSkyAbove(level: ClientLevel, floor: BlockPos): Boolean =
        TikiFloorCache.memoOpenSky(level, floor, Util.getMillis()) {
            for (dy in 2..10) {
                val bp = floor.above(dy)
                if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty) return@memoOpenSky false
            }
            true
        }

    /** True when walking [dist] blocks along [yawDeg] has continuous standable floor with no `>= 2` block cliff drop. */
    fun isSafeGroundStep(level: ClientLevel, player: LocalPlayer, yawDeg: Float, dist: Double = 0.85): Boolean {
        if (!player.onGround()) return false
        val rad = Math.toRadians(yawDeg.toDouble())
        val dx = -sin(rad)
        val dz = cos(rad)
        val curFloorY = floor(player.y - 0.05).toInt()
        for (stepDist in doubleArrayOf(dist * 0.5, dist)) {
            if (stepDist <= 0.05) continue
            val sx = player.x + dx * stepDist
            val sz = player.z + dz * stepDist
            val g = findClearGroundBelow(level, Vec3(sx, player.y + 1.1, sz), 3) ?: return false
            if (!TikiMoveRules.isSafeFloorStepDelta(curFloorY, g.y)) return false
        }
        return true
    }

    private fun hypot3(dx: Double, dy: Double, dz: Double): Double = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)

    /** Counts standable floor neighbors (`0..8`) in a 3x3 ring around [floor] so wide open platforms beat rock pockets. */
    fun countOpenFloorNeighbors(level: ClientLevel, floor: BlockPos): Int {
        var count = 0
        for (dx in -1..1) {
            for (dz in -1..1) {
                if (dx == 0 && dz == 0) continue
                for (dy in -1..1) {
                    if (isStandableFloor(level, BlockPos(floor.x + dx, floor.y + dy, floor.z + dz))) {
                        count++
                        break
                    }
                }
            }
        }
        return count
    }

    /** Rejects isolated 1x1 pits or cramped holes by requiring open sky OR >= 2 adjacent standable floor neighbors. */
    fun isNotTrappedFloor(level: ClientLevel, floor: BlockPos): Boolean {
        if (hasOpenSkyAbove(level, floor)) return true
        var neighbors = 0
        for (dx in -1..1) {
            for (dz in -1..1) {
                if (dx == 0 && dz == 0) continue
                for (dy in -1..1) {
                    if (isStandableFloor(level, BlockPos(floor.x + dx, floor.y + dy, floor.z + dz))) {
                        neighbors++
                        if (neighbors >= 2) return true
                        break
                    }
                }
            }
        }
        return false
    }

    /** True when an airspace waypoint has 4 blocks of headroom and >= 3 clear cardinal sides (open area, not a tight cave). */
    fun isOpenAirWaypoint(level: ClientLevel, pos: BlockPos): Boolean {
        if (!level.isLoaded(pos)) return false
        for (dy in 0..3) {
            val up = pos.above(dy)
            val state = level.getBlockState(up)
            if (!state.getCollisionShape(level, up).isEmpty || !state.fluidState.isEmpty) return false
        }
        var clearSides = 0
        for (dir in Direction.Plane.HORIZONTAL) {
            val side = pos.relative(dir)
            val sideUp = side.above()
            if (level.getBlockState(side).getCollisionShape(level, side).isEmpty &&
                level.getBlockState(sideUp).getCollisionShape(level, sideUp).isEmpty
            ) {
                clearSides++
            }
        }
        return clearSides >= 3
    }

    fun hasSolidCollisionBetween(level: ClientLevel, topFeet: Vec3, botFeet: Vec3): Boolean {
        val bx = floor(topFeet.x).toInt()
        val bz = floor(topFeet.z).toInt()
        val y0 = floor(min(topFeet.y, botFeet.y)).toInt()
        val y1 = floor(max(topFeet.y, botFeet.y) + 1.8).toInt()
        for (y in y0..y1) {
            val bp = BlockPos(bx, y, bz)
            if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty) return true
        }
        return false
    }

    /** True when all three player-width lanes (see [TikiCurveLogic.sweepLanes]) from [a] to [b] hit no collider. */
    private fun sweepClear(level: ClientLevel, player: LocalPlayer, a: Vec3, b: Vec3): Boolean {
        val lanes = TikiCurveLogic.sweepLanes(a.x, a.z, b.x, b.z, 0.3)
        for (i in 0 until 3) {
            val from = Vec3(lanes[i * 4], a.y, lanes[i * 4 + 1])
            val to = Vec3(lanes[i * 4 + 2], b.y, lanes[i * 4 + 3])
            if (level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS) return false
        }
        return true
    }

    /** Straight, player-wide walk line only: an L-shaped corner path is not accepted, the walk moves diagonally. */
    fun hasWalkableStepBetween(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): Boolean {
        val y = max(from.y, to.y) + 0.9
        return sweepClear(level, player, Vec3(from.x, y, from.z), Vec3(to.x, y, to.z))
    }

    fun spatialBucket(floor: BlockPos): Long =
        BlockPos.asLong(Math.floorDiv(floor.x, 4), Math.floorDiv(floor.y, 3), Math.floorDiv(floor.z, 4))
}
