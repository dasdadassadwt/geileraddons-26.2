package geiler.addons.client.lod

import it.unimi.dsi.fastutil.longs.LongSet

/** Which cache the current island uses, and why (plan section 4). Pure, so the offline checks cover every branch. */
object IslandKeyRules {
    class Resolution(val key: IslandKey?, val reason: String)

    /**
     * [profileId] is the SkyBlock profile from the `Profile ID:` chat line (`default` or null when unknown);
     * [guestHint] is the sidebar's GUEST marker. Guest islands wait for content-matched guest slots (phase 6), and an
     * own Private Island or Garden is only cached once the profile is known, so two profiles never share a cache.
     */
    @JvmStatic
    fun resolve(serverAddress: String?, mode: String?, profileId: String?, guestHint: Boolean): Resolution {
        if (!IslandEligibility.eligible(mode)) return Resolution(null, "ineligible")
        val group = IslandKeys.serverGroup(serverAddress)
        if (!IslandEligibility.needsSlot(mode)) return Resolution(IslandKey(group, mode!!, null), "static")
        if (guestHint) return Resolution(null, "guest")
        if (profileId.isNullOrBlank() || profileId == "default") return Resolution(null, "no-profile")
        return Resolution(IslandKey(group, mode!!, IslandIdentityRules.ownSlot(profileId)), "own")
    }
}

/** Island switch with a debounce (plan section 3): a key becomes active only after it was wanted for [debounceMs]. */
class IslandSwitch(private val debounceMs: Long = 200L) {
    var active: String? = null
        private set
    private var pending: String? = null
    private var pendingSince = 0L
    private var started = false

    /** Returns true exactly when [active] changes. */
    fun update(wanted: String?, nowMs: Long): Boolean {
        if (!started || wanted != pending) {
            started = true
            pending = wanted
            pendingSince = nowMs
        }
        if (pending == active || nowMs - pendingSince < debounceMs) return false
        active = pending
        return true
    }
}

/**
 * Store write-back (plan section 6): only when dirty, [DEBOUNCE_MS] after the last change, or [MAX_DELAY_MS] after the
 * first unsaved one: an island that never stops changing would otherwise only be saved on exit.
 */
object WriteSchedule {
    const val DEBOUNCE_MS = 5_000L
    const val MAX_DELAY_MS = 30_000L

    @JvmStatic
    fun due(dirty: Boolean, dirtySinceMs: Long, lastChangeMs: Long, nowMs: Long): Boolean =
        dirty && (nowMs - lastChangeMs >= DEBOUNCE_MS || nowMs - dirtySinceMs >= MAX_DELAY_MS)
}

/** Which dirty region is meshed next: one real terrain does not cover before a covered one, then the nearest. */
object MeshOrder {
    /** [dirty] holds packed region keys and is not empty; [px], [pz] is the player's region. */
    @JvmStatic
    fun next(dirty: LongSet, px: Int, pz: Int, covered: (Long) -> Boolean): Long {
        var best = 0L
        var bestCovered = true
        var bestDistance = Long.MAX_VALUE
        val iterator = dirty.iterator()
        while (iterator.hasNext()) {
            val key = iterator.nextLong()
            val dx = ((key shr 32).toInt() - px).toLong()
            val dz = (key.toInt() - pz).toLong()
            val distance = dx * dx + dz * dz
            val isCovered = covered(key)
            if (if (isCovered == bestCovered) distance < bestDistance else bestCovered) {
                best = key
                bestCovered = isCovered
                bestDistance = distance
            }
        }
        return best
    }
}

/**
 * Moving average of the time between client ticks (50 ms when the game keeps up); capture pauses while ticks are
 * already late (plan section 5).
 */
class TickLoad {
    private var average = 0f
    private var seeded = false

    fun record(tickMs: Float) {
        average = if (seeded) average + (tickMs - average) * SMOOTHING else tickMs
        seeded = true
    }

    fun busy(): Boolean = average > SLOW_TICK_MS

    fun averageMs(): Float = average

    companion object {
        const val SLOW_TICK_MS = 70f
        const val SMOOTHING = 0.1f
        /** Client-thread time per tick for copying chunk sections. */
        const val CAPTURE_BUDGET_NANOS = 300_000L
    }
}

/**
 * Builds the [ShellExtractor] input volume from per-section state ids (0 is air): the chunk plus a one-block border
 * from each side neighbour. A null section array is an all-air section; a null neighbour array means that chunk is not
 * loaded, and its border cells become [ShellExtractor.UNKNOWN] (solid, so it never invents faces).
 */
object ShellVolume {
    const val SIDE_NORTH = 1
    const val SIDE_SOUTH = 2
    const val SIDE_WEST = 4
    const val SIDE_EAST = 8

    /** Index of x, y, z (each 0..15) inside one section's 4096 ids. */
    @JvmStatic
    fun sectionIndex(x: Int, y: Int, z: Int): Int = x or (z shl 4) or (y shl 8)

    /** Returns the sides whose neighbour is missing. */
    @JvmStatic
    fun fill(
        volume: IntArray,
        sections: Int,
        center: Array<ShortArray?>,
        north: Array<ShortArray?>?,
        south: Array<ShortArray?>?,
        west: Array<ShortArray?>?,
        east: Array<ShortArray?>?,
    ): Int {
        volume.fill(ShellExtractor.UNKNOWN, 0, ShellExtractor.volumeSize(sections * 16))
        for (s in 0 until sections) {
            val ids = center[s]
            for (ly in 0 until 16) {
                val y = s * 16 + ly
                for (z in 0 until 16) for (x in 0 until 16) {
                    volume[ShellExtractor.volumeIndex(x, y, z)] = ids?.get(sectionIndex(x, ly, z))?.toInt() ?: 0
                }
                for (i in 0 until 16) {
                    if (north != null) volume[ShellExtractor.volumeIndex(i, y, -1)] = idAt(north[s], i, ly, 15)
                    if (south != null) volume[ShellExtractor.volumeIndex(i, y, 16)] = idAt(south[s], i, ly, 0)
                    if (west != null) volume[ShellExtractor.volumeIndex(-1, y, i)] = idAt(west[s], 15, ly, i)
                    if (east != null) volume[ShellExtractor.volumeIndex(16, y, i)] = idAt(east[s], 0, ly, i)
                }
            }
        }
        var unknown = 0
        if (north == null) unknown = unknown or SIDE_NORTH
        if (south == null) unknown = unknown or SIDE_SOUTH
        if (west == null) unknown = unknown or SIDE_WEST
        if (east == null) unknown = unknown or SIDE_EAST
        return unknown
    }

    /** The side of chunk ([fromX], [fromZ]) that faces the side-adjacent chunk ([toX], [toZ]); 0 when not adjacent. */
    @JvmStatic
    fun sideToward(fromX: Int, fromZ: Int, toX: Int, toZ: Int): Int = when {
        toX == fromX && toZ == fromZ - 1 -> SIDE_NORTH
        toX == fromX && toZ == fromZ + 1 -> SIDE_SOUTH
        toZ == fromZ && toX == fromX - 1 -> SIDE_WEST
        toZ == fromZ && toX == fromX + 1 -> SIDE_EAST
        else -> 0
    }

    private fun idAt(ids: ShortArray?, x: Int, y: Int, z: Int): Int = ids?.get(sectionIndex(x, y, z))?.toInt() ?: 0
}
