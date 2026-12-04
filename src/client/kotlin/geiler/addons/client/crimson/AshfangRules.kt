package geiler.addons.client.crimson

import kotlin.math.roundToInt

/** Ashfang fight facts, after SkyHanni's Ashfang features (LGPL-2.1, behavior only, rewritten here). */
object AshfangRules {
    enum class Blaze(val color: Int) { FOLLOWER(0x555555), UNDERLING(0xFF5555), ACOLYTE(0x5555FF) }

    /** [blaze] null is Ashfang himself. */
    class Tag(val blaze: Blaze?, val fullHealth: Boolean)

    private val TAG = Regex("""\bAshfang(?: (Follower|Underling|Acolyte))? ([\d.,]+[kKMB]?)(?:/([\d.,]+[kKMB]?))?❤""")
    private val FREEZE = Regex("""^Ashfang Follower's Cryogenic Blast hit you for .* damage!$""")
    private val DAMAGE = Regex("""^[✧✯]?[\d,]+(?:\.\d+)?[kMBT]?[✧✯]?[❤+⚔☄♞✧✯]?$""")

    const val FREEZE_MS = 3_000L
    const val RESET_MS = 46_100L
    private const val WAVE_GAP_MS = 10_000L
    const val LABEL_RANGE = 15.0

    /** The Ashfang name tag in [plain], or null. A health value is required, so chat-like stands do not count. */
    fun tag(plain: String): Tag? {
        if ("Ashfang" !in plain) return null
        val match = TAG.find(plain) ?: return null
        val (kind, health, max) = match.destructured
        val blaze = Blaze.entries.firstOrNull { it.name.equals(kind, ignoreCase = true) }
        return Tag(blaze, max.isNotEmpty() && health == max)
    }

    fun isFreeze(plain: String): Boolean = FREEZE.matches(plain)

    fun isDamageSplash(plain: String): Boolean = DAMAGE.matches(plain)

    /** Opaque green next to the player, red at [LABEL_RANGE] blocks and beyond. */
    fun distanceColor(distance: Double): Int {
        val t = (distance / LABEL_RANGE).coerceIn(0.0, 1.0)
        fun mix(from: Int, to: Int) = (from + (to - from) * t).roundToInt()
        return (0xFF shl 24) or (mix(0x55, 0xFF) shl 16) or (mix(0xFF, 0x55) shl 8) or 0x55
    }

    /** Time until Ashfang pulls the underlings back, started by the first blaze of a wave. */
    class ResetClock {
        private var startMs: Long? = null

        fun blazeSeen(nowMs: Long) {
            val start = startMs
            if (start == null || nowMs - start >= WAVE_GAP_MS) startMs = nowMs
        }

        /** Null before the first wave; 0 once the reset is due. */
        fun remainingMs(nowMs: Long): Long? = startMs?.let { maxOf(0L, it + RESET_MS - nowMs) }

        fun clear() {
            startMs = null
        }
    }
}
