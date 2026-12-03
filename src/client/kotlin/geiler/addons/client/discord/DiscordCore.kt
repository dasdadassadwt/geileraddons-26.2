package geiler.addons.client.discord

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.utility.obj
import geiler.addons.client.utility.str
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A channel a normal member can read: text, announcement or forum. [writable]: members may send (in a forum: start
 * posts); [replyable]: members may reply inside forum posts.
 */
data class DiscordChannel(
    val id: String,
    val name: String,
    val category: String?,
    val writable: Boolean,
    val forum: Boolean = false,
    val replyable: Boolean = writable,
)

/** A forum post (thread). [last] is the newest message id, used to sort by activity. */
data class DiscordThread(val id: String, val name: String, val messages: Int, val last: Long, val archived: Boolean, val locked: Boolean)

/** An image in a message (attachment or embed), already pointed at Discord's media proxy when it has one. */
data class DiscordImage(val url: String, val width: Int, val height: Int)

data class DiscordMessage(
    val id: String,
    val author: String,
    val avatarUrl: String,
    val webhook: Boolean,
    val content: String,
    val timeMs: Long,
    val images: List<DiscordImage>,
    val replyTo: String?,
    /** Names of users mentioned in [content], by user id. */
    val mentions: Map<String, String> = emptyMap(),
)

/** A piece of message text: plain text, a highlighted mention (`@name`, `#channel`, a date) or an emoji image. */
data class DiscordSeg(val kind: Kind, val text: String, val url: String? = null, val ref: String? = null) {
    enum class Kind { TEXT, MENTION, EMOJI }
}

/** A laid-out piece of a line: [text] (part of [seg] for wrapped text) drawn at [x]. */
data class DiscordPlaced(val seg: DiscordSeg, val text: String, val x: Int, val width: Int)

class DiscordUpload(val name: String, val contentType: String, val bytes: ByteArray)

/**
 * Pure Discord REST logic (no network, no Minecraft): which channels `@everyone` can see, message and forum parsing,
 * mentions and emoji in text, word wrap, the webhook payload that posts under the player's Minecraft name and face,
 * multipart uploads and token redaction.
 */
object DiscordCore {
    const val VIEW_CHANNEL = 1L shl 10
    const val SEND_MESSAGES = 1L shl 11
    const val READ_HISTORY = 1L shl 16
    const val SEND_IN_THREADS = 1L shl 38
    const val ADMINISTRATOR = 1L shl 3
    const val MAX_CONTENT = 2000
    const val MAX_UPLOAD_BYTES = 10 * 1024 * 1024
    const val MAX_FILES = 10
    /** Twemoji graphics (CC-BY 4.0), the emoji set Discord's look is based on. */
    const val TWEMOJI = "https://cdn.jsdelivr.net/gh/jdecked/twemoji@15.1.0/assets/72x72/"
    private val GSON = GsonBuilder().disableHtmlEscaping().create()

    private fun parse(text: String?): JsonElement? = try {
        if (text.isNullOrBlank()) null else JsonParser.parseString(text)
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.num(key: String): Long = get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull() ?: 0L
    private fun JsonObject.arr(key: String): JsonArray = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
    private fun JsonArray.objects(): List<JsonObject> = mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
    private fun array(json: String?): List<JsonObject> = parse(json)?.takeIf { it.isJsonArray }?.asJsonArray?.objects() ?: emptyList()

    /**
     * Text (0), announcement (5) and forum (15, 16) channels `@everyone` may view and read, with the channel's own
     * `@everyone` overwrite applied (synced channels carry their category's overwrites). Uncategorized first, then by
     * category and position.
     */
    @JvmStatic
    fun visibleChannels(channelsJson: String?, rolesJson: String?, guildId: String): List<DiscordChannel> {
        val channels = array(channelsJson)
        val everyone = array(rolesJson).firstOrNull { it.str("id") == guildId } ?: return emptyList()
        val base = everyone.num("permissions")
        val categories = channels.filter { it.num("type") == 4L }.associateBy { it.str("id") }
        val result = ArrayList<Triple<Long, Long, DiscordChannel>>()
        for (c in channels) {
            val type = c.num("type")
            if (type != 0L && type != 5L && type != 15L && type != 16L) continue
            var perms = base
            if (perms and ADMINISTRATOR == 0L) {
                c.arr("permission_overwrites").objects().firstOrNull { it.str("id") == guildId }?.let {
                    perms = (perms and it.num("deny").inv()) or it.num("allow")
                }
            } else perms = -1L
            if (perms and VIEW_CHANNEL == 0L || perms and READ_HISTORY == 0L) continue
            val parent = c.str("parent_id")?.let { categories[it] }
            val forum = type == 15L || type == 16L
            val channel = DiscordChannel(c.str("id") ?: continue, c.str("name") ?: "?", parent?.str("name"),
                perms and SEND_MESSAGES != 0L, forum, if (forum) perms and SEND_IN_THREADS != 0L else perms and SEND_MESSAGES != 0L)
            result.add(Triple(parent?.num("position") ?: -1L, c.num("position"), channel))
        }
        return result.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    }

    /** Every channel's name by id (for `<#id>`), including ones members cannot open. */
    @JvmStatic
    fun channelNames(channelsJson: String?): Map<String, String> =
        array(channelsJson).mapNotNull { c -> c.str("id")?.let { it to (c.str("name") ?: "?") } }.toMap()

    /** Usable server emoji by name: `<:name:id>` or `<a:name:id>`. */
    @JvmStatic
    fun guildEmojis(json: String?): Map<String, String> = array(json).mapNotNull { e ->
        val id = e.str("id") ?: return@mapNotNull null
        val name = e.str("name") ?: return@mapNotNull null
        if (e.get("available")?.takeIf { it.isJsonPrimitive }?.asBoolean == false) return@mapNotNull null
        val animated = e.get("animated")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        name to "<${if (animated) "a" else ""}:$name:$id>"
    }.toMap()

    @JvmStatic
    fun roleNames(rolesJson: String?): Map<String, String> =
        array(rolesJson).mapNotNull { r -> r.str("id")?.let { it to (r.str("name") ?: "role") } }.toMap()

    /** Forum posts of [parentId] from the active and archived thread replies; newest activity first, each post once. */
    @JvmStatic
    fun parseThreads(bodies: List<String?>, parentId: String): List<DiscordThread> {
        val seen = LinkedHashMap<String, DiscordThread>()
        for (body in bodies) {
            val root = parse(body)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            for (t in root.arr("threads").objects()) {
                if (t.str("parent_id") != parentId) continue
                val id = t.str("id") ?: continue
                if (id in seen) continue
                val meta = t.obj("thread_metadata")
                seen[id] = DiscordThread(id, t.str("name") ?: "?", t.num("message_count").toInt(),
                    t.num("last_message_id").takeIf { it > 0 } ?: id.toLongOrNull() ?: 0L,
                    meta?.get("archived")?.takeIf { it.isJsonPrimitive }?.asBoolean == true,
                    meta?.get("locked")?.takeIf { it.isJsonPrimitive }?.asBoolean == true)
            }
        }
        return seen.values.sortedByDescending { it.last }
    }

    private fun avatar(author: JsonObject): String {
        val id = author.str("id") ?: "0"
        val hash = author.str("avatar")
        if (hash != null) return "https://cdn.discordapp.com/avatars/$id/$hash.png?size=32"
        val index = ((id.toLongOrNull() ?: 0L) ushr 22) % 6
        return "https://cdn.discordapp.com/embed/avatars/$index.png"
    }

    private fun name(author: JsonObject?): String = author?.let { it.str("global_name") ?: it.str("username") } ?: "?"

    /** User names by id from a message's `mentions` array. */
    @JvmStatic
    fun mentionNames(json: String?): Map<String, String> = names(parse(json)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray())

    private fun names(array: JsonArray): Map<String, String> =
        array.objects().mapNotNull { u -> u.str("id")?.let { it to name(u) } }.toMap()

    private fun image(o: JsonObject?): DiscordImage? {
        o ?: return null
        val url = o.str("proxy_url") ?: o.str("url") ?: return null
        return DiscordImage(url, o.num("width").toInt(), o.num("height").toInt())
    }

    /** Normal messages and replies, oldest first (Discord returns newest first). Joins, pins and other system lines drop. */
    @JvmStatic
    fun parseMessages(json: String?): List<DiscordMessage> {
        val list = parse(json)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return list.objects().mapNotNull { m ->
            val type = m.num("type")
            if (type != 0L && type != 19L) return@mapNotNull null
            val author = m.obj("author") ?: return@mapNotNull null
            val images = ArrayList<DiscordImage>()
            for (a in m.arr("attachments").objects()) {
                val isImage = a.str("content_type")?.startsWith("image/") ?: (a.num("width") > 0)
                if (isImage) image(a)?.let(images::add)
            }
            for (e in m.arr("embeds").objects()) (image(e.obj("image")) ?: image(e.obj("thumbnail")))?.let(images::add)
            val time = m.str("timestamp")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
            DiscordMessage(m.str("id") ?: return@mapNotNull null, name(author), avatar(author), m.str("webhook_id") != null,
                m.str("content") ?: "", time, images, m.obj("referenced_message")?.let { name(it.obj("author")) }, names(m.arr("mentions")))
        }.reversed()
    }

    // ---- mentions and emoji -------------------------------------------------------------------

    private val TOKEN = Regex("<@!?(\\d+)>|<@&(\\d+)>|<#(\\d+)>|<a?:(\\w+):(\\d+)>|<t:(-?\\d+)(?::[tTdDfFR])?>|@everyone|@here")
    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")

    /**
     * Splits message text into plain text, mentions and emoji. User names come from [users] (unknown ones show
     * `@unknown-user` and keep the id in [DiscordSeg.ref] so the caller can look them up).
     */
    @JvmStatic
    fun segments(content: String, users: Map<String, String>, roles: Map<String, String>, channels: Map<String, String>): List<DiscordSeg> {
        val out = ArrayList<DiscordSeg>()
        var at = 0
        for (m in TOKEN.findAll(content)) {
            if (m.range.first > at) emojiSplit(content.substring(at, m.range.first), out)
            val g = m.groupValues
            out.add(when {
                g[1].isNotEmpty() -> users[g[1]]?.let { DiscordSeg(DiscordSeg.Kind.MENTION, "@$it") }
                    ?: DiscordSeg(DiscordSeg.Kind.MENTION, "@unknown-user", ref = g[1])
                g[2].isNotEmpty() -> DiscordSeg(DiscordSeg.Kind.MENTION, "@" + (roles[g[2]] ?: "unknown-role"))
                g[3].isNotEmpty() -> DiscordSeg(DiscordSeg.Kind.MENTION, "#" + (channels[g[3]] ?: "unknown"))
                g[5].isNotEmpty() -> DiscordSeg(DiscordSeg.Kind.EMOJI, ":${g[4]}:", customEmojiUrl(g[5]))
                g[6].isNotEmpty() -> DiscordSeg(DiscordSeg.Kind.MENTION,
                    DATE.format(Instant.ofEpochSecond(g[6].toLong()).atZone(ZoneId.systemDefault())))
                else -> DiscordSeg(DiscordSeg.Kind.MENTION, m.value)
            })
            at = m.range.last + 1
        }
        if (at < content.length) emojiSplit(content.substring(at), out)
        return out
    }

    /** Symbols that are emoji only when followed by U+FE0F; on their own they stay text (arrows, ©, ™). */
    private fun textByDefault(cp: Int): Boolean =
        cp == 0xA9 || cp == 0xAE || cp == 0x2122 || cp == 0x2139 || cp in 0x2190..0x21FF || cp in 0x25A0..0x25FF || cp in 0x2934..0x2935

    private fun emojiStart(cp: Int): Boolean = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
        cp in 0x2300..0x23FF || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299 || cp == 0x203C || cp == 0x2049 ||
        textByDefault(cp)

    private fun modifier(cp: Int): Boolean = cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F || cp == 0x20E3

    /** Length in chars of the emoji starting at [i], or 0 when none starts there. */
    private fun emojiLength(s: String, i: Int): Int {
        val cp = s.codePointAt(i)
        var j = i + Character.charCount(cp)
        fun next(): Int = if (j < s.length) s.codePointAt(j) else -1
        if (cp == '#'.code || cp == '*'.code || cp in '0'.code..'9'.code) {
            if (next() == 0xFE0F) j++
            return if (next() == 0x20E3) j + 1 - i else 0
        }
        if (!emojiStart(cp)) return 0
        if (cp in 0x1F1E6..0x1F1FF) {
            val n = next()
            return if (n in 0x1F1E6..0x1F1FF) j + Character.charCount(n) - i else j - i
        }
        if (textByDefault(cp) && next() != 0xFE0F) return 0
        while (true) {
            val n = next()
            when {
                n != -1 && modifier(n) -> j += Character.charCount(n)
                n == 0x200D && j + 1 < s.length -> {
                    j++
                    j += Character.charCount(s.codePointAt(j))
                }
                else -> return j - i
            }
        }
    }

    private fun emojiSplit(text: String, out: MutableList<DiscordSeg>) {
        val plain = StringBuilder()
        var i = 0
        while (i < text.length) {
            val len = emojiLength(text, i)
            if (len > 0) {
                if (plain.isNotEmpty()) out.add(DiscordSeg(DiscordSeg.Kind.TEXT, plain.toString())).also { plain.setLength(0) }
                val emoji = text.substring(i, i + len)
                out.add(DiscordSeg(DiscordSeg.Kind.EMOJI, emoji, twemojiUrl(emoji)))
                i += len
            } else {
                val cp = text.codePointAt(i)
                plain.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
        }
        if (plain.isNotEmpty()) out.add(DiscordSeg(DiscordSeg.Kind.TEXT, plain.toString()))
    }

    /** CDN image of a custom server emoji by its numeric id. */
    @JvmStatic
    fun customEmojiUrl(id: String): String = "https://cdn.discordapp.com/emojis/$id.png?size=32"

    /** Twemoji file for an emoji: code points in hex joined by `-`; U+FE0F is dropped unless the emoji has a ZWJ. */
    @JvmStatic
    fun twemojiUrl(emoji: String): String {
        val zwj = emoji.contains('‍')
        val name = emoji.codePoints().toArray().filter { zwj || it != 0xFE0F }.joinToString("-") { Integer.toHexString(it) }
        return "$TWEMOJI$name.png"
    }

    /**
     * Word wrap for segments within [maxWidth]. Text breaks at spaces and newlines (long words by character); mentions
     * stay whole; each emoji is [emojiWidth] wide. Leading spaces of a wrapped line are dropped.
     */
    @JvmStatic
    fun layout(segs: List<DiscordSeg>, maxWidth: Int, widthOf: (String) -> Int, emojiWidth: Int): List<List<DiscordPlaced>> {
        val lines = ArrayList<List<DiscordPlaced>>()
        var line = ArrayList<DiscordPlaced>()
        var x = 0
        fun breakLine() {
            lines.add(line)
            line = ArrayList()
            x = 0
        }
        fun place(seg: DiscordSeg, text: String, w: Int) {
            if (x > 0 && x + w > maxWidth) breakLine()
            if (x == 0 && text.isBlank() && seg.kind == DiscordSeg.Kind.TEXT) return
            line.add(DiscordPlaced(seg, text, x, w))
            x += w
        }
        for (seg in segs) {
            when (seg.kind) {
                DiscordSeg.Kind.EMOJI -> place(seg, seg.text, emojiWidth)
                DiscordSeg.Kind.MENTION -> place(seg, seg.text, widthOf(seg.text) + 2)
                DiscordSeg.Kind.TEXT -> {
                    val paragraphs = seg.text.split('\n')
                    for ((pi, paragraph) in paragraphs.withIndex()) {
                        if (pi > 0) breakLine()
                        for (token in SPACE_OR_WORD.findAll(paragraph).map { it.value }) {
                            var rest = token
                            while (rest.isNotEmpty()) {
                                val w = widthOf(rest)
                                if (w <= maxWidth || rest.isBlank()) {
                                    place(seg, rest, w)
                                    break
                                }
                                // A word wider than a line: fill this line (or a fresh one) character by character.
                                if (x > 0) breakLine()
                                var n = 1
                                while (n < rest.length && widthOf(rest.substring(0, n + 1)) <= maxWidth) n++
                                place(seg, rest.substring(0, n), widthOf(rest.substring(0, n)))
                                rest = rest.substring(n)
                            }
                        }
                    }
                }
            }
        }
        if (line.isNotEmpty()) lines.add(line)
        return lines
    }

    // ---- posting -------------------------------------------------------------------------------

    /** Discord refuses webhook names containing "discord" or "clyde" and a few symbols; Minecraft names rarely hit this. */
    @JvmStatic
    fun webhookName(name: String): String {
        val cleaned = name.replace(DISCORD_WORD, "dscrd").replace(CLYDE_WORD, "clyd3")
            .replace(WEBHOOK_SYMBOLS, "").trim().take(80)
        return cleaned.ifEmpty { "Player" }
    }

    @JvmStatic
    fun trimContent(text: String): String = text.take(MAX_CONTENT)

    @JvmStatic
    fun faceUrl(uuid: String): String = "https://mc-heads.net/avatar/${uuid.replace("-", "")}/128"

    /**
     * The webhook body: the player's name and skin face, and no pings (`@everyone`, roles and users stay plain text).
     * [threadName] starts a new forum post with that title.
     */
    @JvmStatic
    @JvmOverloads
    fun webhookPayload(name: String, uuid: String, content: String, threadName: String? = null): String {
        val o = JsonObject()
        o.addProperty("content", trimContent(content))
        o.addProperty("username", webhookName(name))
        o.addProperty("avatar_url", faceUrl(uuid))
        o.add("allowed_mentions", JsonObject().also { it.add("parse", JsonArray()) })
        if (threadName != null) o.addProperty("thread_name", threadName.take(100))
        return GSON.toJson(o)
    }

    @JvmStatic
    fun safeFileName(name: String): String = name.replace(UNSAFE_FILE_CHARS, "_").take(100).ifEmpty { "file" }

    /** Why these uploads cannot be sent, or null when they can. */
    @JvmStatic
    fun uploadProblem(files: List<DiscordUpload>): String? = when {
        files.size > MAX_FILES -> "at most $MAX_FILES files per message"
        files.any { it.bytes.isEmpty() } -> "empty file"
        files.sumOf { it.bytes.size.toLong() } > MAX_UPLOAD_BYTES -> "files are over 10 MB together"
        else -> null
    }

    /** `multipart/form-data` with `payload_json` and `files[n]`. */
    @JvmStatic
    fun multipart(boundary: String, payloadJson: String, files: List<DiscordUpload>): ByteArray {
        val out = ByteArrayOutputStream()
        fun text(s: String) = out.write(s.toByteArray(StandardCharsets.UTF_8))
        text("--$boundary\r\nContent-Disposition: form-data; name=\"payload_json\"\r\nContent-Type: application/json\r\n\r\n")
        text(payloadJson)
        text("\r\n")
        for ((i, f) in files.withIndex()) {
            text("--$boundary\r\nContent-Disposition: form-data; name=\"files[$i]\"; filename=\"${safeFileName(f.name)}\"\r\n" +
                "Content-Type: ${f.contentType}\r\n\r\n")
            out.write(f.bytes)
            text("\r\n")
        }
        text("--$boundary--\r\n")
        return out.toByteArray()
    }

    /**
     * Asks Discord's media proxy for a PNG (the game cannot decode WebP) at most [maxSide] px, so big screenshots are
     * not downloaded whole. Other hosts are left alone.
     */
    @JvmStatic
    fun scaledUrl(image: DiscordImage, maxSide: Int): String {
        if (!image.url.contains("discordapp.net")) return image.url
        val sep = if (image.url.contains('?')) '&' else '?'
        if (image.width <= 0 || image.height <= 0 || image.width <= maxSide && image.height <= maxSide) return "${image.url}${sep}format=png"
        val scale = maxSide.toDouble() / maxOf(image.width, image.height)
        return "${image.url}${sep}width=${(image.width * scale).toInt().coerceAtLeast(1)}&height=${(image.height * scale).toInt().coerceAtLeast(1)}&format=png"
    }

    /** Removes the token from a log or status line. */
    @JvmStatic
    fun safe(line: String, token: String): String = if (token.isBlank()) line else line.replace(token, "***")

    @JvmStatic
    fun maskToken(token: String): String = if (token.length > 12) token.take(4) + "****" + token.takeLast(4) else "****"

    /** Unified per-channel history cap shared by live polling and older-message pagination. */
    const val MAX_HISTORY = 600

    @JvmStatic
    fun canLoadOlder(currentCount: Int, hasOlder: Boolean): Boolean = hasOlder && currentCount in 1 until MAX_HISTORY

    @JvmStatic
    fun mergeNewer(existing: List<DiscordMessage>, incoming: List<DiscordMessage>): List<DiscordMessage> =
        (existing + incoming).distinctBy { it.id }.takeLast(MAX_HISTORY)

    @JvmStatic
    fun mergeOlder(existing: List<DiscordMessage>, incoming: List<DiscordMessage>): List<DiscordMessage> =
        (incoming + existing).distinctBy { it.id }.takeLast(MAX_HISTORY)
}

/**
 * Discord rate limits for one bot token, shared by every trusted client: a 429 waits `retry_after`, and a bucket with
 * `X-RateLimit-Remaining: 0` waits `X-RateLimit-Reset-After`. Header names are lower case.
 */
class DiscordRateLimiter {
    private var until = 0L

    /** Times a request was told to wait; for diagnostics. */
    var limited = 0
        private set

    @Synchronized
    fun waitMs(now: Long): Long = (until - now).coerceAtLeast(0L)

    @Synchronized
    fun onResponse(status: Int, headers: Map<String, String>, body: String, now: Long) {
        val seconds = when {
            status == 429 -> runCatching { JsonParser.parseString(body).asJsonObject.get("retry_after").asDouble }.getOrNull()
                ?: headers["retry-after"]?.toDoubleOrNull() ?: 1.0
            headers["x-ratelimit-remaining"] == "0" -> headers["x-ratelimit-reset-after"]?.toDoubleOrNull() ?: return
            else -> return
        }
        limited++
        until = maxOf(until, now + (seconds * 1000).toLong())
    }
}

private val SPACE_OR_WORD = Regex(" +|[^ ]+")
private val DISCORD_WORD = Regex("(?i)discord")
private val CLYDE_WORD = Regex("(?i)clyde")
private val WEBHOOK_SYMBOLS = Regex("[@#:`]")
private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]+")
