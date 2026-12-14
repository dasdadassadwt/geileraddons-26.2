package geiler.addons.client.presentation

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.net.BoundedHttpBodyReader
import geiler.addons.client.party.ShitterListRules
import geiler.addons.client.party.ShitterListService
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.security.SecureRandom
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared registry of GeilerAddons users backed by the same Cloudflare Worker as the Shitter List.
 *
 * On startup, fetches `GET /users` (ETag-cached locally in `mod-users.json`) and, if the local player's
 * UUID is missing or their username changed, registers them once via `POST /users/register`.
 */
object ModUserRegistry {
    private const val STORE_FILE = "mod-users.json"
    private const val MAX_BODY_BYTES = 4 * 1024 * 1024
    private const val REFRESH_INTERVAL_MS = 15 * 60 * 1000L
    private val TIMEOUT: Duration = Duration.ofSeconds(10)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() }
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geileraddons-mod-users").also { it.isDaemon = true }
    }
    private val rng = SecureRandom()
    private val started = AtomicBoolean(false)
    private val revisionCounter = AtomicLong(1L)

    class StoreData {
        @JvmField var etag: String = ""
        @JvmField var updatedAt: Long = 0L
        @JvmField var users: LinkedHashMap<String, String> = LinkedHashMap()
    }

    private class Snapshot(
        val uuidToName: Map<String, String>,
        val namesLower: Set<String>,
        val revision: Long,
    ) {
        companion object {
            val EMPTY = Snapshot(emptyMap(), emptySet(), 0L)
        }
    }

    private class CachedKnownNames(
        val snapshotRevision: Long,
        val localNameLower: String?,
        val names: Set<String>,
    )

    private var loaded: StoreData? = null
    private var storeLoadFailed = false

    @Volatile private var snapshot: Snapshot = Snapshot.EMPTY
    @Volatile private var cachedKnownNames: CachedKnownNames = CachedKnownNames(-1L, null, emptySet())
    @Volatile private var syncing = false
    @Volatile private var lastSyncMs = 0L
    @Volatile private var fetchedSuccessfully = false
    @Volatile private var lastRegisteredKey: String? = null
    @Volatile var lastStatus: String = "Not synced yet"
        private set

    fun start() {
        if (!started.compareAndSet(false, true)) return
        worker.execute {
            val cached = loadStoreOnWorker()
            publishSnapshot(cached.users)
            syncAndMaybeRegister(force = false)
        }
    }

    fun onServerJoin() {
        if (!started.get()) {
            start()
            return
        }
        val now = System.currentTimeMillis()
        val stale = !fetchedSuccessfully || now - lastSyncMs >= REFRESH_INTERVAL_MS
        val identity = localIdentity()
        val missingLocal = identity != null &&
            needsRegistration(snapshot.uuidToName, identity.normalizedUuid, identity.username) &&
            lastRegisteredKey != "${identity.normalizedUuid}:${identity.username}"
        if (stale) {
            worker.execute { syncAndMaybeRegister(force = false) }
        } else if (missingLocal) {
            worker.execute {
                ShitterListService.ensureGithubConfig(false)
                val apiUrl = ShitterListService.resolvedApiUrl("")
                if (apiUrl.isNotEmpty()) maybeRegisterCurrentUser(apiUrl)
            }
        }
    }

    fun persist() {
        if (storeLoadFailed) return
        val current = loaded ?: return
        val path = storePath() ?: return
        val copy = StoreData().apply {
            etag = current.etag
            updatedAt = current.updatedAt
            users = LinkedHashMap(current.users)
        }
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(copy))
    }

    @JvmStatic
    fun revision(): Long = snapshot.revision

    @JvmStatic
    fun isModUser(uuid: UUID?, username: String?): Boolean {
        val normUuid = uuid?.let { normalizeUuid(it.toString()) }
        val lowerName = username?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        val local = localIdentity()
        if (local != null) {
            if (normUuid != null && normUuid == local.normalizedUuid) return true
            if (lowerName != null && lowerName == local.username.lowercase(Locale.ROOT)) return true
        }
        val snap = snapshot
        if (normUuid != null && snap.uuidToName.containsKey(normUuid)) return true
        if (lowerName != null && snap.namesLower.contains(lowerName)) return true
        return false
    }

    @JvmStatic
    fun knownUsernamesLower(): Set<String> {
        val snap = snapshot
        val localLower = localIdentity()?.username?.lowercase(Locale.ROOT)
        val cached = cachedKnownNames
        if (cached.snapshotRevision == snap.revision && cached.localNameLower == localLower) {
            return cached.names
        }
        val merged = if (localLower == null || snap.namesLower.contains(localLower)) {
            snap.namesLower
        } else {
            val combined = HashSet<String>(snap.namesLower.size + 1)
            combined.addAll(snap.namesLower)
            combined.add(localLower)
            java.util.Set.copyOf(combined)
        }
        cachedKnownNames = CachedKnownNames(snap.revision, localLower, merged)
        return merged
    }

    @JvmStatic
    fun normalizeUuid(raw: String?): String? = ShitterListRules.normalizeUuid(raw)

    @JvmStatic
    fun isValidIgn(raw: String?): Boolean = ShitterListRules.isValidIgn(raw)

    @JvmStatic
    fun needsRegistration(users: Map<String, String>, uuid: String?, username: String?): Boolean {
        val normUuid = normalizeUuid(uuid) ?: return false
        val cleanName = username?.trim() ?: return false
        if (!isValidIgn(cleanName)) return false
        val existing = users[normUuid] ?: return true
        return existing != cleanName
    }

    @JvmStatic
    fun parseRemoteUsers(json: String): LinkedHashMap<String, String>? {
        return try {
            val root = JsonParser.parseString(json).asJsonObject
            val usersObj = root.getAsJsonObject("users") ?: return LinkedHashMap()
            val out = LinkedHashMap<String, String>(usersObj.size())
            for ((rawUuid, value) in usersObj.entrySet()) {
                val normUuid = normalizeUuid(rawUuid) ?: continue
                if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) continue
                val name = value.asString.trim()
                if (!isValidIgn(name)) continue
                out[normUuid] = name
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    /** Offline check helper: replaces the in-memory snapshot without touching disk or network. */
    @JvmStatic
    fun setUsersForChecks(users: Map<String, String>) {
        val clean = LinkedHashMap<String, String>(users.size)
        for ((k, v) in users) {
            val uuid = normalizeUuid(k) ?: continue
            val name = v.trim()
            if (!isValidIgn(name)) continue
            clean[uuid] = name
        }
        publishSnapshot(clean)
    }

    private fun syncAndMaybeRegister(force: Boolean) {
        if (syncing) return
        syncing = true
        try {
            ShitterListService.ensureGithubConfig(force)
            val apiUrl = ShitterListService.resolvedApiUrl("")
            if (apiUrl.isEmpty()) {
                lastStatus = "No backend URL configured"
                return
            }
            val store = loadStoreOnWorker()
            val etagSnapshot = if (force || store.users.isEmpty()) "" else store.etag
            val builder = HttpRequest.newBuilder(URI.create("$apiUrl/users"))
                .timeout(TIMEOUT)
                .header("User-Agent", "${GeilerAddons.MOD_ID}-ModUsers")
                .GET()
            if (etagSnapshot.isNotEmpty()) builder.header("If-None-Match", etagSnapshot)
            val reply = BoundedHttpBodyReader.send(http, builder.build(), MAX_BODY_BYTES, TIMEOUT)
            when (reply.statusCode()) {
                304 -> {
                    lastSyncMs = System.currentTimeMillis()
                    fetchedSuccessfully = true
                    lastStatus = "Up to date (${store.users.size} users)"
                }
                in 200..299 -> {
                    val body = String(reply.body(), StandardCharsets.UTF_8)
                    val parsed = parseRemoteUsers(body)
                    if (parsed == null) {
                        lastStatus = "Bad JSON from users endpoint"
                    } else {
                        val newEtag = reply.headers().firstValue("etag").orElse("")
                        lastSyncMs = System.currentTimeMillis()
                        fetchedSuccessfully = true
                        store.users = parsed
                        store.updatedAt = lastSyncMs
                        store.etag = newEtag
                        publishSnapshot(parsed)
                        persistStoreOnWorker(store)
                        lastStatus = "Synced ${parsed.size} users"
                    }
                }
                else -> lastStatus = "Sync HTTP ${reply.statusCode()}"
            }
            if (fetchedSuccessfully) {
                maybeRegisterCurrentUser(apiUrl)
            }
        } catch (error: Exception) {
            lastStatus = "Sync failed: ${error.javaClass.simpleName}"
        } finally {
            syncing = false
        }
    }

    private fun maybeRegisterCurrentUser(apiUrl: String) {
        val identity = localIdentity() ?: return
        val (normUuid, username, profileId, accessToken) = identity
        val store = loadStoreOnWorker()
        if (!needsRegistration(store.users, normUuid, username)) {
            lastRegisteredKey = "$normUuid:$username"
            return
        }
        val attemptKey = "$normUuid:$username"
        if (lastRegisteredKey == attemptKey) return

        val serverId = randomServerId()
        if (accessToken.isNotBlank()) {
            try {
                Minecraft.getInstance().services().sessionService().joinServer(profileId, accessToken, serverId)
            } catch (_: Exception) {
                // Offline/dev sessions or transient Mojang errors; let the Worker decide via its verifier.
            }
        }
        val payload = JsonObject().apply {
            addProperty("uuid", normUuid)
            addProperty("username", username)
            addProperty("serverId", serverId)
        }
        val request = HttpRequest.newBuilder(URI.create("$apiUrl/users/register"))
            .timeout(TIMEOUT)
            .header("User-Agent", "${GeilerAddons.MOD_ID}-ModUsers")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
            .build()
        val reply = BoundedHttpBodyReader.send(http, request, MAX_BODY_BYTES, TIMEOUT)
        if (reply.statusCode() in 200..299) {
            lastRegisteredKey = attemptKey
            store.users[normUuid] = username
            store.updatedAt = System.currentTimeMillis()
            store.etag = ""
            publishSnapshot(store.users)
            persistStoreOnWorker(store)
            lastStatus = "Registered $username (${store.users.size} users)"
        } else {
            lastStatus = "Register HTTP ${reply.statusCode()}"
        }
    }

    private fun loadStoreOnWorker(): StoreData {
        loaded?.let { return it }
        val path = storePath()
        if (path == null) {
            return StoreData().also { loaded = it }
        }
        val result = ClientJsonFile.readResult(path, StoreData::class.java)
        storeLoadFailed = result.exists && !result.valid()
        val store = result.value ?: StoreData()
        val cleaned = LinkedHashMap<String, String>(store.users.size)
        for ((k, v) in store.users) {
            val uuid = normalizeUuid(k) ?: continue
            val name = v.trim()
            if (isValidIgn(name)) cleaned[uuid] = name
        }
        store.users = cleaned
        loaded = store
        return store
    }

    private fun persistStoreOnWorker(store: StoreData) {
        if (storeLoadFailed) return
        val path = storePath() ?: return
        val copy = StoreData().apply {
            etag = store.etag
            updatedAt = store.updatedAt
            users = LinkedHashMap(store.users)
        }
        ClientThread.run {
            ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(copy))
        }
    }

    private fun publishSnapshot(users: Map<String, String>) {
        val mapCopy = java.util.Map.copyOf(users)
        val lower = HashSet<String>(mapCopy.size)
        for (name in mapCopy.values) lower.add(name.lowercase(Locale.ROOT))
        val rev = revisionCounter.incrementAndGet()
        snapshot = Snapshot(mapCopy, java.util.Set.copyOf(lower), rev)
    }

    private data class LocalIdentity(
        val normalizedUuid: String,
        val username: String,
        val profileId: UUID,
        val accessToken: String,
    )

    private fun localIdentity(): LocalIdentity? {
        val mc: Minecraft? = try {
            Minecraft.getInstance()
        } catch (_: Throwable) {
            null
        }
        val user: net.minecraft.client.User = mc?.user ?: return null
        val profileId: UUID = user.profileId
        val name: String = user.name.trim()
        val normUuid = normalizeUuid(profileId.toString()) ?: return null
        if (!isValidIgn(name)) return null
        return LocalIdentity(normUuid, name, profileId, user.accessToken)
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
