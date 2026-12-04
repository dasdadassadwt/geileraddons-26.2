package geiler.addons.client.profit

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.HttpFetch
import geiler.addons.client.utility.ModPaths
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Which items belong to an activity: SkyHanni-REPO's `constants` lists (MIT), downloaded once per launch and cached.
 * A GET of a public file with nothing about the player in it.
 */
object DropLists {
    private const val BASE = "https://raw.githubusercontent.com/SkyHanniStudios/SkyHanni-REPO/main/constants/"
    private const val RETRY_MS = 300_000L

    private val loaded = ConcurrentHashMap<String, JsonObject>()
    private val fresh = ConcurrentHashMap.newKeySet<String>()
    private val nextTry = ConcurrentHashMap<String, Long>()
    private val executor by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "geileraddons-drop-lists").apply { isDaemon = true } }
    }

    /** The list [name], or null until it has loaded; asking starts the load. */
    fun get(name: String): JsonObject? {
        val now = System.currentTimeMillis()
        if (name !in fresh && now >= (nextTry[name] ?: 0L)) {
            nextTry[name] = now + RETRY_MS
            executor.execute { fetch(name) }
        }
        return loaded[name]
    }

    private fun fetch(name: String) {
        val cache = ModPaths.fileOrNull("drops-${name.replace('/', '-')}.json")
        try {
            if (cache != null && !loaded.containsKey(name) && Files.isRegularFile(cache)) {
                parse(Files.readString(cache, StandardCharsets.UTF_8))?.let { loaded.putIfAbsent(name, it) }
            }
            val body = HttpFetch.getString("$BASE$name.json", Duration.ofSeconds(20), ClientJsonFile.MAX_FILE_BYTES.toInt()) ?: return
            val json = parse(body) ?: return
            loaded[name] = json
            fresh.add(name)
            if (cache != null) ClientJsonFile.writeAsync(cache, body)
        } catch (_: Exception) {
            // The cached copy, if any, stays; the next ask after RETRY_MS tries again.
        }
    }

    private fun parse(text: String): JsonObject? =
        runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject

    private val NONE: Set<String> = emptySet()
    private val sets = ConcurrentHashMap<String, Pair<JsonObject, Set<String>>>()

    /** Every string found under [path] (`slayers/RevenantHorror`) of list [name]; object keys count under `items`. */
    fun ids(name: String, path: String = ""): Set<String> {
        val json = get(name) ?: return NONE
        val key = "$name#$path"
        sets[key]?.let { if (it.first === json) return it.second }
        var at: JsonElement? = json
        for (part in path.split('/')) if (part.isNotEmpty()) at = (at as? JsonObject)?.get(part)
        val out = HashSet<String>()
        collect(at, out, path == "items")
        sets[key] = json to out
        return out
    }

    private fun collect(element: JsonElement?, out: HashSet<String>, keys: Boolean) {
        when {
            element == null -> Unit
            element.isJsonArray -> element.asJsonArray.forEach { collect(it, out, false) }
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (k, v) -> if (keys) out.add(k) else collect(v, out, false) }
            element.isJsonPrimitive -> out.add(element.asString)
        }
    }
}
