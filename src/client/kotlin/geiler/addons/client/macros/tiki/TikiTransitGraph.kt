package geiler.addons.client.macros.tiki

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Recorded 3D transit network for Torrhus Canyon: fixed nodes ([NodeKind.SPAWN], [NodeKind.TIKI_SPOT], [NodeKind.JUNCTION])
 * linked by directed edges ([EdgeKind.WALK], [EdgeKind.ETHERWARP], [EdgeKind.AOTV_CHAIN]).
 *
 * Pure data and Dijkstra routing with zero Minecraft dependencies so offline checks can exercise every rule.
 */
class TikiTransitGraph(val name: String) {
    enum class NodeKind {
        SPAWN,
        TIKI_SPOT,
        JUNCTION,
    }

    enum class EdgeKind {
        WALK,
        ETHERWARP,
        AOTV_CHAIN,
        AOTV_HOP,
        FALL,
    }

    data class Point3(val x: Double, val y: Double, val z: Double)

    data class CurveSample(
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val pitch: Float,
        val deltaMs: Long,
    )

    data class Node(
        val id: Int,
        val x: Double,
        val y: Double,
        val z: Double,
        val kind: NodeKind,
        val tikiX: Int = 0,
        val tikiY: Int = 0,
        val tikiZ: Int = 0,
        val hasTiki: Boolean = false,
        val padRadius: Double = 0.0,
    ) {
        fun distanceTo(px: Double, py: Double, pz: Double): Double {
            val dx = x - px
            val dy = y - py
            val dz = z - pz
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        fun matchesTiki(tx: Int, ty: Int, tz: Int): Boolean = hasTiki && tikiX == tx && tikiY == ty && tikiZ == tz
    }

    data class Edge(
        val id: Int,
        val fromId: Int,
        val toId: Int,
        val kind: EdgeKind,
        val costSeconds: Double,
        val targetFloorX: Int = 0,
        val targetFloorY: Int = 0,
        val targetFloorZ: Int = 0,
        val aimX: Double = 0.0,
        val aimY: Double = 0.0,
        val aimZ: Double = 0.0,
        val curve: List<CurveSample> = emptyList(),
        val corridorRadius: Double = 2.0,
        val successCount: Int = 1,
        val failCount: Int = 0,
    ) {
        /** Effective Dijkstra weight: empirical time penalized when recent attempts failed. */
        fun effectiveCost(): Double = costSeconds.coerceAtLeast(0.1) * (1.0 + failCount.coerceAtMost(10) * 0.5)
    }

    data class RouteResult(
        val targetNode: Node,
        val edges: List<Edge>,
        val totalCost: Double,
    )

    private val nodeMap = LinkedHashMap<Int, Node>()
    private val edgeMap = LinkedHashMap<Int, Edge>()
    private val outgoing = HashMap<Int, MutableList<Edge>>()
    private var nextNodeId = 1
    private var nextEdgeId = 1

    fun nodes(): List<Node> = ArrayList(nodeMap.values)

    fun edges(): List<Edge> = ArrayList(edgeMap.values)

    fun node(id: Int): Node? = nodeMap[id]

    fun edge(id: Int): Edge? = edgeMap[id]

    fun outgoingEdges(fromId: Int): List<Edge> = outgoing[fromId]?.toList() ?: emptyList()

    fun spawnNode(): Node? = nodeMap.values.firstOrNull { it.kind == NodeKind.SPAWN }

    fun nodeForTiki(x: Int, y: Int, z: Int): Node? = nodeMap.values.firstOrNull { it.matchesTiki(x, y, z) }

    fun nearestNode(px: Double, py: Double, pz: Double, maxDistance: Double = Double.POSITIVE_INFINITY): Node? {
        var best: Node? = null
        var bestDist = maxDistance
        for (node in nodeMap.values) {
            val d = node.distanceTo(px, py, pz)
            if (d <= bestDist) {
                bestDist = d
                best = node
            }
        }
        return best
    }

    /**
     * Adds a node or merges into an existing one:
     * - A [NodeKind.TIKI_SPOT] always merges with an existing node bound to the same Tiki coordinate.
     * - A [NodeKind.SPAWN] merges with an existing spawn node within [mergeRadius] * 2.
     * - Any node within [mergeRadius] horizontally and 1.8 blocks vertically merges into the existing node,
     *   upgrading a JUNCTION into TIKI_SPOT or SPAWN if appropriate.
     */
    @JvmOverloads
    fun addOrMergeNode(
        x: Double,
        y: Double,
        z: Double,
        kind: NodeKind,
        tikiCoord: IntArray? = null,
        mergeRadius: Double = DEFAULT_MERGE_RADIUS,
    ): Node {
        val hasTiki = tikiCoord != null && tikiCoord.size == 3
        if (hasTiki) {
            val existingByTiki = nodeForTiki(tikiCoord[0], tikiCoord[1], tikiCoord[2])
            if (existingByTiki != null) return existingByTiki
        }
        var nearest: Node? = null
        var nearestDist = Double.POSITIVE_INFINITY
        for (candidate in nodeMap.values) {
            val limit = if (kind == NodeKind.SPAWN && candidate.kind == NodeKind.SPAWN) mergeRadius * 2.0 else mergeRadius
            val flat = hypot(candidate.x - x, candidate.z - z)
            val dy = abs(candidate.y - y)
            if (flat <= limit && dy <= 1.8) {
                // Do not merge two different Tiki anchors into each other.
                if (hasTiki && candidate.hasTiki && !candidate.matchesTiki(tikiCoord[0], tikiCoord[1], tikiCoord[2])) continue
                val d = candidate.distanceTo(x, y, z)
                if (d < nearestDist) {
                    nearestDist = d
                    nearest = candidate
                }
            }
        }
        if (nearest != null) {
            val upgradedKind = when {
                nearest.kind == NodeKind.TIKI_SPOT || kind == NodeKind.TIKI_SPOT -> NodeKind.TIKI_SPOT
                nearest.kind == NodeKind.SPAWN || kind == NodeKind.SPAWN -> NodeKind.SPAWN
                else -> NodeKind.JUNCTION
            }
            val updated = nearest.copy(
                kind = upgradedKind,
                tikiX = if (hasTiki) tikiCoord[0] else nearest.tikiX,
                tikiY = if (hasTiki) tikiCoord[1] else nearest.tikiY,
                tikiZ = if (hasTiki) tikiCoord[2] else nearest.tikiZ,
                hasTiki = nearest.hasTiki || hasTiki,
            )
            nodeMap[updated.id] = updated
            return updated
        }
        val id = nextNodeId++
        val created = Node(
            id = id,
            x = x,
            y = y,
            z = z,
            kind = kind,
            tikiX = if (hasTiki) tikiCoord[0] else 0,
            tikiY = if (hasTiki) tikiCoord[1] else 0,
            tikiZ = if (hasTiki) tikiCoord[2] else 0,
            hasTiki = hasTiki,
        )
        nodeMap[id] = created
        return created
    }

    /** Adds a directed edge or updates an existing edge of the same endpoints and kind. */
    fun addOrUpdateEdge(
        fromId: Int,
        toId: Int,
        kind: EdgeKind,
        costSeconds: Double,
        targetFloorX: Int = 0,
        targetFloorY: Int = 0,
        targetFloorZ: Int = 0,
        aimX: Double = 0.0,
        aimY: Double = 0.0,
        aimZ: Double = 0.0,
        curve: List<CurveSample> = emptyList(),
        corridorRadius: Double = 2.0,
    ): Edge? {
        if (fromId == toId || !nodeMap.containsKey(fromId) || !nodeMap.containsKey(toId)) return null
        val list = outgoing.getOrPut(fromId) { ArrayList() }
        val existingIndex = list.indexOfFirst { it.toId == toId && it.kind == kind }
        if (existingIndex >= 0) {
            val prev = list[existingIndex]
            val blendedCost = (prev.costSeconds * prev.successCount + costSeconds.coerceAtLeast(0.1)) / (prev.successCount + 1)
            val updated = prev.copy(
                costSeconds = blendedCost,
                targetFloorX = if (kind == EdgeKind.ETHERWARP) targetFloorX else prev.targetFloorX,
                targetFloorY = if (kind == EdgeKind.ETHERWARP) targetFloorY else prev.targetFloorY,
                targetFloorZ = if (kind == EdgeKind.ETHERWARP) targetFloorZ else prev.targetFloorZ,
                aimX = if (kind == EdgeKind.ETHERWARP) aimX else prev.aimX,
                aimY = if (kind == EdgeKind.ETHERWARP) aimY else prev.aimY,
                aimZ = if (kind == EdgeKind.ETHERWARP) aimZ else prev.aimZ,
                curve = if (curve.isNotEmpty()) curve else prev.curve,
                corridorRadius = corridorRadius.coerceIn(1.0, 6.0),
                successCount = prev.successCount + 1,
            )
            list[existingIndex] = updated
            edgeMap[updated.id] = updated
            return updated
        }
        val id = nextEdgeId++
        val created = Edge(
            id = id,
            fromId = fromId,
            toId = toId,
            kind = kind,
            costSeconds = costSeconds.coerceAtLeast(0.1),
            targetFloorX = targetFloorX,
            targetFloorY = targetFloorY,
            targetFloorZ = targetFloorZ,
            aimX = aimX,
            aimY = aimY,
            aimZ = aimZ,
            curve = curve,
            corridorRadius = corridorRadius.coerceIn(1.0, 6.0),
        )
        list.add(created)
        edgeMap[id] = created
        return created
    }

    /** Records runtime outcome of an edge so flaky edges naturally incur higher Dijkstra cost. */
    fun recordEdgeOutcome(edgeId: Int, succeeded: Boolean, actualSeconds: Double = Double.NaN) {
        val prev = edgeMap[edgeId] ?: return
        val next = if (succeeded) {
            val count = prev.successCount + 1
            val cost = if (actualSeconds.isFinite() && actualSeconds > 0.05) {
                (prev.costSeconds * 0.8 + actualSeconds * 0.2)
            } else {
                prev.costSeconds
            }
            prev.copy(costSeconds = cost, successCount = count, failCount = maxOf(0, prev.failCount - 1))
        } else {
            prev.copy(failCount = prev.failCount + 1)
        }
        edgeMap[edgeId] = next
        val list = outgoing[prev.fromId] ?: return
        val idx = list.indexOfFirst { it.id == edgeId }
        if (idx >= 0) list[idx] = next
    }

    fun removeNode(id: Int): Boolean {
        if (nodeMap.remove(id) == null) return false
        outgoing.remove(id)?.forEach { edgeMap.remove(it.id) }
        for (list in outgoing.values) {
            val it = list.iterator()
            while (it.hasNext()) {
                val edge = it.next()
                if (edge.toId == id) {
                    edgeMap.remove(edge.id)
                    it.remove()
                }
            }
        }
        return true
    }

    fun removeEdge(id: Int): Boolean {
        val removed = edgeMap.remove(id) ?: return false
        outgoing[removed.fromId]?.removeIf { it.id == id }
        return true
    }

    fun clear() {
        nodeMap.clear()
        edgeMap.clear()
        outgoing.clear()
        nextNodeId = 1
        nextEdgeId = 1
    }

    /** Copies all nodes and edges from [other] (replacing this graph's contents). */
    fun replaceWith(other: TikiTransitGraph) {
        clear()
        for (n in other.nodeMap.values) {
            nodeMap[n.id] = n
            if (n.id >= nextNodeId) nextNodeId = n.id + 1
        }
        for (e in other.edgeMap.values) {
            edgeMap[e.id] = e
            outgoing.getOrPut(e.fromId) { ArrayList() }.add(e)
            if (e.id >= nextEdgeId) nextEdgeId = e.id + 1
        }
    }

    fun copy(): TikiTransitGraph = TikiTransitGraph(name).also { it.replaceWith(this) }

    /** Shortest directed path between [fromNodeId] and [toNodeId], or null when unreachable. */
    fun shortestPath(fromNodeId: Int, toNodeId: Int): RouteResult? =
        shortestToAny(fromNodeId, setOf(toNodeId))

    /**
     * Single-source multi-target Dijkstra: returns the lowest-cost reachable target in [targetNodeIds].
     * [extraPenalty] applies to target nodes only; [viaPenalty] is added whenever a path enters a node.
     */
    fun shortestToAny(
        fromNodeId: Int,
        targetNodeIds: Set<Int>,
        extraPenalty: (Node) -> Double = { 0.0 },
        viaPenalty: (Node) -> Double = { 0.0 },
    ): RouteResult? {
        if (!nodeMap.containsKey(fromNodeId) || targetNodeIds.isEmpty()) return null
        if (fromNodeId in targetNodeIds) {
            return RouteResult(nodeMap[fromNodeId]!!, emptyList(), extraPenalty(nodeMap[fromNodeId]!!))
        }
        val dist = HashMap<Int, Double>()
        val prevEdge = HashMap<Int, Edge>()
        val queue = PriorityQueue<Pair<Int, Double>>(compareBy { it.second })
        dist[fromNodeId] = 0.0
        queue.add(fromNodeId to 0.0)

        var bestTarget: Node? = null
        var bestScore = Double.POSITIVE_INFINITY

        while (queue.isNotEmpty()) {
            val (u, d) = queue.poll()
            if (d > (dist[u] ?: Double.POSITIVE_INFINITY)) continue
            if (d >= bestScore) break
            if (u in targetNodeIds) {
                val targetNode = nodeMap[u]
                if (targetNode != null) {
                    val score = d + extraPenalty(targetNode)
                    if (score < bestScore) {
                        bestScore = score
                        bestTarget = targetNode
                    }
                }
            }
            val fromNode = nodeMap[u]
            for (edge in outgoing[u].orEmpty()) {
                val destNode = nodeMap[edge.toId]
                if (edge.kind == EdgeKind.WALK && fromNode != null && destNode != null && !isWalkEdgePlausible(fromNode, destNode)) {
                    continue
                }
                val nd = d + edge.effectiveCost() + (if (destNode != null) viaPenalty(destNode) else 0.0)
                if (nd < (dist[edge.toId] ?: Double.POSITIVE_INFINITY)) {
                    dist[edge.toId] = nd
                    prevEdge[edge.toId] = edge
                    queue.add(edge.toId to nd)
                }
            }
        }
        val chosen = bestTarget ?: return null
        val path = ArrayList<Edge>()
        var cursor = chosen.id
        while (cursor != fromNodeId) {
            val edge = prevEdge[cursor] ?: return null
            path.add(edge)
            cursor = edge.fromId
        }
        path.reverse()
        return RouteResult(chosen, path, dist[chosen.id] ?: 0.0)
    }

    /** Computes shortest Dijkstra travel cost from [fromNodeId] to every reachable node. */
    fun allDistancesFrom(fromNodeId: Int): Map<Int, Double> {
        if (!nodeMap.containsKey(fromNodeId)) return emptyMap()
        val dist = HashMap<Int, Double>()
        val queue = PriorityQueue<Pair<Int, Double>>(compareBy { it.second })
        dist[fromNodeId] = 0.0
        queue.add(fromNodeId to 0.0)
        while (queue.isNotEmpty()) {
            val (u, d) = queue.poll()
            if (d > (dist[u] ?: Double.POSITIVE_INFINITY)) continue
            val fromNode = nodeMap[u]
            for (edge in outgoing[u].orEmpty()) {
                val destNode = nodeMap[edge.toId]
                if (edge.kind == EdgeKind.WALK && fromNode != null && destNode != null && !isWalkEdgePlausible(fromNode, destNode)) {
                    continue
                }
                val nd = d + edge.effectiveCost()
                if (nd < (dist[edge.toId] ?: Double.POSITIVE_INFINITY)) {
                    dist[edge.toId] = nd
                    queue.add(edge.toId to nd)
                }
            }
        }
        return dist
    }

    fun toJson(): String {
        val root = JsonObject()
        root.addProperty("version", FORMAT_VERSION)
        root.addProperty("name", name)
        val nodesArray = JsonArray()
        for (n in nodeMap.values) {
            val o = JsonObject()
            o.addProperty("id", n.id)
            o.addProperty("x", n.x)
            o.addProperty("y", n.y)
            o.addProperty("z", n.z)
            o.addProperty("kind", n.kind.name)
            if (n.hasTiki) {
                val t = JsonArray()
                t.add(n.tikiX)
                t.add(n.tikiY)
                t.add(n.tikiZ)
                o.add("tiki", t)
            }
            if (n.padRadius > 0.0) o.addProperty("padRadius", n.padRadius)
            nodesArray.add(o)
        }
        root.add("nodes", nodesArray)

        val edgesArray = JsonArray()
        for (e in edgeMap.values) {
            val o = JsonObject()
            o.addProperty("id", e.id)
            o.addProperty("from", e.fromId)
            o.addProperty("to", e.toId)
            o.addProperty("kind", e.kind.name)
            o.addProperty("cost", e.costSeconds)
            o.addProperty("corridor", e.corridorRadius)
            o.addProperty("success", e.successCount)
            o.addProperty("fail", e.failCount)
            if (e.kind == EdgeKind.ETHERWARP) {
                val floor = JsonArray()
                floor.add(e.targetFloorX)
                floor.add(e.targetFloorY)
                floor.add(e.targetFloorZ)
                o.add("floor", floor)
                val aim = JsonArray()
                aim.add(e.aimX)
                aim.add(e.aimY)
                aim.add(e.aimZ)
                o.add("aim", aim)
            }
            if (e.curve.isNotEmpty()) {
                val curveArr = JsonArray()
                for (c in e.curve) {
                    val co = JsonObject()
                    co.addProperty("x", c.x)
                    co.addProperty("y", c.y)
                    co.addProperty("z", c.z)
                    co.addProperty("yaw", c.yaw)
                    co.addProperty("pitch", c.pitch)
                    co.addProperty("dt", c.deltaMs)
                    curveArr.add(co)
                }
                o.add("curve", curveArr)
            }
            edgesArray.add(o)
        }
        root.add("edges", edgesArray)
        return GSON.toJson(root)
    }

    companion object {
        const val FORMAT_VERSION = 1
        const val DEFAULT_MERGE_RADIUS = 2.5

        /** Longest believable WALK edge; longer ones are warps or stale-anchor mistakes. */
        const val MAX_WALK_BLOCKS = 30.0
        private const val MAX_NODES = 2_000
        private const val MAX_EDGES = 8_000
        private const val MAX_CURVE_POINTS = 64
        private val GSON = GsonBuilder().setPrettyPrinting().create()

        /**
         * Rejects recorded WALK edges that jump up into floating mid-air junction nodes (e.g. player jumped/AOTVed
         * mid-air before warping). Allows normal flat ground walks, stairs, ramps, and drops.
         */
        @JvmStatic
        fun isWalkEdgePlausible(from: Node, to: Node): Boolean {
            val dy = to.y - from.y
            val flat = hypot(to.x - from.x, to.z - from.z)
            if (sqrt(flat * flat + dy * dy) > MAX_WALK_BLOCKS) return false
            if (dy > 2.2 && flat < dy * 1.6) return false
            if (dy > 5.0 && flat < dy * 2.0) return false
            return true
        }

        /** Wraps a yaw (old recordings hold values like -12292) into [-180, 180). */
        @JvmStatic
        fun normalizeYaw(yaw: Float): Float {
            if (!yaw.isFinite()) return 0f
            val w = ((yaw + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
            return w.toFloat()
        }

        @JvmStatic
        fun fromJson(text: String?): TikiTransitGraph? {
            if (text.isNullOrBlank()) return null
            val root = try {
                val parsed = JsonParser.parseString(text)
                if (!parsed.isJsonObject) return null
                parsed.asJsonObject
            } catch (_: RuntimeException) {
                return null
            }
            val version = root.get("version")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: return null
            if (version != FORMAT_VERSION) return null
            val name = root.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: "torrhus"
            val graph = TikiTransitGraph(name)

            val nodesArr = root.get("nodes")?.takeIf { it.isJsonArray }?.asJsonArray
            if (nodesArr != null) {
                for (el in nodesArr) {
                    if (graph.nodeMap.size >= MAX_NODES) break
                    val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val id = o.get("id")?.asIntOrNull() ?: continue
                    val x = o.get("x")?.asDoubleOrNull() ?: continue
                    val y = o.get("y")?.asDoubleOrNull() ?: continue
                    val z = o.get("z")?.asDoubleOrNull() ?: continue
                    val kind = o.get("kind")?.asStringOrNull()?.let { runCatching { NodeKind.valueOf(it) }.getOrNull() } ?: NodeKind.JUNCTION
                    val tikiArr = o.get("tiki")?.takeIf { it.isJsonArray && it.asJsonArray.size() == 3 }?.asJsonArray
                    val hasTiki = tikiArr != null && tikiArr.all { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    val padRadius = o.get("padRadius")?.asDoubleOrNull()?.coerceIn(0.0, 16.0) ?: 0.0
                    val node = Node(
                        id = id,
                        x = x,
                        y = y,
                        z = z,
                        kind = kind,
                        tikiX = if (hasTiki) tikiArr[0].asInt else 0,
                        tikiY = if (hasTiki) tikiArr[1].asInt else 0,
                        tikiZ = if (hasTiki) tikiArr[2].asInt else 0,
                        hasTiki = hasTiki,
                        padRadius = padRadius,
                    )
                    graph.nodeMap[id] = node
                    if (id >= graph.nextNodeId) graph.nextNodeId = id + 1
                }
            }

            val edgesArr = root.get("edges")?.takeIf { it.isJsonArray }?.asJsonArray
            if (edgesArr != null) {
                for (el in edgesArr) {
                    if (graph.edgeMap.size >= MAX_EDGES) break
                    val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val id = o.get("id")?.asIntOrNull() ?: continue
                    val from = o.get("from")?.asIntOrNull() ?: continue
                    val to = o.get("to")?.asIntOrNull() ?: continue
                    if (from == to || !graph.nodeMap.containsKey(from) || !graph.nodeMap.containsKey(to)) continue
                    val kind = o.get("kind")?.asStringOrNull()?.let { runCatching { EdgeKind.valueOf(it) }.getOrNull() } ?: continue
                    val cost = (o.get("cost")?.asDoubleOrNull() ?: 1.0).coerceAtLeast(0.1)
                    val corridor = (o.get("corridor")?.asDoubleOrNull() ?: 2.0).coerceIn(1.0, 6.0)
                    val success = (o.get("success")?.asIntOrNull() ?: 1).coerceAtLeast(1)
                    val fail = (o.get("fail")?.asIntOrNull() ?: 0).coerceAtLeast(0)
                    val floorArr = o.get("floor")?.takeIf { it.isJsonArray && it.asJsonArray.size() == 3 }?.asJsonArray
                    val aimArr = o.get("aim")?.takeIf { it.isJsonArray && it.asJsonArray.size() == 3 }?.asJsonArray
                    val curve = ArrayList<CurveSample>()
                    val curveArr = o.get("curve")?.takeIf { it.isJsonArray }?.asJsonArray
                    if (curveArr != null) {
                        for (cel in curveArr) {
                            if (curve.size >= MAX_CURVE_POINTS) break
                            val co = cel.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                            val cx = co.get("x")?.asDoubleOrNull() ?: continue
                            val cy = co.get("y")?.asDoubleOrNull() ?: continue
                            val cz = co.get("z")?.asDoubleOrNull() ?: continue
                            val yaw = normalizeYaw(co.get("yaw")?.asDoubleOrNull()?.toFloat() ?: 0f)
                            val pitch = co.get("pitch")?.asDoubleOrNull()?.toFloat() ?: 0f
                            val dt = (co.get("dt")?.asLongOrNull() ?: 150L).coerceIn(20L, 2_000L)
                            curve.add(CurveSample(cx, cy, cz, yaw, pitch, dt))
                        }
                    }
                    val edge = Edge(
                        id = id,
                        fromId = from,
                        toId = to,
                        kind = kind,
                        costSeconds = cost,
                        targetFloorX = if (floorArr != null) floorArr[0].asIntOrNull() ?: 0 else 0,
                        targetFloorY = if (floorArr != null) floorArr[1].asIntOrNull() ?: 0 else 0,
                        targetFloorZ = if (floorArr != null) floorArr[2].asIntOrNull() ?: 0 else 0,
                        aimX = if (aimArr != null) aimArr[0].asDoubleOrNull() ?: 0.0 else 0.0,
                        aimY = if (aimArr != null) aimArr[1].asDoubleOrNull() ?: 0.0 else 0.0,
                        aimZ = if (aimArr != null) aimArr[2].asDoubleOrNull() ?: 0.0 else 0.0,
                        curve = curve,
                        corridorRadius = corridor,
                        successCount = success,
                        failCount = fail,
                    )
                    graph.edgeMap[id] = edge
                    graph.outgoing.getOrPut(from) { ArrayList() }.add(edge)
                    if (id >= graph.nextEdgeId) graph.nextEdgeId = id + 1
                }
            }
            return graph
        }

        private fun com.google.gson.JsonElement.asIntOrNull(): Int? =
            if (isJsonPrimitive && asJsonPrimitive.isNumber) runCatching { asInt }.getOrNull() else null

        private fun com.google.gson.JsonElement.asLongOrNull(): Long? =
            if (isJsonPrimitive && asJsonPrimitive.isNumber) runCatching { asLong }.getOrNull() else null

        private fun com.google.gson.JsonElement.asDoubleOrNull(): Double? =
            if (isJsonPrimitive && asJsonPrimitive.isNumber) runCatching { asDouble }.getOrNull()?.takeIf { it.isFinite() } else null

        private fun com.google.gson.JsonElement.asStringOrNull(): String? =
            if (isJsonPrimitive && asJsonPrimitive.isString) asString else null
    }
}

/**
 * Persistence store for Tiki transit route graphs under `<config>/geileraddons/tiki/routes/<name>.json`.
 * Keeps a single-session undo backup before recording modifies a route.
 */
object TikiRouteStore {
    private const val EXTENSION = ".json"
    private const val MAX_FILE_BYTES = 2_097_152L
    private val NAME_PATTERN = Regex("[a-z0-9_-]{1,32}")

    private val loaded = HashMap<String, TikiTransitGraph>()
    private var undoBackupName: String? = null
    private var undoBackupGraph: TikiTransitGraph? = null

    private fun directory(): Path = ModPaths.dir().resolve("tiki").resolve("routes")

    @JvmStatic
    fun clean(name: String?): String? {
        if (name == null) return null
        val lower = name.trim().lowercase(Locale.ROOT)
        return if (NAME_PATTERN.matches(lower)) lower else null
    }

    @JvmStatic
    fun names(): List<String> {
        val found = HashSet<String>(loaded.keys)
        try {
            if (Files.isDirectory(directory())) {
                Files.list(directory()).use { stream ->
                    stream.forEach { file ->
                        val fn = file.fileName.toString()
                        if (fn.endsWith(EXTENSION)) clean(fn.removeSuffix(EXTENSION))?.let { found.add(it) }
                    }
                }
            }
        } catch (_: IOException) {
            // Best-effort listing.
        }
        return found.sorted()
    }

    @JvmStatic
    fun get(name: String): TikiTransitGraph? {
        val key = clean(name) ?: return null
        loaded[key]?.let { return it }
        val file = directory().resolve(key + EXTENSION)
        if (!Files.isRegularFile(file)) return null
        return try {
            if (Files.size(file) > MAX_FILE_BYTES) return null
            val text = Files.readString(file, StandardCharsets.UTF_8)
            val parsed = TikiTransitGraph.fromJson(text) ?: return null
            loaded[key] = parsed
            parsed
        } catch (_: IOException) {
            null
        }
    }

    @JvmStatic
    fun getOrCreate(name: String): TikiTransitGraph? {
        val key = clean(name) ?: return null
        return get(key) ?: TikiTransitGraph(key).also { loaded[key] = it }
    }

    @JvmStatic
    fun snapshotForUndo(graph: TikiTransitGraph) {
        undoBackupName = graph.name
        undoBackupGraph = graph.copy()
    }

    @JvmStatic
    fun undo(): TikiTransitGraph? {
        val name = undoBackupName ?: return null
        val backup = undoBackupGraph ?: return null
        val current = getOrCreate(name) ?: return null
        current.replaceWith(backup)
        undoBackupName = null
        undoBackupGraph = null
        save(current)
        return current
    }

    @JvmStatic
    fun save(graph: TikiTransitGraph): Boolean {
        val key = clean(graph.name) ?: return false
        return try {
            val bytes = graph.toJson().toByteArray(StandardCharsets.UTF_8)
            if (bytes.size > MAX_FILE_BYTES) return false
            AtomicFiles.writeBytes(directory().resolve(key + EXTENSION), bytes)
            loaded[key] = graph
            true
        } catch (_: IOException) {
            false
        }
    }

    @JvmStatic
    fun clear(name: String): Boolean {
        val key = clean(name) ?: return false
        val graph = getOrCreate(key) ?: return false
        snapshotForUndo(graph)
        graph.clear()
        return save(graph)
    }
}
