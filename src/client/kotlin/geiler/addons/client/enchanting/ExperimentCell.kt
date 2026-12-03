package geiler.addons.client.enchanting

/** Renderer-independent state for one experiment board cell. */
@ConsistentCopyVisibility
data class ExperimentCell private constructor(
    private val cellSlotId: Int,
    private val cellValue: String?,
    private val cellNumber: Int,
    private val cellRevealed: Boolean,
    private val cellHighlighted: Boolean,
    private val cellRemoved: Boolean,
) {
    fun slotId(): Int = cellSlotId
    fun value(): String? = cellValue
    fun number(): Int = cellNumber
    fun revealed(): Boolean = cellRevealed
    fun highlighted(): Boolean = cellHighlighted
    fun removed(): Boolean = cellRemoved
    fun hasValue(): Boolean = cellValue != null && cellValue.any { !Character.isWhitespace(it) }

    fun numericValue(): Int {
        if (cellNumber > 0) return cellNumber
        val text = cellValue ?: return -1
        if (!hasValue()) return -1
        return text.toIntOrNull() ?: -1
    }

    companion object {
        @JvmStatic
        fun of(
            slotId: Int,
            value: String?,
            number: Int,
            revealed: Boolean,
            highlighted: Boolean,
            removed: Boolean,
        ): ExperimentCell {
            require(slotId >= 0) { "slotId must be non-negative" }
            return ExperimentCell(
                slotId,
                ExperimentValueSemantics.trimToNull(value),
                number,
                revealed,
                highlighted,
                removed,
            )
        }

        @JvmStatic
        fun of(slotId: Int, value: String?, revealed: Boolean, highlighted: Boolean): ExperimentCell =
            of(slotId, value, -1, revealed, highlighted, false)

        @JvmStatic
        fun token(slotId: Int, value: String?, highlighted: Boolean): ExperimentCell =
            of(slotId, value, -1, true, highlighted, false)

        @JvmStatic
        fun number(slotId: Int, number: Int): ExperimentCell =
            of(slotId, number.toString(), number, true, false, false)
    }
}
