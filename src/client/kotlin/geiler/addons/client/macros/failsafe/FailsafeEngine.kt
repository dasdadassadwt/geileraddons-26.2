package geiler.addons.client.macros.failsafe

import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Severity emitted by the shared Failsafe Engine. */
enum class FailsafeVerdict {
    NONE,
    PAUSE,
    WARN,
    LOBBY_HOP,
    STOP,
}

/** One failsafe decision with machine-readable [kind], human-readable [detail], and optional [soundOverride]. */
data class FailsafeEvent @JvmOverloads constructor(
    val verdict: FailsafeVerdict,
    val kind: String,
    val detail: String,
    val soundOverride: String? = null,
)

/** Destination/ray anchor for verifying that an expected teleport actually landed where the macro aimed. */
data class ExpectedMove @JvmOverloads constructor(
    val kind: String,
    val fromX: Double,
    val fromY: Double,
    val fromZ: Double,
    val predX: Double,
    val predY: Double,
    val predZ: Double,
    val dirX: Double = Double.NaN,
    val dirY: Double = Double.NaN,
    val dirZ: Double = Double.NaN,
)

/**
 * Pure failsafe state machine for unexpected server rotations, forced look-at, hotbar slot swaps,
 * packet/tick screen opens, destination-verified teleports, rubberband storms, and unexpected velocity.
 *
 * Key WP-1 invariant (zero autocorrect):
 * - Snap-back detection relies strictly on server-sent packets ([onServerRotation] / [onServerSlotSwap]) —
 *   NEVER on client-side yaw/pitch or hotbar drift inside [tickPending].
 * - Even when the server snaps back, a humanized post-revert pause ([FailsafeConfig.postRevertResumeDelayMs])
 *   keeps macro look & movement frozen briefly so the client never snaps back on tick 0.
 */
class FailsafeTracker {
    private data class PendingRotation(
        val origYaw: Float,
        val origPitch: Float,
        val flippedYaw: Float,
        val flippedPitch: Float,
        val deltaDeg: Double,
        val bigRotation: Boolean,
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
    private var postRevertResumeUntilMs = 0L
    private var postRevertHoldActive = false
    private val recentMiniTeleports = ArrayDeque<Long>()

    /** True while waiting out a snap-back grace window or post-revert humanized resume pause. */
    fun isPendingHold(): Boolean = pendingRotation != null || pendingSlot != null || postRevertHoldActive

    /** Time-aware version of [isPendingHold] that also expires post-revert pauses automatically. */
    fun isPendingHold(nowMs: Long): Boolean {
        if (postRevertHoldActive && nowMs >= postRevertResumeUntilMs) {
            postRevertHoldActive = false
            postRevertResumeUntilMs = 0L
        }
        return pendingRotation != null || pendingSlot != null || postRevertHoldActive
    }

    /** True strictly while holding in the post-revert human reaction pause after a transient snap-back. */
    fun isPostRevertPause(nowMs: Long): Boolean = postRevertHoldActive && nowMs < postRevertResumeUntilMs

    /** True if the active pending rotation exceeded [FailsafeConfig.bigRotationDegrees]. */
    fun isBigRotationPending(): Boolean = pendingRotation?.bigRotation == true

    fun reset() {
        pendingRotation = null
        pendingSlot = null
        postRevertResumeUntilMs = 0L
        postRevertHoldActive = false
        recentMiniTeleports.clear()
    }

    /** Evaluates a server rotation change from `ClientboundPlayerPositionPacket` or `ClientboundPlayerLookAtPacket`. */
    @JvmOverloads
    fun onServerRotation(
        nowMs: Long,
        yawBefore: Float,
        pitchBefore: Float,
        yawAfter: Float,
        pitchAfter: Float,
        expected: Boolean,
        config: FailsafeConfig,
        jitter01: Double = ThreadLocalRandom.current().nextDouble(),
    ): FailsafeEvent? {
        if (!config.enabled || !config.rotationCheck || expected) {
            if (expected) pendingRotation = null
            return null
        }
        val active = pendingRotation
        if (active != null) {
            if (angleDelta(active.origYaw, active.origPitch, yawAfter, pitchAfter) <= config.rotationRevertToleranceDegrees) {
                pendingRotation = null
                armPostRevertPause(nowMs, config.postRevertResumeDelayMs, jitter01)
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
            bigRotation = delta >= config.bigRotationDegrees,
            startedMs = nowMs,
            deadlineMs = nowMs + config.snapBackGraceMillis,
        )
        return null
    }

    /** Evaluates a server-sent hotbar slot change (`ClientboundSetHeldSlotPacket`). */
    @JvmOverloads
    fun onServerSlotSwap(
        nowMs: Long,
        slotBefore: Int,
        slotAfter: Int,
        expected: Boolean,
        config: FailsafeConfig,
        jitter01: Double = ThreadLocalRandom.current().nextDouble(),
    ): FailsafeEvent? {
        if (!config.enabled || !config.slotSwapCheck || expected) {
            if (expected) pendingSlot = null
            return null
        }
        val active = pendingSlot
        if (active != null) {
            if (slotAfter == active.origSlot) {
                pendingSlot = null
                armPostRevertPause(nowMs, config.postRevertResumeDelayMs, jitter01)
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

    /**
     * Evaluates a server position jump from `ClientboundPlayerPositionPacket` with optional destination/ray
     * verification against [expectedMove] and rolling rubberband/mini-TP storm detection.
     */
    fun onServerTeleport(
        nowMs: Long,
        beforeX: Double,
        beforeY: Double,
        beforeZ: Double,
        afterX: Double,
        afterY: Double,
        afterZ: Double,
        expected: Boolean,
        expectedMove: ExpectedMove?,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled) return null
        val dist = dist3(beforeX, beforeY, beforeZ, afterX, afterY, afterZ)
        if (expected) {
            if (expectedMove != null && config.verifyExpectedTeleport && config.unexpectedTeleportCheck &&
                dist > config.unexpectedTeleportBlocks
            ) {
                if (!matchesExpectedMove(beforeX, beforeY, beforeZ, afterX, afterY, afterZ, expectedMove, config)) {
                    pendingRotation = null
                    val err = dist3(afterX, afterY, afterZ, expectedMove.predX, expectedMove.predY, expectedMove.predZ)
                    return FailsafeEvent(
                        FailsafeVerdict.STOP,
                        "unexpected_teleport_mismatch",
                        "expected ${expectedMove.kind} landing mismatch (moved ${fmt(dist)} m, err=${fmt(err)} m from predicted)",
                    )
                }
            }
            return null
        }
        return onUnexpectedMoveDistance(nowMs, dist, config)
    }

    /** Distance-only overload for unexpected server teleports and rubberband storms. */
    fun onServerTeleport(
        nowMs: Long,
        distanceMoved: Double,
        expected: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || expected) return null
        return onUnexpectedMoveDistance(nowMs, distanceMoved, config)
    }

    private fun onUnexpectedMoveDistance(nowMs: Long, distanceMoved: Double, config: FailsafeConfig): FailsafeEvent? {
        if (config.unexpectedTeleportCheck && distanceMoved > config.unexpectedTeleportBlocks) {
            pendingRotation = null
            return FailsafeEvent(
                FailsafeVerdict.STOP,
                "unexpected_teleport",
                "unexpected server teleport of ${fmt(distanceMoved)} blocks",
            )
        }
        if (config.rubberbandCheck &&
            distanceMoved >= RUBBERBAND_MIN_BLOCKS &&
            distanceMoved <= config.unexpectedTeleportBlocks
        ) {
            while (recentMiniTeleports.isNotEmpty() && nowMs - recentMiniTeleports.peekFirst() > config.rubberbandWindowMillis) {
                recentMiniTeleports.removeFirst()
            }
            recentMiniTeleports.addLast(nowMs)
            val hits = recentMiniTeleports.size
            if (hits >= config.rubberbandCount) {
                recentMiniTeleports.clear()
                pendingRotation = null
                val verdict = if (config.rubberbandStopsMacro) FailsafeVerdict.STOP else FailsafeVerdict.WARN
                return FailsafeEvent(
                    verdict,
                    "rubberband_storm",
                    "rubberband storm: $hits mini-teleports in ${config.rubberbandWindowMillis} ms (last ${fmt(distanceMoved)} m)",
                )
            }
            if (config.rubberbandCount >= 2 && hits == config.rubberbandCount - 1) {
                return FailsafeEvent(
                    FailsafeVerdict.WARN,
                    "rubberband_warning",
                    "rubberbanding detected ($hits/${config.rubberbandCount} mini-teleports in ${config.rubberbandWindowMillis} ms)",
                )
            }
        }
        return null
    }

    /** Evaluates a server-sent entity velocity packet (`ClientboundSetEntityMotionPacket`) for the local player. */
    fun onServerVelocity(
        nowMs: Long,
        vx: Double,
        vy: Double,
        vz: Double,
        expected: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || !config.velocityCheck || expected) return null
        val horiz = hypot(vx, vz)
        if (horiz >= config.velocityHorizontalThreshold || vy >= config.velocityUpwardThreshold) {
            pendingRotation = null
            return FailsafeEvent(
                FailsafeVerdict.STOP,
                "unexpected_velocity",
                String.format(
                    Locale.ROOT,
                    "unexpected server velocity (vx=%.2f, vy=%.2f, vz=%.2f; horiz=%.2f)",
                    vx, vy, vz, horiz,
                ),
            )
        }
        return null
    }

    /** Evaluates a packet-level server container / book / sign open (never suppressed by grace flags). */
    fun onPacketScreenOpen(kind: String, title: String?, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.packetScreenStop) return null
        pendingRotation = null
        pendingSlot = null
        val label = title?.trim()?.takeIf { it.isNotEmpty() } ?: kind
        return FailsafeEvent(
            FailsafeVerdict.STOP,
            "server_screen_open",
            "server opened $kind ($label)",
        )
    }

    /** Evaluates a tick-polled open screen / menu (fallback for client-opened menus). */
    fun onScreenOpen(screenName: String?, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled || !config.stopOnScreenOpen || screenName.isNullOrBlank()) return null
        return FailsafeEvent(FailsafeVerdict.STOP, "screen_open", "menu opened ($screenName)")
    }

    /**
     * Advances snap-back grace deadlines and post-revert pause every tick.
     *
     * Strictly server-packet-only revert: client-side [currentYaw]/[currentPitch]/[currentSlot] NEVER clear a
     * pending server rotation or slot swap — only a matching server packet can revert it.
     */
    fun tickPending(
        nowMs: Long,
        @Suppress("UNUSED_PARAMETER") currentYaw: Float,
        @Suppress("UNUSED_PARAMETER") currentPitch: Float,
        @Suppress("UNUSED_PARAMETER") currentSlot: Int,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled) {
            reset()
            return null
        }
        if (postRevertHoldActive && nowMs >= postRevertResumeUntilMs) {
            postRevertHoldActive = false
            postRevertResumeUntilMs = 0L
        }
        val rot = pendingRotation
        if (rot != null && nowMs >= rot.deadlineMs) {
            pendingRotation = null
            postRevertHoldActive = false
            postRevertResumeUntilMs = 0L
            return FailsafeEvent(
                FailsafeVerdict.STOP,
                "server_rotation",
                "sustained server rotation of ${fmt(rot.deltaDeg)} deg (did not snap back within ${config.snapBackGraceMillis} ms)",
            )
        }
        val slot = pendingSlot
        if (slot != null && nowMs >= slot.deadlineMs) {
            pendingSlot = null
            postRevertHoldActive = false
            postRevertResumeUntilMs = 0L
            return FailsafeEvent(
                FailsafeVerdict.STOP,
                "server_slot_swap",
                "sustained server hotbar swap ${slot.origSlot + 1}->${slot.swappedSlot + 1} (did not revert within ${config.snapBackGraceMillis} ms)",
            )
        }
        return null
    }

    private fun armPostRevertPause(nowMs: Long, baseDelayMs: Long, jitter01: Double) {
        if (baseDelayMs <= 0L) return
        val delay = computePostRevertDelayMs(baseDelayMs, jitter01)
        if (delay > 0L) {
            postRevertHoldActive = true
            postRevertResumeUntilMs = maxOf(postRevertResumeUntilMs, nowMs + delay)
        }
    }

    companion object {
        const val RUBBERBAND_MIN_BLOCKS = 0.35
        const val AOTV_MAX_PERP_DEVIATION = 5.0
        const val AOTV_MIN_FORWARD_BLOCKS = -2.0
        const val AOTV_MAX_FORWARD_BLOCKS = 22.0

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

        /** Humanized post-revert pause around [baseDelayMs]: e.g. 250 ms -> [180, 340] ms. */
        @JvmStatic
        fun computePostRevertDelayMs(baseDelayMs: Long, random01: Double): Long {
            if (baseDelayMs <= 0L) return 0L
            val u = random01.coerceIn(0.0, 1.0)
            val factor = 0.72 + u * 0.64 // 0.72x .. 1.36x (250ms -> 180..340ms)
            return (baseDelayMs * factor).roundToLong().coerceAtLeast(1L)
        }

        /** Verifies whether an actual server landing `(afterX, afterY, afterZ)` fits the expected teleport envelope. */
        @JvmStatic
        fun matchingMove(
            beforeX: Double,
            beforeY: Double,
            beforeZ: Double,
            afterX: Double,
            afterY: Double,
            afterZ: Double,
            moves: List<ExpectedMove>,
            config: FailsafeConfig,
        ): Int = moves.indices
            .filter { matchesExpectedMove(beforeX, beforeY, beforeZ, afterX, afterY, afterZ, moves[it], config) }
            .minByOrNull { dist3(afterX, afterY, afterZ, moves[it].predX, moves[it].predY, moves[it].predZ) } ?: -1

        /** The move of [moves] (oldest first) a landing belongs to, or the newest when it fits none. */
        @JvmStatic
        fun landedMove(
            beforeX: Double,
            beforeY: Double,
            beforeZ: Double,
            afterX: Double,
            afterY: Double,
            afterZ: Double,
            moves: List<ExpectedMove>,
            config: FailsafeConfig,
        ): ExpectedMove? =
            moves.getOrNull(matchingMove(beforeX, beforeY, beforeZ, afterX, afterY, afterZ, moves, config)) ?: moves.lastOrNull()

        @JvmStatic
        fun matchesExpectedMove(
            beforeX: Double,
            beforeY: Double,
            beforeZ: Double,
            afterX: Double,
            afterY: Double,
            afterZ: Double,
            expected: ExpectedMove,
            config: FailsafeConfig,
        ): Boolean {
            val errToPred = dist3(afterX, afterY, afterZ, expected.predX, expected.predY, expected.predZ)
            if (expected.kind.equals("EW", ignoreCase = true) || expected.kind.equals("ETHERWARP", ignoreCase = true)) {
                return errToPred <= config.expectedTeleportToleranceBlocks
            }
            if (errToPred <= config.expectedTeleportToleranceBlocks) return true

            // AOTV / HOP / LAUNCH / RESCUE: verify landing lies along the click ray (allows forward overshoot,
            // rejects backwards, sideways, or far unrelated check-platform teleports).
            var ux: Double
            var uy: Double
            var uz: Double
            if (!expected.dirX.isNaN() && !expected.dirY.isNaN() && !expected.dirZ.isNaN()) {
                val len = sqrt(expected.dirX * expected.dirX + expected.dirY * expected.dirY + expected.dirZ * expected.dirZ)
                if (len < 1.0E-6) return false
                ux = expected.dirX / len
                uy = expected.dirY / len
                uz = expected.dirZ / len
            } else {
                val dx = expected.predX - expected.fromX
                val dy = expected.predY - expected.fromY
                val dz = expected.predZ - expected.fromZ
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                if (len < 1.0E-6) return false
                ux = dx / len
                uy = dy / len
                uz = dz / len
            }

            return fitsRayEnvelope(beforeX, beforeY, beforeZ, afterX, afterY, afterZ, ux, uy, uz) ||
                fitsRayEnvelope(expected.fromX, expected.fromY, expected.fromZ, afterX, afterY, afterZ, ux, uy, uz)
        }

        private fun fitsRayEnvelope(
            originX: Double,
            originY: Double,
            originZ: Double,
            afterX: Double,
            afterY: Double,
            afterZ: Double,
            ux: Double,
            uy: Double,
            uz: Double,
        ): Boolean {
            val dx = afterX - originX
            val dy = afterY - originY
            val dz = afterZ - originZ
            val forward = dx * ux + dy * uy + dz * uz
            if (forward < AOTV_MIN_FORWARD_BLOCKS || forward > AOTV_MAX_FORWARD_BLOCKS) return false
            val px = dx - forward * ux
            val py = dy - forward * uy
            val pz = dz - forward * uz
            val perp = sqrt(px * px + py * py + pz * pz)
            return perp <= AOTV_MAX_PERP_DEVIATION
        }

        private fun dist3(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double {
            val dx = x1 - x2
            val dy = y1 - y2
            val dz = z1 - z2
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)
    }
}
