package geiler.addons.client.tiki

/** Where in the audio each Tiki spawn starts: a spawn soon after the last one goes on where that part stopped. */
class TikiSpawnAudio {
    private var lastSpawnMs: Long? = null
    private var startMs = 0L
    private var partMs = 0L

    /**
     * The start of the part for a spawn at [nowMs]. A part cut short by the next spawn goes on from the cut; with
     * [overlap] it is not cut, so the next one starts where it will end.
     */
    fun next(nowMs: Long, lengthMs: Long, continueMs: Long, overlap: Boolean): Long {
        val gap = lastSpawnMs?.let { nowMs - it }
        startMs = if (gap != null && gap <= continueMs) startMs + (if (overlap) partMs else minOf(gap, partMs)) else 0L
        lastSpawnMs = nowMs
        partMs = lengthMs
        return startMs
    }

    fun clear() {
        lastSpawnMs = null
    }
}
