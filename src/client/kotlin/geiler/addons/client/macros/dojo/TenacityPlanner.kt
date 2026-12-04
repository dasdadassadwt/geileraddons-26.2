package geiler.addons.client.macros.dojo

import geiler.addons.client.macros.navigation.EdgeGuard
import geiler.addons.client.utility.ClientMath
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Tenacity: the ghasts aim at the player and every fireball breaks the block it lands on. Running a loop on an outer ring puts the
 * damage on the edge and keeps the middle whole for the late game. Each tick [steer] runs the next second and a half for a set of
 * headings against every fireball as it moves, and takes the one that keeps clear of them, of the edge and of sharp turns: the run
 * bends out of a fireball's way early instead of stopping at its line. When the ring is mostly gone it shrinks.
 */
object TenacityPlanner {
    /** A fireball: where it is, its speed in blocks a tick, and the ticks until it lands ([NEVER] when it hits no block). */
    data class Fireball(
        val x: Double, val y: Double, val z: Double, val vx: Double, val vy: Double, val vz: Double, val landTicks: Double,
    )

    const val NEVER = 1.0e6

    /** The yaw to run to (NaN is stand), the way round the ring, and for the log the cost and the nearest pass of a fireball. */
    data class Steer(val yaw: Float, val direction: Int, val cost: Double, val nearest: Double)

    private const val HORIZON = 30

    /** Ticks a heading off the ring is held in the look ahead before the run goes back to the ring. */
    private const val LEG = 10
    private const val HEADINGS = 16

    /** The run starts to bend away from a fireball passing this near, and takes one within [HIT] of the body's middle as a hit. */
    private const val WARY = 3.5
    private const val HIT = 1.9

    /** Ticks round the landing in which the spot is kept clear. */
    private const val LAND_AFTER = 4

    private const val HIT_COST = 1_000.0
    private const val WARY_COST = 60.0
    private const val FALL_COST = 3_000.0
    private const val EDGE_COST = 1.5
    private const val RIM_COST = 60.0
    private const val RING_COST = 0.4
    private const val TURN_COST = 40.0
    private const val REVERSE_COST = 20.0
    private const val STAND_COST = 20.0

    /** How far ahead on the ring the run aims, in radians. */
    private const val RING_LEAD = 0.5

    /** The point on the ring of radius [ring] round (cx, cz), [lead] radians on from the player in [direction]. */
    @JvmStatic
    fun ringPoint(cx: Double, cz: Double, ring: Double, px: Double, pz: Double, direction: Int, lead: Double): DoubleArray {
        val angle = atan2(pz - cz, px - cx) + direction * lead
        return doubleArrayOf(cx + ring * Math.cos(angle), cz + ring * Math.sin(angle))
    }

    /** The ring's radius: the farthest cell middle from the arena's middle, less the margin and one more block. */
    @JvmStatic
    fun ringRadius(grid: DojoGrid, cx: Double, cz: Double, margin: Double): Double {
        var far = 0.0
        grid.forEach { x, z -> far = maxOf(far, hypot(x + 0.5 - cx, z + 0.5 - cz)) }
        return maxOf(0.0, far - margin - 1.0)
    }

    /** The ring never gets smaller than this: in the middle the run would stand still and be an easy target. */
    private const val MIN_RING = 4.0

    /** The ring for the floor as it is now: [ring], or the next smaller one when half of it is gone. */
    @JvmStatic
    fun shrink(grid: DojoGrid, cx: Double, cz: Double, ring: Double): Double =
        if (ring > MIN_RING && ringAlive(grid, cx, cz, ring) < 0.5) maxOf(MIN_RING, ring - 1.0) else ring

    /** The share of the ring's cells (within 0.75 of radius [r]) still there. */
    @JvmStatic
    fun ringAlive(grid: DojoGrid, cx: Double, cz: Double, r: Double): Double {
        val span = r.toInt() + 2
        var total = 0
        var alive = 0
        val bx = Math.floor(cx).toInt()
        val bz = Math.floor(cz).toInt()
        for (x in bx - span..bx + span) for (z in bz - span..bz + span) {
            if (abs(hypot(x + 0.5 - cx, z + 0.5 - cz) - r) > 0.75) continue
            total++
            if (grid.has(x, z)) alive++
        }
        return if (total == 0) 0.0 else alive.toDouble() / total
    }

    /**
     * Where to run now.
     *
     * @param vx the player's speed along x, kept from the last tick ([vz] along z)
     * @param push what one tick of the keys adds to the speed (0.13 sprinting at the plain speed)
     * @param lead ticks the fireballs may really be ahead of what the client shows (ping and interpolation)
     * @param lastYaw the yaw run to so far, NaN for none: a turn away from it costs
     */
    @JvmStatic
    fun steer(
        grid: DojoGrid, cx: Double, cz: Double, ring: Double, margin: Double, px: Double, py: Double, pz: Double, vx: Double, vz: Double,
        push: Double, fireballs: List<Fireball>, lead: Double, lastYaw: Float, direction: Int,
    ): Steer {
        var best: Steer? = null
        fun consider(leg: Float, legTicks: Int, way: Int) {
            val run = simulate(grid, cx, cz, ring, margin, px, py, pz, vx, vz, push, fireballs, lead, leg, legTicks, way)
            var cost = run.cost
            if (run.firstYaw.isNaN()) cost += STAND_COST
            else if (!lastYaw.isNaN()) cost += abs(ClientMath.wrapDegrees(run.firstYaw - lastYaw)) / 180.0 * TURN_COST
            if (way != direction) cost += REVERSE_COST
            if (best == null || cost < best!!.cost) best = Steer(run.firstYaw, way, cost, run.nearest)
        }
        for (way in intArrayOf(direction, -direction)) {
            consider(Float.NaN, 0, way)
            if (!lastYaw.isNaN()) consider(lastYaw, LEG, way)
            for (i in 0 until HEADINGS) consider(i * 360f / HEADINGS - 180f, LEG, way)
        }
        consider(Float.NaN, HORIZON, direction)
        return best!!
    }

    private class Run(val firstYaw: Float, val cost: Double, val nearest: Double)

    /** Runs [leg] (NaN stands) for [legTicks], then round the ring in [way], and adds up what that costs. */
    private fun simulate(
        grid: DojoGrid, cx: Double, cz: Double, ring: Double, margin: Double, px: Double, py: Double, pz: Double, vx0: Double, vz0: Double,
        push: Double, fireballs: List<Fireball>, lead: Double, leg: Float, legTicks: Int, way: Int,
    ): Run {
        var x = px
        var z = pz
        var vx = vx0
        var vz = vz0
        var firstYaw = Float.NaN
        var cost = 0.0
        val passes = DoubleArray(fireballs.size) { Double.MAX_VALUE }
        for (t in 1..HORIZON) {
            var ux = 0.0
            var uz = 0.0
            if (t <= legTicks) {
                if (!leg.isNaN()) {
                    val radians = Math.toRadians(leg.toDouble())
                    ux = -Math.sin(radians)
                    uz = Math.cos(radians)
                }
            } else {
                val p = ringPoint(cx, cz, ring, x, z, way, RING_LEAD)
                val d = hypot(p[0] - x, p[1] - z)
                if (d > 0.5) {
                    ux = (p[0] - x) / d
                    uz = (p[1] - z) / d
                }
            }
            if (t == 1 && (ux != 0.0 || uz != 0.0)) firstYaw = ParkourPlanner.yawTo(ux, uz)
            vx += ux * push
            vz += uz * push
            x += vx
            z += vz
            vx *= EdgeGuard.GROUND_KEPT
            vz *= EdgeGuard.GROUND_KEPT
            val clear = grid.clearance(x, z, margin)
            if (!grid.holdsBody(x, z)) {
                // Falling late in the look ahead leaves time to turn: it costs less than falling now.
                cost += FALL_COST * (1.0 - t / (2.0 * HORIZON))
                break
            }
            cost += (margin - clear) * EDGE_COST + maxOf(0.0, DojoGrid.BODY - clear) * RIM_COST + abs(hypot(x - cx, z - cz) - ring) * RING_COST / 3.0
            for (i in fireballs.indices) passes[i] = minOf(passes[i], pass(fireballs[i], x, py + 0.9, z, t.toDouble(), lead))
        }
        var nearest = Double.MAX_VALUE
        for (d in passes) {
            nearest = minOf(nearest, d)
            if (d < HIT) cost += HIT_COST * (2.0 - d / HIT)
            if (d < WARY) cost += WARY_COST * ((WARY - d) / WARY) * ((WARY - d) / WARY)
        }
        return Run(firstYaw, cost, nearest)
    }

    /** How near the fireball is to the body's middle (x, y, z) at tick [t], taking any place between shown and [lead] ticks on. */
    private fun pass(f: Fireball, x: Double, y: Double, z: Double, t: Double, lead: Double): Double {
        val from = minOf(t, f.landTicks)
        val to = minOf(t + lead, f.landTicks)
        if (t > f.landTicks + LAND_AFTER) return Double.MAX_VALUE
        val ax = f.x + f.vx * from
        val ay = f.y + f.vy * from
        val az = f.z + f.vz * from
        val dx = f.vx * (to - from)
        val dy = f.vy * (to - from)
        val dz = f.vz * (to - from)
        val len2 = dx * dx + dy * dy + dz * dz
        val s = if (len2 < 1e-9) 0.0 else (((x - ax) * dx + (y - ay) * dy + (z - az) * dz) / len2).coerceIn(0.0, 1.0)
        val ex = ax + dx * s - x
        val ey = ay + dy * s - y
        val ez = az + dz * s - z
        return sqrt(ex * ex + ey * ey + ez * ez)
    }
}
