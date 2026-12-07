package geiler.addons.client.fishing

import geiler.addons.client.location.Island
import net.minecraft.world.phys.Vec3

/**
 * Wormhole Finder data and matching, after SkyHanni's `WormholeFinder` (LGPL-2.1, behavior ported). The wormhole spots are
 * the `fishing_wormhole` nodes of the SkyHanni-REPO island graphs (MIT, commit `7f58597`). Pure.
 */
object WormholeRules {
    /** How closely an arrow must point at a wormhole (cosine of the horizontal angle). */
    const val DIRECTION_TOLERANCE = 0.98
    const val DEPARTURE_SOUND = "minecraft:entity.enderman.teleport"
    const val DEPARTURE_PITCH = 0.6984127f

    private fun v(x: Double, y: Double, z: Double) = Vec3(x, y, z)

    private val LOTUS_ATOLL = listOf(
        v(45.0, 66.0, -10.0), v(36.0, 66.0, 6.0), v(79.0, 91.0, 2.0), v(68.0, 61.0, -7.0), v(13.0, 66.0, -2.0),
        v(42.0, 66.0, 19.0), v(37.0, 70.0, -34.0), v(92.0, 79.0, -4.0), v(84.0, 91.0, -4.0), v(14.0, 74.0, 29.0),
        v(26.0, 66.0, -10.0), v(25.0, 66.0, 4.0), v(17.0, 66.0, -13.0), v(73.0, 61.0, 7.0), v(79.0, 61.0, -19.0),
        v(99.0, 79.0, -4.0), v(36.0, 66.0, -20.0), v(63.0, 66.0, -29.0), v(67.0, 66.0, 20.0), v(54.0, 66.0, -20.0),
        v(25.0, 66.0, 20.0), v(52.0, 66.0, 5.0), v(18.0, 66.0, 4.0),
    )

    private val CRIMSON_ISLE = listOf(
        v(-385.0, 173.0, -491.0), v(-453.0, 99.0, -728.0), v(-468.0, 92.0, -825.0), v(-274.0, 101.0, -754.0),
        v(-621.0, 158.0, -800.0), v(-423.0, 75.0, -569.0), v(-358.0, 75.0, -565.0), v(-312.0, 107.0, -576.0),
        v(-370.0, 119.0, -820.0), v(-245.0, 75.0, -727.0), v(-350.0, 140.0, -807.0), v(-465.0, 99.0, -742.0),
        v(-220.0, 110.0, -565.0), v(-345.0, 119.0, -796.0), v(-291.0, 96.0, -855.0), v(-427.0, 95.0, -870.0),
    )

    @JvmStatic
    fun wormholes(island: Island): List<Vec3> = when (island) {
        Island.LOTUS_ATOLL -> LOTUS_ATOLL
        Island.CRIMSON_ISLE -> CRIMSON_ISLE
        else -> emptyList()
    }

    @JvmStatic
    fun isFroggles(skyblockId: String): Boolean = skyblockId == "FROGGLES_DIAMOND" || skyblockId == "FROGGLES_GOLD"

    /** The wormhole an arrow at [origin] pointing along horizontal [forwardX]/[forwardZ] aims at best, if any aims within tolerance. */
    @JvmStatic
    fun match(origin: Vec3, forwardX: Double, forwardZ: Double, wormholes: List<Vec3>): Vec3? {
        val length = Math.hypot(forwardX, forwardZ)
        if (length == 0.0) return null
        val fx = forwardX / length
        val fz = forwardZ / length
        var best: Vec3? = null
        var bestScore = DIRECTION_TOLERANCE
        for (w in wormholes) {
            val dx = w.x - origin.x
            val dz = w.z - origin.z
            val d = Math.hypot(dx, dz)
            if (d == 0.0) continue
            val score = (fx * dx + fz * dz) / d
            if (score >= DIRECTION_TOLERANCE && (best == null || score > bestScore)) {
                bestScore = score
                best = w
            }
        }
        return best
    }
}
