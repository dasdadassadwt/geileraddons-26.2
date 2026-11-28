package geiler.addons.client.dungeon.helpers

import java.util.function.BiPredicate

/**
 * Where water runs through the Water Board for the blocks as they are now, in room coordinates on the board plane
 * (x across, y up, z = [BOARD_Z]). Behavior follows Skyblocker's `WaterboardPreviewer` (LGPL-3.0); written
 * independently. Water falls until something is below it, then spreads sideways at most 7 blocks; when a hole is at
 * most 5 blocks away on one side and nearer than on the other side, it only flows toward that hole.
 */
object DungeonWaterBoardFlow {
    const val MIN_X = 6
    const val MAX_X = 24
    const val MIN_Y = 58
    const val MAX_Y = 81
    const val BOARD_Z = 26
    const val ENTRANCE_X = 15
    const val ENTRANCE_Y = 78
    const val MAX_SEGMENTS = 64
    private const val MAX_SPREAD = 7
    private const val HOLE_SEARCH = 5

    @JvmRecord
    data class Segment(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    /** [open] tells whether water can be in a board cell; cells outside the board are always closed. */
    @JvmStatic
    fun path(open: BiPredicate<Int, Int>): List<Segment> {
        val walker = Walker(open)
        walker.add(Segment(ENTRANCE_X, ENTRANCE_Y + 5, ENTRANCE_X, ENTRANCE_Y + 3))
        walker.vertical(ENTRANCE_X, ENTRANCE_Y + 3)
        return java.util.List.copyOf(walker.segments)
    }

    private class Walker(private val open: BiPredicate<Int, Int>) {
        val segments = ArrayList<Segment>()
        private val visited = HashSet<Long>()

        fun add(segment: Segment): Boolean {
            if (segments.size >= MAX_SEGMENTS) return false
            segments.add(segment)
            return true
        }

        private fun pass(x: Int, y: Int): Boolean =
            x in MIN_X..MAX_X && y in MIN_Y..MAX_Y && open.test(x, y)

        fun vertical(x: Int, y: Int) {
            if (!pass(x, y - 1) || !visited.add(key(x, y))) return
            var tail = y - 1
            while (pass(x, tail - 1)) tail--
            if (add(Segment(x, y, x, tail))) horizontal(x, tail)
        }

        private fun horizontal(x: Int, y: Int) {
            if (pass(x, y - 1)) return
            var left = x
            var leftSteps = 0
            while (pass(left + 1, y) && !pass(left, y - 1) && leftSteps < MAX_SPREAD) {
                left++
                leftSteps++
            }
            var right = x
            var rightSteps = 0
            while (pass(right - 1, y) && !pass(right, y - 1) && rightSteps < MAX_SPREAD) {
                right--
                rightSteps++
            }
            val leftHole = pass(left, y - 1) && leftSteps <= HOLE_SEARCH
            val rightHole = pass(right, y - 1) && rightSteps <= HOLE_SEARCH
            when {
                leftHole && (leftSteps < rightSteps || !pass(right, y - 1)) -> branch(x, y, left)
                rightHole && (rightSteps < leftSteps || !pass(left, y - 1)) -> branch(x, y, right)
                else -> {
                    if (leftSteps > 0) branch(x, y, left)
                    if (rightSteps > 0) branch(x, y, right)
                }
            }
        }

        private fun branch(x: Int, y: Int, end: Int) {
            if (add(Segment(x, y, end, y))) vertical(end, y)
        }

        private fun key(x: Int, y: Int): Long = (x.toLong() shl 32) xor (y.toLong() and 0xffffffffL)
    }
}
