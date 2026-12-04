package geiler.addons.client.tree

/** One tree type's saved gift count and active time: the last session and every session before it. */
class TreeStats {
    private var sessionCountValue = 0
    private var sessionMillisValue = 0L
    private var storedCountValue = 0
    private var storedMillisValue = 0L

    fun totalCount(): Int = storedCountValue + sessionCountValue

    fun totalMillis(): Long = storedMillisValue + sessionMillisValue

    /** Folds the session into the stored totals. */
    fun rollOver() {
        storedMillisValue += sessionMillisValue
        storedCountValue += sessionCountValue
        sessionMillisValue = 0L
        sessionCountValue = 0
    }

    fun rawSessionCount(): Int = sessionCountValue

    fun rawSessionMillis(): Long = sessionMillisValue

    fun rawStoredCount(): Int = storedCountValue

    fun rawStoredMillis(): Long = storedMillisValue

    fun restore(sessionCount: Int, sessionMillis: Long, storedCount: Int, storedMillis: Long) {
        sessionCountValue = maxOf(0, sessionCount)
        sessionMillisValue = maxOf(0L, sessionMillis)
        storedCountValue = maxOf(0, storedCount)
        storedMillisValue = maxOf(0L, storedMillis)
    }
}
