package geiler.addons.client.dungeon.helpers

import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.regex.Pattern

/** Java-compatible map API for Odin's pinned 6x6 scan, backed by the Kotlin implementation. */
object DungeonMapGrid {
    data class DungeonTabPlayer(val name: String?, val dungeonClass: String?, val dead: Boolean) {
        fun name(): String? = name
        fun dungeonClass(): String? = dungeonClass
        fun dead(): Boolean = dead
        override fun toString(): String = "DungeonTabPlayer[name=$name, dungeonClass=$dungeonClass, dead=$dead]"
    }

    enum class MapRoomType(private val color: Int) {
        ENTRANCE(30), FAIRY(82), NORMAL(63), RARE(63), BLOOD(18), CHAMPION(74), UNKNOWN(85), PUZZLE(66), TRAP(62),
        UNDISCOVERED(-1);

        fun mapColor(): Int = color

        companion object {
            @JvmStatic
            fun fromMapColor(color: Int): MapRoomType? = DungeonMapGrid.mapRoomTypeFromMapColor(color)
        }
    }

    enum class Checkmark {
        NONE, WHITE, GREEN, RED, QUESTION_MARK, UNDISCOVERED;

        companion object {
            @JvmStatic
            fun fromMapColor(color: Int): Checkmark = DungeonMapGrid.checkmarkFromMapColor(color)
        }
    }

    enum class DoorType {
        NORMAL, WITHER, BLOOD, FAIRY;

        companion object {
            @JvmStatic
            fun fromColor(color: Int): DoorType = DungeonMapGrid.doorTypeFromColor(color)
        }
    }

    enum class Direction { HORIZONTAL, VERTICAL }

    data class Layout(val available: Boolean, val roomSize: Int, val roomGap: Int, val startX: Int, val startY: Int,
        val reason: String?) {
        fun available(): Boolean = available
        fun roomSize(): Int = roomSize
        fun roomGap(): Int = roomGap
        fun startX(): Int = startX
        fun startY(): Int = startY
        fun reason(): String? = reason
        override fun toString(): String =
            "Layout[available=$available, roomSize=$roomSize, roomGap=$roomGap, startX=$startX, startY=$startY, " +
                "reason=$reason]"
    }

    data class Tile(val index: Int, val x: Int, val z: Int, val type: MapRoomType?, val roomColor: Int,
        val centerColor: Int, val checkmark: Checkmark?) {
        fun index(): Int = index
        fun x(): Int = x
        fun z(): Int = z
        fun type(): MapRoomType? = type
        fun roomColor(): Int = roomColor
        fun centerColor(): Int = centerColor
        fun checkmark(): Checkmark? = checkmark

        fun mapSeen(): Boolean = type != null && type != MapRoomType.UNKNOWN && type != MapRoomType.UNDISCOVERED

        override fun toString(): String = "Tile[index=$index, x=$x, z=$z, type=$type, roomColor=$roomColor, " +
            "centerColor=$centerColor, checkmark=$checkmark]"
    }

    @ConsistentCopyVisibility
    data class Room private constructor(
        val segments: List<Int>,
        val type: MapRoomType?,
        val checkmark: Checkmark?,
        val shape: String?,
    ) {
        fun segments(): List<Int> = segments
        fun type(): MapRoomType? = type
        fun checkmark(): Checkmark? = checkmark
        fun shape(): String? = shape

        companion object {
            @JvmStatic
            fun of(segments: List<Int>?, type: MapRoomType?, checkmark: Checkmark?, shape: String?): Room =
                Room(java.util.List.copyOf(segments ?: emptyList()), type, checkmark, shape)
        }
    }

    data class Door(val firstCell: Int, val secondCell: Int, val direction: Direction?, val type: DoorType?,
        val color: Int) {
        fun firstCell(): Int = firstCell
        fun secondCell(): Int = secondCell
        fun direction(): Direction? = direction
        fun type(): DoorType? = type
        fun color(): Int = color
        override fun toString(): String =
            "Door[firstCell=$firstCell, secondCell=$secondCell, direction=$direction, type=$type, color=$color]"
    }

    @ConsistentCopyVisibility
    data class ScanResult private constructor(
        val available: Boolean,
        val layout: Layout?,
        val tiles: List<Tile>,
        val rooms: List<Room>,
        val doors: List<Door>,
        val reason: String,
    ) {
        fun available(): Boolean = available
        fun layout(): Layout? = layout
        fun tiles(): List<Tile> = tiles
        fun rooms(): List<Room> = rooms
        fun doors(): List<Door> = doors
        fun reason(): String = reason

        companion object {
            @JvmStatic
            fun of(
                available: Boolean,
                layout: Layout?,
                tiles: List<Tile>?,
                rooms: List<Room>?,
                doors: List<Door>?,
                reason: String?,
            ): ScanResult = ScanResult(
                available,
                layout,
                java.util.List.copyOf(tiles ?: emptyList()),
                java.util.List.copyOf(rooms ?: emptyList()),
                java.util.List.copyOf(doors ?: emptyList()),
                reason ?: "",
            )
        }
    }

    private const val MAP_SIZE = 128
    private const val TILE_COUNT = 36
    private const val EMPTY = 0
    private const val ROOM_SPACING = 4
    private val DIRECTIONS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
    private val PUZZLE_COUNT = Pattern.compile("^Puzzles: \\((\\d+)\\)$")
    private val DUNGEON_PLAYER_ROW = Pattern.compile(
        "^\\[(\\d+)] (?:\\[[^\\]]+] )*([A-Za-z0-9_]{1,16}) .*?\\((\\w+)(?: (\\w+))*\\)$",
    )

    @JvmStatic
    fun scan(colors: ByteArray?): DungeonMapGrid.ScanResult {
        if (colors == null || colors.size < MAP_SIZE * MAP_SIZE) {
            return unavailable("saved map color buffer is missing or incomplete")
        }
        val layout = detectLayout(colors)
        if (!layout.available) return unavailable(layout.reason ?: "")

        val tiles = Array(TILE_COUNT) {
            DungeonMapGrid.Tile(-1, -1, -1, DungeonMapGrid.MapRoomType.UNDISCOVERED, 0, 0,
                DungeonMapGrid.Checkmark.UNDISCOVERED)
        }
        val doors = ArrayList<DungeonMapGrid.Door>(60)
        val halfRoom = layout.roomSize / 2
        val connectionGap = layout.roomSize + ROOM_SPACING / 2
        for (index in 0 until TILE_COUNT) {
            val x = index % 6
            val z = index / 6
            val originX = layout.startX + x * layout.roomGap
            val originZ = layout.startY + z * layout.roomGap
            val corner = pixel(colors, originX, originZ)
            if (corner != EMPTY) {
                val type = mapRoomTypeFromMapColor(corner)
                if (type != null) {
                    val center = pixel(colors, originX + halfRoom, originZ + halfRoom)
                    val checkmark = if (type == DungeonMapGrid.MapRoomType.UNKNOWN) {
                        DungeonMapGrid.Checkmark.UNDISCOVERED
                    } else {
                        checkmark(center, corner)
                    }
                    tiles[index] = DungeonMapGrid.Tile(index, x, z, type, corner, center, checkmark)
                }
            }
            if (x < 5) {
                val doorColor = pixel(colors, originX + connectionGap, originZ + halfRoom)
                val sideColor = pixel(colors, originX + connectionGap, originZ + halfRoom - 4)
                if (sideColor == EMPTY && doorColor != EMPTY) {
                    doors.add(
                        DungeonMapGrid.Door(
                            index, index + 1, DungeonMapGrid.Direction.HORIZONTAL,
                            doorTypeFromColor(doorColor), doorColor,
                        ),
                    )
                }
            }
            if (z < 5) {
                val doorColor = pixel(colors, originX + halfRoom, originZ + connectionGap)
                val sideColor = pixel(colors, originX + halfRoom - 4, originZ + connectionGap)
                if (sideColor == EMPTY && doorColor != EMPTY) {
                    doors.add(
                        DungeonMapGrid.Door(
                            index, index + 6, DungeonMapGrid.Direction.VERTICAL,
                            doorTypeFromColor(doorColor), doorColor,
                        ),
                    )
                }
            }
        }
        return DungeonMapGrid.ScanResult.of(true, layout, tiles.toList(), groupRooms(colors, layout, tiles), doors, "")
    }

    /** Reads Odin's exact Hypixel tab-list puzzle counter; -1 means no matching line was present. */
    @JvmStatic
    fun puzzleCountFromTabLines(lines: Iterable<String?>?): Int {
        if (lines == null) return -1
        for (line in lines) {
            if (line == null) continue
            val matcher = PUZZLE_COUNT.matcher(JavaStringSemantics.strip(line))
            if (matcher.matches()) {
                return try {
                    matcher.group(1).toInt()
                } catch (_: NumberFormatException) {
                    -1
                }
            }
        }
        return -1
    }

    /** Parses the exact username/class row shape used by Odin's dungeon listener. */
    @JvmStatic
    fun dungeonPlayerFromTabLine(line: String?): DungeonMapGrid.DungeonTabPlayer? {
        if (line == null) return null
        val matcher = DUNGEON_PLAYER_ROW.matcher(JavaStringSemantics.strip(line))
        if (!matcher.matches()) return null
        val dungeonClass = matcher.group(3)
        return DungeonMapGrid.DungeonTabPlayer(matcher.group(2), dungeonClass, dungeonClass.equals("DEAD", true))
    }

    @JvmStatic
    fun detectLayout(colors: ByteArray?): DungeonMapGrid.Layout {
        if (colors == null || colors.size < MAP_SIZE * MAP_SIZE) return unavailableLayout("map buffer is incomplete")
        for (index in 0 until MAP_SIZE * MAP_SIZE) {
            if ((colors[index].toInt() and 0xFF) != DungeonMapGrid.MapRoomType.ENTRANCE.mapColor()) continue
            var end = index
            while (end < colors.size && (colors[end].toInt() and 0xFF) == DungeonMapGrid.MapRoomType.ENTRANCE.mapColor()) end++
            val length = end - index
            if (length != 16 && length != 18) continue
            val roomGap = length + ROOM_SPACING
            var startX = (index % MAP_SIZE) % roomGap
            var startY = (index / MAP_SIZE) % roomGap
            if (startX == 0) startX = 22
            if (startY == 0) startY = 22
            return DungeonMapGrid.Layout(true, length, roomGap, startX, startY, null)
        }
        return unavailableLayout("map has no Odin-sized 16 or 18 pixel entrance run")
    }

    /** Color to room type; on shared colors the last enum entry wins (63 reads as RARE), as before. */
    private val ROOM_TYPE_BY_COLOR: Array<DungeonMapGrid.MapRoomType?> by lazy {
        val table = arrayOfNulls<DungeonMapGrid.MapRoomType>(256)
        for (type in DungeonMapGrid.MapRoomType.entries) if (type.mapColor() in 0..255) table[type.mapColor()] = type
        table
    }

    @JvmStatic
    fun mapRoomTypeFromMapColor(color: Int): DungeonMapGrid.MapRoomType? =
        if (color in 0..255) ROOM_TYPE_BY_COLOR[color] else null

    /** A shared scan is reused when it is from the same world and at most [maxAgeTicks] game ticks old. */
    @JvmStatic
    fun sharedScanReusable(sameLevel: Boolean, scannedAt: Long, now: Long, maxAgeTicks: Int): Boolean =
        sameLevel && scannedAt != Long.MIN_VALUE && now >= scannedAt && now - scannedAt <= maxAgeTicks

    @JvmStatic
    fun checkmarkFromMapColor(color: Int): DungeonMapGrid.Checkmark = when (color) {
        34 -> DungeonMapGrid.Checkmark.WHITE
        30 -> DungeonMapGrid.Checkmark.GREEN
        18 -> DungeonMapGrid.Checkmark.RED
        119 -> DungeonMapGrid.Checkmark.QUESTION_MARK
        else -> DungeonMapGrid.Checkmark.UNDISCOVERED
    }

    @JvmStatic
    fun doorTypeFromColor(color: Int): DungeonMapGrid.DoorType = when (color) {
        119 -> DungeonMapGrid.DoorType.WITHER
        18 -> DungeonMapGrid.DoorType.BLOOD
        82 -> DungeonMapGrid.DoorType.FAIRY
        else -> DungeonMapGrid.DoorType.NORMAL
    }

    private fun groupRooms(
        colors: ByteArray,
        layout: DungeonMapGrid.Layout,
        tiles: Array<DungeonMapGrid.Tile>,
    ): List<DungeonMapGrid.Room> {
        val visited = BooleanArray(TILE_COUNT)
        val rooms = ArrayList<DungeonMapGrid.Room>()
        val connectionGap = layout.roomSize + ROOM_SPACING / 2
        for (start in 0 until TILE_COUNT) {
            val type = tiles[start].type
            // Unknown-color pixels remain diagnostic tile data, but do not establish occupancy.
            if (type == null || type == DungeonMapGrid.MapRoomType.UNKNOWN ||
                type == DungeonMapGrid.MapRoomType.UNDISCOVERED || visited[start]
            ) continue
            val segments = ArrayList<Int>()
            val pending = ArrayDeque<Int>()
            pending.add(start)
            visited[start] = true
            while (pending.isNotEmpty()) {
                val current = pending.removeFirst()
                segments.add(current)
                val currentX = current % 6
                val currentZ = current / 6
                for (direction in DIRECTIONS) {
                    val nextX = currentX + direction[0]
                    val nextZ = currentZ + direction[1]
                    if (nextX < 0 || nextX > 5 || nextZ < 0 || nextZ > 5) continue
                    val next = nextX + nextZ * 6
                    if (visited[next] || tiles[next].type != type) continue
                    val gapX: Int
                    val gapZ: Int
                    if (direction[0] == 1) {
                        gapX = layout.startX + currentX * layout.roomGap + connectionGap
                        gapZ = layout.startY + currentZ * layout.roomGap
                    } else if (direction[0] == -1) {
                        gapX = layout.startX + nextX * layout.roomGap + connectionGap
                        gapZ = layout.startY + nextZ * layout.roomGap
                    } else if (direction[1] == 1) {
                        gapX = layout.startX + currentX * layout.roomGap
                        gapZ = layout.startY + currentZ * layout.roomGap + connectionGap
                    } else {
                        gapX = layout.startX + nextX * layout.roomGap
                        gapZ = layout.startY + nextZ * layout.roomGap + connectionGap
                    }
                    if (pixel(colors, gapX, gapZ) == EMPTY) continue
                    visited[next] = true
                    pending.addLast(next)
                }
            }
            var mark = DungeonMapGrid.Checkmark.UNDISCOVERED
            for (segment in segments) {
                val candidate = tiles[segment].checkmark
                if (candidate == null) continue
                if (candidate == DungeonMapGrid.Checkmark.NONE) {
                    if (mark == DungeonMapGrid.Checkmark.UNDISCOVERED ||
                        mark == DungeonMapGrid.Checkmark.QUESTION_MARK
                    ) mark = DungeonMapGrid.Checkmark.NONE
                } else if (candidate != DungeonMapGrid.Checkmark.UNDISCOVERED) {
                    mark = candidate
                }
            }
            rooms.add(DungeonMapGrid.Room.of(java.util.List.copyOf(segments), type, mark, roomShape(segments)))
        }
        return java.util.List.copyOf(rooms)
    }

    private fun checkmark(centerColor: Int, roomColor: Int): DungeonMapGrid.Checkmark {
        if (centerColor == roomColor) return DungeonMapGrid.Checkmark.NONE
        return checkmarkFromMapColor(centerColor)
    }

    private fun roomShape(segments: List<Int>): String {
        val minX = segments.minOfOrNull { it % 6 } ?: 0
        val maxX = segments.maxOfOrNull { it % 6 } ?: 0
        val minZ = segments.minOfOrNull { it / 6 } ?: 0
        val maxZ = segments.maxOfOrNull { it / 6 } ?: 0
        return when (segments.size) {
            1 -> "1x1"
            2 -> "1x2"
            3 -> if (maxX - minX == 1 && maxZ - minZ == 1) "L" else "1x3"
            4 -> if (maxX - minX == 1 && maxZ - minZ == 1) "2x2" else "1x4"
            else -> "1x1"
        }
    }

    private fun pixel(colors: ByteArray, x: Int, z: Int): Int =
        if (x < 0 || z < 0 || x >= MAP_SIZE || z >= MAP_SIZE) EMPTY
        else colors[z * MAP_SIZE + x].toInt() and 0xFF

    private fun unavailable(reason: String): DungeonMapGrid.ScanResult =
        DungeonMapGrid.ScanResult.of(false, null, emptyList(), emptyList(), emptyList(), reason)

    private fun unavailableLayout(reason: String): DungeonMapGrid.Layout =
        DungeonMapGrid.Layout(false, 0, 0, 0, 0, reason)

}
