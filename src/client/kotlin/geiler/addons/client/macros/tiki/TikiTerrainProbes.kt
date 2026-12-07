package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.navigation.TeleportCheck
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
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
    private val RAY_YAW_OFFSETS = floatArrayOf(0f, -8f, 8f, -16f, 16f, -26f, 26f, -40f, 40f, -60f, 60f, -90f, 90f, -135f, 135f, 180f)
    private val RAY_PITCHES = floatArrayOf(-45f, -30f, -20f, -12f, -5f, 2f, 10f, 20f)
    private val AOTV_FAN_YAWS = floatArrayOf(0f, -28f, 28f, -60f, 60f)
    private val AOTV_FAN_PITCHES = floatArrayOf(-68f, -48f, -28f, -12f, 2f)
    private val AIM_HEIGHT_OFFSETS = doubleArrayOf(0.72, 0.50, 0.94)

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
     * Multi-face Etherwarp aim finder on [floor]: checks top center, interior vertical heights, top-face insets, and
     * nearest side/bottom faces, verifying every candidate with exact crouch eye height (`1.27`) via [TeleportCheck.warp].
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
        if (dist < 2.2 || dist > etherReach + 1.0) return null

        val landing = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
        val shape = level.getBlockState(floor).getShape(level, floor)
        val topY = if (shape.isEmpty) 1.0 else shape.max(Direction.Axis.Y)

        // 1. Center-column interior heights (fast common case).
        for (yOff in AIM_HEIGHT_OFFSETS) {
            val aim = Vec3(floor.x + 0.5, floor.y + min(topY - 0.02, yOff), floor.z + 0.5)
            if (TeleportCheck.warp(level, player, region, fromPos, TeleportCheck.lookTo(fromPos, aim), etherReach, landing).ok) {
                return aim
            }
        }

        // 2. Nearest side face / underside / top-edge aims when a lip or fence blocks the exact block center.
        val crouchEye = fromPos.add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0)
        val dx = crouchEye.x - (floor.x + 0.5)
        val dz = crouchEye.z - (floor.z + 0.5)
        val sx = if (dx >= 0.0) 0.96 else 0.04
        val sz = if (dz >= 0.0) 0.96 else 0.04
        val facePoints = arrayOf(
            Vec3(floor.x + sx, floor.y + topY * 0.55, floor.z + 0.5),
            Vec3(floor.x + 0.5, floor.y + topY * 0.55, floor.z + sz),
            Vec3(floor.x + 0.5, floor.y + 0.06, floor.z + 0.5),
            Vec3(floor.x + (if (dx >= 0.0) 0.78 else 0.22), floor.y + topY - 0.03, floor.z + 0.5),
            Vec3(floor.x + 0.5, floor.y + topY - 0.03, floor.z + (if (dz >= 0.0) 0.78 else 0.22)),
        )
        for (aim in facePoints) {
            if (TeleportCheck.warp(level, player, region, fromPos, TeleportCheck.lookTo(fromPos, aim), etherReach, landing).ok) {
                return aim
            }
        }
        return null
    }

    // ------------------------------------------------------------------ Stepping-stone discovery helpers

    /**
     * Casts a fast directional ray fan using [EtherwarpSim.traceFrom] to discover green standable Etherwarp vantages
     * (cliff rims, pillars, bridges, cave mouths), spatially deduplicated so A* explores genuinely distinct ledges.
     */
    fun discoverEtherwarpVantages(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        fromFeet: Vec3,
        goalCenter: Vec3,
        etherReach: Double,
        limit: Int,
    ): List<Pair<BlockPos, Vec3>> {
        val bearing = Math.toDegrees(atan2(-(goalCenter.x - fromFeet.x), goalCenter.z - fromFeet.z)).toFloat()
        val buckets = HashMap<Long, Triple<BlockPos, Vec3, Double>>()
        val fromGoalDist = fromFeet.distanceTo(goalCenter)

        for (yawOff in RAY_YAW_OFFSETS) {
            val yaw = bearing + yawOff
            for (pitch in RAY_PITCHES) {
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val trace = EtherwarpSim.traceFrom(level, fromFeet.x, fromFeet.y, fromFeet.z, EtherwarpMath.SNEAK_EYE_HEIGHT, dir, etherReach)
                if (!trace.valid || trace.distance < 6.0) continue
                val floor = BlockPos(trace.blockX, trace.blockY, trace.blockZ)
                if (!isStandableFloor(level, floor)) continue
                val land = Vec3(trace.landX, trace.landY, trace.landZ)
                if (region.crossesShut(fromFeet, land, player.bbWidth * 0.5, 1.8)) continue
                val aim = Vec3(floor.x + 0.5, floor.y + 0.72, floor.z + 0.5)
                val checkDir = TeleportCheck.lookTo(fromFeet, aim)
                val finalAim = if (TeleportCheck.warp(level, player, region, fromFeet, checkDir, etherReach, land).ok) {
                    aim
                } else {
                    val rayAim = fromFeet.add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0).add(dir.scale(trace.distance + 0.05))
                    if (TeleportCheck.warp(level, player, region, fromFeet, TeleportCheck.lookTo(fromFeet, rayAim), etherReach, land).ok) {
                        rayAim
                    } else {
                        continue
                    }
                }
                val openSky = hasOpenSkyAbove(level, floor)
                val newDist = land.distanceTo(goalCenter)
                val totalLeg = fromFeet.distanceTo(land) + newDist
                if (newDist > fromGoalDist + 10.0 && !openSky) continue
                if (totalLeg > fromGoalDist * 1.65 + 22.0 && !openSky) continue
                val score = TikiLivePlannerLogic.scoreVantageStep(
                    fromFeet.x, fromFeet.y, fromFeet.z,
                    land.x, land.y, land.z,
                    goalCenter.x, goalCenter.y, goalCenter.z,
                    openSky,
                )
                val bucket = spatialBucket(floor)
                val prev = buckets[bucket]
                if (prev == null || score < prev.third) {
                    buckets[bucket] = Triple(floor, finalAim, score)
                }
            }
        }
        return buckets.values.sortedBy { it.third }.take(limit).map { it.first to it.second }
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

        for (yawOff in AOTV_FAN_YAWS) {
            val yaw = bearing + yawOff
            for (pitch in AOTV_FAN_PITCHES) {
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val trace = InstantTransmission.trace(probe, fromFeet.x, fromFeet.y, fromFeet.z, dir.x, dir.y, dir.z, instantReach, 0.25)
                if (!trace.moved || trace.distance < 4.5) continue
                val end = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(fromFeet, end, player.bbWidth * 0.5, 1.8)) continue
                val floor = findClearGroundBelow(level, end, 9) ?: continue
                val landStand = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                if (landStand.distanceTo(fromFeet) < 4.0) continue
                val fall = max(0.0, end.y - (floor.y + 1.0))
                val skyBonus = if (hasOpenSkyAbove(level, floor)) -9.0 else 0.0
                val climbBonus = -((floor.y - fromFeet.y).coerceIn(0.0, 14.0) * 0.8)
                val newDist = landStand.distanceTo(goalCenter)
                if (newDist > startDist + 6.0 && climbBonus >= -2.0 && skyBonus == 0.0) continue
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

    /** Finds a single `AOTV_HOP` whose verified vertical drop lands directly on one of [goalFloors]. */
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
                val trace = InstantTransmission.trace(probe, fromFeet.x, fromFeet.y, fromFeet.z, u.x, u.y, u.z, instantReach, 0.25)
                if (!trace.moved || trace.distance < 3.5) continue
                val end = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(fromFeet, end, player.bbWidth * 0.5, 1.8)) continue
                val landFloor = findClearGroundBelow(level, end, 9) ?: continue
                if (landFloor.asLong() in goalSet) {
                    val fall = max(0.0, end.y - (landFloor.y + 1.0))
                    return Triple(landFloor, aimPt, fall)
                }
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
        if (dist > 18.0 || abs(fromFloor.y - toFloor.y) > 7) return false
        if (terrain != null && sharedConfig != null) {
            val startStand = terrain.standAt(fromFloor.x, fromFloor.y + 1, fromFloor.z) ?: return false
            val search = PathSearch(terrain, startStand, PositionGoal(toFloor.above(), terrain), sharedConfig, 0.14, true)
            val status = search.step()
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
    ): List<BlockPos> {
        val out = ArrayList<Pair<BlockPos, Double>>()
        for (dx in -4..4) {
            for (dz in -4..4) {
                if (dx == 0 && dz == 0) continue
                val flat = hypot(dx.toDouble(), dz.toDouble())
                if (flat > 3.85) continue
                for (dy in -2..2) {
                    val floor = BlockPos(tikiCoord.x + dx, tikiCoord.y + dy, tikiCoord.z + dz)
                    if (!isStandableFloor(level, floor)) continue
                    val eye = Vec3(floor.x + 0.5, floor.y + 1.0 + player.eyeHeight, floor.z + 0.5)
                    val visible = TikiLivePlanner.countVisibleSkulls(level, player, eye, tikiCoord)
                    if (visible <= 0) continue
                    val score = TikiLivePlannerLogic.scoreTikiLanding(
                        approachFrom.x, approachFrom.z,
                        tikiCoord.x + 0.5, tikiCoord.z + 0.5,
                        floor.x + 0.5, floor.z + 0.5,
                        dy,
                        visible,
                    )
                    out.add(floor to score)
                }
            }
        }
        out.sortBy { it.second }
        return out.take(16).map { it.first }
    }

    fun findSolidFloorAt(level: ClientLevel, around: BlockPos): BlockPos? {
        if (!level.isLoaded(around)) return null
        for (dy in listOf(0, -1, -2, 1, -3, -4, 2, -5, -6)) {
            val pos = around.above(dy)
            if (isStandableFloor(level, pos)) return pos
        }
        return null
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

    fun isStandableFloor(level: ClientLevel, floor: BlockPos): Boolean {
        if (!level.isLoaded(floor)) return false
        val state = level.getBlockState(floor)
        if (state.isAir || state.getCollisionShape(level, floor).isEmpty) return false
        val a1 = level.getBlockState(floor.above())
        val a2 = level.getBlockState(floor.above(2))
        if (!a1.getCollisionShape(level, floor.above()).isEmpty || !a2.getCollisionShape(level, floor.above(2)).isEmpty) {
            return false
        }
        return a1.fluidState.isEmpty && a2.fluidState.isEmpty
    }

    fun hasOpenSkyAbove(level: ClientLevel, floor: BlockPos): Boolean {
        for (dy in 2..10) {
            val bp = floor.above(dy)
            if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty) return false
        }
        return true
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

    fun hasWalkableStepBetween(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): Boolean {
        val y = max(from.y, to.y) + 0.9
        val a = Vec3(from.x, y, from.z)
        val b = Vec3(to.x, y, to.z)
        if (level.clip(ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS) {
            return true
        }
        val corner1 = Vec3(to.x, y, from.z)
        if (level.clip(ClipContext(a, corner1, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS &&
            level.clip(ClipContext(corner1, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS
        ) {
            return true
        }
        val corner2 = Vec3(from.x, y, to.z)
        return level.clip(ClipContext(a, corner2, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS &&
            level.clip(ClipContext(corner2, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS
    }

    fun spatialBucket(floor: BlockPos): Long =
        BlockPos.asLong(Math.floorDiv(floor.x, 4), Math.floorDiv(floor.y, 3), Math.floorDiv(floor.z, 4))
}
