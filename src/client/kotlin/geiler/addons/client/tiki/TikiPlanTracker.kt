package geiler.addons.client.tiki

/**
 * Keeps the first solution shown for a tiki while the player clicks through it. Each read is matched against the
 * states the committed plan passes through; a match shows the rest of that plan. A state off the plan (a head
 * update still in flight, an odd mid-animation rotation, or a wrong click) keeps the last advice until it has
 * stayed the same for [settleReads] reads, and only then is the tiki solved again from that state.
 */
class TikiPlanTracker @JvmOverloads constructor(private val settleReads: Int = DEFAULT_SETTLE_READS) {
    private var rule: TikiSolver.Rule? = null
    private var runs: List<TikiSolver.Plan> = emptyList()
    /** path[k] is the state after k clicks of the committed plan; path[0] is where it was solved. */
    private var path: List<IntArray> = emptyList()
    private var shown: List<TikiSolver.Plan> = emptyList()
    private var offState: IntArray? = null
    private var offReads = 0

    /** Number of times a plan was committed (solved or already solved reads are not counted); read by diagnostics. */
    var solves = 0
        private set

    /** The remaining runs for [rotations]; the first entry is the run to click now. */
    fun update(rotations: IntArray, rule: TikiSolver.Rule): List<TikiSolver.Plan> {
        if (rule != this.rule || path.isEmpty()) return commit(rotations, rule, null)
        val step = path.indexOfFirst { it.contentEquals(rotations) }
        if (step >= 0) {
            offState = null
            offReads = 0
            shown = remainingFrom(step)
            return shown
        }
        if (offState?.contentEquals(rotations) == true) offReads++ else {
            offState = rotations.copyOf()
            offReads = 1
        }
        return if (offReads >= settleReads) commit(rotations, rule, shown.firstOrNull()) else shown
    }

    fun clear() {
        rule = null
        runs = emptyList()
        path = emptyList()
        shown = emptyList()
        offState = null
        offReads = 0
    }

    private fun commit(rotations: IntArray, rule: TikiSolver.Rule, previous: TikiSolver.Plan?): List<TikiSolver.Plan> {
        this.rule = rule
        offState = null
        offReads = 0
        runs = TikiSolver.solveSequence(rotations, rule, previous)
        if (runs.isNotEmpty()) solves++
        val states = ArrayList<IntArray>()
        var state = rotations.copyOf()
        states.add(state)
        for (run in runs) repeat(run.clicks) {
            state = TikiSolver.applyMove(state, run.index, run.direction, rule)
            states.add(state)
        }
        // An unsolvable read commits no path, so the next read solves again.
        path = if (runs.isEmpty()) emptyList() else states
        shown = runs
        return shown
    }

    private fun remainingFrom(step: Int): List<TikiSolver.Plan> {
        val total = path.size - 1
        val rest = ArrayList<TikiSolver.Plan>()
        var start = 0
        for (run in runs) {
            val end = start + run.clicks
            if (end > step) {
                val clicks = end - maxOf(start, step)
                rest.add(TikiSolver.Plan(run.index, run.direction, clicks, total - maxOf(start, step)))
            }
            start = end
        }
        return rest
    }

    companion object {
        /** Five ticks: long enough for a two-head update to land, short enough to follow a wrong click. */
        const val DEFAULT_SETTLE_READS = 5
    }
}
