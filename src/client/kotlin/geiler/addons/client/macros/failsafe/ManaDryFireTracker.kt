package geiler.addons.client.macros.failsafe

import geiler.addons.client.tree.ChatText
import java.util.ArrayDeque
import java.util.Locale
import java.util.regex.Pattern

/**
 * Pure resource / mana dry-fire failsafe tracker:
 * - Parses Hypixel SkyBlock actionbar mana segments (`1,250/1,400✎ Mana`).
 * - Watches chat refusal lines (`You don't have enough mana!`, `Not enough mana!`, `Not enough soulflow!`).
 * - Emits [FailsafeVerdict.PAUSE] (`mana_dry_fire`) to stop dry-firing clicks until mana recovers above threshold,
 *   auto-resuming cleanly once mana recovers or escalating to [FailsafeVerdict.STOP] (`mana_depleted`) if stuck
 *   depleted for `>= manaMaxPauseMillis`.
 */
class ManaDryFireTracker {
    data class ManaReading(val current: Int, val max: Int)

    private val recentRefusals = ArrayDeque<Long>()
    private var lastMana = -1
    private var lastMaxMana = -1
    private var lastManaMs = 0L
    private var pausedSinceMs = 0L
    private var lastRefusalMs = 0L
    private var pauseReason = ""

    fun isPaused(): Boolean = pausedSinceMs > 0L

    fun lastMana(): Int = lastMana

    fun lastMaxMana(): Int = lastMaxMana

    fun fresh(nowMs: Long): ManaReading? =
        if (isFresh(nowMs)) ManaReading(lastMana, lastMaxMana) else null

    private fun isFresh(nowMs: Long): Boolean = lastMana >= 0 && lastManaMs > 0L && nowMs - lastManaMs <= ACTIONBAR_STALE_MS

    fun reset() {
        recentRefusals.clear()
        lastMana = -1
        lastMaxMana = -1
        lastManaMs = 0L
        pausedSinceMs = 0L
        lastRefusalMs = 0L
        pauseReason = ""
    }

    /** Records an incoming actionbar (`overlay == true`) line. */
    fun onActionBar(nowMs: Long, rawLine: String?, config: FailsafeConfig) {
        if (!config.enabled || rawLine.isNullOrBlank()) return
        val reading = parseActionBarMana(rawLine) ?: return
        lastMana = reading.current
        lastMaxMana = reading.max
        lastManaMs = nowMs
    }

    /** Evaluates an incoming chat (`overlay == false`) line for mana / soulflow refusals. */
    fun onChat(nowMs: Long, rawLine: String?, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.manaDryFireGuard || rawLine.isNullOrBlank()) return null
        val refusalKind = classifyRefusal(rawLine) ?: return null
        while (recentRefusals.isNotEmpty() && nowMs - recentRefusals.peekFirst() > REFUSAL_WINDOW_MS) {
            recentRefusals.removeFirst()
        }
        recentRefusals.addLast(nowMs)
        lastRefusalMs = nowMs
        if (recentRefusals.size >= REFUSAL_TRIGGER_COUNT && pausedSinceMs == 0L) {
            pausedSinceMs = nowMs
            pauseReason = refusalKind
            return FailsafeEvent(
                FailsafeVerdict.PAUSE,
                "mana_dry_fire",
                "pausing macro: out of $refusalKind (${recentRefusals.size} refusals in ${REFUSAL_WINDOW_MS / 1000L}s)",
            )
        }
        return null
    }

    /** Advances pause / auto-resume / escalation timers once per tick. */
    fun tick(nowMs: Long, usingManaAbility: Boolean, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.manaDryFireGuard) {
            if (pausedSinceMs > 0L) clearPause()
            return null
        }

        val freshActionBar = isFresh(nowMs)
        if (pausedSinceMs == 0L) {
            if (usingManaAbility && freshActionBar && lastMana < config.manaPauseBelow) {
                pausedSinceMs = nowMs
                pauseReason = "mana"
                return FailsafeEvent(
                    FailsafeVerdict.PAUSE,
                    "mana_dry_fire",
                    "pausing macro: low mana ($lastMana/$lastMaxMana < ${config.manaPauseBelow})",
                )
            }
            return null
        }

        // Auto-resume check: soulflow refusals cannot resume purely on actionbar mana (actionbar does not show soulflow).
        if (pauseReason != "soulflow") {
            if (freshActionBar) {
                val pct25 = if (lastMaxMana > 0) (lastMaxMana * 0.25).toInt() else config.manaResumeAbove
                val resumeTarget = minOf(config.manaResumeAbove, pct25).coerceAtLeast(config.manaPauseBelow)
                if (lastMana >= resumeTarget) {
                    clearPause()
                    return null
                }
            } else if (lastRefusalMs > 0L && nowMs - lastRefusalMs >= FALLBACK_NO_ACTIONBAR_RESUME_MS) {
                clearPause()
                return null
            }
        }

        // Escalate to STOP if continuously paused past manaMaxPauseMillis.
        val waited = nowMs - pausedSinceMs
        if (waited >= config.manaMaxPauseMillis) {
            val detail = when {
                pauseReason == "soulflow" -> "soulflow remained depleted for $waited ms"
                freshActionBar -> "mana stayed depleted ($lastMana/$lastMaxMana) for $waited ms"
                else -> "mana remained depleted for $waited ms"
            }
            clearPause()
            return FailsafeEvent(FailsafeVerdict.STOP, "mana_depleted", detail)
        }
        return null
    }

    private fun clearPause() {
        pausedSinceMs = 0L
        pauseReason = ""
        recentRefusals.clear()
    }

    companion object {
        private const val REFUSAL_WINDOW_MS = 3_000L
        private const val REFUSAL_TRIGGER_COUNT = 2
        private const val ACTIONBAR_STALE_MS = 3_500L
        private const val FALLBACK_NO_ACTIONBAR_RESUME_MS = 2_500L

        private val MANA_PATTERN = Pattern.compile("([\\d,]+)\\s*/\\s*([\\d,]+)\\s*(?:\\u270E\\s*)?Mana\\b", Pattern.CASE_INSENSITIVE)

        @JvmStatic
        fun parseActionBarMana(rawLine: String?): ManaReading? {
            if (rawLine.isNullOrBlank()) return null
            val plain = ChatText.plain(rawLine)
            val m = MANA_PATTERN.matcher(plain)
            if (!m.find()) return null
            val cur = m.group(1).replace(",", "").toIntOrNull() ?: return null
            val max = m.group(2).replace(",", "").toIntOrNull() ?: return null
            if (cur < 0 || max <= 0) return null
            return ManaReading(cur, max)
        }

        @JvmStatic
        fun classifyRefusal(rawLine: String?): String? {
            if (rawLine.isNullOrBlank()) return null
            val lower = ChatText.plain(rawLine).lowercase(Locale.ROOT)
            if (lower.contains("not enough soulflow")) return "soulflow"
            if (lower.contains("don't have enough mana") || lower.contains("not enough mana")) return "mana"
            return null
        }
    }
}
