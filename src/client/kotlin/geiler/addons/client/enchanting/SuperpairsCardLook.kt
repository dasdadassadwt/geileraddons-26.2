package geiler.addons.client.enchanting

/**
 * One colour per Superpairs card state, so the board reads at a glance:
 * collected green, power-ups blue, opened-but-not-collected orange, the card being clicked yellow.
 */
enum class SuperpairsCardLook(val fill: Int, val border: Int, val darkText: Boolean) {
    UNKNOWN(0xFFFFFFFF.toInt(), 0xFF25252D.toInt(), true),
    OPENED(0xFFFF8A3D.toInt(), 0xFFB45309.toInt(), true),
    POWER_UP(0xFF4FC3F7.toInt(), 0xFF0277BD.toInt(), true),
    CURRENT(0xFFFFD60A.toInt(), 0xFFFFFFFF.toInt(), true),
    COLLECTED(0xFF16A34A.toInt(), 0xFFB7FFCB.toInt(), false);

    companion object {
        // Power-ups: "Instant Find" and the "+N Clicks" bonus cards.
        private val POWER_UP_NAME = Regex("""(?i)instant\s+find|\+\s*\d+\s*clicks?""")

        @JvmStatic
        fun isPowerUp(plainName: String?): Boolean = plainName != null && POWER_UP_NAME.containsMatchIn(plainName)

        /**
         * [liveVisible]: the server shows the card face-up right now. [partnerLiveVisible]: another card with
         * the same value is face-up too. Hypixel leaves a matched pair face-up, so both together mean collected.
         */
        @JvmStatic
        fun of(
            state: SuperpairsBoard.CardState,
            opened: Boolean,
            liveVisible: Boolean,
            partnerLiveVisible: Boolean,
            powerUp: Boolean,
        ): SuperpairsCardLook = when {
            state == SuperpairsBoard.CardState.RESOLVED -> COLLECTED
            liveVisible && (partnerLiveVisible || powerUp) && state != SuperpairsBoard.CardState.UNKNOWN -> COLLECTED
            state == SuperpairsBoard.CardState.SELECTED -> CURRENT
            powerUp -> POWER_UP
            opened || state == SuperpairsBoard.CardState.KNOWN || state == SuperpairsBoard.CardState.MATCH -> OPENED
            else -> UNKNOWN
        }
    }
}
