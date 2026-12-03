package geiler.addons.client.macros.killer

import geiler.addons.client.utility.DurationText
import geiler.addons.client.macros.area.Paint
import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintStore
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.config.MacroWorkspaceConfig
import geiler.addons.client.macros.dojo.DojoMacro
import geiler.addons.client.macros.input.CpsClicker
import geiler.addons.client.macros.input.InputSwap
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.navigation.HopPlanner
import geiler.addons.client.macros.navigation.InstantHops
import geiler.addons.client.macros.navigation.LookHeight
import geiler.addons.client.macros.navigation.PathfindMacro
import geiler.addons.client.macros.navigation.RouteRunner
import geiler.addons.client.macros.navigation.StuckEscape
import geiler.addons.client.macros.navigation.WarpRule
import geiler.addons.client.macros.pathing.AreaMemory
import geiler.addons.client.macros.pathing.EntityGoal
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.SearchBudget
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.pathing.WalkGraph
import geiler.addons.client.macros.pathing.WalkGraphs
import geiler.addons.client.macros.pathing.WorldStore
import geiler.addons.client.macros.record.RecordLines
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.utility.ModPaths
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import java.util.function.DoubleSupplier
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import geiler.addons.client.macros.pathing.TerrainCache

/**
 * Finds a configured mob in the stretch of tunnel it was started in, walks to it and kills it - and never goes through
 * the gate that closes that stretch off.
 *
 * The loop is: search for a route to the nearest thing worth killing, follow it while the route is kept up to date behind
 * the scenes, and click once standing somewhere the crosshair can reach. Long stretches of route are crossed by teleport
 * jumps ([RouteRunner]). A mob that has been brought below a share of its health is finished off with the Black Hole
 * instead: the held item is changed after the configured pause and the right mouse button is clicked on it.
 *
 * Every click is a simulated mouse click ([SimulatedMouse]) at a rate drawn from the configured range, and only while the
 * crosshair is on the mob - a click on whatever the crosshair has drifted onto would be a block broken.
 *
 * The gate is enforced three times over, because each layer covers a failure of the next. Mobs in the gate zone or seen
 * through the gate are never picked. The planner is built on a [Terrain] that has no stands in the gate zone, so no route
 * can go through it - and since it only walks from where the player stands, it cannot reach the other side any other way.
 * And every tick the player's own position is checked: if anything at all - a knockback, a lagged teleport, a bug - has
 * put the player in the gate zone, the macro stops and lets go of the keys rather than try to walk back.
 */
class AreaKillerMacro private constructor(internal val config: AreaKillerConfig) {
    internal enum class State {
        /** No route: looking for one. */
        SEARCHING,

        /** Following a route. */
        WALKING,

        /** In range of the target and hitting it. */
        ENGAGING,

        /** Warping onto the ground next to a target the feet cannot get to. */
        WARPING,
    }

    internal val scanner = TargetScanner()
    internal val runner = RouteRunner(config).also { it.log = { text -> diagnostics(text) } }
    internal val look = LookControl()
    internal val aim = AimPoint(config)
    internal val chase = DirectChase()
    internal val items = ItemSwitcher()
    internal val inputSwap = InputSwap()
    internal val leftClicker = CpsClicker(
        SimulatedMouse.Button.LEFT, DoubleSupplier { config.leftCpsMin }, DoubleSupplier { config.leftCpsMax },
        DoubleSupplier { config.draw(config.cpsRandomnessMin, config.cpsRandomness) },
    )
    internal val rightClicker = CpsClicker(
        SimulatedMouse.Button.RIGHT, DoubleSupplier { config.rightCpsMin }, DoubleSupplier { config.rightCpsMax },
        DoubleSupplier { config.draw(config.cpsRandomnessMin, config.cpsRandomness) },
    )

    internal var running = false
    internal var area: GateArea? = null
    internal var state = State.SEARCHING
    internal var target: Entity? = null
    internal var search: PathSearch? = null
    internal var searchGoal: EntityGoal? = null

    /** The height the view looks at on a route, eased so it does not follow every slab. */
    internal val routeHeight = LookHeight()

    /** Notices a walk that goes nowhere, for the log. */
    internal val stall = StallWatch()
    internal val pause = StallWatch()

    /** How fluid the walk is, counted in five second windows for the log, and a watch for standing still with a target and nothing to wait for. */
    internal val walkStats = WalkStats()
    internal val standWatch = StandWatch()

    /** The rest point: since when nothing has been in reach, the search for a way to it or to a spot round it, and where that is. */
    internal var idleSinceMillis = 0L
    internal var restWhyAtMillis = 0L
    internal var restSearch: PathSearch? = null
    internal var resting = false
    internal var restWanderAtMillis = 0L
    internal var restBlockedUntilMillis = 0L
    internal var restPollTicks = 0
    internal var plannedTargetPosition: Vec3? = null

    /** A route to the mob after this one, worked out while this one is fought, and what is needed to work it out. */
    internal class Prepared(val entity: Entity, val route: Path, val from: Vec3, val madeAtMillis: Long, val targetAt: Vec3)
    internal var prepared: Prepared? = null

    /** The mobs in the order the planner wants them: the first is the target, the second the one after it. */
    internal var plan: List<Entity> = emptyList()

    /** The mobs round the player, refreshed a few times a second, and whether they are so many within reach that the player stands to fight. */
    internal var nearMobs: List<Entity> = emptyList()
    internal var nearAtMillis = 0L
    internal var clusterStanding = false
    internal var clusterIdleTicks = 0
    internal var clusterOffUntilMillis = 0L

    init {
        // A stretch of route with mobs along it is walked, and they are killed on the way, before it is skipped by a teleport.
        runner.shortcutBlocked = { route, from, to -> mobsOnWay(route, from, to) }
        // A warp along a route is for a long clear stretch that it really shortens, and not while there is work close by.
        runner.warpMinRoute = WarpRule.MIN_ROUTE
        runner.warpWorthIt = { remaining, flight, gain -> WarpRule.allow(remaining, flight, gain, mobsNearForWarp()) }
    }

    /** Whether a mob on the list is within [WARP_MOB_RADIUS] blocks: it is the work, and a warp past it is not. */
    internal fun mobsNearForWarp(): Boolean {
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        val level = client.level ?: return false
        return scanner.candidates(player, level, config.mobs, WARP_MOB_RADIUS, 1) { entity -> onThisSideOfGate(player, entity) }.isNotEmpty()
    }

    /** The walk cost to a mob, in blocks, from the map of the ground; NaN when there is no map that says. */
    internal fun walkCostTo(mob: Entity): Double {
        val client = Minecraft.getInstance()
        val player = client.player ?: return Double.NaN
        val level = client.level ?: return Double.NaN
        return walkCostsOf(player, level, listOf(mob))?.firstOrNull() ?: Double.NaN
    }

    /**
     * The walk to each of these mobs in blocks, from the map of the ground, for the [COST_POOL] nearest of them; NaN for the others and when
     * there is no map that is believed, infinity for one that cannot be walked to. Null when there is no map or the setting is off.
     */
    internal fun walkCostsOf(player: LocalPlayer, level: ClientLevel, mobs: List<Entity>): DoubleArray? {
        if (!config.useRouteMap || mobs.isEmpty()) return null
        val region = area ?: return null
        val terrain = Terrain(level, player, config, region)
        val start = terrain.standUnder(player) ?: return null
        val order = mobs.indices.sortedBy { player.distanceToSqr(mobs[it]) }.take(COST_POOL)
        val approach = max(approachNow, PLANNER_MIN_APPROACH)
        val costs = WalkGraphs.walkCosts(terrain, start, order.map { EntityGoal(listOf(mobs[it]), approach, terrain) }) ?: return null
        val out = DoubleArray(mobs.size) { Double.NaN }
        for ((k, i) in order.withIndex()) out[i] = costs[k]
        return out
    }

    /** One line per choice: the first few mobs with the line to them, the walk to them and whether they stay. */
    internal fun logChoice(found: List<Entity>, costs: DoubleArray, straights: DoubleArray, keep: BooleanArray) {
        val now = Util.getMillis()
        if (now - lastChoiceLogMillis < CHOICE_LOG_MILLIS) return
        lastChoiceLogMillis = now
        val rows = found.indices.sortedBy { straights[it] }.take(5).joinToString(" ") { i ->
            val cost = costs[i]
            val shown = if (cost.isNaN()) "?" else if (cost.isInfinite()) "none" else one(cost)
            "[${MobIds.label(found[i])} line=${one(straights[i])} walk=$shown ${if (keep[i]) "keep" else "drop"}]"
        }
        diagnostics("target choice candidates=${found.size} dropped=${keep.count { !it }} costMs=${one(costMillis)} $rows")
    }

    internal var lastChoiceLogMillis = 0L
    internal var costMillis = 0.0
    internal var movingWhileSearching = false
    internal var nextSearch: PathSearch? = null
    internal var nextGoal: EntityGoal? = null
    internal var nextStart: Vec3? = null
    internal var nextEntity: Entity? = null
    internal var nextTried = false
    internal var repathTicks = 0
    internal var stuckStrikes = 0
    internal var failedSearches = 0
    internal var rescanAtMillis = 0L
    internal var finisherGaveUpOn: Entity? = null
    internal var finisherReadyMillis = 0L

    /** How close the player gets to the target it has now, drawn from the configured distance and its variation. */
    internal var approachNow = config.approachDistance

    /** Whether the player is crouched for the target it has: drawn once per mob, held until that mob is gone. */
    internal val sneakRule = SneakRule()
    internal var sneakApplied = false

    /** Whether the view is on the target (visible and inside the view cone), and what the view was last put on, for the log. */
    internal val focus = LookFocus()
    internal var lastLook = ""

    /** The mob walked toward while a route is searched, and the way last headed, for the idle look. */
    internal var searchMover: Entity? = null
    internal var directActive = false
    internal var idleHeading = Double.NaN

    /** The last second of walking, tick by tick: 0 not moving, 1 forward only, 2 anything else; and the tick count for the aim line. */
    internal val moveRing = IntArray(20)
    internal var moveRingAt = 0
    internal var aimTicks = 0
    internal var targetHealth = Double.NaN
    internal var lastTargetY = 0.0
    internal var targetYSeen = false
    internal var calmUntilMillis = 0L

    /** The session: since when the macro has been running, and how many mobs it has killed since. */
    internal var sessionStartMillis = 0L
    internal var sessionKills = 0

    /** The mob last hit, and when: what decides whether a mob that is gone was a kill. */
    internal var lastHit: Entity? = null
    internal var lastHitMillis = 0L
    internal var sessionEndMillis = 0L

    /** When the time run was last added to the total, and when the totals were last written. */
    internal var totalsTickMillis = 0L
    internal var totalsSavedMillis = 0L

    /** The failsafe: since when the player has been trying to get closer to the target, and from how far. 0 is not started. */
    internal var approachSinceMillis = 0L
    internal var approachFromDistance = 0.0

    /** The target that was last warped onto, and how many times in a row. */
    internal var directWarpTarget: Entity? = null
    internal var directWarps = 0
    internal var directHops = 0

    /** The mob the server said is being hunted with the Huntaxe, and until when it is the Black Hole's and not the weapon's. */
    internal var huntTarget: Entity? = null
    internal var huntUntilMillis = 0L

    /** With nothing to do: what the view rests on, and until when. */
    internal var idleLookPoint: Vec3? = null
    internal var idleLookUntilMillis = 0L

    internal var lastShutLogMillis = 0L
    internal var lastDeviationLogMillis = 0L

    internal var onMobNow = false
    internal var onMobSinceMillis = 0L

    internal var idleOnMob = false
    internal var idleMob: Entity? = null
    internal var idlePollTicks = 0
    internal var idleNoticeAtMillis = 0L

    /** Times a mob moved more than a block but less than its limit, so the route to it was left as it was; logged now and then. */
    internal var skippedReplans = 0
    internal var lastReplanLogMillis = 0L

    /** How many off-path failures have come in a row, and when the first was. */
    internal var offPathCount = 0
    internal var offPathFirstMillis = 0L

    internal var backOffTicks = 0
    internal var backOffSide = 1.0f

    internal var lastScanLogMillis = 0L

    companion object {
        /** Most targets one search will consider at once. Each one costs a check per expanded node. */
        internal const val MAX_CANDIDATES = 24

        /** How many of the nearest mobs have the walk to them costed, and from how many costed mobs the others - far ones - are left out. */
        internal const val COST_POOL = 12
        internal const val UNCOSTED_DROP_FROM = 3
        internal const val CHOICE_LOG_MILLIS = 1000L

        /** How many of the planned mobs the search gets as one goal. */
        internal const val GOAL_PLANNED = 3
        internal const val SCAN_LOG_MILLIS = 3000L
        internal const val ONE_TAP_IGNORE_MILLIS = 1500L
        internal const val PREPARED_MAX_AGE_MILLIS = 6000L
        internal const val PREPARED_MAX_PLAYER_MOVE = 3.5
        internal const val KEEP_MIN_REMAINING = 1.5
        internal const val KEEP_END_DISTANCE = 2.0
        internal const val EMPTY_SCAN_PAUSE_MILLIS = 400L

        /** The pause after the mobs tried could not be got to: short, because other mobs may be waiting. */
        internal const val FAILED_SEARCH_PAUSE_MILLIS = 100L

        /** How much higher than the best jump a mob has to be for the way up to be a teleport, not a walk. */
        internal const val LEDGE_EXTRA = 0.5

        /** A route point nearer than this, flat, is not looked at: see [steerView]. */
        internal const val NEAR_LOOK_BLOCKS = 2.5

        /** After a rest spot that could not be got to, how long before the next try, and how often a walk to one is checked for a mob in reach. */
        internal const val REST_RETRY_MILLIS = 15_000L
        internal const val REST_POLL_TICKS = 10

        /** How often a held idle look checks for a mob coming into view, in ticks, and how long a person takes to notice one. */
        internal const val IDLE_POLL_TICKS = 4
        internal const val IDLE_NOTICE_MIN_MILLIS = 150L
        internal const val IDLE_NOTICE_MAX_MILLIS = 350L
        internal const val REST_WHY_MILLIS = 2_000L

        /** Getting off a corner: this many ticks of walking back and a little to one side, at this angle off straight back. */
        internal const val BACK_OFF_TICKS = 7
        internal const val BACK_OFF_DEGREES = 40.0f

        /** How long a target that cannot be reached is left alone. */

        /** How far a target may wander from where the route was planned before it is planned again. */
        internal const val REPLAN_TARGET_MOVE = 1.0

        /** Failed routes in a row before the target is written off rather than approached again. */
        internal const val MAX_STUCK_STRIKES = 3

        /** The aim line is written every this many ticks while the macro runs. */
        internal const val AIM_TRACE_TICKS = 5

        /** Beyond this distance to the target the view leans toward the next mob of the plan, by this share of the way. */
        internal const val FAR_VIEW_DISTANCE = 12.0
        internal const val NEXT_VIEW_PULL = 0.2

        /**
         * The planner never stops further in than this, whatever the approach distance: the last stretch to a mob is the
         * direct chase's, which follows a mob that moves, and a planner asked for "right next to it" is asked for a stand
         * that may not exist.
         */
        internal const val PLANNER_MIN_APPROACH = 1.2

        /** The closest the approach distance is allowed to be set to stand from, so that something can still be hit. */
        internal const val MAX_STAND_OFF = 2.7

        /** A target that moves this far up or down in one tick is flying; the aim stays calm for a while after. */
        internal const val VERTICAL_SPEED = 0.12
        internal const val CALM_HOLD_MILLIS = 600L

        /** How long the Black Hole may be clicked on one mob, once in hand, before going back to the weapon. */
        internal const val FINISHER_PATIENCE_MILLIS = 20_000L

        /**
         * A mob counts as killed when it dies or disappears this soon after it was last hit by the macro, near the player.
         * One that walks off or is left behind is not a kill, and neither is one that went with its chunk.
         */
        internal const val KILL_CREDIT_MILLIS = 3000L
        internal const val KILL_CREDIT_DISTANCE = 12.0

        /** How long a target the failsafe gave up on is left alone, and how long after a hit the failsafe waits. */
        internal const val FAILSAFE_IGNORE_MILLIS = 20_000L
        internal const val FAILSAFE_HIT_GRACE_MILLIS = 1500L

        /**
         * How often in a row the macro warps onto or toward the same target before it leaves it alone, as one it cannot get
         * to: out of a pool, then onto a ledge, then next to the mob is three.
         */
        internal const val MAX_DIRECT_WARPS = 3

        /** How far round the player mobs are looked for to tell a crowd from a lone mob, and how often that is looked again. */
        internal const val NEAR_RADIUS = 14.0
        internal const val SHUT_LOG_MILLIS = 2000L
        internal const val DEVIATION_LOG_BLOCKS = 1.0
        internal const val KEEP_MAX_DEVIATION = 1.0

        /** A mob on the list this close keeps a warp along the route from being taken. */
        internal const val WARP_MOB_RADIUS = 20.0
        internal const val NEAR_REFRESH_MILLIS = 100L
        internal const val ROUTE_SAMPLE = 2.0

        /** Hops toward one mob in a row: they are short, and a chain of them is how a mob across a gap or up a wall is reached. */
        internal const val MAX_DIRECT_HOPS = 6

        /** How many mobs of the plan a hop is looked for toward, nearest first. */
        internal const val HOP_CANDIDATES = 3

        /**
         * How long a mob the server says is being hunted with the Huntaxe or captured by the Black Hole is not hit with the
         * weapon, after the last time it said so: it is the Black Hole's.
         */
        internal const val HUNT_LOCK_MILLIS = 6000L

        /** With nothing to do, how long the view rests on one thing before it looks at another: drawn between these. */
        internal const val IDLE_LOOK_MIN_MILLIS = 1200L
        internal const val IDLE_LOOK_MAX_MILLIS = 3200L

        /** How far ahead the idle look's point is put; the angles are what count, not the distance. */
        internal const val IDLE_LOOK_RANGE = 16.0

        internal var instance: AreaKillerMacro? = null

        /** Where the macro's events go for the module's bounded diagnostics log; set by the module. */
        @JvmField
        var diagnostics: (String) -> Unit = {}

        @JvmStatic
        fun init(config: AreaKillerConfig) {
            val macro = AreaKillerMacro(config)
            instance = macro
            ClientTickEvents.START_CLIENT_TICK.register { macro.tick(it) }
            ClientReceiveMessageEvents.GAME.register { message, _ -> macro.onServerMessage(message.string) }
        }

        @JvmStatic
        fun isRunning(): Boolean = instance?.running == true

        @JvmStatic
        fun start() {
            instance?.begin()
        }

        @JvmStatic
        fun stop(reason: String) {
            val macro = instance ?: return
            if (macro.running) macro.halt(reason)
        }

        /** The route being walked, for the overlay. */
        @JvmStatic
        fun currentPath(): Path? = instance?.runner?.path()

        /** Whether the macro is running straight at its target now, with no route: the overlay draws the line itself. */
        fun isDirect(): Boolean = instance?.directActive == true

        /** How far along [currentPath] the player is, in blocks. */
        @JvmStatic
        fun currentProgress(): Double = instance?.runner?.progress() ?: 0.0

        /** What is being hunted, for the overlay. */
        @JvmStatic
        fun currentTarget(): Entity? = instance?.target

        /** The mob after this one, once picked, for the overlay; null when none is. */
        @JvmStatic
        fun nextTarget(): Entity? {
            val macro = instance ?: return null
            return macro.prepared?.entity ?: macro.nextEntity?.takeIf { macro.nextSearch != null }
                ?: macro.plan.firstOrNull { it !== macro.target && it.isAlive && !it.isRemoved }
        }

        /** The route worked out to the next mob, once it is ready, for the overlay. */
        @JvmStatic
        fun nextPath(): Path? = instance?.prepared?.route

        /** The area being enforced, or null before the first start. */
        @JvmStatic
        fun currentArea(): GateArea? = instance?.area

        /** How long the session has been running, or how long the last one ran; 0 before the first. */
        @JvmStatic
        fun sessionMillis(): Long {
            val macro = instance
            if (macro == null || macro.sessionStartMillis == 0L) return 0L
            return (if (macro.running) Util.getMillis() else macro.sessionEndMillis) - macro.sessionStartMillis
        }

        /** The mobs killed in this session, or in the last one. */
        @JvmStatic
        fun sessionKills(): Int = instance?.sessionKills ?: 0

        /** What the macro is doing right now in a few words, or null when it is not running. For the HUD. */
        @JvmStatic
        fun hudLine(): String? {
            val macro = instance
            if (macro == null || !macro.running) return null
            val target = macro.target
            return when (macro.state) {
                State.SEARCHING -> if (target == null) "Searching" else "Planning route"
                State.WALKING -> (
                    if (macro.runner.controlsView()) {
                        "Teleporting"
                    } else if (target == null) {
                        "Walking"
                    } else {
                        "Approaching " + MobIds.label(target)
                    }
                    ) + String.format(Locale.ROOT, " · %.0f m", macro.runner.remaining())
                State.ENGAGING -> if (target == null) {
                    "Fighting"
                } else {
                    (if (macro.capturing()) "Capturing " else if (macro.wantsFinisher()) "Finishing " else "Fighting ") +
                        MobIds.label(target)
                }
                State.WARPING -> if (target == null) "Warping" else "Warping to " + MobIds.label(target)
            }
        }

        /** A duration as a clock: 04:05, or 1:04:05 once it is an hour or more. */
        @JvmStatic
        fun clock(millis: Long): String = DurationText.clock(millis / 1000L, padMinutes = true, hours = true)

        /** One line about the state of the macro, for the status command. */
        @JvmStatic
        fun describe(): String {
            val macro = instance ?: return "not initialised"
            val where = macro.area?.let { ", " + it.describe() } ?: ""
            val learnt = if (macro.running && macro.config.learnArea) ", area memory: " + AreaMemory.describe() else ""
            return (
                if (macro.running) {
                    "running (" + macro.state.name.lowercase(Locale.getDefault()) + "), " + macro.sessionSummary()
                } else {
                    "stopped"
                }
                ) + where + learnt
        }

        /** The kill list, the statistics and every setting are in the Macros workspace file. */
        internal fun saveConfig() = MacroWorkspaceConfig.save()

        internal fun message(text: String) {
            diagnostics(text)
            Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal("§6[Area Killer] §r$text"))
        }
    }
}

internal val UNSAFE_WORLD_FILE_CHAR = Regex("[^a-z0-9._-]")
