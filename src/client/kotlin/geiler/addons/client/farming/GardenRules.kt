package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import java.util.Locale

/** The `RARE CROP!` drop lines, after SkyHanni's Burrowing Spores notifier (`VERY RARE CROP! Burrowing Spores`), generalised to any item. */
object RareCropRules {
    private val DROP = Regex("^(VERY )?RARE CROP! (\\S.*)$")
    private val TRAILING_BRACKET = Regex("\\s*[(\\[].*$")

    /** The item name of a drop line, or null for any other line. */
    @JvmStatic
    fun name(plain: String): String? {
        val match = DROP.find(plain.trim()) ?: return null
        return match.groupValues[2].replace(TRAILING_BRACKET, "").trim().takeIf { it.isNotEmpty() }
    }

    @JvmStatic
    fun isVeryRare(plain: String): Boolean = DROP.find(plain.trim())?.groupValues?.get(1)?.isNotEmpty() == true
}

/** The Composter tab-list widget (`Organic Matter`, `Fuel`, `Time Left`, `Stored Compost` rows), as SkyHanni's Composter Display reads it. */
object ComposterRules {
    class Data(val organicMatter: Long?, val fuel: Long?, val timeLeft: String?, val stored: String?)

    private val ROW = Regex("^(Organic Matter|Fuel|Time Left|Stored Compost):\\s*(.+)$")
    private const val MAX_ROWS = 6

    /** The block after the `Composter:` header, or null when the tab list has none. */
    @JvmStatic
    fun parse(lines: List<String>): Data? {
        val start = lines.indexOfFirst { clean(it) == "Composter:" }
        if (start < 0) return null
        var organic: Long? = null
        var fuel: Long? = null
        var time: String? = null
        var stored: String? = null
        for (raw in lines.drop(start + 1).take(MAX_ROWS)) {
            val row = clean(raw)
            if (row.isEmpty()) break
            val match = ROW.find(row) ?: break
            val value = match.groupValues[2]
            when (match.groupValues[1]) {
                "Organic Matter" -> organic = amount(value)
                "Fuel" -> fuel = amount(value)
                "Time Left" -> time = value
                else -> stored = value
            }
        }
        if (organic == null && fuel == null && time == null && stored == null) return null
        return Data(organic, fuel, time, stored)
    }

    /** `12.5k` and `1,234` as numbers; null when it is neither. */
    @JvmStatic
    fun amount(text: String): Long? {
        val value = text.trim().lowercase(Locale.ROOT).replace(",", "")
        val (digits, factor) = when {
            value.endsWith("k") -> value.dropLast(1) to 1_000.0
            value.endsWith("m") -> value.dropLast(1) to 1_000_000.0
            else -> value to 1.0
        }
        return digits.toDoubleOrNull()?.let { Math.round(it * factor) }
    }

    /** The first of Organic Matter and Fuel that is under its threshold (a threshold of 0 or less is off), or null. */
    @JvmStatic
    fun lowResource(data: Data, organicMin: Long, fuelMin: Long): String? = when {
        organicMin > 0 && data.organicMatter != null && data.organicMatter < organicMin -> "Organic Matter"
        fuelMin > 0 && data.fuel != null && data.fuel < fuelMin -> "Fuel"
        else -> null
    }

    @JvmStatic
    fun lines(data: Data): List<String> = listOf(
        "§bComposter",
        "Time Left: §f${data.timeLeft ?: "?"}",
        "Organic Matter: §a${data.organicMatter?.let { "%,d".format(Locale.ROOT, it) } ?: "?"}  §7Fuel: §a${data.fuel?.let { "%,d".format(Locale.ROOT, it) } ?: "?"}",
        "Stored Compost: §f${data.stored ?: "?"}",
    )

    /** Composter Upgrades menu items (`Composter Speed II`), after SkyHanni's `ComposterUpgradesData`. */
    val UPGRADES = listOf("Composter Speed", "Multi Drop", "Fuel Cap", "Organic Matter Cap", "Cost Reduction")
    const val UPGRADES_TITLE = "Composter Upgrades"
    private val UPGRADE = Regex("^(${UPGRADES.joinToString("|")})(?: ([IVXLC]+|\\d+))?$")

    /** The upgrade name and level of a Composter Upgrades item name, or null. */
    @JvmStatic
    fun upgrade(itemName: String): Pair<String, Int>? {
        val m = UPGRADE.matchEntire(clean(itemName)) ?: return null
        val level = m.groupValues[2].let { it.toIntOrNull() ?: roman(it) }
        return m.groupValues[1] to level
    }

    private fun roman(text: String): Int {
        val values = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)
        var total = 0
        for (i in text.indices) {
            val v = values[text[i]] ?: return 0
            val next = if (i + 1 < text.length) values[text[i + 1]] ?: 0 else 0
            total += if (v < next) -v else v
        }
        return total
    }

    /** `1h 2m 3s` (also `d`) as seconds; null when it has no time part. */
    @JvmStatic
    fun seconds(text: String): Long? {
        val parts = Regex("(\\d+)\\s*([dhms])").findAll(text.lowercase(Locale.ROOT)).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf {
            it.groupValues[1].toLong() * when (it.groupValues[2]) { "d" -> 86_400L; "h" -> 3_600L; "m" -> 60L; else -> 1L }
        }
    }

    /**
     * Seconds until the composter runs out of organic matter or fuel, after SkyHanni's `estimateEmptyTimeFromTab`: the
     * current compost's time left plus whole composts the lower resource still pays for. Null without known upgrades.
     */
    @JvmStatic
    fun emptySeconds(data: Data, upgrades: Map<String, Int>): Long? {
        if (upgrades.isEmpty()) return null
        val next = data.timeLeft?.takeIf { !it.equals("INACTIVE", true) }?.let(::seconds) ?: 0L
        val perCompost = 600.0 / (1 + (upgrades["Composter Speed"] ?: 0) * 0.2)
        val costFactor = 1.0 - (upgrades["Cost Reduction"] ?: 0) / 100.0
        val fraction = next / perCompost
        fun until(amount: Long, perUnit: Double): Double {
            val afterNext = amount - fraction * perUnit
            return perCompost * Math.floor(afterNext / perUnit)
        }
        val byMatter = until(data.organicMatter ?: 0L, 4_000.0 * costFactor)
        val byFuel = until(data.fuel ?: 0L, 2_000.0 * costFactor)
        return next + minOf(byMatter, byFuel).toLong()
    }

    /** SkyHanni's duration text: `1d 2h 3m 4s`, the largest [maxUnits] units that are not zero (all when 0). */
    @JvmStatic
    fun format(seconds: Long, maxUnits: Int = 0): String {
        val units = listOf(86_400L to "d", 3_600L to "h", 60L to "m", 1L to "s")
        var left = seconds.coerceAtLeast(0)
        val out = ArrayList<String>()
        for ((size, unit) in units) {
            val n = left / size
            left %= size
            if (n > 0) out.add("$n$unit")
        }
        if (out.isEmpty()) return "0s"
        return (if (maxUnits > 0) out.take(maxUnits) else out).joinToString(" ")
    }

    private fun clean(line: String): String = ChatText.stripSection(line).trim()
}
