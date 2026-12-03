package geiler.addons.client.dungeon.helpers

import geiler.addons.client.tree.ChatText
import java.util.ArrayList
import java.util.HashMap
import java.util.regex.Matcher
import java.util.regex.Pattern

/** Small data-driven puzzle algorithms. Callers supply observations; this class ships no room maps. */
object DungeonPuzzleLogic {
    private val BLAZE_HP = Pattern.compile("(?i)^\\[Lv\\d+]\\s+\\S+\\s+Blaze\\s+[\\d,]+/([\\d,]+)❤$")

    /** Lower Blaze rooms are ordered high-to-low; Higher Blaze rooms are ordered low-to-high. */
    @JvmStatic
    fun orderBlazes(observed: List<BlazeTarget?>?, lowerBlazeRoom: Boolean): List<BlazeTarget> {
        if (observed == null || observed.isEmpty()) return java.util.List.of()
        val byHealthAndId = Comparator<BlazeTarget> { first, second ->
            val healthOrder = if (lowerBlazeRoom) {
                second.health.compareTo(first.health)
            } else {
                first.health.compareTo(second.health)
            }
            if (healthOrder != 0) healthOrder
            else (first.stableId ?: "").compareTo(second.stableId ?: "")
        }
        val ordered = observed.filterNotNull().filter { it.health >= 0 }.sortedWith(byHealthAndId)
        return java.util.List.copyOf(ordered)
    }

    @JvmStatic
    fun parseBlazeHealth(formattedName: String?): Int? {
        if (formattedName == null) return null
        val plain = ChatText.stripFormattingCodes(formattedName).trim()
        val matcher: Matcher = BLAZE_HP.matcher(plain)
        if (!matcher.matches()) return null
        return matcher.group(1).replace(",", "").toIntOrNull()
    }

    /**
     * Finds a complete adjacent-cell route through a caller-observed Ice Fill board. The board is
     * intentionally capped at 22 cells so malformed inputs cannot trigger unbounded search.
     */
    @JvmStatic
    fun solveIceFill(
        walkableCells: List<Cell?>?,
        start: Cell?,
        goal: Cell?,
        nodeBudget: Int,
    ): List<Cell> {
        if (walkableCells == null || walkableCells.isEmpty() || walkableCells.size > 22 ||
            walkableCells.any { it == null } || start == null || goal == null
        ) {
            return java.util.List.of()
        }
        val cells = walkableCells.filterNotNull().distinct()
        if (cells.size != walkableCells.size || !cells.contains(start) || !cells.contains(goal)) {
            return java.util.List.of()
        }
        val indices = HashMap<Cell, Int>()
        for (i in cells.indices) indices[cells[i]] = i
        val startIndex = indices[start] ?: return java.util.List.of()
        val goalIndex = indices[goal] ?: return java.util.List.of()
        val route = ArrayList<Cell>(cells.size)
        val used = BooleanArray(cells.size)
        val remaining = intArrayOf(maxOf(1, minOf(5_000_000, nodeBudget)))
        return if (iceFillDfs(cells, indices, startIndex, goalIndex, used, route, remaining)) {
            java.util.List.copyOf(route)
        } else {
            java.util.List.of()
        }
    }

    private fun iceFillDfs(
        cells: List<Cell>,
        indices: Map<Cell, Int>,
        at: Int,
        goal: Int,
        used: BooleanArray,
        route: MutableList<Cell>,
        budget: IntArray,
    ): Boolean {
        budget[0]--
        if (budget[0] < 0) return false
        if (used[at]) return false
        used[at] = true
        route.add(cells[at])
        if (route.size == cells.size) {
            if (at == goal) return true
        } else if (at != goal) {
            val cell = cells[at]
            val neighbors = listOf(
                Cell(cell.x, cell.y - 1),
                Cell(cell.x + 1, cell.y),
                Cell(cell.x, cell.y + 1),
                Cell(cell.x - 1, cell.y),
            )
            for (next in neighbors) {
                val index = indices[next]
                if (index != null && !used[index] &&
                    iceFillDfs(cells, indices, index, goal, used, route, budget)
                ) {
                    return true
                }
            }
        }
        used[at] = false
        route.removeAt(route.lastIndex)
        return false
    }

    @JvmRecord
    data class BlazeTarget(val stableId: String?, val health: Int)

    @JvmRecord
    data class Cell(val x: Int, val y: Int)
}
