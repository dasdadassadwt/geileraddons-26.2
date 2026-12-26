package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.failsafe.ExpectedMove
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.macros.sim.InstantTransmission
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** The spawn launch and the ladder back from a place without a plan, free of Minecraft types. */
object TikiRecoveryRules {
    enum class Action { NONE, LAUNCH_UP, GO_KNOWN, WARP, LOBBY_HOP }

    const val SPAWN_X = -720.0
    const val SPAWN_Y = 94.0
    const val SPAWN_Z = 141.0
    const val TORRHUS_BOUNDS_PAD_XZ = 96.0
    const val TORRHUS_MIN_Y = 85.0
    const val TORRHUS_MAX_Y = 225.0
    private const val DEFAULT_MIN_X = -759.0
    private const val DEFAULT_MAX_X = -544.0
    private const val DEFAULT_MIN_Z = 146.0
    private const val DEFAULT_MAX_Z = 290.0

    /** Pure WP-2D Torrhus Canyon safety box (TikiCoords min/max X/Z inflated by ±96 blocks + hard Y [85..225]). */
    @JvmStatic
    fun isWithinTorrhusBounds(x: Double, y: Double, z: Double, coords: List<IntArray>): Boolean {
        if (y < TORRHUS_MIN_Y || y > TORRHUS_MAX_Y) return false
        var minX = DEFAULT_MIN_X
        var maxX = DEFAULT_MAX_X
        var minZ = DEFAULT_MIN_Z
        var maxZ = DEFAULT_MAX_Z
        if (coords.isNotEmpty()) {
            minX = Double.POSITIVE_INFINITY
            maxX = Double.NEGATIVE_INFINITY
            minZ = Double.POSITIVE_INFINITY
            maxZ = Double.NEGATIVE_INFINITY
            for (c in coords) {
                if (c.size < 3) continue
                val cx = c[0].toDouble()
                val cz = c[2].toDouble()
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cz < minZ) minZ = cz
                if (cz > maxZ) maxZ = cz
            }
            if (!minX.isFinite() || !maxX.isFinite() || !minZ.isFinite() || !maxZ.isFinite()) {
                minX = DEFAULT_MIN_X
                maxX = DEFAULT_MAX_X
                minZ = DEFAULT_MIN_Z
                maxZ = DEFAULT_MAX_Z
            }
        }
        return x >= minX - TORRHUS_BOUNDS_PAD_XZ &&
            x <= maxX + TORRHUS_BOUNDS_PAD_XZ &&
            z >= minZ - TORRHUS_BOUNDS_PAD_XZ &&
            z <= maxZ + TORRHUS_BOUNDS_PAD_XZ
    }
    const val LAUNCH_CLICKS = 3
    const val CHIMNEY_MAX_CLICKS = 6
    const val CHIMNEY_RIM_Y = 140.0
    const val CHIMNEY_MIN_EXIT_Y = 136.0
    const val CHIMNEY_SHAFT_Y_THRESHOLD = 138.0
    const val LAUNCH_MIN_GAIN = 6.0
    const val MAX_LAUNCH_ATTEMPTS_PER_EPISODE = 1
    private const val WARP_AFTER_MS = 8_000L
    private const val WARP_SETTLE_MS = 3_000L

    @JvmStatic
    fun inSpawnBox(px: Double, py: Double, pz: Double, spawnX: Double, spawnY: Double, spawnZ: Double): Boolean =
        hypot(px - spawnX, pz - spawnZ) <= 6.0 && abs(py - spawnY) <= 4.0

    /** Whether one more open-air launch Instant Transmission is worth it: [gain] is what the live trace would cover. */
    @JvmStatic
    fun launchClick(clicksDone: Int, gain: Double): Boolean = clicksDone < LAUNCH_CLICKS && gain >= LAUNCH_MIN_GAIN

    /** True when the launch must use a steep vertical chimney exit instead of a shallow diagonal hop. */
    @JvmStatic
    fun isChimneyLaunchNeeded(isSpawnMode: Boolean, playerY: Double, canSeeSky: Boolean): Boolean =
        isSpawnMode || (!canSeeSky && playerY < CHIMNEY_SHAFT_Y_THRESHOLD)

    /**
     * Whether a spawn/shaft chimney launch should keep clicking upward: never terminates while still under a ceiling
     * (`!canSeeSky`) or below rim height (`Y < 136`) while upward clearance (`gain >= 6 m`) exists.
     */
    @JvmStatic
    fun shouldContinueChimneyLaunch(clicksDone: Int, playerY: Double, canSeeSky: Boolean, gain: Double): Boolean {
        if (clicksDone >= CHIMNEY_MAX_CLICKS || gain < LAUNCH_MIN_GAIN) return false
        if (clicksDone < 1) return true
        if (!canSeeSky) return true
        if (playerY < CHIMNEY_MIN_EXIT_Y) return true
        return playerY < CHIMNEY_RIM_Y && clicksDone < 5
    }

    /**
     * Scores a steep chimney launch ray by vertical climb, multi-hop sky clearance, and sky visibility at the endpoint
     * (rejecting shallow overhang-slamming angles in favor of `-78°..-88°` clear-sky shafts).
     */
    @JvmStatic
    fun scoreChimneyRay(
        verticalClimb: Double,
        multiHopVerticalGain: Double,
        endpointCanSeeSky: Boolean,
        hop1CanSeeSky: Boolean,
        pitchDeg: Float,
    ): Double {
        var score = verticalClimb * 2.5 + multiHopVerticalGain * 1.6
        if (endpointCanSeeSky) score += 60.0
        if (hop1CanSeeSky) score += 20.0
        // Strongly prefer steep chimney pitches (-76..-88 deg) over shallow overhang-hitting pitches.
        if (pitchDeg in -88.5f..-76.0f) score += 12.0
        else if (pitchDeg > -74.0f) score -= (pitchDeg + 74.0f) * 2.5
        return score
    }

    /**
     * The next thing to try after [stuckMs] without a plan: at most [MAX_LAUNCH_ATTEMPTS_PER_EPISODE] `LAUNCH_UP`
     * attempt per stuck episode, then immediately escalate to `GO_KNOWN`, then one warp to spawn, then another lobby.
     */
    @JvmStatic
    @JvmOverloads
    fun next(
        spotsLeft: Boolean,
        stuckMs: Long,
        upGain: Double,
        hasKnownSpot: Boolean,
        warped: Boolean,
        sinceWarpMs: Long,
        movedSinceWarp: Boolean,
        launchAttempts: Int = 0,
    ): Action {
        if (!spotsLeft) return Action.NONE
        if (warped) {
            if (!movedSinceWarp) return if (sinceWarpMs >= WARP_SETTLE_MS) Action.LOBBY_HOP else Action.NONE
            if (stuckMs >= WARP_AFTER_MS * 2) return Action.LOBBY_HOP
        } else if (stuckMs >= WARP_AFTER_MS) {
            return Action.WARP
        }
        return when {
            launchAttempts < MAX_LAUNCH_ATTEMPTS_PER_EPISODE && upGain >= LAUNCH_MIN_GAIN -> Action.LAUNCH_UP
            hasKnownSpot -> Action.GO_KNOWN
            else -> Action.NONE
        }
    }

    /** How long a teleport click may still be on the way; planning before that would start from the wrong place. */
    @JvmStatic
    fun landingWaitMs(pingMs: Double): Long = (pingMs + 150.0).toLong().coerceIn(200L, 700L)
}

/** Right-clicks Instant Transmission out of Torrhus spawn chimney or out of a place without a plan. */
class TikiUpLaunch(private val log: (String) -> Unit) {
    var lastClickMs = 0L
        private set
    private var lastExpectedMove: ExpectedMove? = null
    private var armed: String? = null
    private var spawn: TikiTransitGraph.Point3? = null
    private var clicks = 0
    private var startedMs = 0L
    private var yawJitter = 0f

    fun isActive(): Boolean = armed != null

    /** [onlyNear] limits the launch to the spawn box around that point; null launches from anywhere. */
    fun arm(why: String, onlyNear: TikiTransitGraph.Point3?, nowMs: Long) {
        armed = why
        spawn = onlyNear
        clicks = 0
        startedMs = nowMs
        yawJitter = ((java.util.concurrent.ThreadLocalRandom.current().nextDouble() - 0.5) * 14.0).toFloat()
    }

    fun expectedMove(nowMs: Long): ExpectedMove? =
        if (nowMs - lastClickMs <= 950L) lastExpectedMove else null

    fun clear() {
        armed = null
        lastClickMs = 0L
        lastExpectedMove = null
    }

    /** True while the launch still owns the view and the movement keys. */
    fun tick(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        walk: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: TikiCurveRunner.TravelParams,
        holdClicks: Boolean,
        nowMs: Long,
    ): Boolean {
        val why = armed ?: return false
        spawn?.let {
            if (clicks == 0 && !TikiRecoveryRules.inSpawnBox(player.x, player.y, player.z, it.x, it.y, it.z)) return finish(why, "not at spawn")
        }
        if (!params.canInstant || params.teleportSlot !in 0..8) return finish(why, "no Instant Transmission item")
        if (nowMs - startedMs > TIMEOUT_MS) return finish(why, "timeout")
        items.want(player, params.teleportSlot, params.switchMinMs, params.switchMaxMs)
        walk.stand(false)
        walk.sneak(false)

        val liveCanSeeSky = level.canSeeSky(BlockPos.containing(player.x, player.y + 1.8, player.z))
        val chimneyMode = TikiRecoveryRules.isChimneyLaunchNeeded(spawn != null, player.y, liveCanSeeSky)
        val bestRay = pickBestLaunchRay(level, player, params, chimneyMode, yawJitter)

        // Terminate chimney launch once above rim with open sky (or if truly blocked everywhere).
        if (chimneyMode && clicks >= 1 && !TikiRecoveryRules.shouldContinueChimneyLaunch(clicks, player.y, liveCanSeeSky, bestRay.gain)) {
            return finish(why, "chimney y=${String.format(Locale.ROOT, "%.1f", player.y)} sky=$liveCanSeeSky gain=${String.format(Locale.ROOT, "%.1f", bestRay.gain)}")
        }
        if (!chimneyMode && (clicks >= 2 || bestRay.gain < TikiRecoveryRules.LAUNCH_MIN_GAIN)) {
            return finish(why, "open gain=${String.format(Locale.ROOT, "%.1f", bestRay.gain)}")
        }

        look.lookAlong(bestRay.yaw, bestRay.pitch, chimneyMode)
        val clickGap = if (chimneyMode) CHIMNEY_CLICK_GAP_MS else CLICK_GAP_MS
        val aimTol = if (chimneyMode) CHIMNEY_AIM_DEG else AIM_DEG
        if (holdClicks || nowMs - lastClickMs < clickGap || player.isShiftKeyDown ||
            !items.holding(player, params.teleportSlot) || look.residualDegrees(player) > aimTol
        ) {
            return true
        }
        val probe = EtherwarpSim.probe(level)
        val liveDir = player.getViewVector(1.0f)
        val trace = InstantTransmission.trace(
            probe, player.x, player.y, player.z, liveDir.x, liveDir.y, liveDir.z, params.instantReach, 0.1,
        )
        val gain = if (trace.moved) trace.distance else 0.0
        if (gain < TikiRecoveryRules.LAUNCH_MIN_GAIN) {
            // Keep turning if a clear ray exists; only bail if even the best ray is blocked.
            if (bestRay.gain < TikiRecoveryRules.LAUNCH_MIN_GAIN) {
                return finish(why, "blocked gain=${String.format(Locale.ROOT, "%.1f", gain)}")
            }
            return true
        }
        if (chimneyMode) {
            if (!TikiRecoveryRules.shouldContinueChimneyLaunch(clicks, player.y, liveCanSeeSky, gain)) {
                return finish(why, "done chimney y=${String.format(Locale.ROOT, "%.1f", player.y)} sky=$liveCanSeeSky")
            }
        } else if (clicks >= 2 || !TikiRecoveryRules.launchClick(clicks, gain)) {
            return finish(why, "done gain=${String.format(Locale.ROOT, "%.1f", gain)}")
        }
        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        clicks++
        lastClickMs = nowMs
        lastExpectedMove = ExpectedMove(
            kind = "LAUNCH",
            fromX = player.x,
            fromY = player.y,
            fromZ = player.z,
            predX = trace.x,
            predY = trace.y,
            predZ = trace.z,
            dirX = liveDir.x,
            dirY = liveDir.y,
            dirZ = liveDir.z,
        )
        log(
            "spawn launch why=$why mode=${if (chimneyMode) "chimney" else "open"} click=$clicks " +
                "pitch=${String.format(Locale.ROOT, "%.0f", bestRay.pitch)} gain=${String.format(Locale.ROOT, "%.1f", gain)} " +
                "y=${String.format(Locale.ROOT, "%.1f", player.y)} sky=$liveCanSeeSky",
        )
        return true
    }

    private fun finish(why: String, result: String): Boolean {
        log("spawn launch why=$why clicks=$clicks end=$result")
        armed = null
        return false
    }

    data class LaunchRay(val yaw: Float, val pitch: Float, val gain: Double, val score: Double)

    companion object {
        const val CLICK_GAP_MS = 180L
        const val CHIMNEY_CLICK_GAP_MS = 115L
        const val TIMEOUT_MS = 4_500L
        const val AIM_DEG = 8.0
        const val CHIMNEY_AIM_DEG = 9.0

        private val CHIMNEY_PITCHES = floatArrayOf(-86.0f, -82.0f, -78.0f, -88.0f)
        private val CHIMNEY_YAWS = floatArrayOf(0.0f, 25.0f, -25.0f, 60.0f, -60.0f, 115.0f, -115.0f, 180.0f)
        private val OPEN_PITCHES = floatArrayOf(-58.0f, -66.0f, -74.0f, -48.0f)
        private val OPEN_YAWS = floatArrayOf(0.0f, 35.0f, -35.0f, 90.0f, -90.0f, 180.0f)

        /** Shared ray scorer used by both [TikiUpLaunch] and [TikiRecovery.upGain] so recovery never fires blocked launches. */
        fun pickBestLaunchRay(
            level: ClientLevel,
            player: LocalPlayer,
            params: TikiCurveRunner.TravelParams,
            chimneyMode: Boolean,
            yawJitter: Float = 0f,
        ): LaunchRay {
            val probe = EtherwarpSim.probe(level)
            val toCenterYaw = TikiVoidRescueRules.inwardRescueYaw(player.x, player.z) + yawJitter
            val pitches = if (chimneyMode) CHIMNEY_PITCHES else OPEN_PITCHES
            val yawOffsets = if (chimneyMode) CHIMNEY_YAWS else OPEN_YAWS
            var best = LaunchRay(toCenterYaw, pitches[0], 0.0, Double.NEGATIVE_INFINITY)

            for (p in pitches) {
                for (yo in yawOffsets) {
                    val y = toCenterYaw + yo
                    val dir = Vec3.directionFromRotation(p, y)
                    val tr1 = InstantTransmission.trace(probe, player.x, player.y, player.z, dir.x, dir.y, dir.z, params.instantReach, 0.1)
                    val g1 = if (tr1.moved) tr1.distance else 0.0
                    if (g1 < TikiRecoveryRules.LAUNCH_MIN_GAIN) continue
                    val vClimb1 = tr1.y - player.y
                    val hop1Sky = level.canSeeSky(BlockPos.containing(tr1.x, tr1.y + 1.8, tr1.z))

                    val score = if (chimneyMode) {
                        // Simulate up to 2 follow-up upward hops to verify multi-hop sky clearance out of the canyon shaft.
                        var cx = tr1.x
                        var cy = tr1.y
                        var cz = tr1.z
                        for (step in 0 until 2) {
                            val trN = InstantTransmission.trace(probe, cx, cy, cz, dir.x, dir.y, dir.z, params.instantReach, 0.15)
                            if (!trN.moved || trN.distance < 4.0) break
                            cx = trN.x
                            cy = trN.y
                            cz = trN.z
                        }
                        val multiVertGain = (cy - player.y).coerceAtLeast(vClimb1)
                        val endSky = level.canSeeSky(BlockPos.containing(cx, cy + 1.8, cz))
                        TikiRecoveryRules.scoreChimneyRay(vClimb1, multiVertGain, endSky, hop1Sky, p)
                    } else {
                        if (vClimb1 < 3.5) continue
                        g1 * 1.4 + vClimb1 * 1.2 + (if (hop1Sky) 22.0 else 0.0) - (abs(yo) * 0.04)
                    }

                    if (score > best.score) {
                        best = LaunchRay(y, p, g1, score)
                    }
                }
            }
            return best
        }
    }
}

/** Runs the [TikiRecoveryRules] ladder: remembers places that had a plan and finds the way back to one. */
class TikiRecovery(private val log: (String) -> Unit) {
    private val known = ArrayDeque<Vec3>()
    private var stuckSinceMs = 0L
    private var actedMs = 0L
    private var warped = false
    private var warpMs = 0L
    private var warpFrom: Vec3? = null
    private var warpArrived = false
    private var launchAttempts = 0

    /** The leg being flown is recovery's own: flying it does not mean a plan was found. */
    private var ownLeg = false

    fun reset() {
        stuckSinceMs = 0L
        actedMs = 0L
        warped = false
        warpArrived = false
        warpFrom = null
        launchAttempts = 0
        ownLeg = false
    }

    /** A recovery warp was just sent: the world, slot and position may change. */
    fun expectingWarp(nowMs: Long): Boolean = warpMs > 0L && nowMs - warpMs <= WARP_EXPECT_MS

    /** A plan was found: the episode is over, and where the player stands is worth coming back to. */
    fun planFound(player: LocalPlayer) {
        if (ownLeg) {
            ownLeg = false
            return
        }
        reset()
        if (!player.onGround()) return
        val here = player.position()
        if (known.none { it.distanceToSqr(here) < 16.0 }) {
            known.addLast(here)
            if (known.size > KNOWN_LIMIT) known.removeFirst()
        }
    }

    /** True once, when the recovery warp has actually moved the player. */
    fun arrivedFromWarp(player: LocalPlayer): Boolean {
        val from = warpFrom ?: return false
        if (warpArrived || player.position().distanceTo(from) <= WARP_MOVED_BLOCKS) return false
        warpArrived = true
        launchAttempts = 0
        return true
    }

    /** What to try now, on the ground without a plan. The caller carries the action out. */
    fun next(
        level: ClientLevel,
        player: LocalPlayer,
        spotsLeft: Boolean,
        params: TikiCurveRunner.TravelParams,
        nowMs: Long,
    ): TikiRecoveryRules.Action {
        if (stuckSinceMs == 0L) stuckSinceMs = nowMs
        if (!player.onGround() || nowMs - stuckSinceMs < FIRST_STEP_MS || nowMs - actedMs < STEP_GAP_MS) {
            return TikiRecoveryRules.Action.NONE
        }
        val action = TikiRecoveryRules.next(
            spotsLeft, nowMs - stuckSinceMs, upGain(level, player, params), known.isNotEmpty(),
            warped, nowMs - warpMs, warpArrived, launchAttempts,
        )
        if (action == TikiRecoveryRules.Action.NONE) return action
        actedMs = nowMs
        if (action == TikiRecoveryRules.Action.LAUNCH_UP) {
            launchAttempts++
        } else if (action == TikiRecoveryRules.Action.WARP) {
            warped = true
            warpArrived = false
            warpMs = nowMs
            warpFrom = player.position()
        }
        log("recover step=$action stuckMs=${nowMs - stuckSinceMs} launches=$launchAttempts known=${known.size}")
        return action
    }

    /** One leg back to the nearest place that had a plan: walk, else Etherwarp, else fly. */
    fun planBack(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph?,
        params: TikiCurveRunner.TravelParams,
    ): TikiLivePlanner.LivePlan? {
        val from = player.position()
        val recorded = graph?.nodes().orEmpty().map { Vec3(it.x, it.y, it.z) }
        val places = (known.toList() + recorded).filter { it.distanceTo(from) in BACK_MIN_BLOCKS..BACK_MAX_BLOCKS }
            .sortedBy { it.distanceToSqr(from) }.take(BACK_TRIES)
        for (place in places) {
            val floor = TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(place.x, place.y, place.z)) ?: continue
            val node = TikiLivePlanner.junctionNode(BACK_NODE_ID, floor)
            val stand = Vec3(node.x, node.y, node.z)
            val distance = from.distanceTo(stand)
            val edge = if (TikiTerrainProbes.hasClearGroundWalkLine(level, player, from, stand)) {
                TikiTransitGraph.Edge(BACK_EDGE_ID, -1, BACK_NODE_ID, TikiTransitGraph.EdgeKind.WALK, distance / 4.3)
            } else {
                val aim = if (params.canEther) {
                    TikiLivePlanner.findAirSafeEtherAimOnBlock(level, player, region, from, 0.0, floor, params.etherReach, 0)
                } else {
                    null
                }
                if (aim != null) TikiLivePlanner.etherEdge(BACK_EDGE_ID, -1, BACK_NODE_ID, floor, aim, 1.0) else null
            } ?: continue
            log("recover back to ${floor.x},${floor.y},${floor.z} by ${edge.kind}")
            ownLeg = true
            return TikiLivePlanner.LivePlan(
                TikiLivePlannerLogic.PlanOption(
                    TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND, edge.costSeconds, listOf(edge),
                    TikiTransitGraph.Point3(node.x, node.y, node.z), "recover-back", distance,
                ),
                mapOf(BACK_NODE_ID to node),
            )
        }
        val flight = places.firstOrNull()?.let {
            TikiPrePlanner.planScoutFlight(level, player, region, params, it.x, it.z)
        }
        ownLeg = flight != null
        return flight
    }

    private fun upGain(level: ClientLevel, player: LocalPlayer, params: TikiCurveRunner.TravelParams): Double {
        if (!params.canInstant) return 0.0
        val sky = level.canSeeSky(BlockPos.containing(player.x, player.y + 1.8, player.z))
        val chimney = TikiRecoveryRules.isChimneyLaunchNeeded(false, player.y, sky)
        return TikiUpLaunch.pickBestLaunchRay(level, player, params, chimney).gain
    }

    private companion object {
        const val KNOWN_LIMIT = 20
        const val FIRST_STEP_MS = 500L
        const val STEP_GAP_MS = 550L
        const val WARP_EXPECT_MS = 8_000L
        const val WARP_MOVED_BLOCKS = 8.0
        const val BACK_MIN_BLOCKS = 4.0
        const val BACK_MAX_BLOCKS = 60.0
        const val BACK_TRIES = 4
        const val BACK_NODE_ID = -1600
        const val BACK_EDGE_ID = -1600
    }
}
