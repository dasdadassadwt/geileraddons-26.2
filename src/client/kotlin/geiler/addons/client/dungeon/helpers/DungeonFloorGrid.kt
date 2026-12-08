package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonMapGeometry
import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry

/** One floor-size rule for every dungeon map consumer (Dungeon Map placeholders, Map Auto Split). */
object DungeonFloorGrid {
    const val PLACEHOLDER_PREFIX = "placeholder:"

    /**
     * Usual room grid (width, height) for a floor, widened to any cell already seen; (0, 0) when the floor is unknown.
     * shortcut: the table is from memory and unverified in game for F1 and F4 (F7/M7 6x6 seen in logs); read the
     * real size from the map when a reliable source exists.
     */
    @JvmStatic
    fun size(floorNumber: Int?, seenCells: Iterable<Pair<Int, Int>> = emptyList()): Pair<Int, Int> {
        val base = when (floorNumber ?: return 0 to 0) {
            0 -> 4 to 4
            1 -> 4 to 5
            2, 3 -> 5 to 5
            4 -> 6 to 5
            else -> 6 to 6
        }
        var width = base.first
        var height = base.second
        for ((x, z) in seenCells) {
            width = maxOf(width, x + 1)
            height = maxOf(height, z + 1)
        }
        return minOf(width, 6) to minOf(height, 6)
    }

    /** Neutral "a room is here" cells for in-footprint tiles that no scanned cell covers yet. */
    @JvmStatic
    fun placeholderCells(
        floorNumber: Int?,
        occupied: Collection<DungeonRoomOverlayGeometry.Cell>,
    ): List<DungeonRoomOverlayGeometry.Cell> {
        val (width, height) = size(floorNumber, occupied.map { it.x() to it.z() })
        if (width == 0) return emptyList()
        val taken = occupied.mapTo(HashSet()) { it.x() + it.z() * 6 }
        val result = ArrayList<DungeonRoomOverlayGeometry.Cell>()
        for (z in 0 until height) for (x in 0 until width) {
            val tile = x + z * 6
            if (tile in taken) continue
            result.add(
                DungeonRoomOverlayGeometry.Cell.of(
                    x, z, DungeonMapGeometry.RoomType.UNKNOWN, PLACEHOLDER_PREFIX + tile,
                    DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED,
                ),
            )
        }
        return result
    }

    @JvmStatic
    fun isPlaceholderId(roomId: String?): Boolean = roomId != null && roomId.startsWith(PLACEHOLDER_PREFIX)
}
