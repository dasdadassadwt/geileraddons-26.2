package geiler.addons.client.cosmetics

import com.mojang.authlib.GameProfile
import net.minecraft.client.Minecraft
import net.minecraft.client.player.RemotePlayer
import net.minecraft.world.entity.player.Player

/**
 * The player behind a render state's entity id: one in the world, or the stand-in a menu draws for a player who is not
 * here (the Profile Viewer). The stand-in is never added to the world. Client thread only.
 */
object CosmeticWearers {
    /** Servers only send positive ids. Kept small: cosmetics add the id to their animation clock as a float. */
    private const val STAND_IN_ID = -7
    private var standIn: RemotePlayer? = null

    @JvmStatic
    fun player(entityId: Int): Player? =
        if (entityId == STAND_IN_ID) standIn else Minecraft.getInstance().level?.getEntity(entityId) as? Player

    /** The stand-in for [profile], or null outside a world. Its clock runs so the cosmetics animate. */
    fun standIn(profile: GameProfile): Player? {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return null
        val self = mc.player ?: return null
        val current = standIn?.takeIf { it.gameProfile == profile && it.level() === level }
            ?: RemotePlayer(level, profile).also {
                it.id = STAND_IN_ID
                it.setOnGround(true)
                standIn = it
            }
        current.tickCount = self.tickCount
        return current
    }

    /** Drops the stand-in, which holds on to its world. */
    fun clear() {
        standIn = null
    }
}
