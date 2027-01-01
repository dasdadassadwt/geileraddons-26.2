package geiler.addons.client.fishing

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure state machine for Auto Hook: reels in on a bite (pre-fire or randomized reaction delay), optionally runs a
 * post-reel Hyperion or Flaming Flay click sequence with per-click delays, then restores the rod slot and recasts.
 */
class FishingAutoHookState {
    enum class AfterReelAction { NOTHING, HYPERION, FLAMING_FLAY }
    enum class Phase { IDLE, WAITING_REEL, WEAPON_USE, WAITING_RECAST, WAITING_RESTORE }
    enum class StepAction { NONE, REEL_IN, USE_WEAPON, RECAST_ROD, RESTORE_ROD }

    data class Config(
        val preFire: Boolean,
        val reactionMinMs: Long,
        val reactionMaxMs: Long,
        val afterReel: AfterReelAction,
        val weaponDelaysMs: List<Long>,
        val autoRecast: Boolean,
        val recastDelayMs: Long,
    )

    var phase: Phase = Phase.IDLE
        private set
    var savedRodSlot: Int = -1
        private set
    var weaponStep: Int = 0
        private set
    private var nextActionAtMs: Long = 0L

    fun isBusy(): Boolean = phase != Phase.IDLE

    fun reset() {
        phase = Phase.IDLE
        savedRodSlot = -1
        weaponStep = 0
        nextActionAtMs = 0L
    }

    /** Arms the reel-in timer when a new bite is detected. Ignored if a sequence is already running. */
    fun onBite(nowMs: Long, config: Config, rodSlot: Int, randomUnit: Double): Boolean {
        if (phase != Phase.IDLE) return false
        savedRodSlot = rodSlot
        weaponStep = 0
        val delay = if (config.preFire) 0L else computeReactionDelayMs(config.reactionMinMs, config.reactionMaxMs, randomUnit)
        phase = Phase.WAITING_REEL
        nextActionAtMs = nowMs + delay
        return true
    }

    /** Advances the state machine by one tick and returns the action to execute on this tick, if any. */
    fun tick(nowMs: Long, config: Config, hasWeaponSlot: Boolean): StepAction {
        if (phase == Phase.IDLE || nowMs < nextActionAtMs) return StepAction.NONE
        return when (phase) {
            Phase.IDLE -> StepAction.NONE
            Phase.WAITING_REEL -> {
                if (config.afterReel != AfterReelAction.NOTHING && config.weaponDelaysMs.isNotEmpty() && hasWeaponSlot) {
                    phase = Phase.WEAPON_USE
                    weaponStep = 0
                    nextActionAtMs = nowMs + config.weaponDelaysMs[0].coerceAtLeast(0L)
                } else if (config.autoRecast) {
                    phase = Phase.WAITING_RECAST
                    nextActionAtMs = nowMs + config.recastDelayMs.coerceAtLeast(0L)
                } else {
                    phase = Phase.IDLE
                }
                StepAction.REEL_IN
            }
            Phase.WEAPON_USE -> {
                weaponStep++
                if (weaponStep < config.weaponDelaysMs.size) {
                    nextActionAtMs = nowMs + config.weaponDelaysMs[weaponStep].coerceAtLeast(0L)
                } else if (config.autoRecast) {
                    phase = Phase.WAITING_RECAST
                    nextActionAtMs = nowMs + config.recastDelayMs.coerceAtLeast(0L)
                } else {
                    phase = Phase.WAITING_RESTORE
                    nextActionAtMs = nowMs + RESTORE_DELAY_MS
                }
                StepAction.USE_WEAPON
            }
            Phase.WAITING_RECAST -> {
                phase = Phase.IDLE
                StepAction.RECAST_ROD
            }
            Phase.WAITING_RESTORE -> {
                phase = Phase.IDLE
                StepAction.RESTORE_ROD
            }
        }
    }

    companion object {
        private const val RESTORE_DELAY_MS = 50L

        @JvmStatic
        fun computeReactionDelayMs(minMs: Long, maxMs: Long, randomUnit: Double): Long {
            val lo = min(minMs, maxMs).coerceAtLeast(0L)
            val hi = max(minMs, maxMs).coerceAtLeast(lo)
            if (lo == hi) return lo
            val clamped = randomUnit.coerceIn(0.0, 1.0)
            return lo + ((hi - lo) * clamped).roundToLong()
        }
    }
}
