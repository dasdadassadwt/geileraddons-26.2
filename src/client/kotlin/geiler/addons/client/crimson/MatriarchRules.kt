package geiler.addons.client.crimson

import geiler.addons.client.tree.ChatText

/** Heavy Pearl run facts, after SkyHanni's Matriarch Helper (LGPL-2.1, behavior only, rewritten here). */
object MatriarchRules {
    data class Point(val x: Double, val y: Double, val z: Double)

    const val AREA = "Belly of the Beast"
    const val EXIT_NODE = "Heavy Pearls"
    const val MAX_PEARLS = 3

    /** Whether the sidebar's location row names the pearl cave. */
    fun inBelly(sidebar: String): Boolean =
        sidebar.lineSequence().map { ChatText.stripForMatch(it) }.any { '⏣' in it && AREA in it }

    fun byHeight(pearls: List<Point>): List<Point> = pearls.sortedBy { it.y }

    /** The visiting order with the least walking from [start]; with at most [MAX_PEARLS] every order is tried. */
    fun shortest(start: Point, pearls: List<Point>, walk: (Point, Point) -> Double): List<Point> {
        var best = emptyList<Point>()
        var bestLength = Double.MAX_VALUE
        fun visit(from: Point, left: List<Point>, order: List<Point>, length: Double) {
            if (length >= bestLength) return
            if (left.isEmpty()) {
                best = order
                bestLength = length
                return
            }
            for (next in left) visit(next, left - next, order + next, length + walk(from, next))
        }
        visit(start, pearls.take(MAX_PEARLS), emptyList(), 0.0)
        return best
    }
}
