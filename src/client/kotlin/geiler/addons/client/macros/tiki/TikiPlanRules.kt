package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.tiki.TikiStacks
import java.util.random.RandomGenerator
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
import kotlin.math.tan
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Pure geometry, Minecraft fall physics, curve simulation, landing verification, failsafe screen-grace, and
 * plan-selection logic for [TikiLivePlanner], free of Minecraft world types so offline checks run it directly.
 */
object TikiLivePlannerLogic {
    private const val GRAVITY = 0.08
    private const val VERTICAL_DRAG = 0.98
    private const val HOP_GRAVITY_TICKS = 2
    private const val MID_AIR_ETHER_HOLD_TICKS = 6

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
        val clusterBonus: Double = 0.0,
        val isDirectRecorded: Boolean = false,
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
     * Generates directional 3D overhang-escape arcs (`out -> climb above roof -> inward/over goal`) for spots
     * tucked beneath mushroom caps, cliffs, or tree canopies where straight upward teleports hit the ceiling.
     */
    @JvmStatic
    fun buildOverhangEscapeArcs(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        instantReach: Double = 12.0,
    ): List<ArcCandidate> {
        val dx = end.x - start.x
        val dz = end.z - start.z
        val flat = hypot(dx, dz)
        val baseAngle = if (flat >= 1.5) atan2(dz, dx) else 0.0
        val offsetsDeg = doubleArrayOf(0.0, 45.0, -45.0, 90.0, -90.0, 135.0, -135.0, 180.0)
        val r = max(8.5, instantReach * 0.92)
        val crestY = max(start.y, end.y) + 5.5
        val out = ArrayList<ArcCandidate>(offsetsDeg.size * 2)
        for (deg in offsetsDeg) {
            val a = baseAngle + Math.toRadians(deg)
            val cosA = cos(a)
            val sinA = sin(a)
            val escape = TikiTransitGraph.CurveSample(start.x + cosA * r, start.y + 2.2, start.z + sinA * r, 0f, 0f, 95L)
            val midClimb = if (crestY - escape.y > 11.5) {
                TikiTransitGraph.CurveSample(start.x + cosA * r, escape.y + 10.0, start.z + sinA * r, 0f, 0f, 95L)
            } else {
                null
            }
            val crest = TikiTransitGraph.CurveSample(start.x + cosA * (r * 0.85), crestY, start.z + sinA * (r * 0.85), 0f, 0f, 95L)
            for ((suffix, yOff) in arrayOf("high" to 4.5, "roof" to 2.5)) {
                val samples = ArrayList<TikiTransitGraph.CurveSample>(4)
                samples.add(escape)
                if (midClimb != null) samples.add(midClimb)
                samples.add(crest)
                samples.add(TikiTransitGraph.CurveSample(end.x, end.y + yOff, end.z, 0f, 0f, 95L))
                out.add(ArcCandidate("esc_${deg.toInt()}_$suffix", samples))
            }
        }
        return out
    }

    /**
     * Simulates [buildOverhangEscapeArcs] over an [EtherwarpMath.Probe] using eye-height ray origins and
     * ceiling-safe [InstantTransmission.trace] with fine `0.1` stepping.
     */
    @JvmStatic
    fun simulateOverhangEscapeOverProbe(
        probe: EtherwarpMath.Probe,
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        instantReach: Double,
        canEther: Boolean,
        etherReach: Double,
    ): CurveSimResult? {
        val arcs = buildOverhangEscapeArcs(start, end, instantReach)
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
                val launchY = if (airborne) curY - hopDrop else curY
                if (airborne && hasSolidBetweenY(probe, curX, curY, launchY, curZ)) {
                    failed = true
                    break
                }
                val eyeY = launchY + InstantTransmission.EYE_HEIGHT
                val targetEyeY = wp.y + InstantTransmission.EYE_HEIGHT + if (airborne) hopDrop else 0.0
                val dx = wp.x - curX
                val dy = targetEyeY - eyeY
                val dz = wp.z - curZ
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                if (len < 3.0) continue

                val trace = InstantTransmission.trace(probe, curX, launchY, curZ, dx / len, dy / len, dz / len, instantReach, 0.1)
                if (!trace.moved || trace.distance < 4.0) {
                    failed = true
                    break
                }
                curX = trace.x
                curY = trace.y
                curZ = trace.z
                airborne = true
                hops.add(TikiTransitGraph.CurveSample(curX, curY, curZ, 0f, 0f, 95L))

                val flatToEnd = hypot(curX - end.x, curZ - end.z)
                if (flatToEnd <= 5.5) {
                    val floorY = findProbeGroundBelow(probe, curX, curY, curZ, 12)
                    if (floorY != null && abs(floorY + 1.0 - end.y) <= 2.5) {
                        landedGroundFloor = intArrayOf(floor(curX).toInt(), floorY, floor(curZ).toInt())
                        break
                    }
                }
                if (canEther && hops.size >= 2) {
                    val distToEnd = sqrt((curX - end.x) * (curX - end.x) + (curY - end.y) * (curY - end.y) + (curZ - end.z) * (curZ - end.z))
                    if (distToEnd in 5.0..(etherReach - 1.5) && !hasSolidBetweenY(probe, curX, curY, curY - ewDrop, curZ)) {
                        val aimX = destFloorX + 0.5
                        val aimY = destFloorY + 0.72
                        val aimZ = destFloorZ + 0.5
                        val r0 = EtherwarpMath.trace(probe, curX, curY + EtherwarpMath.SNEAK_EYE_HEIGHT, curZ, aimX - curX, aimY - (curY + EtherwarpMath.SNEAK_EYE_HEIGHT), aimZ - curZ, etherReach)
                        val r1 = EtherwarpMath.trace(probe, curX, curY - ewDrop + EtherwarpMath.SNEAK_EYE_HEIGHT, curZ, aimX - curX, aimY - (curY - ewDrop + EtherwarpMath.SNEAK_EYE_HEIGHT), aimZ - curZ, etherReach)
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
            val score = hops.size * 0.18 + if (finishEther != null) 0.70 else 0.25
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

    /** Maximum player drift from pre-plan origin before invalidating a pre-planned route (2.0 m prevents combat-drift bonks). */
    const val PREPLAN_MAX_DRIFT_BLOCKS = 2.0

    /** True when a route pre-planned during solving/combat is still fresh, uncontested, live, and within 2.0 m of origin. */
    @JvmStatic
    fun isPrePlanReusable(
        originX: Double,
        originY: Double,
        originZ: Double,
        curX: Double,
        curY: Double,
        curZ: Double,
        targetStillLive: Boolean,
        onCooldown: Boolean,
        ageMs: Long,
    ): Boolean {
        if (!targetStillLive || onCooldown || ageMs < 0L || ageMs > 20_000L) return false
        val dx = curX - originX
        val dy = curY - originY
        val dz = curZ - originZ
        return dx * dx + dy * dy + dz * dz <= PREPLAN_MAX_DRIFT_BLOCKS * PREPLAN_MAX_DRIFT_BLOCKS
    }

    /** Suppresses menu-open failsafes during lobby hop, initial GUI close, and world change load settle. */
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
     * Effective maximum Etherwarp reach from [fromY] to [targetY]:
     * - Caps normal/upward/cluttered terrain at `30` blocks (use normal AOTV right-clicks to close distance first).
     * - Allows up to `44` blocks when warping downward from above (`fromY >= targetY + 3.0`) or across open flat ground.
     */
    @JvmStatic
    @JvmOverloads
    fun effectiveMaxEtherwarpDist(
        fromY: Double,
        targetY: Double,
        openFlatOrDownward: Boolean,
        maxReach: Double = 61.0,
    ): Double {
        val cap = if (fromY >= targetY + 3.0 || (abs(fromY - targetY) <= 2.5 && openFlatOrDownward)) 44.0 else 30.0
        return min(maxReach, cap)
    }

    /** Ideal flat standing range (`1.35..3.35` blocks) next to a Tiki pedestal (neither jammed against it nor 4 blocks out). */
    @JvmStatic
    fun isGoodTikiStandDistance(flatDist: Double): Boolean = flatDist in 1.35..3.35

    /**
     * Computes the high sky centroid of the configured Torrhus Tiki island which sets the height scout flights
     * clear the island at.
     */
    @JvmStatic
    @JvmOverloads
    fun computeIslandCenter(coords: List<IntArray>, skyHeightOffset: Double = 24.0): TikiTransitGraph.Point3 {
        if (coords.isEmpty()) return TikiTransitGraph.Point3(-650.0, 158.0, 218.0)
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        var n = 0
        for (c in coords) {
            if (c.size < 3) continue
            sx += c[0] + 0.5
            sy += c[1].toDouble()
            sz += c[2] + 0.5
            n++
        }
        if (n == 0) return TikiTransitGraph.Point3(-650.0, 158.0, 218.0)
        val avgX = sx / n
        val avgY = max(154.0, sy / n + skyHeightOffset)
        val avgZ = sz / n
        return TikiTransitGraph.Point3(avgX, avgY, avgZ)
    }

    /**
     * Scores a standable landing floor beside a Tiki relative to the approach origin (`approachX`, `approachZ`):
     * strongly prefers landing IN FRONT of the Tiki (`1.8..2.9` blocks standoff, ~0 deg turn) while penalizing both
     * jammed `< 1.35` blocks and `> 3.35` blocks edge tiles.
     */
    @JvmStatic
    @JvmOverloads
    fun scoreTikiLanding(
        approachX: Double,
        approachZ: Double,
        tikiX: Double,
        tikiZ: Double,
        floorX: Double,
        floorZ: Double,
        dy: Int,
        visibleSkulls: Int,
        openNeighbors: Int = 4,
    ): Double {
        val flatToTiki = hypot(floorX - tikiX, floorZ - tikiZ)
        val sightPenalty = (TikiStacks.STACK_HEIGHT - visibleSkulls.coerceIn(0, TikiStacks.STACK_HEIGHT)) * 4.5
        val rangePenalty = when {
            flatToTiki < 1.35 -> (1.35 - flatToTiki) * 6.0
            flatToTiki > 3.35 -> (flatToTiki - 3.35) * 4.5
            else -> 0.0
        }
        val standoffPenalty = abs(flatToTiki - 2.35) + abs(dy) * 0.9 + rangePenalty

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
        // Prefer open platforms (8 standable neighbors in 3x3 ring -> -1.4 bonus) over rock pockets (0 neighbors -> +1.4 penalty).
        val opennessAdjustment = (4 - openNeighbors.coerceIn(0, 8)) * 0.35
        return sightPenalty + turnPenalty + standoffPenalty + opennessAdjustment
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

    /** Rejects leaves and thin blocks (carpets/moss/snow layers) sitting directly atop leaves as landing floors. */
    @JvmStatic
    fun isForbiddenLandingMaterial(isLeaves: Boolean, thinBlockOnLeaves: Boolean): Boolean =
        isLeaves || thinBlockOnLeaves

    /** Requires genuine forward progress toward an unseen explore target (or a cave climb onto open sky). */
    @JvmStatic
    fun isForwardExploreStep(startDist: Double, newDist: Double, climbHeight: Double, openSky: Boolean): Boolean =
        newDist <= startDist - 12.0 || (openSky && climbHeight >= 5.0 && newDist <= startDist - 4.0)

    /** Computes maximum curve AOTV hops needed to span [totalDist] in one continuous open-air flight. */
    @JvmStatic
    fun computeMaxCurveHops(totalDist: Double, @Suppress("UNUSED_PARAMETER") instantReach: Double): Int =
        (ceil(totalDist / USER_HOP_BLOCKS).toInt() + 2).coerceIn(2, 20)

    /** Median hop length of the recorded travel style (11.8 m). */
    const val USER_HOP_BLOCKS = 11.8

    /**
     * Terrain-hugging travel arc: straight at the target in [USER_HOP_BLOCKS] hops, climbing gently (`18–24°`)
     * to a local corridor ceiling (clearing [terrainCeilingY] if provided, otherwise `top + 9 m`, capped around
     * `y = 165` unless terrain underfoot is higher), gliding low, then diving cleanly onto the target.
     */
    @JvmStatic
    @JvmOverloads
    fun buildUserProfileArc(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        terrainCeilingY: Double = Double.NaN,
    ): ArcCandidate {
        val dx = end.x - start.x
        val dz = end.z - start.z
        val dy = end.y - start.y
        val flat = hypot(dx, dz)
        val total = sqrt(flat * flat + dy * dy)
        val ux = if (flat > 1e-3) dx / flat else 0.0
        val uz = if (flat > 1e-3) dz / flat else 0.0
        val out = ArrayList<TikiTransitGraph.CurveSample>(24)
        fun sample(x: Double, y: Double, z: Double) {
            out.add(TikiTransitGraph.CurveSample(x, y, z, 0f, 0f, 120L))
        }
        val finalHop = USER_HOP_BLOCKS * 1.1
        if (total <= finalHop) {
            sample(end.x, end.y, end.z)
        } else if (total < 25.0) {
            val down = dy < -3.0
            val rad = (if (down) 58.0 else 32.0) * PI / 180.0
            val h = min(USER_HOP_BLOCKS * cos(rad), flat * 0.9)
            val v = USER_HOP_BLOCKS * sin(rad) * (if (down) -1.0 else 1.0)
            sample(start.x + ux * h, start.y + v, start.z + uz * h)
            sample(end.x, end.y, end.z)
        } else {
            val top = max(start.y, end.y)
            val desiredCruise = if (!terrainCeilingY.isNaN()) {
                max(top + 7.0, terrainCeilingY + 8.0)
            } else {
                top + if (total >= 150.0) 16.0 else 9.0
            }
            val hardCap = if (!terrainCeilingY.isNaN()) {
                max(165.0, terrainCeilingY + 8.0)
            } else {
                max(165.0, top + 10.0)
            }
            val cruise = min(desiredCruise, min(hardCap, top + 18.0))
            val climbDeg = if (total >= 150.0) 24.0 else 21.0
            val climbRad = climbDeg * PI / 180.0
            var f = 0.0
            var y = start.y
            for (i in 0 until 40) {
                val remFlat = flat - f
                val h = y - end.y
                if (hypot(remFlat, h) <= finalHop) break
                val reqDive = atan2(h, max(remFlat, 0.1)) * 180.0 / PI
                val rad: Double
                if (reqDive >= 38.0) {
                    rad = reqDive.coerceIn(42.0, 68.0) * PI / 180.0
                } else if (y < cruise - 0.05 &&
                    h + USER_HOP_BLOCKS * sin(climbRad) <= (remFlat - USER_HOP_BLOCKS * cos(climbRad)) * tan(60.0 * PI / 180.0)
                ) {
                    val rise = cruise - y
                    rad = -(if (rise < USER_HOP_BLOCKS * sin(climbRad)) asin(rise / USER_HOP_BLOCKS) else climbRad)
                } else {
                    rad = 0.0
                }
                f = min(f + USER_HOP_BLOCKS * cos(rad), flat)
                y = max(y - USER_HOP_BLOCKS * sin(rad), end.y)
                sample(start.x + ux * f, y, start.z + uz * f)
            }
            sample(end.x, end.y, end.z)
        }
        return ArcCandidate("user", out)
    }

    /** Log suffix for a curve plan: which profile built it, hop count, highest landing and whether it ends with an Etherwarp. */
    @JvmStatic
    fun describePlanProfile(label: String, edges: List<TikiTransitGraph.Edge>): String {
        if (!label.startsWith("curve-")) return ""
        val curve = edges.firstOrNull { it.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN }?.curve ?: emptyList()
        val cruise = curve.maxOfOrNull { it.y }
        val ew = edges.any { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP }
        return " profile=${if (label.startsWith("curve-user")) "user" else "fallback"} hops=${curve.size} " +
            "cruiseY=${if (cruise == null) "n/a" else String.format(java.util.Locale.ROOT, "%.1f", cruise)} ewFinish=$ew"
    }

    /** An Etherwarp finish needs height: at least 4 m above the Tiki and within 40 m (3D). */
    @JvmStatic
    fun isEwFinishAllowed(heightAboveDest: Double, dist3d: Double): Boolean = heightAboveDest >= 4.0 && dist3d <= 40.0

    /**
     * Whether to end a spam flight with an Etherwarp now. Pairs under 25 m never do. The trigger range grows when the
     * destination is lower than the start, matching how often the recorded style finishes that way.
     */
    @JvmStatic
    fun shouldFinishWithEther(heightAboveDest: Double, dist3d: Double, destMinusStartY: Double, pairDist: Double): Boolean {
        if (pairDist < 25.0 || !isEwFinishAllowed(heightAboveDest, dist3d)) return false
        val trigger = when {
            destMinusStartY < -10.0 -> 36.0
            destMinusStartY < -3.0 -> 32.0
            destMinusStartY <= 3.0 -> 30.0
            destMinusStartY <= 10.0 -> 28.0
            else -> 24.0
        }
        return dist3d <= trigger
    }

    /**
     * Keeps clean 1-hop direct Etherwarps (`<= 44 m`) intact so the planner takes direct warps like a human instead
     * of replacing them with multi-hop sky curves; only drops extreme `> 44 m` single warps when a curve also passed.
     */
    @JvmStatic
    fun dropSingleEtherWhenArch(options: List<PlanOption>): List<PlanOption> =
        if (options.any { it.mode == PlanMode.LIVE_CURVE_AOTV }) {
            options.filter { it.mode != PlanMode.DIRECT_ETHERWARP_1 || it.distanceBlocks <= 44.0 }
        } else {
            options
        }

    /**
     * Pure arrival visibility gate: in Black Hole / non-sneak mode only standing LOS is needed (and seeing the active
     * required skull is enough to start solving immediately instead of triggering a green-box walk ceremony).
     */
    @JvmStatic
    fun acceptsSkullArrival(
        presentSkulls: Int,
        standVisible: Int,
        sneakVisible: Int,
        activeSkullVisible: Boolean,
        requireSneakLos: Boolean,
    ): Boolean {
        if (presentSkulls <= 0) return false
        if (requireSneakLos) return standVisible >= presentSkulls && sneakVisible >= presentSkulls
        return standVisible >= presentSkulls || (standVisible >= 1 && activeSkullVisible)
    }

    /** Walking is only the final settle: a WALK edge may only be the last edge and must be short (about 14 m). */
    @JvmStatic
    fun isWalkOnlyAsSettle(edges: List<TikiTransitGraph.Edge>): Boolean {
        for ((i, e) in edges.withIndex()) {
            if (e.kind != TikiTransitGraph.EdgeKind.WALK) continue
            if (i != edges.lastIndex || e.costSeconds > 3.1) return false
        }
        return true
    }

    /** Rejects exploration steps that dive into deep canyon pits (e.g. y < 122) below the target ridge/floor. */
    @JvmStatic
    fun isExplorePitDive(fromY: Double, targetY: Double, candidateY: Double): Boolean =
        candidateY < 122.0 && candidateY < targetY - 10.0 && candidateY < fromY - 4.0

    /** Defer low-density lobby hop whenever a loaded, uncontested live Tiki is right nearby. */
    @JvmStatic
    @JvmOverloads
    fun shouldDeferLowDensityHop(nearestLoadedLiveDist: Double, maxDeferDist: Double = 28.0): Boolean =
        nearestLoadedLiveDist <= maxDeferDist

    /**
     * Guards automatic non-contention lobby hops so we never warp straight back out of a fresh Torrhus lobby,
     * while unseen Tikis remain unexplored, or while multiple live Tikis (`>= 2`) or a reachable live spot remain.
     */
    @JvmStatic
    fun shouldBlockLobbyHop(
        liveCount: Int,
        hopMinTikis: Int,
        nearestLoadedLiveDist: Double,
        hasDirectNearby: Boolean,
        msSinceLobbyEnter: Long,
        unseenCount: Int,
    ): Boolean {
        if (msSinceLobbyEnter < 15_000L) return true
        if (unseenCount > 0) return true
        if (liveCount >= 2) return true
        if (liveCount > hopMinTikis) return true
        return liveCount > 0 && (nearestLoadedLiveDist <= 60.0 || hasDirectNearby)
    }

    /** Wait window after an early-release capture despawn before warping lobbies so shards are collected. */
    const val CAPTURE_HOP_DEFER_MS = 2_600L

    /**
     * True when a low-density or empty-lobby hop should pause briefly in place while an early-released Tiki is still
     * being captured by the deployed Black Hole (`pendingCaptureSinceMs` clears immediately on capture chat).
     */
    @JvmStatic
    fun shouldDeferLobbyHopForCapture(pendingCaptureSinceMs: Long, nowMs: Long): Boolean =
        pendingCaptureSinceMs > 0L && (nowMs - pendingCaptureSinceMs) in 0L until CAPTURE_HOP_DEFER_MS

    /** True when a verified `< 1.0 s` close-natural or `<= 44 m` direct 1-hop Etherwarp already beats any 2-hop Etherwarp. */
    @JvmStatic
    fun shouldSkipTwoHopTier(options: List<PlanOption>): Boolean =
        options.any {
            (it.mode == PlanMode.CLOSE_NATURAL ||
                (it.mode == PlanMode.DIRECT_ETHERWARP_1 && it.distanceBlocks <= 44.0)) &&
                it.costSeconds < 1.0
        }

    /** True when a verified `< 1.0 s` direct EW (`<= 44 m`), open curve, or close-natural option already beats A-star/corridor. */
    @JvmStatic
    fun shouldSkipSlowerTiers(options: List<PlanOption>): Boolean =
        options.any {
            (it.mode == PlanMode.CLOSE_NATURAL ||
                (it.mode == PlanMode.DIRECT_ETHERWARP_1 && it.distanceBlocks <= 44.0) ||
                (it.mode == PlanMode.LIVE_CURVE_AOTV && isWalkOnlyAsSettle(it.edges))) &&
                it.costSeconds < 1.0
        }

    /** Counts actual teleport clicks in a planned route (expand each `AOTV_CHAIN` to `curve.size` clicks). */
    @JvmStatic
    fun countTeleportActions(edges: List<TikiTransitGraph.Edge>): Int {
        var total = 0
        for (e in edges) {
            total += when (e.kind) {
                TikiTransitGraph.EdgeKind.AOTV_CHAIN -> max(1, e.curve.size)
                TikiTransitGraph.EdgeKind.ETHERWARP, TikiTransitGraph.EdgeKind.AOTV_HOP -> 1
                TikiTransitGraph.EdgeKind.WALK, TikiTransitGraph.EdgeKind.FALL -> 0
            }
        }
        return total
    }

    /**
     * Decides between Etherwarp and open-air AOTV spam:
     * - Non-open/cave areas always prefer Etherwarp / ground movement (never sky AOTV spam).
     * - Direct 1-hop Etherwarps up to `38 m` (or `44 m` within a `45°` turn) win immediately like a human player.
     * - Beyond `44 m` (or multi-hop routes in open air) prefers low terrain-hugging AOTV hops!
     */
    @JvmStatic
    fun shouldPreferEtherwarpOverSpam(
        distBlocks: Double,
        cameraTurnDeg: Double,
        openArea: Boolean,
        directEw1Available: Boolean,
    ): Boolean {
        if (!openArea) return true
        if (!directEw1Available) return false
        if (distBlocks <= 38.0 && abs(cameraTurnDeg) <= 75.0) return true
        return distBlocks <= 44.0 && abs(cameraTurnDeg) <= 45.0
    }

    /**
     * Randomizes near-tie standable landing candidates so repeated `Tiki A -> Tiki B` trips pick varied valid tiles
     * instead of landing on the exact same block every time, avoiding [lastUsedKey] first when alternatives exist.
     */
    @JvmStatic
    fun orderLandingCandidatesWithVariation(
        scoredKeys: List<Long>,
        lastUsedKey: Long?,
        random: RandomGenerator,
    ): List<Long> {
        if (scoredKeys.size <= 1) return scoredKeys.toList()
        val copy = ArrayList<Long>(scoredKeys)
        for (i in copy.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = copy[i]
            copy[i] = copy[j]
            copy[j] = tmp
        }
        if (lastUsedKey != null && copy[0] == lastUsedKey) {
            val swapIdx = 1 + random.nextInt(copy.size - 1)
            val tmp = copy[0]
            copy[0] = copy[swapIdx]
            copy[swapIdx] = tmp
        }
        return copy
    }

    /**
     * Picks WHICH live Tiki to hunt next using **shortest-path and clear-LOS priority** first: counts real teleport
     * clicks (not edge count, so a `curve(4+ew)` with 5 teleports never masquerades as 2), strongly favors
     * direct 1-click `DIRECT_ETHERWARP_1` / `CLOSE_NATURAL`, keeps clean open-air spam (`<= 4` clicks) competitive
     * over long ranges, and penalizes chaining multiple consecutive Etherwarps or `>= 5`-click detours.
     */
    @JvmStatic
    fun pickBestTarget(options: List<PlanOption>): PlanOption? {
        if (options.isEmpty()) return null
        options.firstOrNull { it.mode == PlanMode.ALREADY_IN_REACH }?.let { return it }
        return options.minByOrNull { opt ->
            val teleports = countTeleportActions(opt.edges)
            val ewCount = opt.edges.count { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP }
            val extraTpPenalty = when {
                opt.mode == PlanMode.LIVE_CURVE_AOTV && teleports <= 4 -> max(0, teleports - 1) * 3.5
                opt.mode == PlanMode.LIVE_CURVE_AOTV && opt.distanceBlocks >= 48.0 && teleports <= 9 -> max(0, teleports - 1) * 4.2
                else -> max(0, teleports - 1) * 11.0
            }
            val chainedEwPenalty = max(0, ewCount - 1) * 8.0
            val modeAdj = when (opt.mode) {
                PlanMode.ALREADY_IN_REACH -> -100.0
                PlanMode.DIRECT_ETHERWARP_1 -> -16.0
                PlanMode.CLOSE_NATURAL -> -14.0
                PlanMode.DIRECT_ETHERWARP_2 -> -2.0
                PlanMode.MULTI_MODAL_GROUND -> 0.0
                PlanMode.GUIDELINE_CORRIDOR -> 0.0
                PlanMode.LIVE_CURVE_AOTV -> if (teleports <= 4 || (opt.distanceBlocks >= 48.0 && teleports <= 9)) -7.0 else 10.0
            }
            opt.distanceBlocks + extraTpPenalty + chainedEwPenalty + opt.costSeconds * 2.5 + modeAdj - opt.clusterBonus.coerceIn(0.0, 0.25) * 8.0
        }
    }

    /**
     * Picks the best route option to a single Tiki balancing travel time, strong close-range proximity priority,
     * open-air AOTV spam preference over multi-Etherwarp chains, cluster density, and reliability.
     */
    @JvmStatic
    @JvmOverloads
    fun pickBest(options: List<PlanOption>, preferOpenAirSpam: Boolean = false): PlanOption? {
        if (options.isEmpty()) return null
        options.firstOrNull { it.mode == PlanMode.ALREADY_IN_REACH }?.let { return it }
        return options.minByOrNull { opt ->
            val teleports = countTeleportActions(opt.edges)
            val ewCount = opt.edges.count { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP }
            val chainedEwPenalty = max(0, ewCount - 1) * 0.65
            val modeBonus = when (opt.mode) {
                PlanMode.ALREADY_IN_REACH -> -10.0
                PlanMode.CLOSE_NATURAL -> -0.45
                PlanMode.DIRECT_ETHERWARP_1 -> -0.35
                PlanMode.DIRECT_ETHERWARP_2 -> -0.20
                PlanMode.MULTI_MODAL_GROUND -> -0.22
                PlanMode.LIVE_CURVE_AOTV -> when {
                    preferOpenAirSpam && (teleports <= 4 || (opt.distanceBlocks >= 48.0 && teleports <= 9)) -> -0.55
                    teleports <= 3 -> -0.20
                    else -> 0.0
                }
                PlanMode.GUIDELINE_CORRIDOR -> if (opt.isDirectRecorded) -0.15 else 0.0
            }
            val proximityBonus = when {
                opt.distanceBlocks <= 14.0 -> -0.75
                opt.distanceBlocks <= 24.0 -> -0.75 * (24.0 - opt.distanceBlocks) / 10.0
                else -> 0.0
            }
            opt.costSeconds + chainedEwPenalty + opt.distanceBlocks * 0.025 + modeBonus + proximityBonus - opt.clusterBonus.coerceIn(0.0, 0.25)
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
     * Detour-aware, elevation-aware, and 2-hop-aware score for a candidate stepping-stone floor (`mid`) between `from`
     * and `goal`: lower is better. Rewards open-sky ridges and stones within 1-hop Etherwarp range of `goal`, while
     * penalizing backwards steps, wide sideways doglegs, and deep canyon pits.
     */
    @JvmStatic
    @JvmOverloads
    fun scoreVantageStep(
        fromX: Double, fromY: Double, fromZ: Double,
        midX: Double, midY: Double, midZ: Double,
        goalX: Double, goalY: Double, goalZ: Double,
        openSky: Boolean,
        etherReach: Double = 61.0,
    ): Double {
        val dFromMid = sqrt((midX - fromX) * (midX - fromX) + (midY - fromY) * (midY - fromY) + (midZ - fromZ) * (midZ - fromZ))
        val dMidGoal = sqrt((goalX - midX) * (goalX - midX) + (goalY - midY) * (goalY - midY) + (goalZ - midZ) * (goalZ - midZ))
        val dFromGoal = sqrt((goalX - fromX) * (goalX - fromX) + (goalY - fromY) * (goalY - fromY) + (goalZ - fromZ) * (goalZ - fromZ))
        val refLowY = min(fromY, goalY)
        val pitDrop = max(0.0, refLowY - 6.0 - midY)
        val pitPenalty = pitDrop * 2.2
        val skyBonus = if (openSky) -8.0 else 0.0
        val ridgeBonus = -((midY - refLowY).coerceIn(0.0, 16.0) * 0.35)
        val twoHopBonus = if (dMidGoal <= etherReach - 2.0 && dFromMid >= 10.0) -14.0 else 0.0
        val backwardPenalty = if (dMidGoal > dFromGoal - 4.0) (dMidGoal - (dFromGoal - 4.0)) * 2.5 else 0.0
        return dFromMid * 0.55 + dMidGoal + pitPenalty + skyBonus + ridgeBonus + twoHopBonus + backwardPenalty
    }

    /**
     * Generates steep open-sky climb-first arcs (`straight/tilted up above rim -> arc over top -> drop/land`)
     * for elevated platforms and mushroom caps where walking toward the edge would graze underneath the cap.
     */
    @JvmStatic
    @JvmOverloads
    fun buildUpAndOverArcs(
        start: TikiTransitGraph.Point3,
        end: TikiTransitGraph.Point3,
        instantReach: Double = 12.0,
    ): List<ArcCandidate> {
        val dx = end.x - start.x
        val dz = end.z - start.z
        val flat = hypot(dx, dz).coerceAtLeast(0.001)
        val fwdX = dx / flat
        val fwdZ = dz / flat
        val rightX = -fwdZ
        val rightZ = fwdX
        val r = max(8.0, instantReach * 0.85)
        val climb1Y = max(start.y + r * 0.92, end.y + 4.5)
        val crestY = max(climb1Y + 2.0, end.y + 6.5)

        val variants = listOf(
            Triple("up_over_center", 0.18, 0.0),
            Triple("up_over_steep", -0.10, 0.0),
            Triple("up_over_fwd", 0.35, 0.0),
            Triple("up_over_left", 0.22, -4.5),
            Triple("up_over_right", 0.22, 4.5),
        )
        val out = ArrayList<ArcCandidate>(variants.size * 2)
        for ((name, fwdFrac, latOff) in variants) {
            val h1X = start.x + fwdX * (r * fwdFrac) + rightX * latOff
            val h1Z = start.z + fwdZ * (r * fwdFrac) + rightZ * latOff
            val h1 = TikiTransitGraph.CurveSample(h1X, climb1Y, h1Z, 0f, 0f, 95L)
            val needSecondClimb = end.y + 5.5 > climb1Y + 2.0 || flat > 16.0
            val midCrest = TikiTransitGraph.CurveSample(
                start.x + dx * 0.55 + rightX * (latOff * 0.5),
                crestY,
                start.z + dz * 0.55 + rightZ * (latOff * 0.5),
                0f, 0f, 95L,
            )
            for ((suffix, landOff) in arrayOf("over" to 3.2, "high" to 5.0)) {
                val samples = ArrayList<TikiTransitGraph.CurveSample>(4)
                samples.add(h1)
                if (needSecondClimb) samples.add(midCrest)
                samples.add(TikiTransitGraph.CurveSample(end.x, end.y + landOff, end.z, 0f, 0f, 95L))
                out.add(ArcCandidate("${name}_$suffix", samples))
            }
        }
        return out
    }

    /** True when the player's feet sit directly on top of the target Tiki pedestal/skulls column. */
    @JvmStatic
    fun isStandingOnTiki(px: Double, py: Double, pz: Double, tikiX: Int, tikiY: Int, tikiZ: Int): Boolean =
        hypot(px - (tikiX + 0.5), pz - (tikiZ + 0.5)) < 0.85 && py >= tikiY + 1.1 && py <= tikiY + 5.2

    /**
     * True when passing right next to or on the same platform as a different LIVE Tiki mid-route should immediately
     * pivot onto that closer live Tiki instead of walking past it to a distant target.
     */
    @JvmStatic
    @JvmOverloads
    fun shouldOpportunisticallySwitchTiki(
        distToOther: Double,
        distToCurrent: Double,
        otherInReach: Boolean,
        samePlatform: Boolean,
        committed: Boolean = false,
        edgesRemaining: Int = 0,
    ): Boolean {
        // A committed route is finished; only an in-reach Tiki on its last edge may take over.
        if (committed && !(otherInReach && edgesRemaining <= 1)) return false
        if (otherInReach) return distToOther + 1.5 < distToCurrent || distToCurrent > 5.0
        return samePlatform && distToOther <= 8.5 && distToOther + 5.0 < distToCurrent
    }

    /** How long without a hunt before an empty lobby is left. */
    const val HOP_NO_HUNT_MS = 20_000L

    /**
     * Whether to lobby hop for lack of targets: never in the first 15 s of a lobby; at once with nothing live and nothing
     * unseen; otherwise after [HOP_NO_HUNT_MS] without starting a hunt ([noTargetMs]).
     */
    @JvmStatic
    fun shouldLobbyHopEmpty(hopEnabled: Boolean, msInLobby: Long, noLive: Boolean, unseen: Int, noTargetMs: Long): Boolean {
        if (!hopEnabled || msInLobby < 15_000L) return false
        return (noLive && unseen <= 0) || noTargetMs >= HOP_NO_HUNT_MS
    }

    /**
     * Exploration/approach yield to the hunt. An uncommitted explore yields on any new or directly reachable loaded
     * Tiki; a committed approach leg yields only once its own target is loaded.
     */
    @JvmStatic
    fun shouldYieldCommittedApproach(committed: Boolean, committedLoaded: Boolean, hasNewLive: Boolean, hasDirectLive: Boolean): Boolean =
        if (committed) committedLoaded else hasNewLive || hasDirectLive

    /**
     * Plan-before-yield invariant: a mid-air explore flight must NEVER yield and clear its active route unless a
     * verified replacement plan to a loaded live Tiki already succeeded. Grounded explore legs may yield freely.
     */
    @JvmStatic
    fun shouldYieldExploreLeg(airborne: Boolean, wantYield: Boolean, hasVerifiedReplacementPlan: Boolean): Boolean =
        wantYield && (!airborne || hasVerifiedReplacementPlan)

    /** Total failures (off-route aborts + recover strikes) within 15 s before locally backing off a spot for 15 s. */
    const val SPOT_FAIL_BACKOFF_THRESHOLD = 2
    const val SPOT_FAIL_BACKOFF_MS = 15_000L

    /** True once a spot has hit [SPOT_FAIL_BACKOFF_THRESHOLD] failures and should back off for 15 s. */
    @JvmStatic
    fun shouldBackoffSpotAfterFailure(totalFailuresForSpot: Int): Boolean =
        totalFailuresForSpot >= SPOT_FAIL_BACKOFF_THRESHOLD

    /** After a stall the committed Tiki is re-planned first while it is still LIVE, off cooldown and under 2 fails. */
    @JvmStatic
    fun shouldRetryCommittedTarget(committedLive: Boolean, onCooldown: Boolean, failCount: Int): Boolean =
        committedLive && !onCooldown && failCount < 2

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

    /** Paths at least this long also try the wide and high arcs, which the player prefers to a tight line. */
    const val BIG_CURVE_MIN_DIST = 45.0

    /** How much slower (seconds) a wider arc may be and still be picked over the cheapest one. */
    const val BIG_CURVE_SLACK_S = 0.4

    @JvmStatic
    fun wantsBigCurves(distance: Double): Boolean = distance >= BIG_CURVE_MIN_DIST

    /** Lateral bend (blocks) of an arc, from its arc label or a `curve-<label>(n)` plan label; 0 for unknown arcs. */
    @JvmStatic
    fun arcBend(label: String): Double {
        val name = label.removePrefix("curve-").substringBefore('(')
        return EXTENDED_ARC_SPECS.firstOrNull { it.first == name }?.let { abs(it.third) } ?: 0.0
    }

    /**
     * Index of the curve to fly: the cheapest one, except on long paths, where the widest bend within
     * [BIG_CURVE_SLACK_S] of the cheapest wins; [tie] picks among equally wide bends (left or right).
     */
    @JvmStatic
    fun pickPreferringBends(costs: DoubleArray, bends: DoubleArray, distance: Double, tie: Int): Int {
        var best = 0
        for (i in costs.indices) if (costs[i] < costs[best]) best = i
        if (!wantsBigCurves(distance)) return best
        val limit = costs[best] + BIG_CURVE_SLACK_S
        var widest = -1.0
        for (i in costs.indices) if (costs[i] <= limit && bends[i] > widest) widest = bends[i]
        val pool = costs.indices.filter { costs[it] <= limit && bends[it] == widest }
        return pool[Math.floorMod(tie, pool.size)]
    }

    private val CANONICAL_ARC_SPECS = listOf(
        Triple("direct", 2.0, 0.0),
        Triple("arch_low", 8.0, 0.0),
        Triple("arch_high", 22.0, 0.0),
        Triple("curve_left", 5.0, -14.0),
        Triple("curve_right", 5.0, 14.0),
        Triple("curve_wide_left", 10.0, -24.0),
        Triple("curve_wide_right", 10.0, 24.0),
    )

    private val EXTENDED_ARC_SPECS = listOf(
        Triple("direct", 2.0, 0.0),
        Triple("curve_tight_left", 4.0, -9.0),
        Triple("curve_tight_right", 4.0, 9.0),
        Triple("arch_low", 8.0, 0.0),
        Triple("curve_left", 5.0, -14.0),
        Triple("curve_right", 5.0, 14.0),
        Triple("curve_wide_left", 10.0, -28.0),
        Triple("curve_wide_right", 10.0, 28.0),
        Triple("arch_high", 22.0, 0.0),
        Triple("curve_high_left", 22.0, -18.0),
        Triple("curve_high_right", 22.0, 18.0),
        Triple("arch_steep", 30.0, 0.0),
    )
}
