package geiler.addons.client.lod

/**
 * Own versus guest islands (plan section 4). Hypixel names no owner, so a guest island is recognised by content: its
 * signature (chunk position to digest, for the first chunks received) is compared with each stored guest slot.
 */
object IslandIdentityRules {
    const val MATCH_FRACTION = 0.60
    /** Fewer compared chunks than this never decide a match. */
    const val MIN_COMPARED = 4
    const val MAX_GUEST_SLOTS = 24

    /** The slot whose signature matches best at or above [MATCH_FRACTION], or null for a new slot. */
    @JvmStatic
    fun bestSlot(signature: Map<Long, Long>, slots: Map<String, Map<Long, Long>>): String? {
        var best: String? = null
        var bestFraction = -1.0
        for ((slot, stored) in slots) {
            var compared = 0
            var equal = 0
            for ((chunk, digest) in signature) {
                val other = stored[chunk] ?: continue
                compared++
                if (other == digest) equal++
            }
            if (compared < MIN_COMPARED) continue
            val fraction = equal.toDouble() / compared
            if (fraction >= MATCH_FRACTION && fraction > bestFraction) {
                best = slot
                bestFraction = fraction
            }
        }
        return best
    }

    /** Slots to drop, least recently used first, so at most [cap] remain. */
    @JvmStatic
    fun evict(lastUsed: Map<String, Long>, cap: Int): List<String> {
        val excess = lastUsed.size - cap
        if (excess <= 0) return emptyList()
        return lastUsed.entries.sortedBy { it.value }.take(excess).map { it.key }
    }

    @JvmStatic
    fun ownSlot(profile: String): String = "own:$profile"

    /** The sidebar title says GUEST on someone else's island; only a hint, content matching decides. */
    @JvmStatic
    fun guestHint(sidebarTitle: String?): Boolean = sidebarTitle != null && sidebarTitle.contains("GUEST")
}
