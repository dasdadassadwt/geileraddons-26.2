package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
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
    const val LAUNCH_CLICKS = 3
    const val LAUNCH_MIN_GAIN = 6.0
    private const val WARP_AFTER_MS = 8_000L
    private const val WARP_SETTLE_MS = 3_000L

    @JvmStatic
    fun inSpawnBox(px: Double, py: Double, pz: Double, spawnX: Double, spawnY: Double, spawnZ: Double): Boolean =
        hypot(px - spawnX, pz - spawnZ) <= 6.0 && abs(py - spawnY) <= 4.0

    /** Whether one more straight-up Instant Transmission is worth it: [gain] is what the live trace would cover. */
    @JvmStatic
    fun launchClick(clicksDone: Int, gain: Double): Boolean = clicksDone < LAUNCH_CLICKS && gain >= LAUNCH_MIN_GAIN

    /**
     * The next thing to try after [stuckMs] without a plan: up, then back to a place that had one, then one warp to the
     * spawn, then another lobby.
     */
    @JvmStatic
    fun next(
        spotsLeft: Boolean,
        stuckMs: Long,
        upGain: Double,
        hasKnownSpot: Boolean,
        warped: Boolean,
        sinceWarpMs: Long,
        movedSinceWarp: Boolean,
    ): Action {
        if (!spotsLeft) return Action.NONE
        if (warped) {
            if (!movedSinceWarp) return if (sinceWarpMs >= WARP_SETTLE_MS) Action.LOBBY_HOP else Action.NONE
            if (stuckMs >= WARP_AFTER_MS * 2) return Action.LOBBY_HOP
        } else if (stuckMs >= WARP_AFTER_MS) {
            return Action.WARP
        }
        return when {
            upGain >= LAUNCH_MIN_GAIN -> Action.LAUNCH_UP
            hasKnownSpot -> Action.GO_KNOWN
            else -> Action.NONE
        }
    }
}

/** Right-clicks Instant Transmission straight up: out of the spawn, or out of a place without a plan. */
class TikiUpLaunch(private val log: (String) -> Unit) {
    var lastClickMs = 0L
        private set
    private var armed: String? = null
    private var spawn: TikiTransitGraph.Point3? = null
    private var clicks = 0
    private var startedMs = 0L

    /** [onlyNear] limits the launch to the spawn box around that point; null launches from anywhere. */
    fun arm(why: String, onlyNear: TikiTransitGraph.Point3?, nowMs: Long) {
        armed = why
        spawn = onlyNear
        clicks = 0
        startedMs = nowMs
    }

    fun clear() {
        armed = null
        lastClickMs = 0L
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
        look.lookAlong(player.yRot, -90.0f, false)
        if (holdClicks || nowMs - lastClickMs < CLICK_GAP_MS || player.isShiftKeyDown ||
            !items.holding(player, params.teleportSlot) || look.residualDegrees(player) > AIM_DEG
        ) {
            return true
        }
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level), player.x, player.y + player.eyeHeight, player.z, 0.0, 1.0, 0.0, params.instantReach, 0.1,
        )
        val gain = if (trace.moved) trace.distance else 0.0
        if (!TikiRecoveryRules.launchClick(clicks, gain)) return finish(why, "done gain=${String.format(Locale.ROOT, "%.1f", gain)}")
        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        clicks++
        lastClickMs = nowMs
        log("spawn launch why=$why click=$clicks gain=${String.format(Locale.ROOT, "%.1f", gain)}")
        return true
    }

    private fun finish(why: String, result: String): Boolean {
        log("spawn launch why=$why clicks=$clicks end=$result")
        armed = null
        return false
    }

    private companion object {
        const val CLICK_GAP_MS = 220L
        const val TIMEOUT_MS = 4_000L
        const val AIM_DEG = 8.0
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

    /** The leg being flown is recovery's own: flying it does not mean a plan was found. */
    private var ownLeg = false

    fun reset() {
        stuckSinceMs = 0L
        actedMs = 0L
        warped = false
        warpArrived = false
        warpFrom = null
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
            spotsLeft, nowMs - stuckSinceMs, upGain(level, player, params), known.isNotEmpty(), warped, nowMs - warpMs, warpArrived,
        )
        if (action == TikiRecoveryRules.Action.NONE) return action
        actedMs = nowMs
        if (action == TikiRecoveryRules.Action.WARP) {
            warped = true
            warpArrived = false
            warpMs = nowMs
            warpFrom = player.position()
        }
        log("recover step=$action stuckMs=${nowMs - stuckSinceMs} known=${known.size}")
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
        val trace = InstantTransmission.trace(
            EtherwarpSim.probe(level), player.x, player.y + player.eyeHeight, player.z, 0.0, 1.0, 0.0, params.instantReach, 0.1,
        )
        return if (trace.moved) trace.distance else 0.0
    }

    private companion object {
        const val KNOWN_LIMIT = 20
        const val FIRST_STEP_MS = 1_000L
        const val STEP_GAP_MS = 1_500L
        const val WARP_EXPECT_MS = 8_000L
        const val WARP_MOVED_BLOCKS = 8.0
        const val BACK_MIN_BLOCKS = 4.0
        const val BACK_MAX_BLOCKS = 60.0
        const val BACK_TRIES = 4
        const val BACK_NODE_ID = -1600
        const val BACK_EDGE_ID = -1600
    }
}
