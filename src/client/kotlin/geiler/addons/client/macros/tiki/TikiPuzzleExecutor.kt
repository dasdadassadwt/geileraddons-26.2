package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.performance.PingTracker
import geiler.addons.client.tiki.TikiPlanTracker
import geiler.addons.client.tiki.TikiSolver
import geiler.addons.client.tiki.TikiStacks

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Util

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Solves a 3-skull Tiki stack using the shared [TikiSolver] and [TikiPlanTracker]:
 * - Left-clicks (`+N`) use the Huntaxe slot without sneaking.
 * - Right-clicks (`-N`) obey [RightClickMode]: either holding Shift with the Huntaxe (preventing the Huntaxe menu)
 *   or switching to an empty/safe non-ability slot.
 * - Clicks at the pace the server accepts ([skullClickGapMs]) while watching live block state updates so clicks stop the
 *   instant a run finishes or the Tiki wakes up.
 */
class TikiPuzzleExecutor(
    private val ownBlackHole: TikiOwnBlackHole,
    private val log: (String) -> Unit,
) {
    enum class RightClickMode(val label: String) {
        BLACK_HOLE("Black Hole"),
        HUNTAXE_SNEAK("Huntaxe (Sneak)"),
        HUNTAXE_BLOCK_ONLY("Huntaxe (Block Only)"),
        EMPTY_HAND("Empty Hand"),
    }

    enum class Status {
        SOLVING,

        /** Every click that solves the skulls is sent; the server has not shown the result yet. */
        PREDICTED,
        AWAKENED,
        MISSING,
        OBSTRUCTED,
        FAILED,
        ANOMALY,
    }

    enum class WakeCheck { PENDING, CONFIRMED, MISPREDICTED }

    data class Params(
        val rightClickMode: RightClickMode,
        val huntaxeSlot: Int,
        val safeEmptySlot: Int,
        val switchMinMs: Int,
        val switchMaxMs: Int,
        val rule: TikiSolver.Rule,
        val blackHoleSlot: Int = -1,
    )

    private val tracker = TikiPlanTracker()
    private val predictor = TikiClickPredictor()
    private var targetBase: BlockPos? = null
    private var startedMs = 0L
    private var lastProgressMs = 0L
    private var lastClickMs = 0L
    private var nextClickGapMs = 0L

    /** Where the crosshair rests on the head being clicked; the fight keeps it there until the Tiki has spawned. */
    var aimPoint: Vec3? = null
        private set
    private var sneakTicks = 0
    private val sneakLatch = SneakLatch()
    private var sneakSeeded = false
    private var stickySneak = false
    private var awakenedSignal = false
    private var hiddenClicks = 0
    private var aimAnchor = Vec3.ZERO
    private var aimOffset = Vec3.ZERO
    private var aimDriftTarget = Vec3.ZERO
    private var nextDriftRedrawMs = 0L
    private var arrivalNudgeTicks = 0
    private var blackHolePreDeployedMs = 0L
    private var lastAimIndex = -1
    private var lastRotSnapshot: IntArray? = null
    private var clicksSinceLastStateChange = 0
    private var lastStateChangeMs = 0L
    private var lastAnomalyDetail = ""
    private var obstructedTicks = 0
    private var repositionTarget: Vec3? = null
    private var repositionStartedMs = 0L
    private var repositionAttempts = 0
    private var standAdjustTicks = 0
    private var walkingIn = false
    private var stepBackTarget: Vec3? = null

    /** 1-tick latch timestamps (kept alive across START_CLIENT_TICK -> Minecraft#handleKeybinds -> startUseItem). */
    @Volatile
    private var clickingSkullUntilMs = 0L

    @Volatile
    private var cancelItemUseUntilMs = 0L

    fun isClickingSkullNow(nowMs: Long = Util.getMillis()): Boolean =
        isClickLatchActive(nowMs, clickingSkullUntilMs)

    fun shouldCancelItemUseNow(nowMs: Long = Util.getMillis()): Boolean =
        isClickLatchActive(nowMs, cancelItemUseUntilMs)

    /** True if our own Black Hole was thrown at [coord] while solving (or in the fight a mispredicted wake cut short). */
    fun wasBlackHolePreDeployed(coord: BlockPos, nowMs: Long = Util.getMillis()): Boolean =
        blackHolePreDeployedMs > 0L && nowMs - blackHolePreDeployedMs <= PRE_DEPLOY_VALID_MS &&
            ownBlackHole.isNear(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5, nowMs)

    /** Whether the server has shown the wake that [Status.PREDICTED] announced. */
    fun checkWake(level: ClientLevel, nowMs: Long): WakeCheck {
        val base = targetBase ?: return WakeCheck.CONFIRMED
        if (awakenedSignal) return WakeCheck.CONFIRMED
        val positions = (0 until TikiStacks.STACK_HEIGHT).map { base.above(it) }
        if (positions.none { TikiStacks.isSkull(level, it) }) return WakeCheck.CONFIRMED
        val read = IntArray(TikiStacks.STACK_HEIGHT) { TikiStacks.readRotation(level, positions[it]) }
        val confirmMs = confirmWindowMs()
        if (read.any { it < 0 }) {
            return if (nowMs - lastClickMs > confirmMs) WakeCheck.MISPREDICTED else WakeCheck.PENDING
        }
        if (TikiSolver.isSolved(read)) return WakeCheck.CONFIRMED
        return when (predictor.observe(read, nowMs, confirmMs)) {
            TikiClickPredictor.Result.LOST, TikiClickPredictor.Result.DIVERGED -> WakeCheck.MISPREDICTED
            else -> WakeCheck.PENDING
        }
    }

    /** Back to the skulls after a predicted wake did not come; the click counters go on so a dead skull is still found. */
    fun resume(blackHoleThrown: Boolean, nowMs: Long) {
        tracker.clear()
        predictor.clear()
        if (blackHoleThrown) blackHolePreDeployedMs = nowMs
        lastProgressMs = nowMs
        lastAimIndex = -1
        sneakTicks = 0
        sneakLatch.reset()
        obstructedTicks = 0
    }

    private fun confirmWindowMs(): Long =
        TikiClickPredictor.confirmWindowMs(PingTracker.medianMs(System.nanoTime()))

    fun lastAnomalyDetail(): String = lastAnomalyDetail

    fun activeLabel(): String {
        val base = targetBase ?: return "Solving"
        return "Solving (${base.x},${base.y},${base.z})"
    }

    private var leftHeld = false

    fun start(coord: BlockPos) {
        tracker.clear()
        predictor.clear()
        targetBase = coord.above().immutable()
        val now = Util.getMillis()
        startedMs = now
        lastProgressMs = now
        lastClickMs = 0L
        nextClickGapMs = 0L
        aimPoint = null
        sneakTicks = 0
        sneakLatch.reset()
        sneakSeeded = false
        stickySneak = false
        awakenedSignal = false
        hiddenClicks = 0
        aimAnchor = Vec3.ZERO
        aimOffset = Vec3.ZERO
        aimDriftTarget = Vec3.ZERO
        nextDriftRedrawMs = 0L
        arrivalNudgeTicks = 0
        blackHolePreDeployedMs = 0L
        lastAimIndex = -1
        lastRotSnapshot = null
        clicksSinceLastStateChange = 0
        lastStateChangeMs = now
        lastAnomalyDetail = ""
        obstructedTicks = 0
        repositionTarget = null
        repositionStartedMs = 0L
        repositionAttempts = 0
        standAdjustTicks = 0
        walkingIn = false
        stepBackTarget = null
        clickingSkullUntilMs = 0L
        cancelItemUseUntilMs = 0L
        log("puzzle start base=${targetBase!!.x},${targetBase!!.y},${targetBase!!.z}")
    }

    /** Lets go of the skull click of the last tick; call first thing every tick, and when the macro stops. */
    fun releaseClick(client: Minecraft) {
        if (!leftHeld) return
        leftHeld = false
        SimulatedMouse.release(client, SimulatedMouse.Button.LEFT)
    }

    fun clear() {
        tracker.clear()
        predictor.clear()
        targetBase = null
        awakenedSignal = false
        clicksSinceLastStateChange = 0
        lastStateChangeMs = 0L
        lastAnomalyDetail = ""
        obstructedTicks = 0
        repositionTarget = null
        repositionAttempts = 0
        standAdjustTicks = 0
        walkingIn = false
        stepBackTarget = null
        clickingSkullUntilMs = 0L
        cancelItemUseUntilMs = 0L
    }

    fun onAwakenedChat() {
        if (targetBase != null) awakenedSignal = true
    }

    fun onBlockChange(pos: BlockPos) {
        val base = targetBase ?: return
        if (pos.x == base.x && pos.z == base.z && pos.y in base.y..(base.y + 2)) {
            val now = Util.getMillis()
            lastProgressMs = now
            lastStateChangeMs = now
            clicksSinceLastStateChange = 0
        }
    }

    fun tick(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: Params,
        holdClicks: Boolean,
    ): Status {
        val now = Util.getMillis()
        if (now > clickingSkullUntilMs) clickingSkullUntilMs = 0L
        if (now > cancelItemUseUntilMs) cancelItemUseUntilMs = 0L
        val base = targetBase ?: return Status.MISSING
        if (!sneakSeeded) {
            // Landed from an Etherwarp with sneak still down: keep holding it like a player does, no release and re-press.
            sneakSeeded = true
            if (player.isShiftKeyDown && params.rightClickMode == RightClickMode.HUNTAXE_SNEAK) {
                sneakLatch.adoptHeld()
                stickySneak = true
            }
        }
        if (awakenedSignal) {
            input.sneak(false)
            log("puzzle awakened via chat")
            return Status.AWAKENED
        }

        if (now - startedMs > MAX_SOLVE_MS || now - lastProgressMs > STALL_TIMEOUT_MS) {
            input.sneak(false)
            log("puzzle timeout elapsedMs=${now - startedMs} stallMs=${now - lastProgressMs}")
            return Status.FAILED
        }

        // Read all 3 skull slots above coord.
        val read = IntArray(TikiStacks.STACK_HEIGHT)
        var hiddenIdx = -1
        var hiddenCount = 0
        var skullsPresent = 0
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            val pos = base.above(i)
            if (TikiStacks.isSkull(level, pos)) skullsPresent++
            read[i] = TikiStacks.readRotation(level, pos)
            if (read[i] < 0) {
                hiddenIdx = i
                hiddenCount++
            }
        }
        if (skullsPresent == 0) {
            input.sneak(false)
            if (skullsGoneMeansAwake(lastClickMs, now)) return Status.AWAKENED
            log("puzzle skulls gone without an own click -> MISSING")
            return Status.MISSING
        }

        val prev = lastRotSnapshot
        if (prev != null && !prev.contentEquals(read)) {
            lastProgressMs = now
            lastStateChangeMs = now
            clicksSinceLastStateChange = 0
        }
        lastRotSnapshot = read.copyOf()

        val currentPlan: TikiSolver.Plan? = when (hiddenCount) {
            0 -> {
                val waiting = predictor.pending
                val seen = predictor.observe(read, now, confirmWindowMs())
                if (seen == TikiClickPredictor.Result.LOST || seen == TikiClickPredictor.Result.DIVERGED) {
                    log("puzzle mispredict $seen pending=$waiting read=${read.joinToString(",")}")
                    tracker.clear()
                }
                tracker.update(predictor.predicted() ?: read, params.rule).firstOrNull()
            }
            1 -> {
                predictor.clear()
                TikiSolver.solveWithHidden(read, hiddenIdx)
            }
            else -> null
        }

        if (currentPlan == null) {
            input.stand(false)
            input.sneak(false)
            if (hiddenCount == 0 && TikiSolver.isSolved(read)) {
                if (lastClickMs > 0L) {
                    log("puzzle aligned after final click -> AWAKENED")
                    return Status.AWAKENED
                }
                return Status.SOLVING
            }
            if (predictor.pending > 0) {
                log("puzzle last click sent, wake predicted pending=${predictor.pending}")
                return Status.PREDICTED
            }
            return Status.MISSING
        }

        val skullPos = base.above(currentPlan.index)
        val shape = level.getBlockState(skullPos).getShape(level, skullPos)
        val box = if (shape.isEmpty) AABB(0.25, 0.0, 0.25, 0.75, 0.5, 0.75) else shape.bounds()
        val rnd = ThreadLocalRandom.current()
        val switchedHead = lastAimIndex != currentPlan.index
        if (switchedHead) {
            lastAimIndex = currentPlan.index
            obstructedTicks = 0
            repositionTarget = null
            val anchor = pickCalmSkullAnchor(box.xsize, box.ysize, box.zsize, rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble())
            aimAnchor = Vec3(anchor[0], anchor[1], anchor[2])
            aimOffset = aimAnchor
            val driftStart = pickCalmMicroTarget(
                aimAnchor.x, aimAnchor.y, aimAnchor.z,
                box.xsize, box.ysize, box.zsize,
                rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble(),
            )
            aimDriftTarget = Vec3(driftStart[0], driftStart[1], driftStart[2])
            nextDriftRedrawMs = now + nextSkullDriftDelayMs(rnd.nextDouble())
        } else {
            // Calm critically-damped micro-drift strictly inside ±0.22 * boxSize (zero sine oscillation or white noise).
            if (obstructedTicks > 0) {
                aimAnchor = Vec3.ZERO
                aimDriftTarget = Vec3.ZERO
            } else if (now >= nextDriftRedrawMs) {
                val target = pickCalmMicroTarget(
                    aimAnchor.x, aimAnchor.y, aimAnchor.z,
                    box.xsize, box.ysize, box.zsize,
                    rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble(),
                )
                aimDriftTarget = Vec3(target[0], target[1], target[2])
                nextDriftRedrawMs = now + nextSkullDriftDelayMs(rnd.nextDouble())
            }
            val stepped = stepCalmSkullOffset(
                aimOffset.x, aimOffset.y, aimOffset.z,
                aimDriftTarget.x, aimDriftTarget.y, aimDriftTarget.z,
                box.xsize, box.ysize, box.zsize,
            )
            aimOffset = Vec3(stepped[0], stepped[1], stepped[2])
        }
        val aimPoint = Vec3(
            skullPos.x + (box.minX + box.maxX) * 0.5 + aimOffset.x,
            skullPos.y + (box.minY + box.maxY) * 0.5 + aimOffset.y,
            skullPos.z + (box.minZ + box.maxZ) * 0.5 + aimOffset.z,
        )

        val isRightClick = currentPlan.direction < 0
        val resolvedSlotSneak = resolvePuzzleSlotAndSneak(
            params.rightClickMode, isRightClick, params.huntaxeSlot, params.blackHoleSlot, params.safeEmptySlot,
        )
        val wantSlot = resolvedSlotSneak[0]
        val wantSneak = resolvedSlotSneak[1] != 0
        val usingBlackHole = params.rightClickMode == RightClickMode.BLACK_HOLE && params.blackHoleSlot in 0..8
        if (usingBlackHole) stickySneak = false
        if (wantSlot !in 0..8) {
            log("puzzle missing valid hotbar slot for ${if (isRightClick) "right" else "left"} click (mode=${params.rightClickMode})")
            return Status.FAILED
        }

        this.aimPoint = aimPoint
        // Hold calm steady aim on skulls so Rotation Engine never stacks extra wander on top of our slow micro-drift.
        look.lookAtExact(aimPoint, steady = true)
        items.want(player, wantSlot, params.switchMinMs, params.switchMaxMs)
        input.turnFirst(0.0)

        // Active sidestep around grass / crimson roots / rock lips blocking the skull raycast.
        val stepSpot = repositionTarget
        if (stepSpot != null) {
            input.sneak(sneakLatch.apply(stickySneak))
            sneakTicks = 0
            val livePick = player.raycastHitResult(1.0f, player)
            client.hitResult = livePick
            val sneakClear = !wantSneak || TikiLivePlanner.hasExactSkullLineOfSight(
                level,
                player,
                player.position().add(0.0, EtherwarpMath.SNEAK_EYE_HEIGHT, 0.0),
                skullPos,
            )
            val flatDist = hypot(stepSpot.x - player.x, stepSpot.z - player.z)
            if ((livePick is BlockHitResult && livePick.blockPos == skullPos && sneakClear) ||
                flatDist <= 0.45 || now - repositionStartedMs > REPOSITION_TIMEOUT_MS
            ) {
                repositionTarget = null
                input.stand(false)
                obstructedTicks = 0
                lastProgressMs = now
                log("puzzle sidestep finished flatDist=${String.format(Locale.ROOT, "%.2f", flatDist)}")
                return Status.SOLVING
            }
            val yaw = (Math.toDegrees(atan2(stepSpot.z - player.z, stepSpot.x - player.x)) - 90.0).toFloat()
            val needJump = stepSpot.y > player.y + 0.35 && player.onGround()
            if (!needJump && player.onGround() && !TikiTerrainProbes.isSafeGroundStep(level, player, yaw, min(0.85, flatDist))) {
                repositionTarget = null
                input.stand(false)
                log("puzzle sidestep aborted: unsafe ledge drop ahead")
                return Status.SOLVING
            }
            input.walk(yaw, sprint = false, jump = needJump, strafe = true)
            return Status.SOLVING
        }

        val tikiBase = base.below()
        val flatToTiki = hypot(player.x - (tikiBase.x + 0.5), player.z - (tikiBase.z + 0.5))
        val activeEye = player.position().add(0.0, if (wantSneak) EtherwarpMath.SNEAK_EYE_HEIGHT else player.eyeHeight.toDouble(), 0.0)
        val eyeToSkull = activeEye.distanceTo(aimPoint)

        // If standing directly on top of the Tiki pedestal/skulls, commit to stepping cleanly off onto a nearby front floor.
        if (stepBackTarget == null && TikiLivePlannerLogic.isStandingOnTiki(player.x, player.y, player.z, tikiBase.x, tikiBase.y, tikiBase.z)) {
            stepBackTarget = findStepOffFloor(level, player, tikiBase)
            standAdjustTicks = 0
        }

        // Committed smooth backpedal / step-off (zero spinning, camera stays locked on skull).
        stepBackTarget?.let { backPt ->
            val rem = hypot(backPt.x - player.x, backPt.z - player.z)
            val brake = TikiMoveRules.step(rem, closingSpeed(player, backPt.x, backPt.z), 0.0, 0.45, true)
            if ((brake == TikiMoveRules.Step.STOP && flatToTiki >= 1.45) || ++standAdjustTicks >= 16) {
                stepBackTarget = null
                input.stand(false)
            } else {
                val backYaw = (Math.toDegrees(atan2(backPt.z - player.z, backPt.x - player.x)) - 90.0).toFloat()
                // The step back is done sneaking: slow like a player's, and sneak keeps the feet on the platform edge.
                input.sneak(sneakLatch.apply(true))
                sneakTicks = 0
                input.walk(backYaw, sprint = false, jump = false, strafe = true)
                return Status.SOLVING
            }
        }

        var move = TikiMoveRules.step(
            flatToTiki, closingSpeed(player, tikiBase.x + 0.5, tikiBase.z + 0.5), STAND_NEAR, STAND_FAR, walkingIn,
        )
        // In the band but the skull is still out of reach (height): step in gently.
        if (move == TikiMoveRules.Step.STOP && eyeToSkull > 4.20 && flatToTiki > STAND_NEAR) move = TikiMoveRules.Step.CREEP
        walkingIn = false
        val yawToward = (Math.toDegrees(atan2((tikiBase.z + 0.5) - player.z, (tikiBase.x + 0.5) - player.x)) - 90.0).toFloat()
        if (standAdjustTicks < 40 && move != TikiMoveRules.Step.STOP && player.onGround() && obstructedTicks < 2) {
            if (TikiTerrainProbes.isSafeGroundStep(level, player, yawToward, 0.85)) {
                walkingIn = true
                standAdjustTicks++
                val creepSneak = !usingBlackHole && (move == TikiMoveRules.Step.CREEP || (stickySneak && flatToTiki <= STICKY_SNEAK_WALK_BLOCKS))
                input.sneak(sneakLatch.apply(creepSneak))
                sneakTicks = 0
                input.walk(yawToward, sprint = false, jump = false, strafe = true)
                // Overlap arrival deceleration with clicking as soon as the skull is in reach.
                if (eyeToSkull > 4.30 || flatToTiki > 4.25) return Status.SOLVING
            } else {
                input.stand(false)
                if (eyeToSkull <= 4.25) standAdjustTicks = 0
            }
        } else if (arrivalNudgeTicks < 3 && flatToTiki in 2.85..3.60 && player.onGround() && obstructedTicks == 0 && !wantSneak) {
            val curFloor = TikiTerrainProbes.findClearGroundBelow(level, player.position(), 2)
            val openNeighbors = if (curFloor != null) TikiTerrainProbes.countOpenFloorNeighbors(level, curFloor) else 0
            val safeAhead = TikiTerrainProbes.isSafeGroundStep(level, player, yawToward, 0.85) &&
                TikiTerrainProbes.isSafeGroundStep(level, player, yawToward, 1.35)
            if (shouldRunArrivalNudge(arrivalNudgeTicks, flatToTiki, true, 0, false, eyeToSkull, openNeighbors, safeAhead)) {
                // Brief natural carry-in micro-deceleration on arrival while already starting clicks.
                arrivalNudgeTicks++
                input.walk(yawToward, sprint = false, jump = false, strafe = true)
            } else {
                arrivalNudgeTicks = 3
                input.stand(false)
            }
        } else if (standAdjustTicks < 14 && flatToTiki < 1.35 && player.onGround()) {
            val pickedBack = findCommittedBackpedalFloor(level, player, tikiBase)
            if (pickedBack != null) {
                stepBackTarget = pickedBack
                standAdjustTicks++
                val backYaw = (Math.toDegrees(atan2(pickedBack.z - player.z, pickedBack.x - player.x)) - 90.0).toFloat()
                input.sneak(sneakLatch.apply(!usingBlackHole))
                sneakTicks = 0
                input.walk(backYaw, sprint = false, jump = false, strafe = true)
                return Status.SOLVING
            } else {
                input.stand(false)
            }
        } else {
            if (flatToTiki in STAND_NEAR..STAND_FAR && eyeToSkull <= 4.25) standAdjustTicks = 0
            input.stand(false)
        }
        if (wantSneak) stickySneak = true
        // Black Hole mode never sneaks; Huntaxe-sneak keeps Shift held between clicks.
        val wantSneakNow = if (usingBlackHole) false else if (isRightClick) wantSneak else wantSneak || stickySneak
        val sneakNow = if (usingBlackHole) false else sneakLatch.apply(wantSneakNow)
        input.sneak(sneakNow)
        if (sneakNow) sneakTicks++ else sneakTicks = 0

        if (holdClicks || !items.holding(player, wantSlot)) return Status.SOLVING
        if (wantSneak && (sneakTicks < 2 || !player.isShiftKeyDown)) return Status.SOLVING
        if (isRightClick && !wantSneak && player.isShiftKeyDown) return Status.SOLVING

        // Crosshair must be directly on the target skull block so we never hit grass, a wall, or a passing mob.
        val picked = player.raycastHitResult(1.0f, player)
        client.hitResult = picked
        if (picked !is BlockHitResult || picked.blockPos != skullPos) {
            if (look.residualDegrees(player) <= 4.5) {
                obstructedTicks++
                if (obstructedTicks == 2) {
                    // Eliminate random edge offset first in case the ray barely grazed an adjacent block.
                    aimOffset = Vec3.ZERO
                } else if (obstructedTicks >= OBSTRUCTED_TRIGGER_TICKS) {
                    val blocker = if (picked is BlockHitResult) {
                        level.getBlockState(picked.blockPos).block.name.string
                    } else {
                        picked.type.name
                    }
                    val clearSpot = if (repositionAttempts < MAX_REPOSITION_ATTEMPTS) {
                        TikiLivePlanner.findClearViewSpotForSkull(level, player, base, skullPos, wantSneak)
                    } else {
                        null
                    }
                    if (clearSpot != null) {
                        repositionTarget = clearSpot
                        repositionStartedMs = now
                        repositionAttempts++
                        obstructedTicks = 0
                        lastProgressMs = now
                        log(
                            "puzzle skull blocked by '$blocker' -> sidestep #$repositionAttempts to " +
                                "(${String.format(Locale.ROOT, "%.1f,%.1f,%.1f", clearSpot.x, clearSpot.y, clearSpot.z)})",
                        )
                        return Status.SOLVING
                    }
                    input.sneak(false)
                    input.stand(false)
                    log("puzzle skull blocked by '$blocker' with no walkable clear spot -> OBSTRUCTED")
                    return Status.OBSTRUCTED
                }
            }
            return Status.SOLVING
        }
        obstructedTicks = 0

        if (now - lastClickMs < nextClickGapMs) return Status.SOLVING

        val button = if (isRightClick) SimulatedMouse.Button.RIGHT else SimulatedMouse.Button.LEFT
        if (isRightClick) {
            clickingSkullUntilMs = now + CLICK_LATCH_MS
            // Only HUNTAXE_BLOCK_ONLY cancels useItem; BLACK_HOLE must let useItem fire so Black Hole deploys on-click!
            if (params.rightClickMode == RightClickMode.HUNTAXE_BLOCK_ONLY) {
                cancelItemUseUntilMs = now + CLICK_LATCH_MS
            }
            if (usingBlackHole && wantSlot == params.blackHoleSlot) {
                blackHolePreDeployedMs = now
                ownBlackHole.thrown(player.x, player.eyeY, player.z, now)
            }
        }
        SimulatedMouse.press(client, button)
        // The server sees when a left click on a block ends, so that button stays down for a tick like a real one.
        if (isRightClick) SimulatedMouse.release(client, button) else leftHeld = true

        // Subtle optional downward finger settle (<= 0.012 blocks) on <= 25% of clicks, strictly clamped inside ±0.22 * boxSize.
        if (rnd.nextDouble() < SKULL_CLICK_RECOIL_CHANCE) {
            val limY = box.ysize * SKULL_MAX_OFFSET_SPAN
            val recoilY = -rnd.nextDouble() * SKULL_CLICK_RECOIL_MAX
            aimDriftTarget = Vec3(
                aimDriftTarget.x,
                (aimOffset.y + recoilY).coerceIn(-limY, limY),
                aimDriftTarget.z,
            )
        }

        lastClickMs = now
        predictor.clicked(currentPlan.index, currentPlan.direction, params.rule, now)
        clicksSinceLastStateChange++
        val fs = FailsafeConfig.current()
        if (fs.enabled && fs.tikiPuzzleSanityGuard &&
            isUnresponsiveSkullAnomaly(
                clicksSinceLastStateChange,
                now - lastStateChangeMs,
                fs.tikiPuzzleMaxUnresponsiveClicks,
            )
        ) {
            input.sneak(false)
            input.stand(false)
            lastAnomalyDetail = "puzzle skull unresponsive after $clicksSinceLastStateChange clicks over ${now - lastStateChangeMs} ms"
            log("puzzle ANOMALY $lastAnomalyDetail")
            return Status.ANOMALY
        }
        nextClickGapMs = skullClickGapMs(rnd.nextDouble())
        if (currentPlan.clicks == TikiSolver.UNKNOWN_CLICKS && ++hiddenClicks > 12) {
            log("puzzle hidden skull exceeded 12 clicks")
            return Status.FAILED
        }
        log("puzzle click btn=${button.name} idx=${currentPlan.index} rem=${currentPlan.clicks} sneak=$wantSneak slot=${wantSlot + 1}${if (usingBlackHole) " bh=true" else ""}")
        return Status.SOLVING
    }

    private fun findStepOffFloor(level: ClientLevel, player: LocalPlayer, tikiCoord: BlockPos): Vec3? {
        val candidates = TikiTerrainProbes.collectTikiFloorCandidates(level, player, tikiCoord, player.position())
        for (gf in candidates) {
            val flat = hypot((gf.x - tikiCoord.x).toDouble(), (gf.z - tikiCoord.z).toDouble())
            if (flat !in 1.4..3.1) continue
            if (gf.y + 1.0 - player.y > 0.6) continue
            return Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5)
        }
        return candidates.firstOrNull()?.let { Vec3(it.x + 0.5, it.y + 1.0, it.z + 0.5) }
    }

    private fun findCommittedBackpedalFloor(level: ClientLevel, player: LocalPlayer, tikiCoord: BlockPos): Vec3? {
        val outX = player.x - (tikiCoord.x + 0.5)
        val outZ = player.z - (tikiCoord.z + 0.5)
        val outLen = max(0.01, hypot(outX, outZ))
        val ux = outX / outLen
        val uz = outZ / outLen
        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (gf in TikiTerrainProbes.collectTikiFloorCandidates(level, player, tikiCoord, player.position())) {
            val flat = hypot(gf.x + 0.5 - (tikiCoord.x + 0.5), gf.z + 0.5 - (tikiCoord.z + 0.5))
            if (flat !in 1.75..2.85) continue
            val gx = gf.x + 0.5 - (tikiCoord.x + 0.5)
            val gz = gf.z + 0.5 - (tikiCoord.z + 0.5)
            val dot = (gx * ux + gz * uz) / flat
            if (dot < 0.35) continue
            val stand = Vec3(gf.x + 0.5, gf.y + 1.0, gf.z + 0.5)
            if (!TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), stand)) continue
            val score = (1.0 - dot) * 4.0 + hypot(stand.x - player.x, stand.z - player.z)
            if (score < bestScore) {
                bestScore = score
                best = stand
            }
        }
        return best
    }

    /** Blocks per tick the player is closing in on a point; the client stores the speed with ground friction applied. */
    private fun closingSpeed(player: LocalPlayer, x: Double, z: Double): Double {
        val dx = x - player.x
        val dz = z - player.z
        val length = hypot(dx, dz)
        if (length < 1.0E-6) return 0.0
        return (player.deltaMovement.x * dx + player.deltaMovement.z * dz) / length / GROUND_FRICTION
    }

    companion object {
        /** A walk-in this short keeps sneak held; a longer one lets go to walk at full speed. */
        private const val STICKY_SNEAK_WALK_BLOCKS = 4.5
        private const val STAND_NEAR = 1.5
        private const val STAND_FAR = 3.65
        private const val GROUND_FRICTION = 0.546
        private const val MAX_SOLVE_MS = 15_000L

        /** Longer than [DEFAULT_UNRESPONSIVE_CLICKS] clicks take, so a dead skull is reported as one. */
        private const val STALL_TIMEOUT_MS = 7_000L
        private const val OBSTRUCTED_TRIGGER_TICKS = 5
        private const val REPOSITION_TIMEOUT_MS = 2_000L
        private const val MAX_REPOSITION_ATTEMPTS = 2
        private const val PRE_DEPLOY_VALID_MS = 12_000L
        const val OWN_WAKE_MS = 3_000L

        /**
         * The server ignores a skull click sent too soon after the last one it took. In the 2026-12-22 run (202 clicks) every
         * gap up to 447 ms was ignored and every one from 547 ms on counted.
         */
        const val SKULL_CLICK_GAP_MS = 550L
        const val SKULL_CLICK_JITTER_MS = 30L
        const val CLICK_LATCH_MS = 75L
        const val SKULL_ANCHOR_SPAN = 0.20
        const val SKULL_MAX_OFFSET_SPAN = 0.24
        const val SKULL_DRIFT_RADIUS = 0.085
        const val SKULL_DRIFT_LERP = 0.035
        const val SKULL_DRIFT_MIN_MS = 950L
        const val SKULL_DRIFT_MAX_MS = 1_600L
        const val SKULL_CLICK_RECOIL_CHANCE = 0.25
        const val SKULL_CLICK_RECOIL_MAX = 0.014
        const val SKULL_STEADY_DEG = 4.0
        const val DEFAULT_UNRESPONSIVE_CLICKS = 10
        const val UNRESPONSIVE_MIN_ELAPSED_MS = 1_400L

        /** Vanished skulls are our wake only shortly after an own click; otherwise another player took the Tiki. */
        @JvmStatic
        fun skullsGoneMeansAwake(lastClickMs: Long, nowMs: Long): Boolean =
            lastClickMs > 0L && nowMs - lastClickMs <= OWN_WAKE_MS

        /** Pure WP-7A guard: flags a frozen/fake skull after consecutive dispatched clicks with zero state progression. */
        @JvmStatic
        @JvmOverloads
        fun isUnresponsiveSkullAnomaly(
            clicksSinceChange: Int,
            elapsedSinceChangeMs: Long,
            maxUnresponsiveClicks: Int = DEFAULT_UNRESPONSIVE_CLICKS,
            minElapsedMs: Long = UNRESPONSIVE_MIN_ELAPSED_MS,
        ): Boolean = clicksSinceChange >= maxUnresponsiveClicks && elapsedSinceChangeMs >= minElapsedMs

        /** True only when carry-in arrival nudge is safe (never nudges off a narrow ledge drop when already in skull reach). */
        @JvmStatic
        fun shouldRunArrivalNudge(
            nudgeTicks: Int,
            flatToTiki: Double,
            onGround: Boolean,
            obstructedTicks: Int,
            wantSneak: Boolean,
            eyeToSkull: Double,
            openNeighbors: Int,
            safeStepAhead: Boolean,
        ): Boolean {
            if (nudgeTicks >= 3 || flatToTiki !in 2.85..3.60 || !onGround || obstructedTicks != 0 || wantSneak) return false
            if (!safeStepAhead) return false
            if (eyeToSkull <= 4.15 && openNeighbors < 6) return false
            return true
        }

        /** Picks one calm anchor strictly inside the inner 40% (±0.20 * boxSize) of a skull hitbox. */
        @JvmStatic
        fun pickCalmSkullAnchor(
            boxSizeX: Double,
            boxSizeY: Double,
            boxSizeZ: Double,
            rx: Double,
            ry: Double,
            rz: Double,
        ): DoubleArray = doubleArrayOf(
            (rx.coerceIn(0.0, 1.0) - 0.5) * 2.0 * boxSizeX * SKULL_ANCHOR_SPAN,
            (ry.coerceIn(0.0, 1.0) - 0.5) * 2.0 * boxSizeY * SKULL_ANCHOR_SPAN,
            (rz.coerceIn(0.0, 1.0) - 0.5) * 2.0 * boxSizeZ * SKULL_ANCHOR_SPAN,
        )

        /** Redraw interval for slow critically-damped micro-drift: 650–1,200 ms. */
        @JvmStatic
        fun nextSkullDriftDelayMs(r: Double): Long =
            SKULL_DRIFT_MIN_MS + (r.coerceIn(0.0, 1.0) * (SKULL_DRIFT_MAX_MS - SKULL_DRIFT_MIN_MS)).toLong()

        /** Picks a subtle micro-drift target within ±0.045 blocks of anchor, clamped strictly inside ±0.22 * boxSize. */
        @JvmStatic
        fun pickCalmMicroTarget(
            anchorX: Double,
            anchorY: Double,
            anchorZ: Double,
            boxSizeX: Double,
            boxSizeY: Double,
            boxSizeZ: Double,
            rx: Double,
            ry: Double,
            rz: Double,
        ): DoubleArray {
            val limX = boxSizeX * SKULL_MAX_OFFSET_SPAN
            val limY = boxSizeY * SKULL_MAX_OFFSET_SPAN
            val limZ = boxSizeZ * SKULL_MAX_OFFSET_SPAN
            return doubleArrayOf(
                (anchorX + (rx.coerceIn(0.0, 1.0) - 0.5) * 2.0 * SKULL_DRIFT_RADIUS).coerceIn(-limX, limX),
                (anchorY + (ry.coerceIn(0.0, 1.0) - 0.5) * 2.0 * SKULL_DRIFT_RADIUS).coerceIn(-limY, limY),
                (anchorZ + (rz.coerceIn(0.0, 1.0) - 0.5) * 2.0 * SKULL_DRIFT_RADIUS).coerceIn(-limZ, limZ),
            )
        }

        /** One critically-damped lerp tick toward micro-target (alpha = 0.06), strictly clamped inside ±0.22 * boxSize. */
        @JvmStatic
        fun stepCalmSkullOffset(
            curX: Double,
            curY: Double,
            curZ: Double,
            targetX: Double,
            targetY: Double,
            targetZ: Double,
            boxSizeX: Double,
            boxSizeY: Double,
            boxSizeZ: Double,
        ): DoubleArray {
            val limX = boxSizeX * SKULL_MAX_OFFSET_SPAN
            val limY = boxSizeY * SKULL_MAX_OFFSET_SPAN
            val limZ = boxSizeZ * SKULL_MAX_OFFSET_SPAN
            return doubleArrayOf(
                (curX + (targetX - curX) * SKULL_DRIFT_LERP).coerceIn(-limX, limX),
                (curY + (targetY - curY) * SKULL_DRIFT_LERP).coerceIn(-limY, limY),
                (curZ + (targetZ - curZ) * SKULL_DRIFT_LERP).coerceIn(-limZ, limZ),
            )
        }

        /** True once within 4.0 deg of the skull so Rotation Engine stays steady without stacking aimWander. */
        @JvmStatic
        fun shouldHoldSteadyOnSkull(residualDeg: Double): Boolean = residualDeg <= SKULL_STEADY_DEG

        /** Pure 1-tick click-latch check so offline checks verify it directly. */
        @JvmStatic
        fun isClickLatchActive(nowMs: Long, untilMs: Long): Boolean = untilMs > 0L && nowMs <= untilMs

        /** Time to the next skull click; [r] in 0..1. */
        @JvmStatic
        fun skullClickGapMs(r: Double): Long = SKULL_CLICK_GAP_MS + (r.coerceIn(0.0, 1.0) * SKULL_CLICK_JITTER_MS).toLong()

        /**
         * Resolves `[hotbarSlot, wantSneak (0/1)]` for a puzzle click:
         * - [RightClickMode.BLACK_HOLE]: uses [blackHoleSlot] for BOTH left and right clicks with NO sneaking (falls
         *   back gracefully to Huntaxe+Sneak or Empty Hand only when no Black Hole is on the hotbar).
         */
        @JvmStatic
        fun resolvePuzzleSlotAndSneak(
            mode: RightClickMode,
            isRightClick: Boolean,
            huntaxeSlot: Int,
            blackHoleSlot: Int,
            safeEmptySlot: Int,
        ): IntArray = when (mode) {
            RightClickMode.BLACK_HOLE -> when {
                blackHoleSlot in 0..8 -> intArrayOf(blackHoleSlot, 0)
                isRightClick && safeEmptySlot in 0..8 -> intArrayOf(safeEmptySlot, 0)
                else -> intArrayOf(huntaxeSlot, if (isRightClick) 1 else 0)
            }
            RightClickMode.EMPTY_HAND -> intArrayOf(if (isRightClick) safeEmptySlot else huntaxeSlot, 0)
            RightClickMode.HUNTAXE_BLOCK_ONLY -> intArrayOf(huntaxeSlot, 0)
            RightClickMode.HUNTAXE_SNEAK -> intArrayOf(huntaxeSlot, if (isRightClick) 1 else 0)
        }
    }
}
