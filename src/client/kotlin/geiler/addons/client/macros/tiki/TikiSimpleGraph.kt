package geiler.addons.client.macros.tiki

import kotlin.math.sqrt

/** The "Simple route graph" overlay: every recorded edge flattened, chained through plain nodes and simplified. */
object TikiSimpleGraph {
    const val EPSILON = 0.6

    /** One flattened edge between two node ids. */
    class Flat(val from: Int, val to: Int, val points: List<DoubleArray>)

    private var cachedGraph: TikiTransitGraph? = null
    private var cachedEdgeCount = -1
    private var cachedLines: List<List<DoubleArray>> = emptyList()

    /** Simplified polylines for [graph]; rebuilt only when the graph object or its edge count changes. */
    fun lines(graph: TikiTransitGraph): List<List<DoubleArray>> {
        val edges = graph.edges()
        if (graph === cachedGraph && edges.size == cachedEdgeCount) return cachedLines
        val flats = ArrayList<Flat>(edges.size)
        for (edge in edges) {
            val from = graph.node(edge.fromId) ?: continue
            val to = graph.node(edge.toId) ?: continue
            if (edge.kind == TikiTransitGraph.EdgeKind.WALK && !TikiTransitGraph.isWalkEdgePlausible(from, to)) continue
            val pts = ArrayList<DoubleArray>(edge.curve.size + 2)
            pts.add(doubleArrayOf(from.x, from.y + 0.15, from.z))
            for (s in edge.curve) pts.add(doubleArrayOf(s.x, s.y + 0.2, s.z))
            pts.add(doubleArrayOf(to.x, to.y + 0.15, to.z))
            flats.add(Flat(edge.fromId, edge.toId, pts))
        }
        cachedLines = mergeChains(flats).map { simplifyPolyline(it, EPSILON) }
        cachedGraph = graph
        cachedEdgeCount = edges.size
        return cachedLines
    }

    /** Joins edges that meet at a node touched by exactly two edges into single polylines. */
    @JvmStatic
    fun mergeChains(edges: List<Flat>): List<List<DoubleArray>> {
        val degree = HashMap<Int, Int>()
        val at = HashMap<Int, MutableList<Int>>()
        for ((i, e) in edges.withIndex()) {
            for (n in intArrayOf(e.from, e.to)) {
                degree[n] = (degree[n] ?: 0) + 1
                at.getOrPut(n) { ArrayList(2) }.add(i)
            }
        }
        val used = BooleanArray(edges.size)
        val out = ArrayList<List<DoubleArray>>()

        fun walk(start: Int, rev: Boolean) {
            val first = edges[start]
            val line = ArrayList<DoubleArray>(if (rev) first.points.asReversed() else first.points)
            used[start] = true
            var end = if (rev) first.from else first.to
            while (degree[end] == 2) {
                val next = at[end]?.firstOrNull { !used[it] } ?: break
                used[next] = true
                val e = edges[next]
                line.addAll((if (e.from == end) e.points else e.points.asReversed()).drop(1))
                end = if (e.from == end) e.to else e.from
            }
            out.add(line)
        }
        // Chain ends first (a node that is not a plain pass-through), then any leftover loops.
        for (i in edges.indices) if (!used[i] && degree[edges[i].from] != 2) walk(i, false)
        for (i in edges.indices) if (!used[i] && degree[edges[i].to] != 2) walk(i, true)
        for (i in edges.indices) if (!used[i]) walk(i, false)
        return out
    }

    /** Douglas-Peucker: drops points closer than [eps] to the chord of their span; ends always stay. */
    @JvmStatic
    fun simplifyPolyline(points: List<DoubleArray>, eps: Double): List<DoubleArray> {
        if (points.size <= 2) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, points.size - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var far = -1
            var farD = eps
            for (i in a + 1 until b) {
                val d = segmentDistance(points[i], points[a], points[b])
                if (d > farD) {
                    farD = d
                    far = i
                }
            }
            if (far >= 0) {
                keep[far] = true
                stack.addLast(intArrayOf(a, far))
                stack.addLast(intArrayOf(far, b))
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun segmentDistance(p: DoubleArray, a: DoubleArray, b: DoubleArray): Double {
        val abx = b[0] - a[0]
        val aby = b[1] - a[1]
        val abz = b[2] - a[2]
        val len2 = abx * abx + aby * aby + abz * abz
        var t = if (len2 < 1.0E-12) 0.0 else ((p[0] - a[0]) * abx + (p[1] - a[1]) * aby + (p[2] - a[2]) * abz) / len2
        t = t.coerceIn(0.0, 1.0)
        val dx = p[0] - (a[0] + abx * t)
        val dy = p[1] - (a[1] + aby * t)
        val dz = p[2] - (a[2] + abz * t)
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
