package geiler.addons.client.profit

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.file.Path

/** One saved tracker file (a total is `profit-<key>.json`). A file that cannot be read is never overwritten. */
class ProfitStore<T : Any>(private val file: String, private val type: Class<T>, private val empty: () -> T) {
    var failed = false
        private set
    private var savedChanges = 0L
    private var lastSaveMs = 0L

    fun load(): T {
        val path = path() ?: return empty()
        val result = ClientJsonFile.readResult(path, type)
        failed = result.exists && !result.valid()
        return result.value ?: empty()
    }

    /** Saves [value] when [changes] moved; unforced saves are at most one per minute. */
    fun save(value: T, changes: Long, nowMs: Long, force: Boolean) {
        if (failed || changes == savedChanges) return
        if (!force && nowMs - lastSaveMs < SAVE_MS) return
        val path = path() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(value))
        savedChanges = changes
        lastSaveMs = nowMs
    }

    private fun path(): Path? = ModPaths.fileOrNull(file)

    companion object {
        private const val SAVE_MS = 60_000L
    }
}
