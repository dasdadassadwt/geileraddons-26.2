package geiler.addons.client.utility

/**
 * Time spent "active" (on a slayer quest, in the Garden, on a collection island ...) for a session and across
 * sessions, so rates divide by active time only. Every tracker's hourly stats share this instead of keeping their own
 * bookkeeping. Times are in the caller's unit (nanoseconds or milliseconds); a step longer than [maxStep] (a pause, a
 * frozen client) is not counted.
 */
class ActiveTimeClock(private val maxStep: Long = Long.MAX_VALUE) {
    var sessionTime = 0L
        private set
    var totalTime = 0L
        private set
    var running = false
        private set
    private var lastTick = 0L

    /** Advances while [active]; returns true on the tick it starts running (no time is added on that tick). */
    fun tick(active: Boolean, now: Long): Boolean {
        if (!active) {
            stop()
            return false
        }
        if (!running) {
            running = true
            lastTick = now
            return true
        }
        val delta = now - lastTick
        lastTick = now
        if (delta <= 0L || delta > maxStep) return false
        sessionTime = saturatedAdd(sessionTime, delta)
        totalTime = saturatedAdd(totalTime, delta)
        return false
    }

    fun stop() {
        running = false
        lastTick = 0L
    }

    /** Clears session time; a running clock keeps counting from [now]. */
    fun resetSession(now: Long) {
        sessionTime = 0L
        lastTick = if (running) now else 0L
    }

    /** Restores lifetime time; a new client launch always starts a fresh, stopped session. */
    fun restoreTotal(time: Long) {
        totalTime = maxOf(0L, time)
        sessionTime = 0L
        stop()
    }

    /** Clears session time only; a running clock keeps its last tick. */
    fun clearSession() {
        sessionTime = 0L
    }

    /** Clears session and lifetime time; a running clock keeps its last tick. */
    fun resetTotal() {
        totalTime = 0L
        sessionTime = 0L
    }

    /** Replaces lifetime time only (loading saved totals into a live tracker). */
    fun setTotal(time: Long) {
        totalTime = maxOf(0L, time)
    }

    companion object {
        const val NANOS_PER_HOUR = 3_600_000_000_000L
        const val MILLIS_PER_HOUR = 3_600_000L

        /** [amount] per hour of [time] (in units where an hour is [unitsPerHour]), or 0 when either is not positive. */
        @JvmStatic
        @JvmOverloads
        fun perHour(amount: Double, time: Long, unitsPerHour: Long = NANOS_PER_HOUR): Double =
            if (amount <= 0.0 || time <= 0L) 0.0 else amount * unitsPerHour.toDouble() / time.toDouble()

        @JvmStatic
        fun perHour(count: Int, nanos: Long): Double = perHour(count.toDouble(), nanos)

        @JvmStatic
        fun saturatedAdd(left: Long, right: Long): Long =
            if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

        @JvmStatic
        fun saturatedIncrement(value: Int): Int = if (value == Int.MAX_VALUE) value else value + 1
    }
}
