package geiler.addons.client.macros.tiki

import geiler.addons.client.tiki.TikiLobbyState
import kotlin.math.sqrt

/**
 * Pure decision layer that separates hunting known live Tikis ([Decision.Hunt]) from exploring unloaded parts of the
 * Torrhus map ([Decision.Explore]) and lobby hopping when density drops or repeated contention occurs ([Decision.LobbyHop]).
 *
 * Free of Minecraft dependencies so offline checks verify every decision branch directly.
 */
object TikiExplorer {
    sealed class Decision {
        data class Hunt(
            val targetNode: TikiTransitGraph.Node,
            val tikiCoord: IntArray,
            val route: TikiTransitGraph.RouteResult,
        ) : Decision()

        data class Explore(
            val targetNode: TikiTransitGraph.Node,
            val unseenCount: Int,
            val route: TikiTransitGraph.RouteResult,
        ) : Decision()

        data class LobbyHop(val reason: String) : Decision()

        data class Wait(val reason: String) : Decision()
    }

    private const val CLUSTER_RADIUS = 45.0

    /**
     * Chooses the next high-level action from the current graph node [fromNodeId]:
     * 1. Repeated player contention -> [Decision.LobbyHop].
     * 2. Explored lobby (no unseen spots, or exploration disabled) with `live <= hopMinTikis` -> [Decision.LobbyHop].
     * 3. Reachable known [TikiLobbyState.SpotStatus.LIVE] Tiki -> [Decision.Hunt] via shortest Dijkstra transit path.
     * 4. No reachable live Tiki, with [TikiLobbyState.SpotStatus.UNSEEN] spots remaining -> [Decision.Explore] toward
     *    the best reachable unseen cluster so chunks load along the route.
     * 5. Nothing reachable -> [Decision.LobbyHop] (if enabled) or [Decision.Wait].
     */
    @JvmStatic
    fun decide(
        lobby: TikiLobbyState,
        graph: TikiTransitGraph,
        fromNodeId: Int,
        hopMinTikis: Int,
        exploreUnloaded: Boolean,
        lobbyHopEnabled: Boolean,
        forceContentionHop: Boolean,
    ): Decision {
        if (forceContentionHop && lobbyHopEnabled) {
            return Decision.LobbyHop("repeated player contention")
        }

        val liveSpots = lobby.liveSpots()
        val unseenSpots = lobby.unseenSpots()
        val fullyExplored = !exploreUnloaded || unseenSpots.isEmpty()

        // Once the lobby is explored and remaining live Tikis are at/below the density threshold, hop immediately.
        if (lobbyHopEnabled && fullyExplored && liveSpots.size <= hopMinTikis.coerceAtLeast(0)) {
            return Decision.LobbyHop("low density (${liveSpots.size} live <= $hopMinTikis)")
        }

        // Priority 1: HUNT a known LIVE, uncontested Tiki reachable on the transit graph.
        if (liveSpots.isNotEmpty()) {
            val liveNodeIds = HashSet<Int>(liveSpots.size * 2)
            for (coord in liveSpots) {
                graph.nodeForTiki(coord[0], coord[1], coord[2])?.let { liveNodeIds.add(it.id) }
            }
            if (liveNodeIds.isNotEmpty()) {
                val best = graph.shortestToAny(fromNodeId, liveNodeIds)
                if (best != null) {
                    val t = best.targetNode
                    return Decision.Hunt(t, intArrayOf(t.tikiX, t.tikiY, t.tikiZ), best)
                }
            }
        }

        // Priority 2 (separate mode): EXPLORE toward unloaded / UNSEEN Tiki clusters.
        if (exploreUnloaded && unseenSpots.isNotEmpty()) {
            val distances = graph.allDistancesFrom(fromNodeId)
            val candidateIds = LinkedHashSet<Int>()
            for (coord in unseenSpots) {
                val bound = graph.nodeForTiki(coord[0], coord[1], coord[2])
                if (bound != null && bound.id != fromNodeId && distances.containsKey(bound.id)) {
                    candidateIds.add(bound.id)
                } else {
                    // Fallback: route to the nearest reachable graph node in the direction of this unseen spot.
                    val nearest = graph.nearestNode(coord[0] + 0.5, coord[1] + 1.0, coord[2] + 0.5, 48.0)
                    if (nearest != null && nearest.id != fromNodeId && distances.containsKey(nearest.id)) {
                        candidateIds.add(nearest.id)
                    }
                }
            }

            var bestNode: TikiTransitGraph.Node? = null
            var bestScore = Double.POSITIVE_INFINITY
            for (nodeId in candidateIds) {
                val node = graph.node(nodeId) ?: continue
                val dist = distances[nodeId] ?: continue
                val clusterSize = countUnseenNear(node, unseenSpots, CLUSTER_RADIUS)
                val score = dist / (1.0 + clusterSize * 0.35)
                if (score < bestScore) {
                    bestScore = score
                    bestNode = node
                }
            }
            if (bestNode != null) {
                val route = graph.shortestPath(fromNodeId, bestNode.id)
                if (route != null) {
                    return Decision.Explore(bestNode, unseenSpots.size, route)
                }
            }
        }

        return if (lobbyHopEnabled) {
            Decision.LobbyHop("no reachable live or unseen Tikis (live=${liveSpots.size} unseen=${unseenSpots.size})")
        } else {
            Decision.Wait("waiting for Tiki respawns (live=${liveSpots.size} unseen=${unseenSpots.size})")
        }
    }

    private fun countUnseenNear(node: TikiTransitGraph.Node, unseen: List<IntArray>, radius: Double): Int {
        val rSq = radius * radius
        var count = 0
        for (coord in unseen) {
            val dx = node.x - (coord[0] + 0.5)
            val dy = node.y - (coord[1] + 1.0)
            val dz = node.z - (coord[2] + 0.5)
            if (dx * dx + dy * dy + dz * dz <= rSq) count++
        }
        return count
    }
}

/**
 * Rolling-window counter for player-contention events (another player actively hunting the same Tiki spot).
 * Returns true once [threshold] events occur within [windowMs], signaling a lobby hop.
 */
class TikiContentionTracker {
    private val timestamps = ArrayDeque<Long>()

    fun record(nowMs: Long, windowMs: Long, threshold: Int): Boolean {
        trim(nowMs, windowMs)
        timestamps.addLast(nowMs)
        return timestamps.size >= threshold.coerceAtLeast(1)
    }

    fun count(nowMs: Long, windowMs: Long): Int {
        trim(nowMs, windowMs)
        return timestamps.size
    }

    fun clear() {
        timestamps.clear()
    }

    private fun trim(nowMs: Long, windowMs: Long) {
        val cutoff = nowMs - windowMs.coerceAtLeast(1_000L)
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
    }
}
