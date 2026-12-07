package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.tiki.TikiStacks
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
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
 * Pure geometry, Minecraft fall physics, curve simulation, landing verification, failsafe screen-grace, and
 * plan-selection logic for [TikiLivePlanner], free of Minecraft world types so offline checks run it directly.
 */
object TikiLivePlannerLogic {
    private const val GRAVITY = 0.08
    private const val VERTICAL_DRAG = 0.98
    private const val HOP_GRAVITY_TICKS = 3
    private const val MID_AIR_ETHER_HOLD_TICKS = 5

    enum class PlanMode {
        ALREADY_IN_REACH,
        CLOSE_NATURAL,
        DIRECT_ETHERWARP_1,
        DIRECT_ETHERWARP_2,
        MULTI_MODAL_GROUND,
        LIVE_CURVE_AOTV,
        GUIDELINE_CORRIDOR,
    }

    data class ArcCandidate(
        val label: String,
        val samples: List<TikiTransitGraph.CurveSample>,
    )

    data class PlanOption @JvmOverloads constructor(
        val mode: PlanMode,
        val costSeconds: Double,
        val edges: List<TikiTransitGraph.Edge>,
        val targetPos: TikiTransitGraph.Point3 = TikiTransitGraph.Point3(0.0, 0.0, 0.0),
        val label: String = mode.name,
        val distanceBlocks: Double = 0.0,
    )

    data class CurveSimResult(
        val label: String,
        val hops: List<TikiTransitGraph.CurveSample>,
        val finalPoint: TikiTransitGraph.Point3,
        val landsOnGround: Boolean,
        val groundFloor: IntArray? = null,
        val finishEtherFloor: IntArray? = null,
    )

    /**
     * Suppresses menu-open failsafes during the macro's own lobby hop (which opens `LevelLoadingScreen` on `/hub`
     * and `/warp torrhus`), the initial 500 ms ClickGUI close window, and the 2.5 s post-world-change load settle.
     */
    @JvmStatic
    fun shouldIgnoreScreenOpen(
        inLobbyHop: Boolean,
        nowMs: Long,
        sessionStartMs: Long,
        lastWorldChangeMs: Long,
    ): Boolean = inLobbyHop || (nowMs - sessionStartMs < 500L) || (nowMs - lastWorldChangeMs < 2_500L)

    /**
     * Simulates Minecraft vertical fall physics (`vy' = (vy - 0.08) * 0.98`) for [ticks] ticks starting at vertical
     * velocity [initVy], returning the positive downward drop in blocks.
     */
    @JvmStatic
    fun simulateGravityDrop(initVy: Double, ticks: Int): Double {
        if (ticks <= 0) return 0.0
        var y = 0.0
        var vy = initVy
        for (i in 0 until ticks) {
            y += vy
            vy = (vy - GRAVITY) * VERTICAL_DRAG
        }
        return max(0.0, -y)
    }

    /** True when standing position ([x], [y], [z]) is within skull interaction reach and compatible elevation of the target Tiki. */
    @JvmStatic
    fun isArrivalNearTiki(x: Double, y: Double, z: Double, tikiX: Int, tikiY: Int, tikiZ: Int): Boolean {
        if (y > tikiY + 3.2 || y < tikiY - 2.6) return false
        val flat = hypot(x - (tikiX + 0.5), z - (tikiZ + 0.5))
        return flat <= 4.4
    }

    /**
     * Generates 7 canonical quadratic 3D Bezier arcs from [start] to [end] spaced roughly every [stepBlocks] blocks:
     * direct line, low arch (+10), high arch (+22), left bend (-16, +6), right bend (+16, +6),
     * wide left (-28, +14), and wide right (+28, +14).
     */
    @JvmStatic
    fun buildCurveArcs(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        stepBlocks: Double = 12.0,
    ): List<ArcCandidate> = buildArcsForSpecs(start, end, stepBlocks, CANONICAL_ARC_SPECS)

    /** Generates an extended set of 11 Tiki-to-Tiki 3D arcs including steep ridge-clearing arches and tighter side bends. */
    @JvmStatic
    fun buildExtendedCurveArcs(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        stepBlocks: Double = 12.0,
    ): List<ArcCandidate> = buildArcsForSpecs(start, end, stepBlocks, EXTENDED_ARC_SPECS)

    private fun buildArcsForSpecs(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        stepBlocks: Double,
        specs: List<Triple<String, Double, Double>>,
    ): List<ArcCandidate> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dz = end.z - start.z
        val totalDist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0)
        val flat = hypot(dx, dz).coerceAtLeast(0.001)
        val rightX = -dz / flat
        val rightZ = dx / flat

        val midX = (start.x + end.x) * 0.5
        val midY = max(start.y, end.y)
        val midZ = (start.z + end.z) * 0.5
        val scale = (totalDist / 45.0).coerceIn(0.45, 1.45)

        val steps = (totalDist / stepBlocks.coerceAtLeast(6.0)).toInt().coerceIn(2, 12)
        val out = ArrayList<ArcCandidate>(specs.size)
        for ((name, upOffset, latOffset) in specs) {
            val ctrlX = midX + rightX * latOffset * scale
            val ctrlY = midY + upOffset * scale
            val ctrlZ = midZ + rightZ * latOffset * scale
            val pts = ArrayList<TikiTransitGraph.CurveSample>(steps)
            for (i in 1..steps) {
                val t = i.toDouble() / steps.toDouble()
                val inv = 1.0 - t
                val bx = inv * inv * start.x + 2.0 * inv * t * ctrlX + t * t * end.x
                val by = inv * inv * start.y + 2.0 * inv * t * ctrlY + t * t * end.y
                val bz = inv * inv * start.z + 2.0 * inv * t * ctrlZ + t * t * end.z
                pts.add(TikiTransitGraph.CurveSample(bx, by, bz, 0f, 0f, 120L))
            }
            out.add(ArcCandidate(name, pts))
        }
        return out
    }

    /**
     * Pure physics simulation of Tiki-to-Tiki curved Instant Transmission arcs over an [EtherwarpMath.Probe]:
     * accounts for Minecraft gravity drop between consecutive airborne hops AND rejects every arc that does not end
     * either over a verified solid landing floor near [end] OR at a gravity-safe mid-air Etherwarp vantage onto [end].
     */
    @JvmStatic
    fun simulateCurveOverProbe(
        probe: EtherwarpMath.Probe,
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        instantReach: Double,
        canEther: Boolean,
        etherReach: Double,
    ): CurveSimResult? {
        val arcs = buildExtendedCurveArcs(start, end, instantReach)
        val destFloorX = floor(end.x).toInt()
        val destFloorY = floor(end.y - 0.1).toInt()
        val destFloorZ = floor(end.z).toInt()
        val hopDrop = simulateGravityDrop(0.0, HOP_GRAVITY_TICKS)
        val ewDrop = simulateGravityDrop(0.0, MID_AIR_ETHER_HOLD_TICKS)

        var best: CurveSimResult? = null
        var bestScore = Double.POSITIVE_INFINITY

        for (arc in arcs) {
            var curX = start.x
            var curY = start.y
            var curZ = start.z
            var airborne = false
            val hops = ArrayList<TikiTransitGraph.CurveSample>(arc.samples.size)
            var failed = false
            var landedGroundFloor: IntArray? = null
            var finishEther: IntArray? = null

            for (wp in arc.samples) {
                // Model realistic downward drift while turning/clicking between airborne Instant Transmission hops.
                val launchY = if (airborne) curY - hopDrop else curY
                if (airborne && hasSolidBetweenY(probe, curX, curY, launchY, curZ)) {
                    failed = true
                    break
                }
                val dx = wp.x - curX
                val dy = (wp.y + if (airborne) hopDrop else 0.0) - launchY
                val dz = wp.z - curZ
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                if (len < 3.0) continue

                val trace = InstantTransmission.trace(probe, curX, launchY, curZ, dx / len, dy / len, dz / len, instantReach, 0.25)
                if (!trace.moved || trace.distance < 4.0) {
                    failed = true
                    break
                }
                curX = trace.x
                curY = trace.y
                curZ = trace.z
                airborne = true
                hops.add(TikiTransitGraph.CurveSample(curX, curY, curZ, 0f, 0f, 120L))

                // Exit A: direct clean vertical drop onto solid ground right next to `end`.
                val flatToEnd = hypot(curX - end.x, curZ - end.z)
                if (flatToEnd <= 5.5) {
                    val floorY = findProbeGroundBelow(probe, curX, curY, curZ, 12)
                    if (floorY != null && abs(floorY + 1.0 - end.y) <= 3.0) {
                        landedGroundFloor = intArrayOf(floor(curX).toInt(), floorY, floor(curZ).toInt())
                        break
                    }
                }

                // Exit B: gravity-safe mid-air Etherwarp onto `end`'s floor verified at both `curY` and `curY - ewDrop`.
                if (canEther) {
                    val distToEnd = sqrt((curX - end.x) * (curX - end.x) + (curY - end.y) * (curY - end.y) + (curZ - end.z) * (curZ - end.z))
                    if (distToEnd in 5.0..(etherReach - 1.5) && !hasSolidBetweenY(probe, curX, curY, curY - ewDrop, curZ)) {
                        val aimX = destFloorX + 0.5
                        val aimY = destFloorY + 0.72
                        val aimZ = destFloorZ + 0.5
                        val r0 = EtherwarpMath.trace(
                            probe, curX, curY + EtherwarpMath.SNEAK_EYE_HEIGHT, curZ,
                            aimX - curX, aimY - (curY + EtherwarpMath.SNEAK_EYE_HEIGHT), aimZ - curZ, etherReach,
                        )
                        val r1 = EtherwarpMath.trace(
                            probe, curX, curY - ewDrop + EtherwarpMath.SNEAK_EYE_HEIGHT, curZ,
                            aimX - curX, aimY - (curY - ewDrop + EtherwarpMath.SNEAK_EYE_HEIGHT), aimZ - curZ, etherReach,
                        )
                        if (r0.valid && r0.blockX == destFloorX && r0.blockY == destFloorY && r0.blockZ == destFloorZ &&
                            r1.valid && r1.blockX == destFloorX && r1.blockY == destFloorY && r1.blockZ == destFloorZ
                        ) {
                            finishEther = intArrayOf(destFloorX, destFloorY, destFloorZ)
                            break
                        }
                    }
                }
            }

            if (failed || hops.isEmpty()) continue
            if (landedGroundFloor == null && finishEther == null) continue
            val score = hops.size * 0.16 + if (finishEther != null) 0.70 else 0.35
            if (score < bestScore) {
                bestScore = score
                best = CurveSimResult(
                    label = arc.label,
                    hops = hops,
                    finalPoint = TikiTransitGraph.Point3(curX, curY, curZ),
                    landsOnGround = landedGroundFloor != null,
                    groundFloor = landedGroundFloor,
                    finishEtherFloor = finishEther,
                )
            }
        }
        return best
    }

    private fun hasSolidBetweenY(probe: EtherwarpMath.Probe, x: Double, topY: Double, botY: Double, z: Double): Boolean {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        val y0 = floor(min(topY, botY)).toInt()
        val y1 = floor(max(topY, botY) + 1.8).toInt()
        for (cy in y0..y1) {
            if (probe.flags(bx, cy, bz) and EtherwarpMath.OBSTRUCTS != 0) return true
        }
        return false
    }

    private fun findProbeGroundBelow(probe: EtherwarpMath.Probe, x: Double, y: Double, z: Double, maxDrop: Int): Int? {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        val startY = floor(y + 0.2).toInt()
        for (drop in 0..maxDrop) {
            val feetY = startY - drop
            val floorY = feetY - 1
            val solid = probe.flags(bx, floorY, bz) and EtherwarpMath.OBSTRUCTS != 0
            val free1 = probe.flags(bx, feetY, bz) and EtherwarpMath.OBSTRUCTS == 0
            val free2 = probe.flags(bx, feetY + 1, bz) and EtherwarpMath.OBSTRUCTS == 0
            if (solid && free1 && free2) return floorY
            if (!free1) return null
        }
        return null
    }

    /**
     * Scores a standable landing floor beside a Tiki relative to the approach origin (`approachX`, `approachZ`):
     * strongly prefers landing IN FRONT of the Tiki (aligned with approach vector -> ~0 deg post-landing turn)
     * rather than overshooting BEHIND the Tiki (which forces a 180 deg turn-around).
     */
    @JvmStatic
    fun scoreTikiLanding(
        approachX: Double,
        approachZ: Double,
        tikiX: Double,
        tikiZ: Double,
        floorX: Double,
        floorZ: Double,
        dy: Int,
        visibleSkulls: Int,
    ): Double {
        val flatToTiki = hypot(floorX - tikiX, floorZ - tikiZ)
        val sightPenalty = (TikiStacks.STACK_HEIGHT - visibleSkulls.coerceIn(0, TikiStacks.STACK_HEIGHT)) * 4.5
        val standoffPenalty = abs(flatToTiki - 2.4) + abs(dy) * 0.9

        val appDx = tikiX - approachX
        val appDz = tikiZ - approachZ
        val appLen = hypot(appDx, appDz)
        val lookDx = tikiX - floorX
        val lookDz = tikiZ - floorZ
        val lookLen = hypot(lookDx, lookDz)
        val turnPenalty = if (appLen > 1.0 && lookLen > 0.25) {
            val dot = ((appDx * lookDx + appDz * lookDz) / (appLen * lookLen)).coerceIn(-1.0, 1.0)
            // +1.0 (in front of Tiki) -> 0.0 penalty; 0.0 (side) -> 3.2; -1.0 (behind Tiki, 180 deg spin) -> 6.4!
            (1.0 - dot) * 3.2
        } else {
            0.0
        }
        return sightPenalty + turnPenalty + standoffPenalty
    }

    /**
     * Applies sneak/setup overhead to tiny close-range Etherwarps (< 10-13.5 blocks) so walking, dropping off a ledge,
     * or a quick standing AOTV hop naturally beats crouching for a 7-block Etherwarp!
     */
    @JvmStatic
    @JvmOverloads
    fun etherwarpEffectiveCost(distBlocks: Double, baseCost: Double = 0.55): Double = when {
        distBlocks < 10.0 -> baseCost + 0.65
        distBlocks < 13.5 -> baseCost + 0.30
        else -> baseCost
    }

    /**
     * Picks the best travel plan balancing travel time, proximity (preferring genuinely closer Tikis over distant ones
     * of similar hop count), and reliability (close natural walk/fall/AOTV beat tiny Etherwarps; grounded 1-hop &
     * multi-modal plans beat equal-cost mid-air curves).
     */
    @JvmStatic
    fun pickBest(options: List<PlanOption>): PlanOption? {
        if (options.isEmpty()) return null
        options.firstOrNull { it.mode == PlanMode.ALREADY_IN_REACH }?.let { return it }
        return options.minByOrNull { opt ->
            val modeBonus = when (opt.mode) {
                PlanMode.ALREADY_IN_REACH -> -10.0
                PlanMode.CLOSE_NATURAL -> -0.45
                PlanMode.DIRECT_ETHERWARP_1 -> -0.35
                PlanMode.MULTI_MODAL_GROUND -> -0.22
                PlanMode.DIRECT_ETHERWARP_2 -> -0.18
                PlanMode.LIVE_CURVE_AOTV -> 0.0
                PlanMode.GUIDELINE_CORRIDOR -> 0.10
            }
            opt.costSeconds + opt.distanceBlocks * 0.02 + modeBonus
        }
    }

    /**
     * Verifies whether an Etherwarp actually landed near the intended destination rather than merely falling vertically
     * with gravity while waiting for the teleport packet.
     */
    @JvmStatic
    fun isEtherwarpLanded(
        fromX: Double,
        fromY: Double,
        fromZ: Double,
        curX: Double,
        curY: Double,
        curZ: Double,
        destX: Double,
        destY: Double,
        destZ: Double,
    ): Boolean {
        val moved3d = sqrt((curX - fromX) * (curX - fromX) + (curY - fromY) * (curY - fromY) + (curZ - fromZ) * (curZ - fromZ))
        if (moved3d < 2.0) return false
        val errToDest = sqrt((curX - destX) * (curX - destX) + (curY - destY) * (curY - destY) + (curZ - destZ) * (curZ - destZ))
        if (errToDest <= 5.5) return true
        val startToDest = sqrt((fromX - destX) * (fromX - destX) + (fromY - destY) * (fromY - destY) + (fromZ - destZ) * (fromZ - destZ))
        val movedFlat = hypot(curX - fromX, curZ - fromZ)
        return movedFlat >= 3.5 && errToDest < startToDest * 0.45
    }

    /** True once the player has actually departed the pre-click spot by >= 2.0 blocks (confirming the server processed the TP). */
    @JvmStatic
    fun hasTeleportDeparted(fromX: Double, fromY: Double, fromZ: Double, curX: Double, curY: Double, curZ: Double): Boolean {
        val dx = curX - fromX
        val dy = curY - fromY
        val dz = curZ - fromZ
        return dx * dx + dy * dy + dz * dz >= 4.0
    }

    /** True when a teleport click appears eaten by server lag (motionless after >= 10 ticks, at most 1 retry). */
    @JvmStatic
    fun shouldRetryLaggedTeleport(waitTicks: Int, retriesUsed: Int, movedBlocks: Double): Boolean =
        retriesUsed < 1 && waitTicks >= 10 && movedBlocks < 0.85

    /**
     * Detour-aware & elevation-aware score for a candidate stepping-stone floor (`mid`) between `from` and `goal`:
     * lower is better. Penalizes wide sideways doglegs (`dist(from, mid) * 0.55 + dist(mid, goal)`) and diving down
     * into deep canyon pits (`midY < min(fromY, goalY) - 8`), while rewarding open-sky ridges.
     */
    @JvmStatic
    fun scoreVantageStep(
        fromX: Double, fromY: Double, fromZ: Double,
        midX: Double, midY: Double, midZ: Double,
        goalX: Double, goalY: Double, goalZ: Double,
        openSky: Boolean,
    ): Double {
        val dFromMid = sqrt((midX - fromX) * (midX - fromX) + (midY - fromY) * (midY - fromY) + (midZ - fromZ) * (midZ - fromZ))
        val dMidGoal = sqrt((goalX - midX) * (goalX - midX) + (goalY - midY) * (goalY - midY) + (goalZ - midZ) * (goalZ - midZ))
        val refLowY = min(fromY, goalY)
        val pitDrop = max(0.0, refLowY - 6.0 - midY)
        val pitPenalty = pitDrop * 2.2
        val skyBonus = if (openSky) -8.0 else 0.0
        val ridgeBonus = -((midY - refLowY).coerceIn(0.0, 16.0) * 0.35)
        return dFromMid * 0.55 + dMidGoal + pitPenalty + skyBonus + ridgeBonus
    }

    /**
     * Natural combat standoff rule: when hitting cleanly, stand naturally in melee reach (<= 3.15 blocks) instead of
     * walking into the Tiki's hitbox. If crosshair misses persist for >= 4 ticks (`missedHitTicks`), override standoff
     * and step cleanly inside vanilla pick range (<= 2.15 blocks) so hits always register!
     */
    @JvmStatic
    @JvmOverloads
    fun shouldStepCloserInCombat(inMeleeRange: Boolean, distanceToMob: Double, missedHitTicks: Int = 0): Boolean {
        if (missedHitTicks >= 4) return distanceToMob > 2.15
        if (inMeleeRange && distanceToMob <= 3.15) return false
        return distanceToMob > 2.85 || !inMeleeRange
    }

    private val CANONICAL_ARC_SPECS = listOf(
        Triple("direct", 2.0, 0.0),
        Triple("arch_low", 10.0, 0.0),
        Triple("arch_high", 22.0, 0.0),
        Triple("curve_left", 6.0, -16.0),
        Triple("curve_right", 6.0, 16.0),
        Triple("curve_wide_left", 14.0, -28.0),
        Triple("curve_wide_right", 14.0, 28.0),
    )

    private val EXTENDED_ARC_SPECS = CANONICAL_ARC_SPECS + listOf(
        Triple("arch_steep", 32.0, 0.0),
        Triple("curve_tight_left", 4.0, -9.0),
        Triple("curve_tight_right", 4.0, 9.0),
        Triple("curve_high_left", 24.0, -18.0),
        Triple("curve_high_right", 24.0, 18.0),
    )
}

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
    private const val ETHER_1_COST = 0.55
    private const val AOTV_HOP_COST = 0.45
    private const val CURVE_HOP_COST = 0.16
    private const val SYNTHETIC_NODE_BASE = -1000
    private const val MAX_SEARCH_EXPANSIONS = 16
    private const val MAX_SEARCH_DEPTH = 4
    private const val MAX_SEARCH_MS = 9L

    data class LivePlan(
        val option: TikiLivePlannerLogic.PlanOption,
        val syntheticNodes: Map<Int, TikiTransitGraph.Node>,
    )

    // ------------------------------------------------------------------ Skull LOS & sidestepping

    /**
     * True only when the player is at a compatible elevation (never standing on a cave roof above the Tiki) AND
     * has unobstructed block line-of-sight (`OUTLINE` + no solid `COLLIDER` wall in between) to at least one skull.
     */
    fun canReachTikiSkulls(level: ClientLevel, player: LocalPlayer, tikiCoord: BlockPos): Boolean {
        if (player.y > tikiCoord.y + 3.2 || player.y < tikiCoord.y - 2.6) return false
        return countVisibleSkulls(level, player, player.eyePosition, tikiCoord) > 0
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
    ): LivePlan? {
        val fromPos = player.position()
        if (canReachTikiSkulls(level, player, tikiCoord)) {
            return LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH,
                    0.0,
                    emptyList(),
                    TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                    "in-reach",
                    0.0,
                ),
                emptyMap(),
            )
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
        val options = ArrayList<LivePlan>(4)

        // Tier 1a: Direct 1-hop Etherwarp straight onto a front-side LOS-verified goal floor (penalized when < 13.5m
        // so walking, dropping off a cliff, or a quick standing AOTV hop wins naturally at close range!).
        if (params.canEther && dist <= params.etherReach + 4.5) {
            TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, fromPos, goalFloors, params.etherReach)?.let { (floor, aim) ->
                val ewCost = TikiLivePlannerLogic.etherwarpEffectiveCost(dist, ETHER_1_COST)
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

        // Tier 1b: Verified short ground walk (preferred over crouching for tiny <10m Etherwarps!).
        if (dist <= 18.0 && player.onGround()) {
            findVerifiedWalkToGoal(level, player, terrain, sharedConfig, fromPos, goalFloors, tikiCoord, dist)?.let { options.add(it) }
        }

        // Tier 1c: Direct controlled cliff fall onto a goal floor directly below (walk off ledge instead of Etherwarping down!).
        findDirectFallToGoal(level, player, region, fromPos, goalFloors, tikiCoord, dist)?.let { options.add(it) }

        // Tier 1d: Direct single standing AOTV_HOP landing cleanly on a front-side goal floor (great for 6-15m gaps/ledges!).
        if (params.canInstant && dist in 5.5..(params.instantReach + 4.5)) {
            findDirectAotvHopToGoal(level, player, region, fromPos, goalFloors, tikiCoord, params.instantReach, dist)?.let { options.add(it) }
        }

        // Fast short-circuit ONLY when a medium/long (>15m) direct 1-hop Etherwarp OR a crisp close natural move is available
        // — at close range (<=15m), always compare Walk vs Fall vs AOTV_HOP vs Etherwarp fairly via pickBest!
        if (options.isNotEmpty()) {
            val bestTier1 = TikiLivePlannerLogic.pickBest(options.map { it.option })
            val winner = options.firstOrNull { it.option === bestTier1 }
            if (winner != null && (winner.option.mode == TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL ||
                    (winner.option.mode == TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1 && dist > 15.0))
            ) {
                return winner
            }
        }

        // Tier 2: Unified physics-verified multi-modal A* (WALK + FALL + ETHERWARP + AOTV_HOP + recorded hints).
        searchMultiModal(
            level = level,
            player = player,
            region = region,
            terrain = terrain,
            sharedConfig = sharedConfig,
            graph = graph,
            fromPos = fromPos,
            goalFloors = goalFloors,
            tikiCoord = tikiCoord,
            goalCenter = tikiCenter,
            params = params,
            totalDist = dist,
        )?.let { options.add(it) }

        // Tier 3: Gravity-simulated Tiki-to-Tiki curved AOTV ending strictly on a goal floor or gravity-safe mid-air Etherwarp!
        if (params.canInstant && dist in 9.0..125.0) {
            planPhysicsCurvedAotv(
                level = level,
                player = player,
                region = region,
                terrain = terrain,
                sharedConfig = sharedConfig,
                graph = graph,
                fromPos = fromPos,
                tikiCoord = tikiCoord,
                goalFloors = goalFloors,
                params = params,
                totalDist = dist,
            )?.let { options.add(it) }
        }

        // Tier 4: Strict recorded corridor — ONLY if the recorded graph has an exact node for THIS target Tiki!
        if (graph != null && graph.nodes().isNotEmpty()) {
            planStrictRecordedCorridor(level, player, region, graph, fromPos, tikiCoord, goalFloors, params, dist)?.let { options.add(it) }
        }

        val bestOption = TikiLivePlannerLogic.pickBest(options.map { it.option }) ?: return null
        return options.firstOrNull { it.option === bestOption }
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
    ): LivePlan? = planToExplore(level, player, region, graph, listOf(destCoord), params, sharedConfig)

    /**
     * Plans a complete, physics-verified route from [player]'s current position onto a **REAL LOADED SOLID VANTAGE FLOOR**
     * significantly closer to [unseenCoords] so the next chunks load cleanly without ever terminating in mid-air.
     */
    fun planToExplore(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        unseenCoords: List<BlockPos>,
        params: TikiCurveRunner.TravelParams,
        sharedConfig: AreaKillerConfig? = null,
    ): LivePlan? {
        if (unseenCoords.isEmpty()) return null
        val fromPos = player.position()
        val terrain = sharedConfig?.let { Terrain(level, player, it, region) }

        // Try top unseen targets until we find a verified route onto a real loaded solid vantage floor.
        val primary = unseenCoords.first()
        val goalCenter = Vec3(primary.x + 0.5, primary.y + 1.5, primary.z + 0.5)
        val startDist = fromPos.distanceTo(goalCenter)

        val vantageSet = LinkedHashSet<BlockPos>()

        // Source 1: Loaded Tiki spots closer to the unseen target.
        for (coord in TikiCoords.all()) {
            if (!level.isLoaded(coord)) continue
            val cPos = Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5)
            if (cPos.distanceTo(fromPos) < 10.0) continue
            if (cPos.distanceTo(goalCenter) + 8.0 < startDist) {
                findSolidFloorAt(level, coord)?.let { vantageSet.add(it) }
            }
        }

        // Source 2: Loaded grounded recorded graph nodes closer to the unseen target.
        if (graph != null) {
            for (n in graph.nodes()) {
                val bp = BlockPos.containing(n.x, n.y, n.z)
                if (!level.isLoaded(bp)) continue
                val nPos = Vec3(n.x, n.y, n.z)
                if (nPos.distanceTo(fromPos) < 10.0) continue
                if (nPos.distanceTo(goalCenter) + 8.0 < startDist) {
                    findSolidFloorAt(level, bp)?.let { floor ->
                        if (abs(n.y - (floor.y + 1.0)) <= 2.0) vantageSet.add(floor)
                    }
                }
            }
        }

        // Source 3: Ray-cast green Etherwarp landings in the direction of the unseen target (preferring HIGH open-sky ridges!).
        if (params.canEther) {
            for ((floor, _) in TikiTerrainProbes.discoverEtherwarpVantages(level, player, region, fromPos, goalCenter, params.etherReach, 12)) {
                val lp = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                if (lp.distanceTo(goalCenter) + 8.0 < startDist || lp.distanceTo(fromPos) >= 18.0) {
                    vantageSet.add(floor)
                }
            }
        }

        // Source 4: If we are stuck inside a cave with no direct sightline yet, add cave-exit / open-sky floors nearby!
        if (vantageSet.isEmpty()) {
            for (walkFloor in TikiTerrainProbes.discoverLocalWalkAnchors(level, player, fromPos, goalCenter)) {
                vantageSet.add(walkFloor)
            }
        }

        // Strongly prefer elevated open-sky canyon rims/ridges (y >= 132) that reveal many Tiki spots in one jump,
        // and heavily penalize diving down into deep canyon pits (y < 122)!
        val rankedVantages = vantageSet.sortedBy { floor ->
            val v = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
            val openSky = TikiTerrainProbes.hasOpenSkyAbove(level, floor)
            val skyBonus = if (openSky) -18.0 else 0.0
            val pitPenalty = if (floor.y < 124) (124 - floor.y) * 3.0 else 0.0
            val ridgeBonus = -((floor.y - 130).coerceIn(0, 26) * 0.75)
            val progressBonus = -(startDist - v.distanceTo(goalCenter)).coerceIn(-10.0, 58.0) * 0.45
            v.distanceTo(goalCenter) + skyBonus + pitPenalty + ridgeBonus + progressBonus
        }.take(16)

        if (rankedVantages.isEmpty()) return null

        // Direct 1-hop Etherwarp to the highest-ranked visible vantage floor.
        if (params.canEther) {
            for (floor in rankedVantages) {
                val aim = findVisibleEtherAimOnBlock(level, player, region, fromPos, floor, params.etherReach) ?: continue
                val vPos = Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5)
                val synId = SYNTHETIC_NODE_BASE - 50
                val node = junctionNode(synId, floor)
                val edge = etherEdge(-50, -1, synId, floor, aim, ETHER_1_COST)
                return LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1,
                        ETHER_1_COST,
                        listOf(edge),
                        TikiTransitGraph.Point3(node.x, node.y, node.z),
                        "explore-ew1",
                        fromPos.distanceTo(vPos),
                    ),
                    mapOf(synId to node),
                )
            }
        }

        // Multi-modal A* to reach any loaded solid vantage floor (can walk out of a cave, AOTV onto a ledge, then Etherwarp!).
        return searchMultiModal(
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
            params = params,
            totalDist = startDist,
        )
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
    ): LivePlan? {
        val startFloor = findSolidFloorAt(level, BlockPos.containing(fromPos.x, fromPos.y, fromPos.z)) ?: return null
        val goalSet = HashSet<Long>(goalFloors.size * 2)
        for (gf in goalFloors) goalSet.add(gf.asLong())
        val deadline = Util.getMillis() + MAX_SEARCH_MS

        val open = PriorityQueue<SearchNode>(compareBy { it.f })
        val bestG = HashMap<Long, Double>()
        val closedBuckets = HashSet<Long>()

        val h0 = heuristicSeconds(startFloor, goalCenter)
        val root = SearchNode(startFloor, 0.0, h0, 0, null, null)
        open.add(root)
        bestG[startFloor.asLong()] = 0.0

        var expansions = 0
        var bestGoalNode: SearchNode? = null
        var bestGoalCost = Double.POSITIVE_INFINITY

        while (open.isNotEmpty() && expansions < MAX_SEARCH_EXPANSIONS && Util.getMillis() < deadline) {
            val cur = open.poll()
            if (cur.g >= bestGoalCost) break
            val curKey = cur.floor.asLong()
            if (cur.g > (bestG[curKey] ?: Double.POSITIVE_INFINITY) + 1.0E-6) continue

            if (curKey in goalSet && cur.depth > 0) {
                bestGoalCost = cur.g
                bestGoalNode = cur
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
            if (params.canEther && distToGoal <= params.etherReach + 5.0) {
                TikiTerrainProbes.findEtherwarpLandingFromSet(level, player, region, curFeet, orientedGoals, params.etherReach)?.let { (gf, aim) ->
                    val stepCost = TikiLivePlannerLogic.etherwarpEffectiveCost(distToGoal, ETHER_1_COST) + 0.08
                    val ng = cur.g + stepCost
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, gf, stepCost, aim = aim),
                        )
                    }
                }
            }

            // Direct cave/ledge WALK finish from `cur` to the nearest goalFloor (solves Etherwarp-to-cave-mouth -> Walk-to-Tiki!).
            if (distToGoal <= 16.0 && cur.g + distToGoal / 4.5 < bestGoalCost) {
                val nearestGf = goalFloors.minByOrNull { curFeet.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) }
                if (nearestGf != null && TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, cur.floor, nearestGf)) {
                    val walkDist = curFeet.distanceTo(Vec3(nearestGf.x + 0.5, nearestGf.y + 1.0, nearestGf.z + 0.5))
                    val stepCost = max(0.35, walkDist / 4.6)
                    val ng = cur.g + stepCost
                    if (ng < bestGoalCost) {
                        bestGoalCost = ng
                        bestGoalNode = SearchNode(
                            nearestGf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.WALK, cur.floor, nearestGf, stepCost),
                        )
                    }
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
                        bestGoalNode = SearchNode(
                            gf, ng, ng, cur.depth + 1, cur,
                            SearchStep(TikiTransitGraph.EdgeKind.AOTV_HOP, cur.floor, gf, stepCost, aim = aim),
                        )
                    }
                }
            }

            if (cur.depth >= MAX_SEARCH_DEPTH - 1) continue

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

            // 2a. Local WALK steps (cave exits / stepping past a rock lip or tree trunk so Etherwarp opens up!).
            if (cur.depth <= 1) {
                for (walkTarget in TikiTerrainProbes.discoverLocalWalkAnchors(level, player, curFeet, goalCenter)) {
                    if (walkTarget == cur.floor) continue
                    val d = curFeet.distanceTo(Vec3(walkTarget.x + 0.5, walkTarget.y + 1.0, walkTarget.z + 0.5))
                    if (TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, cur.floor, walkTarget)) {
                        push(SearchStep(TikiTransitGraph.EdgeKind.WALK, cur.floor, walkTarget, max(0.45, d / 4.4)))
                    }
                }
            }

            // 2b. Directional Etherwarp ray-fan + corridor Tiki-ledge hints (detour-aware & pit-avoiding!).
            if (params.canEther) {
                for ((floor, aim) in TikiTerrainProbes.discoverEtherwarpVantages(level, player, region, curFeet, goalCenter, params.etherReach, 7)) {
                    val hopDist = curFeet.distanceTo(Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5))
                    val pitPen = if (floor.y < min(curFeet.y, goalCenter.y) - 8.0) 0.45 else 0.0
                    push(SearchStep(TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor, ETHER_1_COST + 0.08 + hopDist * 0.004 + pitPen, aim = aim))
                }
                // Known Torrhus Tiki ledges sit on the best canyon sightlines: test ones along the direct corridor!
                var tikiSteppingStones = 0
                for (tc in TikiCoords.all()) {
                    if (tikiSteppingStones >= 4) break
                    if (!level.isLoaded(tc)) continue
                    val tcVec = Vec3(tc.x + 0.5, tc.y + 1.0, tc.z + 0.5)
                    val d1 = curFeet.distanceTo(tcVec)
                    if (d1 !in 8.0..(params.etherReach - 1.5)) continue
                    val d2 = tcVec.distanceTo(goalCenter)
                    if (d1 + d2 > distToGoal * 1.35 + 12.0 || d2 + 5.0 >= distToGoal) continue
                    val floor = findSolidFloorAt(level, tc) ?: continue
                    val aim = findVisibleEtherAimOnBlock(level, player, region, curFeet, floor, params.etherReach) ?: continue
                    push(SearchStep(TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor, ETHER_1_COST + 0.06 + d1 * 0.004, aim = aim))
                    tikiSteppingStones++
                }
            }

            // 2c. Upward/lateral AOTV_HOP onto ledges/roofs (climbs overhangs where Etherwarp cannot see top faces!).
            if (params.canInstant && cur.depth <= 1) {
                for ((floor, aim, fall) in TikiTerrainProbes.discoverAotvGroundHops(level, player, region, curFeet, goalCenter, params.instantReach, 3)) {
                    push(SearchStep(TikiTransitGraph.EdgeKind.AOTV_HOP, cur.floor, floor, AOTV_HOP_COST + 0.22 + fall * 0.06, aim = aim))
                }
            }

            // 2d. Controlled cliff FALL steps when above the goal.
            if (cur.floor.y > goalCenter.y + 3.0) {
                for (dropFloor in TikiTerrainProbes.discoverSafeDrops(level, player, region, cur.floor, goalCenter)) {
                    val drop = cur.floor.y - dropFloor.y
                    push(SearchStep(TikiTransitGraph.EdgeKind.FALL, cur.floor, dropFloor, 0.30 + sqrt(2.0 * drop / 20.0)))
                }
            }

            // 2e. Live-verified recorded graph hints (grounded graph nodes visible by Etherwarp from `cur`).
            if (graph != null && params.canEther && cur.depth <= 1) {
                var hints = 0
                for (n in graph.nodes()) {
                    if (hints >= 3) break
                    val nPos = Vec3(n.x, n.y, n.z)
                    val dFromCur = curFeet.distanceTo(nPos)
                    if (dFromCur !in 8.0..(params.etherReach - 1.5)) continue
                    if (nPos.distanceTo(goalCenter) + 6.0 >= distToGoal) continue
                    val floor = findSolidFloorAt(level, BlockPos.containing(n.x, n.y, n.z)) ?: continue
                    if (abs(n.y - (floor.y + 1.0)) > 2.0) continue
                    val aim = findVisibleEtherAimOnBlock(level, player, region, curFeet, floor, params.etherReach) ?: continue
                    push(SearchStep(TikiTransitGraph.EdgeKind.ETHERWARP, cur.floor, floor, ETHER_1_COST + 0.10, aim = aim))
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
        if (steps.isEmpty()) return null

        val edges = ArrayList<TikiTransitGraph.Edge>(steps.size)
        val synNodes = HashMap<Int, TikiTransitGraph.Node>(steps.size + 1)
        var prevNodeId = -1
        for (i in steps.indices) {
            val s = steps[i]
            val isLast = i == steps.lastIndex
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

        val kindTag = steps.joinToString("+") {
            when (it.kind) {
                TikiTransitGraph.EdgeKind.ETHERWARP -> "ew"
                TikiTransitGraph.EdgeKind.WALK -> "walk"
                TikiTransitGraph.EdgeKind.AOTV_HOP -> "aotv"
                TikiTransitGraph.EdgeKind.FALL -> "fall"
                TikiTransitGraph.EdgeKind.AOTV_CHAIN -> "curve"
            }
        }
        val finalNode = synNodes[prevNodeId]!!
        val mode = when {
            steps.size == 1 && steps[0].kind == TikiTransitGraph.EdgeKind.ETHERWARP -> TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1
            steps.size == 2 && steps.all { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP } -> TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2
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

    // ------------------------------------------------------------------ Tier 3: Physics-simulated Tiki-to-Tiki curved AOTV

    private fun planPhysicsCurvedAotv(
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
    ): LivePlan? {
        val targetFloor = goalFloors.firstOrNull() ?: return null
        val targetStand = Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5)
        val arcs = ArrayList<TikiLivePlannerLogic.ArcCandidate>(14)

        // Include any recorded Tiki-to-Tiki AOTV_CHAIN curve starting near `fromPos` toward `tikiCoord` first!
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

        arcs.addAll(
            TikiLivePlannerLogic.buildExtendedCurveArcs(
                TikiTransitGraph.Point3(fromPos.x, fromPos.y, fromPos.z),
                TikiTransitGraph.Point3(targetStand.x, targetStand.y, targetStand.z),
                params.instantReach,
            ),
        )

        val probe = EtherwarpSim.probe(level)
        val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 3)
        val goalSet = HashSet<Long>(goalFloors.size * 2).also { set -> goalFloors.forEach { set.add(it.asLong()) } }

        var bestPlan: LivePlan? = null
        var bestCost = Double.POSITIVE_INFINITY

        for (arc in arcs) {
            var cur = fromPos
            var airborne = !player.onGround()
            val simSamples = ArrayList<TikiTransitGraph.CurveSample>(arc.samples.size)
            var finishEther: Pair<BlockPos, Vec3>? = null
            var landedFloor: BlockPos? = null
            var finalWalkFloor: BlockPos? = null
            var failed = false

            for (wp in arc.samples) {
                val launch = if (airborne) cur.add(0.0, -hopDrop, 0.0) else cur
                if (airborne && TikiTerrainProbes.hasSolidCollisionBetween(level, cur, launch)) {
                    failed = true
                    break
                }
                val aimPt = Vec3(wp.x, wp.y + if (airborne) hopDrop else 0.0, wp.z)
                val delta = aimPt.subtract(launch)
                val len = delta.length()
                if (len < 3.0) continue
                val dir = delta.scale(1.0 / len)
                val trace = InstantTransmission.trace(probe, launch.x, launch.y, launch.z, dir.x, dir.y, dir.z, params.instantReach, 0.25)
                if (!trace.moved || trace.distance < 4.5) {
                    failed = true
                    break
                }
                val next = Vec3(trace.x, trace.y, trace.z)
                if (region.crossesShut(launch, next, player.bbWidth * 0.5, 1.8)) {
                    failed = true
                    break
                }
                simSamples.add(TikiTransitGraph.CurveSample(next.x, next.y, next.z, 0f, 0f, 115L))
                cur = next
                airborne = true

                // Exit A: Direct safe vertical drop onto a goalFloor OR a walkable floor within 7 blocks of a goalFloor!
                val dropFloor = findClearGroundBelow(level, cur, 12)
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

                // Exit B: Gravity-safe mid-air Etherwarp directly onto a LOS-verified goalFloor!
                if (params.canEther && cur.distanceTo(targetStand) <= params.etherReach - 1.5) {
                    val ew = findAirSafeEtherwarpLandingForTiki(level, player, region, cur, 0.0, goalFloors, params.etherReach, 6)
                    if (ew != null) {
                        finishEther = ew
                        break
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
            val cost = simSamples.size * CURVE_HOP_COST +
                (if (finishEther != null) (ETHER_1_COST + 0.22) else 0.30) + walkCost
            if (cost < bestCost) {
                bestCost = cost
                val edges = ArrayList<TikiTransitGraph.Edge>(2)
                val synNodes = HashMap<Int, TikiTransitGraph.Node>(3)
                val curveEndId = SYNTHETIC_NODE_BASE - 300
                val curveEndPos = if (landedFloor != null && finalWalkFloor == null) {
                    Vec3(landedFloor.x + 0.5, landedFloor.y + 1.0, landedFloor.z + 0.5)
                } else if (landedFloor != null) {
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
                        costSeconds = simSamples.size * CURVE_HOP_COST,
                        curve = simSamples,
                        corridorRadius = 3.2,
                    ),
                )

                var finalPt = TikiTransitGraph.Point3(curveEndNode.x, curveEndNode.y, curveEndNode.z)
                if (finishEther != null) {
                    val landId = SYNTHETIC_NODE_BASE - 301
                    val landNode = tikiNode(landId, finishEther.first, tikiCoord)
                    synNodes[landId] = landNode
                    edges.add(etherEdge(-301, curveEndId, landId, finishEther.first, finishEther.second, ETHER_1_COST))
                    finalPt = TikiTransitGraph.Point3(landNode.x, landNode.y, landNode.z)
                } else if (finalWalkFloor != null) {
                    val walkId = SYNTHETIC_NODE_BASE - 302
                    val walkNode = tikiNode(walkId, finalWalkFloor, tikiCoord)
                    synNodes[walkId] = walkNode
                    edges.add(TikiTransitGraph.Edge(-302, curveEndId, walkId, TikiTransitGraph.EdgeKind.WALK, walkCost))
                    finalPt = TikiTransitGraph.Point3(walkNode.x, walkNode.y, walkNode.z)
                }

                val suffix = when {
                    finishEther != null -> "+ew"
                    finalWalkFloor != null -> "+walk"
                    else -> "+land"
                }
                bestPlan = LivePlan(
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
            }
        }
        return bestPlan
    }

    // ------------------------------------------------------------------ Tier 4: Strict recorded corridor (exact Tiki match ONLY)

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
    ): LivePlan? {
        // NEVER route to an unrelated node 48 blocks away: must match this EXACT Tiki coordinate!
        val destNode = graph.nodeForTiki(tikiCoord.x, tikiCoord.y, tikiCoord.z) ?: return null
        if (!TikiLivePlannerLogic.isArrivalNearTiki(destNode.x, destNode.y, destNode.z, tikiCoord.x, tikiCoord.y, tikiCoord.z)) {
            return null
        }

        val entries = graph.nodes()
            .filter { it.distanceTo(fromPos.x, fromPos.y, fromPos.z) <= max(28.0, params.etherReach) }
            .sortedBy { it.distanceTo(fromPos.x, fromPos.y, fromPos.z) }
            .take(6)

        var best: LivePlan? = null
        var bestTotalCost = Double.POSITIVE_INFINITY

        for (entry in entries) {
            val route = graph.shortestPath(entry.id, destNode.id) ?: continue
            // Reject recorded routes whose first edge is an unverified blind Etherwarp that isn't visible right now.
            val entryDist = entry.distanceTo(fromPos.x, fromPos.y, fromPos.z)
            val entryEdges = ArrayList<TikiTransitGraph.Edge>(1)
            var entryCost = 0.0

            if (entryDist > 2.4) {
                val entryFloor = findSolidFloorAt(level, BlockPos.containing(entry.x, entry.y, entry.z)) ?: continue
                var entered = false
                if (params.canEther && entryDist in 4.0..params.etherReach) {
                    val aim = findVisibleEtherAimOnBlock(level, player, region, fromPos, entryFloor, params.etherReach)
                    if (aim != null) {
                        entryEdges.add(etherEdge(-15, -1, entry.id, entryFloor, aim, ETHER_1_COST))
                        entryCost = ETHER_1_COST
                        entered = true
                    }
                }
                if (!entered) {
                    val dy = entry.y - fromPos.y
                    if (entryDist <= 12.0 && abs(dy) <= 2.2 && abs(entry.y - (entryFloor.y + 1.0)) <= 1.6) {
                        entryEdges.add(TikiTransitGraph.Edge(-16, -1, entry.id, TikiTransitGraph.EdgeKind.WALK, max(0.4, entryDist / 4.5)))
                        entryCost = max(0.4, entryDist / 4.5)
                    } else {
                        continue
                    }
                }
            }

            // Ensure the final node has verified skull visibility (or add nothing broken).
            val destFloor = findSolidFloorAt(level, BlockPos.containing(destNode.x, destNode.y, destNode.z))
            if (destFloor != null && goalFloors.none { it == destFloor } &&
                countVisibleSkulls(level, player, Vec3(destNode.x, destNode.y + player.eyeHeight, destNode.z), tikiCoord) == 0
            ) {
                continue
            }

            val total = entryCost + route.totalCost
            if (total < bestTotalCost) {
                bestTotalCost = total
                best = LivePlan(
                    TikiLivePlannerLogic.PlanOption(
                        TikiLivePlannerLogic.PlanMode.GUIDELINE_CORRIDOR,
                        total,
                        entryEdges + route.edges,
                        TikiTransitGraph.Point3(destNode.x, destNode.y, destNode.z),
                        "corridor(${entryEdges.size + route.edges.size})",
                        totalDist,
                    ),
                    emptyMap(),
                )
            }
        }
        return best
    }

    // ------------------------------------------------------------------ Direct single-step helpers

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
        val targetFloor = goalFloors.minByOrNull { fromPos.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) } ?: return null
        if (!TikiTerrainProbes.canQuickWalk(level, player, terrain, sharedConfig, startFloor, targetFloor)) return null
        val walkDist = fromPos.distanceTo(Vec3(targetFloor.x + 0.5, targetFloor.y + 1.0, targetFloor.z + 0.5))
        val cost = max(0.30, walkDist / 5.2)
        val synId = SYNTHETIC_NODE_BASE - 9
        val node = tikiNode(synId, targetFloor, tikiCoord)
        val edge = TikiTransitGraph.Edge(-19, -1, synId, TikiTransitGraph.EdgeKind.WALK, cost)
        val mode = if (walkDist <= 10.5) TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL else TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND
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
            if (drop in 2..22 && flat <= 4.5 && TikiTerrainProbes.isSafeFallPath(level, player, region, startFloor, gf)) {
                val cost = 0.25 + sqrt(2.0 * drop / 20.0)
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
        val cost = AOTV_HOP_COST + fall * 0.06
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
    ): List<BlockPos> = TikiTerrainProbes.collectTikiFloorCandidates(level, player, tikiCoord, approachFrom)

    fun findSolidFloorAt(level: ClientLevel, around: BlockPos): BlockPos? =
        TikiTerrainProbes.findSolidFloorAt(level, around)

    fun findClearGroundBelow(level: ClientLevel, feet: Vec3, maxDrop: Int): BlockPos? =
        TikiTerrainProbes.findClearGroundBelow(level, feet, maxDrop)

    fun isStandableFloor(level: ClientLevel, floor: BlockPos): Boolean =
        TikiTerrainProbes.isStandableFloor(level, floor)

    private fun heuristicSeconds(floor: BlockPos, goalCenter: Vec3): Double =
        Vec3(floor.x + 0.5, floor.y + 1.0, floor.z + 0.5).distanceTo(goalCenter) / 48.0

    private fun tikiNode(id: Int, floor: BlockPos, tikiCoord: BlockPos) = TikiTransitGraph.Node(
        id, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
        TikiTransitGraph.NodeKind.TIKI_SPOT, tikiCoord.x, tikiCoord.y, tikiCoord.z, true,
    )

    private fun junctionNode(id: Int, floor: BlockPos) = TikiTransitGraph.Node(
        id, floor.x + 0.5, floor.y + 1.0, floor.z + 0.5,
        TikiTransitGraph.NodeKind.JUNCTION,
    )

    private fun etherEdge(id: Int, fromId: Int, toId: Int, floor: BlockPos, aim: Vec3, cost: Double) =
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
