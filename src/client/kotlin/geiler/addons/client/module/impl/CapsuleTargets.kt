package geiler.addons.client.module.impl

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.hunting.CapsuleFlight
import geiler.addons.client.hunting.Critter
import geiler.addons.client.hunting.CritterLead
import geiler.addons.client.hunting.CritterMotion
import geiler.addons.client.performance.PingTracker
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale

/**
 * The critters a capsule could hit, with their boxes and where they are heading, shared by Capsule Predict and
 * Critter Predict so the two always agree. Idle unless one of them is on and a capsule is in hand. Client-thread state.
 */
object CapsuleTargets {
    /** One critter. [offset] is its hittable box relative to [entity]'s position. */
    class Target(val critter: Critter, val entity: Entity, private val offset: AABB) {
        internal val motion = CritterMotion()
        internal var lastGrounded = Long.MIN_VALUE / 2
        internal var lastSeen = 0L
        internal var forecast: Forecast? = null
        private var lastRaw = CritterLead.STILL
        private var lead = CritterLead.STILL
        private var previousLead = CritterLead.STILL

        /** The box as drawn this frame. */
        fun box(): AABB = offset.move(ProjectedLabelRenderer.entityBox(entity).let { Vec3(it.center.x, it.minY, it.center.z) })

        /** The box as of this tick. */
        internal fun tickBox(): AABB = offset.move(entity.position())

        /** How far it will have moved when a capsule thrown now has flown for [ticks]. */
        fun leadAt(ticks: Double): Vec3 {
            val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
            // Blended between ticks, or the aim would step twenty times a second.
            return previousLead.at(ticks + delay).lerp(lead.at(ticks + delay), partial)
        }

        internal fun update(next: CritterLead) {
            previousLead = lead
            lead = lead.towards(next, LEAD_SHARE)
            val far = JITTER_TICKS
            rawJitter += (next.at(far).distanceTo(lastRaw.at(far)) - rawJitter) * FORECAST_SMOOTHING
            shownJitter += (lead.at(far).distanceTo(previousLead.at(far)) - shownJitter) * FORECAST_SMOOTHING
            lastRaw = next
        }

        internal fun rawLeadAt(ticks: Double): Vec3 = lead.at(ticks)
    }

    /** A guess kept to compare with what the critter then did; only the average error is logged. */
    internal class Forecast(val due: Long, val from: Vec3, val expected: Vec3)

    private const val SCAN_RADIUS = 64.0
    private const val DISPLAY_RADIUS = 2.0
    private const val KEEP_RADIUS = 5.0
    private const val MILLIS_PER_TICK = 50.0

    /** The client draws an entity gliding to its last known position, so what is on screen is already this old. */
    private const val INTERPOLATION_TICKS = 2.0

    /** A name tag that is refreshed is gone for a moment; the critter under it is not. */
    private const val KEEP_TICKS = 10

    /** How much of each tick's new guess is taken over; the rest of the jitter is averaged away. */
    private const val LEAD_SHARE = 0.15
    private const val DELAY_SHARE = 0.05

    /** A hop leaves the ground for this long at most; treating it as flight would throw the lead up and down. */
    private const val HOP_TICKS = 12
    private const val JITTER_TICKS = 20.0
    private const val STEP_HEIGHT = 1.05
    private const val GROUND_SEARCH = 4.0
    private const val WALK_CLEARANCE = 0.6
    private const val ARRIVAL_MARGIN = 0.2
    private const val FORECAST_TICKS = 10
    private const val FORECAST_MIN_MOVE = 0.5
    private const val FORECAST_SMOOTHING = 0.05

    /** Where the head sits on an armor stand and on an item display, both drawn 0.6 blocks wide. */
    private val STAND_HEAD = AABB(-0.3, 1.35, -0.3, 0.3, 1.95, 0.3)
    private val DISPLAY_HEAD = AABB(-0.3, -0.45, -0.3, 0.3, 0.15, 0.3)

    /** Nothing but a name tag to go by: a block around it, as Critter Markers draws. */
    private val LABEL_ONLY = AABB(-0.4, -0.4, -0.4, 0.4, 0.4, 0.4)

    /** By name tag id. */
    private val known = LinkedHashMap<Int, Target>()

    private var clock = 0L
    private var ledError = 0.0
    private var unledError = 0.0
    private var rawJitter = 0.0
    private var shownJitter = 0.0

    var targets: List<Target> = emptyList()
        private set

    /** Ticks a critter is ahead of what the screen shows by the time the server throws the capsule. */
    var delay = 0.0
        private set

    @JvmStatic
    fun isCapsule(id: String): Boolean = id == "CRITTER_CAPSULE" || id == "MASTERFUL_CRITTER_CAPSULE"

    fun holding(): Boolean =
        Minecraft.getInstance().player?.let { isCapsule(SkyblockItems.skyBlockId(it.mainHandItem)) } == true

    /** Average miss in blocks of a 10 tick guess for moving critters, against not leading at all. */
    fun accuracy(): String = String.format(Locale.ROOT, "%.2f/%.2f", ledError, unledError)

    /** Average blocks the spot 20 ticks ahead moves per tick, as shown against unsmoothed. */
    fun jitter(): String = String.format(Locale.ROOT, "%.2f/%.2f", shownJitter, rawJitter)

    fun clear() {
        targets = emptyList()
        known.clear()
        delay = 0.0
    }

    /** Call every client tick, after [CritterSafari.tick]. */
    fun tick() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        val player = mc.player
        val wanted = CapsulePredictModule.INSTANCE.isActive() || CritterPredictModule.INSTANCE.isActive()
        if (!wanted || level == null || player == null || !holding()) {
            clear()
            return
        }
        clock++
        val now = System.nanoTime()
        PingTracker.request(mc.connection, now)
        val measured = (PingTracker.latestMs(now) ?: 0) / MILLIS_PER_TICK + INTERPOLATION_TICKS
        delay = if (delay == 0.0) measured else delay + (measured - delay) * DELAY_SHARE

        val displays = ClientEntitySnapshot.nearby(level, player, SCAN_RADIUS).filter(::isHeadDisplay)
        for (sighting in CritterSafari.sightings()) {
            val label = sighting.label
            if (label.isRemoved) continue
            // A critter keeps the model it was first matched to. Picking anew each time swapped between two of them.
            val current = known[label.id]?.takeIf { it.critter == sighting.critter && keeps(it, label) }
            if (current != null) {
                current.lastSeen = clock
                continue
            }
            val (entity, offset) = model(sighting, displays)
            if (entity.isRemoved) continue
            // A refreshed name tag has a new id, but it is still the same critter.
            val renamed = known.entries.firstOrNull { it.value.entity === entity }
            if (renamed != null && renamed.value.lastSeen == clock) continue
            val target = renamed?.also { known.remove(it.key) }?.value?.takeIf { it.critter == sighting.critter }
                ?: Target(sighting.critter, entity, offset)
            target.lastSeen = clock
            known[label.id] = target
        }
        known.values.removeIf { it.entity.isRemoved || clock - it.lastSeen > KEEP_TICKS }
        for (target in known.values) {
            target.motion.add(target.entity.position())
            target.update(lead(level, player, target))
            score(target)
        }
        targets = known.values.toList()
    }

    /** Whether [target] is still what [label] belongs to. One found by its name tag alone may yet get a real model. */
    private fun keeps(target: Target, label: Entity): Boolean =
        !target.entity.isRemoved && target.entity !== label && target.entity.distanceToSqr(label) <= KEEP_RADIUS * KEEP_RADIUS

    /** Follows the critter's heading through the world: it slides along walls, steps up ledges and stays on the ground. */
    private fun lead(level: ClientLevel, player: LocalPlayer, target: Target): CritterLead {
        val steps = target.motion.steps()
        val box = target.tickBox()
        val start = box.center
        val height = start.y - box.minY
        if (!target.entity.isInWater && blockHit(level, player, start, start.add(0.0, -height - WALK_CLEARANCE, 0.0)) != null) {
            target.lastGrounded = clock
        }
        val walks = clock - target.lastGrounded <= HOP_TICKS
        if (steps[0].horizontalDistanceSqr() == 0.0 && (walks || steps[0].y == 0.0)) return CritterLead.STILL

        fun open(from: Vec3, to: Vec3): Boolean = from == to || blockHit(level, player, from, to) == null
        val points = arrayListOf(Vec3.ZERO)
        var at = start
        for (chunk in steps.chunked(CritterLead.STRIDE)) {
            val move = chunk.reduce(Vec3::add)
            for (slide in listOf(Vec3(move.x, 0.0, 0.0), Vec3(0.0, 0.0, move.z))) {
                val raised = at.add(0.0, STEP_HEIGHT, 0.0)
                if (open(at, at.add(slide))) at = at.add(slide)
                else if (walks && open(at, raised) && open(raised, raised.add(slide))) at = raised.add(slide)
            }
            if (walks) {
                val ground = blockHit(level, player, at, at.add(0.0, -GROUND_SEARCH, 0.0))
                if (ground != null) at = Vec3(at.x, ground.location.y + height, at.z)
            } else {
                val rise = Vec3(0.0, move.y, 0.0)
                if (open(at, at.add(rise))) at = at.add(rise)
            }
            points.add(at.subtract(start))
        }
        return CritterLead(points)
    }

    private fun score(target: Target) {
        val position = target.entity.position()
        val forecast = target.forecast
        if (forecast != null && clock < forecast.due) return
        if (forecast != null) {
            val moved = position.distanceTo(forecast.from)
            if (moved >= FORECAST_MIN_MOVE) {
                ledError += (position.distanceTo(forecast.expected) - ledError) * FORECAST_SMOOTHING
                unledError += (moved - unledError) * FORECAST_SMOOTHING
            }
        }
        target.forecast = Forecast(clock + FORECAST_TICKS, position, position.add(target.rawLeadAt(FORECAST_TICKS.toDouble())))
    }

    /**
     * What the critter is drawn with. Some are mobs, some a head on an armor stand, and some an item display, which
     * the sighting has no body for; its name tag alone would put the aim above the critter.
     */
    private fun model(sighting: CritterSighting, displays: List<Entity>): Pair<Entity, AABB> {
        val body = sighting.body
        if (body is ArmorStand && !body.getItemBySlot(EquipmentSlot.HEAD).isEmpty) return body to STAND_HEAD
        if (body != null && body !is ArmorStand) return body to bodyOffset(body)
        val label = sighting.label
        val display = displays.minByOrNull { it.distanceToSqr(label) }?.takeIf { it.distanceToSqr(label) <= DISPLAY_RADIUS * DISPLAY_RADIUS }
        if (display != null) return display to DISPLAY_HEAD
        return if (body != null) body to bodyOffset(body) else label to LABEL_ONLY
    }

    private fun bodyOffset(body: Entity): AABB {
        val box = body.boundingBox
        return AABB(-box.xsize / 2, 0.0, -box.zsize / 2, box.xsize / 2, box.ysize, box.zsize / 2)
    }

    /** Floor drops are string displays, never a critter. */
    private fun isHeadDisplay(entity: Entity): Boolean {
        val stack = (entity as? Display.ItemDisplay)?.itemRenderState()?.itemStack() ?: return false
        return !stack.isEmpty && !stack.`is`(Items.STRING)
    }

    /** First block between two points, or null. */
    fun blockHit(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): BlockHitResult? =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
            .takeIf { it.type != HitResult.Type.MISS }

    /** Whether the capsule reaches [target] without a block stopping it first. */
    fun isClear(level: ClientLevel, player: LocalPlayer, eye: Vec3, aim: CapsuleFlight.Aim, target: Target): Boolean {
        val arrival = target.box().move(target.leadAt(aim.ticks)).inflate(ARRIVAL_MARGIN)
        var from = eye
        var ticks = 0.0
        while (ticks < aim.ticks) {
            ticks = minOf(ticks + 1.0, aim.ticks)
            val to = CapsuleFlight.point(eye, aim.direction, ticks)
            // A Hideonfloor is itself a block, so stopping at the critter's own box still counts as reaching it.
            blockHit(level, player, from, to)?.let { return arrival.contains(it.location) }
            from = to
        }
        return true
    }
}
