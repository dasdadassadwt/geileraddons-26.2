package geiler.addons.client.dungeon

import java.util.ArrayDeque
import java.util.HashSet

/** Cell-grid geometry shared by the Blood door trace rules. */
object DungeonDoorAdjacency {
    private const val GRID_SIZE = 6

    internal fun validDoorEdge(first: Int, second: Int): Boolean {
        if (first < 0 || first >= GRID_SIZE * GRID_SIZE || second < 0 || second >= GRID_SIZE * GRID_SIZE) return false
        val firstX = first % GRID_SIZE
        val firstZ = first / GRID_SIZE
        val secondX = second % GRID_SIZE
        val secondZ = second / GRID_SIZE
        return kotlin.math.abs(firstX - secondX) + kotlin.math.abs(firstZ - secondZ) == 1
    }

    internal fun connected(cells: Set<Int>): Boolean {
        val first = cells.iterator().next()
        val visited = HashSet<Int>()
        val pending = ArrayDeque<Int>()
        pending.add(first)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!visited.add(current)) continue
            val x = current % GRID_SIZE
            val z = current / GRID_SIZE
            for (candidate in cells) {
                if (candidate !in visited &&
                    kotlin.math.abs(x - candidate % GRID_SIZE) + kotlin.math.abs(z - candidate / GRID_SIZE) == 1
                ) {
                    pending.addLast(candidate)
                }
            }
        }
        return visited.size == cells.size
    }
}
