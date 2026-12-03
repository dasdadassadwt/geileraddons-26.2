package geiler.addons.client.utility

import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Shared pure-math helpers used across macros, cosmetics, mining, and modules.
 * Free of Minecraft state so offline checks can exercise them directly.
 */
object ClientMath {
    const val FNV1A_OFFSET: Long = -3750763034362895579L
    const val FNV1A_PRIME: Long = 1099511628211L

    /** Wraps an angle in degrees to `[-180, 180]`. */
    @JvmStatic
    fun wrapDegrees(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    /** Wraps an angle in degrees to `[-180, 180]`. */
    @JvmStatic
    fun wrapDegrees(angle: Double): Double {
        var a = angle % 360.0
        if (a > 180.0) a -= 360.0
        if (a < -180.0) a += 360.0
        return a
    }

    /** Minecraft yaw in degrees pointing along `(dx, dz)` (`0` south, `90` west). */
    @JvmStatic
    fun yawTo(dx: Double, dz: Double): Double = Math.toDegrees(atan2(-dx, dz))

    /** Euclidean distance from 2D point `(px, pz)` to segment `(ax, az)-(bx, bz)`. */
    @JvmStatic
    fun segmentDistance2d(px: Double, pz: Double, ax: Double, az: Double, bx: Double, bz: Double): Double {
        val dx = bx - ax
        val dz = bz - az
        val len2 = dx * dx + dz * dz
        val t = if (len2 < 1e-9) 0.0 else (((px - ax) * dx + (pz - az) * dz) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), pz - (az + t * dz))
    }

    /** Uniform Catmull-Rom cubic spline evaluation at `t` in `[0, 1]`. */
    @JvmStatic
    fun catmullRom(a: Double, b: Double, c: Double, d: Double, t: Double): Double {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5 * ((2.0 * b) + (-a + c) * t + (2.0 * a - 5.0 * b + 4.0 * c - d) * t2 + (-a + 3.0 * b - 3.0 * c + d) * t3)
    }

    /** Float overload of [catmullRom]. */
    @JvmStatic
    fun catmullRom(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * ((2f * b) + (-a + c) * t + (2f * a - 5f * b + 4f * c - d) * t2 + (-a + 3f * b - 3f * c + d) * t3)
    }

    /** Player eye height above feet used by SkyBlock aim rays (swimming 0.4, sneaking 1.27, standing 1.62). */
    @JvmStatic
    fun eyeHeight(swimming: Boolean, sneaking: Boolean): Double = when {
        swimming -> 0.4
        sneaking -> 1.27
        else -> 1.62
    }

    /** One 64-bit FNV-1a mix step. */
    @JvmStatic
    fun fnv1aMix(hash: Long, value: Long): Long = (hash xor value) * FNV1A_PRIME
}
