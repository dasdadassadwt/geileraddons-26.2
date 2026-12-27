package geiler.addons.client.tiki

import java.util.ArrayDeque

/**
 * Decides what happens to a click on a head of the solved tiki. Clicks the server has not answered yet count against
 * the current run, so a click made while the label is still stale does not turn a head once too often.
 */
class TikiClickGuard {
    enum class Action { PASS, BLOCK, REPLACE }

    /** Times of the clicks still on their way, oldest first. */
    private val sentMs = ArrayDeque<Long>()
    private var lastCountedMs: Long? = null
    private var lastPlan: TikiSolver.Plan? = null

    /** The run the current hold already gave its one replaced click to. */
    private var replacedRun: Pair<Int, Int>? = null

    fun clear() {
        sentMs.clear()
        lastCountedMs = null
        lastPlan = null
        replacedRun = null
    }

    /**
     * [newPress] is false for the repeats of a held button. A click without an answer after [answerMs] is forgotten.
     * Report a click that really went out with [sent].
     */
    fun decide(
        index: Int,
        rightClick: Boolean,
        newPress: Boolean,
        plan: TikiSolver.Plan,
        replace: Boolean,
        nowMs: Long,
        answerMs: Long,
    ): Action {
        if (newPress) replacedRun = null
        settle(plan, nowMs, answerMs)
        if (index != plan.index) return Action.BLOCK
        if (plan.clicks != TikiSolver.UNKNOWN_CLICKS && sentMs.size >= plan.clicks) return Action.BLOCK
        if (rightClick == plan.direction < 0) {
            replacedRun = null
            return Action.PASS
        }
        val run = plan.index to plan.direction
        if (!replace || replacedRun == run) return Action.BLOCK
        replacedRun = run
        return Action.REPLACE
    }

    /** A click went out. One inside the head's cooldown is ignored by the server, so no answer to it is expected. */
    fun sent(nowMs: Long) {
        val last = lastCountedMs
        if (last != null && nowMs - last < IGNORED_GAP_MS) return
        lastCountedMs = nowMs
        sentMs.addLast(nowMs)
    }

    private fun settle(plan: TikiSolver.Plan, nowMs: Long, answerMs: Long) {
        val last = lastPlan
        lastPlan = plan
        if (last != null && last != plan) {
            val answered = last.remaining - plan.remaining
            if (answered <= 0) sentMs.clear() else repeat(answered) { sentMs.pollFirst() }
        }
        while (sentMs.isNotEmpty() && nowMs - sentMs.peekFirst() > answerMs) sentMs.removeFirst()
    }

    companion object {
        /** A bit under the 447 ms up to which the server was seen to ignore a second head click. */
        private const val IGNORED_GAP_MS = 400L
    }
}
