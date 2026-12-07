package geiler.addons.client.macros.killer

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintStore
import geiler.addons.client.macros.dojo.DojoMacro
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.AIM_TRACE_TICKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.DEVIATION_LOG_BLOCKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.FAILSAFE_HIT_GRACE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.FAILSAFE_IGNORE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.KILL_CREDIT_DISTANCE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.KILL_CREDIT_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.SHUT_LOG_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.clock
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.describe
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.diagnostics
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.message
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.saveConfig
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.sessionKills
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.start
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.stop
import geiler.addons.client.macros.killer.AreaKillerMacro.State
import geiler.addons.client.macros.navigation.PathfindMacro
import geiler.addons.client.macros.tiki.TikiMacro
import geiler.addons.client.macros.pathing.AreaMemory
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.pathing.WalkGraphs
import geiler.addons.client.macros.pathing.WorldStore
import geiler.addons.client.macros.record.RecordLines
import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.utility.ModPaths
import java.util.Locale
import kotlin.math.max
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity

/** The session with the rate per hour, for when it ends. */
internal fun AreaKillerMacro.sessionSummary(): String {
    val millis = Util.getMillis() - sessionStartMillis
    val rate = if (millis < 60_000L) "" else String.format(Locale.ROOT, " (%.0f/h)", sessionKills * 3_600_000.0 / millis)
    return "session " + clock(millis) + ", " + sessionKills + (if (sessionKills == 1) " kill" else " kills") + rate
}

internal fun AreaKillerMacro.begin() {
    val client = Minecraft.getInstance()
    val player = client.player
    val level = client.level
    if (player == null || level == null) return
    if (config.mobs.isEmpty()) {
        message("Kill list is empty - look at a mob and use /ga addmobkill, or /ga areakiller add <mob>")
        return
    }

    val painted = if (config.paintArea.isEmpty()) null else PaintStore.get(config.paintArea)
    if (config.paintArea.isNotEmpty() && painted == null) {
        message("The painted area '" + config.paintArea + "' does not exist - /ga area list, or /ga area use none")
        return
    }
    val candidate: GateArea
    try {
        candidate = GateArea.create(config.gate.from, config.gate.to, config.margin, config.bounds, painted)
    } catch (exception: IllegalArgumentException) {
        message(exception.message ?: "The gate is not valid")
        return
    }
    if (!candidate.containsPoint(player.position())) {
        message("You are outside the painted area, too close to the gate or outside the bounds - step back first (" + candidate.describe() + ")")
        return
    }

    PathfindMacro.stop("killer started")
    DojoMacro.stop("killer started")
    TikiMacro.stop("killer started")
    reset(client)
    area = candidate
    running = true
    runner.resetHops()
    config.newTrip()
    sessionStartMillis = Util.getMillis()
    walkStats.reset()
    sessionKills = 0
    totalsTickMillis = sessionStartMillis
    totalsSavedMillis = sessionStartMillis
    val store = storeFile(client, level)
    if (config.saveWorld) WorldStore.activate(level, store, gateMiddle(player))
    if (config.learnArea) {
        AreaMemory.activate(level, store.resolveSibling(store.fileName.toString().replace(".bin", ".learn")))
    }
    message("Started - " + candidate.describe())

    // A gate narrower than the tunnel leaves a way round it. Say so rather than start as if all were well.
    val opening = candidate.findOpening(Terrain(level, player, config))
    if (opening != null) {
        message(
            "Warning: there is walkable ground beside the gate at " + opening +
                " - the tunnel may be wider than the gate. Extend the gate to the full width.",
        )
    }
}

/**
 * The file the world around this area is kept in: one per server, dimension and gate, so the ground of one area is
 * never taken for another's.
 */
internal fun AreaKillerMacro.storeFile(client: Minecraft, level: ClientLevel): java.nio.file.Path {
    val current = client.currentServer
    val local = client.singleplayerServer
    val server = if (current != null) {
        current.ip
    } else if (local != null) {
        "local-" + local.worldData.levelName
    } else {
        "unknown"
    }
    val from = config.gate.from
    val to = config.gate.to
    val place = if (from.size == 3 && to.size == 3) {
        from[0].toString() + "_" + from[1] + "_" + from[2] + "_" + to[0] + "_" + to[1] + "_" + to[2]
    } else {
        "area_" + config.paintArea.ifEmpty { "open" }
    }
    val name = server + "_" + level.dimension().identifier() + "_" + place
    val safe = name.lowercase(Locale.ROOT).replace(UNSAFE_WORLD_FILE_CHAR, "_")
    return ModPaths.dir().resolve("macros").resolve("worlds").resolve("$safe.bin")
}

internal fun AreaKillerMacro.gateMiddle(player: LocalPlayer): BlockPos {
    val from = config.gate.from
    val to = config.gate.to
    if (from.size != 3 || to.size != 3) return player.blockPosition()
    return BlockPos((from[0] + to[0]) / 2, (from[1] + to[1]) / 2, (from[2] + to[2]) / 2)
}

internal fun AreaKillerMacro.halt(reason: String) {
    diagnostics("session summary ${walkStats.total().describe()} kills=$sessionKills")
    addRunTime()
    sessionEndMillis = Util.getMillis()
    saveConfig()
    running = false
    reset(Minecraft.getInstance())
    dropWorldCaches()
    message("Stopped - " + reason + " · " + sessionSummary())
}

internal fun AreaKillerMacro.tick(client: Minecraft) {
    if (!running) return

    val player = client.player
    val level = client.level
    if (player == null || level == null) {
        // Left the world: the session ends here, and what it added to the totals is kept.
        addRunTime()
        sessionEndMillis = Util.getMillis()
        saveConfig()
        running = false
        reset(client)
        dropWorldCaches()
        diagnostics("stopped: left the world")
        return
    }
    if (player.isDeadOrDying) {
        halt("you died")
        return
    }
    // The hard limit. Nothing below is trusted to keep the player away from the gate: if the player is anywhere in
    // its zone, everything is let go of at once.
    val region = area!!
    if (region.breached(player.position())) {
        halt("reached the gate zone")
        return
    }

    WorldStore.tick(level)
    AreaMemory.tick(level)
    val input = inputSwap.attach(player)
    input.turnFirst(config.turnFirstDegrees)

    // A real player can neither move nor click with a screen open. Keep the route and carry on after.
    if (client.gui.screen() != null) {
        approachSinceMillis = 0L
        input.releaseAll()
        look.release()
        leftClicker.release(client)
        rightClicker.release(client)
        runner.release(client)
        return
    }
    addRunTime()
    if (Util.getMillis() - totalsSavedMillis > 60_000L) {
        // The totals are kept in the config; written now and then, so a game that is closed while running loses little.
        totalsSavedMillis = Util.getMillis()
        saveConfig()
    }

    target?.let { current ->
        if (!stillWorthKilling(player, level, current)) {
            countKill(player, level, current)
            dropTarget()
            handOver(player, level, current)
        }
    }
    target?.let { current ->
        if (approachStalled(player, current)) {
            message(
                String.format(
                    Locale.ROOT,
                    "Failsafe: not %.1f m closer to %s in %.0f s - switching target",
                    config.failsafeDistance, MobIds.label(current), config.failsafeSeconds,
                ),
            )
            scanner.ignore(current, FAILSAFE_IGNORE_MILLIS)
            dropTarget()
        }
    }
    if (state != State.ENGAGING) {
        leftClicker.release(client)
        rightClicker.release(client)
    }

    items.tick(player)
    // A slice of the work of keeping the map of the ground current, see WalkGraphs. Never in the same tick as a search
    // that is being made from it: both are main-thread work with a budget, and they take turns.
    if (search == null && nextSearch == null) WalkGraphs.maintain(level, player, config, region)
    trackTargetMotion()
    updateTargetHealth(level)
    when (state) {
        State.SEARCHING -> doSearch(player, level, input)
        State.WALKING -> doWalk(client, player, level, input)
        State.ENGAGING -> doEngage(client, player, level, input)
        State.WARPING -> doWarp(client, player, level, input)
    }

    aimTrace(player, input)
    stallTrace(player, input)
    qualityTrace(player, input)
    shutTrace(player, region)

    val note = runner.consumeNote()
    if (note != null) message(note)
}

/**
 * One line every few ticks while running: what the view is on, how far it is from the mob, which way the keys push compared
 * with where the view points, which keys are down, how much of the last second was walked on the forward key alone, and the
 * heights. It is how a view that is off the mob, a crouch that should not be there or a walk that weaves shows in the log.
 */
internal fun AreaKillerMacro.aimTrace(player: LocalPlayer, input: WalkInput) {
    val keys = input.keyPresses
    val strafing = keys.left() || keys.right() || keys.backward()
    moveRing[moveRingAt] = if (!keys.forward() && !strafing) 0 else if (strafing) 2 else 1
    moveRingAt = (moveRingAt + 1) % moveRing.size
    if (++aimTicks % AIM_TRACE_TICKS != 0) return

    var forwardOnly = 0
    var moving = 0
    for (v in moveRing) {
        if (v != 0) moving++
        if (v == 1) forwardOnly++
    }
    val current = target
    val mob = if (current == null) {
        "mob=none"
    } else {
        val centre = current.boundingBox.center
        val wanted = SmoothRotation.lookAt(player.eyePosition, centre)
        val yawError = Mth.wrapDegrees(wanted.yaw - player.yRot).toDouble()
        val pitchError = (wanted.pitch - player.xRot).toDouble()
        "mob='${MobIds.label(current)}' dist=${one(player.distanceTo(current).toDouble())} " +
            "viewOffYaw=${one(yawError)} viewOffPitch=${one(pitchError)} mobY=${one(current.y)} los=${player.hasLineOfSight(current)}"
    }
    val heading = input.heading()
    val walkOff = if (heading.isNaN()) "none" else one(Mth.wrapDegrees(heading - player.yRot).toDouble())
    diagnostics(
        "aim state=${state.name} look=${look.kindName()} $mob walkOffView=$walkOff " +
            "keys='${RecordLines.keys(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), keys.shift(), keys.sprint())}' " +
            "forwardOnly=${if (moving == 0) "n/a" else "${forwardOnly * 100 / moving}%"} y=${one(player.y)} pitch=${one(player.xRot.toDouble())} " +
            "hold=${input.isHolding()} sneak=$sneakApplied ground=${player.onGround()} wall=${player.horizontalCollision} " +
            "speed=${one(Math.hypot(player.deltaMovement.x, player.deltaMovement.z) * 20.0)}",
    )
}

/**
 * Every tick: counts how the walk went (see [WalkStats]), says it in a `walk quality` line every five seconds, and when the player
 * stands still for a second with a target to go for and nothing to wait on says why in an `anomaly standing` line.
 */
internal fun AreaKillerMacro.qualityTrace(player: LocalPlayer, input: WalkInput) {
    val keys = input.keyPresses
    val heading = input.heading()
    val off = if (heading.isNaN()) Double.NaN else Mth.wrapDegrees(heading - player.yRot).toDouble()
    val walking = state == State.WALKING
    walkStats.sample(
        walking, keys.forward() || keys.backward() || keys.left() || keys.right(), keys.left() || keys.right() || keys.backward(),
        input.isHolding(), off,
    )
    val window = walkStats.poll()
    if (window != null && window.walkTicks > 0) diagnostics("walk quality ${window.describe()}")

    // The route and the player disagreeing: said at most once a second, with where on the route the player is and how fast.
    if (state == State.WALKING && runner.path() != null && runner.deviation() > DEVIATION_LOG_BLOCKS &&
        Util.getMillis() - lastDeviationLogMillis > 1000L
    ) {
        lastDeviationLogMillis = Util.getMillis()
        diagnostics(
            "route deviation=${one(runner.deviation())} progress=${one(runner.progress())} remaining=${one(runner.remaining())} " +
                "speed=${one(Math.hypot(player.deltaMovement.x, player.deltaMovement.z) * 20.0)} ground=${player.onGround()} inFlight=${runner.inFlight()}",
        )
    }

    val speed = Math.hypot(player.deltaMovement.x, player.deltaMovement.z) * 20.0
    val current = target
    val standing = current != null && state != State.ENGAGING && player.onGround() && speed < 0.6 && !runner.inFlight() &&
        !runner.controlsView()
    if (standWatch.tick(standing) && current != null) {
        val route = runner.path()
        diagnostics(
            "anomaly standing state=${state.name} look=${look.kindName()} mob='${MobIds.label(current)}' dist=${one(player.distanceTo(current).toDouble())} " +
                "los=${player.hasLineOfSight(current)} heading=${if (heading.isNaN()) "none" else one(heading.toDouble())} viewOff=${one(off.let { if (it.isNaN()) 0.0 else it })} " +
                "hold=${input.isHolding()} keys='${RecordLines.keys(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), keys.shift(), keys.sprint())}' " +
                "route=${if (route == null) "none" else "progress=${one(runner.progress())} remaining=${one(runner.remaining())}"} " +
                "search=${search != null} moving=${movingWhileSearching} resting=$resting cluster=$clusterStanding",
        )
    }
}

/** Says in the log, at most every two seconds, when the player stands in a cell painted as shut: a wall, or forbidden ground. */
internal fun AreaKillerMacro.shutTrace(player: LocalPlayer, region: GateArea) {
    val paint = region.paint() ?: return
    val x = Mth.floor(player.x)
    val y = Mth.floor(player.y + 1.0E-4)
    val z = Mth.floor(player.z)
    if (!paint.shutAt(x, y, z)) return
    val now = Util.getMillis()
    if (now - lastShutLogMillis < SHUT_LOG_MILLIS) return
    lastShutLogMillis = now
    diagnostics("standing in a shut cell state=${state.name} pos=$x,$y,$z type=${paint.typeAt(x, y, z)?.label ?: "wall column"} inFlight=${runner.inFlight()} sinceLandingMs=${runner.sinceLandingMillis()}")
}

/** The blocks 0.7 ahead along the heading at the feet, the knee and the head, with the height of their tops: what a stall is against. */
internal fun AreaKillerMacro.blockAhead(player: LocalPlayer, heading: Float): String {
    if (heading.isNaN()) return "none"
    val radians = Math.toRadians(heading.toDouble())
    val x = player.x - Math.sin(radians) * 0.7
    val z = player.z + Math.cos(radians) * 0.7
    val level = player.level()
    val parts = StringBuilder()
    for ((label, rise) in listOf("feet" to 0.01, "head" to 1.0)) {
        val pos = net.minecraft.core.BlockPos.containing(x, player.y + rise, z)
        val state = level.getBlockState(pos)
        val shape = state.getCollisionShape(level, pos)
        val top = if (shape.isEmpty) "-" else one(shape.max(net.minecraft.core.Direction.Axis.Y))
        parts.append(label).append('[').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.block).path)
            .append(" top=").append(top).append("] ")
    }
    return parts.toString().trim()
}

/**
 * A walk that goes nowhere: the keys were asked to move the player and the speed stays under a block a second. Said in the log
 * with the reason that is visible from here - the keys held back to turn the view first, a wall, the air - when it has lasted a
 * half second and then every second.
 */
internal fun AreaKillerMacro.stallTrace(player: LocalPlayer, input: WalkInput) {
    val asked = state == State.WALKING && !input.heading().isNaN()
    val speed = Math.hypot(player.deltaMovement.x, player.deltaMovement.z) * 20.0
    // Standing still while WALKING with no keys asked for at all: the other kind of pause, and the log says which.
    val idle = state == State.WALKING && input.heading().isNaN() && player.onGround() && !input.isHolding()
    if (pause.tick(idle, speed)) {
        val why = if (runner.inFlight()) "teleport in flight" else if (runner.controlsView()) "turning to a teleport" else "no keys: waiting or braking"
        diagnostics("pause ticks=${pause.ticks()} reason='$why' look=${look.kindName()} y=${one(player.y)} pos=${one(player.x)},${one(player.z)}")
    }
    if (!stall.tick(asked, speed)) return
    val reason = if (input.isHolding()) "turn-first hold" else if (player.horizontalCollision) "wall" else if (!player.onGround()) "air" else "no progress"
    val heading = input.heading()
    diagnostics(
        "stall ticks=${stall.ticks()} reason='$reason' walkOffView=${if (heading.isNaN()) "none" else one(Mth.wrapDegrees(heading - player.yRot).toDouble())} " +
            "look=${look.kindName()} y=${one(player.y)} pos=${one(player.x)},${one(player.z)} ahead=${blockAhead(player, heading)} " +
            "keys='${RecordLines.keys(input.keyPresses.forward(), input.keyPresses.backward(), input.keyPresses.left(), input.keyPresses.right(), input.keyPresses.jump(), input.keyPresses.shift(), input.keyPresses.sprint())}'",
    )
}

/**
 * Counts the target as killed if that is what happened to it: it was hit a moment ago, and it has died - or is gone
 * from the world near the player in a way a chunk going does not explain, which is how a server's own creatures often
 * go.
 */
internal fun AreaKillerMacro.countKill(player: LocalPlayer, level: ClientLevel, entity: Entity) {
    if (entity !== lastHit || Util.getMillis() - lastHitMillis > KILL_CREDIT_MILLIS) return
    val died = entity is LivingEntity && (entity.isDeadOrDying || !entity.isAlive && !entity.isRemoved)
    val removal = entity.removalReason
    val gone = entity.isRemoved &&
        (removal == Entity.RemovalReason.KILLED || removal == Entity.RemovalReason.DISCARDED) &&
        player.distanceTo(entity) <= KILL_CREDIT_DISTANCE
    val health = MobNames.healthFraction(level, entity)
    if (died || gone || health <= 0.0) {
        sessionKills++
        config.totalKills++
        lastHit = null
        scanner.forgetStreak(entity)
        diagnostics("kill counted mob='${MobIds.label(entity)}' died=$died gone=$gone sessionKills=$sessionKills")
    }
}

/** Adds the time since the last call to the total time run. */
internal fun AreaKillerMacro.addRunTime() {
    val now = Util.getMillis()
    if (totalsTickMillis > 0L) config.totalRunMillis += now - totalsTickMillis
    totalsTickMillis = now
}

/**
 * Whether the player has stopped getting closer to the target: not the configured distance closer within the
 * configured time. Whatever the reason - a route that keeps failing, a mob that walks off as fast as it is followed,
 * one that is somewhere the route cannot quite get to - the time is better spent on another one. A target that can be
 * hit, or was hit a moment ago, is being fought, not approached, and the clock starts again.
 */
internal fun AreaKillerMacro.approachStalled(player: LocalPlayer, current: Entity): Boolean {
    if (config.failsafeSeconds <= 0.0) return false
    val now = Util.getMillis()
    val distance = player.distanceTo(current).toDouble()
    val fighting = canHit(player) || lastHit === current && now - lastHitMillis < FAILSAFE_HIT_GRACE_MILLIS
    if (approachSinceMillis == 0L || fighting || distance <= approachFromDistance - config.failsafeDistance) {
        approachSinceMillis = now
        approachFromDistance = distance
        return false
    }
    return now - approachSinceMillis > config.failsafeSeconds * 1000.0
}

internal fun AreaKillerMacro.stillWorthKilling(player: LocalPlayer, level: ClientLevel, entity: Entity): Boolean =
    scanner.isValid(level, entity, config.mobs) && onThisSideOfGate(player, entity)

/** Not in the gate zone and not on the far side of the gate from the player. */
internal fun AreaKillerMacro.onThisSideOfGate(player: LocalPlayer, entity: Entity): Boolean {
    val region = area!!
    return region.containsEntity(entity) && !region.throughGate(player.position(), entity.position())
}

internal fun AreaKillerMacro.want(player: LocalPlayer, slot: Int) {
    items.want(player, slot, config.switchDelayMinMillis, config.switchDelayMaxMillis)
}

/** The weapon, or the teleport item while there is a stretch of route ahead to cross with it. */
internal fun AreaKillerMacro.wantTravelItem(player: LocalPlayer) {
    val teleport = runner.desiredItem(player)
    want(player, if (teleport >= 0) teleport else config.weaponSlot - 1)
}
