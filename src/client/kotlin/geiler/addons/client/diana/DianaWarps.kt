package geiler.addons.client.diana

import kotlin.math.hypot

/** The Hub warps a burrow can be reached by (positions from SBO `WarpPoint`), and which one to take. */
object DianaWarps {
    /** [extraBlocks] is added to the distance from the warp, for warps whose exit costs time (the Crypt). */
    data class Warp(val command: String, val label: String, val x: Double, val z: Double, val extraBlocks: Int = 0)

    /** A warp costs this much flying, plus [WARP_LANDING] per block flown after it (SBO). */
    const val WARP_BLOCKS = 100.0
    const val WARP_LANDING = 0.64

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
     * the burrow. Always the warp landing nearest; taken in blocks if it saves more than [dontWarpWithin] blocks, or with
     * [time] if [warpBlocks] is less than flying at the learned speed.
     */
    @JvmStatic
    fun best(px: Double, pz: Double, tx: Double, tz: Double, enabled: List<Warp>, dontWarpWithin: Double, time: TravelTime?): Warp? {
        val fly = hypot(tx - px, tz - pz)
        if (fly <= dontWarpWithin) return null
        val nearest = enabled.minByOrNull { landing(it, tx, tz) } ?: return null
        if (time != null) return nearest.takeIf { WARP_BLOCKS + landing(it, tx, tz) * WARP_LANDING * time.scale < fly * time.scale }
        return nearest.takeIf { fly - landing(it, tx, tz) > dontWarpWithin }
    }

    /** What reaching (tx, tz) through [w] costs, in blocks flown. */
    fun warpBlocks(w: Warp, tx: Double, tz: Double): Double = WARP_BLOCKS + landing(w, tx, tz) * WARP_LANDING

    /** Whether any of [targets] (x, z) is within [within] blocks of (px, pz). */
    @JvmStatic
    fun anyWithin(px: Double, pz: Double, targets: List<DoubleArray>, within: Double): Boolean =
        targets.any { hypot(it[0] - px, it[1] - pz) <= within }

    private fun landing(w: Warp, tx: Double, tz: Double) = hypot(tx - w.x, tz - w.z) + w.extraBlocks
}
