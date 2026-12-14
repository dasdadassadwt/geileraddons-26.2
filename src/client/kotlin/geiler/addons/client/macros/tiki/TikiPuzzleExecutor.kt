package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.sim.EtherwarpMath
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

/**
 * Solves a 3-skull Tiki stack using the shared [TikiSolver] and [TikiPlanTracker]:
 * - Left-clicks (`+N`) use the Huntaxe slot without sneaking.
 * - Right-clicks (`-N`) obey [RightClickMode]: either holding Shift with the Huntaxe (preventing the Huntaxe menu)
 *   or switching to an empty/safe non-ability slot.
 * - Spams clicks at a calibrated humanized interval while watching live block state updates so clicks stop the instant
 *   a run finishes or the Tiki wakes up.
 */
class TikiPuzzleExecutor(private val log: (String) -> Unit) {
    enum class RightClickMode(val label: String) {
        HUNTAXE_SNEAK("Huntaxe (Sneak)"),
        HUNTAXE_BLOCK_ONLY("Huntaxe (Block Only)"),
        EMPTY_HAND("Empty Hand"),
    }

    enum class Status {
        SOLVING,
        AWAKENED,
        MISSING,
        OBSTRUCTED,
        FAILED,
    }

    data class Params(
        val rightClickMode: RightClickMode,
        val huntaxeSlot: Int,
        val safeEmptySlot: Int,
        val spamIntervalMinMs: Int,
        val spamIntervalMaxMs: Int,
        val switchMinMs: Int,
        val switchMaxMs: Int,
        val rule: TikiSolver.Rule,
    )

    private val tracker = TikiPlanTracker()
    private var targetBase: BlockPos? = null
    private var startedMs = 0L
    private var lastProgressMs = 0L
    private var lastClickMs = 0L
    private var nextClickGapMs = 150L
    private var sneakTicks = 0
    private val sneakLatch = SneakLatch()
    private var sneakSeeded = false
    private var stickySneak = false
    private var awakenedSignal = false
    private var hiddenClicks = 0
    private var aimOffset = Vec3.ZERO
    private var lastAimIndex = -1
    private var lastRotSnapshot: IntArray? = null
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

    fun activeLabel(): String {
        val base = targetBase ?: return "Solving"
        return "Solving (${base.x},${base.y},${base.z})"
    }

    fun start(coord: BlockPos) {
        tracker.clear()
        targetBase = coord.above().immutable()
        val now = Util.getMillis()
        startedMs = now
        lastProgressMs = now
        lastClickMs = 0L
        nextClickGapMs = 130L
        sneakTicks = 0
        sneakLatch.reset()
        sneakSeeded = false
        stickySneak = false
        awakenedSignal = false
        hiddenClicks = 0
        lastAimIndex = -1
        lastRotSnapshot = null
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

    fun clear() {
        tracker.clear()
        targetBase = null
        awakenedSignal = false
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
            lastProgressMs = Util.getMillis()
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
            return if (now - startedMs < 400L && lastClickMs == 0L) Status.MISSING else Status.AWAKENED
        }

        val prev = lastRotSnapshot
        if (prev != null && !prev.contentEquals(read)) {
            lastProgressMs = now
        }
        lastRotSnapshot = read.copyOf()

        val currentPlan: TikiSolver.Plan? = when (hiddenCount) {
            0 -> tracker.update(read, params.rule).firstOrNull()
            1 -> TikiSolver.solveWithHidden(read, hiddenIdx)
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
            return Status.MISSING
        }

        val skullPos = base.above(currentPlan.index)
        val shape = level.getBlockState(skullPos).getShape(level, skullPos)
        val box = if (shape.isEmpty) AABB(0.25, 0.0, 0.25, 0.75, 0.5, 0.75) else shape.bounds()
        if (lastAimIndex != currentPlan.index) {
            lastAimIndex = currentPlan.index
            obstructedTicks = 0
            repositionTarget = null
            val rnd = ThreadLocalRandom.current()
            aimOffset = Vec3(
                (rnd.nextDouble() - 0.5) * box.xsize * 0.45,
                (rnd.nextDouble() - 0.5) * box.ysize * 0.45,
                (rnd.nextDouble() - 0.5) * box.zsize * 0.45,
            )
        }
        val aimPoint = Vec3(
            skullPos.x + (box.minX + box.maxX) * 0.5 + aimOffset.x,
            skullPos.y + (box.minY + box.maxY) * 0.5 + aimOffset.y,
            skullPos.z + (box.minZ + box.maxZ) * 0.5 + aimOffset.z,
        )

        val isRightClick = currentPlan.direction < 0
        val wantSneak = isRightClick && params.rightClickMode == RightClickMode.HUNTAXE_SNEAK
        val wantSlot = if (isRightClick && params.rightClickMode == RightClickMode.EMPTY_HAND) {
            params.safeEmptySlot
        } else {
            params.huntaxeSlot
        }
        if (wantSlot !in 0..8) {
            log("puzzle missing valid hotbar slot for ${if (isRightClick) "right" else "left"} click (mode=${params.rightClickMode})")
            return Status.FAILED
        }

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
        // In the band but the skull is still out of reach (height): creep on.
        if (move == TikiMoveRules.Step.STOP && eyeToSkull > 4.15 && flatToTiki > STAND_NEAR) move = TikiMoveRules.Step.CREEP
        walkingIn = false
        if (standAdjustTicks < 40 && move != TikiMoveRules.Step.STOP && player.onGround() && obstructedTicks < 2) {
            walkingIn = true
            standAdjustTicks++
            val yawToward = (Math.toDegrees(atan2((tikiBase.z + 0.5) - player.z, (tikiBase.x + 0.5) - player.x)) - 90.0).toFloat()
            input.sneak(sneakLatch.apply(move == TikiMoveRules.Step.CREEP || (stickySneak && flatToTiki <= STICKY_SNEAK_WALK_BLOCKS)))
            sneakTicks = 0
            input.walk(yawToward, sprint = false, jump = false, strafe = true)
            if (eyeToSkull > 3.95 || flatToTiki > 3.55) return Status.SOLVING
        } else if (standAdjustTicks < 14 && flatToTiki < 1.35 && player.onGround()) {
            val pickedBack = findCommittedBackpedalFloor(level, player, tikiBase)
            if (pickedBack != null) {
                stepBackTarget = pickedBack
                standAdjustTicks++
                val backYaw = (Math.toDegrees(atan2(pickedBack.z - player.z, pickedBack.x - player.x)) - 90.0).toFloat()
                input.sneak(sneakLatch.apply(true))
                sneakTicks = 0
                input.walk(backYaw, sprint = false, jump = false, strafe = true)
                return Status.SOLVING
            } else {
                input.stand(false)
            }
        } else {
            if (flatToTiki in STAND_NEAR..STAND_FAR && eyeToSkull <= 3.95) standAdjustTicks = 0
            input.stand(false)
        }
        if (wantSneak) stickySneak = true
        // Huntaxe-sneak mode keeps the key held between clicks; a right-click in another mode needs it up.
        val sneakNow = sneakLatch.apply(if (isRightClick) wantSneak else wantSneak || stickySneak)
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
            if (params.rightClickMode == RightClickMode.HUNTAXE_BLOCK_ONLY) {
                cancelItemUseUntilMs = now + CLICK_LATCH_MS
            }
        }
        SimulatedMouse.press(client, button)
        SimulatedMouse.release(client, button)

        lastClickMs = now
        nextClickGapMs = drawRange(params.spamIntervalMinMs, params.spamIntervalMaxMs)
        if (currentPlan.clicks == TikiSolver.UNKNOWN_CLICKS && ++hiddenClicks > 12) {
            log("puzzle hidden skull exceeded 12 clicks")
            return Status.FAILED
        }
        log("puzzle click btn=${button.name} idx=${currentPlan.index} rem=${currentPlan.clicks} sneak=$wantSneak slot=${wantSlot + 1}")
        return Status.SOLVING
    }

    private fun drawRange(low: Int, high: Int): Long {
        val lo = max(50, low)
        val hi = max(lo, high)
        return lo.toLong() + (ThreadLocalRandom.current().nextDouble() * (hi - lo)).toLong()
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
        private const val STAND_FAR = 2.95
        private const val GROUND_FRICTION = 0.546
        private const val MAX_SOLVE_MS = 10_000L
        private const val STALL_TIMEOUT_MS = 4_500L
        private const val OBSTRUCTED_TRIGGER_TICKS = 5
        private const val REPOSITION_TIMEOUT_MS = 2_000L
        private const val MAX_REPOSITION_ATTEMPTS = 2
        const val CLICK_LATCH_MS = 75L

        /** Pure 1-tick click-latch check so offline checks verify it directly. */
        @JvmStatic
        fun isClickLatchActive(nowMs: Long, untilMs: Long): Boolean = untilMs > 0L && nowMs <= untilMs
    }
}
