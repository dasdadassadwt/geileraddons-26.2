package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.rotation.RotationConfig
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure closed-loop math for curved Instant Transmission spam ([TikiTransitGraph.EdgeKind.AOTV_CHAIN]) and
 * aerial rotation tuning:
 * - Advances the active curve waypoint index using both 3D proximity and forward-progress segment projection so
 *   gravity drop never traps the camera aiming backwards at an already-passed waypoint.
 * - Blends the aim lookahead smoothly from point i toward point i+1 so the camera sweeps continuously up -> around -> down.
 * - Gates rapid mid-air right-clicks without waiting to touch the ground, while guarding against obstacles, shut zones, and lag.
 */
object TikiCurveLogic {
    /** Distance below which the lookahead starts blending toward the next curve point for a smooth arc sweep. */
    private const val BLEND_RADIUS = 10.0

    /**
     * Builds a fast, smooth aerial rotation profile derived from [base] for mid-air AOTV curves and mid-air Etherwarp
     * catches so the player completes flicks in ~70-120 ms before gravity drops them past the target ledge.
     */
    /**
     * Smooth, humanized aerial rotation profile derived from [base], used strictly while airborne so curved AOTV
     * hops and falling Etherwarp catches track gravity naturally without robotic snap speeds.
     */
    @JvmStatic
    fun aerialRotationSettings(base: RotationConfig.Settings): RotationConfig.Settings {
        val fast = base.copy()
        fast.paceMin = max(base.paceMin * 1.45, 1.45).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.paceMax = max(max(base.paceMax * 1.65, 1.85), fast.paceMin).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.timeMinMs = min(base.timeMinMs, 55.0).coerceAtLeast(RotationConfig.TIME_LOW)
        fast.timeMaxMs = min(base.timeMaxMs, 210.0).coerceAtLeast(fast.timeMinMs)
        fast.reactionMinMs = 0.0
        fast.reactionMaxMs = 0.0
        fast.overshootChanceMin = 0.0
        fast.overshootChance = 0.0
        fast.pausesPerSecondMin = 0.0
        fast.pausesPerSecond = 0.0
        fast.curveStrengthMin = if (base.curveStrengthMin > 0.0) base.curveStrengthMin.coerceIn(0.20, 0.35) else 0.0
        fast.curveStrength = if (base.curveStrength > 0.0) base.curveStrength.coerceIn(0.25, 0.45) else 0.0
        fast.aimWanderMin = 0.0
        fast.aimWander = 0.0
        fast.normalize()
        return fast
    }

    /**
     * Mid-air Etherwarp aim: crisp enough to catch falling ledges naturally (`75 ms` floor) while remaining noticeably
     * calmer than an AOTV curve flick.
     */
    @JvmStatic
    fun etherAerialRotationSettings(base: RotationConfig.Settings): RotationConfig.Settings {
        val calm = base.copy()
        calm.paceMin = max(base.paceMin * 1.15, 1.20).coerceAtMost(1.40).coerceAtLeast(RotationConfig.SPEED_LOW)
        calm.paceMax = max(min(base.paceMax * 1.30, 1.55), calm.paceMin)
        calm.timeMinMs = max(min(base.timeMinMs, ETHER_TURN_MIN_MS), 65.0)
        calm.timeMaxMs = max(min(base.timeMaxMs, 220.0), calm.timeMinMs)
        calm.reactionMinMs = 20.0
        calm.reactionMaxMs = 55.0
        calm.overshootChanceMin = 0.0
        calm.overshootChance = 0.0
        calm.pausesPerSecondMin = 0.0
        calm.pausesPerSecond = 0.0
        calm.normalize()
        return calm
    }

    private const val ETHER_TURN_MIN_MS = 75.0

    /**
     * Humanized continuation profile for back-to-back grounded chained Etherwarps (skips idle reaction delay
     * between consecutive hops while keeping curved speed close to the user's Rotation Engine preset).
     */
    @JvmStatic
    fun fastChainRotationSettings(base: RotationConfig.Settings): RotationConfig.Settings {
        val fast = base.copy()
        fast.paceMin = max(base.paceMin * 1.15, 1.15).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.paceMax = max(max(base.paceMax * 1.25, 1.45), fast.paceMin).coerceAtMost(RotationConfig.SPEED_HIGH)
        fast.timeMinMs = min(base.timeMinMs, 70.0).coerceAtLeast(RotationConfig.TIME_LOW)
        fast.timeMaxMs = min(base.timeMaxMs, 260.0).coerceAtLeast(fast.timeMinMs)
        fast.reactionMinMs = 0.0
        fast.reactionMaxMs = 0.0
        fast.overshootChanceMin = 0.0
        fast.overshootChance = 0.0
        fast.pausesPerSecondMin = 0.0
        fast.pausesPerSecond = 0.0
        fast.curveStrengthMin = min(base.curveStrengthMin, 0.35)
        fast.curveStrength = min(base.curveStrength, 0.65)
        fast.aimWanderMin = 0.0
        fast.aimWander = 0.0
        fast.normalize()
        return fast
    }

    /**
     * Allows pipelining up to 3 in-flight clicks on straight open segments (`<= 28°` bend, `>= 2` hops ahead)
     * so 8–10 CPS spam flies smoothly, `2` in-flight on moderate curves (`<= 45°`), and `1` on sharp turns or final hop.
     */
    @JvmStatic
    fun maxPipelineForSegment(
        curve: List<TikiTransitGraph.CurveSample>,
        index: Int,
        px: Double,
        py: Double,
        pz: Double,
    ): Int {
        if (curve.isEmpty() || index < 0 || index + 1 >= curve.size) return 1
        val cur = curve[index]
        val next = curve[index + 1]
        val prevX = if (index > 0) curve[index - 1].x else px
        val prevY = if (index > 0) curve[index - 1].y else py
        val prevZ = if (index > 0) curve[index - 1].z else pz
        val v1x = cur.x - prevX
        val v1y = cur.y - prevY
        val v1z = cur.z - prevZ
        val v2x = next.x - cur.x
        val v2y = next.y - cur.y
        val v2z = next.z - cur.z
        val l1 = sqrt(v1x * v1x + v1y * v1y + v1z * v1z)
        val l2 = sqrt(v2x * v2x + v2y * v2y + v2z * v2z)
        if (l1 < 1.0 || l2 < 1.0) return 1
        val dot = ((v1x * v2x + v1y * v2y + v1z * v2z) / (l1 * l2)).coerceIn(-1.0, 1.0)
        val angleDeg = Math.toDegrees(acos(dot))
        return when {
            index + 2 < curve.size && angleDeg <= 28.0 -> 3
            angleDeg <= 45.0 -> 2
            else -> 1
        }
    }

    /**
     * Computes exact eye-level look target for [targetFeetX, targetFeetY, targetFeetZ] so the camera vector matches
     * the eye-origin ray simulated by [InstantTransmission.trace] without downward pitch bias, adding gentle
     * upward gravity compensation only when actively falling (`fallingVy < -0.05`).
     */
    @JvmStatic
    fun computeEyeAimTarget(
        targetFeetX: Double,
        targetFeetY: Double,
        targetFeetZ: Double,
        eyeHeight: Double,
        fallingVy: Double,
        airborne: Boolean,
    ): TikiTransitGraph.Point3 {
        val gravityLead = if (airborne && fallingVy < -0.05) min(0.85, -fallingVy * 2.0) else 0.0
        return TikiTransitGraph.Point3(targetFeetX, targetFeetY + eyeHeight + gravityLead, targetFeetZ)
    }

    /**
     * Advances [currentIndex] past any curve waypoints the player has already reached within [passRadius] OR passed
     * along the travel axis toward the next waypoint (even if gravity dropped the player vertically below the arc).
     */
    @JvmStatic
    fun advanceIndex(
        curve: List<TikiTransitGraph.CurveSample>,
        currentIndex: Int,
        px: Double,
        py: Double,
        pz: Double,
        passRadius: Double = 4.6,
    ): Int {
        if (curve.isEmpty()) return 0
        var idx = currentIndex.coerceIn(0, curve.size)
        val passSq = passRadius * passRadius
        while (idx < curve.size) {
            val w = curve[idx]
            val dx = w.x - px
            val dy = w.y - py
            val dz = w.z - pz
            val curDistSq = dx * dx + dy * dy + dz * dz
            if (curDistSq <= passSq) {
                idx++
                continue
            }
            if (idx + 1 < curve.size) {
                val next = curve[idx + 1]
                val ndx = next.x - px
                val ndy = next.y - py
                val ndz = next.z - pz
                val nextDistSq = ndx * ndx + ndy * ndy + ndz * ndz
                // 1. Player is already substantially closer to the next waypoint than the current one.
                if (nextDistSq + 4.0 < curDistSq) {
                    idx++
                    continue
                }
                // 2. Forward-progress half-plane check along segment (w -> next): if the player has crossed past w
                //    in the horizontal travel direction (dot((p - w), (next - w)) > 0) and is reasonably close to the
                //    segment in XZ, advance so we NEVER turn backwards toward an overhead waypoint we already flew past!
                val segX = next.x - w.x
                val segZ = next.z - w.z
                val segFlatSq = segX * segX + segZ * segZ
                if (segFlatSq > 1.0) {
                    val relX = px - w.x
                    val relZ = pz - w.z
                    val proj = (relX * segX + relZ * segZ) / segFlatSq
                    val perpDist = kotlin.math.abs(relX * (-segZ) + relZ * segX) / sqrt(segFlatSq)
                    if (proj >= 0.05 && perpDist <= max(6.0, passRadius * 1.6)) {
                        idx++
                        continue
                    }
                }
            }
            break
        }
        return idx
    }

    /**
     * Continuous lookahead cursor for smooth pipelined Instant Transmission spamming: as soon as click #k fires,
     * leads the camera smoothly toward waypoint k+1 without stalling to wait for server teleport confirmation.
     */
    @JvmStatic
    fun effectiveSweepIndex(liveIndex: Int, clicksSent: Int, curveSize: Int): Int {
        if (curveSize <= 0) return 0
        return max(liveIndex, clicksSent).coerceIn(0, curveSize - 1)
    }

    /**
     * Smooth lookahead target along [curve] from the player's live position ([px], [py], [pz]).
     * Hop 0 (`clicksSent == 0`) aims directly at `curve[index]` (matching live pre-plan hop clearance checks) so
     * lookahead blending never pulls the initial launch aim sideways into nearby rocks or foliage.
     */
    @JvmStatic
    @JvmOverloads
    fun lookaheadTarget(
        curve: List<TikiTransitGraph.CurveSample>,
        index: Int,
        px: Double,
        py: Double,
        pz: Double,
        clicksSent: Int = 1,
    ): TikiTransitGraph.Point3 {
        if (curve.isEmpty()) return TikiTransitGraph.Point3(px, py, pz)
        val clamped = index.coerceIn(0, curve.size - 1)
        val cur = curve[clamped]
        if (clicksSent <= 0 || clamped + 1 >= curve.size) return TikiTransitGraph.Point3(cur.x, cur.y, cur.z)
        val next = curve[clamped + 1]
        val dist = sqrt((cur.x - px) * (cur.x - px) + (cur.y - py) * (cur.y - py) + (cur.z - pz) * (cur.z - pz))
        val blend = if (dist >= BLEND_RADIUS) 0.0 else (1.0 - dist / BLEND_RADIUS).coerceIn(0.0, 0.65)
        return TikiTransitGraph.Point3(
            cur.x + (next.x - cur.x) * blend,
            cur.y + (next.y - cur.y) * blend,
            cur.z + (next.z - cur.z) * blend,
        )
    }

    /** Whether a mid-air curved Instant Transmission click may fire right now. */
    @JvmStatic
    fun shouldFireClick(
        aimErrorDeg: Double,
        toleranceDeg: Double,
        elapsedMs: Long,
        gapMs: Long,
        inFlight: Int,
        maxInFlight: Int,
        traceGain: Double,
        minGain: Double,
        crossesShut: Boolean,
    ): Boolean {
        if (crossesShut) return false
        if (elapsedMs < gapMs) return false
        if (inFlight >= maxInFlight) return false
        if (aimErrorDeg > toleranceDeg) return false
        if (traceGain < minGain) return false
        return true
    }

    /** Preferred yaw rotation sign (`+1` or `-1`) closer to [currentYawDeg] so unblock turns monotonically without whipping across [targetYawDeg]. */
    @JvmStatic
    fun preferredUnblockSide(currentYawDeg: Float, targetYawDeg: Float): Int {
        var diff = (currentYawDeg - targetYawDeg) % 360.0f
        if (diff >= 180.0f) diff -= 360.0f
        if (diff < -180.0f) diff += 360.0f
        return if (diff >= 0.0f) 1 else -1
    }

    /** Other aims for a hop whose live trace is blocked: the same point higher, then the same height turned to [preferredSide] first. */
    @JvmStatic
    @JvmOverloads
    fun unblockAims(
        fromX: Double,
        fromZ: Double,
        x: Double,
        y: Double,
        z: Double,
        yawDeg: Double = UNBLOCK_YAW_DEG,
        preferredSide: Int = 1,
    ): List<DoubleArray> {
        val out = ArrayList<DoubleArray>(5)
        for (raise in 1..3) out.add(doubleArrayOf(x, y + raise, z))
        val first = if (preferredSide < 0) -1 else 1
        for (side in intArrayOf(first, -first)) {
            val angle = Math.toRadians(yawDeg * side)
            val dx = x - fromX
            val dz = z - fromZ
            out.add(doubleArrayOf(fromX + dx * cos(angle) - dz * sin(angle), y, fromZ + dx * sin(angle) + dz * cos(angle)))
        }
        return out
    }

    /**
     * Whether an entity under the crosshair genuinely blocks an AOTV Instant Transmission right-click.
     * Hypixel pets and holograms are [ArmorStand]s, and dropped items / XP orbs are non-interactive: they NEVER block AOTV.
     */
    @JvmStatic
    fun isBlockingAotvEntity(isArmorStand: Boolean, isItemOrOrb: Boolean, isInteractiveLiving: Boolean): Boolean =
        !isArmorStand && !isItemOrOrb && isInteractiveLiving

    /** Dynamic max wall-clock budget for an AOTV chain scaled to hop count (minimum 2.2 s). */
    @JvmStatic
    fun maxChainDurationMs(hopCount: Int): Long = max(2_200L, hopCount.coerceAtLeast(1) * 700L)

    /** Hard zero-click progress watchdog: fails cleanly if no click fired within 1.1 s of starting the chain. */
    @JvmStatic
    fun isZeroClickChainStalled(clicksSent: Int, elapsedSinceStartMs: Long): Boolean =
        clicksSent == 0 && elapsedSinceStartMs > 1_100L

    private const val UNBLOCK_YAW_DEG = 15.0

    /** Aim error under which the chain counts as aimed for the stall watchdog. */
    private const val CHAIN_AIMED_DEG = 12.0

    /** Stall points above this fail the chain. */
    private const val CHAIN_STALL_LIMIT = 24

    /** Stall points that fail the chain at once. */
    const val STALLED_NOW = CHAIN_STALL_LIMIT + 1

    /**
     * Stall points one idle tick adds (no click fired, nothing in flight): 1 while still turning, 2 once aimed, 4 when
     * aimed and the live trace is blocked (a floor or wall right in front). Turning is no longer free: a chain that never
     * gets its aim fails after ~1.25 s instead of hanging in the air until the 10 s cap.
     */
    @JvmStatic
    @JvmOverloads
    fun chainStallWeight(aimErrorDeg: Double, traceBlocked: Boolean, wallHit: Boolean = false): Int = when {
        aimErrorDeg > CHAIN_AIMED_DEG -> 1
        wallHit -> 6
        traceBlocked -> 4
        else -> 2
    }

    /** A position jump is a hop landing when a click is in flight, or when it is too big for a fall (a late teleport). */
    @JvmStatic
    fun isHopLanding(movedBlocks: Double, inFlight: Int): Boolean = (inFlight > 0 && movedBlocks > 1.5) || movedBlocks > 6.0

    /**
     * Skips curve points the player (at [px], [pz]) has already passed along the next segment, so the camera never
     * turns back to an old waypoint after a hop flew further than planned.
     */
    @JvmStatic
    fun forwardIndex(curve: List<TikiTransitGraph.CurveSample>, index: Int, px: Double, pz: Double): Int {
        if (curve.isEmpty()) return 0
        var idx = index.coerceIn(0, curve.size - 1)
        while (idx + 1 < curve.size) {
            val cur = curve[idx]
            val next = curve[idx + 1]
            val ahead = (cur.x - px) * (next.x - cur.x) + (cur.z - pz) * (next.z - cur.z)
            if (ahead >= 0.0) break
            idx++
        }
        return idx
    }

    @JvmStatic
    fun chainStalled(stallPoints: Int): Boolean = stallPoints > CHAIN_STALL_LIMIT

    /** The first hop from the ground fires only this well aimed: a loose first aim lands in walls. */
    const val FIRST_GROUND_CLICK_DEG = 5.0

    /** Aim tolerance for the next AOTV click ([configured] = the Curve Aim Tolerance setting). */
    @JvmStatic
    fun clickToleranceDeg(onGround: Boolean, clicksSent: Int, configured: Double, maxPipe: Int): Double = when {
        onGround && clicksSent == 0 -> min(configured, FIRST_GROUND_CLICK_DEG)
        onGround -> configured
        else -> min(configured, if (maxPipe >= 2) 10.0 else 7.5)
    }

    /**
     * Whether the player may sprint toward the first hop before it fires. Only when not holding an unblock/raised
     * hop-0 override, the trace from a block ahead is clear (with player-width margin), the floor ahead is level,
     * the aim is not steeply down, and the camera has turned within 20 deg of hop 0.
     */
    @JvmStatic
    @JvmOverloads
    fun shouldSprintBeforeLaunch(
        traceAheadClear: Boolean,
        floorAheadLevel: Boolean,
        aimPitchDeg: Double,
        aimResidualDeg: Double = 0.0,
        aimOverridden: Boolean = false,
    ): Boolean = !aimOverridden && traceAheadClear && floorAheadLevel && aimPitchDeg < 20.0 && aimResidualDeg <= 20.0

    /** Whether the player has drifted too far off the active curve segment to safely keep spamming. */
    @JvmStatic
    fun isOffCorridor(
        curve: List<TikiTransitGraph.CurveSample>,
        index: Int,
        px: Double,
        py: Double,
        pz: Double,
        maxDrift: Double,
    ): Boolean {
        if (curve.isEmpty()) return false
        val clamped = index.coerceIn(0, curve.size - 1)
        val cur = curve[clamped]
        val distCur = sqrt((cur.x - px) * (cur.x - px) + (cur.y - py) * (cur.y - py) + (cur.z - pz) * (cur.z - pz))
        if (distCur <= maxDrift) return false
        if (clamped > 0) {
            val prev = curve[clamped - 1]
            val segDist = pointToSegmentDistance(px, py, pz, prev.x, prev.y, prev.z, cur.x, cur.y, cur.z)
            if (segDist <= maxDrift) return false
        }
        return true
    }

    /** Ticks without progress before a direct walk drops back to path planning (was 12: a wall was walked into for 0.6 s). */
    const val WALK_STUCK_FALLBACK_TICKS = 6

    /** Local walk stall escalation threshold (10 ticks = 0.5 s) before hopping over rocks or re-planning. */
    const val LOCAL_WALK_STALL_TICKS = 10

    /** Local walk fail strike cap before escalating to hop-over / replan. */
    const val LOCAL_WALK_MAX_STRIKES = 1

    /**
     * Walk camera Tiki lock with visibility hysteresis:
     * - NEVER locks onto the Tiki when [visible] is false (never stares through rock walls).
     * - Engages lock only after [visibleTicks] >= 2 consecutive visible ticks within [lockRange] (8.5 m).
     * - Holds lock until occluded or outside `[lockRange] + 1.5 m`, eliminating right-left-right camera whipping.
     */
    @JvmStatic
    @JvmOverloads
    fun shouldLockWalkCameraOnTiki(
        flatDist: Double,
        visible: Boolean,
        visibleTicks: Int,
        wasLocked: Boolean,
        lockRange: Double = 8.5,
    ): Boolean {
        if (!visible) return false
        return if (wasLocked) flatDist <= lockRange + 1.5 else (visibleTicks >= 2 && flatDist <= lockRange)
    }

    /** Smooth cornering turn-first gate: `0°` when Tiki visible, `45°` on short local/walk-out walks, else `85°`. */
    @JvmStatic
    fun walkTurnFirstDeg(finalTikiWalk: Boolean, distNow: Double, tikiVisible: Boolean): Double = when {
        finalTikiWalk && distNow <= 9.0 && tikiVisible -> 0.0
        finalTikiWalk && distNow <= 9.0 -> 45.0
        !finalTikiWalk && distNow <= 7.5 -> 45.0
        else -> 85.0
    }

    /** True when a local walk path detours crookedly around a boulder and should escalate to a short hop-over / Etherwarp. */
    @JvmStatic
    fun isCrookedRockDetour(pathLength: Double, straightDist: Double): Boolean =
        straightDist >= 1.8 && pathLength > straightDist * 1.55 + 2.0

    /** Dead zone: a look target that moves under 6 degrees of yaw is ignored when closer than 2 blocks, so the view does not jitter. */
    @JvmStatic
    fun shouldRetargetLook(yawDeltaDeg: Double, distBlocks: Double): Boolean = !(distBlocks < 2.0 && abs(yawDeltaDeg) < 6.0)

    /** Freecam/Freelook move the camera with the movement keys, so the macro must not read them as a manual takeover. */
    @JvmStatic
    fun shouldIgnoreMovementKeys(setting: Boolean, freecam: Boolean, freelook: Boolean): Boolean = setting && (freecam || freelook)

    /**
     * Hard invariant for pre-swapping to Black Hole on arrival: ONLY permitted on the final edge with zero upcoming
     * teleport edges, and for teleport edges strictly AFTER landing is confirmed (never mid-flight / pre-confirm).
     */
    @JvmStatic
    fun canPreSwapBlackHoleOnEdge(
        kind: TikiTransitGraph.EdgeKind,
        isLastEdge: Boolean,
        hasUpcomingTeleport: Boolean,
        teleportConfirmedLanded: Boolean,
        onGround: Boolean,
    ): Boolean {
        if (!isLastEdge || hasUpcomingTeleport) return false
        return when (kind) {
            TikiTransitGraph.EdgeKind.WALK, TikiTransitGraph.EdgeKind.FALL -> true
            TikiTransitGraph.EdgeKind.ETHERWARP,
            TikiTransitGraph.EdgeKind.AOTV_HOP,
            TikiTransitGraph.EdgeKind.AOTV_CHAIN -> teleportConfirmedLanded || onGround
        }
    }

    /**
     * Strict gate for pre-swapping to Black Hole mid-WALK: only when on the final Tiki walk with no upcoming teleport
     * edge, already within `4.2 m`, visually locked on the Tiki, and with a verified clear ground walk line (so
     * rough walks that escalate to rock hop-over never pre-swap prematurely).
     */
    @JvmStatic
    fun canPreSwapBlackHoleDuringWalk(
        finalTikiWalk: Boolean,
        hasUpcomingTeleport: Boolean,
        distBlocks: Double,
        tikiCameraLocked: Boolean,
        clearWalkLine: Boolean,
    ): Boolean = finalTikiWalk && !hasUpcomingTeleport && distBlocks <= 4.2 && tikiCameraLocked && clearWalkLine

    /** True once an Etherwarp aim has stalled >= 3 ticks while the live simulated landing misses target floor by > 2.5 m. */
    @JvmStatic
    fun isEtherwarpBlockedOffTarget(simValid: Boolean, landErrorBlocks: Double, aimTicks: Int): Boolean =
        aimTicks >= 3 && (!simValid || landErrorBlocks > 2.5)

    /** Fast blocked-Etherwarp bailout threshold (<= 4 ticks / 200 ms instead of staring frozen at a hillside). */
    @JvmStatic
    fun shouldBailBlockedEtherwarp(blockedTicks: Int): Boolean = blockedTicks >= 4

    /**
     * Three parallel rays that cover the player's width along a walk: for offsets -[halfWidth], 0 and +[halfWidth] across the
     * direction, returns ax, az, bx, bz for each lane (12 values). A zero-length walk gives three identical lanes.
     */
    @JvmStatic
    fun sweepLanes(fromX: Double, fromZ: Double, toX: Double, toZ: Double, halfWidth: Double): DoubleArray {
        val dx = toX - fromX
        val dz = toZ - fromZ
        val len = hypot(dx, dz)
        val px = if (len < 1.0E-9) 0.0 else -dz / len
        val pz = if (len < 1.0E-9) 0.0 else dx / len
        val out = DoubleArray(12)
        for ((i, off) in doubleArrayOf(-halfWidth, 0.0, halfWidth).withIndex()) {
            out[i * 4] = fromX + px * off
            out[i * 4 + 1] = fromZ + pz * off
            out[i * 4 + 2] = toX + px * off
            out[i * 4 + 3] = toZ + pz * off
        }
        return out
    }

    private fun pointToSegmentDistance(
        px: Double, py: Double, pz: Double,
        ax: Double, ay: Double, az: Double,
        bx: Double, by: Double, bz: Double,
    ): Double {
        val abx = bx - ax
        val aby = by - ay
        val abz = bz - az
        val lenSq = abx * abx + aby * aby + abz * abz
        if (lenSq < 1.0E-9) return sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay) + (pz - az) * (pz - az))
        val t = (((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / lenSq).coerceIn(0.0, 1.0)
        val cx = ax + abx * t
        val cy = ay + aby * t
        val cz = az + abz * t
        return sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy) + (pz - cz) * (pz - cz))
    }
}
