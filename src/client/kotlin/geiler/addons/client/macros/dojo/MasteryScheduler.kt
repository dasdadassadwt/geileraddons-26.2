package geiler.addons.client.macros.dojo

/**
 * Mastery: which lit wool to shoot when. A target is worth 32 while red, 16 while yellow and 8 while green; the bow needs
 * [gapMs] between releases to charge again. Up to [MAX_TARGETS] of the soonest targets are tried in every order, each shot
 * either waiting for red or going as soon as the bow is ready, and the plan with the most points wins (ties: the one that ends
 * first). Colliding reds therefore become one yellow and one red rather than a red and a miss.
 *
 * Times are "release" times: [Target.redAtMs] already has ping and arrow flight taken off (`DojoRules.masteryEndMs`).
 */
object MasteryScheduler {
    /** [yaw] is the view yaw that faces the target, NaN when unknown; it only breaks ties between plans of equal points. */
    data class Target @JvmOverloads constructor(val id: Int, val redAtMs: Long, val yaw: Float = Float.NaN)

    data class Shot(val id: Int, val releaseMs: Long, val points: Int)

    /** How long a block stays red before it is gone. Not on the wiki; a cautious guess, shorter than seen in play. */
    const val RED_WINDOW_MS = 500L

    /** How long before red the block is yellow. Not on the wiki; about half the green-to-red time. */
    const val YELLOW_SPAN_MS = 3_000L

    const val MAX_TARGETS = 5

    @JvmStatic
    fun points(releaseMs: Long, redAtMs: Long): Int = when {
        releaseMs > redAtMs + RED_WINDOW_MS -> 0
        releaseMs >= redAtMs -> 32
        releaseMs >= redAtMs - YELLOW_SPAN_MS -> 16
        else -> 8
    }

    /**
     * The best plan; the first shot is the one to aim at now. [readyAtMs] is when the bow is next fully drawn. Of plans worth the same,
     * the one that turns the view least from [startYaw] wins, so a target behind waits while one in front is there to shoot.
     */
    @JvmStatic
    @JvmOverloads
    fun plan(nowMs: Long, readyAtMs: Long, targets: List<Target>, gapMs: Long, startYaw: Float = Float.NaN): List<Shot> {
        val pool = targets.filter { nowMs <= it.redAtMs + RED_WINDOW_MS }.sortedBy { it.redAtMs }.take(MAX_TARGETS)
        var best: List<Shot> = emptyList()
        var bestPoints = -1
        var bestEnd = Long.MAX_VALUE
        var bestTurn = Double.MAX_VALUE
        val used = BooleanArray(pool.size)
        val current = ArrayList<Shot>()
        fun search(ready: Long, total: Int, yaw: Float, turned: Double) {
            val end = current.lastOrNull()?.releaseMs ?: nowMs
            val better = total > bestPoints || (total == bestPoints && (turned < bestTurn - 1.0 || (turned <= bestTurn + 1.0 && end < bestEnd)))
            if (better) {
                bestPoints = total
                bestEnd = end
                bestTurn = turned
                best = ArrayList(current)
            }
            for (i in pool.indices) {
                if (used[i]) continue
                val t = pool[i]
                val earliest = maxOf(ready, t.redAtMs)
                for (release in if (earliest == ready) longArrayOf(ready) else longArrayOf(earliest, ready)) {
                    val value = points(release, t.redAtMs)
                    if (value == 0) continue
                    used[i] = true
                    current.add(Shot(t.id, release, value))
                    search(release + gapMs, total + value, if (t.yaw.isNaN()) yaw else t.yaw, turned + turn(yaw, t.yaw))
                    current.removeAt(current.size - 1)
                    used[i] = false
                }
            }
        }
        search(maxOf(nowMs, readyAtMs), 0, startYaw, 0.0)
        return best
    }

    private fun turn(from: Float, to: Float): Double {
        if (from.isNaN() || to.isNaN()) return 0.0
        return Math.abs(geiler.addons.client.utility.ClientMath.wrapDegrees(to - from)).toDouble()
    }
}
