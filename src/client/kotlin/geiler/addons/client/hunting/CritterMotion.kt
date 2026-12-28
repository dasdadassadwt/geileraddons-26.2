package geiler.addons.client.hunting

import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Where a critter is heading, from its last few positions: its speed now and how fast it is turning, so a critter
 * running a curve is led along the curve. Pure math; walls and ground are the caller's part.
 */
class CritterMotion {
    private val positions = ArrayDeque<Vec3>()

    fun add(position: Vec3) {
        val last = positions.lastOrNull()
        if (last != null && last.distanceTo(position) > TELEPORT_DISTANCE) positions.clear()
        positions.addLast(position)
        if (positions.size > WINDOW + 1) positions.removeFirst()
    }

    /** Expected movement in each of the next [LEAD_TICKS] ticks. Further ahead is a guess, so it stops there. */
    fun steps(): List<Vec3> {
        val steps = positions.size - 1
        if (steps < 2) return List(LEAD_TICKS) { Vec3.ZERO }
        val half = WINDOW / 2
        val recent = average(maxOf(0, steps - half), steps)
        // Over the whole window, so the ups and downs of a hop cancel out.
        val vertical = average(0, steps).y
        val speed = hypot(recent.x, recent.z)
        if (speed < STILL_SPEED) return List(LEAD_TICKS) { Vec3(0.0, vertical, 0.0) }

        var turn = 0.0
        if (steps == WINDOW) {
            val older = average(0, half)
            if (hypot(older.x, older.z) >= STILL_SPEED) {
                val angle = atan2(older.x * recent.z - older.z * recent.x, older.x * recent.x + older.z * recent.z)
                // A reversal is a new direction, not a curve to keep following.
                if (angle in -MAX_CURVE..MAX_CURVE) turn = angle / half
            }
        }
        // The recent average is centred half its span ago; turn it forward to now.
        var heading = atan2(recent.z, recent.x) + turn * half / 2.0
        return List(LEAD_TICKS) {
            heading += turn
            turn *= TURN_DECAY
            Vec3(cos(heading) * speed, vertical, sin(heading) * speed)
        }
    }

    private fun average(from: Int, to: Int): Vec3 = positions[to].subtract(positions[from]).scale(1.0 / (to - from))

    companion object {
        const val LEAD_TICKS = 40
        private const val WINDOW = 8
        private const val TELEPORT_DISTANCE = 2.0
        private const val STILL_SPEED = 0.02
        private const val MAX_CURVE = 1.6
        private const val TURN_DECAY = 0.93
    }
}
