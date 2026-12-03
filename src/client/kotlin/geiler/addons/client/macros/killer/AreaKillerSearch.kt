package geiler.addons.client.macros.killer

import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.BACK_OFF_DEGREES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.EMPTY_SCAN_PAUSE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.FAILED_SEARCH_PAUSE_MILLIS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.HOP_CANDIDATES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.LEDGE_EXTRA
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_CANDIDATES
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_DIRECT_HOPS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_DIRECT_WARPS
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.MAX_STAND_OFF
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.PLANNER_MIN_APPROACH
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.clock
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.diagnostics
import geiler.addons.client.macros.killer.AreaKillerMacro.Companion.start
import geiler.addons.client.macros.killer.AreaKillerMacro.State
import geiler.addons.client.macros.navigation.HopPlanner
import geiler.addons.client.macros.navigation.InstantHops
import geiler.addons.client.macros.navigation.RouteRunner
import geiler.addons.client.macros.pathing.EntityGoal
import geiler.addons.client.macros.pathing.Path
import geiler.addons.client.macros.pathing.PathSearch
import geiler.addons.client.macros.pathing.SearchBudget
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.pathing.WalkGraph
import geiler.addons.client.macros.pathing.WalkGraphs
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity

/**
 * The mob to keep walking toward while no route is ready: the target, or else the first of the plan. A search takes a
 * few ticks and a kill ends the walk, and a player who stops at each of them looks like a macro. Only a plain walk is
 * taken (see [DirectChase]); where it is not one, or nothing is left to go to, the player stands.
 */
internal fun AreaKillerMacro.keepMoving(player: LocalPlayer, level: ClientLevel, input: WalkInput) {
    val mover = target ?: plan.firstOrNull { it.isAlive && !it.isRemoved && !scanner.isIgnored(it) && onThisSideOfGate(player, it) }
    searchMover = mover
    var result = DirectChase.Result.BLOCKED
    if (mover != null) {
        val terrain = Terrain(level, player, config, area!!)
        result = chase.step(
            player, terrain, mover, min(approachNow, MAX_STAND_OFF), config.chaseRange,
            config.sprint() && !sneakNow(), config.hybridSprintDistance(), input,
        )
    }
    if (result == DirectChase.Result.BLOCKED) input.stand(player.isInWater)
    val moving = result == DirectChase.Result.MOVING
    if (moving != movingWhileSearching) {
        movingWhileSearching = moving
        if (moving) diagnostics("moving while searching heading=${one(Mth.wrapDegrees(player.yRot).toDouble())} mob='${MobIds.label(mover!!)}'")
    }
}

internal fun AreaKillerMacro.doSearch(player: LocalPlayer, level: ClientLevel, input: WalkInput) {
    if (backOffTicks > 0) {
        // Out of a tight place: a few steps back and to one side, the way a person gets off a corner, then the route is planned again.
        backOffTicks--
        input.walk(player.yRot + 180.0f + backOffSide * BACK_OFF_DEGREES, false, false)
        return
    }
    if (clusterHold(player, level, input)) return
    keepMoving(player, level, input)
    applySneak(input, "search")
    wantTravelItem(player)

    if (restSearch != null) {
        watchOrIdle(player, level)
        advanceRest(player)
        return
    }
    if (search == null) {
        if (target == null && usePrepared(player, level)) return
        if (Util.getMillis() < rescanAtMillis) {
            watchOrIdle(player, level)
            return
        }
        // A target that is still valid is kept rather than re-chosen: switching to whatever happens to be nearest on
        // every replan is how a macro ends up oscillating between two mobs and killing neither.
        val current = target
        val candidates = if (current != null) {
            listOf(current)
        } else {
            byPattern(
                player,
                scanner.candidates(player, level, config.mobs, config.scanBlocks(), MAX_CANDIDATES) { entity ->
                    onThisSideOfGate(player, entity)
                },
            )
        }
        if (candidates.isEmpty()) {
            if (tickRest(player, level)) return
            watchOrIdle(player, level)
            rescanAtMillis = Util.getMillis() + EMPTY_SCAN_PAUSE_MILLIS
            return
        }
        if (!beginSearch(player, level, candidates)) {
            // Nothing to plan from while the feet are off the ground, or nothing that can be got to - or a warp onto a
            // target the feet cannot get to has just begun. Mobs that cannot be got to are no reason to stand about: they
            // count as nothing in reach, so the rest clock runs and the rest walk can begin.
            if (state == State.SEARCHING) {
                if (target == null && searchGoal == null && tickRest(player, level)) return
                watchOrIdle(player, level)
            }
            return
        }
        idleSinceMillis = 0L
    }
    // While the route is worked out the view is not left where it was: on the target if it can be seen.
    watchOrIdle(player, level)
    advanceSearch(player)
}

internal fun AreaKillerMacro.beginSearch(player: LocalPlayer, level: ClientLevel, candidates: List<Entity>): Boolean {
    val terrain = Terrain(level, player, config, area!!)
    val start = terrain.standUnder(player) ?: return false
    walkStats.replan()

    val approach = max(approachNow, PLANNER_MIN_APPROACH)
    val reachable = withoutUnreachable(terrain, start, candidates, approach)
    if (reachable.isEmpty()) {
        // None of them can be got to on foot, and the map of the ground says so without a search that has to try every
        // place there is before it may. A warp may still get there.
        if (warpOnto(player, level, candidates)) return false
        dropTarget()
        runner.clear()
        rescanAtMillis = Util.getMillis() + FAILED_SEARCH_PAUSE_MILLIS
        return false
    }

    // Every candidate costs work on every stand the search looks at: the nearest few are searched, the rest wait in the plan.
    val pool = if (reachable.size <= ReplanRules.GOAL_POOL) {
        reachable
    } else {
        val distances = DoubleArray(reachable.size) { player.distanceToSqr(reachable[it]) }
        ReplanRules.nearest(distances, ReplanRules.GOAL_POOL).map { reachable[it] }
    }
    val goal = EntityGoal(pool, approach, terrain)
    searchGoal = goal
    val guide = WalkGraphs.informed(goal, terrain, start)
    val walking = runner.path() != null && !runner.inFlight()
    val scale = SearchBudget.scale(walking, if (walking) runner.remaining() else 0.0)
    search = PathSearch(terrain, start, guide, config, scale)
    return true
}

/**
 * The candidates, less those the map of the ground knows cannot be got to from here: they are left alone for a while,
 * as the ones a search failed to find a way to are. Without a map, or where it does not reach, all of them.
 */
internal fun AreaKillerMacro.withoutUnreachable(terrain: Terrain, start: Terrain.Stand, candidates: List<Entity>, approach: Double): List<Entity> {
    val reach = WalkGraphs.reach(terrain, start) ?: return candidates
    val kept = ArrayList<Entity>(candidates.size)
    for (candidate in candidates) {
        val alone = EntityGoal(listOf(candidate), approach, terrain)
        if (reach.verdict(terrain, alone) == WalkGraph.Reach.Verdict.UNREACHABLE) {
            scanner.ignoreUnreachable(candidate)
        } else {
            kept.add(candidate)
        }
    }
    return kept
}

internal fun AreaKillerMacro.advanceSearch(player: LocalPlayer) {
    val finished = search!!
    val status = finished.step()
    if (status == PathSearch.Status.RUNNING) return

    val goal = searchGoal!!
    search = null
    searchGoal = null
    if (runner.inFlight()) {
        // A jump is on its way. The route this search started from is behind the player by now.
        return
    }
    val route = finished.path()
    diagnostics(
        "search status=$status tier=${finished.tier().name} length=${route?.length()?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "none"} " +
            "from=${one(player.x)},${one(player.y)},${one(player.z)} " +
            "to=${goal.entities().firstOrNull()?.let { "${one(it.x)},${one(it.y)},${one(it.z)}" } ?: "none"} " +
            "looked=${finished.expansions()}",
    )

    if (status == PathSearch.Status.FOUND) {
        failedSearches = 0
        adopt(goal.matched())
        plannedTargetPosition = target?.position()
        if (route == null || route.length() < 0.5) {
            beginEngage()
            return
        }
        if (state == State.WALKING && keepCurrentRoute(route)) return
        startWalking(route, player)
        return
    }

    // Nothing reachable. A partial route is still worth walking once - getting round the corner is often all that was
    // missing - but a second failure means it really cannot be got to.
    // Not, though, a partial route that only ends at the edge of the water the player is in: swimming to the wall of a
    // pool is no step toward getting out of it. That is what a warp is for, at once.
    // Nor one under a ledge no jump can reach: it only ends with the player hopping at the face of it. A teleport up goes first.
    val ledge = config.useTeleport && goal.entities().firstOrNull()?.let { it.y - player.y > finished.terrain().jumpHeight() + LEDGE_EXTRA } == true
    if (ledge) diagnostics("ledge goal: the target is above any jump, teleport before walking")
    if (route != null && !ledge && !endsInWater(player, route) && ++failedSearches < 2) {
        startWalking(route, player)
        return
    }

    failedSearches = 0
    val level = player.level()
    if (level is ClientLevel && warpOnto(player, level, goal.entities())) return
    for (unreachable in goal.entities()) scanner.ignoreUnreachable(unreachable)
    adopt(null)
    runner.clear()
    state = State.SEARCHING
    // The ones tried are left alone now; any others are looked at again at once, not after the pause of an empty scan.
    rescanAtMillis = Util.getMillis() + FAILED_SEARCH_PAUSE_MILLIS
}

/** Whether the player is in water and the route ends in water too, without getting out of it. */
internal fun AreaKillerMacro.endsInWater(player: LocalPlayer, route: Path): Boolean {
    val end = route.endPoint()
    val at = BlockPos.containing(end.x, end.y + 0.1, end.z)
    return player.isInWater &&
        (!player.level().getFluidState(at).isEmpty || !player.level().getFluidState(at.below()).isEmpty)
}

/**
 * Starts a warp onto the ground next to the first of these mobs that a warp can get to, when walking cannot: across
 * water, onto a ledge. When the ground next to none of them can be seen - from the bottom of a pool with walls too high
 * to climb, say - the warp goes onto whatever block that can be seen is nearest to the nearest of them, and the route
 * is planned again from there. Each target is warped onto or toward at most [MAX_DIRECT_WARPS] times in a row; after
 * that it counts as out of reach like any other. Whether it worked is up to [doWarp].
 */
internal fun AreaKillerMacro.warpOnto(player: LocalPlayer, level: ClientLevel, candidates: List<Entity>): Boolean {
    if (!config.useTeleport) return false
    // What is near is reached by a hop of the item's length (a right click, no crouch); a warp is for what is far.
    val near = candidates.firstOrNull()?.let { player.distanceTo(it) < config.etherMinDistance } ?: false
    if (near && hopToward(player, level, candidates)) return true
    if (config.useEtherwarp && etherOnto(player, level, candidates)) return true
    return !near && hopToward(player, level, candidates)
}

/**
 * A hop of the teleport item's length toward a mob the feet cannot get to: out of a pit, onto a platform, over a gap. Only the first
 * few of them are tried, and only from the ground - a fan of directions is the costly part. Each mob is hopped toward at most
 * [MAX_DIRECT_WARPS] times in a row, like a warp.
 */
internal fun AreaKillerMacro.hopToward(player: LocalPlayer, level: ClientLevel, candidates: List<Entity>): Boolean {
    if (!player.onGround() || !config.canInstantHop) return false
    val region = area!!
    val terrain = Terrain(level, player, config, region)
    var tried = 0
    for (candidate in candidates) {
        if (candidate === directWarpTarget && directHops >= MAX_DIRECT_HOPS) continue
        if (++tried > HOP_CANDIDATES) break
        // A landing the feet can walk on from to the mob is the one to take; where none is, the one that gets nearest, so a chain of
        // hops across several gaps still works.
        val goal = EntityGoal(listOf(candidate), max(approachNow, PLANNER_MIN_APPROACH), terrain)
        val connected = InstantHops.Accept { hop ->
            val stand = terrain.standAt(Mth.floor(hop.landX), hop.standY.toInt(), Mth.floor(hop.landZ))
            val reach = if (stand == null) null else WalkGraphs.reach(terrain, stand)
            reach != null && reach.verdict(terrain, goal) == WalkGraph.Reach.Verdict.REACHABLE
        }
        val plan = HopPlanner.planInstant(level, player, region, player.position(), candidate.position(), config.teleportDistance, config.hopDrop, connected)
            ?: HopPlanner.planInstant(level, player, region, player.position(), candidate.position(), config.teleportDistance, config.hopDrop)
        if (plan != null) {
            startHop(candidate, plan)
            return true
        }
    }
    if (tried > 0) diagnostics("hop none tried=$tried range=${one(config.teleportDistance)} y=${one(player.y)}")
    return false
}

internal fun AreaKillerMacro.startHop(candidate: Entity, plan: InstantHops.Hop) {
    if (candidate !== directWarpTarget) {
        directWarpTarget = candidate
        directWarps = 0
        directHops = 0
    }
    directHops++
    adopt(candidate)
    plannedTargetPosition = candidate.position()
    runner.startDirectHop(plan)
    state = State.WARPING
    diagnostics(
        "hop onto mob='${MobIds.label(candidate)}' attempt=$directHops yaw=${one(plan.yaw)} pitch=${one(plan.pitch)} " +
            "lands=${one(plan.landX)},${one(plan.landY)},${one(plan.landZ)} stands=${one(plan.standY)} fall=${one(plan.fall)} length=${one(plan.length)}",
    )
}

internal fun AreaKillerMacro.etherOnto(player: LocalPlayer, level: ClientLevel, candidates: List<Entity>): Boolean {
    val region = area!!
    val terrain = Terrain(level, player, config, region)
    for (candidate in candidates) {
        if (candidate === directWarpTarget && directWarps >= MAX_DIRECT_WARPS) continue
        if (player.distanceTo(candidate) > config.etherRange) continue
        val plan = HopPlanner.planOnto(level, player, terrain, region, player.position(), candidate.boundingBox, config.etherRange)
        if (plan != null) {
            startWarp(candidate, plan)
            return true
        }
    }
    for (candidate in candidates) {
        if (candidate === directWarpTarget && directWarps >= MAX_DIRECT_WARPS) continue
        val plan = HopPlanner.planToward(level, player, terrain, region, player.position(), candidate.position(), config.etherRange)
        if (plan != null) {
            startWarp(candidate, plan)
            return true
        }
        // Only the nearest: the fan of rays is the costly part, and a step toward it is a step toward the others too.
        break
    }
    return false
}

internal fun AreaKillerMacro.startWarp(candidate: Entity, plan: HopPlanner.EtherPlan) {
    if (candidate !== directWarpTarget) {
        directWarpTarget = candidate
        directWarps = 0
        directHops = 0
    }
    directWarps++
    adopt(candidate)
    plannedTargetPosition = candidate.position()
    runner.startDirectWarp(plan)
    state = State.WARPING
    diagnostics("warp onto mob='${MobIds.label(candidate)}' attempt=$directWarps")
}

/** One tick of a warp onto a target: once landed the route is planned from there, and if it fails the target is left. */
internal fun AreaKillerMacro.doWarp(client: Minecraft, player: LocalPlayer, level: ClientLevel, input: WalkInput) {
    wantTravelItem(player)
    val current = target
    if (current == null) {
        runner.clear()
        state = State.SEARCHING
        return
    }
    if (canHit(player) && !runner.inFlight()) {
        runner.clear()
        input.sneak(false)
        beginEngage()
        return
    }
    val step = runner.tickDirectWarp(client, player, level, area!!, input, look, items)
    if (step == RouteRunner.Step.WALKING) {
        state = State.SEARCHING
        rescanAtMillis = 0L
    } else if (step == RouteRunner.Step.NO_PATH) {
        scanner.ignoreUnreachable(current)
        dropTarget()
    }
}
