package geiler.addons.client.performance

/** Median round-trip time over the last 30 seconds of ping samples. */
class RttWindow {
    private class Sample(val timeMillis: Long, val ping: Double)

    private val samples = ArrayDeque<Sample>()

    @Synchronized
    fun add(ping: Double, nowMillis: Long) {
        if (!ping.isFinite() || ping < 0 || ping > 1.0e6) return
        samples.addLast(Sample(nowMillis, ping))
        prune(nowMillis)
    }

    @Synchronized
    fun median(nowMillis: Long): Double {
        prune(nowMillis)
        if (samples.isEmpty()) return 0.0
        val sorted = samples.map { it.ping }.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else 0.5 * (sorted[mid - 1] + sorted[mid])
    }

    @Synchronized
    fun clear() = samples.clear()

    private fun prune(nowMillis: Long) {
        while (samples.isNotEmpty() && samples.first().timeMillis < nowMillis - WINDOW_MILLIS) samples.removeFirst()
    }

    private companion object {
        const val WINDOW_MILLIS = 30_000L
    }
}
