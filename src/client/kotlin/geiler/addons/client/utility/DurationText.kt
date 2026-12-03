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

    /** Unit words without zero parts: `1h 5m 3s`, `4m`, `0s`; negative input shows as zero. */
    @JvmStatic
    fun words(totalSeconds: Long): String {
        val value = maxOf(0L, totalSeconds)
        val parts = ArrayList<String>(3)
        if (value >= 3600L) parts.add("${value / 3600L}h")
        if (value % 3600L >= 60L) parts.add("${value % 3600L / 60L}m")
        if (value % 60L > 0L || value == 0L) parts.add("${value % 60L}s")
        return parts.joinToString(" ")
    }

    /**
     * Padded units for a millisecond span: `45s`, `12m 05s`, `1h 02m` (or `1h 02m 03s` with [hourSeconds]); negative
     * input shows as zero.
     */
    @JvmStatic
    @JvmOverloads
    fun padded(millis: Long, hourSeconds: Boolean = false): String {
        val total = maxOf(0L, millis / 1000L)
        val h = total / 3600L
        val m = total % 3600L / 60L
        val s = total % 60L
        return when {
            h > 0L && hourSeconds -> String.format(Locale.ROOT, "%dh %02dm %02ds", h, m, s)
            h > 0L -> String.format(Locale.ROOT, "%dh %02dm", h, m)
            m > 0L -> String.format(Locale.ROOT, "%dm %02ds", m, s)
            else -> "${s}s"
        }
    }
}
