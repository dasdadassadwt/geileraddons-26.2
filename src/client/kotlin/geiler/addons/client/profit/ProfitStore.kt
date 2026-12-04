package geiler.addons.client.profit

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.file.Path

/** One tracker's saved total, `profit-<key>.json`. A file that cannot be read is never overwritten. */
class ProfitStore(private val key: String) {
    var failed = false
        private set
    private var savedChanges = 0L
    private var lastSaveMs = 0L

    fun load(): ProfitRules.Data {
        val path = path() ?: return ProfitRules.Data()
        val result = ClientJsonFile.readResult(path, ProfitRules.Data::class.java)
        failed = result.exists && !result.valid()
        return result.value ?: ProfitRules.Data()
    }

    /** Saves when something changed; unforced saves are at most one per minute. */
    fun save(ledger: ProfitRules.Ledger, nowMs: Long, force: Boolean) {
        if (failed || ledger.changes == savedChanges) return
        if (!force && nowMs - lastSaveMs < SAVE_MS) return
        val path = path() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(ledger.total))
        savedChanges = ledger.changes
        lastSaveMs = nowMs
    }

    private fun path(): Path? = ModPaths.fileOrNull("profit-$key.json")

    companion object {
        private const val SAVE_MS = 60_000L
    }
}
