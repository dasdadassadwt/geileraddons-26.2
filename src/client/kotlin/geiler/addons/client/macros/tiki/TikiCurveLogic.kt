package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.rotation.RotationConfig
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure closed-loop math for curved Instant Transmission spam ([TikiTransitGraph.EdgeKind.AOTV_CHAIN]) and
 * aerial rotation tuning:
 * - Advances the active curve waypoint index using both 3D proximity and forward-progress segment projection so
 *   gravity drop never traps the camera aiming backwards at an already-passed waypoint.
 * - Blends the aim lookahead smoothly from point i toward point i+1 so the camera sweeps continuously up -> around -> down.
 * - Gates rapid mid-air right-clicks without waiting to touch the ground, while guarding against obstacles, shut zones, and lag.
 */
object TikiCurveLogic {
    /** Distance below which the lookahead starts blending toward the next curve point for a smooth arc sweep. */
    private const val BLEND_RADIUS = 10.0

    /**
     * Builds a fast, smooth aerial rotation profile derived from [base] for mid-air AOTV curves and mid-air Etherwarp
     * catches so the player completes flicks in ~70-150 ms before gravity drops them past the target ledge.
     */
    @JvmStatic
    fun aerialRotationSettings(base: RotationConfig.Settings): RotationConfig.Settings {
        val fast = base.copy()
        fast.paceMin = max(base.paceMin * 2.0, 2.2).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.paceMax = max(max(base.paceMax * 2.2, 2.75), fast.paceMin).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.timeMinMs = min(base.timeMinMs, 35.0).coerceAtLeast(RotationConfig.TIME_LOW)
        fast.timeMaxMs = min(base.timeMaxMs, 155.0).coerceAtLeast(fast.timeMinMs)
        fast.reactionMinMs = 0.0
        fast.reactionMaxMs = 0.0
        fast.overshootChanceMin = 0.0
        fast.overshootChance = 0.0
        fast.pausesPerSecondMin = 0.0
        fast.pausesPerSecond = 0.0
        fast.curveStrengthMin = min(base.curveStrengthMin, 0.25)
        fast.curveStrength = min(base.curveStrength, 0.35)
        fast.aimWanderMin = 0.0
        fast.aimWander = 0.0
        fast.normalize()
        return fast
    }

    /**
     * Advances [currentIndex] past any curve waypoints the player has already reached within [passRadius] OR passed
     * along the travel axis toward the next waypoint (even if gravity dropped the player vertically below the arc).
     */
    @JvmStatic
    fun advanceIndex(
        curve: List<TikiTransitGraph.CurveSample>,
        currentIndex: Int,
        px: Double,
        py: Double,
        pz: Double,
        passRadius: Double = 4.6,
    ): Int {
        if (curve.isEmpty()) return 0
        var idx = currentIndex.coerceIn(0, curve.size)
        val passSq = passRadius * passRadius
        while (idx < curve.size) {
            val w = curve[idx]
            val dx = w.x - px
            val dy = w.y - py
            val dz = w.z - pz
            val curDistSq = dx * dx + dy * dy + dz * dz
            if (curDistSq <= passSq) {
                idx++
                continue
            }
            if (idx + 1 < curve.size) {
                val next = curve[idx + 1]
                val ndx = next.x - px
                val ndy = next.y - py
                val ndz = next.z - pz
                val nextDistSq = ndx * ndx + ndy * ndy + ndz * ndz
                // 1. Player is already substantially closer to the next waypoint than the current one.
                if (nextDistSq + 4.0 < curDistSq) {
                    idx++
                    continue
                }
                // 2. Forward-progress half-plane check along segment (w -> next): if the player has crossed past w
                //    in the horizontal travel direction (dot((p - w), (next - w)) > 0) and is reasonably close to the
                //    segment in XZ, advance so we NEVER turn backwards toward an overhead waypoint we already flew past!
                val segX = next.x - w.x
                val segZ = next.z - w.z
                val segFlatSq = segX * segX + segZ * segZ
                if (segFlatSq > 1.0) {
                    val relX = px - w.x
                    val relZ = pz - w.z
                    val proj = (relX * segX + relZ * segZ) / segFlatSq
                    val perpDist = kotlin.math.abs(relX * (-segZ) + relZ * segX) / sqrt(segFlatSq)
                    if (proj >= 0.05 && perpDist <= max(6.0, passRadius * 1.6)) {
                        idx++
                        continue
                    }
                }
            }
            break
        }
        return idx
    }

    /**
     * Continuous lookahead cursor for smooth pipelined Instant Transmission spamming: as soon as click #k fires,
     * leads the camera smoothly toward waypoint k+1 without stalling to wait for server teleport confirmation.
     */
    @JvmStatic
    fun effectiveSweepIndex(liveIndex: Int, clicksSent: Int, curveSize: Int): Int {
        if (curveSize <= 0) return 0
        return max(liveIndex, clicksSent).coerceIn(0, curveSize - 1)
    }

    /**
     * Smooth lookahead target along [curve] from the player's live position ([px], [py], [pz]).
     * As the player approaches point i, blends progressively toward point i+1 so the camera sweeps smoothly through the curve.
     */
    @JvmStatic
    fun lookaheadTarget(
        curve: List<TikiTransitGraph.CurveSample>,
        index: Int,
        px: Double,
        py: Double,
        pz: Double,
    ): TikiTransitGraph.Point3 {
        if (curve.isEmpty()) return TikiTransitGraph.Point3(px, py, pz)
        val clamped = index.coerceIn(0, curve.size - 1)
        val cur = curve[clamped]
        if (clamped + 1 >= curve.size) return TikiTransitGraph.Point3(cur.x, cur.y, cur.z)
        val next = curve[clamped + 1]
        val dist = sqrt((cur.x - px) * (cur.x - px) + (cur.y - py) * (cur.y - py) + (cur.z - pz) * (cur.z - pz))
        val blend = if (dist >= BLEND_RADIUS) 0.0 else (1.0 - dist / BLEND_RADIUS).coerceIn(0.0, 0.65)
        return TikiTransitGraph.Point3(
            cur.x + (next.x - cur.x) * blend,
            cur.y + (next.y - cur.y) * blend,
            cur.z + (next.z - cur.z) * blend,
        )
    }

    /** Whether a mid-air curved Instant Transmission click may fire right now. */
    @JvmStatic
    fun shouldFireClick(
        aimErrorDeg: Double,
        toleranceDeg: Double,
        elapsedMs: Long,
        gapMs: Long,
        inFlight: Int,
        maxInFlight: Int,
        traceGain: Double,
        minGain: Double,
        crossesShut: Boolean,
    ): Boolean {
        if (crossesShut) return false
        if (elapsedMs < gapMs) return false
        if (inFlight >= maxInFlight) return false
        if (aimErrorDeg > toleranceDeg) return false
        if (traceGain < minGain) return false
        return true
    }

    /** Whether the player has drifted too far off the active curve segment to safely keep spamming. */
    @JvmStatic
    fun isOffCorridor(
        curve: List<TikiTransitGraph.CurveSample>,
        index: Int,
        px: Double,
        py: Double,
        pz: Double,
        maxDrift: Double,
    ): Boolean {
        if (curve.isEmpty()) return false
        val clamped = index.coerceIn(0, curve.size - 1)
        val cur = curve[clamped]
        val distCur = sqrt((cur.x - px) * (cur.x - px) + (cur.y - py) * (cur.y - py) + (cur.z - pz) * (cur.z - pz))
        if (distCur <= maxDrift) return false
        if (clamped > 0) {
            val prev = curve[clamped - 1]
            val segDist = pointToSegmentDistance(px, py, pz, prev.x, prev.y, prev.z, cur.x, cur.y, cur.z)
            if (segDist <= maxDrift) return false
        }
        return true
    }

    private fun pointToSegmentDistance(
        px: Double, py: Double, pz: Double,
        ax: Double, ay: Double, az: Double,
        bx: Double, by: Double, bz: Double,
    ): Double {
        val abx = bx - ax
        val aby = by - ay
        val abz = bz - az
        val lenSq = abx * abx + aby * aby + abz * abz
        if (lenSq < 1.0E-9) return sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay) + (pz - az) * (pz - az))
        val t = (((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / lenSq).coerceIn(0.0, 1.0)
        val cx = ax + abx * t
        val cy = ay + aby * t
        val cz = az + abz * t
        return sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy) + (pz - cz) * (pz - cz))
    }
}
