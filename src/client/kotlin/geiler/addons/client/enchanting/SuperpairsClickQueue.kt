package geiler.addons.client.enchanting

/**
 * One unconfirmed Superpairs click. Hypixel sometimes drops a click; until the card opens or the
 * click budget drops, the same click is sent again after a delay, and the player's other clicks wait.
 */
class SuperpairsClickQueue {
    enum class Outcome { IDLE, WAIT, RETRY, CONFIRMED, GAVE_UP }

    var slot = -1
        private set
    var button = 0
        private set
    var attempts = 0
        private set
    private var budgetAtStart = -1
    private var lastSentNanos = 0L

    fun pending(): Boolean = slot >= 0

    fun start(slot: Int, button: Int, budget: Int, nowNanos: Long) {
        this.slot = slot
        this.button = button
        budgetAtStart = budget
        lastSentNanos = nowNanos
        attempts = 1
    }

    fun clear() {
        slot = -1
        attempts = 0
    }

    /** Decides what the pending click needs now; RETRY means send it again and counts the attempt. */
    fun poll(revealed: Boolean, budget: Int, nowNanos: Long, delayNanos: Long): Outcome {
        if (!pending()) return Outcome.IDLE
        if (revealed || (budgetAtStart >= 0 && budget in 0 until budgetAtStart)) {
            clear()
            return Outcome.CONFIRMED
        }
        if (nowNanos - lastSentNanos < delayNanos) return Outcome.WAIT
        // shortcut: fixed cap so a click the server never answers cannot loop forever; raise if Hypixel lag needs more.
        if (attempts >= MAX_ATTEMPTS) {
            clear()
            return Outcome.GAVE_UP
        }
        attempts++
        lastSentNanos = nowNanos
        return Outcome.RETRY
    }

    companion object {
        const val MAX_ATTEMPTS = 5
    }
}
