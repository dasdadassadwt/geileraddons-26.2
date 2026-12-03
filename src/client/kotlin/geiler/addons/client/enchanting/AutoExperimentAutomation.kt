package geiler.addons.client.enchanting

import geiler.addons.client.enchanting.AutoExperimentAutomation.Action
import java.util.function.LongUnaryOperator

/** Chronomatron automation API and value types used by the client adapter. */
class AutoExperimentAutomation {

    enum class Action {
        WAIT,
        CLICK,
        PAUSED,
        STOPPED,
        CLOSE_MENU,
    }

    @ConsistentCopyVisibility
    data class Snapshot private constructor(
        private val enabledValue: Boolean,
        private val gameEnabledValue: Boolean,
        private val contextValidValue: Boolean,
        private val screenIdentityValue: Any?,
        private val menuIdentityValue: Any?,
        private val typeValue: ExperimentType?,
        private val tierValue: ExperimentTier?,
        private val phaseValue: ExperimentPhase?,
        private val statusValue: String,
        private val sequenceAvailableValue: Boolean,
        private val currentIndexValue: Int,
        private val sequenceLengthValue: Int,
        private val expectedSlotIdValue: Int,
        private val completedRoundsValue: Int,
        private val milestoneReachedValue: Boolean,
    ) {
        fun enabled(): Boolean = enabledValue

        fun gameEnabled(): Boolean = gameEnabledValue

        fun contextValid(): Boolean = contextValidValue

        fun screenIdentity(): Any? = screenIdentityValue

        fun menuIdentity(): Any? = menuIdentityValue

        fun type(): ExperimentType? = typeValue

        fun tier(): ExperimentTier? = tierValue

        fun phase(): ExperimentPhase? = phaseValue

        fun status(): String = statusValue

        fun sequenceAvailable(): Boolean = sequenceAvailableValue

        fun currentIndex(): Int = currentIndexValue

        fun sequenceLength(): Int = sequenceLengthValue

        fun expectedSlotId(): Int = expectedSlotIdValue

        fun completedRounds(): Int = completedRoundsValue

        fun milestoneReached(): Boolean = milestoneReachedValue

        companion object {
            @JvmStatic
            fun of(
                enabled: Boolean,
                gameEnabled: Boolean,
                contextValid: Boolean,
                screenIdentity: Any?,
                menuIdentity: Any?,
                type: ExperimentType?,
                tier: ExperimentTier?,
                phase: ExperimentPhase?,
                status: String?,
                sequenceAvailable: Boolean,
                currentIndex: Int,
                sequenceLength: Int,
                expectedSlotId: Int,
                completedRounds: Int,
                milestoneReached: Boolean,
            ): Snapshot =
                Snapshot(
                    enabled,
                    gameEnabled,
                    contextValid,
                    screenIdentity,
                    menuIdentity,
                    type,
                    tier,
                    phase,
                    normalizeStatus(status),
                    sequenceAvailable,
                    nonNegative(currentIndex),
                    nonNegative(sequenceLength),
                    expectedSlotId,
                    atLeastMinusOne(completedRounds),
                    milestoneReached,
                )
        }
    }

    @ConsistentCopyVisibility
    data class Decision private constructor(
        private val actionValue: Action,
        private val sequenceIndexValue: Int,
        private val slotIdValue: Int,
        private val explanationValue: String,
    ) {
        fun action(): Action = actionValue

        fun sequenceIndex(): Int = sequenceIndexValue

        fun slotId(): Int = slotIdValue

        fun explanation(): String = explanationValue

        companion object {
            @JvmStatic
            fun of(action: Action?, sequenceIndex: Int, slotId: Int, explanation: String?): Decision =
                Decision(requireAction(action), sequenceIndex, slotId, normalizeExplanation(explanation))
        }
    }

    private val engine = AutoExperimentAutomationEngine()

    /** Called whenever Auto Experiments is switched off or on to discard stale work and pauses. */
    fun reset() {
        engine.reset()
    }

    /** Cancels a queued click after the player takes over; a module toggle is required to resume. */
    fun pauseForManualInput(): String = engine.pauseForManualInput()

    /** Returns a due click once, then waits for the adapter to report its guarded dispatch result. */
    fun tick(snapshot: Snapshot?, nowNanos: Long, firstClickDelayNanos: Long): Decision =
        engine.tick(snapshot, nowNanos, firstClickDelayNanos)

    /** Client adapter path that gates each non-final click on a newer server-menu mutation. */
    fun tickWithMenuRevision(
        snapshot: Snapshot?,
        nowNanos: Long,
        firstClickDelayNanos: Long,
        observedMenuRevision: Long,
    ): Decision = engine.tickWithMenuRevision(
        snapshot, nowNanos, firstClickDelayNanos, observedMenuRevision,
    )

    /** Compatibility overload for older callers; inter-click timing is applied after dispatch. */
    fun tick(
        snapshot: Snapshot?,
        nowNanos: Long,
        firstClickDelayNanos: Long,
        ignoredClickDelayNanos: Long,
    ): Decision = engine.tick(snapshot, nowNanos, firstClickDelayNanos, ignoredClickDelayNanos)

    /** Re-anchors a scheduled sequence after the player correctly advances it manually. */
    fun synchronizeAfterManualProgress(snapshot: Snapshot?, nowNanos: Long, clickDelayNanos: Long): Decision =
        engine.synchronizeAfterManualProgress(snapshot, nowNanos, clickDelayNanos)

    /** Completes the one outstanding click request. A rejected dispatch is never retried. */
    fun clickResult(
        dispatched: Boolean,
        afterDispatch: Snapshot?,
        nowNanos: Long,
        clickDelayNanos: Long,
    ): Decision = engine.clickResult(dispatched, afterDispatch, nowNanos, clickDelayNanos)

    /** Client adapter path; the caller captures [menuRevisionBeforeClick] before vanilla dispatch. */
    fun clickResultWithMenuRevision(
        dispatched: Boolean,
        afterDispatch: Snapshot?,
        nowNanos: Long,
        clickDelayNanos: Long,
        menuRevisionBeforeClick: Long,
        clickedSlotId: Int,
    ): Decision = engine.clickResultWithMenuRevision(
        dispatched, afterDispatch, nowNanos, clickDelayNanos, menuRevisionBeforeClick, clickedSlotId,
    )

    fun awaitingMenuSlotId(): Int = engine.awaitingMenuSlotId()

    companion object {
        const val STAGE_TRANSITION_WATCHDOG_NANOS: Long = 15_000_000_000L

        @JvmStatic
        fun normalizeStatus(status: String?): String = status?.trim { it <= ' ' } ?: ""

        @JvmStatic
        fun nonNegative(value: Int): Int = maxOf(0, value)

        @JvmStatic
        fun atLeastMinusOne(value: Int): Int = maxOf(-1, value)

        @JvmStatic
        fun requireAction(action: Action?): Action =
            action ?: throw IllegalArgumentException("action must not be null")

        @JvmStatic
        fun normalizeExplanation(explanation: String?): String = ExperimentTextSupport.emptyIfNull(explanation)
    }
}

/** Delay-range implementation behind the Java-compatible public API. */
object AutoExperimentDelayRangeSupport {
    private const val LEGACY_RANGE_MILLIS = 70

    /** Clamps endpoints, then orders them before the public value stores them. */
    @JvmStatic
    fun normalize(minimumMillis: Int, maximumMillis: Int): IntArray {
        var minimum = clamp(minimumMillis)
        var maximum = clamp(maximumMillis)
        if (minimum > maximum) {
            val swap = minimum
            minimum = maximum
            maximum = swap
        }
        return intArrayOf(minimum, maximum)
    }

    /** Preserves an old single delay as the lower endpoint and widens it by 70 ms. */
    @JvmStatic
    fun fromLegacyDelay(legacyDelayMillis: Float): AutoExperimentDelayRange {
        if (!legacyDelayMillis.isFinite()) {
            return AutoExperimentDelayRange.of(
                AutoExperimentDelayRange.DEFAULT_MINIMUM_MILLIS,
                AutoExperimentDelayRange.DEFAULT_MAXIMUM_MILLIS,
            )
        }
        val minimum = clamp(Math.round(legacyDelayMillis))
        val maximum = minOf(AutoExperimentDelayRange.MAXIMUM_MILLIS, minimum + LEGACY_RANGE_MILLIS)
        return AutoExperimentDelayRange.of(minimum, maximum)
    }

    /** Restores new endpoint values first, using an old saved single delay for missing endpoints. */
    @JvmStatic
    fun restore(
        legacyDelayMillis: Float?,
        savedMinimumMillis: Float?,
        savedMaximumMillis: Float?,
        currentMinimumMillis: Int,
        currentMaximumMillis: Int,
    ): AutoExperimentDelayRange {
        val fallback = if (legacyDelayMillis == null) {
            val current = normalize(currentMinimumMillis, currentMaximumMillis)
            AutoExperimentDelayRange.of(current[0], current[1])
        } else {
            fromLegacyDelay(legacyDelayMillis)
        }
        val minimum = restoredValue(savedMinimumMillis, fallback.minimumMillis())
        val maximum = restoredValue(savedMaximumMillis, fallback.maximumMillis())
        return AutoExperimentDelayRange.of(minimum, maximum)
    }

    /** Selects one value from the normalized inclusive range. */
    @JvmStatic
    fun sampleMillis(minimumMillis: Int, maximumMillis: Int, boundedRandom: LongUnaryOperator?): Int {
        if (boundedRandom == null) throw IllegalArgumentException("boundedRandom must not be null")
        val width = maximumMillis.toLong() - minimumMillis + 1L
        val offset = boundedRandom.applyAsLong(width)
        if (offset < 0 || offset >= width) {
            throw IllegalArgumentException("random offset must be within the requested bound")
        }
        return minimumMillis + offset.toInt()
    }

    @JvmStatic
    fun sampleNanos(minimumMillis: Int, maximumMillis: Int, boundedRandom: LongUnaryOperator?): Long =
        sampleMillis(minimumMillis, maximumMillis, boundedRandom) * 1_000_000L

    private fun clamp(value: Int): Int =
        maxOf(AutoExperimentDelayRange.MINIMUM_MILLIS, minOf(AutoExperimentDelayRange.MAXIMUM_MILLIS, value))

    private fun restoredValue(savedValue: Float?, fallback: Int): Int =
        if (savedValue == null || !savedValue.isFinite()) fallback else clamp(Math.round(savedValue))
}
