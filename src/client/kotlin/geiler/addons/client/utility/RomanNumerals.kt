package geiler.addons.client.utility

/** The one Roman numeral reader and writer (levels, tiers, floors). Callers keep their own "invalid" value. */
object RomanNumerals {
    private val VALUES = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
    private val NUMERALS = listOf(
        1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
        50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
    )

    /** Upper-case numeral to number; null for empty text or any other character (no case folding). */
    @JvmStatic
    fun parse(text: String): Int? {
        if (text.isEmpty()) return null
        var total = 0
        for (i in text.indices) {
            val value = VALUES[text[i]] ?: return null
            val next = if (i + 1 < text.length) VALUES[text[i + 1]] ?: return null else 0
            total += if (value < next) -value else value
        }
        return total
    }

    /** Number to numeral (`4` is `IV`, `40` is `XL`); "0" for zero or less. */
    @JvmStatic
    fun format(value: Int): String {
        if (value <= 0) return "0"
        var left = value
        return buildString { for ((v, s) in NUMERALS) while (left >= v) { append(s); left -= v } }
    }
}
