package geiler.addons.client.diana

import geiler.addons.client.entity.RareMob
import java.util.EnumMap
import java.util.Locale

/** Time from your rare Diana mob's spawn to its death, with a personal best per mob (by [RareMob.name]). */
class KillTimes(val bests: MutableMap<String, Long> = HashMap()) {
    class Kill(val mob: RareMob, val ms: Long, val previousBestMs: Long?) {
        val isBest: Boolean get() = previousBestMs == null || ms < previousBestMs
    }

    private val started = EnumMap<RareMob, Long>(RareMob::class.java)

    fun start(mob: RareMob, nowMs: Long) {
        started[mob] = nowMs
    }

    fun running(): Map<RareMob, Long> = started

    /** A cocooned mob hatches later as a new fight; its timer is dropped. */
    fun cancel(mob: RareMob) {
        started.remove(mob)
    }

    /** Ends [mob]'s timer; a mob that left the player's range ([nearby] false) gives no time. */
    fun finish(mob: RareMob, nowMs: Long, nearby: Boolean): Kill? {
        val at = started.remove(mob) ?: return null
        if (!nearby || nowMs <= at) return null
        val ms = nowMs - at
        val previous = bests[mob.name]
        if (previous == null || ms < previous) bests[mob.name] = ms
        return Kill(mob, ms, previous)
    }

    fun clear() = started.clear()

    companion object {
        /** `45.2s`, or `1m 5.0s` from a minute on. */
        @JvmStatic
        fun format(ms: Long): String {
            val seconds = ms / 1000.0
            if (ms < 60_000L) return String.format(Locale.ROOT, "%.1fs", seconds)
            return String.format(Locale.ROOT, "%dm %.1fs", ms / 60_000L, (ms % 60_000L) / 1000.0)
        }
    }
}
