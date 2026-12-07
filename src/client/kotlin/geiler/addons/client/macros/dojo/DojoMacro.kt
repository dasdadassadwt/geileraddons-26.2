package geiler.addons.client.macros.dojo

import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.dojo.DojoRules
import geiler.addons.client.dojo.DojoRules.Test
import geiler.addons.client.dojo.DojoSession
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.macros.input.CpsClicker
import geiler.addons.client.macros.input.InputSwap
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro
import geiler.addons.client.macros.navigation.EdgeGuard
import geiler.addons.client.macros.navigation.PathfindMacro
import geiler.addons.client.macros.tiki.TikiMacro
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.macros.rotation.RotationConfig
import geiler.addons.client.pricing.SkyblockItemIds
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Random
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import java.util.Locale

/**
 * Plays the running Dojo test with the shared input and rotation core. It reads the test from [DojoSession] (the same tracker
 * the Dojo Helper draws), keeps the arena floor as a [DojoGrid] read once at the start, and stops - keys and mouse let go - on a
 * server teleport or turn, a world change or leaving the Crimson Isle. Auto Sprint does not reach the player while [WalkInput]
 * holds the input, so a walk without sprint really walks; the real input (and with it Auto Sprint) is back once the test ends.
 */
object DojoMacro {
    /** What the module hands in every tick. */
    interface Settings {
        fun plays(test: Test): Boolean
        fun edgeMargin(): Double
        fun cpsLow(): Double
        fun cpsHigh(): Double
        fun clickRandomness(): Double
        fun switchDelayLow(): Int
        fun switchDelayHigh(): Int
        fun aimShrink(): Double
        fun controlAuto(): Boolean
        fun controlLeadMs(): Int
        fun rotation(test: Test): RotationConfig.Settings
    }

    var diagnostics: ((String) -> Unit)? = null
    var onStopped: ((String) -> Unit)? = null
    private lateinit var settings: Settings

    private val look = LookControl { settings.rotation(running) }
    private val inputSwap = InputSwap()
    private val attack = CpsClicker(SimulatedMouse.Button.LEFT, { settings.cpsLow() }, { settings.cpsHigh() }, { settings.clickRandomness() })
    private val bow = CpsClicker(SimulatedMouse.Button.RIGHT, { 1.0 }, { 1.0 }, { 0.0 })
    private val switcher = ItemSwitcher()
    private val random = Random()

    private var running = Test.NONE
    private var grid: DojoGrid? = null
    private var floorY = 0
    private var center = doubleArrayOf(0.0, 0.0)

    // resting view: ahead along the walk, a little below the horizon (DojoView), drifting now and then
    private var viewShare = 0.5f
    private var viewDriftUntil = 0L
    private var yawWander = 0f
    private var yawWanderUntil = 0L
    private var restYaw = Float.NaN

    // the key direction held on the last walk step (DojoKeys)
    private var heldSector = DojoKeys.NONE

    // stamina: holding W toward the hole until landing after a jump
    private var staminaAirYaw = Float.NaN

    // control: where the test started (walked back to after a reset) and the eased aim point
    private var controlHome: Vec3? = null
    private var controlAimPoint: Vec3? = null

    // swiftness: backing up for a run-up before a two-block jump
    private var runningUp = false

    // force: stand/walk and look-at-the-zombie hysteresis so they do not flip every tick, and the push being worked on
    private var forceAtStand = false
    private var forceFacing = false
    private var forceTarget: ForcePlanner.Target? = null

    // tenacity
    private var ring = 0.0
    private var ringDirection = 1
    private var tenacityYaw = Float.NaN

    // force / discipline
    private var targetId = -1
    private var aimHeight = 0.6
    private var aimSideX = 0.0
    private var aimSideZ = 0.0

    // mastery
    private var chargeStartMs = -1L
    private val masteryAim = HashMap<BlockPos, Vec3>()
    private val masteryReleased = HashMap<BlockPos, Long>()

    // stamina: the last direction a wall was seen moving, for holes whose own direction is not known yet
    private var staminaDir: Pair<Int, Int>? = null

    // control
    private var controlJitter = Vec3.ZERO
    private var controlJitterUntil = 0L

    // failsafe
    private var moveBefore: Vec3? = null
    private var yawBefore = 0f
    private var pitchBefore = 0f
    private var lastLogMs = 0L

    fun init(settings: Settings) {
        this.settings = settings
        DojoSession.blockListeners.add { pos, state -> onBlockChanged(pos, state) }
        DojoSession.logs.add { line -> if (line == "WORLD_CHANGE" && running != Test.NONE) stop("world change") }
    }

    fun isRunning(): Boolean = running != Test.NONE

    private fun log(line: String) = diagnostics?.invoke(line)

    /** Once per tick while the module is on. */
    fun tick() {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val test = if (DojoSession.live()) DojoSession.test else Test.NONE
        if (running != Test.NONE && test != running) {
            stop(if (test == Test.NONE) "test over" else "test changed")
            return
        }
        if (running == Test.NONE) {
            if (test == Test.NONE || !settings.plays(test) || !player.onGround()) return
            begin(test, player)
        }
        if (HypixelModApi.currentIsland() != Island.CRIMSON_ISLE) {
            stop("left the Crimson Isle")
            return
        }
        // The player taking over (a key, a click, any screen such as the inventory) stops it; turning the camera does not.
        if (mc.gui.screen() != null) {
            stop("player input: screen ${mc.gui.screen()!!.javaClass.simpleName}")
            return
        }
        DojoInputWatch.pressed(mc)?.let {
            stop("player input key=$it")
            return
        }
        val walk = inputSwap.attach(player)
        switcher.tick(player)
        when (running) {
            Test.SWIFTNESS -> swiftness(player, walk)
            Test.TENACITY -> tenacity(player, walk)
            Test.FORCE -> force(mc, player, walk)
            Test.DISCIPLINE -> discipline(mc, player, walk)
            Test.MASTERY -> mastery(mc, player, walk)
            Test.CONTROL -> control(player, walk)
            Test.STAMINA -> stamina(player, walk)
            Test.NONE -> {}
        }
    }

    private fun begin(test: Test, player: LocalPlayer) {
        AreaKillerMacro.stop("dojo started")
        PathfindMacro.stop("dojo started")
        TikiMacro.stop("dojo started")
        running = test
        floorY = player.blockPosition().y - 1
        grid = scan(player)
        center = grid!!.center()
        viewShare = random.nextFloat()
        DojoInputWatch.begin(Minecraft.getInstance())
        heldSector = DojoKeys.NONE
        tenacityYaw = Float.NaN
        restYaw = Float.NaN
        staminaAirYaw = Float.NaN
        controlHome = player.position()
        controlAimPoint = null
        runningUp = false
        forceAtStand = false
        forceFacing = false
        forceTarget = null
        staminaDir = null
        masteryReleased.clear()
        ring = TenacityPlanner.ringRadius(grid!!, center[0], center[1], settings.edgeMargin())
        ringDirection = if (random.nextBoolean()) 1 else -1
        targetId = -1
        chargeStartMs = -1L
        masteryAim.clear()
        log("start test=$test floorY=$floorY cells=${grid!!.size()} center=${"%.1f,%.1f".format(Locale.ROOT, center[0], center[1])} ring=${"%.1f".format(Locale.ROOT, ring)}")
    }

    fun stop(reason: String) {
        if (running == Test.NONE) return
        val mc = Minecraft.getInstance()
        running = Test.NONE
        inputSwap.release()
        attack.release(mc)
        bow.release(mc)
        look.release()
        switcher.clear()
        grid = null
        moveBefore = null
        log("stop reason=$reason")
        onStopped?.invoke(reason)
    }

    // ---- arena ----

    /** The floor once: every column within [SCAN_RADIUS] whose block at the floor level is solid and not lava, joined to the one the player stands on. */
    private fun scan(player: LocalPlayer): DojoGrid {
        val level = player.level()
        val g = DojoGrid()
        val p = player.blockPosition()
        for (x in p.x - SCAN_RADIUS..p.x + SCAN_RADIUS) for (z in p.z - SCAN_RADIUS..p.z + SCAN_RADIUS) {
            if (floorAt(level.getBlockState(BlockPos(x, floorY, z)), level, BlockPos(x, floorY, z))) g.add(x, z)
        }
        g.keepPieceAt(p.x, p.z)
        return g
    }

    private fun floorAt(state: BlockState, level: net.minecraft.world.level.Level, pos: BlockPos): Boolean =
        !state.isAir && !state.`is`(Blocks.LAVA) && !state.getCollisionShape(level, pos).isEmpty

    private fun onBlockChanged(pos: BlockPos, state: BlockState) {
        if (running == Test.MASTERY && state.isAir) {
            // Gone soon after a release (about the flight time) reads as a hit; much later, it timed out.
            masteryReleased.remove(pos)?.let { log("mastery gone pos=${pos.x},${pos.y},${pos.z} afterReleaseMs=${System.currentTimeMillis() - it}") }
        }
        val g = grid ?: return
        if (pos.y != floorY) return
        val level = Minecraft.getInstance().level ?: return
        if (floorAt(state, level, pos)) g.add(pos.x, pos.z) else g.remove(pos.x, pos.z)
    }

    // ---- movement helpers ----

    /**
     * The resting view: along [yaw] (the current yaw when NaN), a little below the horizon like a player looking where they go;
     * further down in Swiftness to see the next block. The pitch drifts a little every few seconds.
     */
    private fun lookForward(player: LocalPlayer, yaw: Float = Float.NaN, swiftness: Boolean = false, wander: Boolean = !swiftness) {
        val now = System.currentTimeMillis()
        if (now > viewDriftUntil) {
            viewShare = (viewShare + (random.nextFloat() - 0.5f) * 0.4f).coerceIn(0f, 1f)
            viewDriftUntil = now + 1_500L + random.nextInt(2_500)
        }
        if (now > yawWanderUntil) {
            // A glance a little to one side now and then: the camera is never frozen, standing or walking.
            yawWander = DojoView.yawWander(random)
            yawWanderUntil = now + 600L + random.nextInt(1_200)
        }
        // Standing: wander round the yaw it stopped at, not round the current one (that would spin).
        if (!yaw.isNaN()) restYaw = Float.NaN else if (restYaw.isNaN()) restYaw = player.yRot
        val base = if (yaw.isNaN()) restYaw else yaw
        // Swiftness lines up jumps along the view and a Tenacity run goes where the view points: those do not wander.
        look.lookAlong(if (wander) base + yawWander else base, DojoView.pitch(viewShare, swiftness), false)
    }

    /**
     * Keys toward x, z, by [run]. [final] is the walk's end: only there does it stop early to let the slide carry it in.
     * Returns whether keys were pressed.
     */
    private fun stepToward(
        player: LocalPlayer, walk: WalkInput, x: Double, z: Double, sprint: Boolean, jump: Boolean, final: Boolean = true,
    ): Boolean {
        val dx = x - player.x
        val dz = z - player.z
        val dist = hypot(dx, dz)
        val speed = hypot(player.deltaMovement.x, player.deltaMovement.z)
        if (dist < 0.15 || (final && grid != null && dist < speed * (1.0 + EdgeGuard.SLIDE_TICKS))) {
            heldSector = DojoKeys.NONE
            walk.stand(jump)
            return false
        }
        return run(player, walk, ParkourPlanner.yawTo(dx, dz), sprint, jump)
    }

    /**
     * Keys toward a heading: W with the view near it (the view leads, as a player runs), else the key direction nearest to it, held
     * until it is clearly wrong ([DojoKeys]). Only a direction whose slide stays on the floor is pressed, so at the rim the walk goes
     * along it instead of stopping and starting; with no such direction near the heading the keys let go, or push back onto the
     * floor when the slide alone would leave it. Returns whether keys were pressed.
     */
    private fun run(player: LocalPlayer, walk: WalkInput, yaw: Float, sprint: Boolean, jump: Boolean): Boolean {
        val g = grid
        val push = pushPerTick(player, sprint)
        fun holds(sector: Int): Boolean {
            if (g == null) return true
            val radians = Math.toRadians((player.yRot + sector * 45f).toDouble())
            return staysOn(g, player, -Math.sin(radians) * push, Math.cos(radians) * push)
        }
        val off = Mth.wrapDegrees(yaw - player.yRot).toDouble()
        var sector = DojoKeys.pick(off, heldSector, 90.0) { holds(it) }
        if (sector == DojoKeys.NONE && g != null && !staysOn(g, player, 0.0, 0.0)) {
            sector = DojoKeys.pick(off, DojoKeys.NONE, 180.0) { holds(it) }
        }
        heldSector = sector
        if (sector == DojoKeys.NONE) {
            walk.stand(false)
            logEvery("edge brake at=${"%.2f,%.2f".format(Locale.ROOT, player.x, player.z)} heading=${"%.0f".format(Locale.ROOT, yaw)}")
            return false
        }
        walk.hold(sector, sprint && DojoKeys.forward(sector), jump)
        return true
    }

    /** What one tick of the keys adds to the speed, with the player's own speed attribute (0.1 plain, 0.13 sprinting). */
    private fun pushPerTick(player: LocalPlayer, sprint: Boolean): Double =
        player.speed.toDouble() * if (sprint && !player.isSprinting) 1.3 else 1.0

    /** Whether the slide after a push of (ax, az) this tick stays on the floor. */
    private fun staysOn(g: DojoGrid, player: LocalPlayer, ax: Double, az: Double): Boolean =
        g.slideStays(player.x, player.z, player.deltaMovement.x + ax, player.deltaMovement.z + az)

    private fun logEvery(line: String) {
        val now = System.currentTimeMillis()
        if (now - lastLogMs < 500L) return
        lastLogMs = now
        log(line)
    }

    // ---- Swiftness ----

    private fun swiftness(player: LocalPlayer, walk: WalkInput) {
        val tracked = DojoSession.swiftnessBlock
        val target = tracked ?: woolNearby(player)
        if (target == null) {
            lookForward(player, swiftness = true)
            walk.stand(false)
            logEvery("swift no target")
            return
        }
        if (tracked == null) logEvery("swift target source=scan ${target.x},${target.y},${target.z}")
        // With the feet over the edge of a block the one under them is air: gaps and edges count from the block that holds the body.
        val support = player.mainSupportingBlockPos.orElse(player.blockPosition())
        val move = ParkourPlanner.plan(player.x, player.z, player.y, player.onGround(), target.x, target.y, target.z, support.x, support.z)
        if (move.stand) {
            runningUp = false
            lookForward(player, swiftness = true)
            walk.stand(false)
            return
        }
        val cx = target.x + 0.5
        val cz = target.z + 0.5
        val speed = hypot(player.deltaMovement.x, player.deltaMovement.z)
        val toward = player.deltaMovement.x * (cx - player.x) + player.deltaMovement.z * (cz - player.z) > 0
        val dist = hypot(cx - player.x, cz - player.z)
        val sameBlock = floor(player.x).toInt() == target.x && floor(player.z).toInt() == target.z
        if (sameBlock && player.onGround() && speed > 0.05) {
            // Landed on the block: when the slide would carry the body off its far side, push back against it (a player taps
            // the back key) instead of only letting go.
            val vx = player.deltaMovement.x / speed
            val vz = player.deltaMovement.z / speed
            val edge = ParkourPlanner.edgeAhead(player.x, player.z, vx, vz)
            if (speed * EdgeGuard.SLIDE_TICKS > edge + LANDING_KEEP) {
                lookForward(player, swiftness = true)
                walk.walk(ParkourPlanner.yawTo(-vx, -vz), false, false, strafe = true, precise = true)
                logEvery("swift brake speed=${"%.2f".format(Locale.ROOT, speed)} edge=${"%.2f".format(Locale.ROOT, edge)}")
                return
            }
        }
        if (sameBlock && toward && dist <= speed * (1.0 + EdgeGuard.SLIDE_TICKS) + 0.05) {
            // On the block already: let the slide carry to the middle instead of past it.
            lookForward(player, swiftness = true)
            walk.stand(false)
            return
        }
        // The view leads, as a player runs. Only a big turn is made standing still first (a 180 into a jump turns round, then
        // goes); smaller ones turn while walking, the keys mixed toward the heading until the view catches up.
        lookForward(player, move.yaw, swiftness = true)
        val off = abs(Mth.wrapDegrees(move.yaw - player.yRot))
        val longJump = !move.faceYaw.isNaN()
        // A run-up ends when the target is no longer a long jump or the body has left the ground.
        if (!longJump || !player.onGround()) runningUp = false
        if (player.onGround() && off > (if (longJump) LONG_JUMP_ALIGN_DEGREES else SWIFT_TURN_FIRST_DEGREES)) {
            walk.stand(false)
            logEvery("swift turning off=${"%.0f".format(Locale.ROOT, off)} target=${target.x},${target.y},${target.z}")
            return
        }
        if (longJump && player.onGround()) {
            // A two-block gap wants a run-up: from near the front edge at a standstill, back to the rear of the block first.
            val ux = (cx - player.x) / dist
            val uz = (cz - player.z) / dist
            val edge = ParkourPlanner.edgeAlong(player.x, player.z, support.x, support.z, ux, uz)
            if (!runningUp && speed < 0.08 && edge < RUN_UP_START && !move.jump) runningUp = true
            if (runningUp && edge >= RUN_UP_END) runningUp = false
            if (runningUp) {
                walk.walk(move.yaw + 180f, false, false, strafe = true, precise = true)
                logEvery("swift run-up edge=${"%.2f".format(Locale.ROOT, edge)}")
                return
            }
        }
        val mixed = off > STRAFE_FROM_DEGREES
        walk.walk(move.yaw, longJump && !mixed, move.jump, strafe = mixed, precise = mixed)
        logEvery("swift target=${target.x},${target.y},${target.z} jump=${move.jump} sprint=$longJump off=${"%.0f".format(Locale.ROOT, off)} " +
            "dist=${"%.2f".format(Locale.ROOT, dist)} pitch=${"%.0f".format(Locale.ROOT, player.xRot)}")
    }

    /** The nearest lime wool block round the feet that the player does not stand on: one placed before the test was tracked. */
    private fun woolNearby(player: LocalPlayer): BlockPos? {
        val level = player.level()
        val feet = player.blockPosition()
        return BlockPos.betweenClosedStream(feet.offset(-WOOL_REACH, -2, -WOOL_REACH), feet.offset(WOOL_REACH, 1, WOOL_REACH))
            .filter { (it.x != feet.x || it.z != feet.z) && level.getBlockState(it).`is`(Blocks.WOOL.lime()) }
            .map { it.immutable() }
            .min(Comparator.comparingDouble { it.distToCenterSqr(player.position()) })
            .orElse(null)
    }

    // ---- Tenacity ----

    /** The fireballs in the air as the planner wants them: their own average speed since they appeared, and when they land. */
    private fun fireballs(): List<TenacityPlanner.Fireball> {
        val level = Minecraft.getInstance().level ?: return emptyList()
        val out = ArrayList<TenacityPlanner.Fireball>()
        for ((fireball, start) in DojoSession.fireballs) {
            if (!fireball.isAlive || fireball.tickCount <= 0) continue
            val v = fireball.position().subtract(start).scale(1.0 / fireball.tickCount)
            if (v.length() < 0.02) continue
            val now = fireball.position().add(DojoSession.fireballOffsets[fireball] ?: Vec3.ZERO)
            val hit = level.clip(ClipContext(now, now.add(v.normalize().scale(100.0)), ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, fireball))
            val land = if (hit.type == HitResult.Type.BLOCK) hit.location.distanceTo(now) / v.length() else TenacityPlanner.NEVER
            out.add(TenacityPlanner.Fireball(now.x, now.y, now.z, v.x, v.y, v.z, land))
        }
        return out
    }

    private fun tenacity(player: LocalPlayer, walk: WalkInput) {
        val g = grid ?: return
        val shrunk = TenacityPlanner.shrink(g, center[0], center[1], ring)
        if (shrunk != ring) {
            ring = shrunk
            log("tenacity ring shrinks to ${"%.1f".format(Locale.ROOT, ring)}")
        }
        val threats = fireballs()
        // What the client shows is behind the server by the ping and the few ticks an entity is drawn late.
        val lead = (DojoSession.pingMs().coerceAtLeast(0L) / 50.0).coerceAtMost(MAX_LEAD_TICKS) + INTERPOLATION_TICKS
        val steer = TenacityPlanner.steer(
            g, center[0], center[1], ring, settings.edgeMargin(), player.x, player.y, player.z, player.deltaMovement.x, player.deltaMovement.z,
            pushPerTick(player, true), threats, lead, tenacityYaw, ringDirection,
        )
        if (steer.direction != ringDirection) log("tenacity turns round direction=${steer.direction} threats=${threats.size}")
        ringDirection = steer.direction
        tenacityYaw = steer.yaw
        // The view leads the run, as a player's does: W and sprint, the mouse bending the way.
        if (steer.yaw.isNaN()) {
            lookForward(player)
            heldSector = DojoKeys.NONE
            walk.stand(false)
        } else {
            lookForward(player, steer.yaw, wander = false)
            run(player, walk, steer.yaw, true, false)
        }
        logEvery("tenacity heading=${"%.0f".format(Locale.ROOT, steer.yaw)} view=${"%.0f".format(Locale.ROOT, player.yRot)} keys=$heldSector threats=${threats.size} " +
            "nearest=${if (threats.isEmpty()) "-" else "%.1f".format(Locale.ROOT, steer.nearest)} cost=${"%.0f".format(Locale.ROOT, steer.cost)} " +
            "ring=${"%.1f".format(Locale.ROOT, ring)} lead=${"%.1f".format(Locale.ROOT, lead)} at=${"%.1f,%.1f".format(Locale.ROOT, player.x, player.z)} hurt=${player.hurtTime}")
    }

    // ---- Force ----

    private fun force(mc: Minecraft, player: LocalPlayer, walk: WalkInput) {
        val g = grid ?: return
        val zombies = ArrayList<ForcePlanner.Zombie>()
        val byId = HashMap<Int, Zombie>()
        DojoSession.forEachTagged(Zombie::class.java) { z, tag ->
            if (!z.isAlive) return@forEachTagged
            zombies.add(ForcePlanner.Zombie(z.id, z.x, z.z, DojoRules.forcePoints(tag)))
            byId[z.id] = z
        }
        // The current target is kept unless another is clearly better: switching back and forth was the stutter.
        val pick = ForcePlanner.choose(g, player.x, player.z, zombies, forceTarget)
        forceTarget = pick
        val zombie = pick?.let { byId[it.id] }
        if (pick == null || zombie == null) {
            attack.tick(mc, false)
            lookForward(player)
            walk.stand(false)
            forceAtStand = false
            forceFacing = false
            logEvery("force idle zombies=${zombies.size} negatives=${zombies.count { it.points < 0 }}")
            return
        }
        val dist = player.distanceTo(zombie)
        val toStand = hypot(pick.standX - player.x, pick.standZ - player.z)
        // Far off it looks where it runs (W and sprint); near the zombie it looks at the zombie.
        if (dist < FACE_FROM) forceFacing = true else if (dist > FACE_UNTIL) forceFacing = false
        if (forceFacing) aimAt(zombie) else lookForward(player, ParkourPlanner.yawTo(pick.standX - player.x, pick.standZ - player.z), wander = false)
        // Arrive within 0.8, leave again only past 1.4: no stop-go every tick around the stand point.
        if (toStand < 0.8) forceAtStand = true else if (toStand > 1.4) forceAtStand = false
        // A sprint once begun goes on to near the spot: letting go of it early is a hitch.
        val sprint = toStand > if (player.isSprinting) 1.5 else SPRINT_FROM
        if (!forceAtStand) stepToward(player, walk, pick.standX, pick.standZ, sprint, false, final = false) else walk.stand(false)
        val points = zombies.firstOrNull { it.id == zombie.id }?.points ?: 0
        val onTarget = crosshairIs(mc, zombie)
        attack.tick(mc, points > 0 && onTarget && dist < REACH)
        logEvery("force target=${zombie.id} points=$points dist=${"%.1f".format(Locale.ROOT, dist)} toStand=${"%.1f".format(Locale.ROOT, toStand)} " +
            "atStand=$forceAtStand facing=$forceFacing keys=$heldSector push=${"%.1f,%.1f".format(Locale.ROOT, pick.pushX, pick.pushZ)} " +
            "void=${"%.1f".format(Locale.ROOT, pick.toVoid)} stand=${"%.1f,%.1f".format(Locale.ROOT, pick.standX, pick.standZ)} crosshair=$onTarget zombies=${zombies.size}")
    }

    // ---- Discipline ----

    private fun swordSlots(player: LocalPlayer): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (slot in 0 until 9) {
            val id = itemId(player, slot) ?: continue
            if (id.endsWith("_SWORD")) out.putIfAbsent(id, slot)
        }
        return out
    }

    /** On the floor or within [NEAR_FLOOR] blocks of it: zombies pooled at the rim are still targets. */
    private fun nearFloor(g: DojoGrid, x: Double, z: Double): Boolean {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        for (dx in -NEAR_FLOOR..NEAR_FLOOR) for (dz in -NEAR_FLOOR..NEAR_FLOOR) if (g.has(bx + dx, bz + dz)) return true
        return false
    }

    private fun itemId(player: LocalPlayer, slot: Int): String? =
        SkyblockItems.readTag(player.inventory.getItem(slot))?.let { SkyblockItemIds.id(it) }

    private fun discipline(mc: Minecraft, player: LocalPlayer, walk: WalkInput) {
        val g = grid ?: return
        val swords = swordSlots(player)
        var best: Zombie? = null
        var bestSword = ""
        var bestDist = Double.MAX_VALUE
        var seen = 0
        var noSword = 0
        var offFloor = 0
        DojoSession.forEachTagged(Zombie::class.java) { z, tag ->
            if (!z.isAlive) return@forEachTagged
            seen++
            val sword = DojoRules.disciplineSword(tag) ?: return@forEachTagged
            if (sword !in swords) {
                noSword++
                return@forEachTagged
            }
            if (!nearFloor(g, z.x, z.z)) {
                offFloor++
                return@forEachTagged
            }
            val d = player.distanceTo(z).toDouble() + if (z.id == targetId) -1.0 else 0.0 // keep the current one
            if (d < bestDist) {
                bestDist = d
                best = z
                bestSword = sword
            }
        }
        val zombie = best
        if (zombie == null) {
            // Nothing this hotbar can hit: stand and look ahead, the way a player waits.
            attack.tick(mc, false)
            lookForward(player)
            walk.stand(false)
            logEvery("discipline idle zombies=$seen wrongSword=$noSword offFloor=$offFloor swords=${swords.keys}")
            return
        }
        switcher.want(player, swords.getValue(bestSword), settings.switchDelayLow(), settings.switchDelayHigh())
        aimAt(zombie)
        val dist = player.distanceTo(zombie)
        val dx = zombie.x - player.x
        val dz = zombie.z - player.z
        val flat = hypot(dx, dz).coerceAtLeast(1e-3)
        // Walk up to a spot short of the zombie; the whole platform counts, only the body has to stay on it. A zombie past the rim
        // is walked toward as far as the floor goes. The edge brake guards every step on the way.
        val sx = zombie.x - dx / flat * APPROACH
        val sz = zombie.z - dz / flat * APPROACH
        val spot = if (g.safe(sx, sz, BODY)) doubleArrayOf(sx, sz) else g.safeAlong(player.x, player.z, sx, sz, BODY)
        val approachSafe = spot != null && hypot(spot[0] - player.x, spot[1] - player.z) > 0.3
        if (dist > APPROACH + 0.4 && approachSafe) stepToward(player, walk, spot[0], spot[1], dist > SPRINT_FROM, false)
        else walk.stand(false)
        val held = itemId(player, player.inventory.selectedSlot)
        val onTarget = crosshairIs(mc, zombie)
        attack.tick(mc, held == bestSword && onTarget && dist < REACH)
        logEvery("discipline target=${zombie.id} sword=$bestSword held=$held dist=${"%.1f".format(Locale.ROOT, dist)} approachSafe=$approachSafe " +
            "crosshair=$onTarget zombies=$seen wrongSword=$noSword offFloor=$offFloor")
    }

    // ---- Mastery ----

    private fun mastery(mc: Minecraft, player: LocalPlayer, walk: WalkInput) {
        walk.stand(false)
        val bowSlot = (0 until 9).firstOrNull { player.inventory.getItem(it).`is`(Items.BOW) }
        if (bowSlot == null) {
            dropCharge(mc)
            logEvery("mastery no bow in the hotbar")
            return
        }
        switcher.want(player, bowSlot, settings.switchDelayLow(), settings.switchDelayHigh())
        if (!switcher.ready(player)) {
            dropCharge(mc)
            return
        }
        val now = System.currentTimeMillis()
        // The server can cancel the draw (no arrows, a slot sync): a stale start would count a partial draw as full.
        if (chargeStartMs >= 0 && !player.isUsingItem && now - chargeStartMs > USE_START_GRACE_MS) {
            log("mastery draw lost heldMs=${now - chargeStartMs}")
            dropCharge(mc)
            return
        }
        if (chargeStartMs < 0) chargeStartMs = now
        bow.hold(mc)
        val order = DojoSession.masteryOrder
        masteryAim.keys.retainAll(order.toSet())
        val eye = player.eyePosition
        val targets = order.mapIndexedNotNull { i, pos ->
            val yaw = ParkourPlanner.yawTo(pos.x + 0.5 - eye.x, pos.z + 0.5 - eye.z)
            DojoSession.masteryEnd[pos]?.let { MasteryScheduler.Target(i, it, yaw) }
        }
        val plan = MasteryScheduler.plan(now, chargeStartMs + FULL_CHARGE_MS, targets, FULL_CHARGE_MS + 50L, player.yRot)
        val shot = plan.firstOrNull()
        if (shot == null) {
            lookForward(player)
            return
        }
        val pos = order[shot.id]
        val point = masteryAim.getOrPut(pos) {
            // A random spot, but well inside the block: an arrow at its rim can graze past.
            val s = maxOf(settings.aimShrink(), MASTERY_MIN_SHRINK)
            DojoAim.pointIn(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble(), pos.x + 1.0, pos.y + 1.0, pos.z + 1.0, s, random)
        }
        val horizontal = hypot(point.x - eye.x, point.z - eye.z)
        val pitch = BowBallistics.pitchFor(horizontal, point.y - eye.y).toFloat()
        restYaw = Float.NaN
        look.lookAlong(ParkourPlanner.yawTo(point.x - eye.x, point.z - eye.z), pitch, false)
        val charged = now - chargeStartMs >= FULL_CHARGE_MS && player.isUsingItem
        if (charged && now >= shot.releaseMs && look.residualDegrees(player) < AIM_TOLERANCE_DEGREES) {
            bow.release(mc)
            log("mastery release pos=${pos.x},${pos.y},${pos.z} points=${shot.points} lateMs=${now - shot.releaseMs} " +
                "residual=${"%.2f".format(Locale.ROOT, look.residualDegrees(player))} dist=${"%.1f".format(Locale.ROOT, Math.sqrt(eye.distanceToSqr(point)))}")
            masteryReleased[pos] = now
            masteryAim.remove(pos)
            chargeStartMs = -1L
        }
    }

    private fun dropCharge(mc: Minecraft) {
        if (chargeStartMs < 0) return
        bow.release(mc)
        chargeStartMs = -1L
    }

    // ---- Control ----

    private fun control(player: LocalPlayer, walk: WalkInput) {
        val skeleton = DojoSession.controlTarget
        val last = DojoSession.controlLastPos
        if (skeleton == null || last == null) {
            walk.stand(false)
            return
        }
        val prev = DojoSession.controlPrevPos ?: last
        val now = System.currentTimeMillis()
        if (now > controlJitterUntil) {
            controlJitter = Vec3((random.nextDouble() - 0.5) * 0.1, (random.nextDouble() - 0.5) * 0.1, (random.nextDouble() - 0.5) * 0.1)
            controlJitterUntil = now + 600L + random.nextInt(600)
        }
        // On auto the helper's interpolated point (which already leads by ping); the slider leads by its own time. A late update
        // (lag) runs on at most 1.5 update spans, and a jump in the point when it arrives is eased in, not flicked to.
        val helper = if (settings.controlAuto()) {
            DojoSession.controlAim(Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false), CONTROL_MAX_PROGRESS)
        } else null
        val sinceUpdate = minOf(now - DojoSession.controlLastUpdate, (CONTROL_MAX_PROGRESS * CONTROL_UPDATE_SECONDS * 1000).toLong())
        val raw = (helper ?: run {
            val lead = DojoAim.leadSeconds(settings.controlAuto(), settings.controlLeadMs(), DojoSession.pingMs()) + sinceUpdate / 1000.0
            DojoAim.predict(prev, last, CONTROL_UPDATE_SECONDS, lead).add(0.0, skeleton.eyeHeight.toDouble(), 0.0)
        }).add(controlJitter)
        val before = controlAimPoint
        val aim = if (before != null && before.distanceTo(raw) > CONTROL_JUMP) DojoAim.smooth(before, raw, 50L, CONTROL_EASE_MS) else raw
        controlAimPoint = aim
        restYaw = Float.NaN
        look.lookAtExact(aim)
        val g = grid ?: return
        // Arrows first: one flying at the body within the next second is side-stepped, across its flight.
        val arrow = player.level().getEntitiesOfClass(AbstractArrow::class.java, player.boundingBox.inflate(ARROW_RADIUS)) {
            it.deltaMovement.lengthSqr() > 0.01 && DojoAim.closestApproach(it.position(), it.deltaMovement, player.position(), 20) < ARROW_DANGER
        }.minByOrNull { it.distanceToSqr(player) }
        if (arrow != null) {
            val v = arrow.deltaMovement
            val len = hypot(v.x, v.z).coerceAtLeast(1e-3)
            val step = listOf(doubleArrayOf(-v.z / len, v.x / len), doubleArrayOf(v.z / len, -v.x / len))
                .map { doubleArrayOf(player.x + it[0] * DODGE_STEP, player.z + it[1] * DODGE_STEP) }
                .filter { g.safe(it[0], it[1], BODY) }
                .maxByOrNull { g.edgeDistance(floor(it[0]).toInt(), floor(it[1]).toInt()) }
            if (step != null) stepToward(player, walk, step[0], step[1], true, false) else walk.stand(false)
            logEvery("control arrow dodge dist=${"%.1f".format(Locale.ROOT, arrow.distanceTo(player))} to=${step?.let { "%.1f,%.1f".format(Locale.ROOT, it[0], it[1]) } ?: "none"}")
            return
        }
        // Dodge: move off any mob's line of approach while keeping the aim, toward the side with the most floor.
        val threat = player.level().getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(DODGE_RADIUS)) {
            it !== player && it !== skeleton && it !is ArmorStand && it.isAlive
        }.minByOrNull { it.distanceToSqr(player) }
        if (threat == null) {
            // Nothing coming: back to where the test started (the skeletons reset round it), else no keys at all.
            val home = controlHome
            if (home != null && hypot(home.x - player.x, home.z - player.z) > CONTROL_HOME_SLACK) {
                stepToward(player, walk, home.x, home.z, false, false)
                logEvery("control home dist=${"%.1f".format(Locale.ROOT, hypot(home.x - player.x, home.z - player.z))}")
            } else walk.stand(false)
            return
        }
        val dx = player.x - threat.x
        val dz = player.z - threat.z
        val len = hypot(dx, dz).coerceAtLeast(1e-3)
        val ax = dx / len
        val az = dz / len
        // Sideways either way, or straight away; the one deepest inside the floor (farthest from every edge) wins.
        val options = listOf(doubleArrayOf(-az, ax), doubleArrayOf(az, -ax), doubleArrayOf(ax, az))
        val step = options.map { doubleArrayOf(player.x + it[0] * DODGE_STEP, player.z + it[1] * DODGE_STEP) }
            .filter { g.safe(it[0], it[1], settings.edgeMargin()) }
            .maxByOrNull { g.edgeDistance(floor(it[0]).toInt(), floor(it[1]).toInt()) }
        val threatDist = player.distanceTo(threat)
        if (step == null) {
            // Nowhere safe to dodge to: step toward the middle of the floor instead.
            stepToward(player, walk, center[0], center[1], false, false)
        } else {
            stepToward(player, walk, step[0], step[1], threatDist < 2.0, false)
        }
        logEvery("control dodge mob=${threat.type.descriptionId} dist=${"%.1f".format(Locale.ROOT, threatDist)} to=${step?.let { "%.1f,%.1f".format(Locale.ROOT, it[0], it[1]) } ?: "middle"} " +
            "helperAim=${helper != null}")
    }

    // ---- Stamina ----

    private fun stamina(player: LocalPlayer, walk: WalkInput) {
        if (!staminaAirYaw.isNaN()) {
            // In the air after a jump: W held toward the hole until the feet are down again.
            if (player.onGround() && player.deltaMovement.y <= 0.0) staminaAirYaw = Float.NaN
            else {
                walk.walk(staminaAirYaw, false, false)
                return
            }
        }
        val holes = DojoSession.staminaHoles.map { box ->
            // DojoRules names a hole's direction by where it came from: POSITIVE_X moved from x+1 to x, so toward -x.
            val known = when (DojoSession.staminaDirections[box]) {
                DojoRules.HoleDirection.POSITIVE_X -> -1 to 0
                DojoRules.HoleDirection.NEGATIVE_X -> 1 to 0
                DojoRules.HoleDirection.POSITIVE_Z -> 0 to -1
                DojoRules.HoleDirection.NEGATIVE_Z -> 0 to 1
                else -> null
            }
            if (known != null) staminaDir = known
            // A hole not seen moving yet (new, or still): its wall goes the way the walls went so far, or else toward the player.
            val (dx, dz) = known ?: staminaDir ?: towardPlayer(player, box.center)
            StaminaPlanner.Hole(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, dx, dz)
        }
        val ticksPerBlock = DojoSession.staminaTicksPerBlock
        val wallPerTick = if (ticksPerBlock > 0.0) 1.0 / ticksPerBlock else DEFAULT_WALL_PER_TICK
        val jumpBoost = player.getEffect(MobEffects.JUMP_BOOST)?.amplifier ?: -1
        // The player's own speed toward the walls (they come from staminaDir's opposite side) and the ping, both shift when the
        // wall reaches the body: the jump is timed by the simulated arc against that.
        val forward = staminaDir?.let { (dx, dz) -> maxOf(0.0, -(player.deltaMovement.x * dx + player.deltaMovement.z * dz)) } ?: 0.0
        val latencyTicks = DojoSession.pingMs().coerceAtLeast(0L) / 50.0
        val plan = StaminaPlanner.plan(player.x, player.z, player.y, holes, wallPerTick, STRAFE_PER_TICK, jumpBoost, forward, latencyTicks)
        // Look at the hole it goes for, like a player lining up; with none, ahead.
        if (plan.lookX.isNaN()) lookForward(player) else {
            restYaw = Float.NaN
            look.lookAtExact(Vec3(plan.lookX, plan.lookY, plan.lookZ))
        }
        if (plan.jump && !plan.lookX.isNaN()) {
            // Jump with W held toward the hole, and keep it held through the air.
            staminaAirYaw = ParkourPlanner.yawTo(plan.lookX - player.x, plan.lookZ - player.z)
            walk.walk(staminaAirYaw, false, true)
            log("stamina jump hole=${"%.1f,%.1f,%.1f".format(Locale.ROOT, plan.lookX, plan.lookY, plan.lookZ)} feet=${"%.2f".format(Locale.ROOT, player.y)} " +
                "jumpBoost=$jumpBoost latencyTicks=${"%.1f".format(Locale.ROOT, latencyTicks)} forward=${"%.2f".format(Locale.ROOT, forward)} wallPerTick=${"%.3f".format(Locale.ROOT, wallPerTick)}")
            return
        }
        val g = grid
        var tx = plan.targetX
        var tz = plan.targetZ
        if (g != null && !g.safe(tx, tz, BODY)) {
            // Off the floor: as far that way as the body fits. With no room left to back away only the sideways part is gone, and
            // from a spot at the very rim back toward the middle: it never just waits for the wall.
            val alongX = staminaDir?.let { it.first != 0 } ?: false
            val spots = listOfNotNull(
                g.safeAlong(player.x, player.z, tx, tz, BODY),
                if (alongX) g.safeAlong(player.x, player.z, player.x, tz, BODY) else g.safeAlong(player.x, player.z, tx, player.z, BODY),
            )
            val spot = spots.firstOrNull { hypot(it[0] - player.x, it[1] - player.z) > 0.2 } ?: if (spots.isEmpty()) center else spots.last()
            tx = spot[0]
            tz = spot[1]
            logEvery("stamina target off the floor, goes to ${"%.1f,%.1f".format(Locale.ROOT, tx, tz)} retreat=${plan.retreat}")
        }
        if (!stepToward(player, walk, tx, tz, false, false)) walk.stand(false)
        logEvery("stamina holes=${holes.size} target=${"%.2f,%.2f".format(Locale.ROOT, tx, tz)} jump=${plan.jump} retreat=${plan.retreat} " +
            "wallPerTick=${"%.3f".format(Locale.ROOT, wallPerTick)} jumpBoost=$jumpBoost dir=$staminaDir latencyTicks=${"%.1f".format(Locale.ROOT, latencyTicks)}")
    }

    /** The unit step from a point toward the player along the axis where they are farthest apart. */
    private fun towardPlayer(player: LocalPlayer, from: Vec3): Pair<Int, Int> {
        val dx = player.x - from.x
        val dz = player.z - from.z
        return if (abs(dx) >= abs(dz)) (if (dx >= 0) 1 else -1) to 0 else 0 to (if (dz >= 0) 1 else -1)
    }

    // ---- aim ----

    private fun aimAt(entity: Entity) {
        restYaw = Float.NaN
        if (entity.id != targetId) {
            targetId = entity.id
            val spread = 1.0 - 2.0 * settings.aimShrink()
            aimHeight = 0.5 + (random.nextDouble() - 0.5) * 0.5 * spread
            aimSideX = (random.nextDouble() - 0.5) * spread
            aimSideZ = (random.nextDouble() - 0.5) * spread
        }
        look.lookAtEntity(entity, aimHeight, aimSideX, aimSideZ, false)
    }

    private fun crosshairIs(mc: Minecraft, entity: Entity): Boolean = (mc.hitResult as? EntityHitResult)?.entity === entity

    // ---- failsafe ----

    /** From the position packet handler, before the packet is applied. */
    @JvmStatic
    fun beforeServerMove() {
        val player = Minecraft.getInstance().player ?: return
        if (running == Test.NONE) return
        moveBefore = player.position()
        yawBefore = player.yRot
        pitchBefore = player.xRot
    }

    /** After it was applied: stop when the server moved or turned the player outside the test's start. */
    @JvmStatic
    fun afterServerMove() {
        val before = moveBefore ?: return
        moveBefore = null
        val player = Minecraft.getInstance().player ?: return
        if (running == Test.NONE) return
        if (!DojoFailsafe.applies(running, DojoSession.test, DojoSession.live())) {
            stop("test over")
            return
        }
        val grace = System.currentTimeMillis() - DojoSession.testStartMs < DojoFailsafe.GRACE_MS
        val reason = DojoFailsafe.trip(before, player.position(), yawBefore, player.yRot, pitchBefore, player.xRot, grace) ?: return
        log("failsafe $reason from=${"%.2f,%.2f,%.2f".format(Locale.ROOT, before.x, before.y, before.z)} to=${"%.2f,%.2f,%.2f".format(Locale.ROOT, player.x, player.y, player.z)} " +
            "yaw=${"%.1f->%.1f".format(Locale.ROOT, yawBefore, player.yRot)} pitch=${"%.1f->%.1f".format(Locale.ROOT, pitchBefore, player.xRot)}")
        stop("failsafe: server $reason")
    }

    private const val SCAN_RADIUS = 32
    private const val BODY = DojoGrid.BODY
    private const val REACH = 3.0
    private const val APPROACH = 2.2
    private const val FULL_CHARGE_MS = 1_000L
    /** Ticks between pressing use and the client reporting the draw; past this a missing draw was cancelled. */
    private const val USE_START_GRACE_MS = 300L
    private const val AIM_TOLERANCE_DEGREES = 0.6
    private const val CONTROL_UPDATE_SECONDS = 0.15
    private const val DODGE_RADIUS = 4.5
    private const val DODGE_STEP = 1.5
    private const val STRAFE_PER_TICK = 0.2

    /** Walls were measured at 6 to 12 ticks a block in the first live run. */
    private const val DEFAULT_WALL_PER_TICK = 0.12

    /** Swiftness: a heading further off the view than this mixes the keys; nearer, W alone and the view turns. */
    private const val STRAFE_FROM_DEGREES = 35.0

    /** Sprint when the walk left is longer than this, in blocks. */
    private const val SPRINT_FROM = 3.0

    /** Swiftness: on the ground, turn standing when the next step is this far off the view. */
    private const val SWIFT_TURN_FIRST_DEGREES = 60.0

    /** Swiftness landing: brake when the slide would carry the feet more than this past the block's edge (body half is 0.3). */
    private const val LANDING_KEEP = 0.15

    /** Swiftness: how far round the feet wool is looked for when none was tracked. */
    private const val WOOL_REACH = 4

    /** Discipline: a zombie this near the floor still counts as on it. */
    private const val NEAR_FLOOR = 2

    /** Tenacity: the most ping (in ticks) the fireballs are run ahead by, and the ticks an entity is drawn late. */
    private const val MAX_LEAD_TICKS = 6.0
    private const val INTERPOLATION_TICKS = 2.0

    /** Force: look at the zombie from this near, and at the way again past the second. */
    private const val FACE_FROM = 5.0
    private const val FACE_UNTIL = 7.0

    /** Control: arrows looked at within this many blocks; one passing nearer than [ARROW_DANGER] in the next second is dodged. */
    private const val ARROW_RADIUS = 24.0
    private const val ARROW_DANGER = 1.0

    /** Control: the macro's aim runs on at most this many update spans past a late update; a jump bigger than this many blocks eases in. */
    private const val CONTROL_MAX_PROGRESS = 1.5
    private const val CONTROL_JUMP = 0.5
    private const val CONTROL_EASE_MS = 120.0
    private const val CONTROL_HOME_SLACK = 0.7
    private const val LONG_JUMP_ALIGN_DEGREES = 6.0

    /** Swiftness run-up: start backing up nearer than this to the front edge, stop at this far. */
    private const val RUN_UP_START = 0.6
    private const val RUN_UP_END = 0.85

    /** Mastery aims at least this far inside the block on every side. */
    private const val MASTERY_MIN_SHRINK = 0.3
}
