package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry

/** Undirected edge between two adjacent tiles of the 6x6 dungeon grid; shared by the map and world projections. */
internal data class DungeonGridEdge(val low: Int, val high: Int) {
    companion object {
        fun of(first: Int, second: Int): DungeonGridEdge? {
            if (first !in 0 until 36 || second !in 0 until 36) return null
            val dx = kotlin.math.abs(first % 6 - second % 6)
            val dz = kotlin.math.abs(first / 6 - second / 6)
            if (dx + dz != 1) return null
            return DungeonGridEdge(minOf(first, second), maxOf(first, second))
        }

        fun isBorderTile(tile: Int): Boolean {
            val x = tile % 6
            val z = tile / 6
            return x == 0 || x == 5 || z == 0 || z == 5
        }

        /** Direction from tile [from] to the adjacent tile [to]. */
        fun direction(from: Int, to: Int): DungeonRoomOverlayGeometry.Direction {
            val dx = to % 6 - from % 6
            val dz = to / 6 - from / 6
            return when {
                dx > 0 -> DungeonRoomOverlayGeometry.Direction.EAST
                dx < 0 -> DungeonRoomOverlayGeometry.Direction.WEST
                dz > 0 -> DungeonRoomOverlayGeometry.Direction.SOUTH
                else -> DungeonRoomOverlayGeometry.Direction.NORTH
            }
        }
    }
}
