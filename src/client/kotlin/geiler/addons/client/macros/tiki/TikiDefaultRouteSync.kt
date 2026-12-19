package geiler.addons.client.macros.tiki

import geiler.addons.GeilerAddons
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.HttpFetch
import geiler.addons.client.utility.ModPaths
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Duration

/** Pure check for the downloaded default route: the graph parses and every pair uses edges of that graph. */
object TikiDefaultRouteSyncLogic {
    @JvmStatic
    fun valid(graphText: String?, pairsText: String?): Boolean {
        val graph = TikiTransitGraph.fromJson(graphText) ?: return false
        if (pairsText.isNullOrBlank() || !pairsText.trimStart().startsWith("{")) return false
        val pairs = TikiPairRoutes.parse(pairsText)
        return pairs.values.all { ids -> ids.all { graph.edge(it) != null } }
    }
}

/**
 * Downloads the default Tiki route (graph and trained pairs) from the public GitHub repository once, on the first
 * game start without a `default` route on disk. After that the saved files are the route; nothing is fetched again.
 */
object TikiDefaultRouteSync {
    private const val BASE_URL = "https://raw.githubusercontent.com/dasdadassadwt/geileraddons-26.2/main/tiki"
    private const val MAX_BYTES = 2 * 1024 * 1024

    @JvmStatic
    fun startOnce() {
        val route = TikiRouteStore.DEFAULT_ROUTE
        val dir = ModPaths.dir().resolve("tiki").resolve("routes")
        if (Files.exists(dir.resolve("$route.json"))) return
        val worker = Thread({
            try {
                val timeout = Duration.ofSeconds(30)
                val graph = HttpFetch.getString("$BASE_URL/$route.json", timeout, MAX_BYTES, followRedirects = true)
                val pairs = HttpFetch.getString("$BASE_URL/$route.pairs.json", timeout, MAX_BYTES, followRedirects = true)
                if (!TikiDefaultRouteSyncLogic.valid(graph, pairs)) {
                    GeilerAddons.LOGGER.warn("Default Tiki route download skipped: missing or invalid")
                    return@Thread
                }
                // Pairs first: the graph file is what marks the download as done.
                AtomicFiles.writeBytes(dir.resolve("$route.pairs.json"), pairs!!.toByteArray(StandardCharsets.UTF_8))
                AtomicFiles.writeBytes(dir.resolve("$route.json"), graph!!.toByteArray(StandardCharsets.UTF_8))
                ClientThread.run { TikiPairRoutes.forget(route) }
            } catch (error: Exception) {
                GeilerAddons.LOGGER.warn("Default Tiki route download failed", error)
            }
        }, "GeilerAddons tiki route download")
        worker.isDaemon = true
        worker.start()
    }
}
