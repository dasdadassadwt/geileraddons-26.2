package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText

/**
 * Pesthunter Phillip's temporary Farming Fortune. Hypixel gives no chat line for it, so it starts from the click on
 * `Empty Vacuum Bag` in his `Pesthunter` menu; the amount and the duration are read from that item. Menu and item text
 * are from the Hypixel SkyBlock wiki's menu page and are not yet verified in game.
 */
class PestFortuneTimer {
    data class HandIn(val fortune: Int, val minutes: Int)

    var fortune = 0
        private set
    var expiresAtMs = 0L
        private set

    fun start(fortune: Int, minutes: Int, nowMs: Long) {
        this.fortune = fortune
        expiresAtMs = nowMs + minutes * MINUTE_MS
    }

    /** A saved timer; one that already ran out, or lies further ahead than any buff, is dropped silently. */
    fun restore(expiresAtMs: Long, fortune: Int, nowMs: Long) {
        clear()
        if (expiresAtMs <= nowMs || expiresAtMs - nowMs > MAX_MINUTES * MINUTE_MS) return
        this.expiresAtMs = expiresAtMs
        this.fortune = fortune.coerceIn(0, 10_000)
    }

    fun clear() {
        fortune = 0
        expiresAtMs = 0L
    }

    fun remainingMs(nowMs: Long): Long = if (expiresAtMs == 0L) 0L else (expiresAtMs - nowMs).coerceAtLeast(0L)

    /** True once, when a running buff has just ended. */
    fun consumeExpired(nowMs: Long): Boolean {
        if (expiresAtMs == 0L || nowMs < expiresAtMs) return false
        clear()
        return true
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val MAX_MINUTES = 60
        private val RECEIVE = Regex("receive \\+(\\d{1,4})")
        private val DURATION = Regex("next (\\d{1,3})m\\b")

        private fun joined(lore: List<String>): String = lore.joinToString(" ") { ChatText.stripForMatch(it).trim() }

        private fun isMenu(title: String): Boolean = ChatText.stripForMatch(title).trim() == "Pesthunter"

        /** What clicking [item] hands in, or null for any other item or an empty Vacuum Bag. */
        @JvmStatic
        fun handIn(title: String, item: String, lore: List<String>, fallbackMinutes: Int): HandIn? {
            if (!isMenu(title) || ChatText.stripForMatch(item).trim() != "Empty Vacuum Bag") return null
            val text = joined(lore)
            val fortune = RECEIVE.find(text)?.groupValues?.get(1)?.toInt() ?: return null
            if (fortune <= 0) return null
            val minutes = DURATION.find(text)?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..MAX_MINUTES }
            return HandIn(fortune, minutes ?: fallbackMinutes)
        }

        /** The menu's own `Pesthunter Bonus` item saying that nothing is running. */
        @JvmStatic
        fun isInactive(title: String, item: String, lore: List<String>): Boolean =
            isMenu(title) && ChatText.stripForMatch(item).trim() == "Pesthunter Bonus" && lore.any { it.contains("INACTIVE") }
    }
}
