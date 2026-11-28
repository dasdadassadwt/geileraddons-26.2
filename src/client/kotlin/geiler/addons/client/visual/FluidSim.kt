package geiler.addons.client.visual

import kotlin.math.max
import kotlin.math.min

/**
 * A small 2D stable-fluids solver (Jos Stam, "Real-Time Fluid Dynamics for Games", 2003) for the Fluid main menu
 * scene: semi-Lagrangian advection, a Gauss-Seidel pressure projection and three coloured dye channels that fade
 * slowly. Cells are [width] x [height] plus a one-cell wall border. Not thread-safe; the render thread owns it.
 */
class FluidSim(val width: Int, val height: Int) {
    private val stride = width + 2
    private val size = stride * (height + 2)
    private val u = FloatArray(size)
    private val v = FloatArray(size)
    private val uPrev = FloatArray(size)
    private val vPrev = FloatArray(size)
    private val pressure = FloatArray(size)
    private val divergence = FloatArray(size)
    /** Dye per channel (red, green, blue), 0 to about 1. */
    @JvmField
    val dye = Array(3) { FloatArray(size) }
    private val dyeTmp = FloatArray(size)

    fun index(x: Int, y: Int): Int = x + y * stride

    fun velocityX(x: Int, y: Int): Float = u[index(x, y)]
    fun velocityY(x: Int, y: Int): Float = v[index(x, y)]

    /** Pushes the fluid at cell ([cx], [cy]) by ([fx], [fy]) cells per second and adds [r], [g], [b] dye, in a soft disc. */
    fun splat(cx: Float, cy: Float, fx: Float, fy: Float, r: Float, g: Float, b: Float, radius: Float) {
        val rad = max(radius, 0.5f)
        val x0 = max(1, (cx - rad * 2).toInt())
        val x1 = min(width, (cx + rad * 2).toInt() + 1)
        val y0 = max(1, (cy - rad * 2).toInt())
        val y1 = min(height, (cy + rad * 2).toInt() + 1)
        for (y in y0..y1) for (x in x0..x1) {
            val dx = x - cx
            val dy = y - cy
            val w = kotlin.math.exp(-(dx * dx + dy * dy) / (rad * rad))
            if (w < 0.01f) continue
            val i = index(x, y)
            u[i] += fx * w
            v[i] += fy * w
            dye[0][i] = min(1.5f, dye[0][i] + r * w)
            dye[1][i] = min(1.5f, dye[1][i] + g * w)
            dye[2][i] = min(1.5f, dye[2][i] + b * w)
        }
    }

    /** Advances the fluid by [dt] seconds; [fade] is the share of dye kept per second. */
    fun step(dt: Float, fade: Float = 0.6f, iterations: Int = 16) {
        val t = dt.coerceIn(0f, 0.1f)
        if (t <= 0f) return
        u.copyInto(uPrev)
        v.copyInto(vPrev)
        advect(u, uPrev, uPrev, vPrev, t, WALL_X)
        advect(v, vPrev, uPrev, vPrev, t, WALL_Y)
        project(iterations)
        val keep = Math.pow(fade.toDouble().coerceIn(0.0, 1.0), t.toDouble()).toFloat()
        for (channel in dye) {
            channel.copyInto(dyeTmp)
            advect(channel, dyeTmp, u, v, t, WALL_NONE)
            for (i in channel.indices) channel[i] *= keep
        }
    }

    /** Largest absolute velocity divergence over the inner cells; small after a step. */
    fun maxDivergence(): Float {
        var worst = 0f
        for (y in 1..height) for (x in 1..width) {
            val d = (u[index(x + 1, y)] - u[index(x - 1, y)] + v[index(x, y + 1)] - v[index(x, y - 1)]) * 0.5f
            worst = max(worst, kotlin.math.abs(d))
        }
        return worst
    }

    private fun advect(dst: FloatArray, src: FloatArray, velX: FloatArray, velY: FloatArray, dt: Float, wall: Int) {
        for (y in 1..height) for (x in 1..width) {
            val i = index(x, y)
            val px = (x - dt * velX[i]).coerceIn(0.5f, width + 0.5f)
            val py = (y - dt * velY[i]).coerceIn(0.5f, height + 0.5f)
            val ix = px.toInt()
            val iy = py.toInt()
            val fx = px - ix
            val fy = py - iy
            val a = src[index(ix, iy)]
            val b = src[index(ix + 1, iy)]
            val c = src[index(ix, iy + 1)]
            val d = src[index(ix + 1, iy + 1)]
            dst[i] = (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy
        }
        bounds(dst, wall)
    }

    private fun project(iterations: Int) {
        for (y in 1..height) for (x in 1..width) {
            val i = index(x, y)
            divergence[i] = -0.5f * (u[index(x + 1, y)] - u[index(x - 1, y)] + v[index(x, y + 1)] - v[index(x, y - 1)])
            pressure[i] = 0f
        }
        bounds(divergence, WALL_NONE)
        bounds(pressure, WALL_NONE)
        repeat(iterations.coerceIn(1, 64)) {
            for (y in 1..height) for (x in 1..width) {
                val i = index(x, y)
                pressure[i] = (divergence[i] + pressure[index(x - 1, y)] + pressure[index(x + 1, y)] +
                    pressure[index(x, y - 1)] + pressure[index(x, y + 1)]) / 4f
            }
            bounds(pressure, WALL_NONE)
        }
        for (y in 1..height) for (x in 1..width) {
            val i = index(x, y)
            u[i] -= 0.5f * (pressure[index(x + 1, y)] - pressure[index(x - 1, y)])
            v[i] -= 0.5f * (pressure[index(x, y + 1)] - pressure[index(x, y - 1)])
        }
        bounds(u, WALL_X)
        bounds(v, WALL_Y)
    }

    /** Walls: the velocity across a wall is mirrored to zero; everything else is copied to the border. */
    private fun bounds(field: FloatArray, wall: Int) {
        for (y in 1..height) {
            field[index(0, y)] = if (wall == WALL_X) -field[index(1, y)] else field[index(1, y)]
            field[index(width + 1, y)] = if (wall == WALL_X) -field[index(width, y)] else field[index(width, y)]
        }
        for (x in 1..width) {
            field[index(x, 0)] = if (wall == WALL_Y) -field[index(x, 1)] else field[index(x, 1)]
            field[index(x, height + 1)] = if (wall == WALL_Y) -field[index(x, height)] else field[index(x, height)]
        }
        field[index(0, 0)] = 0.5f * (field[index(1, 0)] + field[index(0, 1)])
        field[index(0, height + 1)] = 0.5f * (field[index(1, height + 1)] + field[index(0, height)])
        field[index(width + 1, 0)] = 0.5f * (field[index(width, 0)] + field[index(width + 1, 1)])
        field[index(width + 1, height + 1)] = 0.5f * (field[index(width, height + 1)] + field[index(width + 1, height)])
    }

    companion object {
        private const val WALL_NONE = 0
        private const val WALL_X = 1
        private const val WALL_Y = 2
    }
}
