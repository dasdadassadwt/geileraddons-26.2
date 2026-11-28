package geiler.addons.client.dungeon.helpers

/**
 * Turns the shared server tick count into "ticks since my last update" for one consumer. Every server-tick timer uses
 * this instead of its own last-tick bookkeeping: missed ticks are applied in full (lag spikes do not leave timers late),
 * a clock restart applies nothing, and a jump over [MAX_JUMP_TICKS] is treated as a clock glitch and dropped.
 */
class ServerTickPump {
    private var last = -1L

    /** True when the last [pump] saw the clock go backwards (a run clock restart). */
    var restarted = false
        private set

    /** Ticks to apply for [now], the current [ServerTickClock.count]; 0 on the first sample. */
    fun pump(now: Long): Long {
        restarted = last >= 0L && now < last
        val delta = if (last < 0L || now < last) 0L else now - last
        last = now
        return if (delta > MAX_JUMP_TICKS) 0L else delta
    }

    /** Re-anchors on the next sample (world change, module reset). */
    fun reset() {
        last = -1L
        restarted = false
    }

    /** The last sample, or -1 before the first one. */
    fun last(): Long = last

    companion object {
        /** 30 s; a longer jump is a clock glitch, not real time to replay. */
        const val MAX_JUMP_TICKS = 600L
    }
}
