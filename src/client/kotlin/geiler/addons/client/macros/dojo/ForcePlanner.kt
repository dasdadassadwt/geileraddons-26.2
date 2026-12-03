package geiler.addons.client.macros.dojo

import kotlin.math.hypot

/**
 * Force: knock zombies into the lava. A hit pushes a zombie along the line from the player to it, so the player stands on the
 * far side of the zombie from its nearest lava edge. Each positive zombie is scored by points over the work it takes (walk to the
 * stand spot, then the pushes to the edge); negatives are never targets, and a zombie with a negative on the hit line is skipped.
 */
object ForcePlanner {
    data class Zombie(val id: Int, val x: Double, val z: Double, val points: Int)

    data class Target(val id: Int, val standX: Double, val standZ: Double)

    /** How far behind the zombie the player stands, in blocks. */
    const val STAND_BACK = 1.6

    /** Walking speed in blocks a tick, and how far one hit carries a zombie, for the work estimate. */
    private const val WALK_PER_TICK = 0.22
    private const val PUSH_PER_HIT = 1.5
    private const val TICKS_PER_HIT = 10.0

    /** A negative zombie this near the hit line or the stand spot blocks the target. */
    const val NEGATIVE_CLEARANCE = 1.0

    /** Another zombie has to score this many times the current target's score to take over: no flip-flop between two. */
    const val KEEP_FACTOR = 1.35

    /** The best target; [currentId] (-1 for none) is kept unless another scores [KEEP_FACTOR] times more. */
    @JvmStatic
    @JvmOverloads
    fun choose(grid: DojoGrid, px: Double, pz: Double, zombies: List<Zombie>, margin: Double, currentId: Int = -1): Target? {
        val negatives = zombies.filter { it.points < 0 }
        var best: Target? = null
        var bestScore = 0.0
        for (z in zombies) {
            if (z.points <= 0) continue
            val edge = grid.nearestEdge(z.x, z.z, 8) ?: continue
            val ex = edge[0] - z.x
            val ez = edge[1] - z.z
            val len = hypot(ex, ez).takeIf { it > 1e-6 } ?: continue
            val sx = z.x - ex / len * STAND_BACK
            val sz = z.z - ez / len * STAND_BACK
            if (!grid.safe(sx, sz, margin)) continue
            if (negatives.any { n -> hypot(n.x - sx, n.z - sz) < NEGATIVE_CLEARANCE || segment(n.x, n.z, sx, sz, z.x, z.z) < NEGATIVE_CLEARANCE }) continue
            val ticks = hypot(sx - px, sz - pz) / WALK_PER_TICK + edge[2] / PUSH_PER_HIT * TICKS_PER_HIT
            val score = z.points / (1.0 + ticks) * if (z.id == currentId) KEEP_FACTOR else 1.0
            if (score > bestScore) {
                bestScore = score
                best = Target(z.id, sx, sz)
            }
        }
        return best
    }

    /** Distance from point p to the segment a-b. */
    @JvmStatic
    fun segment(px: Double, pz: Double, ax: Double, az: Double, bx: Double, bz: Double): Double =
        geiler.addons.client.utility.ClientMath.segmentDistance2d(px, pz, ax, az, bx, bz)
}
