package geiler.addons.client.dungeon.f7

/** F7 Phase 3 terminal anchors per section (from NoammAddons' Terminal ESP, CC0). */
object TerminalEspRules {
    val SECTIONS: Array<Array<IntArray>> = arrayOf(
        arrayOf(intArrayOf(110, 113, 73), intArrayOf(110, 119, 79), intArrayOf(90, 112, 92), intArrayOf(90, 122, 101)),
        arrayOf(intArrayOf(68, 109, 122), intArrayOf(59, 119, 123), intArrayOf(47, 109, 122), intArrayOf(39, 108, 142), intArrayOf(40, 124, 123)),
        arrayOf(intArrayOf(-2, 109, 112), intArrayOf(-2, 119, 93), intArrayOf(18, 123, 93), intArrayOf(-2, 109, 77)),
        arrayOf(intArrayOf(41, 109, 30), intArrayOf(44, 121, 30), intArrayOf(67, 109, 30), intArrayOf(72, 114, 47)),
    )

    const val ANCHOR_RADIUS_SQUARED = 1.5
    private const val LABEL_NEAR_SQUARED = 16.0 * 16.0

    /** Our "Terminal" text: always for a stand that is not loaded, and beyond the range of Hypixel's own tag. */
    @JvmStatic
    fun showLabel(standLoaded: Boolean, distanceSquared: Double): Boolean = !standLoaded || distanceSquared > LABEL_NEAR_SQUARED

    /** The section whose closest terminal is nearest the player. */
    @JvmStatic
    fun playerSection(x: Double, y: Double, z: Double): Int {
        var best = -1
        var bestDistance = Double.MAX_VALUE
        for ((index, group) in SECTIONS.withIndex()) {
            val d = group.minOf { distanceSquared(x, y, z, it) }
            if (d < bestDistance) {
                bestDistance = d
                best = index
            }
        }
        return best
    }

    private fun distanceSquared(x: Double, y: Double, z: Double, anchor: IntArray): Double {
        val dx = x - anchor[0]
        val dy = y - anchor[1]
        val dz = z - anchor[2]
        return dx * dx + dy * dy + dz * dz
    }
}

/**
 * Every Phase 3 terminal as a marker, so far sections can be drawn before their armor stands load. A marker ends when
 * its loaded stand is renamed, when the chat line for a finished terminal names a player standing next to it, or when
 * its whole section is finished. A stand that merely unloads says nothing.
 */
class TerminalMarkerBoard {
    class Marker(val section: Int, val x: Int, val y: Int, val z: Int) {
        var done = false
        var loaded = false
        /** When the stand retired it and its chat line has not arrived yet; 0 otherwise. */
        var standDoneMillis = 0L
        var chatDoneMillis = 0L
    }

    val markers: List<Marker> = TerminalEspRules.SECTIONS.withIndex()
        .flatMap { (section, group) -> group.map { Marker(section, it[0], it[1], it[2]) } }

    fun reset() = markers.forEach {
        it.done = false
        it.loaded = false
        it.standDoneMillis = 0L
        it.chatDoneMillis = 0L
    }

    /** The stand at [index] stopped reading "Inactive Terminal"; true when that retired the marker now. */
    fun standRetired(index: Int, nowMillis: Long): Boolean {
        val marker = markers[index]
        if (marker.done) return false
        marker.done = true
        marker.standDoneMillis = nowMillis
        return true
    }

    /** A stand at [index] still reads "Inactive Terminal"; true when that brought a wrongly retired marker back. */
    fun standInactive(index: Int, nowMillis: Long): Boolean {
        val marker = markers[index]
        if (!marker.done || (marker.chatDoneMillis != 0L && nowMillis - marker.chatDoneMillis < RENAME_GRACE_MILLIS)) return false
        marker.done = false
        marker.standDoneMillis = 0L
        marker.chatDoneMillis = 0L
        return true
    }

    /** Retires every leftover marker of a finished section; returns how many. */
    fun retireSection(section: Int): Int {
        val left = markers.filter { it.section == section && !it.done }
        left.forEach { it.done = true }
        return left.size
    }

    /** Index of the marker an armor stand at the position stands on, or -1. */
    fun anchorAt(x: Double, y: Double, z: Double): Int =
        nearestWithin(x, y, z, TerminalEspRules.ANCHOR_RADIUS_SQUARED, false)

    /**
     * A chat line named a player at the position. A terminal there that its stand just retired is that line's terminal;
     * otherwise the nearest unfinished one within [REACH] is marked done. Returns its index or -1.
     */
    @JvmOverloads
    fun markDoneNear(x: Double, y: Double, z: Double, nowMillis: Long = 0L): Int {
        val echo = markers.indices.filter {
            val at = markers[it].standDoneMillis
            at != 0L && nowMillis - at <= CHAT_ECHO_MILLIS && distanceSquared(x, y, z, markers[it]) <= REACH * REACH
        }.minByOrNull { distanceSquared(x, y, z, markers[it]) }
        if (echo != null) {
            markers[echo].standDoneMillis = 0L
            return echo
        }
        val best = nearestWithin(x, y, z, REACH * REACH, true)
        if (best >= 0) {
            markers[best].done = true
            markers[best].chatDoneMillis = nowMillis
        }
        return best
    }

    private fun nearestWithin(x: Double, y: Double, z: Double, maxSquared: Double, unfinishedOnly: Boolean): Int {
        var best = -1
        var bestDistance = Double.MAX_VALUE
        for (i in markers.indices) {
            if (unfinishedOnly && markers[i].done) continue
            val distance = distanceSquared(x, y, z, markers[i])
            if (distance <= maxSquared && distance < bestDistance) {
                best = i
                bestDistance = distance
            }
        }
        return best
    }

    private fun distanceSquared(x: Double, y: Double, z: Double, marker: Marker): Double {
        val dx = x - marker.x
        val dy = y - marker.y
        val dz = z - marker.z
        return dx * dx + dy * dy + dz * dz
    }

    companion object {
        /** A player clicks a terminal from within a few blocks; nobody farther than this finished it. */
        const val REACH = 9.0
        private const val CHAT_ECHO_MILLIS = 3_000L
        private const val RENAME_GRACE_MILLIS = 2_000L
        private val TERMINAL_LINE = Regex("^(\\w{1,16}) activated a terminal! \\(\\d+/\\d+\\)$")

        /** The player named by Hypixel's terminal-finished line, or null for any other line. */
        @JvmStatic
        fun terminalPlayer(line: String): String? = TERMINAL_LINE.matchEntire(line.trim())?.groupValues?.get(1)
    }
}
