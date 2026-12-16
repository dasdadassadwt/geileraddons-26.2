package geiler.addons.client.sync

import geiler.addons.GeilerAddons
import geiler.addons.client.cosmetics.CosmeticProfileCodec
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.PlayerNamesModule
import geiler.addons.client.module.impl.PlayerSizeModule
import geiler.addons.client.module.impl.ShitterListModule
import geiler.addons.client.net.BoundedHttpBodyReader
import geiler.addons.client.party.ShitterListRules
import geiler.addons.client.party.ShitterListService
import geiler.addons.client.presentation.ModUserRegistry
import geiler.addons.client.presentation.PlayerPresentationProfileStore
import geiler.addons.client.presentation.PlayerPresentationProfiles
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.time.Duration
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one network path for cosmetics, player names, sizes, the prefix and the Shitter List: at most two requests per
 * session. [start] reads the whole list once when the game starts (`GET /sync`, ETag-cached); [uploadOnClose] writes your
 * own data once when the game closes, only if it changed or the last upload never finished. Nothing is sent during play.
 *
 * Each category has two switches in General settings, both off by default: **Share** (your data goes up) and **Show**
 * (other players' data is applied). If the read fails, the last cached list stays in use and nothing is retried.
 */
object SyncService {
    const val DEFAULT_API_URL = "https://geiler-shitter-list.shitter-worker.workers.dev"
    private const val STATE_FILE = "sync-state.json"
    private const val CACHE_FILE = "sync-cache.json"
    private val READ_TIMEOUT: Duration = Duration.ofSeconds(8)

    /** The close-time write blocks game exit, so it gets a short deadline. */
    private val WRITE_TIMEOUT: Duration = Duration.ofSeconds(4)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build() }
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "geileraddons-sync").also { it.isDaemon = true } }
    private val rng = SecureRandom()
    private val started = AtomicBoolean(false)

    private var state: UploadStateHolder? = null

    private class UploadStateHolder(val value: SyncRules.UploadState, val loadFailed: Boolean)

    /** Starts the single read when the game starts. Safe to call once; later calls do nothing. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        val show = GeneralModule.INSTANCE.showToggles()
        val share = GeneralModule.INSTANCE.shareToggles()
        if (!show.any() && !share.any()) {
            // Nothing to read; also forget reports an earlier session cached, since this one shows none.
            ClientThread.run { ShitterListService.setShared(LinkedHashMap()) }
            ShitterListService.lastStatus = "Sync is off (enable it in General settings)"
            return
        }
        val url = apiUrl()
        worker.execute { read(url, show, share) }
    }

    private fun read(url: String, show: SyncRules.Toggles, share: SyncRules.Toggles) {
        try {
            val cachePath = ModPaths.fileOrNull(CACHE_FILE)
            val cached = cachePath?.let { readText(it) }?.let { SyncRules.parseList(it) }
            if (cached != null) apply(cached, show, share, "cached")

            val builder = HttpRequest.newBuilder(URI.create("$url/sync"))
                .timeout(READ_TIMEOUT)
                .header("Accept", "application/json")
                .header("Accept-Encoding", "gzip")
                .header("User-Agent", "${GeilerAddons.MOD_ID}-sync")
                .GET()
            val st = state().value
            if (cached != null && st.etag.isNotEmpty()) builder.header("If-None-Match", st.etag)
            val reply = BoundedHttpBodyReader.send(http, builder.build(), SyncRules.MAX_BODY_BYTES, READ_TIMEOUT)
            when (val code = reply.statusCode()) {
                304 -> if (cached != null) GeilerAddons.LOGGER.info("Sync list unchanged ({} users)", cached.size)
                in 200..299 -> {
                    val bytes = BoundedHttpBodyReader.decode(
                        reply.body(), reply.headers().firstValue("content-encoding").orElse(""), SyncRules.MAX_BODY_BYTES,
                    )
                    val body = String(bytes, StandardCharsets.UTF_8)
                    val parsed = SyncRules.parseList(body)
                    if (parsed == null) {
                        GeilerAddons.LOGGER.warn("Sync list was not valid; keeping the cached copy")
                    } else {
                        apply(parsed, show, share, "downloaded")
                        cachePath?.let { ClientJsonFile.writeAsync(it, body) }
                        st.etag = reply.headers().firstValue("etag").orElse("")
                        saveState()
                    }
                }
                else -> GeilerAddons.LOGGER.warn("Sync list request failed: HTTP {}; keeping the cached copy", code)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Sync list request failed ({}); keeping the cached copy", error.javaClass.simpleName)
        }
    }

    private fun apply(users: Map<String, SyncRules.User>, show: SyncRules.Toggles, share: SyncRules.Toggles, source: String) {
        val ownUuid = Minecraft.getInstance()?.user?.profileId?.let { ShitterListRules.normalizeUuid(it.toString()) }
        ModUserRegistry.setUsers(if (show.prefix) SyncRules.prefixUsers(users) else emptyMap())
        val entries = SyncRules.visibleEntries(users, show, share, ownUuid)
        PlayerPresentationProfileStore.INSTANCE.set(PlayerPresentationProfiles.fromEntries(entries))
        val reports = SyncRules.visibleReports(users, show, share, ownUuid)
        ClientThread.run {
            ShitterListService.setShared(reports)
            ShitterListService.lastStatus = "Synced ${reports.size} flagged players ($source)"
        }
        GeilerAddons.LOGGER.info("Sync list applied ({}): users={} profiles={}", source, users.size, entries.size)
    }

    /**
     * Writes your own data when the game closes. Runs on the client thread after every local store is saved. An upload is
     * marked pending on disk before it starts and cleared only on success, so a failed or interrupted one is sent again
     * at the next close (the next session's close write is the retry; no extra request).
     */
    fun uploadOnClose() {
        val toggles = GeneralModule.INSTANCE.shareToggles()
        if (!toggles.any() && !state().value.clear) return
        try {
            val mc = Minecraft.getInstance()
            val user = mc.user
            val name = user.name.trim()
            val uuid = ShitterListRules.normalizeUuid(user.profileId.toString())
            if (uuid == null || !ShitterListRules.isValidIgn(name)) return

            val st = state().value
            val share = toggles.any()
            val profile = if (share) buildOwnProfile(toggles) else com.google.gson.JsonObject()
            val reports = if (toggles.shitter) SyncRules.ownReports(allKnownReports(), uuid) else null
            val hash = SyncRules.payloadHash(profile, reports, name)
            if (!SyncRules.needsClear(st) && !SyncRules.needsUpload(toggles, st, hash)) return

            st.pending = true
            saveState()
            val serverId = randomServerId()
            try {
                mc.services().sessionService().joinServer(user.profileId, user.accessToken, serverId)
            } catch (_: Exception) {
                // Offline or dev sessions; the server decides.
            }
            val body = if (share) SyncRules.uploadBody(name, serverId, profile, reports, st.clear) else SyncRules.clearBody(name, serverId)
            val request = HttpRequest.newBuilder(URI.create("${apiUrl()}/sync"))
                .timeout(WRITE_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("User-Agent", "${GeilerAddons.MOD_ID}-sync")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build()
            val reply = BoundedHttpBodyReader.send(http, request, 64 * 1024, WRITE_TIMEOUT)
            if (reply.statusCode() in 200..299) {
                st.pending = false
                st.clear = false
                st.lastHash = if (share) hash else ""
                saveState()
                GeilerAddons.LOGGER.info("Sync upload done (categories: {})", describe(toggles))
            } else {
                GeilerAddons.LOGGER.warn("Sync upload failed: HTTP {}; it will be retried at the next close", reply.statusCode())
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Sync upload failed ({}); it will be retried at the next close", error.javaClass.simpleName)
        }
    }

    /**
     * The "Clear My Shared Data" button: switches every Share switch off and queues the removal of your row and reports
     * from the server. It is sent with the close write, so nothing goes over the network while you play.
     */
    fun requestClear() {
        GeneralModule.INSTANCE.disableSharing()
        state().value.clear = true
        saveState()
    }

    private fun buildOwnProfile(toggles: SyncRules.Toggles): com.google.gson.JsonObject {
        val own = PlayerNamesModule.INSTANCE.syncedOwnEntry()
        var cosmetics: com.google.gson.JsonObject? = null
        if (toggles.cosmetics) {
            val encoded = CosmeticProfileCodec.encode(CosmeticsModule.INSTANCE.syncedLoadout())
            if (encoded.toString().length <= SyncRules.MAX_COSMETICS_CHARS) {
                cosmetics = encoded
            } else {
                GeilerAddons.LOGGER.warn("Cosmetics are too large to share; they stay local")
            }
        }
        return SyncRules.buildProfile(
            toggles,
            own?.alias(),
            own?.color(),
            own?.gradient() ?: emptyList(),
            own?.animation()?.cyclesPerSecond,
            PlayerSizeModule.INSTANCE.syncedOwnSize(),
            cosmetics,
        )
    }

    /** Local reports plus the ones the server already holds for you, so a second PC with an empty list never wipes them. */
    private fun allKnownReports(): Map<String, ShitterListRules.PlayerRecord> {
        val merged = ShitterListRules.allMergedPlayers(ShitterListService.data())
        val out = LinkedHashMap<String, ShitterListRules.PlayerRecord>(merged.size)
        for ((index, record) in merged.withIndex()) out[index.toString()] = record
        return out
    }

    private fun apiUrl(): String {
        val custom = ShitterListModule.INSTANCE.apiUrlOverride().trim().trimEnd('/')
        return if (custom.startsWith("https://")) custom else DEFAULT_API_URL
    }

    private fun describe(t: SyncRules.Toggles): String = listOfNotNull(
        "cosmetics".takeIf { t.cosmetics }, "names".takeIf { t.names }, "size".takeIf { t.size },
        "prefix".takeIf { t.prefix }, "shitter".takeIf { t.shitter },
    ).joinToString(",")

    @Synchronized
    private fun state(): UploadStateHolder {
        state?.let { return it }
        val path = ModPaths.fileOrNull(STATE_FILE)
        val loaded = if (path == null) null else ClientJsonFile.readResult(path, SyncRules.UploadState::class.java)
        val holder = UploadStateHolder(loaded?.value ?: SyncRules.UploadState(), loaded != null && loaded.exists && !loaded.valid())
        state = holder
        return holder
    }

    /** Written synchronously: at game close the async writers may already be gone. A state file that failed to parse is kept. */
    @Synchronized
    private fun saveState() {
        val holder = state ?: return
        if (holder.loadFailed) return
        val path = ModPaths.fileOrNull(STATE_FILE) ?: return
        try {
            AtomicFiles.writeString(path, ClientJsonFile.GSON.toJson(holder.value))
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not save sync state: {}", error.message)
        }
    }

    private fun readText(path: Path): String? = try {
        if (Files.isRegularFile(path)) Files.readString(path, StandardCharsets.UTF_8) else null
    } catch (_: Exception) {
        null
    }

    private fun randomServerId(): String {
        val bytes = ByteArray(20)
        rng.nextBytes(bytes)
        val sb = StringBuilder(40)
        for (b in bytes) sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }
}
