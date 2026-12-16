package geiler.addons.client.party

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
import java.time.Duration
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Local storage for the Shitter List. Your own reports live in [ShitterListRules.StoreData.local]; everyone's reports
 * come from the sync list once per session into `shared` (`sync/SyncService`). Nothing here talks to the sync server:
 * a new or removed report is uploaded when the game closes.
 *
 * The one request left is the user-started name-to-UUID lookup of `/ga shitter add`, sent to Mojang, not to the
 * sync server, and only when the name is not already known from the lists or the online players.
 */
object ShitterListService {
    private const val STORE_FILE = "shitter-list.json"
    private const val MOJANG_LOOKUP = "https://api.minecraftservices.com/minecraft/profile/lookup/name/"
    private val TIMEOUT: Duration = Duration.ofSeconds(10)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() }
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geileraddons-shitter-list").also { it.isDaemon = true }
    }

    private var loaded: ShitterListRules.StoreData? = null
    var storeLoadFailed = false
        private set

    /** Short text for `/ga shitter list` and the diagnostics; set by the sync service. */
    @Volatile var lastStatus = "Not synced yet"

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

    /** Replaces everyone's reports with the list read at game start. Client thread only. */
    fun setShared(records: LinkedHashMap<String, ShitterListRules.PlayerRecord>) {
        val store = data()
        store.shared = records
        store.sharedUpdatedAt = System.currentTimeMillis()
        persist()
    }

    class SubmitResult(
        val targetName: String,
        val targetUuid: String?,
        val overwritten: Boolean,
        val detail: String,
    )

    /**
     * Saves your report locally right away (overwriting your previous report for that target), then resolves the target's
     * UUID so the report can be uploaded at game close. Reports without a UUID stay local.
     */
    fun addEntry(targetName: String, reason: String, onDone: (SubmitResult) -> Unit) {
        val user = Minecraft.getInstance().user
        val reporterName = user.name
        val reporterUuid = user.profileId.toString()
        val cleanTarget = targetName.trim()
        val cleanReason = ShitterListRules.sanitizeReason(reason)
        val now = System.currentTimeMillis()

        val overwritten = ShitterListRules.upsert(data().local, null, cleanTarget, reporterUuid, reporterName, cleanReason, now)
        persist()
        val known = knownUuid(cleanTarget)

        worker.execute {
            val resolved = if (known != null) known to cleanTarget else lookupMojangProfile(cleanTarget)
            val canonicalName = resolved?.second ?: cleanTarget
            val targetUuid = resolved?.first
            ClientThread.run {
                if (targetUuid != null) {
                    ShitterListRules.upsert(data().local, targetUuid, canonicalName, reporterUuid, reporterName, cleanReason, now)
                    persist()
                }
                val detail = if (targetUuid != null) "uploads when the game closes" else "saved locally; could not resolve the UUID to upload it"
                onDone(SubmitResult(canonicalName, targetUuid, overwritten, detail))
            }
        }
    }

    /** Removes your own report for [targetName] locally; the shared copy is removed at the next game close. */
    fun removeOwnEntry(targetName: String, onDone: (Boolean, String) -> Unit) {
        val user = Minecraft.getInstance().user
        val cleanTarget = targetName.trim()
        val store = data()
        val removedLocal = ShitterListRules.removeReporterEntry(store.local, null, cleanTarget, user.profileId.toString(), user.name)
        val removedShared = ShitterListRules.removeReporterEntry(store.shared, null, cleanTarget, user.profileId.toString(), user.name)
        if (removedLocal || removedShared) persist()
        val ok = removedLocal || removedShared
        onDone(ok, if (ok) "Removed your entry for $cleanTarget. The shared list updates when the game closes." else "You had no entry for $cleanTarget.")
    }

    /** A UUID already known from the shared list, your own reports or the online players, or null. */
    private fun knownUuid(name: String): String? {
        val store = data()
        for (source in listOf(store.local, store.shared)) {
            for (record in source.values) {
                if (record.targetName.equals(name, ignoreCase = true)) ShitterListRules.normalizeUuid(record.targetUuid)?.let { return it }
            }
        }
        val online = Minecraft.getInstance().player?.connection?.getListedOnlinePlayers() ?: return null
        for (info in online) {
            if (info.profile.name.equals(name, ignoreCase = true)) return ShitterListRules.normalizeUuid(info.profile.id.toString())
        }
        return null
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

    private fun storePath(): Path? = ModPaths.fileOrNull(STORE_FILE)
}
