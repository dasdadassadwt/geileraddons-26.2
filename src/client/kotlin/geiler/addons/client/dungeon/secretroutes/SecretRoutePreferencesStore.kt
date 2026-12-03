package geiler.addons.client.dungeon.secretroutes

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Local persistence for per-room Secret Routes toggles/pack overrides and saved color profiles.
 * Room overrides live in `config/geileraddons/secretroutes/room-overrides.json` (profile-transferable).
 * Color profiles live in `config/geileraddons/secretroutes/profiles/<name>.json`.
 */
class SecretRoutePreferencesSession(
    private val overridesPath: Path,
    private val profilesDir: Path,
) {
    private val disabledRooms = LinkedHashSet<String>()
    private val packOverrides = LinkedHashMap<String, SecretRouteCatalog.RoomPackOverride>()
    private var initialized = false
    private var loadFailed = false

    @Synchronized
    fun initialize() {
        if (initialized) return
        initialized = true
        loadOverridesFromDisk()
    }

    @Synchronized
    fun reloadFromDisk(): Boolean {
        initialized = true
        return loadOverridesFromDisk()
    }

    private fun loadOverridesFromDisk(): Boolean {
        disabledRooms.clear()
        packOverrides.clear()
        if (!Files.isRegularFile(overridesPath)) {
            loadFailed = false
            ClientJsonFile.clearLoadFailed(overridesPath)
            return true
        }
        val ok = try {
            if (Files.size(overridesPath) > ClientJsonFile.MAX_FILE_BYTES) false
            else {
                val parsed = JsonParser.parseString(Files.readString(overridesPath, StandardCharsets.UTF_8))
                if (!parsed.isJsonObject) false
                else {
                    val root = parsed.asJsonObject
                    root.getAsJsonArray("disabledRooms")?.forEach { elem ->
                        if (elem.isJsonPrimitive) {
                            val key = canonicalRoom(elem.asString)
                            if (key.isNotEmpty()) disabledRooms.add(key)
                        }
                    }
                    root.getAsJsonObject("roomPacks")?.entrySet()?.forEach { (room, elem) ->
                        if (elem.isJsonPrimitive) {
                            val key = canonicalRoom(room)
                            val parsedPack = SecretRouteCatalog.RoomPackOverride.parse(elem.asString)
                            if (key.isNotEmpty() && parsedPack != SecretRouteCatalog.RoomPackOverride.DEFAULT) {
                                packOverrides[key] = parsedPack
                            }
                        }
                    }
                    true
                }
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not load Secret Routes room overrides", error)
            false
        }
        loadFailed = !ok
        if (ok) ClientJsonFile.clearLoadFailed(overridesPath) else ClientJsonFile.markLoadFailed(overridesPath)
        return ok
    }

    @Synchronized
    fun isRoomEnabled(roomName: String?): Boolean {
        if (roomName.isNullOrBlank()) return true
        initialize()
        return !disabledRooms.contains(canonicalRoom(roomName))
    }

    @Synchronized
    fun setRoomEnabled(roomName: String?, enabled: Boolean): Boolean {
        if (roomName.isNullOrBlank()) return false
        initialize()
        val key = canonicalRoom(roomName)
        val changed = if (enabled) disabledRooms.remove(key) else disabledRooms.add(key)
        if (changed) saveOverridesAsync()
        return enabled
    }

    @Synchronized
    fun toggleRoom(roomName: String?): Boolean {
        val next = !isRoomEnabled(roomName)
        return setRoomEnabled(roomName, next)
    }

    @Synchronized
    fun packOverride(roomName: String?): SecretRouteCatalog.RoomPackOverride {
        if (roomName.isNullOrBlank()) return SecretRouteCatalog.RoomPackOverride.DEFAULT
        initialize()
        return packOverrides[canonicalRoom(roomName)] ?: SecretRouteCatalog.RoomPackOverride.DEFAULT
    }

    @Synchronized
    fun setPackOverride(roomName: String?, override: SecretRouteCatalog.RoomPackOverride) {
        if (roomName.isNullOrBlank()) return
        initialize()
        val key = canonicalRoom(roomName)
        if (override == SecretRouteCatalog.RoomPackOverride.DEFAULT) packOverrides.remove(key)
        else packOverrides[key] = override
        saveOverridesAsync()
    }

    @Synchronized
    fun cyclePackOverride(roomName: String?): SecretRouteCatalog.RoomPackOverride {
        val next = packOverride(roomName).next()
        setPackOverride(roomName, next)
        return next
    }

    @Synchronized
    fun disabledRooms(): Set<String> {
        initialize()
        return LinkedHashSet(disabledRooms)
    }

    private fun saveOverridesAsync() {
        if (loadFailed) return
        val root = JsonObject()
        root.addProperty("version", 1)
        val disabled = JsonArray()
        for (room in disabledRooms.sorted()) disabled.add(room)
        root.add("disabledRooms", disabled)
        val packs = JsonObject()
        for ((room, pack) in packOverrides.toSortedMap()) packs.addProperty(room, pack.id)
        root.add("roomPacks", packs)
        ClientJsonFile.writeAsync(overridesPath, ClientJsonFile.GSON.toJson(root))
    }

    fun safeProfileFile(profileName: String?): Path? {
        val trimmed = profileName?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 64) return null
        val fileName = if (trimmed.endsWith(".json", ignoreCase = true)) trimmed else "$trimmed.json"
        if (!SAFE_PROFILE_NAME.matches(fileName) || fileName.contains("..")) return null
        val root = profilesDir.toAbsolutePath().normalize()
        val resolved = root.resolve(fileName).normalize()
        return if (resolved.parent == root) resolved else null
    }

    fun listColorProfiles(): List<String> {
        if (!Files.isDirectory(profilesDir)) return emptyList()
        return try {
            Files.list(profilesDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json", ignoreCase = true) }
                    .map { it.fileName.toString().removeSuffix(".json") }
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveColorProfile(profileName: String?, values: Map<String, Any>): Boolean {
        val path = safeProfileFile(profileName) ?: return false
        val root = JsonObject()
        root.addProperty("version", 1)
        val colors = JsonObject()
        val numbers = JsonObject()
        val toggles = JsonObject()
        val choices = JsonObject()
        for ((key, value) in values) {
            when (value) {
                is IntArray -> {
                    val arr = JsonArray()
                    for (channel in value) arr.add(channel)
                    colors.add(key, arr)
                }
                is Number -> numbers.addProperty(key, value.toFloat())
                is Boolean -> toggles.addProperty(key, value)
                is String -> choices.addProperty(key, value)
            }
        }
        root.add("colors", colors)
        root.add("numbers", numbers)
        root.add("toggles", toggles)
        root.add("choices", choices)
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(root))
        return true
    }

    data class ColorProfileData(
        val colors: Map<String, IntArray>,
        val numbers: Map<String, Float>,
        val toggles: Map<String, Boolean>,
        val choices: Map<String, String>,
    )

    fun loadColorProfile(profileName: String?): ColorProfileData? {
        val path = safeProfileFile(profileName) ?: return null
        if (!Files.isRegularFile(path)) return null
        return try {
            if (Files.size(path) > ClientJsonFile.MAX_FILE_BYTES) return null
            val parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
            if (!parsed.isJsonObject) return null
            val root = parsed.asJsonObject
            val colors = LinkedHashMap<String, IntArray>()
            root.getAsJsonObject("colors")?.entrySet()?.forEach { (k, elem) ->
                val arr = elem.takeIf { it.isJsonArray }?.asJsonArray ?: return@forEach
                if (arr.size() >= 3) {
                    val r = arr[0].asInt.coerceIn(0, 255)
                    val g = arr[1].asInt.coerceIn(0, 255)
                    val b = arr[2].asInt.coerceIn(0, 255)
                    val a = if (arr.size() >= 4) arr[3].asInt.coerceIn(0, 255) else 255
                    colors[k] = intArrayOf(r, g, b, a)
                }
            }
            val numbers = LinkedHashMap<String, Float>()
            root.getAsJsonObject("numbers")?.entrySet()?.forEach { (k, elem) ->
                if (elem.isJsonPrimitive) numbers[k] = elem.asFloat
            }
            val toggles = LinkedHashMap<String, Boolean>()
            root.getAsJsonObject("toggles")?.entrySet()?.forEach { (k, elem) ->
                if (elem.isJsonPrimitive) toggles[k] = elem.asBoolean
            }
            val choices = LinkedHashMap<String, String>()
            root.getAsJsonObject("choices")?.entrySet()?.forEach { (k, elem) ->
                if (elem.isJsonPrimitive) choices[k] = elem.asString
            }
            ColorProfileData(colors, numbers, toggles, choices)
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not load Secret Routes color profile {}", profileName, error)
            null
        }
    }

    companion object {
        private val SAFE_PROFILE_NAME = Regex("^[A-Za-z0-9._-]+$")

        fun canonicalRoom(roomName: String): String =
            (SecretRouteCatalog.srmRoomName(roomName) ?: roomName).trim().lowercase(Locale.ROOT)
    }
}

object SecretRoutePreferencesStore {
    private val baseDir: Path = ModPaths.dir().resolve("secretroutes")
    private val session = SecretRoutePreferencesSession(
        baseDir.resolve("room-overrides.json"),
        baseDir.resolve("profiles"),
    )

    @JvmStatic
    fun initialize() = session.initialize()

    @JvmStatic
    fun reloadFromDisk(): Boolean = session.reloadFromDisk()

    @JvmStatic
    fun isRoomEnabled(roomName: String?): Boolean = session.isRoomEnabled(roomName)

    @JvmStatic
    fun setRoomEnabled(roomName: String?, enabled: Boolean): Boolean = session.setRoomEnabled(roomName, enabled)

    @JvmStatic
    fun toggleRoom(roomName: String?): Boolean = session.toggleRoom(roomName)

    @JvmStatic
    fun packOverride(roomName: String?): SecretRouteCatalog.RoomPackOverride = session.packOverride(roomName)

    @JvmStatic
    fun setPackOverride(roomName: String?, override: SecretRouteCatalog.RoomPackOverride) =
        session.setPackOverride(roomName, override)

    @JvmStatic
    fun cyclePackOverride(roomName: String?): SecretRouteCatalog.RoomPackOverride =
        session.cyclePackOverride(roomName)

    @JvmStatic
    fun listColorProfiles(): List<String> = session.listColorProfiles()

    @JvmStatic
    fun saveColorProfile(profileName: String?, values: Map<String, Any>): Boolean =
        session.saveColorProfile(profileName, values)

    @JvmStatic
    fun loadColorProfile(profileName: String?): SecretRoutePreferencesSession.ColorProfileData? =
        session.loadColorProfile(profileName)
}
