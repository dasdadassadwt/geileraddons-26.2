package geiler.addons.client.lod

/** Regions of 4 by 4 chunks (plan section 7) and the per-chunk draw ranges inside a region buffer (section 8). */
object RegionGrid {
    const val REGION_CHUNKS = 4

    @JvmStatic
    fun regionOf(chunk: Int): Int = Math.floorDiv(chunk, REGION_CHUNKS)

    /** Index 0..15 of a chunk inside its region, x first. */
    @JvmStatic
    fun slotOf(chunkX: Int, chunkZ: Int): Int =
        Math.floorMod(chunkX, REGION_CHUNKS) + Math.floorMod(chunkZ, REGION_CHUNKS) * REGION_CHUNKS

    @JvmStatic
    fun originBlock(region: Int): Int = region * REGION_CHUNKS * 16

    /**
     * Writes `(firstIndex, count)` pairs into [out] for every chunk not [hidden] and not empty, merging ranges that
     * touch, and returns the number of pairs. One `multiDrawIndexed` then draws the region without extra calls.
     */
    @JvmStatic
    fun visibleRanges(firstIndex: IntArray, indexCount: IntArray, hidden: BooleanArray, out: IntArray): Int {
        var pairs = 0
        for (i in firstIndex.indices) {
            if (hidden[i] || indexCount[i] <= 0) continue
            val last = pairs - 1
            if (pairs > 0 && out[last * 2] + out[last * 2 + 1] == firstIndex[i]) {
                out[last * 2 + 1] += indexCount[i]
            } else {
                out[pairs * 2] = firstIndex[i]
                out[pairs * 2 + 1] = indexCount[i]
                pairs++
            }
        }
        return pairs
    }

    /** Whether vanilla draws this chunk itself (loaded and within the render distance), so the far pass hides it. */
    @JvmStatic
    fun vanillaDraws(chunkX: Int, chunkZ: Int, cameraChunkX: Int, cameraChunkZ: Int, renderDistance: Int, loaded: Boolean): Boolean =
        loaded && ChunkReach.chebyshev(cameraChunkX, cameraChunkZ, chunkX, chunkZ) <= renderDistance
}
