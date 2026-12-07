package geiler.addons.client.lod

/**
 * Stage 1 change detection (plan section 6): a 64-bit digest of one 16x16x16 section, computed from block **names**
 * through the palette, so it is the same whatever order the server's palette has and survives game updates that
 * renumber registry ids. Costs one pass over 4096 palette indices; phase 0 spike S5 times this against a digest of the
 * raw storage words, which is cheaper but changes when the palette is reordered.
 */
object SectionDigest {
    private const val FNV_OFFSET = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L

    @JvmStatic
    fun nameHash(name: String): Long {
        var h = FNV_OFFSET
        for (c in name) h = (h xor c.code.toLong()) * FNV_PRIME
        return h
    }

    /** [states] are 4096 palette indices in section order; [nameHashes] maps each palette index to [nameHash]. */
    @JvmStatic
    fun digest(states: IntArray, nameHashes: LongArray): Long {
        var h = FNV_OFFSET
        for (index in states) {
            h = (h xor nameHashes[index]) * FNV_PRIME
            h = h xor (h ushr 29)
        }
        return h
    }

    /** Same digest for state ids kept as shorts (the capture worker's compact form). */
    @JvmStatic
    fun digest(states: ShortArray, nameHashes: LongArray): Long {
        var h = FNV_OFFSET
        for (index in states) {
            h = (h xor nameHashes[index.toInt()]) * FNV_PRIME
            h = h xor (h ushr 29)
        }
        return h
    }

    /**
     * Stable name of a block state: block id plus its properties sorted by name, like vanilla's own state string.
     * Phase 2 passes only the properties that change the model.
     */
    @JvmStatic
    fun stateName(blockId: String, properties: Map<String, String>): String {
        if (properties.isEmpty()) return blockId
        return properties.entries.sortedBy { it.key }.joinToString(",", "$blockId[", "]") { "${it.key}=${it.value}" }
    }
}
