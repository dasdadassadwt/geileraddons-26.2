package geiler.addons.client.discord

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.net.BoundedHttpBodyReader
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Discord REST v10 with the bot token from [DiscordTokenStore]. One daemon worker runs requests in order and waits out
 * rate limits; callbacks run on the client thread. Posting goes through one webhook per channel ([WEBHOOK_NAME]) so each
 * message can carry the player's name and face. The token is only sent to discord.com and never logged.
 */
object DiscordApi {
    private const val BASE = "https://discord.com/api/v10"
    const val WEBHOOK_NAME = "GeilerAddons Bridge"
    private const val NEEDS_WEBHOOKS = ": the bot needs Manage Webhooks in this channel"
    private const val MAX_BODY = 4 * 1024 * 1024
    private const val MAX_WAIT_MS = 15_000L
    private const val USER_AGENT = "DiscordBot (https://github.com/dasdadassadwt/geileraddons-26.2, 2)"

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build() }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-discord").also { t -> t.isDaemon = true } }
    private val limiter = DiscordRateLimiter()
    private val webhooks = ConcurrentHashMap<String, Pair<String, String>>()

    /** Receives one diagnostic line on the client thread (set by the module). */
    @Volatile var logger: (String) -> Unit = {}

    @Volatile var requests = 0
        private set
    @Volatile var failures = 0
        private set
    private val pending = AtomicInteger()
    val queued: Int get() = pending.get()
    val rateLimited: Int get() = limiter.limited

    class Reply(val status: Int, val body: String)

    private fun log(line: String) {
        val safe = redact(line)
        Minecraft.getInstance().execute { logger(safe) }
    }

    /** Hides the bot token and every cached webhook token. */
    private fun redact(text: String): String =
        webhooks.values.fold(DiscordCore.safe(text, DiscordTokenStore.token())) { acc, hook -> DiscordCore.safe(acc, hook.second) }

    private fun <T> run(what: String, job: () -> T, done: (T?, String?) -> Unit) {
        pending.incrementAndGet()
        worker.execute {
            val result = try {
                job() to null
            } catch (e: Throwable) { // an Error too, so the callback always runs
                failures++
                null to redact(e.message ?: e.javaClass.simpleName)
            }
            pending.decrementAndGet()
            if (result.second != null) log("FAIL $what error=${result.second}")
            Minecraft.getInstance().execute { done(result.first, result.second) }
        }
    }

    private fun send(method: String, url: String, body: ByteArray?, contentType: String?, auth: Boolean, route: String): Reply {
        val token = DiscordTokenStore.token()
        if (auth && token.isEmpty()) throw IllegalStateException("no bot token set")
        for (attempt in 0..1) {
            val wait = limiter.waitMs(System.currentTimeMillis())
            if (wait > MAX_WAIT_MS) throw IllegalStateException("rate limited for ${wait / 1000}s")
            if (wait > 0) {
                log("RATE_WAIT route=$route ms=$wait")
                Thread.sleep(wait)
            }
            val builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).header("User-Agent", USER_AGENT)
            if (auth) builder.header("Authorization", "Bot $token")
            if (contentType != null) builder.header("Content-Type", contentType)
            builder.method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
            requests++
            val response = BoundedHttpBodyReader.send(http, builder.build(), MAX_BODY, Duration.ofSeconds(40))
            val text = String(response.body(), Charsets.UTF_8)
            val headers = response.headers().map().entries.associate { (k, v) -> k.lowercase(Locale.ROOT) to (v.firstOrNull() ?: "") }
            limiter.onResponse(response.statusCode(), headers, text, System.currentTimeMillis())
            // Successful polls are counted in the status line only, so a long session does not flood the log.
            if (response.statusCode() !in 200..299) {
                log("HTTP route=$route status=${response.statusCode()} bytes=${response.body().size} remaining=${headers["x-ratelimit-remaining"] ?: "-"}")
            }
            if (response.statusCode() == 429 && attempt == 0) continue
            return Reply(response.statusCode(), text)
        }
        throw IllegalStateException("rate limited")
    }

    private fun api(method: String, path: String, route: String, json: String? = null): Reply =
        send(method, BASE + path, json?.toByteArray(Charsets.UTF_8), json?.let { "application/json" }, true, route)

    private fun ok(reply: Reply, hint: String = ""): String {
        if (reply.status in 200..299) return reply.body
        throw IllegalStateException(when (reply.status) {
            401 -> "token rejected (401)"
            403 -> "bot lacks a permission (403)$hint"
            404 -> "not found (404)"
            else -> "HTTP ${reply.status}"
        })
    }

    /** Checks the token: the bot's own name. */
    fun test(done: (String?, String?) -> Unit) = run("test", {
        val me = JsonParser.parseString(ok(api("GET", "/users/@me", "me"))).asJsonObject
        me.get("username")?.asString ?: "?"
    }, done)

    /** Readable channels plus every channel and role name, for `#channel` and `@role` mentions. */
    class Guild(val channels: List<DiscordChannel>, val channelNames: Map<String, String>, val roleNames: Map<String, String>,
                /** Server emoji: name to the token Discord renders (`<:name:id>`, `<a:name:id>` when animated). */
                val emojis: Map<String, String>)

    fun channels(done: (Guild?, String?) -> Unit) = run("channels", {
        val guild = DiscordTokenStore.guild()
        val channels = ok(api("GET", "/guilds/$guild/channels", "channels"))
        val roles = ok(api("GET", "/guilds/$guild/roles", "roles"))
        val emojis = api("GET", "/guilds/$guild/emojis", "emojis").takeIf { it.status == 200 }?.body
        Guild(DiscordCore.visibleChannels(channels, roles, guild), DiscordCore.channelNames(channels), DiscordCore.roleNames(roles),
            DiscordCore.guildEmojis(emojis))
    }, done)

    /** Posts of a forum: the active ones (from the guild list) and the 50 most recently archived ones. */
    fun threads(forumId: String, done: (List<DiscordThread>?, String?) -> Unit) = run("threads", {
        val id = digits(forumId)
        val active = ok(api("GET", "/guilds/${DiscordTokenStore.guild()}/threads/active", "threads_active"))
        val archived = api("GET", "/channels/$id/threads/archived/public?limit=50", "threads_archived").takeIf { it.status == 200 }?.body
        DiscordCore.parseThreads(listOf(active, archived), id)
    }, done)

    /** A user's display name, for mentions of people the message did not name. */
    fun userName(userId: String, done: (String?, String?) -> Unit) = run("user", {
        val u = JsonParser.parseString(ok(api("GET", "/users/${digits(userId)}", "user"))).asJsonObject
        u.get("global_name")?.takeIf { it.isJsonPrimitive }?.asString ?: u.get("username")?.asString ?: "unknown-user"
    }, done)

    /** Newest 50 messages, or those [after] / [before] a message id. */
    fun messages(channelId: String, after: String?, before: String?, done: (List<DiscordMessage>?, String?) -> Unit) =
        run("messages", {
            val query = when {
                after != null -> "?limit=50&after=$after"
                before != null -> "?limit=50&before=$before"
                else -> "?limit=50"
            }
            DiscordCore.parseMessages(ok(api("GET", "/channels/${digits(channelId)}/messages$query", "messages")))
        }, done)

    private fun digits(id: String): String = id.filter(Char::isDigit)

    private fun webhook(channelId: String): Pair<String, String> {
        webhooks[channelId]?.let { return it }
        val list = JsonParser.parseString(ok(api("GET", "/channels/$channelId/webhooks", "webhooks"), NEEDS_WEBHOOKS)).asJsonArray
        val found = list.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
            .firstOrNull { it.get("name")?.asString == WEBHOOK_NAME && it.get("token")?.isJsonPrimitive == true }
        val hook = found ?: JsonParser.parseString(ok(api("POST", "/channels/$channelId/webhooks", "webhook_create",
            JsonObject().also { it.addProperty("name", WEBHOOK_NAME) }.toString()), NEEDS_WEBHOOKS)).asJsonObject
        log("WEBHOOK channel=$channelId reused=${found != null}")
        val pair = hook.get("id").asString to hook.get("token").asString
        webhooks[channelId] = pair
        return pair
    }

    /**
     * Posts [content] and [files] as [name] with the skin face of [uuid]. In a forum, [channelId] is the forum (it owns the
     * webhook), [threadId] the post to reply in, or [threadName] the title of a new post.
     */
    fun post(channelId: String, name: String, uuid: String, content: String, files: List<DiscordUpload>,
             threadId: String? = null, threadName: String? = null, done: (Boolean?, String?) -> Unit) =
        run("post", {
            DiscordCore.uploadProblem(files)?.let { throw IllegalStateException(it) }
            val id = digits(channelId)
            val payload = DiscordCore.webhookPayload(name, uuid, content, threadName)
            val thread = threadId?.let { "&thread_id=" + digits(it) } ?: ""
            val boundary = "geiler" + UUID.randomUUID().toString().replace("-", "")
            val body = if (files.isEmpty()) payload.toByteArray(Charsets.UTF_8) else DiscordCore.multipart(boundary, payload, files)
            val type = if (files.isEmpty()) "application/json" else "multipart/form-data; boundary=$boundary"
            var reply: Reply? = null
            for (attempt in 0..1) {
                val (hookId, hookToken) = webhook(id)
                reply = send("POST", "$BASE/webhooks/$hookId/$hookToken?wait=true$thread", body, type, false, "webhook_post")
                if (reply.status != 404) break
                webhooks.remove(id) // deleted in Discord; make a new one once
            }
            ok(reply!!)
            log("POST channel=$id thread=${threadId != null} newPost=${threadName != null} chars=${content.length} files=${files.size} bytes=${files.sumOf { it.bytes.size }}")
            true
        }, done)
}
