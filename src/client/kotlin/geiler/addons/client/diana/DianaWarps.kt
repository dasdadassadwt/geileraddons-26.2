package geiler.addons.client.diana

import kotlin.math.hypot

/** The Hub warps a burrow can be reached by (positions from SBO `WarpPoint`), and which one to take. */
object DianaWarps {
    /** [extraBlocks] is added to the distance from the warp, for warps whose exit costs time (the Crypt). */
    data class Warp(val command: String, val label: String, val x: Double, val z: Double, val extraBlocks: Int = 0)

    @JvmField
    val ALL: List<Warp> = listOf(
        Warp("hub", "Hub", 0.5, -0.5),
        Warp("castle", "Castle", -250.0, 45.0),
        Warp("wizard", "Wizard", 44.5, 93.5),
        Warp("da", "Dark Auction", 91.5, 173.5),
        Warp("stonks", "Stonks", -36.5, -81.5),
        Warp("taylor", "Taylor", 29.5, -41.5),
        Warp("museum", "Museum", 29.5, 1.5),
        Warp("crypt", "Crypt", -160.5, -106.5, 10),
    )

    /**
     * The warp to take from (px, pz) to a burrow at (tx, tz), or null to fly. Never within [dontWarpWithin] blocks of
     * the burrow. In blocks: the warp landing nearest, if it saves more than [dontWarpWithin] blocks. With [time]: the
     * fastest arrival, flying included.
     */
    @JvmStatic
    fun best(px: Double, pz: Double, tx: Double, tz: Double, enabled: List<Warp>, dontWarpWithin: Double, time: TravelTime?): Warp? {
        val fly = hypot(tx - px, tz - pz)
        if (fly <= dontWarpWithin) return null
        if (time != null) {
            var best: Warp? = null
            var bestSeconds = time.flySeconds(fly)
            for (w in enabled) {
                val s = TravelTime.warpCost(w.command) + time.flySeconds(hypot(tx - w.x, tz - w.z) + w.extraBlocks)
                if (s < bestSeconds) {
                    best = w
                    bestSeconds = s
                }
            }
            return best
        }
        val nearest = enabled.minByOrNull { hypot(tx - it.x, tz - it.z) + it.extraBlocks } ?: return null
        val landing = hypot(tx - nearest.x, tz - nearest.z) + nearest.extraBlocks
        return nearest.takeIf { fly - landing > dontWarpWithin }
    }
}
