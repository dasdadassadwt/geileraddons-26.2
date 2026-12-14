package geiler.addons.client.macros.tiki

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Short-range movement rules shared by the route walker and the puzzle stand, free of Minecraft types. */
object TikiMoveRules {
    enum class Step { WALK, CREEP, STOP }

    /** Blocks a walking player still slides after releasing the keys, per block/tick of speed (ground friction 0.546). */
    private const val COAST_PER_SPEED = 1.2
    private const val CREEP_BLOCKS = 1.0

    /** A standing player only starts walking again this far outside the band. */
    private const val RESTART_SLACK = 0.35

    /**
     * How to close in on a target [dist] blocks away that should end up between [near] and [far]. Keys are released early
     * enough for the slide to carry the player in, so the walk brakes instead of running past and coming back.
     */
    @JvmStatic
    fun step(dist: Double, closingSpeed: Double, near: Double, far: Double, moving: Boolean): Step {
        if (dist <= far || (!moving && dist <= far + RESTART_SLACK)) return Step.STOP
        val goal = near + (far - near) * 0.8
        val carried = dist - max(0.0, closingSpeed) * COAST_PER_SPEED
        return when {
            carried <= goal -> Step.STOP
            carried <= goal + CREEP_BLOCKS -> Step.CREEP
            else -> Step.WALK
        }
    }

    /** A teleport this short over level ground is something a player simply walks. */
    @JvmStatic
    fun walkInsteadOfTeleport(grounded: Boolean, flatDist: Double, heightDiff: Double, clearGroundLine: Boolean): Boolean =
        grounded && clearGroundLine && flatDist <= WALK_NOT_TELEPORT_BLOCKS && abs(heightDiff) <= 1.0

    /** A visible Tiki this close holds the camera; the keys strafe around it. */
    @JvmStatic
    fun lockOnTarget(dist: Double, visible: Boolean): Boolean = visible && dist <= LOCK_BLOCKS

    /**
     * Extra seconds on top of an Etherwarp's own cost for moves the recorded routes almost never use: warping up
     * (8 of 364 recorded warps), warping under 6 m, and dipping down to a spot that is not the Tiki when the goal is
     * higher again (the climb back costs right-clicks the plan does not see).
     */
    @JvmStatic
    fun etherwarpStylePenalty(fromFeetY: Double, landFeetY: Double, hopDist: Double, landsOnTiki: Boolean, goalFeetY: Double): Double {
        var penalty = 0.0
        val rise = landFeetY - fromFeetY
        if (rise > 2.0) penalty += min(UP_EW_PENALTY_CAP, UP_EW_PENALTY + (rise - 2.0) * UP_EW_PER_BLOCK)
        if (hopDist < 6.0) penalty += TINY_EW_PENALTY
        if (!landsOnTiki && fromFeetY - landFeetY > 3.0 && goalFeetY - landFeetY > 3.0) penalty += DIP_EW_PENALTY
        return penalty
    }

    /**
     * Ticks of fall an Etherwarp aim must survive after leaving an AOTV flight: one to sneak, about 4 to switch to
     * the wand, and one per 25 degrees of turn. Fewer and a floor near an edge goes out of sight before the click.
     */
    @JvmStatic
    fun etherHandoffHoldTicks(turnDeg: Double, holdingWand: Boolean): Int {
        val switchTicks = if (holdingWand) 0 else 4
        val turnTicks = kotlin.math.ceil(abs(turnDeg) / 25.0).toInt()
        return (2 + switchTicks + turnTicks).coerceIn(6, 12)
    }

    /** A short human pause after a capture before the next move ([r] uniform in 0..1). */
    @JvmStatic
    fun reactionPauseMs(r: Double): Long = 90L + (r.coerceIn(0.0, 1.0) * 130.0).toLong()

    /** Click gap inside min..max; [legBias] (0..1, drawn once per leg) makes some legs calmer than others. */
    @JvmStatic
    fun spamGapMs(minMs: Int, maxMs: Int, legBias: Double, r: Double): Long {
        val hi = max(minMs, maxMs)
        val t = (legBias.coerceIn(0.0, 1.0) * 0.5 + r.coerceIn(0.0, 1.0) * 0.5).coerceIn(0.0, 1.0)
        return (minMs + (hi - minMs) * t).toLong().coerceIn(minMs.toLong(), hi.toLong())
    }

    /** Seconds a straight AOTV flight over [dist] blocks takes: one right-click per [reach] blocks plus the finishing warp. */
    @JvmStatic
    fun flightEstimateSeconds(dist: Double, reach: Double): Double =
        kotlin.math.ceil(max(0.0, dist) / max(1.0, reach)) * FLIGHT_HOP_SECONDS + FLIGHT_FINISH_SECONDS

    /** A recorded pair route is taken without asking the live planner only when it is about as quick as flying. */
    @JvmStatic
    fun pairShortCircuits(pairCost: Double, dist: Double, reach: Double): Boolean =
        pairCost <= flightEstimateSeconds(dist, reach) * PAIR_SHORT_CIRCUIT_RATIO

    /**
     * Whether sneak stays down this tick: once pressed it is held [SNEAK_MIN_HOLD] ticks and once let go it stays up
     * [SNEAK_MIN_RELEASE] ticks, so the key is never tapped for a single tick.
     */
    @JvmStatic
    fun sneakHold(held: Boolean, want: Boolean, heldTicks: Int, releasedTicks: Int): Boolean = when {
        held && !want && heldTicks < SNEAK_MIN_HOLD -> true
        !held && want && releasedTicks < SNEAK_MIN_RELEASE -> false
        else -> want
    }

    /**
     * How long an Etherwarp aim settles before the click ([r] uniform in 0..1). Falling, the floor may drop out of
     * sight, so the wait fits in a third of the [holdTicks] fall window and is never under one tick.
     */
    @JvmStatic
    fun etherClickDwellMs(r: Double, airborne: Boolean, holdTicks: Int): Long {
        val ground = 90L + (r.coerceIn(0.0, 1.0) * 70.0).toLong()
        if (!airborne) return ground
        return min(ground, max(50L, holdTicks * 50L / 3L))
    }

    const val WALK_NOT_TELEPORT_BLOCKS = 8.0
    const val LOCK_BLOCKS = 12.0
    private const val UP_EW_PENALTY = 1.0
    private const val UP_EW_PER_BLOCK = 0.08
    private const val UP_EW_PENALTY_CAP = 3.0
    private const val FLIGHT_HOP_SECONDS = 0.22
    private const val FLIGHT_FINISH_SECONDS = 0.62
    private const val PAIR_SHORT_CIRCUIT_RATIO = 1.5
    private const val SNEAK_MIN_HOLD = 6
    private const val SNEAK_MIN_RELEASE = 4
    private const val TINY_EW_PENALTY = 1.1
    private const val DIP_EW_PENALTY = 0.9
}

/** One sneak key with [TikiMoveRules.sneakHold] applied; [apply] once per tick with what the caller wants. */
class SneakLatch {
    private var held = false
    private var heldTicks = 0
    private var releasedTicks = 99

    fun apply(want: Boolean): Boolean {
        val next = TikiMoveRules.sneakHold(held, want, heldTicks, releasedTicks)
        if (next) {
            heldTicks = if (held) heldTicks + 1 else 1
            releasedTicks = 0
        } else {
            releasedTicks = if (held) 1 else releasedTicks + 1
            heldTicks = 0
        }
        held = next
        return next
    }

    /** Takes over a key already held (an Etherwarp's sneak) without counting it as a fresh press. */
    fun adoptHeld() {
        held = true
        heldTicks = maxOf(heldTicks, 1)
        releasedTicks = 0
    }

    fun reset() {
        held = false
        heldTicks = 0
        releasedTicks = 99
    }
}
