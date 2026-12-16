package geiler.addons.client.diana

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Picks the guess or burrow to go to next (facts from SBO `BurrowRoute`): the nearest one within [NEAREST_DISTANCE]
 * blocks; farther out, of every order of the next [LOOK_AHEAD] stops the one that reaches them soonest added up, so a
 * group beats a single stop only a little nearer. A stop that has waited long counts more. A chain end goes after the
 * burrows around it when that adds at most [END_LAST_EXTRA] blocks, held up to twice that so the pick doesn't jump.
 */
object DianaRoute {
    private const val MAX_STOPS = 10
    private const val NEAREST_DISTANCE = 130.0
    private const val LOOK_AHEAD = 4
    private const val WAIT_FREE_SECONDS = 60.0
    private const val WAIT_DOUBLE_SECONDS = 180.0
    private const val SWITCH_GAIN = 0.1
    private const val END_DISTANCE = 100.0
    private const val MAX_BEFORE_END = 5
    private const val END_LAST_EXTRA = 30.0

    private var heldEndX = Double.NaN
    private var heldEndZ = Double.NaN

    /**
     * The index in [stops] (x, z) to go to first from (px, pz). [chainEnd] marks chain ends, [waitedSeconds] how long
     * each has been shown, [warpCost] (optional) what reaching each by warp costs, in the same unit as flying.
     */
    @JvmStatic
    @JvmOverloads
    fun first(
        px: Double, pz: Double, stops: Array<DoubleArray>, chainEnd: BooleanArray, waitedSeconds: DoubleArray,
        warpCost: DoubleArray? = null,
    ): Int {
        if (stops.size <= 1) return stops.size - 1
        val byDistance = stops.indices.sortedBy { dist(px, pz, stops[it]) }
        val pick = if (dist(px, pz, stops[byDistance[0]]) <= NEAREST_DISTANCE) byDistance[0]
        else lookAhead(px, pz, stops, byDistance.take(MAX_STOPS), waitedSeconds, warpCost)
        return endLast(px, pz, pick, stops, chainEnd)
    }

    private fun lookAhead(
        px: Double, pz: Double, all: Array<DoubleArray>, idx: List<Int>, waited: DoubleArray, warpCost: DoubleArray?,
    ): Int {
        val n = idx.size
        val weight = DoubleArray(n) { 1 + max(0.0, waited[idx[it]] - WAIT_FREE_SECONDS) / WAIT_DOUBLE_SECONDS }
        val warp = DoubleArray(n) { warpCost?.get(idx[it]) ?: Double.MAX_VALUE }
        val start = DoubleArray(n) { min(dist(px, pz, all[idx[it]]), warp[it]) }
        val legs = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 0.0 else min(dist(all[idx[i]], all[idx[j]]), warp[j]) } }
        val depthLimit = min(n, LOOK_AHEAD)
        val bestFrom = DoubleArray(n) { Double.MAX_VALUE }
        val used = BooleanArray(n)
        fun search(depth: Int, last: Int, travelled: Double, cost: Double, first: Int) {
            if (cost >= bestFrom[first]) return
            if (depth == depthLimit) {
                bestFrom[first] = cost
                return
            }
            for (i in 0 until n) {
                if (used[i]) continue
                val arrival = travelled + legs[last][i]
                used[i] = true
                search(depth + 1, i, arrival, cost + weight[i] * arrival, first)
                used[i] = false
            }
        }
        for (i in 0 until n) {
            used[i] = true
            search(1, i, start[i], weight[i] * start[i], i)
            used[i] = false
        }
        val best = bestFrom.indices.minBy { bestFrom[it] }
        return idx[if (bestFrom[best] < bestFrom[0] * (1 - SWITCH_GAIN)) best else 0]
    }

    private fun endLast(px: Double, pz: Double, pick: Int, stops: Array<DoubleArray>, chainEnd: BooleanArray): Int {
        if (!chainEnd[pick]) return pick
        val end = stops[pick]
        val around = stops.indices.filter { it != pick && !chainEnd[it] && dist(stops[it], end) <= END_DISTANCE }
        if (around.isEmpty() || around.size > MAX_BEFORE_END) return pick
        val endFirst = dist(px, pz, end) + shortest(end, around, stops, null)
        val first = around.minBy { dist(px, pz, stops[it]) + shortest(stops[it], around - it, stops, end) }
        val extra = dist(px, pz, stops[first]) + shortest(stops[first], around - first, stops, end) - endFirst
        val held = heldEndX == end[0] && heldEndZ == end[1]
        if (extra > if (held) END_LAST_EXTRA * 2 else END_LAST_EXTRA) {
            if (held) heldEndX = Double.NaN
            return pick
        }
        heldEndX = end[0]
        heldEndZ = end[1]
        return first
    }

    /** The shortest way from [from] through all of [via], then to [to] if given. At most five stops, so brute force. */
    private fun shortest(from: DoubleArray, via: List<Int>, stops: Array<DoubleArray>, to: DoubleArray?): Double {
        if (via.isEmpty()) return to?.let { dist(from, it) } ?: 0.0
        return via.minOf { dist(from, stops[it]) + shortest(stops[it], via - it, stops, to) }
    }

    fun clear() {
        heldEndX = Double.NaN
    }

    private fun dist(px: Double, pz: Double, b: DoubleArray) = hypot(b[0] - px, b[1] - pz)
    private fun dist(a: DoubleArray, b: DoubleArray) = hypot(b[0] - a[0], b[1] - a[1])
}
