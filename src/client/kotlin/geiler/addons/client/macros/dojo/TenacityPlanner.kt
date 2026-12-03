package geiler.addons.client.macros.dojo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Tenacity: the ghasts aim at the player and every fireball breaks the block it lands on. Walking a slow loop on an outer ring
 * puts the damage on the edge and keeps the middle whole for the late game; a cell near a fireball's flight line or landing
 * ([clear]) is never chosen. When the ring is mostly gone it shrinks; with no ring cell left the safest cell of what remains wins.
 */
object TenacityPlanner {
    const val IMPACT_CLEARANCE = 2.5

    /** How far from a fireball's flight line (seen from above) a cell has to be. */
    const val PATH_CLEARANCE = 2.5

    /**
     * Whether x, z is away from every danger: a 2-value entry is a landing point (x, z), a 4-value one the flight line from the
     * fireball (x, z) to where it lands (x, z), which hits whatever stands on it on the way.
     */
    @JvmStatic
    fun clear(x: Double, z: Double, impacts: List<DoubleArray>): Boolean = impacts.none { d ->
        if (d.size < 4) hypot(d[0] - x, d[1] - z) < IMPACT_CLEARANCE else segmentDistance(x, z, d[0], d[1], d[2], d[3]) < PATH_CLEARANCE
    }

    /**
     * Whether the straight walk from (fx, fz) to (tx, tz) keeps clear of every danger on the way, sampled along the line. A danger
     * the walk starts inside only has to be left: the distance to it may not shrink.
     */
    @JvmStatic
    fun pathClear(fx: Double, fz: Double, tx: Double, tz: Double, impacts: List<DoubleArray>): Boolean = impacts.all { d ->
        fun dist(x: Double, z: Double) = if (d.size < 4) hypot(d[0] - x, d[1] - z) else segmentDistance(x, z, d[0], d[1], d[2], d[3])
        val limit = if (d.size < 4) IMPACT_CLEARANCE else PATH_CLEARANCE
        val start = dist(fx, fz)
        (1..PATH_SAMPLES).all { i ->
            val t = i.toDouble() / PATH_SAMPLES
            val here = dist(fx + (tx - fx) * t, fz + (tz - fz) * t)
            if (start < limit) here >= start - 0.05 else here >= limit
        }
    }

    private const val PATH_SAMPLES = 10

    /** The point on the ring of radius [ring] round (cx, cz), [lead] radians on from the player in [direction]. */
    @JvmStatic
    fun ringPoint(cx: Double, cz: Double, ring: Double, px: Double, pz: Double, direction: Int, lead: Double): DoubleArray {
        val angle = atan2(pz - cz, px - cx) + direction * lead
        return doubleArrayOf(cx + ring * Math.cos(angle), cz + ring * Math.sin(angle))
    }

    private fun segmentDistance(x: Double, z: Double, ax: Double, az: Double, bx: Double, bz: Double): Double =
        geiler.addons.client.utility.ClientMath.segmentDistance2d(x, z, ax, az, bx, bz)

    /** How far a chosen cell may be from the player, in blocks. */
    const val REACH = 5

    /** The ring's radius: the farthest cell middle from the arena's middle, less the margin and one more block. */
    @JvmStatic
    fun ringRadius(grid: DojoGrid, cx: Double, cz: Double, margin: Double): Double {
        var far = 0.0
        grid.forEach { x, z -> far = maxOf(far, hypot(x + 0.5 - cx, z + 0.5 - cz)) }
        return maxOf(0.0, far - margin - 1.0)
    }

    /** The share of the ring's cells (within 0.75 of radius [r]) still there and safe. */
    @JvmStatic
    fun ringAlive(grid: DojoGrid, cx: Double, cz: Double, r: Double): Double {
        val span = r.toInt() + 2
        var total = 0
        var alive = 0
        val bx = Math.floor(cx).toInt()
        val bz = Math.floor(cz).toInt()
        for (x in bx - span..bx + span) for (z in bz - span..bz + span) {
            if (abs(hypot(x + 0.5 - cx, z + 0.5 - cz) - r) > 0.75) continue
            total++
            if (grid.safe(x + 0.5, z + 0.5, 1.0)) alive++
        }
        return if (total == 0) 0.0 else alive.toDouble() / total
    }

    /**
     * The cell to walk to next, or null with no safe cell at all.
     *
     * @param impacts the fireballs in flight: landing points or flight lines, as [clear] reads them
     * @param direction 1 walks the ring counter-clockwise (seen from above, +x to +z), -1 the other way
     */
    @JvmStatic
    fun choose(grid: DojoGrid, px: Double, pz: Double, impacts: List<DoubleArray>, ring: Double, margin: Double, direction: Int): IntArray? {
        val center = grid.center()
        val cx = center[0]
        val cz = center[1]
        val playerAngle = atan2(pz - cz, px - cx)
        fun clear(x: Double, z: Double) = clear(x, z, impacts)
        val fx = Math.floor(px).toInt()
        val fz = Math.floor(pz).toInt()
        var best: IntArray? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (x in fx - REACH..fx + REACH) for (z in fz - REACH..fz + REACH) {
            val mx = x + 0.5
            val mz = z + 0.5
            if (!grid.safe(mx, mz, margin) || !clear(mx, mz) || !pathClear(px, pz, mx, mz, impacts)) continue
            val travel = hypot(mx - px, mz - pz)
            if (travel > REACH) continue
            val ringError = abs(hypot(mx - cx, mz - cz) - ring)
            var turn = atan2(mz - cz, mx - cx) - playerAngle
            while (turn > Math.PI) turn -= 2 * Math.PI
            while (turn < -Math.PI) turn += 2 * Math.PI
            val progress = (turn * direction).coerceIn(-1.0, 1.0) * ring
            val score = ringError * 2.0 - progress * 0.5 + travel * 0.3
            if (score < bestScore) {
                bestScore = score
                best = intArrayOf(x, z)
            }
        }
        if (best != null && grid.route(fx, fz, best[0], best[1], 1) != null) return best
        // Fallback: the deepest safe cell anywhere, nearest first among equals.
        var fallback: IntArray? = null
        var deepest = -1
        var nearest = Double.POSITIVE_INFINITY
        grid.forEach { x, z ->
            val mx = x + 0.5
            val mz = z + 0.5
            if (!grid.safe(mx, mz, margin) || !clear(mx, mz)) return@forEach
            val depth = grid.edgeDistance(x, z)
            val d = hypot(mx - px, mz - pz)
            if (depth > deepest || (depth == deepest && d < nearest)) {
                deepest = depth
                nearest = d
                fallback = intArrayOf(x, z)
            }
        }
        return fallback ?: best
    }
}
