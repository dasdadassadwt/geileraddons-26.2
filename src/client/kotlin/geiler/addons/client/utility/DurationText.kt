package geiler.addons.client.utility

import java.util.Locale

/**
 * The one duration formatter. Each style reproduces text a feature already showed, so a module picks its style and
 * keeps its look; add a style here instead of formatting durations in a module.
 */
object DurationText {
    /**
     * A clock: `4:05` (or `04:05` with [padMinutes]). With [hours], an hour or more shows as `1:04:05`; without, the
     * minutes keep counting (`75:00`). Negative input shows as zero.
     */
    @JvmStatic
    @JvmOverloads
    fun clock(totalSeconds: Long, padMinutes: Boolean = false, hours: Boolean = false): String {
        val safe = maxOf(0L, totalSeconds)
        if (hours && safe >= 3600L) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", safe / 3600L, safe % 3600L / 60L, safe % 60L)
        }
        return String.format(Locale.ROOT, if (padMinutes) "%02d:%02d" else "%d:%02d", safe / 60L, safe % 60L)
    }

    /** Seconds with one decimal: `12.3s` (no `s` without [suffix]); negative input shows as zero. */
    @JvmStatic
    @JvmOverloads
    fun seconds(seconds: Double, suffix: Boolean = true): String =
        String.format(Locale.ROOT, if (suffix) "%.1fs" else "%.1f", maxOf(0.0, seconds))

    /** Server ticks as [seconds] (20 ticks per second). */
    @JvmStatic
    @JvmOverloads
    fun ticks(ticks: Long, suffix: Boolean = true): String = seconds(maxOf(0L, ticks) / 20.0, suffix)
}
