package geiler.addons.client.enchanting

import java.util.Optional

/** Immutable render/input snapshot produced by [ExperimentSolverEngine]. */
@ConsistentCopyVisibility
data class SolverView private constructor(
    private val experimentType: ExperimentType?,
    private val experimentTier: ExperimentTier?,
    private val experimentPhase: ExperimentPhase?,
    private val sequenceLength: Int,
    private val roundCount: Int,
    private val orderedSequence: List<SequenceStep>,
    private val serverIndex: Int,
    private val displayIndex: Int,
    private val currentStep: Optional<SequenceStep>,
    private val nextStep: Optional<SequenceStep>,
    private val nextNextStep: Optional<SequenceStep>,
    private val superpairsView: SuperpairsBoard.View,
    private val currentMilestone: Optional<ExperimentMilestone>,
    private val hasReachedMilestone: Boolean,
) {
    fun type(): ExperimentType? = experimentType
    fun tier(): ExperimentTier? = experimentTier
    fun phase(): ExperimentPhase? = experimentPhase
    fun currentSequenceLength(): Int = sequenceLength
    fun completedRounds(): Int = roundCount
    fun sequence(): List<SequenceStep> = orderedSequence
    fun authoritativeIndex(): Int = serverIndex
    fun visualIndex(): Int = displayIndex
    fun current(): Optional<SequenceStep> = currentStep
    fun next(): Optional<SequenceStep> = nextStep
    fun nextNext(): Optional<SequenceStep> = nextNextStep
    fun superpairs(): SuperpairsBoard.View = superpairsView
    fun milestone(): Optional<ExperimentMilestone> = currentMilestone
    fun milestoneReached(): Boolean = hasReachedMilestone

    /** The real remaining sequence, capped without manufacturing unavailable future clicks. */

    fun upcoming(maximum: Int): List<SequenceStep> {
        val start = displayIndex
        if (maximum <= 0 || start < 0 || start >= orderedSequence.size) return emptyList()
        return orderedSequence.subList(start, minOf(orderedSequence.size, start + maximum))
    }

    companion object {
        @JvmStatic
        fun of(
            type: ExperimentType?,
            tier: ExperimentTier?,
            phase: ExperimentPhase?,
            currentSequenceLength: Int,
            completedRounds: Int,
            sequence: List<SequenceStep>?,
            authoritativeIndex: Int,
            visualIndex: Int,
            current: Optional<SequenceStep>?,
            next: Optional<SequenceStep>?,
            nextNext: Optional<SequenceStep>?,
            superpairs: SuperpairsBoard.View?,
            milestone: Optional<ExperimentMilestone>?,
            milestoneReached: Boolean,
        ): SolverView = SolverView(
            type,
            tier,
            phase,
            currentSequenceLength,
            completedRounds,
            java.util.List.copyOf(sequence ?: emptyList()),
            authoritativeIndex,
            visualIndex,
            current ?: Optional.empty(),
            next ?: Optional.empty(),
            nextNext ?: Optional.empty(),
            superpairs ?: SuperpairsBoard.View.empty(),
            milestone ?: Optional.empty(),
            milestoneReached,
        )

        @JvmStatic
        fun idle(): SolverView = SolverView(
            null, ExperimentTier.UNKNOWN, ExperimentPhase.IDLE, -1, -1, emptyList(), 0, 0,
            Optional.empty(), Optional.empty(), Optional.empty(), SuperpairsBoard.View.empty(), Optional.empty(), false,
        )
    }
}
