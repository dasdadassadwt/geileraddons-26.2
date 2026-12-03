package geiler.addons.client.enchanting

/** One remembered value and the playable slots that currently contain it. */
@ConsistentCopyVisibility
data class SequenceStep private constructor(
    private val stepIndex: Int,
    private val stepValue: String,
    private val playableSlotIds: List<Int>,
) {
    fun index(): Int = stepIndex
    fun value(): String = stepValue
    fun slotIds(): List<Int> = playableSlotIds
    fun containsSlot(slotId: Int): Boolean = SequenceStep.containsSlot(playableSlotIds, slotId)

    companion object {
        @JvmStatic
        fun of(
            index: Int,
            value: String?,
            slotIds: List<Int?>?,
        ): SequenceStep {
            SequenceStep.validateIndex(index)
            return SequenceStep(
                index,
                SequenceStep.normalizeValue(value),
                SequenceStep.normalizeSlotIds(slotIds),
            )
        }

        @JvmStatic
        fun containsSlot(slotIds: List<Int>, slotId: Int): Boolean = slotIds.contains(slotId)

        @JvmStatic
        fun validateIndex(index: Int) {
            if (index < 0) throw IllegalArgumentException("index must be non-negative")
        }

        /** Match Java String.trim(), which strips UTF-16 code units at or below U+0020 only. */
        @JvmStatic
        fun normalizeValue(value: String?): String = value?.trim { it <= '\u0020' } ?: ""

        /** Keep only non-negative IDs, sort and deduplicate them, then expose a Java immutable copy. */
        @JvmStatic
        fun normalizeSlotIds(slotIds: List<Int?>?): List<Int> {
            val normalized = slotIds.orEmpty()
                .asSequence()
                .filterNotNull()
                .filter { it >= 0 }
                .distinct()
                .sorted()
                .toList()
            return java.util.List.copyOf(normalized)
        }
    }
}
