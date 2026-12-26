package geiler.addons.client.utility

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos

object ClientChunks {
    /**
     * Whether the client really has the chunk at [position]. `ClientLevel.hasChunk` and `hasChunkAt` always answer true,
     * and a missing chunk then reads as void air.
     */
    @JvmStatic
    fun isLoaded(level: ClientLevel, position: BlockPos): Boolean =
        isLoaded(level, position.x shr 4, position.z shr 4)

    @JvmStatic
    fun isLoaded(level: ClientLevel, chunkX: Int, chunkZ: Int): Boolean = level.chunkSource.hasChunk(chunkX, chunkZ)
}
