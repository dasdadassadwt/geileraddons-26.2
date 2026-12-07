package geiler.addons.client.lod

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import kotlin.math.abs
import kotlin.math.max

/**
 * Chunks the server sent during one island visit: how many distinct chunks, and the size of the box they span.
 * Answers "how big is this island" and, with [chebyshev], "how far does the server send" (plan section 11).
 */
class ChunkReach {
    private val seen = LongOpenHashSet()
    private var minX = 0
    private var maxX = 0
    private var minZ = 0
    private var maxZ = 0

    fun add(chunkX: Int, chunkZ: Int) {
        if (!seen.add(pack(chunkX, chunkZ))) return
        if (seen.size == 1) {
            minX = chunkX; maxX = chunkX; minZ = chunkZ; maxZ = chunkZ
            return
        }
        if (chunkX < minX) minX = chunkX
        if (chunkX > maxX) maxX = chunkX
        if (chunkZ < minZ) minZ = chunkZ
        if (chunkZ > maxZ) maxZ = chunkZ
    }

    fun distinctChunks(): Int = seen.size

    fun widthChunks(): Int = if (seen.isEmpty()) 0 else maxX - minX + 1

    fun depthChunks(): Int = if (seen.isEmpty()) 0 else maxZ - minZ + 1

    fun clear() = seen.clear()

    companion object {
        @JvmStatic
        fun chebyshev(fromX: Int, fromZ: Int, toX: Int, toZ: Int): Int = max(abs(toX - fromX), abs(toZ - fromZ))

        private fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
    }
}
