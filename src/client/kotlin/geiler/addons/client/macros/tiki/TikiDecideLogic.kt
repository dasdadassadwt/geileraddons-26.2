package geiler.addons.client.macros.tiki

import java.util.Locale
import kotlin.math.floor

/** Pure rules for the hunt decide step: nearby-first target, teleport off-route threshold, chat echo filter. */
object TikiDecideLogic {
    const val NEARBY_MAX_DIST = 8.0
    const val OFF_ROUTE_ERR = 2.5
    const val CHAT_MIN_GAP_MS = 150L

    private val ECHO_KEEP = listOf(
        "hunt", "preplan ready", "commit target", "commit end", "commit retry", "trained_pair", "explore", "approach-live",
        "recover", "plan backoff", "switch", "abort", "tp off-route", "travel failed", "lobby hop",
    )
    private val ECHO_DROP = listOf("status", "tp-verify", "aotv curve", "commit suppressed")

    /** Index of the nearest distance within [maxDist] that is not in [skip]; -1 when none. */
    @JvmStatic
    fun pickNearbyTarget(distances: List<Double>, maxDist: Double, skip: Set<Int>): Int {
        var best = -1
        for (i in distances.indices) {
            if (i in skip || distances[i] > maxDist) continue
            if (best < 0 || distances[i] < distances[best]) best = i
        }
        return best
    }

    @JvmStatic
    fun pickNearbyTarget(distances: List<Double>): Int = pickNearbyTarget(distances, NEARBY_MAX_DIST, emptySet())

    /** A teleport that landed more than 2.5 m from its prediction is off the planned route. */
    @JvmStatic
    fun tpOffRoute(errMeters: Double): Boolean = errMeters > OFF_ROUTE_ERR

    /**
     * Off-route by the click ray from (fx,fy,fz) through the predicted landing (px,py,pz): the real landing (ax,ay,az)
     * is off route when it is more than 2.5 m to the side of that ray, or stopped more than 2.5 m short of the
     * prediction. Flying further along the ray (the server passed something the client trace stopped on) is on route.
     */
    @JvmStatic
    fun tpOffRay(fx: Double, fy: Double, fz: Double, px: Double, py: Double, pz: Double, ax: Double, ay: Double, az: Double): Boolean {
        val dx = px - fx
        val dy = py - fy
        val dz = pz - fz
        val len = Math.sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1.0E-6) return tpOffRoute(Math.sqrt((ax - px) * (ax - px) + (ay - py) * (ay - py) + (az - pz) * (az - pz)))
        val ux = dx / len
        val uy = dy / len
        val uz = dz / len
        val rx = ax - fx
        val ry = ay - fy
        val rz = az - fz
        val along = rx * ux + ry * uy + rz * uz
        val sx = rx - along * ux
        val sy = ry - along * uy
        val sz = rz - along * uz
        val side = Math.sqrt(sx * sx + sy * sy + sz * sz)
        return side > OFF_ROUTE_ERR || along < len - OFF_ROUTE_ERR
    }

    /** Decisions go to chat at most once per 150 ms; status and per-tick noise never do. */
    @JvmStatic
    fun shouldEchoToChat(line: String, lastMs: Long, nowMs: Long): Boolean {
        if (nowMs - lastMs < CHAT_MIN_GAP_MS) return false
        val l = line.lowercase(Locale.ROOT)
        if (ECHO_DROP.any { l.startsWith(it) }) return false
        return ECHO_KEEP.any { l.contains(it) }
    }
}

/**
 * Cursor, back-off and failure cache for the hunt decide step, so a lobby with nothing plannable does not run the
 * whole planner stack every tick. Phases run in ascending order; a saved cursor resumes where the budget ran out.
 */
class TikiPlanThrottle {
    var phase = 0
        private set
    var index = 0
        private set
    private var stuck = 0
    private var nextAllowedMs = 0L
    private var stepMs = 0L
    private val failed = HashMap<FailKey, Long>()
    private var cell = 0L
    private var anchorX = 0.0
    private var anchorY = 0.0
    private var anchorZ = 0.0
    private var lastLoaded = -1
    private var lastUnseen = -1

    private data class FailKey(val coord: Long, val cell: Long, val phase: Int)

    /** Feeds this tick's context; clears cursor, back-off and cache when it changed. True when it cleared. */
    fun observe(loaded: Int, unseen: Int, x: Double, y: Double, z: Double): Boolean {
        cell = packCell(x, y, z)
        val dx = x - anchorX
        val dy = y - anchorY
        val dz = z - anchorZ
        val moved = dx * dx + dy * dy + dz * dz > MOVE_RESET * MOVE_RESET
        if (loaded == lastLoaded && unseen == lastUnseen && !moved) return false
        lastLoaded = loaded
        lastUnseen = unseen
        anchorX = x
        anchorY = y
        anchorZ = z
        reset()
        return true
    }

    fun reset() {
        phase = 0
        index = 0
        stuck = 0
        nextAllowedMs = 0L
        stepMs = 0L
        failed.clear()
    }

    fun backingOff(nowMs: Long): Boolean = nowMs < nextAllowedMs

    /** A full pass found no plan: wait 400 ms, doubling to [capMs] (2000 ms by default). Returns the wait. */
    @JvmOverloads
    fun noPlan(nowMs: Long, capMs: Long = BACKOFF_MAX_MS): Long {
        stepMs = if (stepMs == 0L) BACKOFF_FIRST_MS else minOf(capMs, stepMs * 2)
        nextAllowedMs = nowMs + stepMs
        phase = 0
        index = 0
        stuck = 0
        return stepMs
    }

    /** A plan was taken: forget back-off and the cursor. */
    fun planFound() {
        phase = 0
        index = 0
        stuck = 0
        stepMs = 0L
        nextAllowedMs = 0L
    }

    /** Where to resume [forPhase]: -1 when a later phase is already in progress (this one finished empty). */
    fun startIndex(forPhase: Int): Int = when {
        phase > forPhase -> -1
        phase == forPhase -> index
        else -> 0
    }

    fun save(atPhase: Int, atIndex: Int) {
        stuck = if (atPhase == phase && atIndex == index) stuck + 1 else 0
        phase = atPhase
        index = atIndex
    }

    /** True when the same candidate was cut off by the budget twice in a row. */
    fun isStuck(atPhase: Int, atIndex: Int): Boolean = stuck >= 2 && atPhase == phase && atIndex == index

    /** A stuck candidate gets its own [STUCK_BUDGET_MS] instead of the shared deadline. */
    fun deadlineFor(atPhase: Int, atIndex: Int, shared: Long): Long =
        if (isStuck(atPhase, atIndex)) TikiRouteRepairLogic.deadlineAfterMs(STUCK_BUDGET_MS) else shared

    fun markFailed(coord: Long, atPhase: Int, nowMs: Long) {
        if (failed.size >= FAIL_CAP) failed.clear()
        failed[FailKey(coord, cell, atPhase)] = nowMs + FAIL_TTL_MS
    }

    fun isFailed(coord: Long, atPhase: Int, nowMs: Long): Boolean {
        val key = FailKey(coord, cell, atPhase)
        val until = failed[key] ?: return false
        if (nowMs >= until) {
            failed.remove(key)
            return false
        }
        return true
    }

    companion object {
        const val PHASE_DIRECT = 0
        const val PHASE_MULTI = 1
        const val PHASE_APPROACH = 2
        const val PHASE_ORBIT = 3
        const val PHASE_CLUSTER = 4
        const val PHASE_CENTER = 5
        const val PHASE_NEARBY = 9
        const val TICK_BUDGET_MS = 12L
        const val STUCK_BUDGET_MS = 40L
        const val BACKOFF_FIRST_MS = 400L
        const val BACKOFF_MAX_MS = 2000L
        const val FAIL_TTL_MS = 3000L
        const val MOVE_RESET = 4.0
        private const val FAIL_CAP = 512

        /** The 2-block cell of a position. */
        @JvmStatic
        fun packCell(x: Double, y: Double, z: Double): Long {
            val cx = floor(x / 2.0).toLong() and 0x1FFFFF
            val cy = floor(y / 2.0).toLong() and 0x1FFFFF
            val cz = floor(z / 2.0).toLong() and 0x1FFFFF
            return (cx shl 42) or (cy shl 21) or cz
        }
    }
}
