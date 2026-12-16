package geiler.addons.client.diana

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Whether a burrow can be on a block. */
fun interface BlockTest {
    fun holds(x: Int, y: Int, z: Int): Boolean
}

/**
 * The spade's Dripping Lava trail is a cubic Bezier curve (facts measured by SBO `SpadeCurve`): P0 is the first
 * particle, P1 = P0 + 4 look + 3 up, P2 = P3 + 3 up, P3 the top centre of the burrow. Particle i sits at t = i / n with
 * n = curve length / 1.8875, the length taken over 19 straight pieces. Only P3 is unknown, so from the second particle
 * a block either fits within float rounding or it does not.
 */
class SpadeCurve(private val p0: DoubleArray, look: DoubleArray) {
    private val p1 = doubleArrayOf(p0[0] + 4 * look[0], p0[1] + 4 * look[1] + 3, p0[2] + 4 * look[2])

    // Each piece is (pieceX, pieceY, pieceZ) + pieceEnd * P3.
    private val pieceX = DoubleArray(PIECES)
    private val pieceY = DoubleArray(PIECES)
    private val pieceZ = DoubleArray(PIECES)
    private val pieceEnd = DoubleArray(PIECES)
    private val base = DoubleArray(4)
    private val distanceToSteps: Double
    private val lengthBoundSlack: Double

    init {
        var lx = 0.0
        var ly = 0.0
        var lz = 0.0
        var le = 0.0
        for (i in 0..PIECES) {
            weigh(i * PIECE_T)
            if (i > 0) {
                pieceX[i - 1] = base[0] - lx
                pieceY[i - 1] = base[1] - ly
                pieceZ[i - 1] = base[2] - lz
                pieceEnd[i - 1] = base[3] - le
            }
            lx = base[0]; ly = base[1]; lz = base[2]; le = base[3]
        }
        distanceToSteps = pieceEnd.sum() / STEP_LENGTH
        lengthBoundSlack = stepCount(p0[0], p0[1], p0[2]) + N_SLACK + 0.002
    }

    /**
     * The block that fits [points] (the first particle on) best: one [canHold] accepts unless only another fits within
     * [MAX_ERROR]. Null when no candidate end exists.
     */
    fun solve(points: List<DoubleArray>, canHold: BlockTest): IntArray? {
        var best: IntArray? = null
        var bestError = Double.MAX_VALUE
        var any: IntArray? = null
        var anyError = Double.MAX_VALUE
        for (end in ends(points)) {
            val cx = floor(end[0]).toInt()
            val cy = (end[1] - 1).roundToInt()
            val cz = floor(end[2]).toInt()
            for (dx in -PICK_SIDE..PICK_SIDE) for (dz in -PICK_SIDE..PICK_SIDE) for (dy in -PICK_UP..PICK_UP) {
                val x = cx + dx
                val y = cy + dy
                val z = cz + dz
                val e = error(points, x, y, z)
                if (e < anyError) {
                    anyError = e
                    any = intArrayOf(x, y, z)
                }
                if (e < bestError && canHold.holds(x, y, z)) {
                    bestError = e
                    best = intArrayOf(x, y, z)
                }
            }
        }
        lastError = if (best != null && bestError <= MAX_ERROR) bestError else if (anyError <= MAX_ERROR) anyError else bestError
        if (best != null && bestError <= MAX_ERROR) return best
        return if (anyError <= MAX_ERROR) any else best
    }

    /** The error of the last [solve]'s answer; at most [MAX_ERROR] means it fits exactly. */
    var lastError = Double.MAX_VALUE
        private set

    fun fits(points: List<DoubleArray>, block: IntArray): Boolean = error(points, block[0], block[1], block[2]) <= MAX_ERROR

    /** How far the particle farthest off the curve is, with the burrow on (x, y, z). */
    private fun error(points: List<DoubleArray>, bx: Int, by: Int, bz: Int): Double {
        val x = bx + 0.5
        val y = by + 1.0
        val z = bz + 0.5
        val n = stepCount(x, y, z)
        if (n < points.size - 1) return Double.MAX_VALUE
        var worst = 0.0
        for (i in 1 until points.size) {
            weigh(i / n)
            val p = points[i]
            val dx = base[0] + base[3] * x - p[0]
            val dy = base[1] + base[3] * y - p[1]
            val dz = base[2] + base[3] * z - p[2]
            worst = max(worst, dx * dx + dy * dy + dz * dz)
        }
        return sqrt(worst)
    }

    /** Candidate ends: for a fixed step count the end is linear in the particles; keep those close to their count. */
    private fun ends(points: List<DoubleArray>): List<DoubleArray> {
        val ends = ArrayList<DoubleArray>()
        var end: DoubleArray? = null
        var off = Double.MAX_VALUE
        var offBefore = Double.MAX_VALUE
        val size = points.size
        val first = ceil((max(N_MIN, size - 1.0) - N_MIN) / N_STEP).toInt()
        for (k in first until N_COUNT) {
            val n = N_MIN + k * N_STEP
            var x = 0.0
            var y = 0.0
            var z = 0.0
            var weight = 0.0
            for (i in 1 until size) {
                weigh(i / n)
                val p = points[i]
                val w = base[3]
                x += w * (p[0] - base[0])
                y += w * (p[1] - base[1])
                z += w * (p[2] - base[2])
                weight += w * w
            }
            x /= weight
            y /= weight
            z /= weight
            val offNow = stepCountError(x, y, z, n)
            if (off < N_SLACK && off <= offBefore && off <= offNow) end?.let(ends::add)
            offBefore = off
            off = offNow
            if (off < N_SLACK) end = doubleArrayOf(x, y, z)
        }
        if (off < N_SLACK && off <= offBefore) end?.let(ends::add)
        return ends
    }

    private fun stepCountError(x: Double, y: Double, z: Double, n: Double): Double {
        val dx = x - p0[0]
        val dy = y - p0[1]
        val dz = z - p0[2]
        // The curve's length differs from the straight one by at most its length with the end at P0: skip far-off counts cheaply.
        val straight = sqrt(dx * dx + dy * dy + dz * dz) * distanceToSteps
        if (abs(straight - n) > lengthBoundSlack) return Double.POSITIVE_INFINITY
        return abs(stepCount(x, y, z) - n)
    }

    private fun stepCount(x: Double, y: Double, z: Double): Double {
        var length = 0.0
        for (i in 0 until PIECES) {
            val dx = pieceX[i] + pieceEnd[i] * x
            val dy = pieceY[i] + pieceEnd[i] * y
            val dz = pieceZ[i] + pieceEnd[i] * z
            length += sqrt(dx * dx + dy * dy + dz * dz)
        }
        return length / STEP_LENGTH
    }

    /** Sets [base] to the curve point at [t] without P3 (x, y, z) and P3's weight. */
    private fun weigh(t: Double) {
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        base[0] = a * p0[0] + b * p1[0]
        base[1] = a * p0[1] + b * p1[1] + 3 * c
        base[2] = a * p0[2] + b * p1[2]
        base[3] = c + t * t * t
    }

    companion object {
        /** Particles are off by float rounding only; at most 0.00005 was measured. */
        const val MAX_ERROR = 0.0001
        private const val STEP_LENGTH = 1.8875
        private const val PIECES = 19
        private const val PIECE_T = 0.05
        private const val PICK_SIDE = 3
        private const val PICK_UP = 2
        private const val N_MIN = 1.0
        private const val N_STEP = 0.02
        private const val N_COUNT = 12951
        private const val N_SLACK = 0.1
    }
}
