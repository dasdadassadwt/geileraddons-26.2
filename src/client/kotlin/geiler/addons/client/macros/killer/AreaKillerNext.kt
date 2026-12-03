package geiler.addons.client.macros.killer

import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.FAR_VIEW_DISTANCE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_CANDIDATES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.NEAR_LOOK_BLOCKS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.NEAR_RADIUS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.NEAR_REFRESH_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.NEXT_VIEW_PULL
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.PLANNER_MIN_APPROACH
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.PREPARED_MAX_AGE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.PREPARED_MAX_PLAYER_MOVE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.REPLAN_TARGET_MOVE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.ROUTE_SAMPLE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.diagnostics
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.start
import geiler.addons.client.macros.killer.AreaKillerMacro.Prepared
import geiler.addons.client.macros.killer.AreaKillerMacro.State
import geiler.addons.client.macros.pathing.AreaMemory
import geiler.addons.client.macros.pathing.EntityGoal
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.pathing.TerrainCache
import geiler.addons.client.macros.pathing.WalkGraph
import geiler.addons.client.macros.pathing.WalkGraphs
import geiler.addons.client.macros.pathing.WorldStore
import kotlin.math.atan2
import kotlin.math.max
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3

/** While the target is fought: picks the next mob and plans the way to it, a little every tick, once per target. */
internal fun AreaKillerMacro.precomputeNext(player: LocalPlayer, level: ClientLevel) {
    if (!config.precomputeNext) return
    if (nextSearch != null) {
        advanceNext()
        return
    }
    if (nextTried || prepared != null || search != null) return
    nextTried = true
    val current = target
    val found = scanner.candidates(player, level, config.mobs, config.scanBlocks(), MAX_CANDIDATES) { entity ->
        entity !== current && onThisSideOfGate(player, entity)
    }
    val pick = (if (current != null) nextAfter(player, current, found) else found.firstOrNull()) ?: return
    val terrain = Terrain(level, player, config, area!!)
    val start = terrain.standUnder(player) ?: return
    val goal = EntityGoal(listOf(pick), max(approachNow, PLANNER_MIN_APPROACH), terrain)
    val reach = WalkGraphs.reach(terrain, start)
    if (reach != null && reach.verdict(terrain, goal) == WalkGraph.Reach.Verdict.UNREACHABLE) {
        diagnostics("next target unreachable mob='${MobIds.label(pick)}'")
        return
    }
    nextGoal = goal
    nextStart = player.position()
    nextEntity = pick
    nextSearch = PathSearch(terrain, start, WalkGraphs.informed(goal, terrain, start), config)
    diagnostics("next search started mob='${MobIds.label(pick)}' distance=${one(player.distanceTo(pick).toDouble())}")
}

internal fun AreaKillerMacro.advanceNext() {
    val working = nextSearch ?: return
    val status = working.step()
    if (status == PathSearch.Status.RUNNING) return
    val goal = nextGoal
    val from = nextStart
    val route = working.path()
    val entity = goal?.matched() ?: nextEntity
    nextSearch = null
    nextGoal = null
    if (status == PathSearch.Status.FOUND && route != null && entity != null && from != null) {
        prepared = Prepared(entity, route, from, Util.getMillis(), entity.position())
        diagnostics("next route ready mob='${MobIds.label(entity)}' length=${one(route.length())}")
    } else {
        nextEntity = null
        diagnostics("next route failed status=$status")
    }
}

internal fun AreaKillerMacro.clearNext() {
    nextSearch = null
    nextGoal = null
    nextStart = null
    nextEntity = null
}

/** Starts on the route that was worked out during the last fight, if it is still good. Returns whether it did. */
internal fun AreaKillerMacro.usePrepared(player: LocalPlayer, level: ClientLevel): Boolean {
    val ready = prepared ?: return false
    prepared = null
    nextEntity = null
    val age = Util.getMillis() - ready.madeAtMillis
    val moved = ready.entity.position().distanceTo(ready.targetAt)
    val away = player.position().distanceTo(ready.from)
    val valid = age < PREPARED_MAX_AGE_MILLIS && away < PREPARED_MAX_PLAYER_MOVE && moved < REPLAN_TARGET_MOVE &&
        stillWorthKilling(player, level, ready.entity)
    diagnostics(
        "prepared route ${if (valid) "used" else "dropped"} mob='${MobIds.label(ready.entity)}' ageMs=$age " +
            "targetMoved=${one(moved)} playerMoved=${one(away)}",
    )
    if (!valid) return false
    adopt(ready.entity)
    plannedTargetPosition = ready.entity.position()
    if (ready.route.length() < 0.5) {
        beginEngage()
        return true
    }
    startWalking(ready.route, player)
    return true
}

/** Remembers that the target was just clicked at with the crosshair on it. */
internal fun AreaKillerMacro.noteHits(clicks: Int) {
    if (clicks > 0 && target != null) {
        lastHit = target
        lastHitMillis = Util.getMillis()
    }
}

/** Whether the target is low enough on health to be finished off, and the Black Hole is not already known to fail on it. */
internal fun AreaKillerMacro.wantsFinisher(): Boolean {
    if (!config.useBlackHole || target == null || target === finisherGaveUpOn) return false
    if (huntLocked()) return true
    return !targetHealth.isNaN() && targetHealth < config.finisherHealthPercent / 100.0
}

/**
 * How much health the target has left, once a tick. A server's own creatures say nothing true about their health to the
 * client - it is full, always - and show it in the name tag over them instead, so that is read first; the health the
 * game knows is for everything that has no such tag.
 */
internal fun AreaKillerMacro.updateTargetHealth(level: ClientLevel) {
    targetHealth = Double.NaN
    val current = target
    if (!config.useBlackHole || current == null) return
    var fraction = MobNames.healthFraction(level, current)
    if (fraction.isNaN() && current is LivingEntity && current.maxHealth > 0.0f) {
        fraction = (current.health / current.maxHealth).toDouble()
    }
    targetHealth = fraction
}

/**
 * Whether the crosshair is on the target right now. The pick is cast afresh and stored where the game looks for it: a
 * click acts on what the game last picked, which was before the view was turned.
 */
internal fun AreaKillerMacro.crosshairOnTarget(client: Minecraft, player: LocalPlayer): Boolean {
    val camera = client.cameraEntity ?: player
    val hit = player.raycastHitResult(1.0f, camera)
    client.hitResult = hit
    return hit is EntityHitResult && hit.entity === target
}

/** View on the target once it is close and visible, otherwise on the route ahead. */
internal fun AreaKillerMacro.steerView(player: LocalPlayer, input: WalkInput) {
    val current = target
    // The target is looked at when it is seen and more or less where the keys are taking the player (see [LookPlan]); a view on a mob
    // that lies far off the way the route goes left the player standing, turning, or strafing sideways to it.
    if (current != null && lookOnMob(player, current, input.heading())) {
        routeHeight.reset()
        aimAtTarget(current, "in view")
        return
    }
    val ahead = runner.cameraPoint()
    if (ahead == null) {
        routeHeight.reset()
        look.release()
        return
    }
    traceLook("route", if (current == null) "no target" else "target not in view")
    // Look along the route at about eye height: a player walking somewhere looks where they are going, not at the
    // ground in front of their feet.
    var point = ahead.add(0.0, player.eyeHeight - 0.25, 0.0)
    // On a long way the view leans a little toward the mob after this one, so it is already facing the next stretch of the
    // tour when this one ends; the walk itself does not depend on where the view points.
    val following = if (current != null && player.distanceToSqr(current) > FAR_VIEW_DISTANCE * FAR_VIEW_DISTANCE) {
        plan.firstOrNull { it !== current && it.isAlive && !it.isRemoved }
    } else {
        null
    }
    if (following != null) {
        val pull = following.position().add(0.0, following.bbHeight * 0.5, 0.0)
        point = point.add(pull.subtract(point).scale(NEXT_VIEW_PULL))
    }
    // How far above or below the eyes the view looks is eased: the route climbs a slab at a time and the eyes go up with each,
    // and a view that follows the height of every point exactly nods at each of them.
    val eye = player.eyePosition
    if (Math.hypot(point.x - player.x, point.z - player.z) < NEAR_LOOK_BLOCKS) {
        // A point right at the player swings the yaw with every bob and drift: the end of a route out of water is one. The
        // view keeps the way it points until the route has a point further ahead.
        look.lookAt(eye.add(player.lookAngle.scale(6.0)))
        return
    }
    look.lookAt(Vec3(point.x, eye.y + routeHeight.filter(point.y - eye.y), point.z))
}

// ------------------------------------------------------------------ crowds and mobs on the way

internal fun AreaKillerMacro.refreshNear(player: LocalPlayer, level: ClientLevel) {
    val now = Util.getMillis()
    if (now - nearAtMillis < NEAR_REFRESH_MILLIS) return
    nearAtMillis = now
    nearMobs = scanner.candidates(player, level, config.mobs, NEAR_RADIUS, MAX_CANDIDATES) { entity -> onThisSideOfGate(player, entity) }
}

/** Whether a mob can be hit from here, by the rules of a click, with its box grown by [margin] blocks. */
internal fun AreaKillerMacro.inReachOf(player: LocalPlayer, mob: Entity, margin: Double): Boolean =
    player.getAttackRangeWith(player.mainHandItem).isInRange(player, mob.boundingBox.inflate(margin), 0.0) && player.hasLineOfSight(mob)

/**
 * Works out whether the player stands to fight a crowd now: two or more mobs close together (see [ClusterRules.CLUSTER_RADIUS]) with
 * one of them in reach. Returns the mobs that can be hit from here, nearest first.
 */
internal fun AreaKillerMacro.updateCluster(player: LocalPlayer, level: ClientLevel): List<Entity> {
    refreshNear(player, level)
    val alive = nearMobs.filter { !it.isRemoved && it.isAlive }.sortedBy { player.distanceToSqr(it) }
    val hittable = alive.map { inReachOf(player, it, 0.0) }
    val off = Util.getMillis() < clusterOffUntilMillis
    val size = if (off) 0 else ClusterRules.crowdSize(alive.map { doubleArrayOf(it.x, it.y, it.z) }, hittable)
    val was = clusterStanding
    clusterStanding = ClusterRules.standing(size, was)
    if (clusterStanding != was) diagnostics("cluster ${if (clusterStanding) "standing" else "walking on"} mobs=$size hittable=${hittable.count { it }} off=$off")
    if (!clusterStanding) clusterIdleTicks = 0
    return alive.filterIndexed { index, _ -> hittable[index] }
}

/** In a crowd the target is a mob that can be hit from here, the one already targeted if it is, else the nearest. */
internal fun AreaKillerMacro.retargetInCrowd(near: List<Entity>) {
    if (near.isEmpty()) return
    val current = target
    if (current != null && near.contains(current)) return
    val pick = near.first()
    adopt(pick)
    plannedTargetPosition = pick.position()
}

/**
 * Stands and fights where the player is while a crowd is within reach: no walking, the view on the nearest, the weapon out. Returns
 * whether this tick was spent on it.
 */
internal fun AreaKillerMacro.clusterHold(player: LocalPlayer, level: ClientLevel, input: WalkInput): Boolean {
    val near = updateCluster(player, level)
    if (!clusterStanding) return false
    retargetInCrowd(near)
    val current = target ?: return false
    runner.clear()
    search = null
    searchGoal = null
    directActive = false
    input.stand(player.isInWater)
    applySneak(input, "crowd")
    if (canHit(player)) {
        clusterIdleTicks = 0
        if (state != State.ENGAGING) beginEngage()
    } else {
        aimAtTarget(current, "crowd")
        // A stand with nothing to hit is not a fight: walk on, and do not stand again for a moment.
        if (ClusterRules.giveUp(++clusterIdleTicks)) {
            clusterStanding = false
            clusterIdleTicks = 0
            clusterOffUntilMillis = Util.getMillis() + ClusterRules.COOLDOWN_MILLIS
            diagnostics("cluster gave up: nothing to hit for ${ClusterRules.IDLE_TICKS} ticks")
            return false
        }
    }
    return true
}

/** Whether a mob other than the target is near the stretch of this route between these two distances along it. */
internal fun AreaKillerMacro.mobsOnWay(route: Path, from: Double, to: Double): Boolean {
    if (nearMobs.isEmpty()) return false
    val points = ArrayList<DoubleArray>()
    var along = from
    while (along <= to) {
        val point = route.pointAt(along)
        points.add(doubleArrayOf(point.x, point.y, point.z))
        along += ROUTE_SAMPLE
    }
    val mobs = nearMobs.filter { it !== target && !it.isRemoved && it.isAlive }.map { doubleArrayOf(it.x, it.y, it.z) }
    return ClusterRules.mobsOnStretch(points, mobs)
}

/** Whether the target can be hit from where the player stands, by the rules the click will use. */
internal fun AreaKillerMacro.canHit(player: LocalPlayer): Boolean {
    val current = target ?: return false
    return player.getAttackRangeWith(player.mainHandItem).isInRange(player, current.boundingBox, 0.0) &&
        player.hasLineOfSight(current)
}

internal fun AreaKillerMacro.adopt(next: Entity?) {
    if (target === next) return
    target = next
    if (next != null) resting = false
    nextTried = false
    approachSinceMillis = 0L
    stuckStrikes = 0
    finisherReadyMillis = 0L
    aim.reset()
    chase.reset()
    focus.reset()
    targetYSeen = false
    calmUntilMillis = 0L
    if (next != null) {
        rollApproach()
        Minecraft.getInstance().player?.let { idleHeading = Math.toDegrees(atan2(-(next.x - it.x), next.z - it.z)) }
        diagnostics("target mob='${MobIds.label(next)}'")
    }
    if (finisherGaveUpOn !== next) finisherGaveUpOn = null
}

internal fun AreaKillerMacro.dropTarget() {
    adopt(null)
    plannedTargetPosition = null
    search = null
    searchGoal = null
    directActive = false
    runner.clear()
    look.release()
    state = State.SEARCHING
}

/** The walk map (up to 250k nodes) and the terrain cache both hold the level: dropped once the session ends. */
internal fun AreaKillerMacro.dropWorldCaches() {
    WalkGraphs.clear()
    TerrainCache.clear()
}

/** Back to a clean slate with the keyboard and the mouse handed back to the player. */
internal fun AreaKillerMacro.reset(client: Minecraft) {
    WorldStore.deactivate()
    AreaMemory.deactivate()
    leftClicker.release(client)
    rightClicker.release(client)
    runner.release(client)
    inputSwap.release()
    look.release()
    runner.clear()
    scanner.clear()
    items.clear()
    search = null
    searchGoal = null
    restSearch = null
    resting = false
    idleSinceMillis = 0L
    restWanderAtMillis = 0L
    restBlockedUntilMillis = 0L
    backOffTicks = 0
    routeHeight.reset()
    clearNext()
    prepared = null
    target = null
    plannedTargetPosition = null
    stuckStrikes = 0
    failedSearches = 0
    rescanAtMillis = 0L
    finisherGaveUpOn = null
    finisherReadyMillis = 0L
    sneakRule.clear()
    sneakApplied = false
    focus.reset()
    lastLook = ""
    searchMover = null
    directActive = false
    idleHeading = Double.NaN
    plan = emptyList()
    movingWhileSearching = false
    targetYSeen = false
    calmUntilMillis = 0L
    directWarpTarget = null
    directWarps = 0
    directHops = 0
    huntTarget = null
    huntUntilMillis = 0L
    lastHit = null
    lastHitMillis = 0L
    approachSinceMillis = 0L
    clusterStanding = false
    clusterIdleTicks = 0
    clusterOffUntilMillis = 0L
    nearMobs = emptyList()
    nearAtMillis = 0L
    onMobNow = false
    idleMob = null
    idleLookPoint = null
    idleLookUntilMillis = 0L
    offPathCount = 0
    aim.reset()
    chase.reset()
    state = State.SEARCHING
}
