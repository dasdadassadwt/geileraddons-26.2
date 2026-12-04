package geiler.addons.client.macros.dojo

import kotlin.math.abs

/**
 * Stamina: walls sweep across the platform and the player has to be lined up with a hole when one arrives. Holes come with the
 * direction their wall moves (one block per step, `DojoRules.direction`). Of the holes coming at the player, the wall that
 * arrives first decides; among its holes the one reachable sideways in time with the most ticks to spare wins, and a raised hole
 * (bottom above the feet) is jumped through as it reaches the player. With none reachable the player backs away along the wall's
 * motion to buy time, and sideways toward the best hole at once.
 */
object StaminaPlanner {
    /** A hole's box and the unit direction (dirX, dirZ) its wall moves in. */
    data class Hole(
        val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double,
        val dirX: Int, val dirZ: Int,
    )

    /** Where to stand and whether to jump; [lookX], [lookY], [lookZ] is the chosen hole's middle (NaN without one). */
    data class Plan(
        val targetX: Double, val targetZ: Double, val jump: Boolean, val retreat: Boolean,
        val lookX: Double = Double.NaN, val lookY: Double = Double.NaN, val lookZ: Double = Double.NaN,
    )

    /** Half the player's width plus a little: the body has to fit inside the hole by this much each side. */
    const val HALF_BODY = 0.35

    /** How far inside the hole's sides the player lines up: a walk may stop 0.15 short and still has to fit. */
    const val LINE_UP = 0.5

    /** Ticks kept spare after lining up, before the wall arrives. */
    const val SPARE_TICKS = 2.0

    /** The jump's start speed for a Jump Boost [amplifier] (-1 is none): vanilla 0.42 plus 0.1 a level. */
    private fun jumpSpeed(amplifier: Int): Double = 0.42 + 0.1 * (amplifier + 1)

    /** How high the feet rise on a jump with Jump Boost [amplifier] (-1 for none), by vanilla's gravity and drag. */
    @JvmStatic
    fun jumpHeight(amplifier: Int): Double {
        var v = jumpSpeed(amplifier)
        var y = 0.0
        while (v > 0.0) {
            y += v
            v = (v - 0.08) * 0.98
        }
        return y
    }

    /** Ticks after the jump until the feet are [height] up (a big number when they never are). */
    @JvmStatic
    fun riseTicks(height: Double, amplifier: Int): Int {
        var v = jumpSpeed(amplifier)
        var y = 0.0
        var ticks = 0
        while (y < height) {
            if (v <= 0.0) return 99
            y += v
            v = (v - 0.08) * 0.98
            ticks++
        }
        return ticks
    }

    /**
     * @param wallPerTick blocks a tick the walls move
     * @param strafePerTick blocks a tick the player covers sideways
     * @param jumpBoost the Jump Boost amplifier, -1 for none; a raised hole higher than [jumpHeight] gets is no option
     */
    @JvmStatic
    @JvmOverloads
    fun plan(
        px: Double, pz: Double, feetY: Double, holes: List<Hole>, wallPerTick: Double, strafePerTick: Double, jumpBoost: Int = -1,
        forwardSpeed: Double = 0.0, latencyTicks: Double = 0.0,
    ): Plan {
        val maxJump = jumpHeight(jumpBoost)
        data class Option(val hole: Hole, val arrival: Double, val target: Double, val spare: Double)
        val options = ArrayList<Option>()
        for (h in holes) {
            val gap = when {
                h.dirX > 0 -> px - HALF_BODY - h.maxX
                h.dirX < 0 -> h.minX - (px + HALF_BODY)
                h.dirZ > 0 -> pz - HALF_BODY - h.maxZ
                h.dirZ < 0 -> h.minZ - (pz + HALF_BODY)
                else -> continue
            }
            if (gap < -1.0) continue // already past the player
            val tooHigh = h.minY - feetY > maxJump - 0.05 // its wall still comes, but this hole is no way through
            val arrival = maxOf(0.0, gap) / maxOf(wallPerTick, 1e-3)
            val lateral = if (h.dirX != 0) pz else px
            val from = if (h.dirX != 0) h.minZ else h.minX
            val to = if (h.dirX != 0) h.maxZ else h.maxX
            val lo = from + LINE_UP
            val hi = to - LINE_UP
            val target = if (lo > hi) (lo + hi) / 2 else lateral.coerceIn(lo, hi)
            val fits = lateral >= from + HALF_BODY && lateral <= to - HALF_BODY
            val needed = if (fits) 0.0 else abs(target - lateral) / maxOf(strafePerTick, 1e-3)
            // Already lined up needs no spare ticks; a move sideways does.
            val spare = if (tooHigh) Double.NEGATIVE_INFINITY else arrival - needed - if (needed > 0.0) SPARE_TICKS else 0.0
            options.add(Option(h, arrival, target, spare))
        }
        if (options.isEmpty()) return Plan(px, pz, false, false)
        val first = options.minOf { it.arrival }
        val wave = options.filter { it.arrival <= first + 1.0 }
        val pick = wave.filter { it.spare >= 0.0 }.maxByOrNull { it.spare }
        if (pick == null) {
            val way = wave.filter { it.spare > Double.NEGATIVE_INFINITY }.maxByOrNull { it.spare }
            val h = (way ?: wave.first()).hole
            val lateral = if (h.dirX != 0) pz else px
            val aside = if (way == null) lateral else lateral + (way.target - lateral).coerceIn(-1.0, 1.0)
            return if (h.dirX != 0) Plan(px + h.dirX, aside, false, true) else Plan(aside, pz + h.dirZ, false, true)
        }
        val h = pick.hole
        val raised = h.minY > feetY + 0.5
        val tx = if (h.dirX != 0) px else pick.target
        val tz = if (h.dirX != 0) pick.target else pz
        // Jump now when the simulated jump clears the hole's bottom as the wall reaches the body, and the wall comes no later than
        // the top of the jump: then the feet are highest as it arrives, with the most room for a late or early wall step.
        val jump = raised && passes(h, px, pz, feetY, forwardSpeed, jumpBoost, wallPerTick, latencyTicks, 0) &&
            entryTick(h, px, pz, forwardSpeed, wallPerTick, latencyTicks) <= apexTicks(jumpBoost)
        return Plan(tx, tz, jump, false, (h.minX + h.maxX) / 2, (h.minY + h.maxY) / 2, (h.minZ + h.maxZ) / 2)
    }

    /** Ticks until the wall's front touches the body (the player walking [forwardSpeed] toward it), less [latencyTicks]. */
    private fun entryTick(h: Hole, px: Double, pz: Double, forwardSpeed: Double, wallPerTick: Double, latencyTicks: Double): Int {
        val gap = when {
            h.dirX > 0 -> px - HALF_BODY - h.maxX
            h.dirX < 0 -> h.minX - (px + HALF_BODY)
            h.dirZ > 0 -> pz - HALF_BODY - h.maxZ
            else -> h.minZ - (pz + HALF_BODY)
        }
        val closing = maxOf(wallPerTick + forwardSpeed, 1e-3)
        return Math.ceil(maxOf(0.0, gap) / closing - latencyTicks - 1e-9).toInt().coerceAtLeast(0)
    }

    /** Ticks from the jump to its top with Jump Boost [amplifier]. */
    private fun apexTicks(amplifier: Int): Int {
        var v = jumpSpeed(amplifier)
        var ticks = 0
        while (v > 0.0) {
            v = (v - 0.08) * 0.98
            ticks++
        }
        return ticks
    }

    /** Feet height [ticks] after a jump with Jump Boost [amplifier]; 0 once landed. */
    private fun heightAfter(ticks: Int, amplifier: Int): Double {
        var v = jumpSpeed(amplifier)
        var y = 0.0
        repeat(ticks) {
            y += v
            v = (v - 0.08) * 0.98
            if (y <= 0.0) return 0.0
        }
        return y
    }

    /**
     * Whether a jump [jumpInTicks] from now gets the body into the raised hole [h]: the hole is tall enough for the body, and the
     * feet are above its bottom on the tick the wall's front reaches the body (after that the hole's bottom holds them up).
     * The arc is vanilla's, tick by tick; [latencyTicks] moves the wall's arrival earlier for a lagging server.
     */
    @JvmStatic
    fun passes(
        h: Hole, px: Double, pz: Double, feetY: Double, forwardSpeed: Double, jumpBoost: Int, wallPerTick: Double, latencyTicks: Double,
        jumpInTicks: Int,
    ): Boolean {
        if (h.maxY - h.minY < BODY_HEIGHT) return false
        val air = entryTick(h, px, pz, forwardSpeed, wallPerTick, latencyTicks) - jumpInTicks
        return air > 0 && feetY + heightAfter(air, jumpBoost) >= h.minY - 0.05
    }

    const val BODY_HEIGHT = 1.8
}
