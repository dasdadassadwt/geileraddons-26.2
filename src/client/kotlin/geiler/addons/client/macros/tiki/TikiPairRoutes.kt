package geiler.addons.client.macros.tiki

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** Fixed Torrhus spawn: where `/warp torrhus` puts the player and which way they face. */
object TorrhusSpawn {
    const val X = -720.0
    const val Y = 94.0
    const val Z = 141.0
    const val YAW = -45f
    const val PITCH = 0f
    const val RADIUS = 4.0

    @JvmStatic
    fun distanceTo(x: Double, y: Double, z: Double): Double {
        val dx = x - X
        val dy = y - Y
        val dz = z - Z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/** Minecraft-free rules for the per-pair route store, so offline checks run them directly. */
object TikiPairRoutesLogic {
    /** Whether a bounded log line is due: never logged ([lastMs] null), or last logged 5 s or more ago. */
    @JvmStatic
    fun logDue(lastMs: Long?, nowMs: Long): Boolean = lastMs == null || nowMs - lastMs >= 5_000L

    const val SPAWN_PREFIX = "spawn->"
    private const val REJECT_MS = 20_000L
    private const val TIKI_ORIGIN_RADIUS = 5.5
    private const val MAX_WALK_SPEED = 12.0

    /** [from] is null for a spawn key. */
    class ParsedKey(val from: IntArray?, val to: IntArray)

    @JvmStatic
    fun spawnKey(to: IntArray): String = "$SPAWN_PREFIX${to[0]},${to[1]},${to[2]}"

    @JvmStatic
    fun isSpawnKey(key: String): Boolean = key.startsWith(SPAWN_PREFIX)

    private fun parseCoord(text: String): IntArray? {
        val parts = text.split(',')
        if (parts.size != 3) return null
        val out = IntArray(3)
        for (i in 0 until 3) out[i] = parts[i].trim().toIntOrNull() ?: return null
        return out
    }

    @JvmStatic
    fun parseKey(key: String): ParsedKey? {
        if (isSpawnKey(key)) {
            val to = parseCoord(key.substring(SPAWN_PREFIX.length)) ?: return null
            return ParsedKey(null, to)
        }
        val halves = key.split("->")
        if (halves.size != 2) return null
        val from = parseCoord(halves[0]) ?: return null
        val to = parseCoord(halves[1]) ?: return null
        return ParsedKey(from, to)
    }

    /** Every directed Tiki pair plus a spawn key per Tiki: the keys `train all` and `train spawn` may save. */
    @JvmStatic
    fun validPairKeys(coords: List<IntArray>): Set<String> {
        val out = HashSet<String>(coords.size * coords.size * 2)
        for (a in coords) {
            out.add(spawnKey(a))
            for (b in coords) {
                if (a[0] != b[0] || a[1] != b[1] || a[2] != b[2]) out.add(TikiRouteTrainerLogic.pairKey(a, b))
            }
        }
        return out
    }

    /** True when [edgeIds] all exist, link end to start, and run exactly from [fromNodeId] to [toNodeId]. */
    @JvmStatic
    fun isChain(graph: TikiTransitGraph, edgeIds: List<Int>, fromNodeId: Int, toNodeId: Int): Boolean {
        if (edgeIds.isEmpty()) return false
        var cursor = fromNodeId
        for (id in edgeIds) {
            val edge = graph.edge(id) ?: return false
            if (edge.fromId != cursor) return false
            cursor = edge.toId
        }
        return cursor == toNodeId
    }

    /**
     * Computes actual 3D path length of [edges] in [graph], summing individual curve hop segments for `AOTV_CHAIN`
     * edges and node-to-node 3D distances for all other edges.
     */
    @JvmStatic
    @JvmOverloads
    fun routePathLength(
        graph: TikiTransitGraph,
        fromNode: TikiTransitGraph.Node?,
        edges: List<TikiTransitGraph.Edge>,
        startX: Double = Double.NaN,
        startY: Double = Double.NaN,
        startZ: Double = Double.NaN,
    ): Double {
        if (edges.isEmpty()) return 0.0
        var cx = if (!startX.isNaN()) startX else fromNode?.x ?: graph.node(edges[0].fromId)?.x ?: return 0.0
        var cy = if (!startY.isNaN()) startY else fromNode?.y ?: graph.node(edges[0].fromId)?.y ?: return 0.0
        var cz = if (!startZ.isNaN()) startZ else fromNode?.z ?: graph.node(edges[0].fromId)?.z ?: return 0.0
        var total = 0.0
        for (e in edges) {
            if (e.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN && e.curve.isNotEmpty()) {
                for (s in e.curve) {
                    val dx = s.x - cx
                    val dy = s.y - cy
                    val dz = s.z - cz
                    total += sqrt(dx * dx + dy * dy + dz * dz)
                    cx = s.x; cy = s.y; cz = s.z
                }
                graph.node(e.toId)?.let { to ->
                    val dx = to.x - cx; val dy = to.y - cy; val dz = to.z - cz
                    val tail = sqrt(dx * dx + dy * dy + dz * dz)
                    if (tail > 0.5) total += tail
                    cx = to.x; cy = to.y; cz = to.z
                }
            } else {
                val to = graph.node(e.toId)
                if (to != null) {
                    val dx = to.x - cx; val dy = to.y - cy; val dz = to.z - cz
                    total += sqrt(dx * dx + dy * dy + dz * dz)
                    cx = to.x; cy = to.y; cz = to.z
                }
            }
        }
        return total
    }

    /**
     * Strict runtime detour guard for recorded pairs & corridors: rejects stitched multi-island detours where actual
     * 3D path length exceeds `max(straightDist * 1.45, straightDist + 22.0)` OR a `< 85 m` pair uses `> 4` edges.
     */
    @JvmStatic
    fun isRecordedRouteDetour(straightDist: Double, pathLength: Double, edgeCount: Int): Boolean =
        pathLength > max(straightDist * 1.45, straightDist + 22.0) || (straightDist < 85.0 && edgeCount > 4)

    /** True when a recorded route is genuinely direct (`<= 1.25x` straight distance) and earns a modest tie-breaker. */
    @JvmStatic
    fun isRecordedRouteDirect(straightDist: Double, pathLength: Double): Boolean =
        pathLength <= max(straightDist * 1.25, straightDist + 6.0)

    /** Rejects giant multi-island graph stitches when deriving/backfilling pairs so they are never cached. */
    @JvmStatic
    fun isGiantDerivedDetour(straightDist: Double, pathLength: Double, edgeCount: Int): Boolean =
        pathLength > max(straightDist * 2.25, straightDist + 55.0) || (straightDist < 85.0 && edgeCount > 4)

    /**
     * Why a trained route must not be flown, or null when it is fine: it lands at another Tiki on the way, holds a walk
     * nobody can do in the recorded time, or is more than twice as long as the straight line. Live planning takes over.
     */
    @JvmStatic
    fun unusableReason(graph: TikiTransitGraph, edges: List<TikiTransitGraph.Edge>, fromNodeId: Int, toNodeId: Int): String? {
        val from = graph.node(fromNodeId) ?: return "no_node"
        val to = graph.node(toNodeId) ?: return "no_node"
        for (e in edges) {
            val a = graph.node(e.fromId) ?: return "no_node"
            val b = graph.node(e.toId) ?: return "no_node"
            if (b.kind == TikiTransitGraph.NodeKind.TIKI_SPOT && b.id != toNodeId) return "through_tiki"
            if (e.kind == TikiTransitGraph.EdgeKind.WALK) {
                val d = a.distanceTo(b.x, b.y, b.z)
                if (d > TikiTransitGraph.MAX_WALK_BLOCKS || !isWalkSpeedPlausible(d, e.costSeconds)) return "walk_time"
            }
        }
        val straight = from.distanceTo(to.x, to.y, to.z)
        val path = routePathLength(graph, from, edges)
        return if (path > max(straight * 2.0, straight + 12.0)) "detour" else null
    }

    /** Cheapest route from [fromNodeId] to [toNodeId] that avoids hopping through another Tiki spot or giant detours. */
    @JvmStatic
    fun deriveRoute(graph: TikiTransitGraph, fromNodeId: Int, toNodeId: Int): TikiTransitGraph.RouteResult? {
        val result = graph.shortestToAny(fromNodeId, setOf(toNodeId), viaPenalty = { n ->
            if (n.kind == TikiTransitGraph.NodeKind.TIKI_SPOT && n.id != toNodeId) 1000.0 else 0.0
        }) ?: return null
        val fromNode = graph.node(fromNodeId)
        val toNode = graph.node(toNodeId)
        if (fromNode != null && toNode != null && result.edges.isNotEmpty()) {
            val straight = fromNode.distanceTo(toNode.x, toNode.y, toNode.z)
            val pathLen = routePathLength(graph, fromNode, result.edges)
            if (isGiantDerivedDetour(straight, pathLen, result.edges.size)) return null
        }
        return result
    }

    @JvmStatic
    fun isWalkSpeedPlausible(distance: Double, seconds: Double): Boolean =
        distance / seconds.coerceAtLeast(0.1) <= MAX_WALK_SPEED

    /** The SPAWN node sitting on the fixed spawn, if any. */
    @JvmStatic
    fun findSpawnNode(graph: TikiTransitGraph): TikiTransitGraph.Node? = graph.nodes()
        .filter { it.kind == TikiTransitGraph.NodeKind.SPAWN && TorrhusSpawn.distanceTo(it.x, it.y, it.z) <= 3.0 }
        .minByOrNull { TorrhusSpawn.distanceTo(it.x, it.y, it.z) }

    /** Returns the spawn node, creating or merging it at the fixed spawn. */
    @JvmStatic
    fun ensureSpawnNode(graph: TikiTransitGraph): TikiTransitGraph.Node {
        findSpawnNode(graph)?.let { return it }
        return graph.addOrMergeNode(TorrhusSpawn.X, TorrhusSpawn.Y, TorrhusSpawn.Z, TikiTransitGraph.NodeKind.SPAWN, null)
    }

    /** The recorded anchor the player stands on: a valid Tiki node within reach, else the spawn node on the spawn. */
    @JvmStatic
    fun pickOriginNode(
        graph: TikiTransitGraph,
        x: Double,
        y: Double,
        z: Double,
        isValidTiki: (TikiTransitGraph.Node) -> Boolean,
    ): TikiTransitGraph.Node? {
        val tiki = graph.nodes()
            .filter { it.kind == TikiTransitGraph.NodeKind.TIKI_SPOT && it.hasTiki && isValidTiki(it) && it.distanceTo(x, y, z) <= TIKI_ORIGIN_RADIUS }
            .minByOrNull { it.distanceTo(x, y, z) }
        if (tiki != null) return tiki
        if (TorrhusSpawn.distanceTo(x, y, z) > TorrhusSpawn.RADIUS) return null
        return findSpawnNode(graph)
    }

    @JvmStatic
    fun keyFor(origin: TikiTransitGraph.Node, to: IntArray): String =
        if (origin.kind == TikiTransitGraph.NodeKind.SPAWN) {
            spawnKey(to)
        } else {
            TikiRouteTrainerLogic.pairKey(intArrayOf(origin.tikiX, origin.tikiY, origin.tikiZ), to)
        }

    /** When a rejection that starts at [nowMs] stops counting. */
    @JvmStatic
    fun rejectedUntil(nowMs: Long): Long = nowMs + REJECT_MS

    private const val REPAIRABLE_REJECT_MS = 5_000L
    private const val HOP_BLOCKED_REJECT_MS = 15_000L
    private val REPAIRABLE_REASONS = setOf("entry_unreachable", "entry_floor_missing", "chain_lands_mid_air")

    /** Milliseconds a rejection for [reason] is remembered: blocked pairs back off 15 s so live planning takes over. */
    @JvmStatic
    fun rejectMs(reason: String): Long = when {
        reason == "hop_blocked" -> HOP_BLOCKED_REJECT_MS
        reason in REPAIRABLE_REASONS -> REPAIRABLE_REJECT_MS
        else -> REJECT_MS
    }

    @JvmStatic
    fun rejectedUntil(nowMs: Long, reason: String): Long = nowMs + rejectMs(reason)
}

/**
 * Per-pair trained routes (`<route>.pairs.json`): pair key -> ordered edge ids of the shared route graph.
 * A saved route is only a guide: the planner validates it live, and a failure never deletes it.
 */
object TikiPairRoutes {
    data class BackfillResult(val kept: Int, val derived: Int, val unreachable: Int)

    private val cache = HashMap<String, LinkedHashMap<String, List<Int>>>()
    private val completed = HashMap<String, Set<String>>()

    /** Derived stand-ins for saved routes that cannot be used; only for this session, the file keeps the saved ones. */
    private val standIns = HashMap<String, List<Int>>()
    private val rejectedUntilMs = HashMap<String, Long>()
    private val lastLogged = HashMap<String, Long>()

    private fun routesDir(): Path = ModPaths.dir().resolve("tiki").resolve("routes")

    @JvmStatic
    fun pairsFile(route: String): Path = routesDir().resolve("$route.pairs.json")

    @JvmStatic
    fun trainAllFile(route: String): Path = routesDir().resolve("$route.trainall.json")

    private fun routes(route: String): LinkedHashMap<String, List<Int>> = cache.getOrPut(route) { load(route) }

    /** Drops the cached pairs of [route] so the next read comes from disk (after a download). */
    @JvmStatic
    fun forget(route: String) {
        cache.remove(route)
        standIns.clear()
    }

    private fun load(route: String): LinkedHashMap<String, List<Int>> {
        val file = pairsFile(route)
        if (!Files.isRegularFile(file)) return LinkedHashMap()
        return try {
            parse(Files.readString(file, StandardCharsets.UTF_8))
        } catch (_: IOException) {
            LinkedHashMap()
        }
    }

    @JvmStatic
    fun parse(text: String?): LinkedHashMap<String, List<Int>> {
        val out = LinkedHashMap<String, List<Int>>()
        if (text == null) return out
        try {
            val obj = JsonParser.parseString(text).asJsonObject
            for ((key, el) in obj.entrySet()) {
                if (!el.isJsonArray) continue
                val ids = ArrayList<Int>(el.asJsonArray.size())
                for (e in el.asJsonArray) ids.add(e.asInt)
                out[key] = ids
            }
        } catch (_: RuntimeException) {
            // Corrupt file: start empty; pairs are re-derived from the graph on demand.
        }
        return out
    }

    private fun save(route: String) {
        try {
            val obj = JsonObject()
            for ((key, ids) in routes(route)) {
                val arr = JsonArray()
                for (id in ids) arr.add(id)
                obj.add(key, arr)
            }
            AtomicFiles.writeBytes(pairsFile(route), obj.toString().toByteArray(StandardCharsets.UTF_8))
        } catch (_: IOException) {
            // Best-effort persistence.
        }
    }

    @JvmStatic
    fun count(route: String): Int = routes(route).size

    /** The saved edge ids of [key] without deriving or saving anything. */
    @JvmStatic
    fun saved(route: String, key: String): List<Int>? = routes(route)[key]

    @JvmStatic
    fun record(route: String, key: String, edgeIds: List<Int>) {
        if (edgeIds.isEmpty()) return
        routes(route)[key] = ArrayList(edgeIds)
        standIns.remove("$route|$key")
        save(route)
    }

    @JvmStatic
    fun remove(route: String, key: String) {
        if (routes(route).remove(key) != null) save(route)
    }

    /** The trainer saved or removed progress: forget the cached completed-pair list. */
    @JvmStatic
    fun noteCompletedChanged(route: String) {
        completed.remove(route)
    }

    /** Raw completed keys from `<route>.trainall.json` (Tiki pairs and spawn keys). */
    @JvmStatic
    fun completedKeys(route: String, forceReload: Boolean = false): Set<String> {
        if (forceReload) completed.remove(route)
        return completed.getOrPut(route) {
            val file = trainAllFile(route)
            if (!Files.isRegularFile(file)) {
                emptySet()
            } else {
                try {
                    val out = HashSet<String>()
                    for (el in JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).asJsonArray) {
                        if (el.isJsonPrimitive && el.asJsonPrimitive.isString) out.add(el.asString)
                    }
                    out
                } catch (_: RuntimeException) {
                    emptySet()
                } catch (_: IOException) {
                    emptySet()
                }
            }
        }
    }

    private fun toResult(graph: TikiTransitGraph, ids: List<Int>, toNodeId: Int): TikiTransitGraph.RouteResult? {
        val dest = graph.node(toNodeId) ?: return null
        val edges = ids.mapNotNull { graph.edge(it) }
        if (edges.size != ids.size) return null
        return TikiTransitGraph.RouteResult(dest, edges, edges.sumOf { it.effectiveCost() })
    }

    /**
     * The route for [key]: the saved edge ids when they still form a chain, else (for a completed pair) a freshly
     * derived route, saved when nothing was saved before. Null when the pair was never trained, cannot be reached or
     * only has a route that [TikiPairRoutesLogic.unusableReason] rejects.
     */
    @JvmStatic
    fun lookup(route: String, graph: TikiTransitGraph, key: String, fromNodeId: Int, toNodeId: Int): TikiTransitGraph.RouteResult? {
        val saved = routes(route)[key]
        if (saved != null && TikiPairRoutesLogic.isChain(graph, saved, fromNodeId, toNodeId)) {
            val result = toResult(graph, saved, toNodeId) ?: return null
            if (TikiPairRoutesLogic.unusableReason(graph, result.edges, fromNodeId, toNodeId) == null) return result
        }
        val standIn = standIns["$route|$key"]
        if (standIn != null && TikiPairRoutesLogic.isChain(graph, standIn, fromNodeId, toNodeId)) return toResult(graph, standIn, toNodeId)
        if (key !in completedKeys(route)) return null
        val derived = TikiPairRoutesLogic.deriveRoute(graph, fromNodeId, toNodeId) ?: return null
        if (derived.edges.isEmpty() ||
            TikiPairRoutesLogic.unusableReason(graph, derived.edges, fromNodeId, toNodeId) != null
        ) {
            return null
        }
        val ids = derived.edges.map { it.id }
        if (saved == null) record(route, key, ids) else standIns["$route|$key"] = ids
        return derived
    }

    /**
     * Stores the route of a pair that was just trained: the exact captured edges when they form a chain, else a
     * derived route. Returns "chain", "derived" or "none".
     */
    @JvmStatic
    fun capture(route: String, graph: TikiTransitGraph, key: String, fromNodeId: Int, toNodeId: Int, captured: List<Int>): String {
        if (TikiPairRoutesLogic.isChain(graph, captured, fromNodeId, toNodeId)) {
            record(route, key, captured)
            return "chain"
        }
        val derived = TikiPairRoutesLogic.deriveRoute(graph, fromNodeId, toNodeId)
        if (derived != null && derived.edges.isNotEmpty()) {
            record(route, key, derived.edges.map { it.id })
            return "derived"
        }
        return "none"
    }

    /**
     * Fills the store for every completed pair. [rebuild] re-derives all of them (replacing saved routes),
     * otherwise only missing or broken ones are derived.
     */
    @JvmStatic
    fun backfill(route: String, graph: TikiTransitGraph, rebuild: Boolean): BackfillResult {
        var kept = 0
        var derivedCount = 0
        var unreachable = 0
        val table = routes(route)
        for (key in completedKeys(route, forceReload = true)) {
            val parsed = TikiPairRoutesLogic.parseKey(key) ?: continue
            val dest = graph.nodeForTiki(parsed.to[0], parsed.to[1], parsed.to[2])
            val from = if (parsed.from == null) {
                TikiPairRoutesLogic.findSpawnNode(graph)
            } else {
                graph.nodeForTiki(parsed.from[0], parsed.from[1], parsed.from[2])
            }
            if (dest == null || from == null) {
                unreachable++
                continue
            }
            val saved = table[key]
            if (!rebuild && saved != null && TikiPairRoutesLogic.isChain(graph, saved, from.id, dest.id)) {
                kept++
                continue
            }
            val route2 = TikiPairRoutesLogic.deriveRoute(graph, from.id, dest.id)
            if (route2 == null || route2.edges.isEmpty()) {
                unreachable++
                continue
            }
            table[key] = route2.edges.map { it.id }
            derivedCount++
        }
        save(route)
        return BackfillResult(kept, derivedCount, unreachable)
    }

    @JvmStatic
    fun isRejected(route: String, key: String, nowMs: Long): Boolean = (rejectedUntilMs["$route|$key"] ?: 0L) > nowMs

    @JvmStatic
    fun reject(route: String, key: String, nowMs: Long, reason: String = "") {
        rejectedUntilMs["$route|$key"] = TikiPairRoutesLogic.rejectedUntil(nowMs, reason)
    }

    /** True when [id] was not logged in the last 5 s: keeps per-tick planner logs bounded. */
    @JvmStatic
    fun shouldLog(id: String, nowMs: Long): Boolean {
        if (!TikiPairRoutesLogic.logDue(lastLogged[id], nowMs)) return false
        lastLogged[id] = nowMs
        if (lastLogged.size > 256) lastLogged.clear()
        return true
    }
}
