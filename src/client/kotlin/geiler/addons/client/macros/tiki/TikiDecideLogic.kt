package geiler.addons.client.macros.tiki

import java.util.Locale
import kotlin.math.floor

/** Pure rules for the hunt decide step: nearby-first target, teleport off-route threshold, chat echo filter. */
object TikiDecideLogic {
    const val NEARBY_MAX_DIST = 8.0
    const val OFF_ROUTE_ERR = 3.0
    const val OFF_ROUTE_AOTV_ERR = 4.0
    const val CHAT_MIN_GAP_MS = 150L
    const val HARD_BACKOFF_MS = 1_500L

    /**
     * Picks active loaded candidates for hunting without immediately rebounding onto a spot that just backed off
     * (`< 1.5 s`) when any other live or explore target exists in the lobby.
     */
    @JvmStatic
    fun <T> selectActiveLoadedTargets(
        freshLoaded: List<T>,
        loadedNotHardBackedOff: List<T>,
        allLoaded: List<T>,
        hasAlternativeTarget: Boolean,
    ): List<T> {
        if (freshLoaded.isNotEmpty()) return freshLoaded
        if (loadedNotHardBackedOff.isNotEmpty()) return loadedNotHardBackedOff
        return if (hasAlternativeTarget) emptyList() else allLoaded
    }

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

    /** A teleport that landed more than [OFF_ROUTE_ERR] (3.0 m) from its prediction is off the planned route. */
    @JvmStatic
    fun tpOffRoute(errMeters: Double): Boolean = errMeters > OFF_ROUTE_ERR

    /**
     * Off-route by the click ray from (fx,fy,fz) through the predicted landing (px,py,pz): the real landing (ax,ay,az)
     * is off route when it is more than [OFF_ROUTE_AOTV_ERR] (4.0 m) to the side of that ray, or stopped more than
     * [OFF_ROUTE_AOTV_ERR] short of the prediction. Flying further along the ray stays on route.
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
        return side > OFF_ROUTE_AOTV_ERR || along < len - OFF_ROUTE_AOTV_ERR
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

    /** True once the same candidate was cut off more than [STUCK_LIMIT] times: drop it so the pass can end. */
    fun overStuckLimit(atPhase: Int, atIndex: Int): Boolean = stuck >= STUCK_LIMIT && atPhase == phase && atIndex == index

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
        const val PHASE_NEARBY = 9
        const val TICK_BUDGET_MS = 12L
        /** One stuck candidate's own time; 40 ms froze a frame (`plan tick ms=35` in the logs). */
        const val STUCK_BUDGET_MS = 22L
        /** Cut-offs of one candidate before it is dropped for [FAIL_TTL_MS]; 26 in a row froze the macro 13 s. */
        const val STUCK_LIMIT = 3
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

/**
 * One planner call spread over several ticks: tiers already run keep their options, so a call cut by the deadline goes
 * on with the next tier instead of starting over. A tier that runs out of a fresh budget twice is given up.
 */
class TikiPlanJob<T>(tierCount: Int, val createdMs: Long) {
    private val done = BooleanArray(tierCount)
    private val strikes = IntArray(tierCount)
    val options = ArrayList<T>(4)

    fun shouldRun(tier: Int): Boolean = !done[tier]

    fun finished(tier: Int, option: T?) {
        done[tier] = true
        if (option != null) options.add(option)
    }

    /** The deadline hit inside [tier]; true when that gave it up (its second overrun on a [fresh] budget). */
    fun overran(tier: Int, fresh: Boolean): Boolean {
        if (!fresh) return false
        if (++strikes[tier] < MAX_STRIKES) return false
        done[tier] = true
        return true
    }

    fun allDone(): Boolean = done.all { it }

    private companion object {
        const val MAX_STRIKES = 2
    }
}

/** A few [TikiPlanJob]s by key (target and start cell); a job older than [TTL_MS] starts over on a changed world. */
class TikiPlanJobs<T>(private val tierCount: Int) {
    private val jobs = HashMap<Long, TikiPlanJob<T>>()

    fun get(key: Long, nowMs: Long): TikiPlanJob<T> {
        val cur = jobs[key]
        if (cur != null && nowMs - cur.createdMs <= TTL_MS) return cur
        if (jobs.size >= CAP) jobs.entries.removeIf { nowMs - it.value.createdMs > TTL_MS }
        if (jobs.size >= CAP) jobs.clear()
        return TikiPlanJob<T>(tierCount, nowMs).also { jobs[key] = it }
    }

    fun drop(key: Long) {
        jobs.remove(key)
    }

    fun clear() {
        jobs.clear()
    }

    companion object {
        const val TTL_MS = 2500L
        private const val CAP = 16
    }
}

/** The tiers of [TikiLivePlanner.planToTiki] in run order, and the time each takes (logged at most every 5 s). */
object TikiPlanTiers {
    const val DIRECT = 0
    const val PAIR = 1
    const val TWO_HOP = 2
    const val CURVE = 3
    const val ASTAR = 4
    const val CORRIDOR = 5
    const val COUNT = 6

    /** A tier that ran this long before the deadline had a real budget; less and the overrun is not its fault. */
    const val FAIR_MS = 8L
    private val NAMES = arrayOf("direct", "pair", "two", "curve", "astar", "corridor")
    private val spentMs = LongArray(COUNT)

    fun addTime(tier: Int, ms: Long) {
        spentMs[tier] += ms
    }

    fun noteSkipped(tier: Int) {
        TikiMacro.diagnostics("plan tier skipped fn=${NAMES[tier]} after two overruns")
    }

    /** Time spent per tier since the last line: shows which tier makes planning slow. */
    fun logTimes() {
        if (!TikiPairRoutes.shouldLog("tiers", net.minecraft.util.Util.getMillis())) return
        TikiMacro.diagnostics("plan tiers ms " + NAMES.indices.joinToString(" ") { "${NAMES[it]}=${spentMs[it]}" })
        spentMs.fill(0L)
    }
}
