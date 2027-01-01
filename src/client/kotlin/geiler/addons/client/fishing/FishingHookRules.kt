package geiler.addons.client.fishing

import geiler.addons.client.tree.ChatText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Hook display rules, after Skyblocker's FishingHookDisplayHelper: Hypixel puts an armor stand on the hook whose name
 * counts down in seconds (`2.4`) once a fish is on its way and reads `!!!` when it bites. Pure so offline checks cover it.
 */
object FishingHookRules {
    /** Legacy 3D distance constant kept for compatibility with existing checks. */
    const val MAX_DISTANCE = 1.5

    /** Horizontal search radius around the bobber; absorbs bobbing and lag without stealing distant fishers' stands. */
    const val MAX_XZ_DISTANCE = 3.0

    /** Vertical search radius around the bobber; invisible full-height armor stands sit ~1.5-2.0 blocks below/above. */
    const val MAX_Y_DISTANCE = 4.0

    private val COUNTDOWN = Regex("""\d{1,2}\.\d""")
    private const val BITE = "!!!"
    private const val BITE_EPSILON = 0.001

    private val WITHER_BLADE_IDS = setOf("HYPERION", "VALKYRIE", "ASTRAEA", "SCYLLA", "NECRON_BLADE")
    private val WITHER_BLADE_NAMES = listOf("hyperion", "valkyrie", "astraea", "scylla", "necron's blade")

    /** Strips Minecraft formatting codes and trims surrounding whitespace. */
    @JvmStatic
    fun cleanText(plain: String?): String {
        if (plain.isNullOrEmpty()) return ""
        return ChatText.stripForMatch(plain)
    }

    /** A countdown such as `2.4` or `10.0`, or the bite marker. Anything else (damage tags, pet names) is not hook text. */
    @JvmStatic
    fun isHookText(plain: String?): Boolean {
        val text = cleanText(plain)
        return text.isNotEmpty() && (COUNTDOWN.matches(text) || text.contains(BITE))
    }

    /** The fish has bitten: reel in now. */
    @JvmStatic
    fun isBite(plain: String?): Boolean = cleanText(plain).contains(BITE)

    /** Parses a numeric countdown like `3.2` into seconds, or null if not a countdown (e.g. `!!!`). */
    @JvmStatic
    fun parseCountdownSeconds(plain: String?): Double? {
        val text = cleanText(plain)
        if (!COUNTDOWN.matches(text)) return null
        return text.toDoubleOrNull()
    }

    /** Uses the configured manual ping delay when > 0, otherwise falls back to the live measured ping. */
    @JvmStatic
    fun effectivePingMs(configuredMs: Int, measuredPingMs: Double): Double =
        if (configuredMs > 0) configuredMs.toDouble() else measuredPingMs.coerceAtLeast(0.0)

    /**
     * Adjusts a hook countdown by subtracting `pingMs / 1000.0` (e.g. 100 ms -> -0.1 s, so `3.2` becomes `3.1`).
     * When the adjusted timer reaches `<= 0.0`, returns `!!!` so the bite indicator and Auto Hook fire earlier.
     */
    @JvmStatic
    fun adjustForPing(rawText: String, pingMs: Double, enabled: Boolean): String {
        val cleaned = cleanText(rawText)
        if (cleaned.isEmpty()) return ""
        if (!enabled || !pingMs.isFinite() || pingMs <= 0.0 || isBite(cleaned)) return cleaned
        val seconds = parseCountdownSeconds(cleaned) ?: return cleaned
        val adjusted = seconds - (pingMs / 1000.0)
        if (adjusted <= BITE_EPSILON) return BITE
        return String.format(Locale.ROOT, "%.1f", adjusted)
    }

    @JvmStatic
    fun withinHook(distance: Double): Boolean = distance <= MAX_DISTANCE

    /** Separate horizontal and vertical bounds so tall invisible armor stands above/below the bobber are still matched. */
    @JvmStatic
    fun withinHook(dx: Double, dy: Double, dz: Double): Boolean =
        hypot(dx, dz) <= MAX_XZ_DISTANCE && abs(dy) <= MAX_Y_DISTANCE

    /** Lower is better: prioritizes horizontal alignment with the bobber over vertical offset. */
    @JvmStatic
    fun candidateScore(dx: Double, dy: Double, dz: Double): Double =
        hypot(dx, dz) * 4.0 + abs(dy)

    @JvmStatic
    fun isHyperionItem(skyblockId: String?, hoverName: String?): Boolean {
        val id = skyblockId?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (id in WITHER_BLADE_IDS) return true
        val name = cleanText(hoverName).lowercase(Locale.ROOT)
        return name.isNotEmpty() && WITHER_BLADE_NAMES.any { name.contains(it) }
    }

    @JvmStatic
    fun isFlamingFlayItem(skyblockId: String?, hoverName: String?): Boolean {
        val id = skyblockId?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (id == "FLAMING_FLAY") return true
        val name = cleanText(hoverName).lowercase(Locale.ROOT)
        return name.contains("flaming flay")
    }
}
