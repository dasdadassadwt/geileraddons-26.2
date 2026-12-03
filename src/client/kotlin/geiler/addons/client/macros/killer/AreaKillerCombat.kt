package geiler.addons.client.macros.killer

import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.CALM_HOLD_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.FINISHER_PATIENCE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.GOAL_PLANNED
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.KEEP_END_DISTANCE
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.KEEP_MAX_DEVIATION
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.KEEP_MIN_REMAINING
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_CANDIDATES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_STAND_OFF
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.ONE_TAP_IGNORE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.SCAN_LOG_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.UNCOSTED_DROP_FROM
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.VERTICAL_SPEED
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.diagnostics
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.sessionKills
import geiler.addons.client.macros.killer.AreaKillerMacro.State
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.LookControl
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes

internal fun AreaKillerMacro.beginEngage() {
    idleSinceMillis = 0L
    runner.clear()
    stuckStrikes = 0
    finisherReadyMillis = 0L
    chase.reset()
    rollApproach()
    target?.let { current ->
        val chance = config.draw(config.sneakChanceMin, config.sneakChance)
        if (sneakRule.roll(current, chance, ThreadLocalRandom.current().nextDouble())) {
            diagnostics("sneak roll mob='${MobIds.label(current)}' chance=${one(chance)} crouch=${sneakRule.now(current)}")
        }
    }
    state = State.ENGAGING
}

/** Draws how close to stand to the target this time: the configured distance, give or take its variation. */
internal fun AreaKillerMacro.rollApproach() {
    val variation = config.draw(config.approachVariationMin, config.approachVariation)
    val drawn = config.approachDistance + (ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0) * variation
    approachNow = max(0.3, min(3.5, drawn))
}

internal fun AreaKillerMacro.doEngage(client: Minecraft, player: LocalPlayer, level: ClientLevel, input: WalkInput) {
    val current = target
    if (current == null) {
        state = State.SEARCHING
        return
    }
    input.stand(player.isInWater)
    applySneak(input, "engage")

    // Close in on the target, aiming at it, up to the distance asked for - also while it can already be hit, so a mob
    // is hit on the way in and then followed, not waited for at the edge of reach. And when it is knocked out of
    // reach, run after it the same way instead of going back through the planner: a mob takes a step every tick, and a
    // route is for a place, not for something that moves.
    precomputeNext(player, level)
    // A crowd within reach is fought from where the player stands: no step toward the target, the view moves between them.
    val crowd = updateCluster(player, level)
    if (clusterStanding) retargetInCrowd(crowd)
    // After the retarget: an old target that stepped out of reach must not skip a tick while a crowd mob is hittable.
    val canHit = canHit(player)
    var chased = DirectChase.Result.BLOCKED
    if (!clusterStanding && (canHit || config.chaseKnockedBack)) {
        val terrain = Terrain(level, player, config, area!!)
        chased = chase.step(
            player, terrain, current, min(approachNow, MAX_STAND_OFF), config.chaseRange,
            config.sprint() && !sneakNow(), config.hybridSprintDistance(), input,
        )
    }

    if (!canHit) {
        leftClicker.release(client)
        rightClicker.release(client)
        if (clusterStanding) {
            aimAtTarget(target ?: current, "crowd")
            return
        }
        if (chased == DirectChase.Result.MOVING) {
            aimAtTarget(current, "chasing")
            return
        }
        // Out of reach for a real reason, or not a straight run. A fresh search is both the new route and the decision
        // about whether this is still the best thing to be chasing.
        state = State.SEARCHING
        return
    }

    aimAtTarget(target ?: current, "fighting")
    if (wantsFinisher()) finishOff(client, player) else fight(client, player)
}

/**
 * Whether the player is crouched for the target it has. That is decided once per mob, when the fight with it begins -
 * with the configured chance - and then holds until the mob is dead: a crouch that stopped in the middle of a kill, or
 * started in it, is not how anyone fights. The next mob is a new draw.
 */
internal fun AreaKillerMacro.sneakNow(): Boolean = sneakRule.now(target)

/**
 * Presses or lets go of the crouch key for the target there is now - in every state, so a crouch drawn for the last mob
 * cannot go on through the walk to the next - and says so when it changes.
 */
internal fun AreaKillerMacro.applySneak(input: WalkInput, reason: String) {
    val want = sneakNow()
    input.sneak(want)
    if (want != sneakApplied) {
        sneakApplied = want
        diagnostics("sneak ${if (want) "on" else "off"} reason=$reason mob='${target?.let { MobIds.label(it) }}'")
    }
}

/** Notes the target's height change once a tick; fast movement up or down makes the aim calm for a moment. */
internal fun AreaKillerMacro.trackTargetMotion() {
    val current = target
    if (current == null) {
        targetYSeen = false
        return
    }
    val y = current.y
    if (targetYSeen && abs(y - lastTargetY) > VERTICAL_SPEED) calmUntilMillis = Util.getMillis() + CALM_HOLD_MILLIS
    lastTargetY = y
    targetYSeen = true
}

/**
 * Puts the view on a spot of the target's hitbox. The spot is one of the ticked zones and changes now and then. While
 * the target is flying up or down - knocked into the air - the crosshair is not chased after it: see
 * [LookControl.lookAtEntity].
 */
internal fun AreaKillerMacro.aimAtTarget(current: Entity, reason: String = "aim") {
    traceLook("target", reason)
    val calm = Util.getMillis() < calmUntilMillis
    val spot = aim.spotFor(current, calm)
    look.lookAtEntity(current, spot.height, spot.sideX, spot.sideZ, calm)
}

/** Hits with the weapon, at the left click rate, while the crosshair is on the target. */
internal fun AreaKillerMacro.fight(client: Minecraft, player: LocalPlayer) {
    rightClicker.release(client)
    finisherReadyMillis = 0L
    if (huntLocked()) {
        // Not to be killed with the weapon, and the Black Hole is off: the mob is left to whoever may finish it.
        leftClicker.release(client)
        return
    }
    want(player, config.weaponSlot - 1)
    if (!items.ready(player)) {
        leftClicker.release(client)
        return
    }
    val clicks = leftClicker.tick(client, crosshairOnTarget(client, player))
    noteHits(clicks)
    if (clicks > 0) assumeOneTap(player)
}

/**
 * Changes to the Black Hole after the configured pause, then uses it on the target without a break: clicked at the
 * right click rate, or with the button held down. Nothing the server says stops it - a cooldown, a capture under way -
 * and the crosshair does not have to be on the mob for it, only the view: it goes on until the mob is gone.
 */
internal fun AreaKillerMacro.finishOff(client: Minecraft, player: LocalPlayer) {
    leftClicker.release(client)
    want(player, config.blackHoleSlot - 1)
    if (!items.ready(player)) {
        finisherReadyMillis = 0L
        rightClicker.release(client)
        return
    }

    val now = Util.getMillis()
    if (finisherReadyMillis == 0L) finisherReadyMillis = now
    if (now - finisherReadyMillis > FINISHER_PATIENCE_MILLIS) {
        // Long past anything a cooldown or a capture takes: the Black Hole is not working on this one at all - the slot
        // is empty, say. Back to the weapon rather than click at it for ever.
        finisherGaveUpOn = target
        finisherReadyMillis = 0L
        rightClicker.release(client)
        diagnostics("finisher gave up")
        return
    }
    crosshairOnTarget(client, player)
    lastHit = target
    lastHitMillis = now
    if (config.holdBlackHole) rightClicker.hold(client) else rightClicker.tick(client, true)
}

/**
 * With "assume one tap" on, a hit that would kill the mob counts as a kill at once and the macro moves on without
 * waiting for the mob to die on screen. The estimate is the player's attack damage against the mob's health and
 * absorption; armor, enchantments and the attack cooldown are not counted. Not used for a server's own creatures, whose
 * health the client is not told truthfully.
 */
internal fun AreaKillerMacro.assumeOneTap(player: LocalPlayer) {
    if (!config.assumeOneTap) return
    val current = target as? LivingEntity ?: return
    val level = player.level() as? ClientLevel ?: return
    if (!MobNames.healthFraction(level, current).isNaN()) return
    val health = current.health + current.absorptionAmount
    val damage = player.getAttributeValue(Attributes.ATTACK_DAMAGE)
    if (damage < health) return
    sessionKills++
    config.totalKills++
    lastHit = null
    diagnostics(
        "one-tap assumed kill mob='${MobIds.label(current)}' health=${one(health.toDouble())} " +
            "damage=${one(damage)} sessionKills=$sessionKills",
    )
    scanner.ignore(current, ONE_TAP_IGNORE_MILLIS)
    dropTarget()
    handOver(player, level, current)
}

internal fun AreaKillerMacro.one(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

/**
 * The found mobs as the planner orders them, kept in [plan]. The nearest-first default hands every mob on to the
 * search, which picks the cheapest route; any other pattern hands on only the first of the tour.
 */
internal fun AreaKillerMacro.byPattern(player: LocalPlayer, scanned: List<Entity>): List<Entity> {
    logScan(player, scanned)
    // Mobs on another level wait while there are any on this one: they respawn, and the walk up and round and back is not a hunt.
    var found = if (scanned.size < 2) scanned else ClusterRules.onLevel(player.y, scanned.map { it.y }).map { scanned[it] }
    if (found.size < 2) {
        plan = found
        return found
    }
    // What the walk to each costs, from the map of the ground: a mob behind a wall is as far as the way round.
    val level = player.level()
    val costBegan = System.nanoTime()
    var costs = if (level is ClientLevel) walkCostsOf(player, level, found) else null
    costMillis = (System.nanoTime() - costBegan) / 1.0E6
    if (costs != null) {
        val straights = DoubleArray(found.size) { player.distanceTo(found[it]).toDouble() }
        val keep = DetourRule.keep(costs, straights)
        logChoice(found, costs, straights, keep)
        if (keep.any { it }) {
            // Mobs that cannot be walked to or are a long detour wait their turn; a few without a cost - far ones - only when there is little else.
            val costed = costs.count { !it.isNaN() && it.isFinite() }
            val kept = ArrayList<Entity>()
            val keptCosts = ArrayList<Double>()
            for (i in found.indices) {
                if (!keep[i]) {
                    if (costs[i].isInfinite()) scanner.ignoreUnreachable(found[i])
                    continue
                }
                if (costs[i].isNaN() && costed >= UNCOSTED_DROP_FROM) continue
                kept.add(found[i])
                keptCosts.add(costs[i])
            }
            found = kept
            costs = keptCosts.toDoubleArray()
        } else {
            costs = null
        }
    }
    if (found.size < 2) {
        plan = found
        return found
    }
    // The stretches of ground the mobs stand on: one is cleared before the next is gone to.
    val segments = SegmentRules.cluster(
        DoubleArray(found.size) { found[it].x }, DoubleArray(found.size) { found[it].y }, DoubleArray(found.size) { found[it].z }, costs,
    )
    val ordered = planFor(player, found, costs, segments)
    // The search gets the few best mobs and picks the one cheapest to reach: the first three of the plan, or for the nearest-first
    // default with no view cone the three that cost least by distance and neighbours.
    val few = if (config.targetPattern == TargetPattern.NEAREST && config.viewCone <= 0.0) {
        TargetPlanner.nearestFirst(
            found.mapIndexed { i, it -> TargetPlanner.Mob(it, it.x, it.z, it.y, costs?.getOrNull(i) ?: Double.NaN, segments[i]) },
            player.x, player.z, player.y, GOAL_PLANNED,
            found.indices.minByOrNull { player.distanceToSqr(found[it]) }?.let { segments[it] } ?: -1,
        ).map { it.item }
    } else {
        ordered.take(GOAL_PLANNED)
    }
    diagnostics("goal planned=${few.size} first='${MobIds.label(few.first())}' pattern=${config.targetPattern.name} cone=${one(config.viewCone)}")
    return few
}

/** What the scan saw, now and then: how many mobs there were in the radius, how many were kept, and how far the kept ones reach. */
internal fun AreaKillerMacro.logScan(player: LocalPlayer, scanned: List<Entity>) {
    val now = Util.getMillis()
    if (now - lastScanLogMillis < SCAN_LOG_MILLIS) return
    lastScanLogMillis = now
    val onLevel = if (scanned.size < 2) scanned.size else ClusterRules.onLevel(player.y, scanned.map { it.y }).size
    val far = scanned.maxOfOrNull { player.distanceTo(it).toDouble() } ?: 0.0
    val near = scanned.minOfOrNull { player.distanceTo(it).toDouble() } ?: 0.0
    diagnostics(
        "scan radius=${config.scanRadius} found=${scanner.lastFound(config.scanBlocks())} kept=${scanned.size} onLevel=$onLevel " +
            "nearest=${one(near)} farthest=${one(far)}",
    )
}

/** Plans the tour over these mobs from the player, and keeps it while it is still about as good. */
internal fun AreaKillerMacro.planFor(player: LocalPlayer, found: List<Entity>, costs: DoubleArray? = null, segments: IntArray? = null): List<Entity> {
    val motion = player.deltaMovement
    val heading = if (motion.x * motion.x + motion.z * motion.z > 0.0025) {
        Math.toDegrees(atan2(-motion.x, motion.z))
    } else {
        player.yRot.toDouble()
    }
    val mobs = found.mapIndexed { i, it -> TargetPlanner.Mob(it, it.x, it.z, it.y, costs?.getOrNull(i) ?: Double.NaN, segments?.getOrNull(i) ?: -1) }
    val made = TargetPlanner.plan(
        config.targetPattern, mobs, player.x, player.z, heading, ThreadLocalRandom.current(), plan.takeIf { it.isNotEmpty() },
        config.viewCone, player.y,
    )
    plan = made.order.map { it.item }
    diagnostics(
        "plan order=[${plan.take(TargetPlanner.DEPTH).joinToString(",") { MobIds.label(it) }}] cost=${one(made.cost)} " +
            "turn=${one(made.turnDegrees)} ${if (made.kept) "kept" else "replanned"} pattern=${config.targetPattern.name} " +
            "candidates=${found.size} inView=${inView(player, plan)} behind=${plan.size - inView(player, plan)} segments=${segments?.let { (it.maxOrNull() ?: -1) + 1 } ?: 0}",
    )
    return plan
}

/** How many of these mobs are inside the view cone from where the player looks. */
internal fun AreaKillerMacro.inView(player: LocalPlayer, mobs: List<Entity>): Int =
    mobs.count { LookFocus.offDegrees(player.yRot.toDouble(), player.x, player.z, it.x, it.z) <= LookFocus.ENTER_DEGREES }

/** The mob that follows [current] in a tour that starts at it: what the next route is planned toward. */
internal fun AreaKillerMacro.nextAfter(player: LocalPlayer, current: Entity, found: List<Entity>): Entity? {
    if (found.size < 2) return found.firstOrNull()
    val heading = Math.toDegrees(atan2(-(current.x - player.x), current.z - player.z))
    val mobs = found.map { TargetPlanner.Mob(it, it.x, it.z, it.y) }
    return TargetPlanner.plan(config.targetPattern, mobs, current.x, current.z, heading, ThreadLocalRandom.current(), null, config.viewCone, current.y)
        .order.firstOrNull()?.item
}

/**
 * A kill ends the target and the next one starts in the same tick: the route that was worked out during the fight if it
 * is still good, otherwise the first mob of a fresh plan, which the walk toward starts at once (see [keepMoving]).
 */
internal fun AreaKillerMacro.handOver(player: LocalPlayer, level: ClientLevel, from: Entity?) {
    // A crowd round the player is finished before anyone is walked to: the next mob is the nearest in reach.
    nearAtMillis = 0L
    refreshNear(player, level)
    val adjacent = nearMobs.firstOrNull { it !== from && !it.isRemoved && it.isAlive && inReachOf(player, it, 0.0) }
    if (adjacent != null) {
        adopt(adjacent)
        plannedTargetPosition = adjacent.position()
        // Already in reach: fight it now instead of searching a route to it.
        beginEngage()
        diagnostics("handover next='${MobIds.label(adjacent)}' crowd=true")
        return
    }
    if (prepared != null && usePrepared(player, level)) {
        diagnostics("handover next='${target?.let { MobIds.label(it) }}' prepared=true")
        return
    }
    val found = scanner.candidates(player, level, config.mobs, config.scanBlocks(), MAX_CANDIDATES) { entity ->
        entity !== from && onThisSideOfGate(player, entity)
    }
    if (found.isEmpty()) return
    // The same level and detour filters as a fresh search, so a balcony or walled-in mob is not adopted over near ones.
    val next = byPattern(player, found).firstOrNull() ?: return
    adopt(next)
    plannedTargetPosition = next.position()
    diagnostics("handover next='${MobIds.label(next)}' prepared=false")
}

/** The old route is kept when a fresh search ends in the same place: the target has not moved, so nothing is gained by turning. */
internal fun AreaKillerMacro.keepCurrentRoute(fresh: Path): Boolean {
    val old = runner.path() ?: return false
    if (runner.remaining() < KEEP_MIN_REMAINING) return false
    // A route the player is off is not kept: the fresh one starts from where they are.
    if (runner.deviation() > KEEP_MAX_DEVIATION) return false
    val apart = old.endPoint().distanceTo(fresh.endPoint())
    val keep = apart < KEEP_END_DISTANCE
    diagnostics(
        "route ${if (keep) "kept" else "replaced"} endApart=${one(apart)} remaining=${one(runner.remaining())} " +
            "oldLength=${one(old.length())} newLength=${one(fresh.length())}",
    )
    return keep
}

/** How many ticks to wait before planning again: a far target moves less in the player's way than a near one. */
internal fun AreaKillerMacro.repathInterval(player: LocalPlayer, mob: Entity): Int {
    val distance = player.distanceTo(mob)
    // Often: a mob moves, and at the speed a macro runs at a route that is half a second old is several blocks stale.
    val base = max(2, config.repathIntervalTicks / 2)
    return if (distance > 14.0f) base * 3 else if (distance > 7.0f) base * 2 else base
}
