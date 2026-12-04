package geiler.addons.client.slayer

/**
 * Name, health and hit-shield text for Mob Health Display. Pure. The phase split (Voidgloom in thirds, tier 4 in
 * sixths; Demonlord in halves, tier 3 and up in thirds; the rest one phase) follows SkyHanni's damage indicator.
 */
object MobHealthText {
    class Reading(val current: Long, val max: Long?)

    private const val NUMBER = """(\d[\d,]*(?:\.\d+)?\s*[kKmMbB]?)"""
    private val BOTH = Regex("$NUMBER\\s*/\\s*$NUMBER❤")
    private val HITS = Regex("""(\d+) Hits?\b""")

    @JvmStatic
    fun read(label: String?): Reading? {
        if (label == null) return null
        BOTH.find(label)?.let { match ->
            val current = SlayerHudText.parseHealth(match.groupValues[1] + "❤") ?: return null
            return Reading(current, SlayerHudText.parseHealth(match.groupValues[2] + "❤"))
        }
        return SlayerHudText.parseHealth(label)?.let { Reading(it, null) }
    }

    @JvmStatic
    fun hits(label: String?): Int? = HITS.find(label ?: "")?.groupValues?.get(1)?.toIntOrNull()

    /** `Eman T4`, or just `Eman` while the tier is unknown. */
    @JvmStatic
    fun shortName(family: SlayerRules.Family, tier: Int?): String = withTier(
        when (family) {
            SlayerRules.Family.REVENANT -> "Rev"
            SlayerRules.Family.TARANTULA -> "Tara"
            SlayerRules.Family.SVEN -> "Sven"
            SlayerRules.Family.VOIDGLOOM -> "Eman"
            SlayerRules.Family.DEMONLORD -> "Blaze"
            SlayerRules.Family.VAMPIRE -> "Vamp"
        },
        tier,
    )

    /** [SlayerBossPhases] lists the Tarantula tier 5 second stage as a sixth tier. */
    @JvmStatic
    fun withTier(name: String, tier: Int?): String = if (tier == null) name else "$name T${minOf(tier, 5)}"

    @JvmStatic
    fun phases(family: SlayerRules.Family, tier: Int?): Int = when {
        tier == null -> 1
        family == SlayerRules.Family.VOIDGLOOM -> if (tier >= 4) 6 else 3
        family == SlayerRules.Family.DEMONLORD -> if (tier >= 3) 3 else 2
        else -> 1
    }

    /** The health line for a [mode] of the module's Health setting; null when it shows nothing. */
    @JvmStatic
    fun healthLine(mode: String, reading: Reading, tableMax: Long?, phases: Int, percent: Boolean): String? {
        if (mode == OFF) return null
        val max = (reading.max ?: tableMax)?.takeIf { it > 0 }
        var shown = reading.current
        var full = max
        if (mode == PHASE && max != null && phases > 1 && max >= phases) {
            full = max / phases
            shown -= full * ((shown - 1) / full).coerceIn(0L, phases - 1L)
        }
        val text = SlayerHudText.formatHealth(shown) +
            if (mode == TOTAL_MAX && max != null) " / ${SlayerHudText.formatHealth(max)}" else "❤"
        return if (percent && full != null) "$text · ${(shown * 100 / full).coerceAtMost(100L)}%" else text
    }

    const val OFF = "Off"
    const val PHASE = "Left In Phase"
    const val TOTAL = "Total"
    const val TOTAL_MAX = "Total / Maximum"
}
