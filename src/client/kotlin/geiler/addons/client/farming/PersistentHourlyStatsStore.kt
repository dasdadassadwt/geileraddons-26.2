package geiler.addons.client.farming

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths

/** The pest lifetime total saved before the shared profit panel; read once by the Farming Profit Tracker's import. */
object PersistentHourlyStatsStore {
    private const val PESTS_FILE = "pest-hourly-stats.json"

    @JvmStatic
    fun loadPests(): Snapshot {
        val root = ModPaths.dirOrNull() ?: return Snapshot()
        val loaded = ClientJsonFile.readResult(root.resolve(PESTS_FILE), Snapshot::class.java).value ?: return Snapshot()
        loaded.kills = maxOf(0, loaded.kills)
        loaded.activeNanos = maxOf(0L, loaded.activeNanos)
        return loaded
    }

    /** Public fields and a no-argument constructor keep the JSON schema simple and bounded. */
    class Snapshot {
        @JvmField
        var kills: Int = 0

        @JvmField
        var activeNanos: Long = 0L
    }
}
