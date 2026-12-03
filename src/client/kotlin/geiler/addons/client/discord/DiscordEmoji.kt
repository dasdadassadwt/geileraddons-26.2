package geiler.addons.client.discord

import com.google.gson.JsonParser
import geiler.addons.client.utility.ClientJsonFile
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Discord's emoji shortcodes (`:v:` is ✌️) from the bundled `geileraddons/discord-emoji.json`, a table taken from the
 * Discord client (github.com/xCykrix/discord_emoji, MIT). Replaces `:name:` before sending, and powers the autocomplete
 * and the picker. Server emoji (`custom`: name to `<:name:id>`) win over standard ones of the same name.
 */
object DiscordEmoji {
    const val RESOURCE = "/geileraddons/discord-emoji.json"

    class Entry(val emoji: String, val names: List<String>, val category: String) {
        val tone: Boolean get() = names.any { it.contains("_tone") }
    }

    class Index(val entries: List<Entry>, val categories: List<String>, val byName: Map<String, String>)

    /** One autocomplete or picker row: a standard emoji, or a server emoji ([custom], with its Discord token in [emoji]). */
    data class Suggestion(val name: String, val emoji: String, val url: String, val custom: Boolean)

    private val EMPTY = Index(emptyList(), emptyList(), emptyMap())

    /** `{"categories":[["people",[["😀","grinning","grinning_face"],...]],...]}`; junk gives an empty index. */
    @JvmStatic
    fun parse(json: String?): Index = try {
        val entries = ArrayList<Entry>()
        val categories = ArrayList<String>()
        val byName = HashMap<String, String>()
        for (cat in JsonParser.parseString(json).asJsonObject.getAsJsonArray("categories")) {
            val pair = cat.asJsonArray
            val name = pair[0].asString
            categories.add(name)
            for (row in pair[1].asJsonArray) {
                val values = row.asJsonArray.map { it.asString }
                if (values.size < 2) continue
                val entry = Entry(values[0], values.drop(1), name)
                entries.add(entry)
                for (n in entry.names) byName.putIfAbsent(n.lowercase(Locale.ROOT), entry.emoji)
            }
        }
        Index(entries, categories, byName)
    } catch (_: Exception) {
        EMPTY
    }

    /** The bundled table, read once. */
    val index: Index by lazy {
        try {
            ClientJsonFile.openBundledResource(DiscordEmoji::class.java, RESOURCE).use { parse(String(it.readAllBytes(), StandardCharsets.UTF_8)) }
        } catch (_: Exception) {
            EMPTY
        }
    }

    private val PROTECTED = Regex("<a?:\\w+:\\d+>")
    private val SHORTCODE = Regex(":([A-Za-z0-9_+\\-]{1,40}):")

    /** Turns known `:name:` into emoji (server emoji into `<:name:id>`); unknown names, times and existing tokens stay. */
    @JvmStatic
    fun replace(text: String, index: Index, custom: Map<String, String>): String {
        val out = StringBuilder()
        var at = 0
        for (token in PROTECTED.findAll(text)) {
            out.append(replacePlain(text.substring(at, token.range.first), index, custom)).append(token.value)
            at = token.range.last + 1
        }
        return out.append(replacePlain(text.substring(at), index, custom)).toString()
    }

    private fun replacePlain(text: String, index: Index, custom: Map<String, String>): String =
        SHORTCODE.replace(text) { m ->
            val name = m.groupValues[1].lowercase(Locale.ROOT)
            custom[name] ?: custom.entries.firstOrNull { it.key.equals(name, true) }?.value ?: index.byName[name] ?: m.value
        }

    /** CDN image of a custom emoji token (`<:name:id>`). */
    fun customUrl(token: String): String = DiscordCore.customEmojiUrl(token.substringAfterLast(':').trimEnd('>'))

    /**
     * Rows for [query]: names starting with it first, then names containing it; one row per emoji. Skin-tone variants
     * only when the query asks for a tone.
     */
    @JvmStatic
    fun search(query: String, index: Index, custom: Map<String, String>, limit: Int): List<Suggestion> {
        val q = query.lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val tones = q.contains("tone")
        val prefix = ArrayList<Suggestion>()
        val contains = ArrayList<Suggestion>()
        for ((name, token) in custom) {
            val lower = name.lowercase(Locale.ROOT)
            val row = Suggestion(name, token, customUrl(token), true)
            if (lower.startsWith(q)) prefix.add(row) else if (lower.contains(q)) contains.add(row)
        }
        for (e in index.entries) {
            if (prefix.size >= limit) break
            if (e.tone && !tones) continue
            val starts = e.names.firstOrNull { it.startsWith(q) }
            if (starts != null) prefix.add(Suggestion(starts, e.emoji, DiscordCore.twemojiUrl(e.emoji), false))
            else if (contains.size < limit) e.names.firstOrNull { it.contains(q) }?.let { contains.add(Suggestion(it, e.emoji, DiscordCore.twemojiUrl(e.emoji), false)) }
        }
        return (prefix + contains).take(limit)
    }

    private fun nameChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '+' || c == '-'

    /** The shortcode being typed at [cursor] (`hi :pe|` gives `pe`), or null. Needs 2+ characters and a space or start before the colon. */
    @JvmStatic
    fun query(text: String, cursor: Int): String? {
        val end = cursor.coerceIn(0, text.length)
        var i = end - 1
        while (i >= 0 && nameChar(text[i])) i--
        if (i < 0 || text[i] != ':' || end - i - 1 < 2) return null
        if (i > 0 && !text[i - 1].isWhitespace()) return null
        return text.substring(i + 1, end)
    }

    /** Replaces the typed `:query` before [cursor] with `:name: `; returns the new text and cursor. */
    @JvmStatic
    fun accept(text: String, cursor: Int, name: String): Pair<String, Int> {
        val end = cursor.coerceIn(0, text.length)
        val start = text.lastIndexOf(':', end - 1).coerceAtLeast(0)
        val insert = ":$name: "
        return (text.substring(0, start) + insert + text.substring(end)) to start + insert.length
    }
}
