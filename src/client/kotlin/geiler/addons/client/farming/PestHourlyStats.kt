package geiler.addons.client.farming

import geiler.addons.client.utility.ActiveTimeClock

/** Counts pest kills and Garden-active time for session and current-client hourly rates. */
class PestHourlyStats {
    private var sessionKills = 0
    private var totalKills = 0
    private val clock = ActiveTimeClock()

    /** Entering the Garden starts a fresh session. */
    fun tick(garden: Boolean, nowNanos: Long) {
        if (clock.tick(garden, nowNanos)) {
            sessionKills = 0
            clock.resetSession(nowNanos)
        }
    }

    fun recordKill(nowNanos: Long) {
        if (!clock.running) tick(true, nowNanos)
        sessionKills = ActiveTimeClock.saturatedIncrement(sessionKills)
        totalKills = ActiveTimeClock.saturatedIncrement(totalKills)
    }

    /** Restores only lifetime fields; a new client launch always starts a fresh session rate. */
    fun restoreTotal(kills: Int, gardenNanos: Long) {
        totalKills = maxOf(0, kills)
        sessionKills = 0
        clock.restoreTotal(gardenNanos)
    }

    /** Resets the visible session counters without changing durable lifetime totals. */
    fun resetSession(nowNanos: Long) {
        sessionKills = 0
        clock.resetSession(nowNanos)
    }

    fun sessionKills(): Int = sessionKills

    fun totalKills(): Int = totalKills

    fun sessionKillsPerHour(): Double = ActiveTimeClock.perHour(sessionKills, clock.sessionTime)

    fun totalKillsPerHour(): Double = ActiveTimeClock.perHour(totalKills, clock.totalTime)

    fun sessionGardenNanos(): Long = clock.sessionTime

    fun totalGardenNanos(): Long = clock.totalTime
}
