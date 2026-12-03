package geiler.addons.client.enchanting

/** One ordered Chronomatron container event. */
@ConsistentCopyVisibility
data class ChronomatronEvent private constructor(
    private val eventKind: Kind,
    private val eventSlotId: Int,
    private val eventValue: String?,
    private val eventHighlighted: Boolean,
    private val eventStatus: String,
) {
    fun kind(): Kind = eventKind
    fun slotId(): Int = eventSlotId
    fun value(): String? = eventValue
    fun highlighted(): Boolean = eventHighlighted
    fun status(): String = eventStatus

    enum class Kind {
        BOARD,
        STATUS,
    }

    companion object {
        @JvmStatic
        fun of(
            kind: Kind?,
            slotId: Int,
            value: String?,
            highlighted: Boolean,
            status: String?,
        ): ChronomatronEvent {
            requireNotNull(kind) { "kind must not be null" }
            require(kind != Kind.BOARD || slotId >= 0) { "board events require a non-negative slot id" }
            return ChronomatronEvent(
                kind,
                slotId,
                ExperimentValueSemantics.trimToNull(value),
                highlighted,
                ExperimentValueSemantics.trimOrNull(status) ?: "",
            )
        }

        @JvmStatic
        fun board(slotId: Int, value: String?, highlighted: Boolean): ChronomatronEvent =
            of(Kind.BOARD, slotId, value, highlighted, "")

        @JvmStatic
        fun status(status: String?): ChronomatronEvent =
            of(Kind.STATUS, -1, null, false, status)
    }
}
