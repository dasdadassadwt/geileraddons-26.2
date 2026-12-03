package geiler.addons.client.macros.killer

import geiler.addons.client.macros.area.Paint
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.BACK_OFF_TICKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.HUNT_LOCK_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_LOOK_MAX_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_LOOK_MIN_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_LOOK_RANGE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_NOTICE_MAX_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_NOTICE_MIN_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.IDLE_POLL_TICKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_CANDIDATES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_STAND_OFF
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_STUCK_STRIKES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.PLANNER_MIN_APPROACH
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.REPLAN_TARGET_MOVE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.REST_POLL_TICKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.REST_RETRY_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.REST_WHY_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.SCAN_LOG_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.diagnostics
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.start
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.stop
import geiler.addons.client.macros.killer.AreaKillerMacro.State
import geiler.addons.client.macros.navigation.RouteRunner
import geiler.addons.client.macros.navigation.StuckEscape
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.PositionGoal
import geiler.addons.client.macros.pathing.Terrain
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.max
import kotlin.math.min
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3

/**
 * With nothing to walk to or fight, the view does what somebody waiting does: it rests on a mob on the list that can be
 * seen - one that is left alone for now, say - or else looks into the open, now one way, now another, a little either
 * side of where it was. Left where it happened to be, it stared at the wall for as long as there was nothing to do.
 */
/**
 * What the view is on while there is no route to follow. The mob that is walked toward is looked at - a player runs where
 * they look - and so are the target and the first of the plan when they are seen and inside the view cone. Otherwise the
 * view rests, level (see [idleLook]); it is never put on a point of its own while a mob there is to go for is in sight.
 */
internal fun AreaKillerMacro.watchOrIdle(player: LocalPlayer, level: ClientLevel) {
    val mover = if (movingWhileSearching) searchMover else null
    if (mover != null && mover.isAlive && !mover.isRemoved) {
        aimAtTarget(mover, "walking toward it")
        return
    }
    val watched = target ?: plan.firstOrNull { it.isAlive && !it.isRemoved }
    if (watched != null && onFocus(player, watched)) {
        aimAtTarget(watched, "in view")
        return
    }
    idleLook(player, level)
}

/** Whether the camera is on the mob while a route is walked, by [LookPlan]; the heading is the way the keys push, NaN when they do not. */
internal fun AreaKillerMacro.lookOnMob(player: LocalPlayer, mob: Entity, heading: Float): Boolean {
    val reference = if (heading.isNaN()) player.yRot.toDouble() else heading.toDouble()
    val off = LookFocus.offDegrees(reference, player.x, player.z, mob.x, mob.z)
    val now = Util.getMillis()
    val want = LookPlan.onMob(off, player.hasLineOfSight(mob), onMobNow, now - onMobSinceMillis, false)
    if (want != onMobNow) {
        onMobNow = want
        onMobSinceMillis = now
    }
    return want
}

/** Whether this mob is the focus of the view: seen, and inside the view cone (with hysteresis, see [LookFocus]). */
internal fun AreaKillerMacro.onFocus(player: LocalPlayer, mob: Entity): Boolean {
    val off = LookFocus.offDegrees(player.yRot.toDouble(), player.x, player.z, mob.x, mob.z)
    return focus.update(off, player.hasLineOfSight(mob))
}

/** Says in the log when the view goes from one kind of thing to another, and why. */
internal fun AreaKillerMacro.traceLook(kind: String, reason: String) {
    if (kind == lastLook) return
    walkStats.lookSwitch()
    diagnostics("look switch from=${lastLook.ifEmpty { "none" }} to=$kind reason='$reason'")
    lastLook = kind
}

internal fun AreaKillerMacro.idleLook(player: LocalPlayer, level: ClientLevel) {
    traceLook("idle", "nothing to hit in view")
    val now = Util.getMillis()
    // A hold on a drifting point ends a moment after a mob of the list comes into view - the time a person takes to notice - and a
    // hold on a mob ends when it is gone, instead of running its time out on the place where it stood.
    if (idleLookPoint != null && now < idleLookUntilMillis && ++idlePollTicks % IDLE_POLL_TICKS == 0) {
        val seen = listedMobInView(player, level)
        if (idleOnMob && (seen == null || seen !== idleMob)) {
            idleLookUntilMillis = 0L
        } else if (!idleOnMob && seen != null) {
            if (idleNoticeAtMillis == 0L) {
                idleNoticeAtMillis = now + IDLE_NOTICE_MIN_MILLIS +
                    (ThreadLocalRandom.current().nextDouble() * (IDLE_NOTICE_MAX_MILLIS - IDLE_NOTICE_MIN_MILLIS)).toLong()
            } else if (now >= idleNoticeAtMillis) {
                idleLookUntilMillis = 0L
                diagnostics("idle look ended: mob='${MobIds.label(seen)}' came into view")
            }
        } else {
            idleNoticeAtMillis = 0L
        }
    }
    if (idleLookPoint == null || now >= idleLookUntilMillis) {
        idleNoticeAtMillis = 0L
        idleLookPoint = idlePoint(player, level)
        idleLookUntilMillis = now + IDLE_LOOK_MIN_MILLIS +
            (ThreadLocalRandom.current().nextDouble() * (IDLE_LOOK_MAX_MILLIS - IDLE_LOOK_MIN_MILLIS)).toLong()
    }
    val point = idleLookPoint
    if (point == null) {
        look.release()
        return
    }
    look.lookAt(if (idleOnMob) idleMob?.takeIf { it.isAlive && !it.isRemoved }?.boundingBox?.center ?: point else point)
}

/** The nearest mob of the list that is seen and no more than a view cone to the side, or null. */
internal fun AreaKillerMacro.listedMobInView(player: LocalPlayer, level: ClientLevel): Entity? {
    var watched: Entity? = null
    var nearest = Double.POSITIVE_INFINITY
    for (entity in level.getEntities(player, player.boundingBox.inflate(config.scanBlocks()))) {
        if (scanner.isValid(level, entity, config.mobs) && player.hasLineOfSight(entity) &&
            LookFocus.offDegrees(player.yRot.toDouble(), player.x, player.z, entity.x, entity.z) <= LookFocus.LEAVE_DEGREES
        ) {
            val distance = player.distanceToSqr(entity)
            if (distance < nearest) {
                nearest = distance
                watched = entity
            }
        }
    }
    return watched
}

/**
 * Where the view rests with nothing to hit. A mob of the kill list that is seen and in front is looked at: it is what the
 * player is looking for. Otherwise the view is level - a little up at most, see [IdleLook] - and drifts a few degrees either
 * side of the way last headed, which is where the next mob most likely comes from. Never at the sky, never at the ground.
 */
internal fun AreaKillerMacro.idlePoint(player: LocalPlayer, level: ClientLevel): Vec3? {
    val eye = player.eyePosition
    val watched = listedMobInView(player, level)
    idleOnMob = watched != null
    idleMob = watched
    if (watched != null) return watched.boundingBox.center
    val random = ThreadLocalRandom.current()
    val base = if (idleHeading.isNaN()) player.yRot.toDouble() else idleHeading
    val look = IdleLook.angles(base, random.nextDouble(), random.nextDouble())
    val direction = Vec3.directionFromRotation((-look[1]).toFloat(), look[0].toFloat())
    return eye.add(direction.scale(IDLE_LOOK_RANGE))
}

/**
 * What the server says about the fight: the mob is being hunted with the Huntaxe ("don't kill it") or the Black Hole has
 * it ("can't move your Black Hole while a monster is being captured"). Either way the weapon stays off it and the Black
 * Hole is used on it at once, whatever its health reads. Nothing the server says stops the Black Hole itself: it is
 * clicked, or held, until the mob is gone.
 */
internal fun AreaKillerMacro.onServerMessage(text: String) {
    val current = target
    if (!running || current == null) return
    val lower = text.lowercase(Locale.ROOT)
    val now = Util.getMillis()
    if (lower.contains("can't move your black hole") || lower.contains("monster is being captured") ||
        lower.contains("currently hunting this monster")
    ) {
        huntTarget = current
        huntUntilMillis = now + HUNT_LOCK_MILLIS
        if (finisherGaveUpOn === current) finisherGaveUpOn = null
        diagnostics("hunt lock mob='${MobIds.label(current)}'")
    }
}

/** Whether the server has said the target is being hunted with the Huntaxe, and is not to be hit with the weapon. */
internal fun AreaKillerMacro.huntLocked(): Boolean = target != null && target === huntTarget && Util.getMillis() < huntUntilMillis

/** Whether the server has said the Black Hole has the target: shown as such, and the Black Hole keeps going. */
internal fun AreaKillerMacro.capturing(): Boolean = huntLocked()

internal fun AreaKillerMacro.startWalking(route: Path, player: LocalPlayer, rest: Boolean = false) {
    runner.follow(route, player.position())
    repathTicks = config.repathIntervalTicks
    resting = rest
    state = State.WALKING
}

/**
 * With nothing in reach for a while and a rest point set, walks there - or, once there, to a spot round it now and then. Returns
 * whether a walk was begun.
 */
internal fun AreaKillerMacro.tickRest(player: LocalPlayer, level: ClientLevel): Boolean {
    val now = Util.getMillis()
    if (idleSinceMillis == 0L) idleSinceMillis = now
    // Rest cells painted into the area are the places to rest, and need no rest point; else the one rest point is.
    val painted = area?.paint()?.takeIf { it.restCount() > 0 }
    val point = config.restPoint
    if (now < restBlockedUntilMillis) return restWhy(now, "blocked for ${(restBlockedUntilMillis - now) / 1000}s after an unreachable spot")
    if (painted == null && (!config.restEnabled || !RestPoint.configured(point))) {
        return restWhy(
            now,
            "no rest place: paintedRestCells=${area?.paint()?.restCount() ?: -1} area='${config.paintArea}' restEnabled=${config.restEnabled} point=${if (RestPoint.configured(point)) "set" else "none"}",
        )
    }
    if (!RestPoint.due(now - idleSinceMillis, config.restDelaySeconds)) return restWhy(now, "not due idleMs=${now - idleSinceMillis} delay=${one(config.restDelaySeconds)}s")
    val random = ThreadLocalRandom.current()
    val spot: BlockPos
    val source: String
    if (painted != null) {
        source = "paint"
        val here = painted.typeAt(Mth.floor(player.x), Mth.floor(player.y), Mth.floor(player.z))
        if (here == Paint.REST && now < restWanderAtMillis) return false
        restWanderAtMillis = now + RestPoint.pauseMillis(random.nextDouble())
        val cell = painted.restCell(random.nextInt(painted.restCount())) ?: return false
        spot = BlockPos(cell[0], cell[1], cell[2])
    } else {
        source = "point"
        val centreX = point[0] + 0.5
        val centreZ = point[2] + 0.5
        if (!RestPoint.inside(player.x, player.z, centreX, centreZ, config.restRadius)) {
            spot = BlockPos(point[0], point[1], point[2])
        } else {
            if (now < restWanderAtMillis) return false
            restWanderAtMillis = now + RestPoint.pauseMillis(random.nextDouble())
            val drawn = RestPoint.spot(centreX, centreZ, config.restRadius, random.nextDouble(), random.nextDouble())
            spot = BlockPos.containing(drawn[0], point[1].toDouble(), drawn[1])
        }
    }
    val terrain = Terrain(level, player, config, area!!)
    val start = terrain.standUnder(player) ?: return false
    restSearch = PathSearch(terrain, start, PositionGoal(spot, terrain), config)
    diagnostics("rest walk to=${spot.x},${spot.y},${spot.z} source=$source idleMs=${now - idleSinceMillis}")
    return true
}

/** Says why the macro is not going to rest, every two seconds at most (the log is bounded), and returns false. */
internal fun AreaKillerMacro.restWhy(now: Long, reason: String): Boolean {
    if (now >= restWhyAtMillis) {
        restWhyAtMillis = now + REST_WHY_MILLIS
        diagnostics("rest check: $reason")
    }
    return false
}

internal fun AreaKillerMacro.advanceRest(player: LocalPlayer) {
    val finished = restSearch ?: return
    val status = finished.step()
    if (status == PathSearch.Status.RUNNING) return
    restSearch = null
    val route = finished.path()
    if (status == PathSearch.Status.FOUND && route != null && route.length() >= 0.5) {
        diagnostics("rest route length=${one(route.length())}")
        startWalking(route, player, true)
    } else {
        diagnostics("rest spot not reachable looked=${finished.expansions()}")
        restBlockedUntilMillis = Util.getMillis() + REST_RETRY_MILLIS
    }
}

/** Whether to stop walking to the rest point: a mob has come into reach. Looked at every half second, not every tick. */
internal fun AreaKillerMacro.restInterrupted(player: LocalPlayer, level: ClientLevel): Boolean {
    if (++restPollTicks % REST_POLL_TICKS != 0) return false
    val seen = scanner.candidates(player, level, config.mobs, config.scanBlocks(), MAX_CANDIDATES) { entity -> onThisSideOfGate(player, entity) }
    if (seen.isEmpty()) return false
    // A mob the ground says cannot be got to does not end the walk to rest, or the walk would be begun and ended every half second.
    val terrain = Terrain(level, player, config, area!!)
    val start = terrain.standUnder(player) ?: return true
    return withoutUnreachable(terrain, start, seen, max(approachNow, PLANNER_MIN_APPROACH)).isNotEmpty()
}

internal fun AreaKillerMacro.doWalk(client: Minecraft, player: LocalPlayer, level: ClientLevel, input: WalkInput) {
    wantTravelItem(player)
    if (target != null && canHit(player)) {
        beginEngage()
        return
    }
    if (clusterHold(player, level, input)) return
    val onWay = nearMobs.firstOrNull { it !== target && !it.isRemoved && it.isAlive && inReachOf(player, it, 0.0) }
    if (onWay != null) {
        // Another mob is within reach on the way to the target: it is killed first, not walked past.
        adopt(onWay)
        plannedTargetPosition = onWay.position()
        diagnostics("target on the way mob='${MobIds.label(onWay)}'")
        beginEngage()
        return
    }
    if (resting && target == null && restInterrupted(player, level)) {
        diagnostics("rest walk ended: a mob is in reach")
        resting = false
        runner.clear()
        rescanAtMillis = 0L
        state = State.SEARCHING
        return
    }
    if (directApproach(player, level, input)) return

    keepRouteFresh(player, level)
    if (state != State.WALKING) {
        // The search that just finished decided something else - engage, or give up.
        return
    }

    applySneak(input, "walk")
    val step = runner.tick(client, player, level, area!!, input, look, items)
    if (!runner.controlsView()) {
        steerView(player, input)
        // A mob that has been engaged keeps the player crouched until it is dead, also while the way back to it is
        // walked again.
        if (sneakNow()) input.sneak(true)
    }
    when (step) {
        RouteRunner.Step.WALKING, RouteRunner.Step.HOPPING -> Unit
        RouteRunner.Step.ARRIVED -> {
            // At the end of the route without being in range: the target has moved on. Plan again.
            if (resting) {
                resting = false
                restWanderAtMillis = Util.getMillis() + RestPoint.pauseMillis(ThreadLocalRandom.current().nextDouble())
                diagnostics("rest walk arrived")
            }
            stuckStrikes = 0
            runner.clear()
            state = State.SEARCHING
        }
        RouteRunner.Step.STUCK, RouteRunner.Step.OFF_PATH, RouteRunner.Step.NO_PATH -> {
            diagnostics("route failed step=$step strikes=${stuckStrikes + 1}")
            routeFailed(player, level, input, step)
        }
    }
}

/**
 * Runs straight at the target while it is in sight and the ground between is a plain walk (see [DirectChase]), with the view on
 * it, and works out where it is again every tick: no route to go stale while a mob walks about, and no walking through it
 * because the route was drawn through where it used to be. Where the ground is not plain the route planner takes over, as it
 * always did. Returns whether this tick was spent on it.
 */
internal fun AreaKillerMacro.directApproach(player: LocalPlayer, level: ClientLevel, input: WalkInput): Boolean {
    val current = target ?: return false
    if (!config.directApproach) return false
    val terrain = Terrain(level, player, config, area!!)
    val result = chase.step(
        player, terrain, current, min(approachNow, MAX_STAND_OFF), config.scanBlocks(),
        config.sprint() && !sneakNow(), config.hybridSprintDistance(), input,
    )
    return when (result) {
        DirectChase.Result.MOVING -> {
            if (!directActive) {
                directActive = true
                runner.clear()
                search = null
                searchGoal = null
                diagnostics("direct approach started mob='${MobIds.label(current)}' dist=${one(player.distanceTo(current).toDouble())}")
            }
            applySneak(input, "direct")
            aimAtTarget(current, "running at it")
            true
        }
        DirectChase.Result.CLOSE -> {
            if (directActive) {
                directActive = false
                diagnostics("direct approach arrived mob='${MobIds.label(current)}'")
                runner.clear()
                // Close enough but not in reach: a fresh look from the planner, not a route that was dropped.
                if (!canHit(player)) state = State.SEARCHING else beginEngage()
                true
            } else {
                false
            }
        }
        DirectChase.Result.BLOCKED -> {
            if (directActive) {
                directActive = false
                runner.clear()
                state = State.SEARCHING
                diagnostics("direct approach ended: not a plain run mob='${MobIds.label(current)}'")
                true
            } else {
                false
            }
        }
    }
}

/** Keeps one search running in the background while walking, so the route follows a moving target. */
internal fun AreaKillerMacro.keepRouteFresh(player: LocalPlayer, level: ClientLevel) {
    if (search != null) {
        advanceSearch(player)
        return
    }
    val current = target
    if (current == null || runner.inFlight()) return

    val planned = plannedTargetPosition
    // A far mob has to move farther than a near one before the route to it is searched for again.
    val limit = ReplanRules.moveLimit(player.distanceTo(current).toDouble())
    val movedBy = planned?.let { current.position().distanceTo(it) } ?: Double.MAX_VALUE
    val moved = movedBy > limit
    if (--repathTicks > 0 && !moved) {
        if (movedBy > REPLAN_TARGET_MOVE && movedBy <= limit) skippedReplans++
        return
    }
    if (skippedReplans > 0 && Util.getMillis() - lastReplanLogMillis > SCAN_LOG_MILLIS) {
        lastReplanLogMillis = Util.getMillis()
        diagnostics("replan skipped count=$skippedReplans limit=${one(limit)} moved=${one(if (movedBy == Double.MAX_VALUE) 0.0 else movedBy)}")
        skippedReplans = 0
    }
    repathTicks = repathInterval(player, current)
    beginSearch(player, level, listOf(current))
}

internal fun AreaKillerMacro.routeFailed(player: LocalPlayer, level: ClientLevel, input: WalkInput, step: RouteRunner.Step) {
    input.stand(player.isInWater)
    runner.clear()
    resting = false
    if (step == RouteRunner.Step.STUCK && stuckStrikes >= 1 && player.horizontalCollision && !player.isInWater) {
        backOffTicks = BACK_OFF_TICKS
        backOffSide = if (ThreadLocalRandom.current().nextBoolean()) 1.0f else -1.0f
        diagnostics("back off from a tight place ticks=$backOffTicks strikes=$stuckStrikes")
    }
    val current = target
    val now = Util.getMillis()
    if (step == RouteRunner.Step.OFF_PATH) {
        if (offPathCount == 0 || now - offPathFirstMillis > StuckEscape.OFF_PATH_WINDOW_MILLIS) {
            offPathCount = 0
            offPathFirstMillis = now
        }
        offPathCount++
    } else {
        offPathCount = 0
    }
    // Off the path is not stuck: the route is worked out again from where the player is, and only a second time within a few seconds
    // counts as something to get past. A teleport for a player who was walking is a click spent for nothing.
    if (step == RouteRunner.Step.OFF_PATH && offPathCount < 2) {
        diagnostics("route off path replan count=$offPathCount")
        state = State.SEARCHING
        return
    }
    // A fence, a small block, a climb that needs an adjustment in the air: a warp or a hop onto the mob gets past what feet do not.
    if (current != null && config.useTeleport && stuckStrikes == 0 && StuckEscape.warpAllowed(step.name, offPathCount, now - offPathFirstMillis)) {
        val straight = player.distanceTo(current).toDouble()
        val cost = walkCostTo(current)
        if (StuckEscape.mobWarpUseful(cost, straight)) {
            val started = warpOnto(player, level, listOf(current))
            diagnostics("stuck escape ${if (started) "started" else "none"} mob='${MobIds.label(current)}' step=${step.name} walkCost=${one(cost)} straight=${one(straight)}")
            if (started) {
                stuckStrikes++
                return
            }
        } else {
            diagnostics("stuck escape skipped mob='${MobIds.label(current)}' step=${step.name} walkCost=${one(cost)} straight=${one(straight)}: walking is not much longer")
        }
    }
    if (current != null && ++stuckStrikes >= MAX_STUCK_STRIKES) {
        // Whatever is in the way is not going to move out of it. Someone else can have a turn.
        scanner.ignoreUnreachable(current)
        dropTarget()
        return
    }
    state = State.SEARCHING
}
