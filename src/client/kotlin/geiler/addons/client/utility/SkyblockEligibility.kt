package geiler.addons.client.utility

import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import java.util.UUID

/** Shared SkyBlock world eligibility and real-player UUID checks. */
object SkyblockEligibility {
    /** True when [uuid] is a real Minecraft player (version 4 UUID), false for Hypixel NPCs. */
    @JvmStatic
    fun isRealPlayer(uuid: UUID?): Boolean = uuid != null && uuid.version() == 4

    /** True on SkyBlock outside instanced Dungeons and Kuudra. */
    @JvmStatic
    fun isOpenWorldSkyblock(): Boolean {
        if (!SkyblockItems.inSkyblock()) return false
        val island = HypixelModApi.currentIsland()
        return island != Island.CATACOMBS && island != Island.KUUDRA
    }
}
