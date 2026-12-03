package geiler.addons.client.slayer

/**
 * Which Slayer minibosses already alerted. A miniboss is keyed by both its label stand id and the body id paired
 * with it, because the tracker re-pairs the label to the nearest body every scan (the body id can change) and a
 * miniboss can drop out of a scan for a moment. An id is forgotten only after [graceTicks] without being seen.
 */
class SlayerMinibossMemory(private val graceTicks: Long) {
    private val lastSeen = HashMap<Int, Long>()

    /** True when neither id was seen yet; both ids are remembered at [now] either way. */
    fun isNew(labelId: Int, bodyId: Int, now: Long): Boolean {
        val fresh = labelId !in lastSeen && bodyId !in lastSeen
        lastSeen[labelId] = now
        lastSeen[bodyId] = now
        return fresh
    }

    /** Keeps an id that is still tracked (in any range) remembered; unknown ids are not added. */
    fun refresh(id: Int, now: Long) {
        if (id in lastSeen) lastSeen[id] = now
    }

    fun prune(now: Long) {
        lastSeen.values.removeIf { now - it > graceTicks }
    }

    fun clear() = lastSeen.clear()

    fun size(): Int = lastSeen.size
}
