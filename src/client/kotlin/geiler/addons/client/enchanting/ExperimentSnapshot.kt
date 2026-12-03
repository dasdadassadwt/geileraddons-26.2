package geiler.addons.client.enchanting

import java.util.Locale
import java.util.Optional

/** Immutable input boundary between Minecraft/container code and the pure solver engine. */
@ConsistentCopyVisibility
data class ExperimentSnapshot private constructor(
    private val snapshotTitle: String,
    private val snapshotStatus: String,
    private val snapshotCells: List<ExperimentCell>,
    private val paneColor: String?,
    private val snapshotRevision: Long,
    private val snapshotStatusEvent: Boolean,
) {
    fun title(): String = snapshotTitle
    fun status(): String = snapshotStatus
    fun cells(): List<ExperimentCell> = snapshotCells
    fun ultrasequencerPaneColor(): String? = paneColor
    fun revision(): Long = snapshotRevision
    fun statusEvent(): Boolean = snapshotStatusEvent
    fun type(): ExperimentType? = ExperimentType.fromTitle(snapshotTitle).orElse(null)
    fun tier(): ExperimentTier = ExperimentTier.fromTitle(snapshotTitle).orElse(ExperimentTier.UNKNOWN)
    fun phase(): ExperimentPhase = ExperimentPhase.detect(type(), snapshotStatus)

    fun highlightedCell(): Optional<ExperimentCell> =
        Optional.ofNullable(snapshotCells.firstOrNull { it.highlighted() && it.hasValue() })

    companion object {
        @JvmStatic
        fun of(
            title: String?,
            status: String?,
            cells: List<ExperimentCell>?,
            ultrasequencerPaneColor: String?,
            revision: Long,
            statusEvent: Boolean,
        ): ExperimentSnapshot = ExperimentSnapshot(
            ExperimentValueSemantics.trimOrNull(title) ?: "",
            ExperimentValueSemantics.trimOrNull(status) ?: "",
            java.util.List.copyOf((cells ?: emptyList()).sortedBy { it.slotId() }),
            ExperimentValueSemantics.trimOrNull(ultrasequencerPaneColor)?.lowercase(Locale.ROOT),
            revision,
            statusEvent,
        )

        @JvmStatic
        fun of(title: String?, status: String?, cells: List<ExperimentCell>?): ExperimentSnapshot =
            of(title, status, cells, null, 0L, false)

        @JvmStatic
        fun of(
            title: String?,
            status: String?,
            cells: List<ExperimentCell>?,
            ultrasequencerPaneColor: String?,
            revision: Long,
        ): ExperimentSnapshot =
            of(title, status, cells, ultrasequencerPaneColor, revision, false)

        /** Compatibility factory for older offline fixtures; progress fields are ignored. */
        @JvmStatic
        fun of(
            title: String?,
            status: String?,
            cells: List<ExperimentCell>?,
            ignoredSequenceLength: Int,
            ignoredCompletedRounds: Int,
            ignoredAuthoritativeProgress: Int,
            revision: Long,
        ): ExperimentSnapshot = of(title, status, cells, null, revision, false)
    }
}
