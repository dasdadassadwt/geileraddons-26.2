package geiler.addons.client.chat

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientPacketListener

/**
 * The one way features send chat and commands to the server: 200 ms between sends, a text already waiting is not
 * queued twice, and when Hypixel refuses a repeat (`You cannot say the same message twice!`) the last text is sent
 * once more with a mark and the refusal line is hidden. A text starting with `/` is a command.
 */
object OutgoingChat {
    private const val REFUSED = "You cannot say the same message twice!"
    private val CHAT_COMMANDS = arrayOf("/pc ", "/ac ", "/gc ", "/cc ", "/oc ")

    /** Pure pacing state, driven by the caller's clock so offline checks can run it. */
    class Queue(private val gapMs: Long = 200, private val refusalWindowMs: Long = 2_000, private val max: Int = 32) {
        private val waiting = ArrayDeque<String>()
        private var lastSent: String? = null
        private var lastSentAt = Long.MIN_VALUE
        private var previousSentAt = Long.MIN_VALUE
        private var resent = false

        fun offer(text: String, nowMs: Long): Boolean {
            if (waiting.size >= max || text in waiting) return false
            waiting.addLast(text)
            return true
        }

        fun poll(nowMs: Long): String? {
            if (waiting.isEmpty()) return null
            if (lastSentAt != Long.MIN_VALUE && nowMs - lastSentAt < gapMs) return null
            val text = waiting.removeFirst()
            previousSentAt = lastSentAt
            lastSent = text
            lastSentAt = nowMs
            resent = false
            return text
        }

        /** The text to send again after a refusal at [nowMs], or null. */
        fun refused(nowMs: Long): String? {
            val text = lastSent ?: return null
            if (resent || nowMs - lastSentAt > refusalWindowMs || !isChatLine(text)) return null
            // Two sends inside the window: with ping the refusal may be for the earlier one, so resend neither.
            if (previousSentAt != Long.MIN_VALUE && nowMs - previousSentAt <= refusalWindowMs) return null
            resent = true
            return "$text #2"
        }

        /** Only chat lines can be refused as repeats; a mark on any other command would break it. */
        private fun isChatLine(text: String): Boolean = !text.startsWith("/") || CHAT_COMMANDS.any { text.startsWith(it) }

        fun clear() {
            waiting.clear()
            lastSent = null
            lastSentAt = Long.MIN_VALUE
            previousSentAt = Long.MIN_VALUE
            resent = false
        }
    }

    private val queue = Queue()
    private var connection: ClientPacketListener? = null

    fun send(text: String) {
        queue.offer(text, System.currentTimeMillis())
    }

    fun party(text: String) = send("/pc $text")

    /** Client tick: sends at most one due text on the current connection; a new connection drops what was waiting. */
    @JvmStatic
    fun tick() {
        val current = Minecraft.getInstance().getConnection()
        if (current !== connection) {
            queue.clear()
            connection = current
        }
        val target = current ?: return
        val text = queue.poll(System.currentTimeMillis()) ?: return
        if (text.startsWith("/")) target.sendCommand(text.substring(1)) else target.sendChat(text)
    }

    /** Chat from the server (plain text); true when the line is a refusal this sender answered, so it is hidden. */
    fun onChat(plain: String): Boolean {
        if (plain.trim() != REFUSED) return false
        val again = queue.refused(System.currentTimeMillis()) ?: return false
        queue.offer(again, System.currentTimeMillis())
        return true
    }
}
