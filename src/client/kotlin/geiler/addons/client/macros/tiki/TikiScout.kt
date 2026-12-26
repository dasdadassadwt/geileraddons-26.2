package geiler.addons.client.macros.tiki

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The tour over spots nobody has looked at yet: one group at a time, kept until it has been seen, so the macro never turns
 * round between two candidates. It goes to the side of the island with the most of them first.
 */
class TikiScout {
    /** [side] is how many of the spots lie on that side of the island. */
    data class Goal(val x: Double, val y: Double, val z: Double, val spots: List<IntArray>, val side: Int)

    private var goal: Goal? = null
    private var failedLegs = 0
    private var headingX = 0.0
    private var headingZ = 0.0
    private val skipped = HashSet<Long>()

    fun goal(px: Double, pz: Double, unseen: List<IntArray>): Goal? {
        if (unseen.isEmpty()) {
            reset()
            return null
        }
        val open = HashSet<Long>(unseen.size * 2)
        unseen.forEach { open.add(key(it)) }
        goal?.let { current -> if (current.spots.any { key(it) in open }) return current }
        var candidates = unseen.filter { key(it) !in skipped }
        if (candidates.isEmpty()) {
            skipped.clear()
            candidates = unseen
        }
        val next = candidates.map { group(it, candidates) }.minBy { score(it, px, pz) }
        val length = hypot(next.x - px, next.z - pz)
        if (length > 1.0) {
            headingX = (next.x - px) / length
            headingZ = (next.z - pz) / length
        }
        failedLegs = 0
        goal = next
        return next
    }

    /** The goal was reached and its spots are still unseen: looking again from the same place will not help. */
    fun reached() {
        goal?.spots?.forEach { skipped.add(key(it)) }
        goal = null
    }

    /** A leg toward the goal ran out without getting there. */
    fun legFailed() {
        if (++failedLegs >= MAX_FAILED_LEGS) reached()
    }

    fun reset() {
        goal = null
        failedLegs = 0
        headingX = 0.0
        headingZ = 0.0
        skipped.clear()
    }

    private fun group(seed: IntArray, spots: List<IntArray>): Goal {
        val members = spots.filter { hypot((it[0] - seed[0]).toDouble(), (it[2] - seed[2]).toDouble()) <= GROUP_RADIUS }
        return Goal(
            members.sumOf { it[0] + 0.5 } / members.size,
            members.sumOf { it[1].toDouble() } / members.size,
            members.sumOf { it[2] + 0.5 } / members.size,
            members,
            spots.count { hypot((it[0] - seed[0]).toDouble(), (it[2] - seed[2]).toDouble()) <= SIDE_RADIUS },
        )
    }

    /** A side with many spots is good, near is good, turning back is bad. */
    private fun score(candidate: Goal, px: Double, pz: Double): Double {
        val dist = hypot(candidate.x - px, candidate.z - pz)
        var turn = 0.0
        if ((headingX != 0.0 || headingZ != 0.0) && dist > 1.0) {
            var diff = abs(atan2(candidate.z - pz, candidate.x - px) - atan2(headingZ, headingX))
            if (diff > PI) diff = 2 * PI - diff
            turn = diff / PI * TURN_BACK_BLOCKS
        }
        return dist + turn - candidate.side * SPOT_WORTH_BLOCKS
    }

    private fun key(spot: IntArray): Long = (spot[0].toLong() shl 32) or (spot[2].toLong() and 0xFFFFFFFFL)

    private companion object {
        const val GROUP_RADIUS = 24.0
        const val SIDE_RADIUS = 70.0
        const val SPOT_WORTH_BLOCKS = 15.0
        const val TURN_BACK_BLOCKS = 40.0
        const val MAX_FAILED_LEGS = 2
    }
}
