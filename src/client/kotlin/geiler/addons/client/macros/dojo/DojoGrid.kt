package geiler.addons.client.macros.dojo

import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The Dojo's specialised pathfinding area: the arena floor as a set of standable columns (x, z), read once when a test starts
 * and kept current from block changes. Everything that walks asks it whether a spot has ground the margin all round it
 * ([safe]) and routes over it ([route]); no world reads happen here, so the checks can run it.
 */
class DojoGrid {
    private val cells = HashSet<Long>()
    private var edgeCache: HashMap<Long, Int>? = null
    private var centerCache: DoubleArray? = null

    fun add(x: Int, z: Int) {
        if (cells.add(key(x, z))) invalidate()
    }

    fun remove(x: Int, z: Int) {
        if (cells.remove(key(x, z))) invalidate()
    }

    fun has(x: Int, z: Int): Boolean = key(x, z) in cells

    fun size(): Int = cells.size

    fun isEmpty(): Boolean = cells.isEmpty()

    /** Each cell as (x, z). */
    fun forEach(action: (Int, Int) -> Unit) {
        for (k in cells) action(xOf(k), zOf(k))
    }

    /** Steps (4-neighbour) from the cell to the nearest missing cell: 0 outside, 1 on the rim. */
    fun edgeDistance(x: Int, z: Int): Int {
        if (!has(x, z)) return 0
        return edges()[key(x, z)] ?: 0
    }

    private fun edges(): HashMap<Long, Int> {
        edgeCache?.let { return it }
        val distance = HashMap<Long, Int>(cells.size * 2)
        val queue = ArrayDeque<Long>()
        for (k in cells) {
            val x = xOf(k)
            val z = zOf(k)
            if (NEIGHBOURS4.any { (dx, dz) -> !has(x + dx, z + dz) }) {
                distance[k] = 1
                queue.add(k)
            }
        }
        while (queue.isNotEmpty()) {
            val k = queue.poll()
            val d = distance[k]!!
            for ((dx, dz) in NEIGHBOURS4) {
                val n = key(xOf(k) + dx, zOf(k) + dz)
                if (n in cells && n !in distance) {
                    distance[n] = d + 1
                    queue.add(n)
                }
            }
        }
        edgeCache = distance
        return distance
    }

    /** Whether a player at x, z stands on a cell with ground at least [margin] blocks every way round. */
    fun safe(x: Double, z: Double, margin: Double): Boolean {
        val cx = floor(x).toInt()
        val cz = floor(z).toInt()
        if (!has(cx, cz)) return false
        val r = ceil(margin).toInt() + 1
        for (dx in -r..r) for (dz in -r..r) {
            val mx = cx + dx
            val mz = cz + dz
            if (has(mx, mz)) continue
            val nx = x.coerceIn(mx.toDouble(), mx + 1.0)
            val nz = z.coerceIn(mz.toDouble(), mz + 1.0)
            if (hypot(x - nx, z - nz) < margin) return false
        }
        return true
    }

    /** The farthest point on the walk from a to b that is still [safe] with [margin] all the way there; null when a is not. */
    fun safeAlong(ax: Double, az: Double, bx: Double, bz: Double, margin: Double): DoubleArray? {
        if (!safe(ax, az, margin)) return null
        val steps = (hypot(bx - ax, bz - az) / 0.25).toInt().coerceAtLeast(1)
        var lastX = ax
        var lastZ = az
        for (i in 1..steps) {
            val t = i.toDouble() / steps
            val x = ax + (bx - ax) * t
            val z = az + (bz - az) * t
            if (!safe(x, z, margin)) break
            lastX = x
            lastZ = z
        }
        return doubleArrayOf(lastX, lastZ)
    }

    /** The middle of the nearest missing cell to x, z and its distance, searched up to [limit] blocks; null when none. */
    fun nearestEdge(x: Double, z: Double, limit: Int): DoubleArray? {
        val cx = floor(x).toInt()
        val cz = floor(z).toInt()
        var best: DoubleArray? = null
        for (dx in -limit..limit) for (dz in -limit..limit) {
            if (has(cx + dx, cz + dz)) continue
            val mx = cx + dx + 0.5
            val mz = cz + dz + 0.5
            val d = hypot(mx - x, mz - z)
            if (best == null || d < best[2]) best = doubleArrayOf(mx, mz, d)
        }
        return best
    }

    /**
     * A shortest 8-neighbour route of cells from one cell to another over cells at least [minEdge] from the rim (the start and
     * the goal are exempt), never cutting a corner past a missing cell; null when there is none. Excludes the start.
     */
    fun route(fromX: Int, fromZ: Int, toX: Int, toZ: Int, minEdge: Int): List<IntArray>? {
        val start = key(fromX, fromZ)
        val goal = key(toX, toZ)
        if (!has(toX, toZ)) return null
        if (start == goal) return emptyList()
        val parent = HashMap<Long, Long>()
        parent[start] = start
        val queue = ArrayDeque<Long>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val k = queue.poll()
            if (k == goal) break
            val x = xOf(k)
            val z = zOf(k)
            for ((dx, dz) in NEIGHBOURS8) {
                val nx = x + dx
                val nz = z + dz
                val n = key(nx, nz)
                if (n in parent || !has(nx, nz)) continue
                if (dx != 0 && dz != 0 && (!has(x + dx, z) || !has(x, z + dz))) continue
                if (n != goal && edgeDistance(nx, nz) < minEdge) continue
                parent[n] = k
                queue.add(n)
            }
        }
        if (goal !in parent) return null
        val out = ArrayList<IntArray>()
        var k = goal
        while (k != start) {
            out.add(intArrayOf(xOf(k), zOf(k)))
            k = parent[k]!!
        }
        out.reverse()
        return out
    }

    /** Cell count of the biggest 4-connected piece of floor. */
    fun largestComponentSize(): Int {
        val seen = HashSet<Long>()
        var best = 0
        for (k in cells) {
            if (k in seen) continue
            var size = 0
            val queue = ArrayDeque<Long>()
            queue.add(k)
            seen.add(k)
            while (queue.isNotEmpty()) {
                val c = queue.poll()
                size++
                for ((dx, dz) in NEIGHBOURS4) {
                    val n = key(xOf(c) + dx, zOf(c) + dz)
                    if (n in cells && seen.add(n)) queue.add(n)
                }
            }
            best = maxOf(best, size)
        }
        return best
    }

    private fun invalidate() {
        edgeCache = null
        centerCache = null
    }

    /** The mean of the cell middles, as (x, z); computed once per change of the cells, so callers must not modify it. */
    fun center(): DoubleArray {
        centerCache?.let { return it }
        var sx = 0.0
        var sz = 0.0
        forEach { x, z -> sx += x + 0.5; sz += z + 0.5 }
        val n = maxOf(1, cells.size)
        return doubleArrayOf(sx / n, sz / n).also { centerCache = it }
    }

    companion object {
        private val NEIGHBOURS4 = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        private val NEIGHBOURS8 = NEIGHBOURS4 + listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)

        private fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
        private fun xOf(k: Long): Int = (k shr 32).toInt()
        private fun zOf(k: Long): Int = k.toInt()
    }
}
