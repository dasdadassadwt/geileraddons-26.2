package geiler.addons.client.party

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.net.BoundedHttpBodyReader
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.security.SecureRandom
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Local storage + shared Cloudflare Worker sync for the Shitter List.
 *
 * The active API URL comes from (1) an explicit setting override, (2) a tiny JSON config hosted on GitHub
 * (`data/shitter-list-config.json` on `dasdadassadwt/geileraddons-26.2`, so the owner can update/swap the backend
 * without shipping a new mod build), or (3) [DEFAULT_API_URL]. Writes authenticate the reporter via Mojang's
 * standard `joinServer` / `hasJoined` proof (no tokens or secrets in the mod).
 */
object ShitterListService {
    const val GITHUB_CONFIG_URL =
        "https://raw.githubusercontent.com/dasdadassadwt/geileraddons-26.2/main/src/client/resources/data/shitter-list-config.json"

    /** Fallback Worker URL when GitHub config has not loaded yet. */
    const val DEFAULT_API_URL = "https://geiler-shitter-list.shitter-worker.workers.dev"

    private const val STORE_FILE = "shitter-list.json"
    private const val MOJANG_LOOKUP = "https://api.minecraftservices.com/minecraft/profile/lookup/name/"
    private const val MAX_BODY_BYTES = 4 * 1024 * 1024
    private const val REFRESH_INTERVAL_MS = 10 * 60 * 1000L
    private const val CONFIG_REFRESH_MS = 60 * 60 * 1000L
    private val TIMEOUT: Duration = Duration.ofSeconds(10)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() }
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geileraddons-shitter-list").also { it.isDaemon = true }
    }
    private val rng = SecureRandom()

    private var loaded: ShitterListRules.StoreData? = null
    var storeLoadFailed = false
        private set

    @Volatile var githubApiUrl: String? = null
        private set
    @Volatile var lastSyncMs = 0L
        private set
    @Volatile var lastConfigMs = 0L
        private set
    @Volatile var lastStatus = "Not synced yet"
        private set
    @Volatile var syncing = false
        private set

    fun data(): ShitterListRules.StoreData {
        loaded?.let { return it }
        val path = storePath()
        if (path == null) {
            return ShitterListRules.StoreData().also { loaded = it }
        }
        val result = ClientJsonFile.readResult(path, ShitterListRules.StoreData::class.java)
        storeLoadFailed = result.exists && !result.valid()
        return (result.value ?: ShitterListRules.StoreData()).also { loaded = it }
    }

    fun persist() {
        if (storeLoadFailed) return
        val current = loaded ?: return
        val path = storePath() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(current))
    }

    fun resolvedApiUrl(overrideUrl: String): String {
        val custom = overrideUrl.trim().trimEnd('/')
        if (custom.startsWith("https://")) return custom
        githubApiUrl?.let { return it }
        val saved = data().lastApiUrl.trim().trimEnd('/')
        if (saved.startsWith("https://")) return saved
        return DEFAULT_API_URL.trim().trimEnd('/')
    }

    fun refreshIfStale(overrideUrl: String, onDone: (String) -> Unit = {}) {
        val now = System.currentTimeMillis()
        if (!syncing && now - lastSyncMs >= REFRESH_INTERVAL_MS) {
            refresh(overrideUrl, force = false, onDone = onDone)
        }
    }

    fun refresh(overrideUrl: String, force: Boolean = true, onDone: (String) -> Unit = {}) {
        if (syncing) return
        syncing = true
        val etagSnapshot = if (force) "" else data().etag
        worker.execute {
            try {
                maybeFetchGithubConfig(force)
                val apiUrl = resolvedApiUrl(overrideUrl)
                if (apiUrl.isEmpty()) {
                    lastStatus = "Local only (no shared URL configured yet)"
                    lastSyncMs = System.currentTimeMillis()
                    ClientThread.run { onDone(lastStatus) }
                    return@execute
                }
                val builder = HttpRequest.newBuilder(URI.create("$apiUrl/list"))
                    .timeout(TIMEOUT)
                    .header("User-Agent", "${GeilerAddons.MOD_ID}-ShitterList")
                    .GET()
                if (etagSnapshot.isNotEmpty()) builder.header("If-None-Match", etagSnapshot)
                val reply = BoundedHttpBodyReader.send(http, builder.build(), MAX_BODY_BYTES, TIMEOUT)
                when (reply.statusCode()) {
                    304 -> {
                        lastSyncMs = System.currentTimeMillis()
                        lastStatus = "Up to date (${data().shared.size} players)"
                    }
                    in 200..299 -> {
                        val body = String(reply.body(), StandardCharsets.UTF_8)
                        val parsed = ShitterListRules.parseRemoteList(body)
                        if (parsed == null) {
                            lastStatus = "Bad JSON from shared list"
                        } else {
                            val newEtag = reply.headers().firstValue("etag").orElse("")
                            lastSyncMs = System.currentTimeMillis()
                            ClientThread.run {
                                val store = data()
                                store.shared = parsed
                                store.sharedUpdatedAt = lastSyncMs
                                store.etag = newEtag
                                store.lastApiUrl = apiUrl
                                persist()
                                lastStatus = "Synced ${parsed.size} players"
                                onDone(lastStatus)
                            }
                            return@execute
                        }
                    }
                    else -> lastStatus = "Sync HTTP ${reply.statusCode()}"
                }
            } catch (error: Exception) {
                lastStatus = "Sync failed: ${error.javaClass.simpleName}"
            } finally {
                syncing = false
            }
            ClientThread.run { onDone(lastStatus) }
        }
    }

    class SubmitResult(
        val targetName: String,
        val targetUuid: String?,
        val overwritten: Boolean,
        val sharedSynced: Boolean,
        val detail: String,
    )

    /**
     * Resolves [targetName] to a Minecraft UUID, saves the entry locally right away (overwriting the local
     * player's previous entry for that target), and publishes it to the shared Worker using Mojang session auth.
     */
    fun addEntry(
        targetName: String,
        reason: String,
        overrideUrl: String,
        onDone: (SubmitResult) -> Unit,
    ) {
        val mc = Minecraft.getInstance()
        val user = mc.user
        val reporterName = user.name
        val reporterUuid = user.profileId
        val accessToken = user.accessToken
        val cleanTarget = targetName.trim()
        val cleanReason = ShitterListRules.sanitizeReason(reason)
        val now = System.currentTimeMillis()

        // Save locally immediately so the player sees it even before network completes.
        val store = data()
        val overwrittenLocal = ShitterListRules.upsert(
            store.local,
            null,
            cleanTarget,
            reporterUuid.toString(),
            reporterName,
            cleanReason,
            now,
        )
        persist()

        worker.execute {
            val resolved = lookupMojangProfile(cleanTarget)
            val canonicalName = resolved?.second ?: cleanTarget
            val targetUuid = resolved?.first

            if (targetUuid != null) {
                ClientThread.run {
                    ShitterListRules.upsert(
                        data().local,
                        targetUuid,
                        canonicalName,
                        reporterUuid.toString(),
                        reporterName,
                        cleanReason,
                        now,
                    )
                    persist()
                }
            }

            maybeFetchGithubConfig(false)
            val apiUrl = resolvedApiUrl(overrideUrl)
            if (apiUrl.isEmpty()) {
                ClientThread.run {
                    onDone(SubmitResult(canonicalName, targetUuid, overwrittenLocal, false, "Saved locally (shared URL not set yet)."))
                }
                return@execute
            }
            if (targetUuid == null) {
                ClientThread.run {
                    onDone(SubmitResult(canonicalName, null, overwrittenLocal, false, "Saved locally (could not resolve Mojang UUID for shared upload)."))
                }
                return@execute
            }

            val uploadError = try {
                val serverId = randomServerId()
                mc.services().sessionService().joinServer(reporterUuid, accessToken, serverId)
                val payload = JsonObject().apply {
                    addProperty("targetUuid", targetUuid)
                    addProperty("targetName", canonicalName)
                    addProperty("reason", cleanReason)
                    addProperty("reporterName", reporterName)
                    addProperty("serverId", serverId)
                }
                val request = HttpRequest.newBuilder(URI.create("$apiUrl/entry"))
                    .timeout(TIMEOUT)
                    .header("User-Agent", "${GeilerAddons.MOD_ID}-ShitterList")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build()
                val reply = BoundedHttpBodyReader.send(http, request, MAX_BODY_BYTES, TIMEOUT)
                if (reply.statusCode() in 200..299) {
                    null
                } else {
                    val body = String(reply.body(), StandardCharsets.UTF_8).take(120)
                    "HTTP ${reply.statusCode()} $body".trim()
                }
            } catch (error: Exception) {
                error.message ?: error.javaClass.simpleName
            }

            if (uploadError == null) {
                ClientThread.run {
                    ShitterListRules.upsert(
                        data().shared,
                        targetUuid,
                        canonicalName,
                        reporterUuid.toString(),
                        reporterName,
                        cleanReason,
                        now,
                    )
                    data().etag = ""
                    persist()
                    onDone(SubmitResult(canonicalName, targetUuid, overwrittenLocal, true, "Synced to shared list."))
                }
            } else {
                ClientThread.run {
                    onDone(SubmitResult(canonicalName, targetUuid, overwrittenLocal, false, "Saved locally; shared upload failed ($uploadError)."))
                }
            }
        }
    }

    /** Removes the local player's own entry for [targetName] locally and on the shared Worker. */
    fun removeOwnEntry(
        targetName: String,
        overrideUrl: String,
        onDone: (Boolean, String) -> Unit,
    ) {
        val mc = Minecraft.getInstance()
        val user = mc.user
        val reporterName = user.name
        val reporterUuid = user.profileId
        val accessToken = user.accessToken
        val cleanTarget = targetName.trim()

        val store = data()
        val removedLocal = ShitterListRules.removeReporterEntry(
            store.local,
            null,
            cleanTarget,
            reporterUuid.toString(),
            reporterName,
        )
        val removedSharedLocal = ShitterListRules.removeReporterEntry(
            store.shared,
            null,
            cleanTarget,
            reporterUuid.toString(),
            reporterName,
        )
        if (removedLocal || removedSharedLocal) persist()

        worker.execute {
            val resolved = lookupMojangProfile(cleanTarget)
            val targetUuid = resolved?.first
            maybeFetchGithubConfig(false)
            val apiUrl = resolvedApiUrl(overrideUrl)
            if (apiUrl.isEmpty() || targetUuid == null) {
                val ok = removedLocal || removedSharedLocal
                ClientThread.run {
                    onDone(ok, if (ok) "Removed your local entry for $cleanTarget." else "You had no entry for $cleanTarget.")
                }
                return@execute
            }
            val remoteErr = try {
                val serverId = randomServerId()
                mc.services().sessionService().joinServer(reporterUuid, accessToken, serverId)
                val payload = JsonObject().apply {
                    addProperty("targetUuid", targetUuid)
                    addProperty("reporterName", reporterName)
                    addProperty("serverId", serverId)
                }
                val request = HttpRequest.newBuilder(URI.create("$apiUrl/entry"))
                    .timeout(TIMEOUT)
                    .header("User-Agent", "${GeilerAddons.MOD_ID}-ShitterList")
                    .header("Content-Type", "application/json")
                    .method("DELETE", HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build()
                val reply = BoundedHttpBodyReader.send(http, request, MAX_BODY_BYTES, TIMEOUT)
                if (reply.statusCode() in 200..299) null else "HTTP ${reply.statusCode()}"
            } catch (error: Exception) {
                error.message ?: error.javaClass.simpleName
            }
            ClientThread.run {
                if (remoteErr == null) {
                    data().etag = ""
                    persist()
                    onDone(true, "Removed your entry for ${resolved.second} from the shared list.")
                } else {
                    onDone(removedLocal || removedSharedLocal, "Removed locally; shared delete failed ($remoteErr).")
                }
            }
        }
    }

    internal fun ensureGithubConfig(force: Boolean = false) {
        maybeFetchGithubConfig(force)
    }

    private fun maybeFetchGithubConfig(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastConfigMs < CONFIG_REFRESH_MS) return
        lastConfigMs = now
        try {
            val request = HttpRequest.newBuilder(URI.create(GITHUB_CONFIG_URL))
                .timeout(Duration.ofSeconds(6))
                .header("User-Agent", "${GeilerAddons.MOD_ID}-ShitterList")
                .GET()
                .build()
            val reply = BoundedHttpBodyReader.send(http, request, 64 * 1024, Duration.ofSeconds(6))
            if (reply.statusCode() in 200..299) {
                ShitterListRules.parseRemoteConfigUrl(String(reply.body(), StandardCharsets.UTF_8))?.let { url ->
                    githubApiUrl = url
                }
            }
        } catch (_: Exception) {
            // Keep cached/default URL when GitHub is unreachable.
        }
    }

    private fun lookupMojangProfile(name: String): Pair<String, String>? {
        if (!ShitterListRules.isValidIgn(name)) return null
        return try {
            val encoded = URLEncoder.encode(name, StandardCharsets.UTF_8)
            val request = HttpRequest.newBuilder(URI.create("$MOJANG_LOOKUP$encoded"))
                .timeout(TIMEOUT)
                .header("User-Agent", "${GeilerAddons.MOD_ID}-ShitterList")
                .GET()
                .build()
            val reply = BoundedHttpBodyReader.send(http, request, 64 * 1024, TIMEOUT)
            if (reply.statusCode() != 200) return null
            val obj = JsonParser.parseString(String(reply.body(), StandardCharsets.UTF_8)).asJsonObject
            val id = ShitterListRules.normalizeUuid(obj.get("id")?.asString) ?: return null
            val exactName = obj.get("name")?.asString ?: name
            id to exactName
        } catch (_: Exception) {
            null
        }
    }

    private fun randomServerId(): String {
        val bytes = ByteArray(20)
        rng.nextBytes(bytes)
        val sb = StringBuilder(40)
        for (b in bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun storePath(): Path? = ModPaths.fileOrNull(STORE_FILE)
}
