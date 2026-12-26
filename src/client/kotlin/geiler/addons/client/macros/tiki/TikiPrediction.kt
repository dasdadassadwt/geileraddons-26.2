package geiler.addons.client.macros.tiki

import geiler.addons.client.tiki.TikiSolver
import java.util.ArrayDeque

/**
 * The skull state the server will show once it has handled every click already sent. The solver plans from [predicted],
 * so a run is never clicked once too often while its last click is still on the way, and nothing has to wait for it.
 */
class TikiClickPredictor {
    enum class Result { SAME, ADVANCED, LOST, DIVERGED }

    /** states[0] is the last state the server confirmed; states[k] is the state after k more of the sent clicks. */
    private val states = ArrayList<IntArray>()
    private val sentMs = ArrayDeque<Long>()
    private var offState: IntArray? = null
    private var offReads = 0

    val pending: Int get() = sentMs.size

    fun clear() {
        states.clear()
        sentMs.clear()
        offState = null
        offReads = 0
    }

    fun predicted(): IntArray? = states.lastOrNull()

    fun clicked(index: Int, direction: Int, rule: TikiSolver.Rule, nowMs: Long) {
        val from = states.lastOrNull() ?: return
        states.add(TikiSolver.applyMove(from, index, direction, rule))
        sentMs.addLast(nowMs)
    }

    /**
     * Compares a skull read with the predicted states. [Result.LOST]: a click had no effect within [confirmMs].
     * [Result.DIVERGED]: the skulls settled in a state none of the clicks leads to. Both restart from [read].
     */
    fun observe(read: IntArray, nowMs: Long, confirmMs: Long): Result {
        if (states.isEmpty()) {
            restart(read)
            return Result.SAME
        }
        val step = states.indexOfFirst { it.contentEquals(read) }
        if (step >= 0) {
            offState = null
            offReads = 0
            if (step > 0) {
                repeat(step) {
                    states.removeAt(0)
                    sentMs.removeFirst()
                }
                return Result.ADVANCED
            }
            if (sentMs.isNotEmpty() && nowMs - sentMs.peekFirst() > confirmMs) {
                restart(read)
                return Result.LOST
            }
            return Result.SAME
        }
        if (offState?.contentEquals(read) == true) offReads++ else {
            offState = read.copyOf()
            offReads = 1
        }
        if (offReads < SETTLE_READS) return Result.SAME
        restart(read)
        return Result.DIVERGED
    }

    private fun restart(read: IntArray) {
        clear()
        states.add(read.copyOf())
    }

    companion object {
        /** One click turns two heads, whose updates can arrive in different ticks. */
        const val SETTLE_READS = 5

        /** How long a sent click may stay without an answer before it counts as lost. */
        @JvmStatic
        fun confirmWindowMs(pingMs: Double): Long = (pingMs * 2.0 + 400.0).toLong().coerceIn(600L, 2_500L)
    }
}

/**
 * Where the player's own Pocket Black Hole stands. A new throw moves it, a refused throw leaves it where it was, so
 * another player's hole near a Tiki is never taken for ours.
 */
class TikiOwnBlackHole {
    private class Throw(val x: Double, val y: Double, val z: Double, val ms: Long)

    private val throws = ArrayDeque<Throw>()

    /** A hologram was seen at one of our holes, so a missing one means the throw did not work. */
    var hologramKnown = false

    fun clear() {
        throws.clear()
        hologramKnown = false
    }

    fun thrown(x: Double, y: Double, z: Double, nowMs: Long) {
        throws.addLast(Throw(x, y, z, nowMs))
        while (throws.size > 8) throws.removeFirst()
    }

    /** Takes back the newest throw; false when none is recent enough for the refusal to be about it. */
    fun refused(nowMs: Long): Boolean {
        val last = throws.peekLast() ?: return false
        if (nowMs - last.ms > REFUSAL_WINDOW_MS) return false
        throws.removeLast()
        return true
    }

    fun isNear(x: Double, y: Double, z: Double, nowMs: Long): Boolean {
        val last = throws.peekLast() ?: return false
        if (nowMs - last.ms > LIFETIME_MS) return false
        val dx = last.x - x
        val dy = last.y - y
        val dz = last.z - z
        return dx * dx + dy * dy + dz * dz <= NEAR_BLOCKS * NEAR_BLOCKS
    }

    companion object {
        const val REFUSAL_WINDOW_MS = 2_000L
        const val LIFETIME_MS = 175_000L
        const val NEAR_BLOCKS = 9.0
    }
}
