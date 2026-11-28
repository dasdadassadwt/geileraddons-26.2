package geiler.addons.client.module.impl

import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Click timing for Auto Clicker and Trigger Bot, without Minecraft types. Each gap picks a rate inside the CPS range,
 * adds normal jitter (12 % spread), stays inside a clamp around the range, and now and then takes a short pause, so
 * the clicks never land on a fixed beat. The numbers are this project's own choice, not fitted to a recorded dataset.
 */
object ClickTimingRules {
    const val MIN_GAP_MS = 20L
    const val MAX_CLICKS_PER_TICK = 3
    private const val JITTER = 0.12
    private const val PAUSE_CHANCE = 0.02

    /** Milliseconds until the next click for a CPS range ([minCps] and [maxCps] may come in either order). */
    @JvmStatic
    fun gap(minCps: Double, maxCps: Double, rnd: Random): Long {
        val lo = min(minCps, maxCps).coerceIn(1.0, 50.0)
        val hi = max(minCps, maxCps).coerceIn(1.0, 50.0)
        val cps = lo + (hi - lo) * rnd.nextDouble()
        var ms = 1000.0 / cps * (1.0 + JITTER * rnd.nextGaussian())
        ms = ms.coerceIn(1000.0 / (hi * 1.2), 1000.0 / (lo * 0.8))
        if (rnd.nextDouble() < PAUSE_CHANCE) ms += 60.0 + 120.0 * rnd.nextDouble()
        return max(MIN_GAP_MS, ms.roundToLong())
    }

    /** A random delay inside [loMs, hiMs] (either order), used for the trigger bot's reaction time. */
    @JvmStatic
    fun between(loMs: Long, hiMs: Long, rnd: Random): Long {
        val lo = min(loMs, hiMs).coerceAtLeast(0L)
        val hi = max(loMs, hiMs).coerceAtLeast(0L)
        return lo + (rnd.nextDouble() * (hi - lo + 1)).toLong().coerceAtMost(hi - lo)
    }

    /** Due clicks per client tick; clicks that fall due between ticks are sent together, as real fast clicks are. */
    class Schedule {
        private var nextAt = -1L

        val running: Boolean get() = nextAt >= 0

        /** Starts the schedule: the first click falls due after [delayMs]. */
        fun start(nowMs: Long, delayMs: Long) {
            nextAt = nowMs + delayMs.coerceAtLeast(0L)
        }

        fun stop() {
            nextAt = -1L
        }

        /** Clicks due by [nowMs], at most [MAX_CLICKS_PER_TICK]; after a stall the beat restarts from now. */
        fun due(nowMs: Long, gap: () -> Long): Int {
            if (nextAt < 0) return 0
            var clicks = 0
            while (nowMs >= nextAt && clicks < MAX_CLICKS_PER_TICK) {
                clicks++
                nextAt += gap()
            }
            if (nowMs >= nextAt) nextAt = nowMs + gap()
            return clicks
        }
    }
}
