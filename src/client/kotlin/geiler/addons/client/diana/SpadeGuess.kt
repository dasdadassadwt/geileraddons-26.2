package geiler.addons.client.diana

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One spade use's guess from its Dripping Lava trail (rules from SBO `PreciseGuessBurrow`): [SpadeCurve] gives the
 * exact block from 2 particles; a trail of [FULL_TRAIL]+ with no exact fit falls back to a cubic fit of the particles
 * extrapolated with the spade pitch rule. Times are milliseconds; pure state for the offline checks.
 */
class SpadeGuess {
    private val points = ArrayList<DoubleArray>()
    private var usedAtMs = Long.MIN_VALUE / 2
    private var lastPointMs = Long.MIN_VALUE / 2
    private var eye: DoubleArray? = null
    private var look: DoubleArray? = null
    private var curve: SpadeCurve? = null

    /** The current guess, null before one. */
    var guess: IntArray? = null
        private set

    /** Whether [guess] fits the curve exactly. */
    var exact = false
        private set

    /** The spade was used with the eyes at (ex, ey, ez) looking along (lx, ly, lz). */
    fun onUse(ex: Double, ey: Double, ez: Double, lx: Double, ly: Double, lz: Double, nowMs: Long) {
        points.clear()
        usedAtMs = nowMs
        eye = doubleArrayOf(ex, ey, ez)
        look = doubleArrayOf(lx, ly, lz)
        curve = null
        guess = null
        exact = false
    }

    /** A trail particle (Dripping Lava, count 2, speed -0.5); returns the guess when it changed, else null. */
    fun onTrailParticle(x: Double, y: Double, z: Double, nowMs: Long, canHold: BlockTest): IntArray? {
        if (eye == null || nowMs - usedAtMs > SPADE_WINDOW_MS) return null
        if (points.isNotEmpty()) {
            val last = points.last()
            val d = dist(last[0], last[1], last[2], x, y, z)
            if (d > 3 || d == 0.0 || nowMs - lastPointMs > POINT_GAP_MS) return null
        }
        points.add(doubleArrayOf(x, y, z))
        lastPointMs = nowMs
        if (points.size < 2) return null
        val next = when {
            points.size < FULL_TRAIL -> earlyGuess(canHold)
            guess == null || !exact -> fullTrailGuess(canHold)
            else -> null
        } ?: return null
        if (guess?.contentEquals(next) == true) return null
        guess = next
        return next
    }

    fun clear() {
        points.clear()
        eye = null
        curve = null
        guess = null
        exact = false
    }

    private fun earlyGuess(canHold: BlockTest): IntArray? {
        val known = curve
        val old = guess
        if (known != null && old != null && exact && known.fits(points, old)) return old
        val c = known ?: SpadeCurve(points[0], lookAtFirst()).also { curve = it }
        val found = c.solve(points, canHold)
        exact = found != null && c.lastError <= SpadeCurve.MAX_ERROR
        return found
    }

    /** The look the server used: the first particle is 1 block from the eyes along it, unless a teleport moved them. */
    private fun lookAtFirst(): DoubleArray {
        val p0 = points[0]
        val e = eye!!
        val d = dist(p0[0], p0[1], p0[2], e[0], e[1], e[2])
        if (kotlin.math.abs(d - 1.0) < EYE_ERROR) return doubleArrayOf((p0[0] - e[0]) / d, (p0[1] - e[1]) / d, (p0[2] - e[2]) / d)
        return look!!
    }

    private fun fullTrailGuess(canHold: BlockTest): IntArray? {
        val end = extrapolate() ?: return null
        val bx = floor(end[0]).toInt()
        val by = floor(end[1] - 0.5).toInt()
        val bz = floor(end[2]).toInt()
        if (canHold.holds(bx, by, bz)) return intArrayOf(bx, by, bz)
        var best: IntArray? = null
        var bestSq = Double.MAX_VALUE
        for (dx in -1..1) for (dz in -1..1) for (dy in -1..1) {
            if (!canHold.holds(bx + dx, by + dy, bz + dz)) continue
            val sq = sq(bx + dx + 0.5 - end[0]) + sq(by + dy + 1.0 - end[1]) + sq(bz + dz + 0.5 - end[2])
            if (sq < bestSq) {
                bestSq = sq
                best = intArrayOf(bx + dx, by + dy, bz + dz)
            }
        }
        return best ?: intArrayOf(bx, by, bz)
    }

    /** Cubic least-squares fit of each axis over the particle index, extrapolated past the trail by the pitch rule. */
    private fun extrapolate(): DoubleArray? {
        if (points.size < 4) return null
        val cx = cubicFit(0) ?: return null
        val cy = cubicFit(1) ?: return null
        val cz = cubicFit(2) ?: return null
        val dx = cx[1]
        val dy = cy[1]
        val dz = cz[1]
        val pitch = pitchFromDerivative(dx, dy, dz)
        val control = sqrt(24 * sin(pitch - PI) + 25)
        val t = 3 * control / sqrt(dx * dx + dy * dy + dz * dz)
        return doubleArrayOf(poly(cx, t), poly(cy, t), poly(cz, t))
    }

    private fun cubicFit(axis: Int): DoubleArray? {
        val m = Array(4) { DoubleArray(5) }
        for ((i, p) in points.withIndex()) {
            val x = i.toDouble()
            val pow = doubleArrayOf(1.0, x, x * x, x * x * x)
            for (r in 0..3) {
                for (c in 0..3) m[r][c] += pow[r] * pow[c]
                m[r][4] += pow[r] * p[axis]
            }
        }
        for (col in 0..3) {
            var pivot = col
            for (r in col + 1..3) if (kotlin.math.abs(m[r][col]) > kotlin.math.abs(m[pivot][col])) pivot = r
            if (kotlin.math.abs(m[pivot][col]) < 1e-12) return null
            val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
            for (r in 0..3) if (r != col) {
                val f = m[r][col] / m[col][col]
                for (c in col..4) m[r][c] -= f * m[col][c]
            }
        }
        return DoubleArray(4) { m[it][4] / m[it][it] }
    }

    private fun pitchFromDerivative(x: Double, y: Double, z: Double): Double {
        val target = -atan2(y, sqrt(x * x + z * z))
        var guessPitch = target
        var lo = -PI / 2
        var hi = PI / 2
        repeat(100) {
            val result = atan2(sin(guessPitch) - 0.75, cos(guessPitch))
            if (result == target) return guessPitch
            if (result < target) lo = guessPitch else hi = guessPitch
            guessPitch = (lo + hi) / 2
        }
        return guessPitch
    }

    companion object {
        private const val SPADE_WINDOW_MS = 3_000L
        private const val POINT_GAP_MS = 300L
        private const val FULL_TRAIL = 10
        private const val EYE_ERROR = 0.001

        private fun poly(c: DoubleArray, t: Double): Double = c[0] + t * (c[1] + t * (c[2] + t * c[3]))
        private fun sq(v: Double) = v * v
        private fun dist(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double) =
            sqrt(sq(ax - bx) + sq(ay - by) + sq(az - bz))
    }
}
