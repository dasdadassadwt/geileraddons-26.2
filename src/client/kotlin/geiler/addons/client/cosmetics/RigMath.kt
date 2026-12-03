package geiler.addons.client.cosmetics

import kotlin.math.PI
import kotlin.math.floor

/** Shared numeric helpers for cosmetic rigs and body-shape geometry. */
object RigMath {
    const val TAU: Float = (PI * 2.0).toFloat()

    /** Fractional part in `[0, 1)`. */
    @JvmStatic
    fun fract(value: Float): Float = value - floor(value)

    /** Time into the repeating window of [period] that [local] falls in (callers offset [local] per player). */
    @JvmStatic
    fun periodicTime(local: Float, period: Float): Float = local - floor(local / period) * period

    /** Hermite smoothstep `3t^2 - 2t^3` for `t` in `[0, 1]`. */
    @JvmStatic
    fun smooth(t: Float): Float {
        val u = t.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    /** Deterministic phase in `[0, TAU)` derived from an entity seed. */
    @JvmStatic
    fun seedPhase(seed: Int): Float = ((seed * 31) and 0xFF) / 255f * TAU

    /** Cross product of quad diagonals `(c - a) x (d - b)` written into [out] (length >= 3). */
    @JvmStatic
    fun crossDiagonals(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        out: FloatArray = FloatArray(3),
    ): FloatArray {
        out[0] = (cy - ay) * (dz - bz) - (cz - az) * (dy - by)
        out[1] = (cz - az) * (dx - bx) - (cx - ax) * (dz - bz)
        out[2] = (cx - ax) * (dy - by) - (cy - ay) * (dx - bx)
        return out
    }

    /** Cross product of quad diagonals for 4-corner `[x, y, z, ...]` arrays. */
    @JvmStatic
    fun crossDiagonals(corners: Array<FloatArray>, out: FloatArray = FloatArray(3)): FloatArray =
        crossDiagonals(
            corners[0][0], corners[0][1], corners[0][2],
            corners[1][0], corners[1][1], corners[1][2],
            corners[2][0], corners[2][1], corners[2][2],
            corners[3][0], corners[3][1], corners[3][2],
            out,
        )
}
