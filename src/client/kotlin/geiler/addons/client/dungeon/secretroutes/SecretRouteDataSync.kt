package geiler.addons.client.dungeon.secretroutes

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.dungeon.DungeonWaypointCatalog
import geiler.addons.client.net.BoundedHttpBodyReader
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Syncs Secret Routes (`fowroutes.json`, `3ppopkaroutes.json`, `secretlocations.json`) and
 * Known Mimic Chest waypoints (`dungeon-waypoints.json`) from the public GitHub repository into
 * `config/geileraddons/secretroutes/`.
 *
 * On launch, a single lightweight GET fetches `routes/version.json` and compares its small version
 * tags against the locally cached tags. Only changed or missing groups are downloaded, validated,
 * and atomically swapped onto disk.
 */
object SecretRouteDataSync {
    const val REPO_BASE_URL = "https://raw.githubusercontent.com/dasdadassadwt/geileraddons-26.2/main/routes"
    const val VERSION_FILE = "version.json"
    const val FOW_FILE = "fowroutes.json"
    const val THREE_PPOPKA_FILE = "3ppopkaroutes.json"
    const val SECRET_LOCATIONS_FILE = "secretlocations.json"
    const val WAYPOINTS_FILE = "dungeon-waypoints.json"

    const val MAX_VERSION_BYTES = 4 * 1024
    const val MAX_DATA_BYTES = 4 * 1024 * 1024
    private const val MAX_TAG_LENGTH = 64

    data class VersionManifest(val routesVersion: String, val waypointsVersion: String)

    data class SyncPlan(val updateRoutes: Boolean, val updateWaypoints: Boolean) {
        val anyUpdate: Boolean get() = updateRoutes || updateWaypoints
    }

    enum class SyncState {
        IDLE,
        SYNCING,
        UP_TO_DATE,
        UPDATED,
        FAILED,
    }

    data class SyncOutcome(
        val state: SyncState,
        val routesUpdated: Boolean,
        val waypointsUpdated: Boolean,
        val localVersion: VersionManifest?,
        val remoteVersion: VersionManifest?,
        val detail: String,
    )

    private val syncing = AtomicBoolean(false)

    @Volatile
    private var lastOutcome: SyncOutcome = SyncOutcome(
        state = SyncState.IDLE,
        routesUpdated = false,
        waypointsUpdated = false,
        localVersion = null,
        remoteVersion = null,
        detail = "not-started",
    )

    private val http: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    @JvmStatic
    fun dataDir(): Path =
        ModPaths.dir().resolve("secretroutes")

    @JvmStatic
    fun lastOutcome(): SyncOutcome = lastOutcome

    /** Loads any already-cached files from disk immediately, then runs a non-blocking GitHub version check. */
    @JvmStatic
    fun initializeAndSyncAsync(onComplete: ((SyncOutcome) -> Unit)? = null) {
        val dir = dataDir()
        SecretRouteCatalog.reloadFromDisk(dir)
        DungeonWaypointCatalog.reloadFromDisk(dir.resolve(WAYPOINTS_FILE))
        syncAsync(onComplete)
    }

    /** Starts an asynchronous version check and conditional download. Ignores overlapping calls. */
    @JvmStatic
    fun syncAsync(onComplete: ((SyncOutcome) -> Unit)? = null): Boolean {
        if (!syncing.compareAndSet(false, true)) return false
        val dir = dataDir()
        lastOutcome = lastOutcome.copy(state = SyncState.SYNCING, detail = "checking")
        val worker = Thread({
            val outcome = try {
                syncBlocking(dir, ::fetchFromGitHub) {
                    SecretRouteCatalog.reloadFromDisk(dir)
                    DungeonWaypointCatalog.reloadFromDisk(dir.resolve(WAYPOINTS_FILE))
                }
            } catch (error: Throwable) {
                GeilerAddons.LOGGER.warn("Secret Routes GitHub sync failed", error)
                SyncOutcome(
                    state = SyncState.FAILED,
                    routesUpdated = false,
                    waypointsUpdated = false,
                    localVersion = readLocalVersion(dir),
                    remoteVersion = null,
                    detail = error.message ?: error.javaClass.simpleName,
                )
            } finally {
                syncing.set(false)
            }
            lastOutcome = outcome
            onComplete?.invoke(outcome)
        }, "GeilerAddons route sync")
        worker.isDaemon = true
        worker.start()
        return true
    }

    @JvmStatic
    fun parseVersionManifest(json: String?): VersionManifest? {
        if (json.isNullOrBlank() || json.length > MAX_VERSION_BYTES) return null
        return try {
            val parsed = JsonParser.parseString(json)
            if (!parsed.isJsonObject) return null
            val obj = parsed.asJsonObject
            val routesVer = validTag(obj.get("routesVersion")?.takeIf { it.isJsonPrimitive }?.asString) ?: return null
            val waypointsVer = validTag(obj.get("waypointsVersion")?.takeIf { it.isJsonPrimitive }?.asString) ?: return null
            VersionManifest(routesVer, waypointsVer)
        } catch (_: RuntimeException) {
            null
        }
    }

    @JvmStatic
    fun readLocalVersion(baseDir: Path): VersionManifest? {
        val path = baseDir.resolve(VERSION_FILE)
        if (!Files.isRegularFile(path)) return null
        return try {
            val size = Files.size(path)
            if (size <= 0L || size > MAX_VERSION_BYTES) return null
            parseVersionManifest(Files.readString(path, StandardCharsets.UTF_8))
        } catch (_: IOException) {
            null
        }
    }

    @JvmStatic
    fun planSync(local: VersionManifest?, remote: VersionManifest, baseDir: Path): SyncPlan {
        val routesMissing = !Files.isRegularFile(baseDir.resolve(FOW_FILE)) ||
            !Files.isRegularFile(baseDir.resolve(THREE_PPOPKA_FILE)) ||
            !Files.isRegularFile(baseDir.resolve(SECRET_LOCATIONS_FILE))
        val waypointsMissing = !Files.isRegularFile(baseDir.resolve(WAYPOINTS_FILE))
        val updateRoutes = routesMissing || local == null || local.routesVersion != remote.routesVersion
        val updateWaypoints = waypointsMissing || local == null || local.waypointsVersion != remote.waypointsVersion
        return SyncPlan(updateRoutes, updateWaypoints)
    }

    /**
     * Pure dependency-injected sync pass used both at runtime (against GitHub raw URLs) and in offline checks.
     * Validates every downloaded JSON before swapping onto disk so a corrupt download never breaks cached data.
     */
    @JvmStatic
    fun syncBlocking(
        baseDir: Path,
        fetcher: (fileName: String, maxBytes: Int) -> ByteArray?,
        onReload: (() -> Unit)? = null,
    ): SyncOutcome {
        val local = readLocalVersion(baseDir)
        val remoteVersionBytes = fetcher(VERSION_FILE, MAX_VERSION_BYTES)
            ?: return SyncOutcome(
                state = SyncState.FAILED,
                routesUpdated = false,
                waypointsUpdated = false,
                localVersion = local,
                remoteVersion = null,
                detail = "version-fetch-failed",
            )
        val remote = parseVersionManifest(String(remoteVersionBytes, StandardCharsets.UTF_8))
            ?: return SyncOutcome(
                state = SyncState.FAILED,
                routesUpdated = false,
                waypointsUpdated = false,
                localVersion = local,
                remoteVersion = null,
                detail = "version-parse-failed",
            )

        val plan = planSync(local, remote, baseDir)
        if (!plan.anyUpdate) {
            return SyncOutcome(
                state = SyncState.UP_TO_DATE,
                routesUpdated = false,
                waypointsUpdated = false,
                localVersion = local,
                remoteVersion = remote,
                detail = "up-to-date",
            )
        }

        Files.createDirectories(baseDir)
        var routesUpdated = false
        var waypointsUpdated = false
        var nextRoutesVer = local?.routesVersion
        var nextWaypointsVer = local?.waypointsVersion
        val errors = ArrayList<String>(2)

        if (plan.updateRoutes) {
            val fowBytes = fetcher(FOW_FILE, MAX_DATA_BYTES)
            val ppopkaBytes = fetcher(THREE_PPOPKA_FILE, MAX_DATA_BYTES)
            val locationsBytes = fetcher(SECRET_LOCATIONS_FILE, MAX_DATA_BYTES)
            if (isValidRoutePackJson(fowBytes) && isValidRoutePackJson(ppopkaBytes) && isValidRoutePackJson(locationsBytes)) {
                writeAtomically(baseDir.resolve(FOW_FILE), fowBytes!!)
                writeAtomically(baseDir.resolve(THREE_PPOPKA_FILE), ppopkaBytes!!)
                writeAtomically(baseDir.resolve(SECRET_LOCATIONS_FILE), locationsBytes!!)
                nextRoutesVer = remote.routesVersion
                routesUpdated = true
            } else {
                errors.add("routes-invalid")
            }
        }

        if (plan.updateWaypoints) {
            val waypointsBytes = fetcher(WAYPOINTS_FILE, MAX_DATA_BYTES)
            if (isValidWaypointsJson(waypointsBytes)) {
                writeAtomically(baseDir.resolve(WAYPOINTS_FILE), waypointsBytes!!)
                nextWaypointsVer = remote.waypointsVersion
                waypointsUpdated = true
            } else {
                errors.add("waypoints-invalid")
            }
        }

        var persistedVersion = local
        if (routesUpdated || waypointsUpdated) {
            val updated = VersionManifest(
                routesVersion = nextRoutesVer ?: "",
                waypointsVersion = nextWaypointsVer ?: "",
            )
            if (updated.routesVersion.isNotEmpty() && updated.waypointsVersion.isNotEmpty()) {
                writeAtomically(baseDir.resolve(VERSION_FILE), encodeVersionManifest(updated))
                persistedVersion = updated
            } else if (nextRoutesVer != null || nextWaypointsVer != null) {
                // Partial initial bootstrap: store the succeeded tag while leaving the failed one blank
                // so the next launch retries only the failed group.
                val partial = VersionManifest(
                    routesVersion = nextRoutesVer ?: "pending",
                    waypointsVersion = nextWaypointsVer ?: "pending",
                )
                writeAtomically(baseDir.resolve(VERSION_FILE), encodeVersionManifest(partial))
                persistedVersion = partial
            }
            onReload?.invoke()
        }

        val state = when {
            errors.isEmpty() -> SyncState.UPDATED
            routesUpdated || waypointsUpdated -> SyncState.UPDATED
            else -> SyncState.FAILED
        }
        val detail = when {
            errors.isNotEmpty() -> errors.joinToString(",")
            routesUpdated && waypointsUpdated -> "updated-routes+waypoints"
            routesUpdated -> "updated-routes"
            waypointsUpdated -> "updated-waypoints"
            else -> "up-to-date"
        }
        return SyncOutcome(state, routesUpdated, waypointsUpdated, persistedVersion, remote, detail)
    }

    private fun fetchFromGitHub(fileName: String, maxBytes: Int): ByteArray? {
        val request = HttpRequest.newBuilder(URI.create("$REPO_BASE_URL/$fileName"))
            .timeout(Duration.ofSeconds(12))
            .header("User-Agent", GeilerAddons.MOD_ID)
            .header("Accept", "application/json")
            .GET()
            .build()
        return try {
            val response = BoundedHttpBodyReader.send(http, request, maxBytes, Duration.ofSeconds(15))
            if (response.statusCode() == 200) response.body() else {
                GeilerAddons.LOGGER.warn("Secret Routes sync HTTP {} for {}", response.statusCode(), fileName)
                null
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Secret Routes sync could not fetch {}: {}", fileName, error.message)
            null
        }
    }

    private fun isValidRoutePackJson(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_DATA_BYTES) return false
        return try {
            val parsed = JsonParser.parseString(String(bytes, StandardCharsets.UTF_8))
            parsed.isJsonObject && !parsed.asJsonObject.entrySet().isEmpty()
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun isValidWaypointsJson(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.isEmpty() || bytes.size > ClientJsonFile.MAX_PACKAGE_BYTES) return false
        return DungeonWaypointCatalog.parse(String(bytes, StandardCharsets.UTF_8)).available()
    }

    private fun validTag(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_TAG_LENGTH) return null
        return if (trimmed.all { it.code in 0x20..0x7E }) trimmed else null
    }

    private fun encodeVersionManifest(manifest: VersionManifest): ByteArray {
        val obj = JsonObject()
        obj.addProperty("routesVersion", manifest.routesVersion)
        obj.addProperty("waypointsVersion", manifest.waypointsVersion)
        return (ClientJsonFile.GSON.toJson(obj) + "\n").toByteArray(StandardCharsets.UTF_8)
    }

    private fun writeAtomically(target: Path, bytes: ByteArray) = AtomicFiles.writeBytes(target, bytes)
}
