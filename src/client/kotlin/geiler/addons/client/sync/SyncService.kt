package geiler.addons.client.sync

import com.google.gson.JsonObject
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
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one network path for cosmetics, player names, sizes, the prefix and the Shitter List.
 *
 * Flow:
 * 1. If any Share or Show toggle is on at launch (or turned on mid-session), fetch once (`GET /sync`, ETag-cached)
 *    and start the periodic timer (default 3 min, configurable 3..60 min, with ±15s jitter).
 * 2. Local edits (cosmetics, names, size, prefix, shitter list, share toggles, or Clear My Shared Data) are not sent
 *    immediately; dirtiness is tracked via payload hash + `pending` / `clear` state.
 * 3. When the timer fires:
 *    - Dirty / pending / clear: 1 combined `POST /sync` that also returns the refreshed shared snapshot + ETag.
 *      Clears dirty state only on success; stays dirty to retry on the next tick on failure.
 *    - Clean: 1 combined `GET /sync` with `If-None-Match` (`304` when unchanged).
 *    - Resets the timer with jitter.
 * 4. On clean exit (including Quit to Desktop), flushes any unpushed local changes with a short 4 s deadline.
 */
object SyncService {
    const val DEFAULT_API_URL = "https://geiler-shitter-list.shitter-worker.workers.dev"
    private const val STATE_FILE = "sync-state.json"
    private const val CACHE_FILE = "sync-cache.json"
    private const val TICK_POLL_INTERVAL = 20
    private val READ_TIMEOUT: Duration = Duration.ofSeconds(8)
    private val PERIODIC_WRITE_TIMEOUT: Duration = Duration.ofSeconds(6)

    /** The close-time write blocks game exit, so it gets a short deadline. */
    private val CLOSE_WRITE_TIMEOUT: Duration = Duration.ofSeconds(4)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build() }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "geileraddons-sync").also { it.isDaemon = true }
    }
    private val rng = SecureRandom()
    private val started = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)

    /** Serializes HTTP sync operations between the periodic timer and [uploadOnClose]. Never held across [ClientThread.run]. */
    private val syncLock = Any()
    private val timerLock = Any()

    private var state: UploadStateHolder? = null
    private var scheduledTick: ScheduledFuture<*>? = null
    private var active = false
    private var hasFetchedThisSession = false
    private var lastShow: SyncRules.Toggles? = null
    private var lastShare: SyncRules.Toggles? = null
    private var lastIntervalMinutes: Int = SyncRules.DEFAULT_INTERVAL_MINUTES
    private var tickCounter = 0

    @Volatile
    private var lastUsers: Map<String, SyncRules.User>? = null

    private class UploadStateHolder(val value: SyncRules.UploadState, val loadFailed: Boolean)

    private class TickSnapshot(
        val url: String,
        val show: SyncRules.Toggles,
        val share: SyncRules.Toggles,
        val intervalMinutes: Int,
        val profileId: UUID?,
        val accessToken: String?,
        val name: String,
        val uuid: String?,
        val profile: JsonObject,
        val reports: List<SyncRules.Report>?,
        val hash: String?,
    )

    /** Starts the initial read and periodic timer if any sync switch is enabled. Safe to call once. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        val show = GeneralModule.INSTANCE.showToggles()
        val share = GeneralModule.INSTANCE.shareToggles()
        val interval = GeneralModule.INSTANCE.syncIntervalMinutes()
        lastShow = show
        lastShare = share
        lastIntervalMinutes = interval

        val hasClear = state().value.clear
        if (!show.any() && !share.any() && !hasClear) {
            clearAppliedSharedState()
            return
        }
        activate(show, share, interval, triggerInitialRead = show.any() || share.any())
    }

    /**
     * Polled on the Minecraft client thread to react to General settings changes (turning sync on/off, flipping
     * Show/Share toggles, or changing the sync interval) without requiring a game restart.
     */
    fun tick() {
        if (!started.get() || closing.get()) return
        tickCounter++
        if (tickCounter < TICK_POLL_INTERVAL) return
        tickCounter = 0

        val show = GeneralModule.INSTANCE.showToggles()
        val share = GeneralModule.INSTANCE.shareToggles()
        val interval = GeneralModule.INSTANCE.syncIntervalMinutes()
        val hasClear = state().value.clear
        val shouldBeActive = show.any() || share.any() || hasClear

        val showChanged = show != lastShow
        val shareChanged = share != lastShare
        val intervalChanged = interval != lastIntervalMinutes
        lastShow = show
        lastShare = share
        lastIntervalMinutes = interval

        if (!active && shouldBeActive) {
            activate(show, share, interval, triggerInitialRead = (show.any() || share.any()) && !hasFetchedThisSession)
            return
        }
        if (active && !shouldBeActive) {
            deactivate()
            return
        }
        if (!active) return

        if (showChanged || shareChanged) {
            val cached = lastUsers
            if (cached != null) {
                apply(cached, show, share, "cached")
            } else if ((show.any() || share.any()) && !hasFetchedThisSession) {
                hasFetchedThisSession = true
                val url = apiUrl()
                scheduler.execute {
                    synchronized(syncLock) {
                        if (!closing.get()) read(url, show, share, loadDiskCacheFirst = true)
                    }
                }
            }
        }
        if (intervalChanged) {
            scheduleNextTick(interval)
        }
    }

    private fun activate(show: SyncRules.Toggles, share: SyncRules.Toggles, intervalMinutes: Int, triggerInitialRead: Boolean) {
        active = true
        if (triggerInitialRead) {
            hasFetchedThisSession = true
            val url = apiUrl()
            scheduler.execute {
                synchronized(syncLock) {
                    if (!closing.get()) read(url, show, share, loadDiskCacheFirst = true)
                }
            }
        }
        scheduleNextTick(intervalMinutes)
    }

    private fun deactivate() {
        active = false
        cancelScheduledTick()
        clearAppliedSharedState()
    }

    private fun clearAppliedSharedState() {
        ModUserRegistry.setUsers(emptyMap())
        PlayerPresentationProfileStore.INSTANCE.set(PlayerPresentationProfiles.fromEntries(emptyList()))
        ClientThread.run { ShitterListService.setShared(LinkedHashMap()) }
        ShitterListService.lastStatus = "Sync is off (enable it in General settings)"
    }

    private fun scheduleNextTick(intervalMinutes: Int) {
        synchronized(timerLock) {
            scheduledTick?.cancel(false)
            scheduledTick = null
            if (closing.get() || !active) return
            val delayMs = SyncRules.nextDelayMillis(intervalMinutes, randomJitterUnit())
            scheduledTick = scheduler.schedule({ onTimerTick() }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun cancelScheduledTick() {
        synchronized(timerLock) {
            scheduledTick?.cancel(false)
            scheduledTick = null
        }
    }

    private fun onTimerTick() {
        if (closing.get()) return
        val snap = captureSnapshotFromClientThread() ?: run {
            if (!closing.get() && active) scheduleNextTick(lastIntervalMinutes)
            return
        }
        var shouldReschedule = true
        try {
            synchronized(syncLock) {
                if (closing.get()) {
                    shouldReschedule = false
                    return
                }
                val st = state().value
                when (SyncRules.tickAction(snap.show, snap.share, st, snap.hash)) {
                    SyncRules.TickAction.SKIP -> {
                        shouldReschedule = false
                    }
                    SyncRules.TickAction.WRITE_AND_READ -> {
                        performUpload(snap, PERIODIC_WRITE_TIMEOUT, applySnapshotResponse = true)
                    }
                    SyncRules.TickAction.READ_ONLY -> {
                        read(snap.url, snap.show, snap.share, loadDiskCacheFirst = lastUsers == null)
                    }
                }
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Periodic sync tick failed ({})", error.javaClass.simpleName)
        } finally {
            if (shouldReschedule && !closing.get() && active) {
                scheduleNextTick(snap.intervalMinutes)
            }
        }
    }

    private fun captureSnapshotFromClientThread(): TickSnapshot? {
        val future = CompletableFuture<TickSnapshot?>()
        ClientThread.run {
            if (closing.get()) {
                future.complete(null)
            } else {
                try {
                    future.complete(captureSnapshotOnClientThread())
                } catch (error: Exception) {
                    future.completeExceptionally(error)
                }
            }
        }
        return try {
            future.get(5, TimeUnit.SECONDS)
        } catch (_: Exception) {
            null
        }
    }

    private fun captureSnapshotOnClientThread(): TickSnapshot {
        val show = GeneralModule.INSTANCE.showToggles()
        val share = GeneralModule.INSTANCE.shareToggles()
        val interval = GeneralModule.INSTANCE.syncIntervalMinutes()
        val url = apiUrl()
        val mc = Minecraft.getInstance()
        val user = mc.user
        val name = user.name.trim()
        val uuid = ShitterListRules.normalizeUuid(user.profileId.toString())
        val validIdentity = uuid != null && ShitterListRules.isValidIgn(name)
        val profile = if (validIdentity && share.any()) buildOwnProfile(share) else JsonObject()
        val reports = if (validIdentity && share.shitter) SyncRules.ownReports(allKnownReports(), uuid!!) else null
        val hash = if (validIdentity) SyncRules.payloadHash(profile, reports, name) else null
        return TickSnapshot(url, show, share, interval, user.profileId, user.accessToken, name, uuid, profile, reports, hash)
    }

    private fun read(url: String, show: SyncRules.Toggles, share: SyncRules.Toggles, loadDiskCacheFirst: Boolean) {
        try {
            val cachePath = ModPaths.fileOrNull(CACHE_FILE)
            val cached = if (loadDiskCacheFirst) {
                cachePath?.let { readText(it) }?.let { SyncRules.parseList(it) }?.also {
                    apply(it, show, share, "cached")
                }
            } else {
                lastUsers
            }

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
        lastUsers = users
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
     * Flushes any unpushed local changes when the game closes (including Quit to Desktop). Runs on the client thread
     * after every local store is saved. Stops the periodic timer first and serializes with any in-flight tick so
     * nothing is dropped or double-sent.
     */
    fun uploadOnClose() {
        closing.set(true)
        cancelScheduledTick()
        scheduler.shutdown()

        val snap = try {
            captureSnapshotOnClientThread()
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Sync close snapshot failed ({})", error.javaClass.simpleName)
            return
        }
        synchronized(syncLock) {
            val st = state().value
            if (!snap.share.any() && !st.clear) return
            val hash = snap.hash ?: return
            if (!SyncRules.needsClear(st) && !SyncRules.needsUpload(snap.share, st, hash)) return
            performUpload(snap, CLOSE_WRITE_TIMEOUT, applySnapshotResponse = false)
        }
    }

    private fun performUpload(snap: TickSnapshot, timeout: Duration, applySnapshotResponse: Boolean) {
        val hash = snap.hash ?: return
        val profileId = snap.profileId ?: return
        val st = state().value
        val share = snap.share.any()
        try {
            st.pending = true
            saveState()
            val serverId = randomServerId()
            try {
                Minecraft.getInstance().services().sessionService().joinServer(profileId, snap.accessToken, serverId)
            } catch (_: Exception) {
                // Offline or dev sessions; the server decides.
            }
            val body = if (share) {
                SyncRules.uploadBody(snap.name, serverId, snap.profile, snap.reports, st.clear)
            } else {
                SyncRules.clearBody(snap.name, serverId)
            }
            val request = HttpRequest.newBuilder(URI.create("${snap.url}/sync"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Accept-Encoding", "gzip")
                .header("User-Agent", "${GeilerAddons.MOD_ID}-sync")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build()
            val reply = BoundedHttpBodyReader.send(http, request, SyncRules.MAX_BODY_BYTES, timeout)
            if (reply.statusCode() in 200..299) {
                st.pending = false
                st.clear = false
                st.lastHash = if (share) hash else ""
                if (applySnapshotResponse) {
                    val bytes = BoundedHttpBodyReader.decode(
                        reply.body(), reply.headers().firstValue("content-encoding").orElse(""), SyncRules.MAX_BODY_BYTES,
                    )
                    val responseBody = String(bytes, StandardCharsets.UTF_8)
                    val parsed = SyncRules.parseList(responseBody)
                    if (parsed != null) {
                        apply(parsed, snap.show, snap.share, "synced")
                        ModPaths.fileOrNull(CACHE_FILE)?.let { ClientJsonFile.writeAsync(it, responseBody) }
                        val etag = reply.headers().firstValue("etag").orElse("")
                        if (etag.isNotEmpty()) st.etag = etag
                    }
                }
                saveState()
                GeilerAddons.LOGGER.info("Sync upload done (categories: {})", describe(snap.share))
            } else {
                GeilerAddons.LOGGER.warn("Sync upload failed: HTTP {}; keeping dirty to retry", reply.statusCode())
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Sync upload failed ({}); keeping dirty to retry", error.javaClass.simpleName)
        }
    }

    /**
     * The "Clear My Shared Data" button: switches every Share switch off and queues the removal of your row and reports
     * from the server on the next sync tick (or when the game closes).
     */
    fun requestClear() {
        GeneralModule.INSTANCE.disableSharing()
        state().value.clear = true
        saveState()
        if (started.get() && !closing.get() && !active) {
            activate(
                GeneralModule.INSTANCE.showToggles(),
                GeneralModule.INSTANCE.shareToggles(),
                GeneralModule.INSTANCE.syncIntervalMinutes(),
                triggerInitialRead = false,
            )
        }
    }

    private fun buildOwnProfile(toggles: SyncRules.Toggles): JsonObject {
        val own = PlayerNamesModule.INSTANCE.syncedOwnEntry()
        var cosmetics: JsonObject? = null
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

    private fun randomJitterUnit(): Double = rng.nextDouble() * 2.0 - 1.0

    private fun randomServerId(): String {
        val bytes = ByteArray(20)
        rng.nextBytes(bytes)
        val sb = StringBuilder(40)
        for (b in bytes) sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }
}
