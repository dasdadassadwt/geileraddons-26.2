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
 * Local persistence for per-room Secret Routes toggles and pack overrides.
 * Room overrides live in `config/geileraddons/secretroutes/room-overrides.json` (profile-transferable).
 */
class SecretRoutePreferencesSession(
    private val overridesPath: Path,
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

    companion object {
        fun canonicalRoom(roomName: String): String =
            (SecretRouteCatalog.srmRoomName(roomName) ?: roomName).trim().lowercase(Locale.ROOT)
    }
}

object SecretRoutePreferencesStore {
    private val baseDir: Path = ModPaths.dir().resolve("secretroutes")
    private val session = SecretRoutePreferencesSession(baseDir.resolve("room-overrides.json"))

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
}
