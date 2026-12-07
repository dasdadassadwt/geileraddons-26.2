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
    private var awakenedSignal = false
    private var hiddenClicks = 0
    private var aimOffset = Vec3.ZERO
    private var lastAimIndex = -1
    private var lastRotSnapshot: IntArray? = null
    private var obstructedTicks = 0
    private var repositionTarget: Vec3? = null
    private var repositionStartedMs = 0L
    private var repositionAttempts = 0

    /** True on the exact tick this executor sends a skull right-click so HuntingAxeBlocker never swallows it. */
    @Volatile
    var clickingSkullNow = false
        private set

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
        awakenedSignal = false
        hiddenClicks = 0
        lastAimIndex = -1
        lastRotSnapshot = null
        obstructedTicks = 0
        repositionTarget = null
        repositionStartedMs = 0L
        repositionAttempts = 0
        clickingSkullNow = false
        log("puzzle start base=${targetBase!!.x},${targetBase!!.y},${targetBase!!.z}")
    }

    fun clear() {
        tracker.clear()
        targetBase = null
        awakenedSignal = false
        obstructedTicks = 0
        repositionTarget = null
        repositionAttempts = 0
        clickingSkullNow = false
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
        clickingSkullNow = false
        val base = targetBase ?: return Status.MISSING
        if (awakenedSignal) {
            input.sneak(false)
            log("puzzle awakened via chat")
            return Status.AWAKENED
        }

        val now = Util.getMillis()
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

        look.lookAtExact(aimPoint)
        items.want(player, wantSlot, params.switchMinMs, params.switchMaxMs)

        // Active sidestep around grass / crimson roots / rock lips blocking the skull raycast.
        val stepSpot = repositionTarget
        if (stepSpot != null) {
            input.sneak(false)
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

        input.stand(false)
        input.sneak(wantSneak)
        if (wantSneak) sneakTicks++ else sneakTicks = 0

        if (holdClicks || !items.holding(player, wantSlot)) return Status.SOLVING
        if (wantSneak && (sneakTicks < 2 || !player.isShiftKeyDown)) return Status.SOLVING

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
        clickingSkullNow = isRightClick
        try {
            SimulatedMouse.press(client, button)
            SimulatedMouse.release(client, button)
        } finally {
            clickingSkullNow = false
        }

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

    companion object {
        private const val MAX_SOLVE_MS = 10_000L
        private const val STALL_TIMEOUT_MS = 4_500L
        private const val OBSTRUCTED_TRIGGER_TICKS = 5
        private const val REPOSITION_TIMEOUT_MS = 2_000L
        private const val MAX_REPOSITION_ATTEMPTS = 2
    }
}
