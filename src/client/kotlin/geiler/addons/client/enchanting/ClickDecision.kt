package geiler.addons.client.enchanting

/** Result of a local click observation; no network operation occurs in the pure layer. */
@ConsistentCopyVisibility
data class ClickDecision private constructor(
    private val decisionSlotId: Int,
    private val decisionRecognized: Boolean,
    private val decisionExpected: Boolean,
    private val decisionPredicted: Boolean,
    private val decisionVisualStateChanged: Boolean,
    private val decisionReason: String,
) {
    fun slotId(): Int = decisionSlotId
    fun recognized(): Boolean = decisionRecognized
    fun expected(): Boolean = decisionExpected
    fun predicted(): Boolean = decisionPredicted
    fun visualStateChanged(): Boolean = decisionVisualStateChanged
    fun reason(): String = decisionReason

    companion object {
        @JvmStatic
        fun of(
            slotId: Int,
            recognized: Boolean,
            expected: Boolean,
            predicted: Boolean,
            visualStateChanged: Boolean,
            reason: String?,
        ): ClickDecision = ClickDecision(
            slotId,
            recognized,
            expected,
            predicted,
            visualStateChanged,
            ExperimentTextSupport.emptyIfNull(reason),
        )
    }
}
