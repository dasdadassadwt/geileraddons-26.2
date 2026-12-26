package geiler.addons.client.tiki

import java.util.LinkedHashMap

/**
 * Per-lobby state of every known Tiki spawn coordinate, free of Minecraft types so offline checks can run it.
 *
 * Unlike a simple boolean, every coordinate starts [SpotStatus.UNSEEN] in a new lobby so the macro can
 * distinguish "loaded and empty" from "outside render distance and not yet scouted".
 */
class TikiLobbyState {
    enum class SpotStatus {
        UNSEEN,
        LIVE,
        EMPTY,
        WOKEN,
        CONTESTED,
    }

    data class Entry(
        val x: Int,
        val y: Int,
        val z: Int,
        var status: SpotStatus,
        var updatedMs: Long,
        var contestedUntilMs: Long = 0L,
        var seenMs: Long = updatedMs,
    ) {
        fun coord(): IntArray = intArrayOf(x, y, z)
    }

    private val entries = LinkedHashMap<Long, Entry>()

    /** Resets all tracked spots for a fresh lobby; every spot begins UNSEEN. */
    fun reset(coords: List<IntArray>) {
        entries.clear()
        for (coord in coords) {
            if (coord.size != 3) continue
            entries[pack(coord[0], coord[1], coord[2])] = Entry(coord[0], coord[1], coord[2], SpotStatus.UNSEEN, 0L, 0L)
        }
    }

    /** Ensures any newly added coordinate is present without wiping existing observations. */
    fun syncCoords(coords: List<IntArray>) {
        val validKeys = HashSet<Long>(coords.size * 2)
        for (coord in coords) {
            if (coord.size != 3) continue
            val key = pack(coord[0], coord[1], coord[2])
            validKeys.add(key)
            if (!entries.containsKey(key)) {
                entries[key] = Entry(coord[0], coord[1], coord[2], SpotStatus.UNSEEN, 0L, 0L)
            }
        }
        entries.keys.retainAll(validKeys)
    }

    /** Records a loaded-chunk observation for one coordinate. */
    fun observe(x: Int, y: Int, z: Int, live: Boolean, nowMs: Long) {
        val key = pack(x, y, z)
        val entry = entries.getOrPut(key) { Entry(x, y, z, SpotStatus.UNSEEN, nowMs) }
        entry.seenMs = nowMs
        if (entry.status == SpotStatus.CONTESTED && nowMs < entry.contestedUntilMs) return
        if (entry.status == SpotStatus.WOKEN) {
            // Once the woken stack has despawned completely, the slot becomes plain EMPTY until a fresh stack spawns.
            if (!live) {
                entry.status = SpotStatus.EMPTY
                entry.updatedMs = nowMs
            }
            return
        }
        val next = if (live) SpotStatus.LIVE else SpotStatus.EMPTY
        if (entry.status != next) {
            entry.status = next
            entry.updatedMs = nowMs
        } else if (entry.updatedMs == 0L) {
            entry.updatedMs = nowMs
        }
    }

    /** Marks a spot as freshly woken by the player or macro. */
    fun markWoken(x: Int, y: Int, z: Int, nowMs: Long) {
        val key = pack(x, y, z)
        val entry = entries.getOrPut(key) { Entry(x, y, z, SpotStatus.WOKEN, nowMs) }
        entry.status = SpotStatus.WOKEN
        entry.updatedMs = nowMs
        entry.contestedUntilMs = 0L
    }

    /** Marks a spot as contested by another player until [untilMs]. */
    fun markContested(x: Int, y: Int, z: Int, untilMs: Long, nowMs: Long) {
        val key = pack(x, y, z)
        val entry = entries.getOrPut(key) { Entry(x, y, z, SpotStatus.CONTESTED, nowMs, untilMs) }
        entry.status = SpotStatus.CONTESTED
        entry.updatedMs = nowMs
        entry.contestedUntilMs = untilMs
    }

    /**
     * Expires timed-out contests and long unseen LIVE spots back to UNSEEN for recheck, and optionally ages old EMPTY/WOKEN spots past
     * [respawnRecheckMs] back to UNSEEN when > 0 so respawns can be scouted.
     */
    fun expire(nowMs: Long, respawnRecheckMs: Long) {
        for (entry in entries.values) {
            if (entry.status == SpotStatus.CONTESTED && nowMs >= entry.contestedUntilMs) {
                entry.status = SpotStatus.UNSEEN
                entry.contestedUntilMs = 0L
                entry.updatedMs = nowMs
            } else if (entry.status == SpotStatus.LIVE && nowMs - entry.seenMs >= LIVE_STALE_MS) {
                // Out of render distance for this long: another player has likely taken it.
                entry.status = SpotStatus.UNSEEN
                entry.updatedMs = nowMs
            } else if (respawnRecheckMs > 0L &&
                (entry.status == SpotStatus.EMPTY || entry.status == SpotStatus.WOKEN) &&
                entry.updatedMs > 0L && nowMs - entry.updatedMs >= respawnRecheckMs
            ) {
                entry.status = SpotStatus.UNSEEN
                entry.updatedMs = nowMs
            }
        }
    }

    fun statusOf(x: Int, y: Int, z: Int): SpotStatus = entries[pack(x, y, z)]?.status ?: SpotStatus.UNSEEN

    fun allEntries(): List<Entry> = ArrayList(entries.values)

    fun totalCount(): Int = entries.size

    fun liveSpots(): List<IntArray> = entries.values.filter { it.status == SpotStatus.LIVE }.map { it.coord() }

    fun unseenSpots(): List<IntArray> = entries.values.filter { it.status == SpotStatus.UNSEEN }.map { it.coord() }

    /** Unseen since this lobby began, as opposed to due for a respawn recheck. */
    fun neverSeenSpots(): List<IntArray> =
        entries.values.filter { it.status == SpotStatus.UNSEEN && it.updatedMs == 0L }.map { it.coord() }

    /**
     * The spots out of sight that were seen longest ago, for when every spot has been seen once: a Tiki can only have come
     * back unnoticed where nothing is loaded.
     */
    fun longestUnwatched(isLoaded: (Int, Int, Int) -> Boolean): List<IntArray> {
        val away = entries.values.filter { it.status != SpotStatus.CONTESTED && !isLoaded(it.x, it.y, it.z) }
        val oldest = away.minOfOrNull { it.seenMs } ?: return emptyList()
        return away.filter { it.seenMs - oldest <= SAME_VISIT_MS }.map { it.coord() }
    }

    fun emptyCount(): Int = entries.values.count { it.status == SpotStatus.EMPTY || it.status == SpotStatus.WOKEN }

    fun contestedCount(): Int = entries.values.count { it.status == SpotStatus.CONTESTED }

    fun exploredFraction(): Double {
        if (entries.isEmpty()) return 1.0
        val seen = entries.values.count { it.status != SpotStatus.UNSEEN }
        return seen.toDouble() / entries.size.toDouble()
    }

    companion object {
        const val LIVE_STALE_MS = 120_000L

        /** Spots last seen this close together were left behind on the same flight. */
        const val SAME_VISIT_MS = 10_000L

        @JvmStatic
        fun pack(x: Int, y: Int, z: Int): Long =
            ((x.toLong() and 0x3FFFFFFL) shl 38) or ((z.toLong() and 0x3FFFFFFL) shl 12) or ((y + 2048).toLong() and 0xFFFL)
    }
}
