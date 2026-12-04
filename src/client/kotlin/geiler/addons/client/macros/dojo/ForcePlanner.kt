package geiler.addons.client.macros.dojo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Force: knock zombies into the lava. A hit pushes a zombie along the line from the player to it, so the player stands on the
 * far side of the zombie from where it should go. Every zombie is tried in [DIRECTIONS] push directions, each followed over the
 * floor to the first missing cell: the platform is not round, and on one of its arms the nearest edge is sideways, with nowhere to
 * stand opposite it, while straight out works. A push is scored by points over the work it takes (walk to the stand spot, then the
 * hits to the edge); negatives are never targets, and a push with a negative on the hit line is skipped.
 */
object ForcePlanner {
    data class Zombie(val id: Int, val x: Double, val z: Double, val points: Int)

    /** Where to stand for zombie [id], the unit push direction and how far the floor goes on that way past the zombie. */
    data class Target(val id: Int, val standX: Double, val standZ: Double, val pushX: Double, val pushZ: Double, val toVoid: Double)

    /** How far behind the zombie the player stands, in blocks. */
    const val STAND_BACK = 1.6

    /** The stand spot only has to hold the body: a wider margin ruled out the platform's narrow arms. */
    const val STAND_MARGIN = DojoGrid.BODY

    private const val DIRECTIONS = 16

    /** Longer than any platform is wide. */
    private const val MAX_PUSH = 40.0

    /** Walking speed in blocks a tick, and how far one hit carries a zombie, for the work estimate. */
    private const val WALK_PER_TICK = 0.22
    private const val PUSH_PER_HIT = 1.5
    private const val TICKS_PER_HIT = 10.0

    /** A negative zombie this near the hit line or the stand spot blocks the target. */
    const val NEGATIVE_CLEARANCE = 1.0

    /** Another zombie has to score this many times the current target's score to take over: no flip-flop between two. */
    const val KEEP_FACTOR = 1.35

    /** The same for another push direction of the same zombie: the stand spot does not jump round it. */
    private const val KEEP_PUSH_FACTOR = 1.25

    /** The best target; the [current] one is kept unless another scores clearly more. */
    @JvmStatic
    @JvmOverloads
    fun choose(grid: DojoGrid, px: Double, pz: Double, zombies: List<Zombie>, current: Target? = null): Target? {
        val negatives = zombies.filter { it.points < 0 }
        var best: Target? = null
        var bestScore = 0.0
        for (z in zombies) {
            if (z.points <= 0) continue
            for (i in 0 until DIRECTIONS) {
                val angle = i * 2.0 * Math.PI / DIRECTIONS
                val ux = cos(angle)
                val uz = sin(angle)
                val toVoid = grid.floorAlong(z.x, z.z, ux, uz, MAX_PUSH)
                if (toVoid <= 0.0) continue // over the edge already
                val sx = z.x - ux * STAND_BACK
                val sz = z.z - uz * STAND_BACK
                if (!grid.safe(sx, sz, STAND_MARGIN)) continue
                if (negatives.any { n -> segment(n.x, n.z, sx, sz, z.x, z.z) < NEGATIVE_CLEARANCE }) continue
                val ticks = hypot(sx - px, sz - pz) / WALK_PER_TICK + toVoid / PUSH_PER_HIT * TICKS_PER_HIT
                var score = z.points / (1.0 + ticks)
                if (current != null && z.id == current.id) {
                    score *= KEEP_FACTOR
                    if (abs(ux - current.pushX) < 1e-6 && abs(uz - current.pushZ) < 1e-6) score *= KEEP_PUSH_FACTOR
                }
                if (score > bestScore) {
                    bestScore = score
                    best = Target(z.id, sx, sz, ux, uz, toVoid)
                }
            }
        }
        return best
    }

    /** Distance from point p to the segment a-b. */
    @JvmStatic
    fun segment(px: Double, pz: Double, ax: Double, az: Double, bx: Double, bz: Double): Double =
        geiler.addons.client.utility.ClientMath.segmentDistance2d(px, pz, ax, az, bx, bz)
}
