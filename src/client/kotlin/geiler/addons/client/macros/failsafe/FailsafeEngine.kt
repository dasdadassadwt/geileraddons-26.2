package geiler.addons.client.macros.failsafe

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** Severity emitted by the shared Failsafe Engine. */
enum class FailsafeVerdict {
    NONE,
    WARN,
    STOP,
}

/** One failsafe decision with machine-readable [kind] and human-readable [detail]. */
data class FailsafeEvent(
    val verdict: FailsafeVerdict,
    val kind: String,
    val detail: String,
)

/** One nearby player observation for [WatcherTracker]. */
data class WatcherSample(
    val id: String,
    val name: String,
    val distance: Double,
    val lookAngleDeg: Double,
    val hasLineOfSight: Boolean,
)

/**
 * Pure failsafe state machine for unexpected server rotations, hotbar slot swaps, screen opens, and teleports.
 *
 * Micro server rotations (`<= ignoreRotationDegrees`) are silently ignored. Larger rotations or unexpected
 * hotbar slot swaps enter a short grace window (`snapBackGraceMillis`): if the server immediately reverts to
 * the original orientation/slot, a [FailsafeVerdict.WARN] is emitted and the macro continues; if it does not
 * revert in time, [FailsafeVerdict.STOP] is emitted.
 */
class FailsafeTracker {
    private data class PendingRotation(
        val origYaw: Float,
        val origPitch: Float,
        val flippedYaw: Float,
        val flippedPitch: Float,
        val deltaDeg: Double,
        val startedMs: Long,
        val deadlineMs: Long,
    )

    private data class PendingSlotSwap(
        val origSlot: Int,
        val swappedSlot: Int,
        val startedMs: Long,
        val deadlineMs: Long,
    )

    private var pendingRotation: PendingRotation? = null
    private var pendingSlot: PendingSlotSwap? = null

    /** True while waiting out a short snap-back grace window (macros pause clicks during this tiny check). */
    fun isPendingHold(): Boolean = pendingRotation != null || pendingSlot != null

    fun reset() {
        pendingRotation = null
        pendingSlot = null
    }

    /** Evaluates a server rotation change from `ClientboundPlayerPositionPacket`. */
    fun onServerRotation(
        nowMs: Long,
        yawBefore: Float,
        pitchBefore: Float,
        yawAfter: Float,
        pitchAfter: Float,
        expected: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || !config.rotationCheck || expected) {
            if (expected) pendingRotation = null
            return null
        }
        val active = pendingRotation
        if (active != null) {
            if (angleDelta(active.origYaw, active.origPitch, yawAfter, pitchAfter) <= config.rotationRevertToleranceDegrees) {
                pendingRotation = null
                return if (config.warnOnTransientRotation) {
                    FailsafeEvent(
                        FailsafeVerdict.WARN,
                        "transient_rotation",
                        "server rotated ${fmt(active.deltaDeg)} deg and snapped back in ${nowMs - active.startedMs} ms",
                    )
                } else {
                    null
                }
            }
            return null
        }
        val delta = angleDelta(yawBefore, pitchBefore, yawAfter, pitchAfter)
        if (delta <= config.ignoreRotationDegrees) return null
        pendingRotation = PendingRotation(
            origYaw = yawBefore,
            origPitch = pitchBefore,
            flippedYaw = yawAfter,
            flippedPitch = pitchAfter,
            deltaDeg = delta,
            startedMs = nowMs,
            deadlineMs = nowMs + config.snapBackGraceMillis,
        )
        return null
    }

    /** Evaluates a server-sent hotbar slot change (`ClientboundSetHeldSlotPacket`). */
    fun onServerSlotSwap(
        nowMs: Long,
        slotBefore: Int,
        slotAfter: Int,
        expected: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || !config.slotSwapCheck || expected) {
            if (expected) pendingSlot = null
            return null
        }
        val active = pendingSlot
        if (active != null) {
            if (slotAfter == active.origSlot) {
                pendingSlot = null
                return if (config.warnOnTransientSlotSwap) {
                    FailsafeEvent(
                        FailsafeVerdict.WARN,
                        "transient_slot_swap",
                        "server swapped slot ${active.origSlot + 1}->${active.swappedSlot + 1} and reverted in ${nowMs - active.startedMs} ms",
                    )
                } else {
                    null
                }
            }
            return null
        }
        if (slotBefore == slotAfter) return null
        pendingSlot = PendingSlotSwap(
            origSlot = slotBefore,
            swappedSlot = slotAfter,
            startedMs = nowMs,
            deadlineMs = nowMs + config.snapBackGraceMillis,
        )
        return null
    }

    /** Evaluates a server position jump from `ClientboundPlayerPositionPacket`. */
    fun onServerTeleport(
        nowMs: Long,
        distanceMoved: Double,
        expected: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || !config.unexpectedTeleportCheck || expected) return null
        if (distanceMoved > config.unexpectedTeleportBlocks) {
            pendingRotation = null
            return FailsafeEvent(
                FailsafeVerdict.STOP,
                "unexpected_teleport",
                "unexpected server teleport of ${fmt(distanceMoved)} blocks",
            )
        }
        return null
    }

    /** Evaluates an open screen / menu. */
    fun onScreenOpen(screenName: String?, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.stopOnScreenOpen || screenName.isNullOrBlank()) return null
        return FailsafeEvent(FailsafeVerdict.STOP, "screen_open", "menu opened ($screenName)")
    }

    /** Checks active snap-back grace windows every tick; returns WARN on revert or STOP on expiry. */
    fun tickPending(
        nowMs: Long,
        currentYaw: Float,
        currentPitch: Float,
        currentSlot: Int,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled) {
            reset()
            return null
        }
        val rot = pendingRotation
        if (rot != null) {
            if (angleDelta(rot.origYaw, rot.origPitch, currentYaw, currentPitch) <= config.rotationRevertToleranceDegrees) {
                pendingRotation = null
                if (config.warnOnTransientRotation) {
                    return FailsafeEvent(
                        FailsafeVerdict.WARN,
                        "transient_rotation",
                        "server rotated ${fmt(rot.deltaDeg)} deg and snapped back in ${nowMs - rot.startedMs} ms",
                    )
                }
            } else if (nowMs >= rot.deadlineMs) {
                pendingRotation = null
                return FailsafeEvent(
                    FailsafeVerdict.STOP,
                    "server_rotation",
                    "sustained server rotation of ${fmt(rot.deltaDeg)} deg (did not snap back within ${config.snapBackGraceMillis} ms)",
                )
            }
        }
        val slot = pendingSlot
        if (slot != null) {
            if (currentSlot == slot.origSlot) {
                pendingSlot = null
                if (config.warnOnTransientSlotSwap) {
                    return FailsafeEvent(
                        FailsafeVerdict.WARN,
                        "transient_slot_swap",
                        "server swapped slot ${slot.origSlot + 1}->${slot.swappedSlot + 1} and reverted in ${nowMs - slot.startedMs} ms",
                    )
                }
            } else if (nowMs >= slot.deadlineMs) {
                pendingSlot = null
                return FailsafeEvent(
                    FailsafeVerdict.STOP,
                    "server_slot_swap",
                    "sustained server hotbar swap ${slot.origSlot + 1}->${slot.swappedSlot + 1} (did not revert within ${config.snapBackGraceMillis} ms)",
                )
            }
        }
        return null
    }

    companion object {
        @JvmStatic
        fun wrapDegrees(angle: Float): Float {
            var a = angle % 360.0f
            if (a >= 180.0f) a -= 360.0f
            if (a < -180.0f) a += 360.0f
            return a
        }

        @JvmStatic
        fun angleDelta(yawBefore: Float, pitchBefore: Float, yawAfter: Float, pitchAfter: Float): Double {
            val dy = abs(wrapDegrees(yawAfter - yawBefore)).toDouble()
            val dp = abs(pitchAfter - pitchBefore).toDouble()
            return hypot(dy, dp)
        }

        private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)
    }
}

/**
 * Tracks real players looking steadily at the user so brief glances are ignored while sustained stares emit a WARN alert.
 */
class WatcherTracker {
    private val stareSinceMs = HashMap<String, Long>()
    private val lastAlertMs = HashMap<String, Long>()

    fun reset() {
        stareSinceMs.clear()
        lastAlertMs.clear()
    }

    fun sample(nowMs: Long, observers: List<WatcherSample>, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.watcherAlert) {
            stareSinceMs.clear()
            return null
        }
        val stillWatching = HashSet<String>()
        val needMs = (config.watcherSeconds * 1000.0).toLong().coerceAtLeast(500L)
        val cooldownMs = (config.watcherCooldownSeconds * 1000.0).toLong().coerceAtLeast(1_000L)
        var fired: FailsafeEvent? = null

        for (obs in observers) {
            val staring = obs.distance <= config.watcherRadius &&
                obs.hasLineOfSight &&
                obs.lookAngleDeg <= config.watcherConeDegrees
            if (!staring) continue
            stillWatching.add(obs.id)
            val since = stareSinceMs.getOrPut(obs.id) { nowMs }
            val elapsed = nowMs - since
            if (elapsed >= needMs && fired == null) {
                val last = lastAlertMs[obs.id]
                if (last == null || nowMs - last >= cooldownMs) {
                    lastAlertMs[obs.id] = nowMs
                    fired = FailsafeEvent(
                        FailsafeVerdict.WARN,
                        "player_watching",
                        String.format(
                            Locale.ROOT,
                            "%s has been watching you for %.1f s (%.1f m away)",
                            obs.name, elapsed / 1000.0, obs.distance,
                        ),
                    )
                }
            }
        }
        stareSinceMs.keys.retainAll(stillWatching)
        return fired
    }
}
