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

    /** [value] with [digits] decimals and a dot, whatever the system locale. */
    @JvmStatic
    @JvmOverloads
    fun fixed(value: Double, digits: Int = 2): String = String.format(Locale.ROOT, "%.${digits}f", value)
}
