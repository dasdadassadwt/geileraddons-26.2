package geiler.addons.client.macros.dojo

import kotlin.math.cos
import kotlin.math.sin

/**
 * A fully drawn bow's arrow, as the game moves it: 3 blocks a tick at launch, 0.99 of its speed kept each tick, 0.05 blocks a
 * tick of gravity. [pitchFor] finds the view pitch (Minecraft sign: negative is up) that puts the arrow at [dy] blocks above the
 * eyes after [horizontal] blocks.
 */
object BowBallistics {
    private const val SPEED = 3.0
    private const val DRAG = 0.99
    private const val GRAVITY = 0.05
    private const val MAX_TICKS = 100

    /** The arrow's height over the eyes once it has gone [horizontal] blocks, for a view [pitch]; NaN if it never gets there. */
    @JvmStatic
    fun heightAt(horizontal: Double, pitch: Double): Double {
        val rad = Math.toRadians(-pitch)
        var vh = SPEED * cos(rad)
        var vy = SPEED * sin(rad)
        var h = 0.0
        var y = 0.0
        repeat(MAX_TICKS) {
            val nh = h + vh
            val ny = y + vy
            if (nh >= horizontal) {
                val f = (horizontal - h) / (nh - h)
                return y + (ny - y) * f
            }
            h = nh
            y = ny
            vh *= DRAG
            vy = vy * DRAG - GRAVITY
        }
        return Double.NaN
    }

    /** Ticks the arrow takes to cover [horizontal] blocks at [pitch], fractional. */
    @JvmStatic
    fun flightTicks(horizontal: Double, pitch: Double): Double {
        var vh = SPEED * cos(Math.toRadians(-pitch))
        var h = 0.0
        for (tick in 0 until MAX_TICKS) {
            if (h + vh >= horizontal) return tick + (horizontal - h) / vh
            h += vh
            vh *= DRAG
        }
        return MAX_TICKS.toDouble()
    }

    @JvmStatic
    fun pitchFor(horizontal: Double, dy: Double): Double {
        var low = -45.0 // up
        var high = 45.0 // down
        repeat(40) {
            val mid = (low + high) / 2
            val y = heightAt(horizontal, mid)
            if (y.isNaN() || y < dy) high = mid else low = mid
        }
        return (low + high) / 2
    }
}
