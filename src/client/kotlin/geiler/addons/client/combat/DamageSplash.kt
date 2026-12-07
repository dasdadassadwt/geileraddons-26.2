package geiler.addons.client.combat

/**
 * The one damage-splash pattern: the number armor stand Hypixel floats up from a hit (`86,761`, `✧3,470,472✧`, `1.2M`,
 * `133,972⚔`). Damage Indicator, Hide Damage Splash, Ashfang Helper and Compact Damage all read it from here.
 */
object DamageSplash {
    /** [crit] is the leading crit symbol or "", [number] the digits as printed, [trailing] the symbols after the number. */
    class Parts(val crit: String, val number: String, val trailing: String) {
        /** Whole-number digits with commas only, the form Compact Damage can shorten (no decimals or k/M/B/T suffix). */
        val integer: Boolean get() = number.all { it.isDigit() || it == ',' }
    }

    private val PATTERN = Regex("^([✧✯]?)(\\d[\\d,]*(?:\\.\\d+)?[kMBT]?)[✧✯]?([❤+⚔☄♞✷ﬗ✧✯]*)$")

    @JvmStatic
    fun parse(plain: String?): Parts? =
        plain?.let { PATTERN.matchEntire(it) }?.let { Parts(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }

    @JvmStatic
    fun matches(plain: String?): Boolean = parse(plain) != null
}
