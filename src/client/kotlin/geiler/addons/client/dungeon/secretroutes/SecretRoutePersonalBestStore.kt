package geiler.addons.client.dungeon.secretroutes

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.BitSet
import java.util.Locale

/** One room visit's timing attempt for Secret Routes PBs and per-secret splits. */
class SecretRouteAttempt(private val clockNanos: () -> Long = System::nanoTime) {
    private val enteredAtNanos: Long = clockNanos()
    private val required = BitSet()
    private val collected = BitSet()
    private val splits = ArrayList<Long>()
    private var invalid = false
    private var finished = false

    fun bindRoute(steps: List<SecretRouteCatalog.SecretStep>?) {
        if (!collected.isEmpty || finished) invalidate()
        required.clear()
        if (steps == null) return
        for (i in steps.indices) {
            if (steps[i].isCollectible) required.set(i)
        }
    }

    /** Marks step [index] complete; returns total room duration (ms) when every collectible step is done. */
    fun completeStep(index: Int): Long? {
        if (!isValid() || index < 0 || !required.get(index) || collected.get(index)) return null
        collected.set(index)
        val elapsed = elapsedMillis()
        splits.add(elapsed)
        if (collected != required) return null
        finished = true
        return elapsed
    }

    /** Undoes a single optimistic step completion when Hypixel reports that the chest was locked. */
    fun uncompleteStep(index: Int) {
        if (index < 0 || !collected.get(index)) return
        if (finished) {
            invalid = true
            return
        }
        collected.clear(index)
        if (splits.isNotEmpty()) splits.removeAt(splits.size - 1)
    }

    fun elapsedMillis(): Long = ((clockNanos() - enteredAtNanos) / 1_000_000L).coerceAtLeast(0L)

    fun splitsMillis(): List<Long> = splits.toList()

    fun invalidate() {
        invalid = true
    }

    fun isValid(): Boolean = !invalid && !finished
}

/** Local-only personal best store for dungeon secret routes, persisted atomically via [ClientJsonFile]. */
class SecretRoutePersonalBestSession(private val path: Path) {
    private var times = LinkedHashMap<String, Long>()
    private var initialized = false
    private var loadFailed = false

    @Synchronized
    fun initialize() {
        if (initialized) return
        initialized = true
        loadFailed = false
        if (!Files.isRegularFile(path)) return
        try {
            if (Files.size(path) > ClientJsonFile.MAX_FILE_BYTES) {
                loadFailed = true
                ClientJsonFile.markLoadFailed(path)
                return
            }
            val parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
            if (!parsed.isJsonObject) {
                loadFailed = true
                ClientJsonFile.markLoadFailed(path)
                return
            }
            val root = parsed.asJsonObject
            if (root.get("timing")?.takeIf { it.isJsonPrimitive }?.asString != TIMING_MODE) return
            val rooms = root.getAsJsonObject("rooms") ?: return
            for ((roomKey, elem) in rooms.entrySet()) {
                val value = try {
                    elem.asLong
                } catch (_: RuntimeException) {
                    continue
                }
                if (value >= 0L) {
                    val normalized = canonicalKey(roomKey)
                    val prev = times[normalized]
                    if (prev == null || value < prev) times[normalized] = value
                }
            }
            ClientJsonFile.clearLoadFailed(path)
        } catch (error: Exception) {
            loadFailed = true
            ClientJsonFile.markLoadFailed(path)
            GeilerAddons.LOGGER.warn("Could not load Secret Routes personal bests; leaving file untouched", error)
        }
    }

    @Synchronized
    fun get(roomName: String?): Long {
        if (roomName.isNullOrBlank()) return -1L
        initialize()
        return times[canonicalKey(roomName)] ?: -1L
    }

    @Synchronized
    fun record(roomName: String?, millis: Long): Boolean {
        if (roomName.isNullOrBlank() || millis < 0L) return false
        initialize()
        val key = canonicalKey(roomName)
        val previous = times[key]
        if (previous != null && previous <= millis) return false
        times[key] = millis
        saveAsync()
        return true
    }

    @Synchronized
    fun remove(roomName: String?): Boolean {
        if (roomName.isNullOrBlank()) return false
        initialize()
        val removed = times.remove(canonicalKey(roomName)) != null
        if (removed) saveAsync()
        return removed
    }

    @Synchronized
    fun all(): Map<String, Long> {
        initialize()
        return LinkedHashMap(times)
    }

    private fun saveAsync() {
        if (loadFailed) return
        val root = JsonObject()
        root.addProperty("timing", TIMING_MODE)
        val rooms = JsonObject()
        for ((k, v) in times) rooms.addProperty(k, v)
        root.add("rooms", rooms)
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(root))
    }

    companion object {
        const val TIMING_MODE = "room_entry"

        @JvmStatic
        fun canonicalKey(roomName: String): String =
            roomName.substringBefore(':').trim().lowercase(Locale.ROOT)

        @JvmStatic
        fun formatDuration(millis: Long): String {
            if (millis <= 0L) return "0.000s"
            var remaining = millis
            val minutes = remaining / 60_000L
            remaining %= 60_000L
            val seconds = remaining / 1_000L
            val ms = remaining % 1_000L
            val sb = StringBuilder()
            if (minutes > 0L) sb.append(minutes).append("m ")
            sb.append(seconds).append('.').append(String.format(Locale.ROOT, "%03d", ms)).append('s')
            return sb.toString()
        }
    }
}

object SecretRoutePersonalBestStore {
    private val path: Path = ModPaths.dir().resolve("secret-routes-personal-bests.json")
    private val session = SecretRoutePersonalBestSession(path)

    @JvmStatic
    fun initialize() = session.initialize()

    @JvmStatic
    fun get(roomName: String?): Long = session.get(roomName)

    @JvmStatic
    fun record(roomName: String?, millis: Long): Boolean = session.record(roomName, millis)

    @JvmStatic
    fun remove(roomName: String?): Boolean = session.remove(roomName)

    @JvmStatic
    fun all(): Map<String, Long> = session.all()

    @JvmStatic
    fun formatDuration(millis: Long): String = SecretRoutePersonalBestSession.formatDuration(millis)
}
