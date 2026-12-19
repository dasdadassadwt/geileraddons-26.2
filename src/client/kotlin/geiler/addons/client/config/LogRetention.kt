package geiler.addons.client.config

import geiler.addons.GeilerAddons
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Comparator

/** Keeps only the newest diagnostic session folders under `logs/geileraddons/`. */
object LogRetention {
    const val KEEP_SESSIONS = 3
    private val sessionName = Regex("""\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}-\d{3}(-\d+)?""")

    /** Session folder names to delete: the current session counts as one kept; names off the session pattern never match. */
    @JvmStatic
    fun staleSessions(names: List<String>, current: String?, keep: Int): List<String> {
        val others = names.filter { sessionName.matches(it) && it != current }.sortedDescending()
        return others.drop((keep - if (current != null) 1 else 0).coerceAtLeast(0))
    }

    /** Deletes stale session folders; call off the client thread. */
    @JvmStatic
    fun prune(root: Path, current: String?) {
        try {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return
            val names = Files.list(root).use { stream ->
                stream.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                    .map { it.fileName.toString() }.toList()
            }
            for (name in staleSessions(names, current, KEEP_SESSIONS)) {
                val folder = root.resolve(name)
                try {
                    Files.walk(folder).use { walk -> walk.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
                } catch (error: Exception) {
                    GeilerAddons.LOGGER.warn("Could not delete old log folder {}", name, error)
                }
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Could not prune old GeilerAddons logs", error)
        }
    }
}
