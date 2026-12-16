package geiler.addons.client.diana

/**
 * Which step of its chain each guess is (facts from SBO `ChainTracker`): digging step k shows an arrow toward step
 * k + 1, and the spade points at it until the next dig. A burrow found near a guess takes the guess's step. Pure
 * state; times are milliseconds.
 */
class ChainSteps {
    class Step(val blocks: List<IntArray>, val step: Int, val max: Int, val chain: Int, val atMs: Long) {
        val isChainEnd get() = step == max

        fun distanceSq(x: Double, y: Double, z: Double): Double = blocks.minOf {
            val dx = it[0] - x
            val dy = it[1] - y
            val dz = it[2] - z
            dx * dx + dy * dy + dz * dz
        }
    }

    private class Dig(val x: Int, val y: Int, val z: Int, val step: Int, val max: Int, val chain: Int, val atMs: Long)

    val steps = ArrayList<Step>()
    private val waitingForArrow = ArrayList<Dig>()
    private var lastStep = 0
    private var lastMax = 0
    private var lastChain = 0
    private var nextChain = 0
    private var spadeStep: Step? = null

    /** Step [step] of [max] was dug at (x, y, z); the chain's other steps were wrong guesses. */
    fun onDig(step: Int, max: Int, x: Int, y: Int, z: Int, nowMs: Long) {
        val dug = if (step > 1) {
            steps.filter { it.step == step && it.max == max }.minByOrNull { it.distanceSq(x.toDouble(), y.toDouble(), z.toDouble()) }
        } else null
        val chain = dug?.chain ?: nextChain++
        steps.removeIf { it.chain == chain }
        lastStep = step
        lastMax = max
        lastChain = chain
        spadeStep = null
        waitingForArrow.removeIf { nowMs - it.atMs > LINK_MS }
        if (step < max) waitingForArrow.add(Dig(x, y, z, step, max, chain, nowMs))
    }

    /** An arrow starting at (ox, oy, oz) points at [blocks], the best first. */
    fun onArrow(ox: Double, oy: Double, oz: Double, blocks: List<IntArray>, nowMs: Long) {
        if (blocks.isEmpty()) return
        waitingForArrow.removeIf { nowMs - it.atMs > LINK_MS }
        val origin = ARROW_ORIGIN_DISTANCE * ARROW_ORIGIN_DISTANCE
        val dig = waitingForArrow.filter { sq(it.x + 0.5 - ox) + sq(it.y + 0.5 - oy) + sq(it.z + 0.5 - oz) <= origin }
            .minByOrNull { sq(it.x + 0.5 - ox) + sq(it.y + 0.5 - oy) + sq(it.z + 0.5 - oz) } ?: return
        waitingForArrow.remove(dig)
        val match = MATCH_DISTANCE * MATCH_DISTANCE
        spadeStep?.takeIf { s -> blocks.any { s.distanceSq(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) <= match } }?.let {
            steps.remove(it)
            spadeStep = null
        }
        steps.add(Step(blocks, dig.step + 1, dig.max, dig.chain, nowMs))
    }

    /** The spade now points at (x, y, z); after a dig that did not end its chain that is the chain's next step. */
    @JvmOverloads
    fun onSpadeGuess(x: Int, y: Int, z: Int, nowMs: Long = 0L) {
        if (lastStep == 0 || lastStep >= lastMax) return
        spadeStep?.let { steps.remove(it) }
        spadeStep = null
        if (stepAt(x, y, z) != null) return
        spadeStep = Step(listOf(intArrayOf(x, y, z)), lastStep + 1, lastMax, lastChain, nowMs).also { steps.add(it) }
    }

    /** The step and total of the guess nearest (x, y, z) within [MATCH_DISTANCE] blocks, or null. */
    fun stepAt(x: Int, y: Int, z: Int): IntArray? = nearest(x, y, z)?.let { intArrayOf(it.step, it.max) }

    fun nearest(x: Int, y: Int, z: Int): Step? {
        var best: Step? = null
        var bestSq = MATCH_DISTANCE * MATCH_DISTANCE
        for (s in steps) {
            val d = s.distanceSq(x.toDouble(), y.toDouble(), z.toDouble())
            if (d <= bestSq) {
                bestSq = d
                best = s
            }
        }
        return best
    }

    /** Drops steps older than 30 minutes and those [kept] says have no guess or burrow near them any more. */
    fun prune(nowMs: Long, kept: (Step) -> Boolean): Boolean {
        val removed = steps.removeIf { nowMs - it.atMs > EXPIRE_MS || !kept(it) }
        if (spadeStep != null && spadeStep !in steps) spadeStep = null
        return removed
    }

    /** After a lobby swap the spade points at the nearest burrow, no longer the last chain's next step. */
    fun onWorldChanged() {
        lastStep = 0
        spadeStep = null
    }

    fun clear() {
        steps.clear()
        waitingForArrow.clear()
        lastStep = 0
        lastMax = 0
        spadeStep = null
    }

    companion object {
        const val MATCH_DISTANCE = 10.0
        private const val ARROW_ORIGIN_DISTANCE = 8.0
        private const val LINK_MS = 5_000L
        private const val EXPIRE_MS = 30 * 60_000L
        private val STEP = Regex("""\((\d+)/(\d+)\)\s*$""")

        /** The step and total from a dig message ending in "(k/m)", or null. */
        @JvmStatic
        fun parse(plain: String): IntArray? {
            val m = STEP.find(plain) ?: return null
            return intArrayOf(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }

        private fun sq(v: Double) = v * v
    }
}
