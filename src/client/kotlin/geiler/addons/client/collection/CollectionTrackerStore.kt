package geiler.addons.client.collection

import geiler.addons.client.collections.FolderTree
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.location.Island
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.utility.ModPaths
import java.nio.file.Path

/** Saves trackers, their folders and their all-time totals to `config/geileraddons/collection-trackers.json`. */
object CollectionTrackerStore {
    class SavedTracker {
        @JvmField var id: Int = 0
        /** Nullable: Gson writes a hand-edited `null` straight in, and one bad tracker must not drop the others. */
        @JvmField var name: String? = "Tracker"
        @JvmField var folderId: String? = null
        @JvmField var enabled: Boolean = true
        @JvmField var items: MutableList<String> = ArrayList()
        @JvmField var islandFilter: Boolean = false
        @JvmField var islands: MutableList<String> = ArrayList()
        @JvmField var priceMode: String? = ProfitRules.INSTA_SELL
        @JvmField var view: String? = null
        /** Only read: files from before [view]. */
        @JvmField var showTotals: Boolean? = null
        @JvmField var rows: Float = 8f
        @JvmField var pauseSeconds: Float = 60f
        /** Hide After Idle; the name is from the old Idle Hide setting. */
        @JvmField var idleSeconds: Float = 120f
        @JvmField var icons: Boolean = true
        @JvmField var hidden: MutableList<String> = ArrayList()
        @JvmField var totalCounts: MutableMap<String, Long> = LinkedHashMap()
        @JvmField var totalActiveMs: Long = 0L
    }

    class Saved {
        @JvmField var folders: MutableList<FolderTree.Folder> = ArrayList()
        @JvmField var trackers: MutableList<SavedTracker> = ArrayList()
    }

    @JvmStatic
    fun toSaved(trackers: List<CollectionTracker>, folders: FolderTree): Saved = Saved().also { saved ->
        saved.folders.addAll(folders.folders())
        for (tracker in trackers) saved.trackers.add(SavedTracker().apply {
            id = tracker.id
            name = tracker.name.value()
            folderId = tracker.folderId
            enabled = tracker.enabled.value()
            items = ArrayList(tracker.items)
            islandFilter = tracker.islandFilter.value()
            islands = tracker.selectedIslands().map { it.name }.toMutableList()
            priceMode = tracker.common.price.value()
            view = tracker.common.view.value()
            rows = tracker.common.rows.value()
            pauseSeconds = tracker.common.pause.value()
            idleSeconds = tracker.common.hide.value()
            icons = tracker.common.icons.value()
            hidden = ArrayList(tracker.ledger.total.hidden)
            val bucket = tracker.ledger.total.buckets[CollectionTracker.BUCKET]
            totalCounts = LinkedHashMap(bucket?.items.orEmpty())
            totalActiveMs = bucket?.activeMs ?: 0L
        })
    }

    @JvmStatic
    fun fromSaved(saved: SavedTracker): CollectionTracker = CollectionTracker(saved.id, saved.name ?: "Tracker").also { t ->
        t.folderId = saved.folderId
        t.enabled.setValue(saved.enabled)
        saved.items?.forEach { if ((it as String?)?.isNotBlank() == true && it !in t.items && t.items.size < MAX_ITEMS) t.items.add(it) }
        t.islandFilter.setValue(saved.islandFilter)
        saved.islands?.forEach { name -> Island.values().firstOrNull { it.name == name }?.let { t.islands[it]?.setValue(true) } }
        // The old Lowest BIN and Bazaar-else-BIN modes become Insta Sell, which falls back to lowest BIN itself.
        t.common.price.setValue(saved.priceMode?.takeIf { it in ProfitRules.PRICE_MODES } ?: ProfitRules.INSTA_SELL)
        val view = saved.view ?: if (saved.showTotals == true) ProfitRules.TOTAL else ProfitRules.SESSION
        t.common.view.setValue(view.takeIf { it in ProfitRules.VIEWS } ?: ProfitRules.SESSION)
        t.common.rows.setValue(saved.rows)
        t.common.pause.setValue(saved.pauseSeconds)
        t.common.hide.setValue(saved.idleSeconds)
        t.common.icons.setValue(saved.icons)
        saved.hidden?.forEach { if ((it as String?) != null) t.ledger.total.hidden.add(it) }
        val bucket = t.ledger.total.bucket(CollectionTracker.BUCKET, "")
        saved.totalCounts?.forEach { (id, n) -> if ((n as Long?) != null && n > 0) bucket.items[id] = n }
        bucket.activeMs = maxOf(0L, saved.totalActiveMs)
    }

    @JvmStatic
    fun load(): Saved? = path()?.let { ClientJsonFile.read(it, Saved::class.java) }

    @JvmStatic
    fun json(saved: Saved): String = ClientJsonFile.GSON.toJson(saved)

    @JvmStatic
    fun write(json: String) {
        path()?.let { ClientJsonFile.writeAsync(it, json) }
    }

    private fun path(): Path? = ModPaths.fileOrNull("collection-trackers.json")

    const val MAX_ITEMS = 64
    const val MAX_TRACKERS = 64
}
