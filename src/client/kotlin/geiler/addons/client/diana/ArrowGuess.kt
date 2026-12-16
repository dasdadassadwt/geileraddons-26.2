package geiler.addons.client.diana

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * The dust arrow a dug burrow shows toward the next one (facts from SkyHanni PR #4916 by SidOfThe7Cs, as ported in SBO
 * `ArrowGuessBurrow`): 20 shaft particles 0.1 apart starting 2 blocks above the dug block, two head particles 0.08
 * from the neck. Its colour gives the distance band. Pure state; times are milliseconds.
 */
class ArrowGuess {
    /** Starts at the centre of the dug block and points along the arrow. */
    class Ray(val ox: Double, val oy: Double, val oz: Double, val dx: Double, val dy: Double, val dz: Double)

    private class Clicked(val x: Int, val y: Int, val z: Int, val atMs: Long) {
        val particles = ArrayList<DoubleArray>()
    }

    private val clicked = ArrayList<Clicked>()

    /** The player hit or dug (x, y, z); an arrow may start above it for [CLICK_WINDOW_MS]. */
    fun onClickedBlock(x: Int, y: Int, z: Int, nowMs: Long) {
        clicked.removeIf { it.x == x && it.y == y && it.z == z }
        clicked.add(Clicked(x, y, z, nowMs))
    }

    /** An arrow dust particle; returns the arrow once its shaft and head are complete. */
    fun onDust(x: Double, y: Double, z: Double, nowMs: Long): Ray? {
        clicked.removeIf { nowMs - it.atMs > CLICK_WINDOW_MS }
        for (c in clicked) {
            val sx = c.x + 0.5
            val sy = c.y + 2.0
            val sz = c.z + 0.5
            if (dist(x, y, z, sx, sy, sz) > SHAFT_STEP * (SHAFT_LENGTH - 1) + TOLERANCE) continue
            if (c.particles.any { dist(it[0], it[1], it[2], x, y, z) == 0.0 }) continue
            c.particles.add(doubleArrayOf(x, y, z))
            val ray = detect(sx, sy, sz, c.particles) ?: continue
            c.particles.clear()
            return ray
        }
        return null
    }

    fun clear() = clicked.clear()

    private fun detect(sx: Double, sy: Double, sz: Double, particles: List<DoubleArray>): Ray? {
        if (particles.size < SHAFT_LENGTH) return null
        val tipDistance = SHAFT_STEP * (SHAFT_LENGTH - 1)
        for (tip in particles) {
            val d = dist(tip[0], tip[1], tip[2], sx, sy, sz)
            if (abs(d - tipDistance) > TOLERANCE) continue
            val dx = (tip[0] - sx) / d
            val dy = (tip[1] - sy) / d
            val dz = (tip[2] - sz) / d
            val shaft = (0 until SHAFT_LENGTH).all { i ->
                val px = sx + dx * SHAFT_STEP * i
                val py = sy + dy * SHAFT_STEP * i
                val pz = sz + dz * SHAFT_STEP * i
                particles.any { dist(it[0], it[1], it[2], px, py, pz) <= TOLERANCE }
            }
            if (!shaft) continue
            val nx = sx + dx * SHAFT_STEP * (SHAFT_LENGTH - 2)
            val ny = sy + dy * SHAFT_STEP * (SHAFT_LENGTH - 2)
            val nz = sz + dz * SHAFT_STEP * (SHAFT_LENGTH - 2)
            val head = particles.count { abs(dist(it[0], it[1], it[2], nx, ny, nz) - HEAD_OFFSET) <= TOLERANCE }
            if (head >= 2) return Ray(sx, sy - 1.5, sz, dx, dy, dz)
        }
        return null
    }

    companion object {
        private const val SHAFT_LENGTH = 20
        private const val SHAFT_STEP = 0.1
        private const val HEAD_OFFSET = 0.08
        private const val TOLERANCE = 0.005
        private const val CLICK_WINDOW_MS = 4_000L

        /** A block is on the arrow when its centre is this close per block of distance (float rounding). */
        private const val MAX_LINE_ERROR = 0.00001

        // Hub bounds where burrows can be: min exclusive, max inclusive (SBO, measured Nov/Dec 2026).
        private const val MIN_X = -282.0
        private const val MIN_Y = 70.0
        private const val MIN_Z = -207.0
        private const val MAX_X = 204.0
        private const val MAX_Y = 101.0
        private const val MAX_Z = 193.0

        /** The distance band in blocks for the arrow colour carried in the particle's offsets, or null. */
        @JvmStatic
        fun band(r: Float, g: Float, b: Float): IntArray? = when {
            r == 0f && g == 128f && b == 0f -> intArrayOf(0, 117)
            r == 255f && g == 255f && b == 0f -> intArrayOf(112, 282)
            r == 255f && g == 0f && b == 0f -> intArrayOf(281, 600)
            else -> null
        }

        fun inHub(x: Double, y: Double, z: Double): Boolean =
            x > MIN_X && x <= MAX_X && y > MIN_Y && y <= MAX_Y && z > MIN_Z && z <= MAX_Z

        /**
         * The blocks [canHold] accepts whose centre lies on [ray] within [band] blocks, nearest first. The first is the
         * guess, the rest are sub-guesses.
         */
        @JvmStatic
        fun solve(ray: Ray, band: IntArray, canHold: BlockTest): List<IntArray> {
            val out = ArrayList<IntArray>()
            if (!inHub(ray.ox, ray.oy, ray.oz)) return out
            // Step along the axis the arrow moves most on, one block centre at a time.
            val ax = abs(ray.dx)
            val ay = abs(ray.dy)
            val az = abs(ray.dz)
            val axis = if (ax >= ay && ax >= az) 0 else if (az >= ay) 2 else 1
            val step = when (axis) { 0 -> ray.dx; 1 -> ray.dy; else -> ray.dz }
            val perStep = 1.0 / abs(step)
            var t = perStep
            while (t <= band[1] + 1.0) {
                val px = ray.ox + ray.dx * t
                val py = ray.oy + ray.dy * t
                val pz = ray.oz + ray.dz * t
                if (!inHub(px, py, pz)) break
                if (t >= band[0]) {
                    for (dy in -1..1) {
                        val bx = floor(px).toInt()
                        val by = floor(py).toInt() + dy
                        val bz = floor(pz).toInt()
                        val cx = bx + 0.5 - ray.ox
                        val cy = by + 0.5 - ray.oy
                        val cz = bz + 0.5 - ray.oz
                        val along = cx * ray.dx + cy * ray.dy + cz * ray.dz
                        if (along < band[0] || along > band[1]) continue
                        val off = sqrt(maxOf(0.0, cx * cx + cy * cy + cz * cz - along * along))
                        if (off > along * MAX_LINE_ERROR) continue
                        if (!canHold.holds(bx, by, bz)) continue
                        if (out.none { it[0] == bx && it[1] == by && it[2] == bz }) out.add(intArrayOf(bx, by, bz))
                    }
                }
                t += perStep
            }
            return out
        }

        private fun dist(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double): Double {
            val x = ax - bx
            val y = ay - by
            val z = az - bz
            return sqrt(x * x + y * y + z * z)
        }
    }
}
