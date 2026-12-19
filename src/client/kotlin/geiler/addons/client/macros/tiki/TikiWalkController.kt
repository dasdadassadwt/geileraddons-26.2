package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.navigation.PathWalker
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.SmoothRotation
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Human close-range terrain walker & rock-avoidance controller for [TikiCurveRunner]:
 * - Never locks the camera onto an occluded Tiki through a rock wall; uses visibility hysteresis (`>= 2` consecutive
 *   clear collider ticks) and tracks a smoothed forward path tangent while curving around boulders.
 * - Uses smooth diagonal cornering (`turnFirst = 0°/45°` with strafe) and skips straight fallback whenever a rock lip
 *   or wall sits on the chord.
 * - Tightly escalates crooked rock detours (`pathLen > straight * 1.55 + 2.0`) or `10-tick (0.5 s)` stalls into a
 *   1-click Etherwarp or 1-hop AOTV over the rock instead of wrestling terrain for seconds.
 */
internal class TikiWalkController(
    private val sharedConfig: AreaKillerConfig,
    private val log: (String) -> Unit,
) {
    private val pathWalker = PathWalker()
    private var walkSearch: PathSearch? = null
    private var walkFailStrikes = 0
    private var walkDirectFallback = false
    private var walkDirectSpent = false
    private var walkLastProgressPos: Vec3? = null
    private var walkStuckTicks = 0
    private var walkLookPoint: Vec3? = null
    private var smoothedTangentPoint: Vec3? = null
    private var tikiVisibleTicks = 0
    private var tikiCameraLocked = false
    private var closeLookLoggedFor: BlockPos? = null

    fun activePathPoints(): List<Vec3> = pathWalker.path()?.steps()?.map { it.position } ?: emptyList()

    fun reset() {
        pathWalker.clear()
        walkSearch = null
        walkFailStrikes = 0
        walkDirectFallback = false
        walkDirectSpent = false
        walkLastProgressPos = null
        walkStuckTicks = 0
        walkLookPoint = null
        smoothedTangentPoint = null
        tikiVisibleTicks = 0
        tikiCameraLocked = false
    }

    /** True when the player's body, moved 0.4 along [yaw] and lifted over a one-block step, would sit inside a wall. */
    fun wallAhead(level: ClientLevel, player: LocalPlayer, yaw: Float): Boolean {
        val rad = Math.toRadians(yaw.toDouble())
        val box = player.boundingBox
        val ahead = AABB(box.minX, box.minY + 1.1, box.minZ, box.maxX, box.maxY, box.maxZ)
            .move(-Math.sin(rad) * 0.4, 0.0, Math.cos(rad) * 0.4)
        return !level.noCollision(player, ahead)
    }

    fun isTikiVisible(level: ClientLevel, player: LocalPlayer, tikiGoal: BlockPos): Boolean {
        val tikiEye = Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.9, tikiGoal.z + 0.5)
        val clip = level.clip(ClipContext(player.eyePosition, tikiEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return clip.type == HitResult.Type.MISS ||
            (clip.blockPos.x == tikiGoal.x && clip.blockPos.z == tikiGoal.z && clip.blockPos.y in tikiGoal.y..(tikiGoal.y + 3))
    }

    /** Looks at [target] and keeps the previous walk look point while the change is inside the close-range dead zone. */
    private fun walkLook(player: LocalPlayer, look: LookControl, target: Vec3, exact: Boolean) {
        var point = target
        val prev = walkLookPoint
        if (prev != null) {
            val eye = player.eyePosition
            val delta = Mth.wrapDegrees(SmoothRotation.lookAt(eye, target).yaw - SmoothRotation.lookAt(eye, prev).yaw).toDouble()
            if (!TikiCurveLogic.shouldRetargetLook(delta, hypot(target.x - eye.x, target.z - eye.z))) point = prev
        }
        walkLookPoint = point
        if (exact) look.lookAtExact(point, steady = true) else look.lookAt(point)
    }

    /**
     * Smoothly steers walk camera: NEVER locks onto `tikiEye` when occluded behind rock (`visible == false`).
     * Locks only after `>= 2` consecutive unobstructed ticks within lock range; otherwise tracks a smoothed forward
     * tangent along the path so rounding boulders sweeps smoothly once without right-left-right snapping.
     */
    private fun aimWalkCamera(
        player: LocalPlayer,
        level: ClientLevel,
        destVec: Vec3,
        fallbackAhead: Vec3?,
        tikiGoal: BlockPos?,
        look: LookControl,
        input: WalkInput,
    ): Boolean {
        var visible = false
        if (tikiGoal != null) {
            val tikiEye = Vec3(tikiGoal.x + 0.5, tikiGoal.y + 1.9, tikiGoal.z + 0.5)
            val flat = hypot(player.x - tikiEye.x, player.z - tikiEye.z)
            visible = isTikiVisible(level, player, tikiGoal)
            tikiVisibleTicks = if (visible) tikiVisibleTicks + 1 else 0
            val lockNow = TikiCurveLogic.shouldLockWalkCameraOnTiki(flat, visible, tikiVisibleTicks, tikiCameraLocked, 8.5)
            tikiCameraLocked = lockNow
            if (lockNow) {
                if (closeLookLoggedFor != tikiGoal) {
                    closeLookLoggedFor = tikiGoal
                    log("tiki look lock tiki=${tikiGoal.x},${tikiGoal.y},${tikiGoal.z} dist=${fmt(flat)}")
                }
                smoothedTangentPoint = null
                input.viewElsewhere()
                walkLook(player, look, tikiEye, false)
                return true
            }
        } else {
            tikiVisibleTicks = 0
            tikiCameraLocked = false
        }

        val distNow = player.position().distanceTo(destVec)
        val rawTarget = when {
            distNow <= 7.0 && TikiTerrainProbes.hasWalkableStepBetween(level, player, player.position(), destVec) -> destVec
            fallbackAhead != null -> fallbackAhead
            else -> destVec
        }
        val eyeTarget = rawTarget.add(0.0, player.eyeHeight - 0.25, 0.0)
        val prevSmooth = smoothedTangentPoint
        val smoothTarget = if (prevSmooth == null || prevSmooth.distanceToSqr(eyeTarget) > 36.0) {
            eyeTarget
        } else {
            prevSmooth.lerp(eyeTarget, TANGENT_SMOOTH_ALPHA)
        }
        smoothedTangentPoint = smoothTarget
        walkLook(player, look, smoothTarget, false)
        return visible
    }

    fun tickWalk(
        @Suppress("UNUSED_PARAMETER") client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        region: GateArea,
        toNode: TikiTransitGraph.Node,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TikiCurveRunner.TravelParams,
        finalTikiWalk: Boolean,
        targetTikiCoord: BlockPos?,
        hasUpcomingTeleportEdge: Boolean,
        edgeStartedMs: Long,
        preSwapBlackHole: () -> Unit,
        tryHopOverRock: () -> Boolean,
    ): TikiCurveRunner.Status {
        val destPos = BlockPos.containing(toNode.x, toNode.y + 0.1, toNode.z)
        val destVec = Vec3(toNode.x, toNode.y, toNode.z)
        val distNow = player.position().distanceTo(destVec)
        val reqSneakLos = params.puzzleMode == TikiPuzzleExecutor.RightClickMode.HUNTAXE_SNEAK
        val canPreSwapBh = finalTikiWalk && !hasUpcomingTeleportEdge && distNow <= 4.2 && tikiCameraLocked &&
            TikiCurveLogic.canPreSwapBlackHoleDuringWalk(
                finalTikiWalk = true,
                hasUpcomingTeleport = false,
                distBlocks = distNow,
                tikiCameraLocked = true,
                clearWalkLine = TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec),
            )
        if (canPreSwapBh) {
            preSwapBlackHole()
        } else if ((hasUpcomingTeleportEdge || targetTikiCoord == null) && params.teleportSlot in 0..8) {
            items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)
        }
        input.sneak(reqSneakLos && finalTikiWalk && distNow <= 4.5 && player.isShiftKeyDown)
        val arrivedWalk = if (finalTikiWalk && targetTikiCoord != null) {
            TikiLivePlanner.canReachTikiSkulls(level, player, targetTikiCoord, reqSneakLos) || distNow <= 0.75
        } else {
            distNow <= ARRIVAL_RADIUS
        }
        if (arrivedWalk) {
            reset()
            input.stand(false)
            return TikiCurveRunner.Status.ARRIVED
        }
        if (level.isLoaded(destPos)) {
            val floor = TikiLivePlanner.findSolidFloorAt(level, destPos)
            if (floor == null || abs(toNode.y - (floor.y + 1.0)) > 2.4) {
                log("walk aborted: destination ${destPos.x},${destPos.y},${destPos.z} has no grounded floor")
                return TikiCurveRunner.Status.FAILED
            }
        }
        val maxWalkMs = if (finalTikiWalk) LOCAL_MAX_WALK_DURATION_MS else MAX_WALK_DURATION_MS
        if (Util.getMillis() - edgeStartedMs > maxWalkMs) return TikiCurveRunner.Status.FAILED

        val curPos = player.position()
        val lastProg = walkLastProgressPos
        if (lastProg == null || hypot(curPos.x - lastProg.x, curPos.z - lastProg.z) >= 0.35) {
            walkLastProgressPos = curPos
            walkStuckTicks = 0
        } else {
            walkStuckTicks++
        }

        val tikiGoal = if (finalTikiWalk) targetTikiCoord else null
        if (walkDirectFallback) {
            if (walkStuckTicks >= TikiCurveLogic.WALK_STUCK_FALLBACK_TICKS) {
                log("walk stuck at=${fmtVec(player.position())} dist=${fmt(distNow)} -> path search")
                walkDirectFallback = false
                walkDirectSpent = true
                walkStuckTicks = 0
            } else {
                if (Util.getMillis() - edgeStartedMs > 5_000L) return TikiCurveRunner.Status.FAILED
                val visible = aimWalkCamera(player, level, destVec, null, tikiGoal, look, input)
                input.turnFirst(TikiCurveLogic.walkTurnFirstDeg(finalTikiWalk, distNow, visible))
                val yaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                if (wallAhead(level, player, yaw)) {
                    log("wall ahead stops direct walk dist=${fmt(distNow)} yaw=${fmt(yaw.toDouble())}")
                    walkDirectFallback = false
                    walkDirectSpent = true
                    walkStuckTicks = 0
                    input.stand(false)
                    if (finalTikiWalk && tryHopOverRock()) return TikiCurveRunner.Status.RUNNING
                    return TikiCurveRunner.Status.RUNNING
                }
                val sprint = distNow > SPRINT_ABOVE_BLOCKS
                val needJump = player.onGround() && player.horizontalCollision && destVec.y > player.y + 0.35
                input.walk(yaw, sprint, needJump, strafe = true)
                return TikiCurveRunner.Status.RUNNING
            }
        }

        if (pathWalker.path() == null) {
            if (walkSearch == null) {
                val directYaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                if (!walkDirectSpent && distNow <= 6.0 && abs(destVec.y - player.y) <= 0.6 &&
                    !wallAhead(level, player, directYaw) &&
                    TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec)
                ) {
                    walkDirectFallback = true
                    val visible = aimWalkCamera(player, level, destVec, null, tikiGoal, look, input)
                    input.turnFirst(TikiCurveLogic.walkTurnFirstDeg(finalTikiWalk, distNow, visible))
                    input.walk(
                        directYaw,
                        distNow > SPRINT_ABOVE_BLOCKS,
                        player.onGround() && player.horizontalCollision && destVec.y > player.y + 0.35,
                        strafe = true,
                    )
                    return TikiCurveRunner.Status.RUNNING
                }
                val terrain = Terrain(level, player, sharedConfig, region)
                val start = terrain.standUnder(player)
                if (start == null) {
                    input.stand(player.isInWater)
                    return TikiCurveRunner.Status.RUNNING
                }
                walkSearch = PathSearch(terrain, start, PositionGoal(destPos, terrain), sharedConfig)
            }
            val running = walkSearch!!
            val s = running.step()
            if (s == PathSearch.Status.RUNNING) {
                input.stand(player.isInWater)
                return TikiCurveRunner.Status.RUNNING
            }
            walkSearch = null
            val path = running.path()
            if (path == null || path.length() < 0.35) {
                if (!finalTikiWalk && distNow <= 2.4) return TikiCurveRunner.Status.ARRIVED
                if (finalTikiWalk && tryHopOverRock()) return TikiCurveRunner.Status.RUNNING
                val directYaw = SmoothRotation.lookAt(player.eyePosition, destVec).yaw
                if (!walkDirectSpent && distNow <= 6.5 && !wallAhead(level, player, directYaw) &&
                    TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec)
                ) {
                    walkDirectFallback = true
                    val visible = aimWalkCamera(player, level, destVec, null, tikiGoal, look, input)
                    input.turnFirst(TikiCurveLogic.walkTurnFirstDeg(finalTikiWalk, distNow, visible))
                    input.walk(directYaw, distNow > SPRINT_ABOVE_BLOCKS, destVec.y > player.y + 0.35 && player.onGround(), strafe = true)
                    return TikiCurveRunner.Status.RUNNING
                }
                if (walkDirectSpent) log("walk aborted: no path and the straight walk already failed at=${fmtVec(player.position())}")
                return TikiCurveRunner.Status.FAILED
            }
            // Crooked boulder detour: pivot immediately to a short 1-click Etherwarp or 1-hop AOTV over the rock!
            if (finalTikiWalk && TikiCurveLogic.isCrookedRockDetour(path.length(), distNow) && tryHopOverRock()) {
                log("walk crooked detour len=${fmt(path.length())} straight=${fmt(distNow)} -> escalated to hop-over")
                return TikiCurveRunner.Status.RUNNING
            }
            pathWalker.follow(path, player.position())
        }

        val visiblePre = tikiGoal != null && isTikiVisible(level, player, tikiGoal)
        input.turnFirst(TikiCurveLogic.walkTurnFirstDeg(finalTikiWalk, distNow, visiblePre))
        val step = pathWalker.tick(player, input, sharedConfig)
        aimWalkCamera(player, level, destVec, walkCameraAhead(distNow), tikiGoal, look, input)
        val stallLimit = if (finalTikiWalk) TikiCurveLogic.LOCAL_WALK_STALL_TICKS else NON_LOCAL_WALK_STALL_TICKS
        if (walkStuckTicks >= stallLimit) {
            pathWalker.clear()
            input.stand(false)
            if (finalTikiWalk && tryHopOverRock()) {
                log("walk stalled ${walkStuckTicks}t near rock -> escalated to hop-over")
                return TikiCurveRunner.Status.RUNNING
            }
            log("walk aborted: stalled against obstacle (${walkStuckTicks}t)")
            return TikiCurveRunner.Status.FAILED
        }
        val strikeCap = if (finalTikiWalk) TikiCurveLogic.LOCAL_WALK_MAX_STRIKES else NON_LOCAL_WALK_STRIKE_CAP
        return when (step) {
            PathWalker.Status.WALKING -> TikiCurveRunner.Status.RUNNING
            PathWalker.Status.ARRIVED -> {
                pathWalker.clear()
                val curDist = player.position().distanceTo(destVec)
                val ok = if (finalTikiWalk && targetTikiCoord != null) {
                    TikiLivePlanner.canReachTikiSkulls(level, player, targetTikiCoord, reqSneakLos) || curDist <= 1.2
                } else {
                    curDist <= 2.6
                }
                if (ok) {
                    TikiCurveRunner.Status.ARRIVED
                } else if (finalTikiWalk && tryHopOverRock()) {
                    TikiCurveRunner.Status.RUNNING
                } else if (!walkDirectSpent && curDist <= 5.5 &&
                    !wallAhead(level, player, SmoothRotation.lookAt(player.eyePosition, destVec).yaw) &&
                    TikiTerrainProbes.hasClearGroundWalkLine(level, player, player.position(), destVec)
                ) {
                    walkDirectFallback = true
                    TikiCurveRunner.Status.RUNNING
                } else {
                    if (++walkFailStrikes >= strikeCap) TikiCurveRunner.Status.FAILED else TikiCurveRunner.Status.RUNNING
                }
            }
            PathWalker.Status.STUCK, PathWalker.Status.OFF_PATH, PathWalker.Status.NO_PATH -> {
                pathWalker.clear()
                if (finalTikiWalk && tryHopOverRock()) return TikiCurveRunner.Status.RUNNING
                if (++walkFailStrikes >= strikeCap) TikiCurveRunner.Status.FAILED else TikiCurveRunner.Status.RUNNING
            }
        }
    }

    /** Looks at least 2.2 m down short/walk-out paths so 4-block walks sweep smoothly past corners instead of whipping. */
    private fun walkCameraAhead(distNow: Double): Vec3? {
        val route = pathWalker.path()
        if (route != null) {
            val progress = pathWalker.progress()
            val remaining = route.length() - progress
            if (distNow <= 7.5 || remaining <= 4.5) {
                return route.pointAt(progress + WALK_CAMERA_LOOKAHEAD_MIN)
            }
        }
        return pathWalker.cameraPoint()
    }

    private fun fmtVec(v: Vec3): String = String.format(Locale.ROOT, "%.1f,%.1f,%.1f", v.x, v.y, v.z)

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private companion object {
        const val ARRIVAL_RADIUS = 1.9
        const val SPRINT_ABOVE_BLOCKS = 5.0
        const val MAX_WALK_DURATION_MS = 18_000L
        const val LOCAL_MAX_WALK_DURATION_MS = 8_000L
        const val NON_LOCAL_WALK_STALL_TICKS = 18
        const val NON_LOCAL_WALK_STRIKE_CAP = 2
        const val TANGENT_SMOOTH_ALPHA = 0.22
        const val WALK_CAMERA_LOOKAHEAD_MIN = 2.2
    }
}
