package geiler.addons.client.dungeon

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import geiler.addons.client.dungeon.secretroutes.SecretRouteDataSync
import java.io.IOException
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.HashMap
import java.util.HashSet
import java.util.List as JavaList
import java.util.Locale
import java.util.Map as JavaMap
import java.util.Set as JavaSet
import kotlin.jvm.JvmField
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.BoundedDungeonJsonParser

/** Values and entrypoints for the separately licensed Devonian room-relative waypoint subset. */
object DungeonWaypointCatalog {
        const val SOURCE_REVISION = "6e98846e02c4e1b676ab5c17424913b708ca07ac"

    @JvmField
    val CATEGORIES: Set<String> = JavaSet.of("chest", "item", "essence", "bat", "redstone", "lever")

    const val MAX_ROOM_ROWS = 128
    const val MAX_MARKERS_PER_CATEGORY_AND_ROOM = 64

    @Volatile
    private var currentCatalog: CatalogResult =
        CatalogResult.of(false, emptyList(), 0, emptyMap(), "waypoints not loaded yet")

    @Volatile
    private var diskInitialized = false

    @JvmStatic
    fun defaultPath(): Path = SecretRouteDataSync.dataDir().resolve(SecretRouteDataSync.WAYPOINTS_FILE)

    /** Returns the currently loaded config-folder waypoint catalog, loading once from disk on demand. */
    @JvmStatic
    fun current(): CatalogResult {
        if (!diskInitialized) {
            try {
                reloadFromDisk(defaultPath())
            } catch (_: RuntimeException) {
                diskInitialized = true
            }
        }
        return currentCatalog
    }

    /** Reloads the waypoint catalog from [path] (defaults to `config/geileraddons/secretroutes/dungeon-waypoints.json`). */
    @JvmStatic
    @JvmOverloads
    fun reloadFromDisk(path: Path = defaultPath()): CatalogResult {
        val loaded = DungeonWaypointCatalog.loadFromFile(path)
        currentCatalog = loaded
        diskInitialized = true
        return loaded
    }

    @JvmRecord
    data class Marker(val id: String?, val roomName: String?, val category: String?, val x: Int, val y: Int, val z: Int)

    /** Waypoint load result; [of] snapshots the marker lists and the per-room map. */
    @ConsistentCopyVisibility
    data class CatalogResult private constructor(
        private val availableValue: Boolean,
        private val markersValue: List<Marker>,
        private val roomCountValue: Int,
        private val byRoomValue: Map<String, List<Marker>>,
        private val reasonValue: String,
    ) {
        fun available(): Boolean = availableValue
        fun markers(): List<Marker> = markersValue
        fun roomCount(): Int = roomCountValue
        fun byRoom(): Map<String, List<Marker>> = byRoomValue
        fun reason(): String = reasonValue

        fun find(roomName: String?, category: String?): List<Marker> =
            DungeonWaypointCatalog.find(this, roomName, category)

        companion object {
            @JvmStatic
            @Suppress("UNCHECKED_CAST")
            fun of(
                available: Boolean,
                markers: List<Marker?>?,
                roomCount: Int,
                byRoom: Map<String?, List<Marker?>?>?,
                reason: String?,
            ): CatalogResult {
                val safe = HashMap<String?, List<Marker>>()
                byRoom?.forEach { (key, value) ->
                    safe[key] = JavaList.copyOf(value!!) as List<Marker>
                }
                return CatalogResult(
                    available,
                    JavaList.copyOf(markers ?: emptyList()) as List<Marker>,
                    roomCount,
                    JavaMap.copyOf(safe) as Map<String, List<Marker>>,
                    reason ?: "",
                )
            }
        }
    }

    @JvmStatic
    fun loadFromFile(path: Path): DungeonWaypointCatalog.CatalogResult {
        if (!Files.isRegularFile(path)) {
            return unavailable("Devonian waypoint file not downloaded yet")
        }
        return try {
            val size = Files.size(path)
            if (size <= 0L || size > ClientJsonFile.MAX_PACKAGE_BYTES) {
                unavailable("Devonian waypoint file is empty or too large")
            } else {
                parse(Files.readString(path, StandardCharsets.UTF_8))
            }
        } catch (error: IOException) {
            unavailable(error.message ?: error.javaClass.simpleName)
        } catch (error: RuntimeException) {
            unavailable(error.message ?: error.javaClass.simpleName)
        }
    }

    @JvmStatic
    fun parse(json: String?): DungeonWaypointCatalog.CatalogResult {
        if (json.isNullOrBlank() || json.length > ClientJsonFile.MAX_PACKAGE_BYTES ||
            json.toByteArray(StandardCharsets.UTF_8).size > ClientJsonFile.MAX_PACKAGE_BYTES
        ) {
            return unavailable("Devonian waypoint data is empty or too large")
        }

        return try {
            val parsed = BoundedDungeonJsonParser.parse(json, 8, 100_000)
            if (!parsed.isJsonObject) return unavailable("Devonian waypoint root must be an object")
            val root = parsed.asJsonObject
            if (!hasSupportedHeader(root)) {
                return unavailable("Devonian waypoint data has an unsupported schema or provenance header")
            }

            val rows = root.getAsJsonArray("waypoints")
            if (rows.isEmpty || rows.size() > ClientJsonFile.MAX_ENTRIES) {
                return unavailable("Devonian waypoint row count is outside its supported range")
            }

            val markers = ArrayList<DungeonWaypointCatalog.Marker>(rows.size())
            val ids = HashSet<String>()
            val nextIndex = HashMap<String, Int>()
            val roomNames = HashSet<String>()
            val namesBySlug = HashMap<String, String>()
            for (row in rows) {
                if (!markerShape(row)) return unavailable("Devonian waypoint row has an invalid shape")
                val marker = ClientJsonFile.GSON.fromJson(
                    row,
                    DungeonWaypointCatalog.Marker::class.java,
                )
                if (!valid(marker)) return unavailable("Devonian waypoint row contains an invalid marker")

                val roomName = marker.roomName!!
                val category = marker.category!!
                val roomKey = normalized(roomName)
                val categoryKey = "$roomKey|$category"
                val expectedIndex = nextIndex.getOrDefault(categoryKey, 0)
                val slug = slug(roomName)
                val existingName = namesBySlug.putIfAbsent(slug, roomKey)
                if (expectedIndex >= DungeonWaypointCatalog.MAX_MARKERS_PER_CATEGORY_AND_ROOM ||
                    slug.isEmpty() || (existingName != null && existingName != roomKey)
                ) {
                    return unavailable("Devonian waypoint category or room identifiers exceed their supported bounds")
                }
                if (marker.id != markerId(roomName, category, expectedIndex) ||
                    !ids.add(marker.id!!)
                ) {
                    return unavailable("Devonian waypoint row has a duplicate or unstable ID")
                }
                nextIndex[categoryKey] = expectedIndex + 1
                roomNames.add(roomKey)
                markers.add(marker)
            }

            if (roomNames.isEmpty() || roomNames.size > DungeonWaypointCatalog.MAX_ROOM_ROWS) {
                unavailable("Devonian waypoint room count is outside its supported range")
            } else {
                available(markers, roomNames.size)
            }
        } catch (error: IOException) {
            unavailable(error.message ?: error.javaClass.simpleName)
        } catch (error: RuntimeException) {
            unavailable(error.message ?: error.javaClass.simpleName)
        }
    }

    @JvmStatic
    fun find(
        catalog: DungeonWaypointCatalog.CatalogResult,
        roomName: String?,
        category: String?,
    ): List<DungeonWaypointCatalog.Marker> {
        if (!catalog.available() || roomName == null || category == null ||
            !DungeonWaypointCatalog.CATEGORIES.contains(category)
        ) {
            return emptyList()
        }
        return catalog.byRoom().getOrDefault(normalized(roomName), emptyList())
            .stream()
            .filter { marker -> marker.category == category }
            .toList()
    }

    private fun hasSupportedHeader(root: JsonObject): Boolean =
        root.size() == 5 && integer(root.get("version")) && root.get("version").asInt == 1 &&
            string(root.get("sourceProject")) && root.get("sourceProject").asString == "Synnerz/devonian" &&
            string(root.get("license")) && root.get("license").asString == "GPL-3.0" &&
            string(root.get("sourceRevision")) && boundedText(root.get("sourceRevision").asString, 80) &&
            root.has("waypoints") && root.get("waypoints").isJsonArray

    private fun markerShape(element: JsonElement?): Boolean {
        if (element == null || !element.isJsonObject) return false
        val row = element.asJsonObject
        return row.size() == 6 && string(row.get("id")) && string(row.get("roomName")) &&
            string(row.get("category")) && integer(row.get("x")) && integer(row.get("y")) && integer(row.get("z"))
    }

    private fun valid(marker: DungeonWaypointCatalog.Marker?): Boolean =
        marker != null && boundedText(marker.id, 128) && boundedText(marker.roomName, 80) &&
            marker.category?.let { DungeonWaypointCatalog.CATEGORIES.contains(it) } == true &&
            marker.x in 0..127 && marker.y in 0..255 && marker.z in 0..127

    private fun string(value: JsonElement?): Boolean =
        value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString

    private fun integer(value: JsonElement?): Boolean {
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return false
        return try {
            val number = BigDecimal(value.asString)
            number.stripTrailingZeros().scale() <= 0 &&
                number.compareTo(BigDecimal.valueOf(Int.MIN_VALUE.toLong())) >= 0 &&
                number.compareTo(BigDecimal.valueOf(Int.MAX_VALUE.toLong())) <= 0
        } catch (_: NumberFormatException) {
            false
        }
    }

    private fun markerId(roomName: String, category: String, index: Int): String =
        "devonian:${slug(roomName)}:$category:$index"

    private fun slug(value: String): String =
        value.lowercase(Locale.ROOT).replace(NON_ALNUM_RUN, "-").replace(EDGE_DASH, "")

    private fun normalized(value: String): String =
        value.trim { Character.isWhitespace(it) }.lowercase(Locale.ROOT)

    private fun boundedText(value: String?, maximum: Int): Boolean =
        value != null && value.isNotBlank() && value.length <= maximum && value == value.trim { it <= ' ' }

    private fun available(
        markers: List<DungeonWaypointCatalog.Marker>,
        roomCount: Int,
    ): DungeonWaypointCatalog.CatalogResult {
        val byRoom = HashMap<String?, MutableList<DungeonWaypointCatalog.Marker?>?>()
        for (marker in markers) {
            byRoom.getOrPut(normalized(marker.roomName!!)) { ArrayList() }!!.add(marker)
        }
        return DungeonWaypointCatalog.CatalogResult.of(true, markers, roomCount, byRoom, "")
    }

    private fun unavailable(reason: String): DungeonWaypointCatalog.CatalogResult =
        DungeonWaypointCatalog.CatalogResult.of(false, emptyList(), 0, emptyMap(), reason)
}

private val NON_ALNUM_RUN = Regex("[^a-z0-9]+")
private val EDGE_DASH = Regex("^-|-$")
