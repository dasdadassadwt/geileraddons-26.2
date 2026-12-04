package geiler.addons.client.waypoint

/** Ordered-route progression, after Skyblocker's ordered waypoint groups. */
object OrderedWaypointRules {
    const val NONE = 0
    const val PREVIOUS = 1
    const val CURRENT = 2
    const val NEXT = 3

    /**
     * Returns the new current index. Each waypoint the player stands within [radius] of (measured to the block
     * centre) becomes current if the switches allow it: the next one always, a later one with skipping, an earlier one
     * (or the previous) with going backwards. [ignore] is a waypoint just left by command.
     * [positions] holds `{x, y, z}` block coordinates in route order.
     */
    @JvmStatic
    @JvmOverloads
    fun advance(
        currentIndex: Int,
        px: Double,
        py: Double,
        pz: Double,
        positions: Array<IntArray>,
        radius: Double,
        allowBackwards: Boolean,
        allowSkipping: Boolean,
        ignore: Int = -1,
    ): Int {
        val count = positions.size
        if (count == 0) return 0
        var current = currentIndex.coerceIn(0, count - 1)
        for (i in 0 until count) {
            if (i == ignore) continue
            val next = (current + 1) % count
            val previous = (current - 1 + count) % count
            val allowed = when {
                i == next -> true
                i == previous -> allowBackwards
                i > current -> allowSkipping
                else -> allowBackwards && allowSkipping
            }
            if (allowed && within(px, py, pz, positions[i], radius)) current = i
        }
        return current
    }

    @JvmStatic
    fun within(px: Double, py: Double, pz: Double, position: IntArray, radius: Double): Boolean {
        val dx = px - (position[0] + 0.5)
        val dy = py - (position[1] + 0.5)
        val dz = pz - (position[2] + 0.5)
        return dx * dx + dy * dy + dz * dz < radius * radius
    }

    /** The role of waypoint [index] around [current]: previous (red), current (white), next (green) or hidden. */
    @JvmStatic
    fun relative(index: Int, current: Int, count: Int): Int {
        if (count <= 0) return NONE
        val previous = (current - 1 + count) % count
        val next = (current + 1) % count
        return when (index) {
            current -> CURRENT
            next -> NEXT
            previous -> PREVIOUS
            else -> NONE
        }
    }
}
