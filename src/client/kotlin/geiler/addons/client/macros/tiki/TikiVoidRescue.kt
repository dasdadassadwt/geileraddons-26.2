package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.failsafe.ExpectedMove
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.navigation.TeleportCheck
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.min

/** Pure rules for instant airborne void/fall rescue, free of Minecraft world types. */
object TikiVoidRescueRules {
    const val TORRHUS_CENTER_X = -650.0
    const val TORRHUS_CENTER_Y = 145.0
    const val TORRHUS_CENTER_Z = 218.0

    /** Falling faster than this (blocks/tick) triggers instant 0 ms airborne rescue. */
    const val FAST_FALL_VY = -0.35

    /** Missing solid floor within this many blocks directly below triggers instant 0 ms airborne rescue. */
    const val DEEP_DROP_BLOCKS = 11.0

    /** Maximum ms to wait for a gentle, non-void landing over nearby ground (replaces the old 2.5 s freeze). */
    const val GENTLE_SETTLE_MS = 450L

    /** Target open-sky ridge altitude where the player regains 360-degree sight across Torrhus islands. */
    const val RIDGE_MIN_Y = 152.0

    /** Grounded or airborne below this Y in RECOVER triggers active upward ridge-climb instead of canyon retries. */
    const val LOW_CANYON_Y = 142.0

    /** Maximum upward AOTV hops during an active ridge-climb recovery episode. */
    const val MAX_RIDGE_CLIMB_CLICKS = 3

    /** True when an airborne player in RECOVER needs immediate active rescue instead of passively falling. */
    @JvmStatic
    fun shouldTriggerAirborneRescue(onGround: Boolean, vy: Double, solidBelowDist: Double): Boolean {
        if (onGround) return false
        if (vy < FAST_FALL_VY) return true
        return solidBelowDist.isNaN() || solidBelowDist > DEEP_DROP_BLOCKS
    }

    /**
     * True when `RECOVER` should actively AOTV-climb 2-3 hops to open ridge altitude (`Y >= 152`) instead of passively
     * dropping into a canyon ditch and re-attempting the same blocked spot.
     */
    @JvmStatic
    fun shouldTriggerRidgeClimbRecovery(
        onGround: Boolean,
        playerY: Double,
        canSeeSky: Boolean,
        recoverStrikes: Int,
        solidBelowDist: Double,
    ): Boolean {
        if (playerY >= RIDGE_MIN_Y && canSeeSky) return false
        if (!onGround && (solidBelowDist.isNaN() || solidBelowDist > 6.5 || playerY < LOW_CANYON_Y)) return true
        if (recoverStrikes >= 2) return true
        return !canSeeSky || playerY < LOW_CANYON_Y
    }

    /** True while an active ridge-climb recovery should keep firing upward hops until reaching open ridge sky. */
    @JvmStatic
    fun shouldContinueRidgeClimb(clicksDone: Int, playerY: Double, canSeeSky: Boolean, gain: Double): Boolean {
        if (clicksDone >= MAX_RIDGE_CLIMB_CLICKS || gain < 5.0) return false
        if (clicksDone >= 1 && playerY >= RIDGE_MIN_Y && canSeeSky) return false
        return true
    }

    /** True when a candidate point has no solid terrain within [maxSafeDrop] blocks below (void exposure). */
    @JvmStatic
    @JvmOverloads
    fun isOverVoid(solidBelowDist: Double, maxSafeDrop: Double = 35.0): Boolean =
        solidBelowDist.isNaN() || solidBelowDist > maxSafeDrop

    /** Horizontal Minecraft yaw aiming inward toward Torrhus Canyon center `(-650, 218)`. */
    @JvmStatic
    fun inwardRescueYaw(px: Double, pz: Double): Float =
        Math.toDegrees(atan2(-(TORRHUS_CENTER_X - px), TORRHUS_CENTER_Z - pz)).toFloat()
}

/**
 * Active airborne emergency rescue during `State.RECOVER`:
 * - When `!player.onGround()` and either falling fast (`vy < -0.35`) or over void/deep drop (`> 11 m`), immediately
 *   (0 ms wait) rescues via (a) a visible Etherwarp onto any safe solid ledge, or (b) 1–2 rapid upward-inward
 *   Instant Transmissions back over solid Torrhus terrain.
 */
class TikiVoidRescue(private val log: (String) -> Unit) {
    private var active = false
    private var ridgeClimbMode = false
    private var climbCompleted = false
    private var justFinishedClimb = false
    private var startedMs = 0L
    var lastClickMs = 0L
        private set
    private var lastExpectedMove: ExpectedMove? = null
    private var clicks = 0
    private var ewFloor: BlockPos? = null
    private var ewAim: Vec3? = null
    private var ewSneakTicks = 0
    private var nextLedgeSearchMs = 0L

    fun isActive(): Boolean = active

    fun expectedMove(nowMs: Long): ExpectedMove? =
        if (nowMs - lastClickMs <= 950L) lastExpectedMove else null

    /** True once after an active ridge-climb recovery finishes at altitude so `tickRecover` re-plans immediately. */
    fun consumeRidgeClimbed(): Boolean {
        val v = justFinishedClimb
        justFinishedClimb = false
        return v
    }

    /** The last click is kept: its teleport may still be on the way, and it runs out by time. */
    fun clear() {
        active = false
        ridgeClimbMode = false
        climbCompleted = false
        justFinishedClimb = false
        startedMs = 0L
        clicks = 0
        ewFloor = null
        ewAim = null
        ewSneakTicks = 0
    }

    /**
     * Ticks airborne void/fall rescue and active ridge-climb recovery. Returns `true` while still actively rescuing
     * or briefly settling over nearby ground, `false` once rescued/climbed or grounded so `TikiMacro.tickRecover`
     * can immediately resume hunting/planning.
     */
    @JvmOverloads
    fun tick(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        walk: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TikiCurveRunner.TravelParams,
        targetHint: BlockPos?,
        recoverSinceMs: Long,
        holdClicks: Boolean,
        nowMs: Long,
        recoverStrikes: Int = 1,
    ): Boolean {
        val liveCanSeeSky = level.canSeeSky(BlockPos.containing(player.x, player.y + 1.8, player.z))
        val belowDist = if (player.onGround()) {
            0.0
        } else {
            val below = TikiLodTerrain.findHybridGroundBelow(level, floor(player.x).toInt(), player.y, floor(player.z).toInt(), 14)
            if (below != null) (player.y - (below.y + 1.0)).coerceAtLeast(0.0) else Double.NaN
        }

        // Active Ridge-Climb Recovery: launch 2-3 AOTV hops up to open ridge altitude (Y >= 152) and hand back mid-air!
        if (active && ridgeClimbMode) {
            return tickRidgeClimb(client, player, level, painted, walk, look, items, params, liveCanSeeSky, holdClicks, nowMs)
        }

        if (!player.onGround()) {
            val needRescue = TikiVoidRescueRules.shouldTriggerAirborneRescue(false, player.deltaMovement.y, belowDist)
            if (!needRescue) {
                if (active && clicks > 0) {
                    log("void rescue back over solid floor dist=${fmt(belowDist)}m clicks=$clicks")
                    clear()
                    return false
                }
                if (!climbCompleted && params.canInstant && params.teleportSlot in 0..8 &&
                    TikiVoidRescueRules.shouldTriggerRidgeClimbRecovery(false, player.y, liveCanSeeSky, recoverStrikes, belowDist)
                ) {
                    engageRidgeClimb(player, liveCanSeeSky, recoverStrikes, nowMs)
                    return tickRidgeClimb(client, player, level, painted, walk, look, items, params, liveCanSeeSky, holdClicks, nowMs)
                }
                walk.stand(false)
                walk.sneak(false)
                return nowMs - recoverSinceMs < TikiVoidRescueRules.GENTLE_SETTLE_MS
            }
        } else {
            if (active && !ridgeClimbMode) {
                log("void rescue landed cleanly clicks=$clicks y=${fmt(player.y)}")
                clear()
            }
            if (!climbCompleted && params.canInstant && params.teleportSlot in 0..8 &&
                TikiVoidRescueRules.shouldTriggerRidgeClimbRecovery(true, player.y, liveCanSeeSky, recoverStrikes, 0.0)
            ) {
                engageRidgeClimb(player, liveCanSeeSky, recoverStrikes, nowMs)
                return tickRidgeClimb(client, player, level, painted, walk, look, items, params, liveCanSeeSky, holdClicks, nowMs)
            }
            return false
        }

        if (!active) {
            active = true
            startedMs = nowMs
            clicks = 0
            ewFloor = null
            ewAim = null
            ewSneakTicks = 0
            log("void rescue ENGAGED y=${fmt(player.y)} vy=${fmt(player.deltaMovement.y)} below=${if (belowDist.isNaN()) "void" else "${fmt(belowDist)}m"}")
        }

        if (params.teleportSlot !in 0..8 || (!params.canInstant && !params.canEther)) {
            clear()
            return false
        }
        if (clicks >= MAX_RESCUE_CLICKS || nowMs - startedMs > MAX_RESCUE_MS) {
            walk.sneak(false)
            log("void rescue finished clicks=$clicks elapsedMs=${nowMs - startedMs}")
            clear()
            return false
        }

        walk.stand(false)
        items.want(player, params.teleportSlot, min(params.switchMinMs, 55), min(params.switchMaxMs, 110))
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
        val livePos = player.position()

        // Path A: fast visible Etherwarp onto any safe solid ledge within reach (preferring near target/center).
        if (params.canEther && clicks == 0) {
            // The search is the costly part of a fall; after a miss the next one waits a tick or two.
            if ((ewFloor == null || ewAim == null) && nowMs >= nextLedgeSearchMs) {
                val ledge = pickRescueLedge(level, player, region, livePos, targetHint, params.etherReach)
                if (ledge != null) {
                    ewFloor = ledge.first
                    ewAim = ledge.second
                    ewSneakTicks = 0
                } else {
                    nextLedgeSearchMs = nowMs + 90L
                }
            }
            val floor = ewFloor
            val aim = ewAim
            if (floor != null && aim != null) {
                look.lookAtWarpPoint(aim)
                val holding = items.holding(player, params.teleportSlot)
                val readySneak = holding && look.residualDegrees(player) <= 22.0
                walk.sneak(readySneak)
                if (readySneak) ewSneakTicks++ else ewSneakTicks = 0
                if (!holdClicks && holding && player.isShiftKeyDown && ewSneakTicks >= 1 && look.residualDegrees(player) <= 10.0) {
                    val land = Vec3(floor.x + 0.5, floor.y + 1.05, floor.z + 0.5)
                    val v = TeleportCheck.warp(level, player, region, livePos, player.getViewVector(1.0f), params.etherReach, land)
                    if (v.ok) {
                        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
                        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
                        clicks++
                        lastClickMs = nowMs
                        lastExpectedMove = ExpectedMove(
                            kind = "EW",
                            fromX = livePos.x,
                            fromY = livePos.y,
                            fromZ = livePos.z,
                            predX = land.x,
                            predY = land.y,
                            predZ = land.z,
                        )
                        ewFloor = null
                        ewAim = null
                        ewSneakTicks = 0
                        walk.sneak(false)
                        log("void rescue Etherwarp -> ${floor.x},${floor.y},${floor.z}")
                        return true
                    } else {
                        ewFloor = null
                        ewAim = null
                    }
                } else {
                    return true
                }
            }
        }

        // Path B: aim upward-inward toward Torrhus center (-650, 145, 218) with clear AOTV trace and click back over terrain!
        walk.sneak(false)
        if (!params.canInstant) {
            return nowMs - startedMs < 500L
        }
        val ray = pickInwardAotvRay(level, player, region, livePos, params.instantReach)
        if (ray == null) {
            clear()
            return false
        }
        look.lookAlong(ray.first, ray.second, true)
        if (holdClicks || player.isShiftKeyDown || !items.holding(player, params.teleportSlot)) return true
        if (nowMs - lastClickMs < RESCUE_CLICK_GAP_MS || look.residualDegrees(player) > 12.0) return true

        val liveDir = player.getViewVector(1.0f)
        val probe = TikiLodTerrain.hybridProbe(level)
        val trace = InstantTransmission.trace(probe, livePos.x, livePos.y, livePos.z, liveDir.x, liveDir.y, liveDir.z, params.instantReach, 0.15)
        if (!trace.moved || trace.distance < 4.5) return true

        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        clicks++
        lastClickMs = nowMs
        lastExpectedMove = ExpectedMove(
            kind = "RESCUE",
            fromX = livePos.x,
            fromY = livePos.y,
            fromZ = livePos.z,
            predX = trace.x,
            predY = trace.y,
            predZ = trace.z,
            dirX = liveDir.x,
            dirY = liveDir.y,
            dirZ = liveDir.z,
        )
        log("void rescue AOTV #$clicks pitch=${fmt(ray.second.toDouble())} gain=${fmt(trace.distance)}")
        return true
    }

    private fun engageRidgeClimb(player: LocalPlayer, canSeeSky: Boolean, recoverStrikes: Int, nowMs: Long) {
        active = true
        ridgeClimbMode = true
        startedMs = nowMs
        clicks = 0
        ewFloor = null
        ewAim = null
        ewSneakTicks = 0
        log("ridge-climb recovery ENGAGED y=${fmt(player.y)} sky=$canSeeSky strikes=$recoverStrikes air=${!player.onGround()}")
    }

    private fun tickRidgeClimb(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        walk: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TikiCurveRunner.TravelParams,
        canSeeSky: Boolean,
        holdClicks: Boolean,
        nowMs: Long,
    ): Boolean {
        walk.stand(false)
        walk.sneak(false)
        if (!params.canInstant || params.teleportSlot !in 0..8 || nowMs - startedMs > MAX_RESCUE_MS) {
            return finishRidgeClimb(player, canSeeSky, "timeout_or_no_aotv")
        }
        items.want(player, params.teleportSlot, min(params.switchMinMs, 55), min(params.switchMaxMs, 110))
        val chimney = !canSeeSky || player.y < TikiRecoveryRules.CHIMNEY_SHAFT_Y_THRESHOLD
        val bestRay = TikiUpLaunch.pickBestLaunchRay(level, player, params, chimney)
        if (!TikiVoidRescueRules.shouldContinueRidgeClimb(clicks, player.y, canSeeSky, bestRay.gain)) {
            return finishRidgeClimb(player, canSeeSky, "reached_or_capped")
        }
        look.lookAlong(bestRay.yaw, bestRay.pitch, true)
        if (holdClicks || player.isShiftKeyDown || !items.holding(player, params.teleportSlot)) return true
        if (nowMs - lastClickMs < RIDGE_CLICK_GAP_MS || look.residualDegrees(player) > 11.0) return true

        val livePos = player.position()
        val liveDir = player.getViewVector(1.0f)
        val probe = TikiLodTerrain.hybridProbe(level)
        val trace = InstantTransmission.trace(probe, livePos.x, livePos.y, livePos.z, liveDir.x, liveDir.y, liveDir.z, params.instantReach, 0.15)
        if (!trace.moved || trace.distance < 5.0) return true
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
        if (region.crossesShut(livePos, Vec3(trace.x, trace.y, trace.z), player.bbWidth * 0.5, 1.8)) {
            return finishRidgeClimb(player, canSeeSky, "shut_region")
        }
        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        clicks++
        lastClickMs = nowMs
        lastExpectedMove = ExpectedMove(
            kind = "RESCUE",
            fromX = livePos.x,
            fromY = livePos.y,
            fromZ = livePos.z,
            predX = trace.x,
            predY = trace.y,
            predZ = trace.z,
            dirX = liveDir.x,
            dirY = liveDir.y,
            dirZ = liveDir.z,
        )
        log("ridge-climb recovery AOTV #$clicks y=${fmt(player.y)} pitch=${fmt(bestRay.pitch.toDouble())} gain=${fmt(trace.distance)} sky=$canSeeSky")
        if (clicks >= TikiVoidRescueRules.MAX_RIDGE_CLIMB_CLICKS) {
            return finishRidgeClimb(player, canSeeSky, "max_clicks")
        }
        return true
    }

    private fun finishRidgeClimb(player: LocalPlayer, canSeeSky: Boolean, why: String): Boolean {
        log("ridge-climb recovery finished clicks=$clicks y=${fmt(player.y)} sky=$canSeeSky end=$why")
        active = false
        ridgeClimbMode = false
        climbCompleted = true
        justFinishedClimb = clicks > 0
        return false
    }

    private fun pickRescueLedge(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        livePos: Vec3,
        targetHint: BlockPos?,
        etherReach: Double,
    ): Pair<BlockPos, Vec3>? {
        val goal = targetHint?.let { Vec3(it.x + 0.5, it.y + 1.5, it.z + 0.5) }
            ?: Vec3(TikiVoidRescueRules.TORRHUS_CENTER_X, TikiVoidRescueRules.TORRHUS_CENTER_Y, TikiVoidRescueRules.TORRHUS_CENTER_Z)
        // Quick check of loaded Tiki spots first (reliable solid platforms).
        val nearSpots = TikiCoords.all()
            .filter { level.isLoaded(it) && livePos.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) <= etherReach * etherReach }
            .sortedBy { goal.distanceToSqr(it.x + 0.5, it.y + 1.0, it.z + 0.5) }
            .take(5)
        for (spot in nearSpots) {
            val floor = TikiTerrainProbes.findStandableNearTiki(level, spot) ?: continue
            val aim = TikiTerrainProbes.findAirSafeEtherAimOnBlock(level, player, region, livePos, player.deltaMovement.y, floor, etherReach, 4)
            if (aim != null) return floor to aim
        }
        // Fallback: tight ray fan toward Torrhus center / goal.
        val vantages = TikiTerrainProbes.discoverEtherwarpVantages(
            level, player, region, livePos, goal, min(etherReach, 48.0), 4, allowLateralBypass = true,
            deadlineNanos = TikiRouteRepairLogic.deadlineAfterMs(2L),
        )
        for ((floor, _) in vantages) {
            val aim = TikiTerrainProbes.findAirSafeEtherAimOnBlock(level, player, region, livePos, player.deltaMovement.y, floor, etherReach, 4)
            if (aim != null) return floor to aim
        }
        return null
    }

    private fun pickInwardAotvRay(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        livePos: Vec3,
        instantReach: Double,
    ): Pair<Float, Float>? {
        val probe = TikiLodTerrain.hybridProbe(level)
        val centerYaw = TikiVoidRescueRules.inwardRescueYaw(livePos.x, livePos.z)
        val pitches = floatArrayOf(-38f, -50f, -26f, -64f)
        val yawOffsets = floatArrayOf(0f, 22f, -22f, 50f, -50f, 85f, -85f)
        var best: Pair<Float, Float>? = null
        var bestScore = Double.NEGATIVE_INFINITY
        val centerVec = Vec3(TikiVoidRescueRules.TORRHUS_CENTER_X, TikiVoidRescueRules.TORRHUS_CENTER_Y, TikiVoidRescueRules.TORRHUS_CENTER_Z)
        val curDistCenter = livePos.distanceTo(centerVec)
        for (pitch in pitches) {
            for (yo in yawOffsets) {
                val yaw = centerYaw + yo
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val tr = InstantTransmission.trace(probe, livePos.x, livePos.y, livePos.z, dir.x, dir.y, dir.z, instantReach, 0.2)
                if (!tr.moved || tr.distance < 5.5) continue
                val next = Vec3(tr.x, tr.y, tr.z)
                if (region.crossesShut(livePos, next, player.bbWidth * 0.5, 1.8)) continue
                val ground = TikiLodTerrain.findHybridGroundBelow(level, floor(next.x).toInt(), next.y, floor(next.z).toInt(), 40)
                val inwardGain = curDistCenter - next.distanceTo(centerVec)
                val score = tr.distance * 1.2 + inwardGain * 1.5 + (if (ground != null) 40.0 else 0.0) + (next.y - livePos.y) * 0.6
                if (score > bestScore) {
                    bestScore = score
                    best = yaw to pitch
                }
            }
        }
        return best
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private companion object {
        const val MAX_RESCUE_CLICKS = 3
        const val MAX_RESCUE_MS = 1_400L
        const val RESCUE_CLICK_GAP_MS = 135L
        const val RIDGE_CLICK_GAP_MS = 120L
    }
}
