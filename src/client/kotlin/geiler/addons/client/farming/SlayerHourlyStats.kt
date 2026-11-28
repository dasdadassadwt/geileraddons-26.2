package geiler.addons.client.farming

import geiler.addons.client.utility.ActiveTimeClock

/** Counts completed Slayer bosses and time spent on active quests for session and lifetime rates. */
class SlayerHourlyStats {
    private var sessionKills = 0
    private var totalKills = 0
    private val clock = ActiveTimeClock()

    fun tick(questActive: Boolean, nowNanos: Long) {
        clock.tick(questActive, nowNanos)
    }

    fun recordKill(nowNanos: Long) {
        sessionKills = ActiveTimeClock.saturatedIncrement(sessionKills)
        totalKills = ActiveTimeClock.saturatedIncrement(totalKills)
        if (clock.running) clock.tick(true, nowNanos)
    }

    fun restoreTotal(kills: Int, activeNanos: Long) {
        totalKills = Math.max(0, kills)
        sessionKills = 0
        clock.restoreTotal(activeNanos)
    }

    fun resetSession(nowNanos: Long) {
        sessionKills = 0
        clock.resetSession(nowNanos)
    }

    fun stop() = clock.stop()

    fun sessionKills(): Int = sessionKills
    fun totalKills(): Int = totalKills
    fun sessionActiveNanos(): Long = clock.sessionTime
    fun totalActiveNanos(): Long = clock.totalTime
    fun sessionPerHour(): Double = ActiveTimeClock.perHour(sessionKills, clock.sessionTime)
    fun totalPerHour(): Double = ActiveTimeClock.perHour(totalKills, clock.totalTime)
}
