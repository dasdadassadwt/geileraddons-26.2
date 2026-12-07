package geiler.addons.client.lod

/**
 * Keeps the cache correct (plan section 6). Stage 1 compares section digests and stops when equal; stage 2 extracts
 * the shell only on a mismatch and overwrites the record only when the visible shell differs. All thresholds live here.
 */
object ChangeDetector {
    /** More than this share of the chunks verified in one session changed: the map was replaced. */
    const val MASS_CHANGE_FRACTION = 0.40
    /** ...and at least this many chunks changed, so a few edits on a small sample never wipe a cache. */
    const val MASS_CHANGE_MIN_CHUNKS = 12
    /** A chunk whose shell changed in this many sessions is volatile. */
    const val VOLATILE_SESSIONS = 3

    enum class Outcome { NEW, VERIFIED, HIDDEN_CHANGE, CHANGED }

    /** Counts for one island visit; [id] is the session number stored as `verifiedSession`. */
    class Session(val id: Long) {
        var verified = 0
        var changed = 0
    }

    /**
     * Compares a live chunk with the cache and patches it. [extract] builds the fresh record (shell plus [digests]) and
     * runs only when the chunk is new or its digests differ.
     */
    @JvmStatic
    fun apply(data: IslandData, x: Int, z: Int, digests: LongArray, extract: () -> ChunkRecord, session: Session): Outcome {
        val stored = data.get(x, z)
        if (stored == null) {
            data.put(extract().also { it.verifiedSession = session.id })
            return Outcome.NEW
        }
        session.verified++
        if (stored.sameDigests(digests)) {
            stored.verifiedSession = session.id
            return Outcome.VERIFIED
        }
        val fresh = extract()
        fresh.digests = digests
        fresh.copyCountersFrom(stored)
        fresh.verifiedSession = session.id
        if (fresh.sameShell(stored)) {
            data.put(fresh)
            return Outcome.HIDDEN_CHANGE
        }
        if (fresh.lastChangeSession != session.id) {
            fresh.changeSessions++
            fresh.lastChangeSession = session.id
        }
        if (fresh.changeSessions >= VOLATILE_SESSIONS) fresh.volatile = true
        data.put(fresh)
        session.changed++
        return Outcome.CHANGED
    }

    /**
     * [fresh] was extracted while the sides in [lost] were unloaded (they count as solid, so their border faces vanish),
     * but [stored] was extracted with those neighbours known. Carries [stored]'s faces toward those sides over to every
     * border block that is unchanged ([unchanged] gets the position bits and [stored]'s palette id), so a re-capture next
     * to an unloaded chunk neither loses the island's edge nor counts as a visible change. When every carried face was
     * kept, the lost sides count as known again (the stored data knew them). Pure; offline-checked.
     */
    @JvmStatic
    fun keepKnownBorders(fresh: ChunkRecord, stored: ChunkRecord, lost: Int, unchanged: (Int, Int) -> Boolean): ChunkRecord {
        if (lost == 0 || fresh.minSection != stored.minSection) return fresh
        // Position bits -> index in stored, for stored border blocks that had a face toward a lost side.
        val carried = HashMap<Int, Int>()
        for (i in stored.blocks.indices) {
            val bits = borderFaces(stored.blocks[i], lost)
            if (bits != 0) carried[stored.blocks[i] and POSITION] = i
        }
        if (carried.isEmpty()) return fresh
        val merged = java.util.TreeMap<Int, IntArray>()
        for (i in fresh.blocks.indices) merged[fresh.blocks[i] and POSITION] = intArrayOf(fresh.blocks[i], fresh.states[i], fresh.tints[i])
        // A border block that changed cannot borrow its old faces: keep the sides unknown so the neighbour's load re-checks.
        var missed = false
        for ((position, i) in carried) {
            val bits = borderFaces(stored.blocks[i], lost)
            val entry = merged[position]
            if (entry != null && entry[1] == stored.states[i]) {
                entry[0] = entry[0] or (bits shl 20)
            } else if (entry == null && unchanged(position, stored.states[i])) {
                merged[position] = intArrayOf(position or (bits shl 20), stored.states[i], stored.tints[i])
            } else {
                missed = true
            }
        }
        val size = merged.size
        val blocks = IntArray(size)
        val states = IntArray(size)
        val tints = IntArray(size)
        var n = 0
        // TreeMap order is y, then z, then x: the order ShellExtractor emits, so sameShell compares like with like.
        for (entry in merged.values) {
            blocks[n] = entry[0]
            states[n] = entry[1]
            tints[n] = entry[2]
            n++
        }
        return ChunkRecord(fresh.x, fresh.z, fresh.minSection, fresh.digests, blocks, states, tints).also {
            it.copyCountersFrom(fresh)
            it.unknownSides = if (missed) fresh.unknownSides else fresh.unknownSides and lost.inv()
        }
    }

    /** The face bits of [packed] that point out of the chunk through a side in [sides]. */
    private fun borderFaces(packed: Int, sides: Int): Int {
        val faces = ShellExtractor.unpackFaces(packed)
        var bits = 0
        if ((sides and ShellVolume.SIDE_NORTH) != 0 && ShellExtractor.unpackZ(packed) == 0) bits = bits or (faces and ShellExtractor.FACE_NORTH)
        if ((sides and ShellVolume.SIDE_SOUTH) != 0 && ShellExtractor.unpackZ(packed) == 15) bits = bits or (faces and ShellExtractor.FACE_SOUTH)
        if ((sides and ShellVolume.SIDE_WEST) != 0 && ShellExtractor.unpackX(packed) == 0) bits = bits or (faces and ShellExtractor.FACE_WEST)
        if ((sides and ShellVolume.SIDE_EAST) != 0 && ShellExtractor.unpackX(packed) == 15) bits = bits or (faces and ShellExtractor.FACE_EAST)
        return bits
    }

    private const val POSITION = 0xFFFFF

    @JvmStatic
    fun massChange(session: Session): Boolean =
        session.changed >= MASS_CHANGE_MIN_CHUNKS && session.changed > session.verified * MASS_CHANGE_FRACTION
}
