package geiler.addons.client.crimson

import com.google.gson.JsonObject
import geiler.addons.client.mining.GlaciteGraph
import geiler.addons.client.profit.DropLists

/**
 * The Crimson Isle walking graph (SkyHanni-REPO `island_graphs/CRIMSON_ISLE`, MIT), downloaded and cached like the
 * other repo lists. Client thread only.
 */
object CrimsonGraph {
    private var source: JsonObject? = null
    private var graph: GlaciteGraph? = null

    /** Null until the file has loaded; asking starts the load. */
    fun get(): GlaciteGraph? {
        // shortcut: the file is about 900 KB and the shared cache reads at most 1 MiB; raise that bound if it grows.
        val json = DropLists.get("island_graphs/CRIMSON_ISLE") ?: return graph
        if (json !== source) {
            source = json
            graph = runCatching { GlaciteGraph.parse(json) }.getOrNull()
        }
        return graph
    }

    /** Walkable nodes from near [x],[y],[z] to [to], or null when the graph is not loaded or they are not connected. */
    fun route(x: Double, y: Double, z: Double, to: GlaciteGraph.Node, blocked: Set<Int> = emptySet()): GlaciteGraph.Path? {
        val map = get() ?: return null
        val from = map.nearest(x, y, z) ?: return null
        return map.shortest(from, to, blocked)
    }
}
