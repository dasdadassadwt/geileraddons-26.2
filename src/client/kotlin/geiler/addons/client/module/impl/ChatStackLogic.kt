package geiler.addons.client.module.impl

/**
 * Pure stack counter of Chat Stacking: a line seen again within [windowMillis] of its last copy grows its stack.
 * At most [maxLines] distinct lines are tracked; the oldest is forgotten first.
 */
class ChatStackLogic(private val windowMillis: Long, private val maxLines: Int) {
    private class Entry(var count: Int, var lastMillis: Long)

    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxLines
    }

    /** Records [plain] at [nowMillis] and returns its stack size: 1 for a new line, 2 and up for repeats. */
    fun observe(plain: String, nowMillis: Long): Int {
        val entry = entries[plain]
        if (entry == null || nowMillis - entry.lastMillis > windowMillis) {
            entries[plain] = Entry(1, nowMillis)
            return 1
        }
        entry.count++
        entry.lastMillis = nowMillis
        return entry.count
    }

    fun size(): Int = entries.size

    fun clear() = entries.clear()

    companion object {
        private val SEPARATOR = Regex("^[\\s\\-=_▬━─*~.]*$")

        /** The text a stack shows in chat. */
        @JvmStatic
        fun label(plain: String, count: Int): String = if (count <= 1) plain else "$plain (x$count)"

        /** Blank lines and separator bars frame other messages, so they never stack. */
        @JvmStatic
        fun stackable(plain: String): Boolean = !SEPARATOR.matches(plain)
    }
}
