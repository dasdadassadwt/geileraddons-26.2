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

    // tenacity: the yaw the view sweeps round the arena when no fireball is in the air
    private var sweepYaw = 0f

    // stamina: holding W toward the hole until landing after a jump
    private var staminaAirYaw = Float.NaN

    // control: where the test started (walked back to after a reset) and the eased aim point
    private var controlHome: Vec3? = null
    private var controlAimPoint: Vec3? = null

    // swiftness: backing up for a run-up before a two-block jump
    private var runningUp = false

    // force: stand/walk hysteresis so it does not flip every tick
    private var forceAtStand = false

    // tenacity
    private var ring = 0.0
    private var ringDirection = 1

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
        running = test
        floorY = player.blockPosition().y - 1
        grid = scan(player)
        center = grid!!.center()
        viewShare = random.nextFloat()
        DojoInputWatch.begin(Minecraft.getInstance())
        sweepYaw = player.yRot
        restYaw = Float.NaN
        staminaAirYaw = Float.NaN
        controlHome = player.position()
        controlAimPoint = null
        runningUp = false
        forceAtStand = false
        staminaDir = null
        masteryReleased.clear()
        ring =TenacityPlanner.ringRadius(grid!!, center[0], center[1], settings.edgeMargin())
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

    /** The floor once: every column within [SCAN_RADIUS] whose block at the floor level is solid and not lava. */
    private fun scan(player: LocalPlayer): DojoGrid {
        val level = player.level()
        val g = DojoGrid()
        val p = player.blockPosition()
        for (x in p.x - SCAN_RADIUS..p.x + SCAN_RADIUS) for (z in p.z - SCAN_RADIUS..p.z + SCAN_RADIUS) {
            if (floorAt(level.getBlockState(BlockPos(x, floorY, z)), level, BlockPos(x, floorY, z))) g.add(x, z)
        }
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
    private fun lookForward(player: LocalPlayer, yaw: Float = Float.NaN, swiftness: Boolean = false) {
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
        // Swiftness lines up jumps along the view, so its view does not wander.
        look.lookAlong(if (swiftness) base else base + yawWander, DojoView.pitch(viewShare, swiftness), false)
    }

    /**
     * Keys toward x, z. With the view near the heading only W is held (the view leads, as a player runs); with it far off (aiming at
     * a mob while walking elsewhere) the keys mix to the heading. The body never slides off the floor: the keys let go when the slide
     * after this tick would leave it. [final] is the walk's end: only there does it stop early to let the slide carry it in.
     * Returns whether keys were pressed.
     */
    private fun stepToward(
        player: LocalPlayer, walk: WalkInput, x: Double, z: Double, sprint: Boolean, jump: Boolean, final: Boolean = true,
    ): Boolean {
        val dx = x - player.x
        val dz = z - player.z
        val dist = hypot(dx, dz)
        val speed = hypot(player.deltaMovement.x, player.deltaMovement.z)
        val g = grid
        if (dist < 0.15 || (final && g != null && dist < speed * (1.0 + EdgeGuard.SLIDE_TICKS))) {
            walk.stand(jump)
            return false
        }
        if (g != null) {
            val reach = EdgeGuard.travel(speed, if (sprint) 0.13 else 0.1)
            val nx = player.x + dx / dist * reach
            val nz = player.z + dz / dist * reach
            if (!g.safe(nx, nz, BODY)) {
                walk.stand(false)
                logEvery("edge brake at=${"%.2f,%.2f".format(Locale.ROOT, nx, nz)}")
                return false
            }
        }
        val yaw = ParkourPlanner.yawTo(dx, dz)
        val mixed = abs(Mth.wrapDegrees(yaw - player.yRot)) > STRAFE_FROM_DEGREES
        walk.walk(yaw, sprint && !mixed, jump, strafe = mixed, precise = mixed)
        return true
    }

    /** Next waypoint on a grid route to cell tx, tz (its middle), or the cell itself when adjacent. */
    private fun waypoint(player: LocalPlayer, tx: Int, tz: Int): Vec3? {
        val g = grid ?: return null
        val route = g.route(floor(player.x).toInt(), floor(player.z).toInt(), tx, tz, 1) ?: return null
        val cell = route.firstOrNull() ?: intArrayOf(tx, tz)
        return Vec3(cell[0] + 0.5, 0.0, cell[1] + 0.5)
    }

    private fun logEvery(line: String) {
        val now = System.currentTimeMillis()
        if (now - lastLogMs < 500L) return
        lastLogMs = now
        log(line)
    }

    // ---- Swiftness ----

    private fun swiftness(player: LocalPlayer, walk: WalkInput) {
        val target = DojoSession.swiftnessBlock
        if (target == null) {
            lookForward(player, swiftness = true)
            walk.stand(false)
            return
        }
        val move = ParkourPlanner.plan(player.x, player.z, player.y, player.onGround(), target.x, target.y, target.z)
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
            val edge = ParkourPlanner.edgeAhead(player.x, player.z, ux, uz)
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

    // ---- Tenacity ----

    private fun impacts(): List<DoubleArray> {
        val level = Minecraft.getInstance().level ?: return emptyList()
        val out = ArrayList<DoubleArray>()
        for ((fireball, start) in DojoSession.fireballs) {
            val offset = DojoSession.fireballOffsets[fireball] ?: Vec3.ZERO
            val from = start.add(offset)
            val delta = fireball.position().add(offset).subtract(from)
            if (delta.length() <= 0.02) continue
            val hit = level.clip(ClipContext(from, from.add(delta.scale(100.0)), ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, fireball))
            if (hit.type != HitResult.Type.BLOCK) continue
            // The whole flight line from where the fireball is now to where it lands: it hits whatever stands on the way.
            val now = fireball.position().add(offset)
            out.add(doubleArrayOf(now.x, now.z, hit.blockPos.x + 0.5, hit.blockPos.z + 0.5))
        }
        return out
    }

    private fun tenacity(player: LocalPlayer, walk: WalkInput) {
        val g = grid ?: return
        if (ring > 0 && TenacityPlanner.ringAlive(g, center[0], center[1], ring) < 0.5) {
            ring = maxOf(0.0, ring - 1.0)
            log("tenacity ring shrinks to ${"%.1f".format(Locale.ROOT, ring)}")
        }
        val hits = impacts()
        tenacityView(player)
        val danger = !TenacityPlanner.clear(player.x, player.z, hits)
        val margin = settings.edgeMargin()
        // A smooth circle: a point a little ahead on the ring, walked straight while the floor and every flight line allow it.
        if (!danger && ring > 0.0) {
            val p = TenacityPlanner.ringPoint(center[0], center[1], ring, player.x, player.z, ringDirection, RING_LEAD)
            val reach = g.safeAlong(player.x, player.z, p[0], p[1], margin)
            if (reach != null && hypot(reach[0] - p[0], reach[1] - p[1]) < 0.1 && TenacityPlanner.clear(p[0], p[1], hits) &&
                TenacityPlanner.pathClear(player.x, player.z, p[0], p[1], hits)) {
                stepToward(player, walk, p[0], p[1], false, false, final = false)
                logEvery("tenacity ring to=${"%.1f,%.1f".format(Locale.ROOT, p[0], p[1])} impacts=${hits.size} ring=${"%.1f".format(Locale.ROOT, ring)} " +
                    "yaw=${"%.0f".format(Locale.ROOT, player.yRot)} pitch=${"%.0f".format(Locale.ROOT, player.xRot)}")
                return
            }
        }
        val cell = TenacityPlanner.choose(g, player.x, player.z, hits, ring, margin, ringDirection)
        if (cell == null) {
            walk.stand(false)
            logEvery("tenacity no safe cell")
            return
        }
        val next = waypoint(player, cell[0], cell[1]) ?: Vec3(cell[0] + 0.5, 0.0, cell[1] + 0.5)
        val final = floor(next.x).toInt() == cell[0] && floor(next.z).toInt() == cell[1]
        // Standing on a flight line: get off it at a run. Otherwise a calm walk to the cell.
        stepToward(player, walk, next.x, next.z, danger, false, final)
        if (danger) logEvery("tenacity escape line cell=${cell[0]},${cell[1]} impacts=${hits.size}")
        else logEvery("tenacity cell=${cell[0]},${cell[1]} impacts=${hits.size} ring=${"%.1f".format(Locale.ROOT, ring)}")
    }

    /**
     * Tenacity's view: at the nearest fireball in the air, the way a player watches what comes at them; with none, a slow sweep
     * round the arena to see the next one leave. The keys mix to the walk heading, so the view never has to lead the walk.
     */
    private fun tenacityView(player: LocalPlayer) {
        val eye = player.eyePosition
        val fireball = DojoSession.fireballs.keys.filter { it.isAlive }.minByOrNull { it.distanceToSqr(player) }
        if (fireball != null) {
            restYaw = Float.NaN
            val at = fireball.position().add(DojoSession.fireballOffsets[fireball] ?: Vec3.ZERO)
            val yaw = ParkourPlanner.yawTo(at.x - eye.x, at.z - eye.z)
            // Level-ish even when it is high up: watching it, not craning at the sky.
            val pitch = Math.toDegrees(-Math.atan2(at.y - eye.y, hypot(at.x - eye.x, at.z - eye.z))).toFloat().coerceIn(-25f, 20f)
            look.lookAlong(yaw, pitch, false)
            sweepYaw = yaw
            return
        }
        sweepYaw += ringDirection * SWEEP_DEGREES_PER_TICK
        lookForward(player, Mth.wrapDegrees(sweepYaw))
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
        val pick = ForcePlanner.choose(g, player.x, player.z, zombies, settings.edgeMargin(), targetId)
        val zombie = pick?.let { byId[it.id] }
        if (pick == null || zombie == null) {
            attack.tick(mc, false)
            lookForward(player)
            walk.stand(false)
            forceAtStand = false
            logEvery("force idle zombies=${zombies.size} negatives=${zombies.count { it.points < 0 }}")
            return
        }
        aimAt(zombie)
        val toStand = hypot(pick.standX - player.x, pick.standZ - player.z)
        // Arrive within 0.8, leave again only past 1.4: no stop-go every tick around the stand point.
        if (toStand < 0.8) forceAtStand = true else if (toStand > 1.4) forceAtStand = false
        if (!forceAtStand) stepToward(player, walk, pick.standX, pick.standZ, toStand > SPRINT_FROM, false) else walk.stand(false)
        val points = zombies.firstOrNull { it.id == zombie.id }?.points ?: 0
        val onTarget = crosshairIs(mc, zombie)
        val dist = player.distanceTo(zombie)
        attack.tick(mc, points > 0 && onTarget && dist < REACH)
        logEvery("force target=${zombie.id} points=$points dist=${"%.1f".format(Locale.ROOT, dist)} toStand=${"%.1f".format(Locale.ROOT, toStand)} " +
            "atStand=$forceAtStand crosshair=$onTarget zombies=${zombies.size}")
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
        if (g != null && !g.safe(tx, tz, settings.edgeMargin())) {
            // A retreat near the rim goes as far as the floor stays safe instead of standing still.
            val clamped = if (plan.retreat) g.safeAlong(player.x, player.z, tx, tz, settings.edgeMargin()) else null
            if (clamped == null) {
                walk.stand(false)
                logEvery("stamina target off the floor ${"%.1f,%.1f".format(Locale.ROOT, tx, tz)} retreat=${plan.retreat}")
                return
            }
            tx = clamped[0]
            tz = clamped[1]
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
        val grace = System.currentTimeMillis() - DojoSession.testStartMs < DojoFailsafe.GRACE_MS
        val reason = DojoFailsafe.trip(before, player.position(), yawBefore, player.yRot, pitchBefore, player.xRot, grace) ?: return
        log("failsafe $reason from=${"%.2f,%.2f,%.2f".format(Locale.ROOT, before.x, before.y, before.z)} to=${"%.2f,%.2f,%.2f".format(Locale.ROOT, player.x, player.y, player.z)} " +
            "yaw=${"%.1f->%.1f".format(Locale.ROOT, yawBefore, player.yRot)} pitch=${"%.1f->%.1f".format(Locale.ROOT, pitchBefore, player.xRot)}")
        stop("failsafe: server $reason")
    }

    private const val SCAN_RADIUS = 32
    private const val BODY = 0.3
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

    /** A heading further off the view than this mixes the keys; nearer, W alone and the view turns. */
    private const val STRAFE_FROM_DEGREES = 35.0

    /** Sprint when the walk left is longer than this, in blocks. */
    private const val SPRINT_FROM = 3.0

    /** Swiftness: on the ground, turn standing when the next step is this far off the view. */
    private const val SWIFT_TURN_FIRST_DEGREES = 60.0

    /** Swiftness landing: brake when the slide would carry the feet more than this past the block's edge (body half is 0.3). */
    private const val LANDING_KEEP = 0.15

    /** Tenacity: how far ahead on the ring the walk aims (radians), and the sweep of the view with no fireball (35 degrees a second). */
    private const val NEAR_FLOOR = 2
    private const val RING_LEAD = 0.6
    private const val SWEEP_DEGREES_PER_TICK = 1.75f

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
