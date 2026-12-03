package geiler.addons.client.friends

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure rules for Friends Autofill: which friend names a chat message adds or removes, and whether the typed command
 * is at a player-name argument. Chat wording follows SkyHanni's FriendApi patterns (`You are now friends with`,
 * `You removed ... from your friends list!`) and the plain `/fl` page (`Friends (Page n of m)` then one
 * `[RANK] Name is ...` line per friend); none of it is captured from a live session yet.
 */
object FriendListRules {
    class Change(val added: List<String>, val removed: List<String>)

    private const val RANK = """(?:\[[^\]]+] )?"""
    private const val NAME = """([A-Za-z0-9_]{1,16})"""
    private val PAGE_HEADER = Regex("""Friends \(Page \d+ of \d+\)""")
    private val PAGE_LINE = Regex("""^$RANK$NAME is .+$""")
    private val ADDED = Regex("""^You are now friends with $RANK$NAME""")
    private val REMOVED = Regex("""You removed $RANK$NAME from your friends list!""")
    private val JOINED = Regex("""^Friend > $NAME (?:joined|left)\.$""")

    /** Commands whose first argument is a player name. */
    private val NAME_FIRST = setOf("msg", "w", "tell", "message", "whisper", "visit", "pv", "boop", "trade", "invite", "ah", "p")
    /** `/<command> <sub> <name>`. */
    private val NAME_SECOND = mapOf(
        "p" to setOf("invite", "transfer", "kick", "promote", "demote"),
        "party" to setOf("invite", "transfer", "kick", "promote", "demote"),
        "f" to setOf("add", "remove"),
        "friend" to setOf("add", "remove"),
    )

    /**
     * Null when the message says nothing about friends. Takes the raw message text: the `/fl` page is one message with
     * real newlines, and `ChatText.plain` turns newlines into spaces, so colour codes are stripped per line here.
     */
    fun parse(raw: String): Change? {
        val lines = raw.split('\n').map { ChatText.plain(it).trim() }
        if (lines.any { PAGE_HEADER.containsMatchIn(it) }) {
            val names = lines.mapNotNull { PAGE_LINE.find(it)?.groupValues?.get(1) }
            return if (names.isEmpty()) null else Change(names, emptyList())
        }
        for (line in lines) {
            ADDED.find(line)?.let { return Change(listOf(it.groupValues[1]), emptyList()) }
            REMOVED.find(line)?.let { return Change(emptyList(), listOf(it.groupValues[1])) }
            JOINED.find(line)?.let { return Change(listOf(it.groupValues[1]), emptyList()) }
        }
        return null
    }

    /** The name being typed when [beforeCursor] is at a player-name slot of a known command, else null. */
    fun partial(beforeCursor: String): String? {
        if (!beforeCursor.startsWith("/")) return null
        val tokens = beforeCursor.substring(1).split(' ')
        if (tokens.size < 2) return null
        val command = tokens[0].lowercase(Locale.ROOT)
        return when {
            tokens.size == 2 && command in NAME_FIRST -> tokens[1]
            tokens.size == 3 && NAME_SECOND[command]?.contains(tokens[1].lowercase(Locale.ROOT)) == true -> tokens[2]
            else -> null
        }
    }

    /** Names starting with [prefix] (any case), sorted, at most [limit]. */
    fun matches(names: Collection<String>, prefix: String, limit: Int): List<String> =
        names.filter { it.startsWith(prefix, ignoreCase = true) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
            .take(limit)
}
