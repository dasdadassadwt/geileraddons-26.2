package geiler.addons.client.macros.dojo

import geiler.addons.client.macros.navigation.EdgeGuard
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The arena floor as a set of standable columns (x, z), read once when a test starts
 * and kept current from block changes. Everything that walks asks it whether a spot has ground the margin all round it
 * ([safe]); no world reads happen here, so the checks can run it.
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
    fun safe(x: Double, z: Double, margin: Double): Boolean =
        has(floor(x).toInt(), floor(z).toInt()) && clearance(x, z, margin) >= margin

    /** How far the ground goes on every way round x, z, at most [limit]; 0 off the floor. */
    fun clearance(x: Double, z: Double, limit: Double): Double {
        val cx = floor(x).toInt()
        val cz = floor(z).toInt()
        if (!has(cx, cz)) return 0.0
        val r = ceil(limit).toInt() // a cell further off than this is at least limit away
        var nearest = limit
        for (dx in -r..r) for (dz in -r..r) {
            val mx = cx + dx
            val mz = cz + dz
            if (has(mx, mz)) continue
            val nx = x.coerceIn(mx.toDouble(), mx + 1.0)
            val nz = z.coerceIn(mz.toDouble(), mz + 1.0)
            nearest = minOf(nearest, hypot(x - nx, z - nz))
        }
        return nearest
    }

    /** Whether any cell is under the body of a player at x, z: the feet's middle may hang over an edge by almost half a body. */
    fun holdsBody(x: Double, z: Double): Boolean =
        has(floor(x - BODY).toInt(), floor(z - BODY).toInt()) || has(floor(x - BODY).toInt(), floor(z + BODY).toInt()) ||
            has(floor(x + BODY).toInt(), floor(z - BODY).toInt()) || has(floor(x + BODY).toInt(), floor(z + BODY).toInt())

    /** Whether a player at x, z moving (mx, mz) this tick and then sliding ends with the body on the floor, or further on than now. */
    fun slideStays(x: Double, z: Double, mx: Double, mz: Double): Boolean {
        val here = clearance(x, z, BODY)
        return doubleArrayOf(0.5, 1.0).all { share ->
            val reach = (1.0 + EdgeGuard.SLIDE_TICKS) * share
            val there = clearance(x + mx * reach, z + mz * reach, BODY)
            there >= BODY || there > here
        }
    }

    /** How far the floor goes on from x, z along the unit direction (ux, uz), up to [limit] blocks; 0 off the floor. */
    fun floorAlong(x: Double, z: Double, ux: Double, uz: Double, limit: Double): Double {
        var d = 0.0
        while (d < limit && has(floor(x + ux * d).toInt(), floor(z + uz * d).toInt())) d += 0.25
        return d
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

    /**
     * Drops every cell not joined (4-neighbour) to the piece of floor at x, z or beside it: the scan also reads whatever else stands
     * at the floor's height round the arena, which would move the [center] and the Tenacity ring. Without a piece there it keeps all.
     */
    fun keepPieceAt(x: Int, z: Int) {
        val start = (listOf(0 to 0) + NEIGHBOURS4).map { (dx, dz) -> key(x + dx, z + dz) }.firstOrNull { it in cells } ?: return
        val seen = hashSetOf(start)
        val queue = ArrayDeque<Long>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val k = queue.poll()
            for ((dx, dz) in NEIGHBOURS4) {
                val n = key(xOf(k) + dx, zOf(k) + dz)
                if (n in cells && seen.add(n)) queue.add(n)
            }
        }
        if (cells.retainAll(seen)) invalidate()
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
        /** Half the player's width. */
        const val BODY = 0.3

        private val NEIGHBOURS4 = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

        private fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
        private fun xOf(k: Long): Int = (k shr 32).toInt()
        private fun zOf(k: Long): Int = k.toInt()
    }
}
