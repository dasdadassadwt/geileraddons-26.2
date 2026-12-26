package geiler.addons.client.macros.tiki

/** When a run pauses and when it ends. Both are off unless the player turns them on. */
class TikiSessionBreaks(private val random: () -> Double) {
    data class Plan(
        val enabled: Boolean,
        val everyMinMinutes: Double,
        val everyMaxMinutes: Double,
        val lengthMinMinutes: Double,
        val lengthMaxMinutes: Double,
    )

    private var nextAtMs = 0L
    private var untilMs = 0L

    /** What is left of the running break, 0 when there is none. */
    fun remainingMs(nowMs: Long): Long = (untilMs - nowMs).coerceAtLeast(0L)

    /** True while pausing. A break only begins when [mayBegin], so never in the air, on the way or in a fight. */
    fun tick(plan: Plan, nowMs: Long, mayBegin: Boolean): Boolean {
        if (!plan.enabled) {
            clear()
            return false
        }
        if (untilMs > 0L) {
            if (nowMs < untilMs) return true
            clear()
        }
        if (nextAtMs == 0L) nextAtMs = nowMs + draw(plan.everyMinMinutes, plan.everyMaxMinutes)
        if (nowMs < nextAtMs || !mayBegin) return false
        untilMs = nowMs + draw(plan.lengthMinMinutes, plan.lengthMaxMinutes)
        return true
    }

    fun clear() {
        nextAtMs = 0L
        untilMs = 0L
    }

    private fun draw(low: Double, high: Double): Long = ((low + random() * (high - low)) * 60_000.0).toLong()

    companion object {
        /** Whether a run of [ranMs] has reached [limitMinutes]; 0 means no limit. */
        @JvmStatic
        fun limitReached(ranMs: Long, limitMinutes: Int): Boolean = limitMinutes > 0 && ranMs >= limitMinutes * 60_000L
    }
}
