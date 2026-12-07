package geiler.addons.client.dungeon.secretroutes

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.utility.ClientJsonFile
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Config-folder-backed and custom local route catalog for Secret Routes.
 * Loads FlameOfWar, 3ppopka, and secretlocations from `config/geileraddons/secretroutes/`
 * (kept in sync with GitHub by [SecretRouteDataSync]), plus the bundled 140-room Odin-to-SRM name bridge.
 */
object SecretRouteCatalog {
    const val F7_BOSS_ROOM = "f7boss"
    private const val ROOM_NAME_MAP_RESOURCE = "/data/geileraddons/secretroutes/room-name-map.json"
    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")

    enum class RoutePack(val id: String, val label: String) {
        FOW("FOW", "FlameOfWar"),
        THREE_PPOPKA("3PPOPKA", "3ppopka"),
        CUSTOM("CUSTOM", "Custom");

        companion object {
            @JvmStatic
            fun parse(raw: String?): RoutePack = when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "3PPOPKA", "THREE_PPOPKA" -> THREE_PPOPKA
                "CUSTOM" -> CUSTOM
                else -> FOW
            }
        }
    }

    enum class RoomPackOverride(val id: String, val label: String) {
        DEFAULT("DEFAULT", "Default"),
        FOW("FOW", "FlameOfWar"),
        THREE_PPOPKA("3PPOPKA", "3ppopka"),
        CUSTOM("CUSTOM", "Custom");

        fun resolve(global: RoutePack): RoutePack = when (this) {
            DEFAULT -> global
            FOW -> RoutePack.FOW
            THREE_PPOPKA -> RoutePack.THREE_PPOPKA
            CUSTOM -> RoutePack.CUSTOM
        }

        fun next(): RoomPackOverride = entries[(ordinal + 1) % entries.size]

        companion object {
            @JvmStatic
            fun parse(raw: String?): RoomPackOverride = when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "FOW", "FLAMEOFWAR" -> FOW
                "3PPOPKA", "THREE_PPOPKA" -> THREE_PPOPKA
                "CUSTOM" -> CUSTOM
                else -> DEFAULT
            }
        }
    }

    enum class BossRouteMode(val id: String, val label: String, val routeKey: String) {
        ADG("ADG", "ADG", "f7boss"),
        CLASSIC("CLASSIC", "Classic", "f7boss:1");

        companion object {
            @JvmStatic
            fun parse(raw: String?): BossRouteMode = when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "CLASSIC" -> CLASSIC
                else -> ADG
            }
        }
    }

    enum class SecretType(val jsonName: String) {
        INTERACT("interact"),
        ITEM("item"),
        BAT("bat"),
        EXITROUTE("exitroute");

        companion object {
            @JvmStatic
            fun parse(raw: String?): SecretType? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "interact" -> INTERACT
                "item" -> ITEM
                "bat" -> BAT
                "exit", "exitroute" -> EXITROUTE
                else -> null
            }
        }
    }

    data class Vec3i(val x: Int, val y: Int, val z: Int)

    data class PearlWaypoint(val x: Double, val y: Double, val z: Double, val pitch: Double, val yaw: Double)

    data class SecretStep(
        val locations: List<Vec3i>,
        val etherwarps: List<Vec3i>,
        val mines: List<Vec3i>,
        val interacts: List<Vec3i>,
        val tnts: List<Vec3i>,
        val bonzoStaffs: List<Vec3i>,
        val pearls: List<PearlWaypoint>,
        val secretType: SecretType?,
        val secretLocation: Vec3i?,
    ) {
        val isCollectible: Boolean
            get() = secretType == SecretType.INTERACT || secretType == SecretType.ITEM || secretType == SecretType.BAT
    }

    data class RouteVariant(
        val jsonKey: String,
        val variantNumber: Int,
        val steps: List<SecretStep>,
        val startPosition: Vec3i,
    )

    data class Selection(val index: Int, val distanceSquared: Double)

    data class RoomSecretEntry(val secretName: String, val category: String, val pos: Vec3i)

    private data class CachedCustomFile(val modifiedNanos: Long, val size: Long, val data: JsonObject)

    private val customCache = ConcurrentHashMap<Path, CachedCustomFile>()

    @Volatile
    private var fowData: JsonObject = JsonObject()

    @Volatile
    private var threePpopkaData: JsonObject = JsonObject()

    @Volatile
    private var secretLocationsByRoom: Map<String, List<RoomSecretEntry>> = emptyMap()

    @Volatile
    private var diskInitialized = false

    private val odinToSrmMap: Map<String, String> by lazy { loadBundledRoomNameMap() }
    private val odinToSrmLower: Map<String, String> by lazy {
        odinToSrmMap.entries.associate { (k, v) -> k.lowercase(Locale.ROOT) to v }
    }
    private val srmKnownLower: Map<String, String> by lazy {
        odinToSrmMap.values.associateBy { it.lowercase(Locale.ROOT) }
    }

    @JvmStatic
    fun dataDir(): Path = SecretRouteDataSync.dataDir()

    @JvmStatic
    fun customRoutesDir(): Path = dataDir().resolve("routes")

    /** Reloads `fowroutes.json`, `3ppopkaroutes.json`, and `secretlocations.json` from [baseDir]. */
    @JvmStatic
    @JvmOverloads
    fun reloadFromDisk(baseDir: Path = dataDir()) {
        fowData = loadJsonFile(baseDir.resolve(SecretRouteDataSync.FOW_FILE))
        threePpopkaData = loadJsonFile(baseDir.resolve(SecretRouteDataSync.THREE_PPOPKA_FILE))
        secretLocationsByRoom = parseSecretLocations(loadJsonFile(baseDir.resolve(SecretRouteDataSync.SECRET_LOCATIONS_FILE)))
        diskInitialized = true
    }

    private fun ensureLoaded() {
        if (diskInitialized) return
        try {
            reloadFromDisk(dataDir())
        } catch (_: RuntimeException) {
            diskInitialized = true
        }
    }

    @JvmStatic
    fun bundledRoomNameMap(): Map<String, String> = odinToSrmMap

    /** Maps a local Odin catalog room name (or an already-SRM name) to its canonical SRM route key. */
    @JvmStatic
    fun srmRoomName(roomName: String?): String? {
        if (roomName.isNullOrBlank()) return null
        val trimmed = roomName.trim()
        if (trimmed.equals(F7_BOSS_ROOM, ignoreCase = true)) return F7_BOSS_ROOM
        val lower = trimmed.lowercase(Locale.ROOT)
        return odinToSrmLower[lower] ?: srmKnownLower[lower] ?: trimmed
    }

    @JvmStatic
    fun isLoaded(): Boolean {
        ensureLoaded()
        return fowData.size() > 0 || threePpopkaData.size() > 0
    }

    @JvmStatic
    fun safeRouteFile(fileName: String?, baseDir: Path = customRoutesDir()): Path? {
        val trimmed = fileName?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 96) return null
        val normalized = if (trimmed.endsWith(".json", ignoreCase = true)) trimmed else "$trimmed.json"
        if (!SAFE_NAME.matches(normalized) || normalized.contains("..")) return null
        val root = baseDir.toAbsolutePath().normalize()
        val resolved = root.resolve(normalized).normalize()
        return if (resolved.parent == root) resolved else null
    }

    @JvmStatic
    fun listCustomRouteFiles(baseDir: Path = customRoutesDir()): List<String> {
        if (!Files.isDirectory(baseDir)) return emptyList()
        return try {
            Files.list(baseDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json", ignoreCase = true) }
                    .map { it.fileName.toString() }
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @JvmStatic
    fun loadCustomJson(fileName: String?, baseDir: Path = customRoutesDir()): JsonObject? {
        val path = safeRouteFile(fileName, baseDir) ?: return null
        if (!Files.isRegularFile(path)) return null
        return try {
            val size = Files.size(path)
            if (size <= 0L || size > ClientJsonFile.MAX_FILE_BYTES) return null
            val mtime = Files.getLastModifiedTime(path).toMillis()
            val cached = customCache[path]
            if (cached != null && cached.modifiedNanos == mtime && cached.size == size) return cached.data
            val parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
            if (!parsed.isJsonObject) return null
            val obj = parsed.asJsonObject
            customCache[path] = CachedCustomFile(mtime, size, obj)
            obj
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not read custom Secret Routes file {}", path.fileName, error)
            null
        }
    }

    @JvmStatic
    fun invalidateCustom(fileName: String?, baseDir: Path = customRoutesDir()) {
        val path = safeRouteFile(fileName, baseDir)
        if (path != null) customCache.remove(path) else customCache.clear()
    }

    @JvmStatic
    fun variantsFor(
        pack: RoutePack,
        customFileName: String?,
        roomName: String?,
        bossRouteMode: BossRouteMode = BossRouteMode.ADG,
        customDir: Path = customRoutesDir(),
    ): List<RouteVariant> {
        val srmName = srmRoomName(roomName) ?: return emptyList()
        val raw = when (pack) {
            RoutePack.FOW -> {
                ensureLoaded()
                fowData
            }
            RoutePack.THREE_PPOPKA -> {
                ensureLoaded()
                threePpopkaData
            }
            RoutePack.CUSTOM -> loadCustomJson(customFileName, customDir) ?: return emptyList()
        }
        return parseVariants(raw, srmName, bossRouteMode)
    }

    @JvmStatic
    fun parseVariants(
        rawData: JsonObject?,
        roomName: String?,
        bossRouteMode: BossRouteMode = BossRouteMode.ADG,
    ): List<RouteVariant> {
        if (rawData == null || roomName.isNullOrBlank()) return emptyList()
        val normalizedRoom = roomName.trim().lowercase(Locale.ROOT)
        val isBoss = normalizedRoom == F7_BOSS_ROOM
        val variants = ArrayList<RouteVariant>()
        for ((key, value) in rawData.entrySet()) {
            if (isBoss && !key.equals(bossRouteMode.routeKey, ignoreCase = true)) continue
            val variantNumber = variantNumber(key, normalizedRoom)
            if (variantNumber < 0) continue
            parseVariant(key, variantNumber, value)?.let(variants::add)
        }
        variants.sortWith(
            compareBy<RouteVariant> { it.variantNumber }
                .thenComparing(RouteVariant::jsonKey, String.CASE_INSENSITIVE_ORDER),
        )
        return variants
    }

    @JvmStatic
    fun selectClosest(variants: List<RouteVariant>, playerRelativePos: Vec3i?): Selection? {
        if (variants.isEmpty() || playerRelativePos == null) return null
        var bestIndex = -1
        var bestDist = Double.POSITIVE_INFINITY
        for (i in variants.indices) {
            val candidate = variants[i]
            val dx = (playerRelativePos.x - candidate.startPosition.x).toDouble()
            val dy = (playerRelativePos.y - candidate.startPosition.y).toDouble()
            val dz = (playerRelativePos.z - candidate.startPosition.z).toDouble()
            val distSq = dx * dx + dy * dy + dz * dz
            if (bestIndex < 0 || distSq < bestDist ||
                (distSq == bestDist && compareVariants(candidate, variants[bestIndex]) < 0)
            ) {
                bestIndex = i
                bestDist = distSq
            }
        }
        return if (bestIndex >= 0) Selection(bestIndex, bestDist) else null
    }

    @JvmStatic
    fun cycleIndex(currentIndex: Int, variantCount: Int, direction: Int): Int {
        if (variantCount <= 0) return -1
        val normalized = if (currentIndex in 0 until variantCount) currentIndex else 0
        return Math.floorMod(normalized + direction, variantCount)
    }

    @JvmStatic
    fun secretLocationsFor(roomName: String?): List<RoomSecretEntry> {
        ensureLoaded()
        val srmName = srmRoomName(roomName) ?: return emptyList()
        return secretLocationsByRoom[srmName.lowercase(Locale.ROOT)] ?: emptyList()
    }

    /** Matches a locked chest at [chestRelativePos] to its linked lever in `secretlocations.json`. */
    @JvmStatic
    fun findLockedChestLever(roomName: String?, chestRelativePos: Vec3i?): RoomSecretEntry? {
        if (roomName.isNullOrBlank() || chestRelativePos == null) return null
        val entries = secretLocationsFor(roomName)
        if (entries.isEmpty()) return null
        val chest = entries.firstOrNull {
            it.category.equals("chest", ignoreCase = true) && it.pos == chestRelativePos
        } ?: return null
        val prefix = chest.secretName.trim().substringBefore(' ').trim()
        if (prefix.isEmpty()) return null
        val tokens = prefix.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        var match: RoomSecretEntry? = null
        for (entry in entries) {
            if (!entry.category.equals("lever", ignoreCase = true)) continue
            if (tokens.any { token -> entry.secretName.contains(token) }) {
                match = entry
            }
        }
        return match
    }

    private fun variantNumber(jsonKey: String, normalizedRoom: String): Int {
        val lower = jsonKey.lowercase(Locale.ROOT)
        if (lower == normalizedRoom) return 0
        val prefix = "$normalizedRoom:"
        if (!lower.startsWith(prefix)) return -1
        val parsed = lower.substring(prefix.length).toIntOrNull() ?: return -1
        return if (parsed > 0) parsed else -1
    }

    private fun compareVariants(first: RouteVariant, second: RouteVariant): Int {
        val byNum = first.variantNumber.compareTo(second.variantNumber)
        return if (byNum != 0) byNum else String.CASE_INSENSITIVE_ORDER.compare(first.jsonKey, second.jsonKey)
    }

    private fun parseVariant(jsonKey: String, variantNumber: Int, element: JsonElement): RouteVariant? {
        if (!element.isJsonArray) return null
        val array = element.asJsonArray
        if (array.isEmpty) return null
        val steps = ArrayList<SecretStep>(array.size())
        for (stepElem in array) {
            if (!stepElem.isJsonObject) return null
            steps.add(parseStep(stepElem.asJsonObject))
        }
        val start = steps.firstOrNull()?.locations?.firstOrNull() ?: return null
        return RouteVariant(jsonKey, variantNumber, steps, start)
    }

    private fun parseStep(obj: JsonObject): SecretStep {
        val locations = parseVec3iList(obj.get("locations"))
        val etherwarps = parseVec3iList(obj.get("etherwarps"))
        val mines = parseVec3iList(obj.get("mines"))
        val interacts = parseVec3iList(obj.get("interacts"))
        val tnts = parseVec3iList(obj.get("tnts"))
        val bonzoStaffs = parseVec3iList(obj.get("bonzo_staffs"))
        val pearls = parsePearls(obj.get("enderpearls"), obj.get("enderpearlangles"))
        var secretType: SecretType? = null
        var secretLocation: Vec3i? = null
        val secretElem = obj.get("secret")
        if (secretElem != null && secretElem.isJsonObject) {
            val secretObj = secretElem.asJsonObject
            secretType = SecretType.parse(secretObj.get("type")?.takeIf { it.isJsonPrimitive }?.asString)
            secretLocation = parseVec3i(secretObj.get("location"))
        }
        return SecretStep(locations, etherwarps, mines, interacts, tnts, bonzoStaffs, pearls, secretType, secretLocation)
    }

    private fun parseVec3iList(element: JsonElement?): List<Vec3i> {
        if (element == null || !element.isJsonArray) return emptyList()
        val arr = element.asJsonArray
        val out = ArrayList<Vec3i>(arr.size())
        for (item in arr) parseVec3i(item)?.let(out::add)
        return out
    }

    private fun parseVec3i(element: JsonElement?): Vec3i? {
        if (element == null || !element.isJsonArray) return null
        val arr = element.asJsonArray
        if (arr.size() < 3) return null
        return try {
            Vec3i(arr[0].asInt, arr[1].asInt, arr[2].asInt)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun parsePearls(locsElem: JsonElement?, anglesElem: JsonElement?): List<PearlWaypoint> {
        if (locsElem == null || !locsElem.isJsonArray) return emptyList()
        val locs = locsElem.asJsonArray
        val angles = anglesElem?.takeIf { it.isJsonArray }?.asJsonArray
        val out = ArrayList<PearlWaypoint>(locs.size())
        for (i in 0 until locs.size()) {
            val loc = locs[i]?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            if (loc.size() < 3) continue
            val angle = angles?.takeIf { i < it.size() }?.get(i)?.takeIf { it.isJsonArray }?.asJsonArray
            if (angle == null || angle.size() < 2) continue
            try {
                out.add(
                    PearlWaypoint(
                        loc[0].asDouble, loc[1].asDouble, loc[2].asDouble,
                        angle[0].asDouble, angle[1].asDouble,
                    ),
                )
            } catch (_: RuntimeException) {
                continue
            }
        }
        return out
    }

    private fun loadJsonFile(path: Path): JsonObject {
        if (!Files.isRegularFile(path)) return JsonObject()
        return try {
            val size = Files.size(path)
            if (size <= 0L || size > SecretRouteDataSync.MAX_DATA_BYTES) return JsonObject()
            val parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
            if (parsed.isJsonObject) parsed.asJsonObject else JsonObject()
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not load Secret Routes file {}", path.fileName, error)
            JsonObject()
        }
    }

    private fun loadBundledJsonObject(resource: String): JsonObject = try {
        ClientJsonFile.openBundledResource(SecretRouteCatalog::class.java, resource).use { stream ->
            InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                val parsed = JsonParser.parseReader(reader)
                if (parsed.isJsonObject) parsed.asJsonObject else JsonObject()
            }
        }
    } catch (error: Exception) {
        GeilerAddons.LOGGER.warn("Could not load bundled Secret Routes resource {}", resource, error)
        JsonObject()
    }

    private fun parseSecretLocations(raw: JsonObject): Map<String, List<RoomSecretEntry>> {
        val out = HashMap<String, List<RoomSecretEntry>>()
        for ((key, value) in raw.entrySet()) {
            if (!value.isJsonArray) continue
            val list = ArrayList<RoomSecretEntry>()
            for (elem in value.asJsonArray) {
                if (!elem.isJsonObject) continue
                val obj = elem.asJsonObject
                val name = obj.get("secretName")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                val category = obj.get("category")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                val x = obj.get("x")?.takeIf { it.isJsonPrimitive }?.asInt ?: continue
                val y = obj.get("y")?.takeIf { it.isJsonPrimitive }?.asInt ?: continue
                val z = obj.get("z")?.takeIf { it.isJsonPrimitive }?.asInt ?: continue
                list.add(RoomSecretEntry(name, category, Vec3i(x, y, z)))
            }
            if (list.isNotEmpty()) out[key.lowercase(Locale.ROOT)] = list
        }
        return out
    }

    private fun loadBundledRoomNameMap(): Map<String, String> {
        val raw = loadBundledJsonObject(ROOM_NAME_MAP_RESOURCE)
        val out = LinkedHashMap<String, String>()
        for ((key, value) in raw.entrySet()) {
            if (value.isJsonPrimitive) out[key] = value.asString
        }
        return out
    }
}
