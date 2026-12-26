package geiler.addons.client.utility

import java.util.Locale

/** The one coin and decimal formatter; pick a function instead of formatting numbers in a module. */
object CoinFormat {
    /** `1.2k`, `3.45M`, `1.20B`; whole coins below a thousand. */
    @JvmStatic
    fun coins(value: Double): String {
        val abs = Math.abs(value)
        return when {
            abs >= 1_000_000_000.0 -> String.format(Locale.ROOT, "%.2fB", value / 1_000_000_000.0)
            abs >= 1_000_000.0 -> String.format(Locale.ROOT, "%.2fM", value / 1_000_000.0)
            abs >= 1_000.0 -> String.format(Locale.ROOT, "%.1fk", value / 1_000.0)
            else -> String.format(Locale.ROOT, "%.0f", value)
        }
    }

    /** `850k`, `1.2M`, `60M`, `1.5B`: at most one decimal below 10, none after; rounding rolls over (999,950 is `1M`). */
    @JvmStatic
    fun shortCoins(value: Double): String {
        if (value < 999.5) return String.format(Locale.ROOT, "%.0f", value)
        val suffixes = "kMB"
        var unit = if (value >= 1_000_000_000.0) 2 else if (value >= 1_000_000.0) 1 else 0
        while (true) {
            val scaled = value / Math.pow(1000.0, (unit + 1).toDouble())
            val rounded = if (scaled < 10) Math.round(scaled * 10) / 10.0 else Math.round(scaled).toDouble()
            if (rounded >= 1000 && unit < 2) { unit++; continue }
            val text = if (rounded % 1.0 == 0.0) String.format(Locale.ROOT, "%.0f", rounded) else String.format(Locale.ROOT, "%.1f", rounded)
            return text + suffixes[unit]
        }
    }

    /** [value] with [digits] decimals and a dot, whatever the system locale. */
    @JvmStatic
    @JvmOverloads
    fun fixed(value: Double, digits: Int = 2): String = String.format(Locale.ROOT, "%.${digits}f", value)
}
