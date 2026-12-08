package geiler.addons.client.macros.tiki

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import net.fabricmc.loader.api.FabricLoader
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Minecraft-free rules that decide which saved pair routes are broken and need a guided re-train. */
object TikiPairFixLogic {
    enum class Reason { NO_ROUTE, LONG_WALK, THROUGH_TIKI, DETOUR, SLOW }

    const val DETOUR_RATIO = 1.8
    const val SLOW_FACTOR = 3.0
    const val SLOW_MAX_SECONDS = 10.0

    /** 0 = under 25 m, 1 = 25 to 60 m, 2 = over 60 m. */
    @JvmStatic
    fun bucketOf(distance: Double): Int = if (distance < 25.0) 0 else if (distance <= 60.0) 1 else 2

    @JvmStatic
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    /** Median seconds of each distance bucket; null for an empty bucket. */
    @JvmStatic
    fun bucketMedians(distances: List<Double>, seconds: List<Double>): List<Double?> {
        val groups = List(3) { ArrayList<Double>() }
        for (i in 0 until minOf(distances.size, seconds.size)) groups[bucketOf(distances[i])].add(seconds[i])
        return groups.map { median(it) }
    }

    /**
     * First reason a saved route of [edgeIds] to [toNodeId] is broken, or null when it is fine. [straight] is the 3D
     * distance between the pair's Tikis, [seconds] the time the pair took and [bucketMedian] the median time of its
     * distance bucket.
     */
    @JvmStatic
    fun flag(
        graph: TikiTransitGraph,
        edgeIds: List<Int>?,
        toNodeId: Int,
        straight: Double,
        seconds: Double?,
        bucketMedian: Double?,
    ): Reason? {
        if (edgeIds.isNullOrEmpty()) return Reason.NO_ROUTE
        var path = 0.0
        var longWalk = false
        var through = false
        for ((i, id) in edgeIds.withIndex()) {
            val e = graph.edge(id) ?: return Reason.NO_ROUTE
            val a = graph.node(e.fromId) ?: return Reason.NO_ROUTE
            val b = graph.node(e.toId) ?: return Reason.NO_ROUTE
            val d = a.distanceTo(b.x, b.y, b.z)
            path += d
            if (e.kind == TikiTransitGraph.EdgeKind.WALK &&
                (d > TikiTransitGraph.MAX_WALK_BLOCKS || !TikiPairRoutesLogic.isWalkSpeedPlausible(d, e.costSeconds))
            ) {
                longWalk = true
            }
            if (i != edgeIds.lastIndex && b.kind == TikiTransitGraph.NodeKind.TIKI_SPOT && b.id != toNodeId) through = true
        }
        if (longWalk) return Reason.LONG_WALK
        if (through) return Reason.THROUGH_TIKI
        if (straight >= 1.0 && path > straight * DETOUR_RATIO) return Reason.DETOUR
        if (seconds != null && (seconds > SLOW_MAX_SECONDS || (bucketMedian != null && seconds > bucketMedian * SLOW_FACTOR))) {
            return Reason.SLOW
        }
        return null
    }

    /** `train_pair_saved ... pair=<key> ms=<n>` lines to key -> seconds; later lines win. */
    @JvmStatic
    fun parsePairSeconds(lines: Iterable<String>): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (line in lines) {
            val at = line.indexOf("train_pair_saved")
            if (at < 0) continue
            val pair = Regex("pair=(\\S+)").find(line, at)?.groupValues?.get(1) ?: continue
            val ms = Regex("ms=(\\d+)").find(line, at)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            out[pair] = ms / 1000.0
        }
        return out
    }
}

/** `<route>.pairmeta.json`: `{ key: { ms: n } }` with how long the last training of each pair took. */
object TikiPairMeta {
    private fun file(route: String): Path = ModPaths.dir().resolve("tiki").resolve("routes").resolve("$route.pairmeta.json")

    @JvmStatic
    fun load(route: String): Map<String, Long> {
        val out = HashMap<String, Long>()
        val f = file(route)
        if (!Files.isRegularFile(f)) return out
        try {
            for ((key, el) in JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).asJsonObject.entrySet()) {
                el.asJsonObject.get("ms")?.asLong?.let { out[key] = it }
            }
        } catch (_: RuntimeException) {
        } catch (_: IOException) {
        }
        return out
    }

    @JvmStatic
    fun record(route: String, key: String, ms: Long) {
        try {
            val all = HashMap(load(route))
            all[key] = ms
            val obj = JsonObject()
            for ((k, v) in all) obj.add(k, JsonObject().also { it.addProperty("ms", v) })
            AtomicFiles.writeBytes(file(route), obj.toString().toByteArray(StandardCharsets.UTF_8))
        } catch (_: IOException) {
            // Best-effort persistence.
        }
    }
}

/** Finds the broken pairs of a route from its graph, saved pair routes and recorded durations. */
object TikiPairFix {
    data class Flagged(val key: String, val reason: TikiPairFixLogic.Reason)

    /** Newest sessions first; bounded so a long log history stays cheap. */
    private const val MAX_LOG_SESSIONS = 6
    private const val MAX_LOG_BYTES = 16L * 1024 * 1024

    private fun logSeconds(): Map<String, Double> {
        val root = FabricLoader.getInstance().gameDir.resolve("logs").resolve("geileraddons")
        val out = HashMap<String, Double>()
        try {
            if (!Files.isDirectory(root)) return out
            val sessions = Files.list(root).use { s -> s.filter { Files.isDirectory(it) }.sorted(Comparator.reverseOrder()).limit(MAX_LOG_SESSIONS.toLong()).toList() }
            // Oldest first so a newer training of the same pair overrides an older one.
            for (dir in sessions.reversed()) {
                val log = dir.resolve("Hunting").resolve("Tiki_Recorder.log")
                if (!Files.isRegularFile(log) || Files.size(log) > MAX_LOG_BYTES) continue
                out.putAll(TikiPairFixLogic.parsePairSeconds(Files.readAllLines(log, StandardCharsets.UTF_8)))
            }
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
        }
        return out
    }

    /** Read-only: every completed pair of [route] that [TikiPairFixLogic.flag] rejects. */
    @JvmStatic
    fun scan(route: String, graph: TikiTransitGraph): List<Flagged> {
        class Item(val key: String, val from: TikiTransitGraph.Node?, val to: TikiTransitGraph.Node?, val ids: List<Int>?, val straight: Double, var seconds: Double?)
        val meta = TikiPairMeta.load(route)
        val logs = lazy { logSeconds() }
        val items = ArrayList<Item>()
        for (key in TikiPairRoutes.completedKeys(route, forceReload = true)) {
            val parsed = TikiPairRoutesLogic.parseKey(key) ?: continue
            val to = graph.nodeForTiki(parsed.to[0], parsed.to[1], parsed.to[2])
            val from = if (parsed.from == null) TikiPairRoutesLogic.findSpawnNode(graph) else graph.nodeForTiki(parsed.from[0], parsed.from[1], parsed.from[2])
            var ids: List<Int>? = null
            if (from != null && to != null) {
                val saved = TikiPairRoutes.saved(route, key)
                ids = if (saved != null && TikiPairRoutesLogic.isChain(graph, saved, from.id, to.id)) {
                    saved
                } else {
                    TikiPairRoutesLogic.deriveRoute(graph, from.id, to.id)?.edges?.map { it.id }
                }
            }
            val fx = parsed.from?.get(0)?.toDouble() ?: TorrhusSpawn.X
            val fy = parsed.from?.get(1)?.toDouble() ?: TorrhusSpawn.Y
            val fz = parsed.from?.get(2)?.toDouble() ?: TorrhusSpawn.Z
            val straight = Math.sqrt(
                (parsed.to[0] - fx) * (parsed.to[0] - fx) + (parsed.to[1] - fy) * (parsed.to[1] - fy) + (parsed.to[2] - fz) * (parsed.to[2] - fz),
            )
            // Duration: pairmeta, then old logs, last the summed edge cost of the route.
            var seconds: Double? = meta[key]?.let { it / 1000.0 } ?: logs.value[key]
            if (seconds == null && ids != null) seconds = ids.sumOf { graph.edge(it)?.effectiveCost() ?: 0.0 }
            items.add(Item(key, from, to, ids, straight, seconds))
        }
        val medians = TikiPairFixLogic.bucketMedians(
            items.filter { it.seconds != null }.map { it.straight },
            items.mapNotNull { it.seconds },
        )
        val out = ArrayList<Flagged>()
        for (item in items) {
            val to = item.to
            val from = item.from
            val reason = if (to == null || from == null) {
                TikiPairFixLogic.Reason.NO_ROUTE
            } else {
                TikiPairFixLogic.flag(graph, item.ids, to.id, item.straight, item.seconds, medians[TikiPairFixLogic.bucketOf(item.straight)])
            }
            if (reason != null) out.add(Flagged(item.key, reason))
        }
        return out
    }

    @JvmStatic
    fun reasonCounts(flagged: List<Flagged>): String =
        flagged.groupingBy { it.reason }.eachCount().entries.joinToString(" ") { "${it.key.name.lowercase(java.util.Locale.ROOT)}=${it.value}" }
}
