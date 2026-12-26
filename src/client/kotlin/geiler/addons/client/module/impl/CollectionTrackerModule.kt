package geiler.addons.client.module.impl

import geiler.addons.client.collection.CollectionTracker
import geiler.addons.client.collection.CollectionTrackerStore
import geiler.addons.client.collections.FolderTree
import geiler.addons.client.gui.FolderManagerScreen
import geiler.addons.client.gui.ItemPickerScreen
import geiler.addons.client.hud.HudManager
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitHud
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitPanelSource
import geiler.addons.client.profit.ProfitRules
import net.minecraft.client.Minecraft
import java.util.Collections
import java.util.function.BiConsumer
import java.util.function.Supplier

/**
 * Multi-instance collection tracker. Each tracker counts its items from the shared [ItemGainFeed]: the sack summary
 * rows and items appearing in the player's own inventory. Each one is a profit panel like the profit trackers'.
 */
class CollectionTrackerModule private constructor(private val s: Settings) : Module(
    "Collection Tracker",
    "Counts chosen items from sacks and your inventory, with session and total profit, one panel per tracker.",
    Category.MISCELLANEOUS,
    false,
    s.create, s.folders, s.resetSessions,
), ItemGainFeed.Consumer {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)
    private val trackers = ArrayList<CollectionTracker>()
    private val folders = FolderTree()
    private val huds = HashMap<Int, ProfitHud>()
    private var loaded = false
    private var nextId = 1
    private var lastSavedJson: String? = null
    private var tickCount = 0L

    /** Gains counted since the module was enabled, for the status line. */
    private var counted = 0

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val saved = CollectionTrackerStore.load() ?: return
        folders.restore(saved.folders)
        for (entry in saved.trackers.take(CollectionTrackerStore.MAX_TRACKERS)) {
            if (trackers.any { it.id == entry.id }) continue
            add(CollectionTrackerStore.fromSaved(entry))
        }
        nextId = (trackers.maxOfOrNull { it.id } ?: 0) + 1
        lastSavedJson = CollectionTrackerStore.json(CollectionTrackerStore.toSaved(trackers, folders))
    }

    private fun add(tracker: CollectionTracker) {
        trackers.add(tracker)
        val hud = huds.getOrPut(tracker.id) { ProfitHud(Panel(tracker.id), "collection_tracker_${tracker.id}") }
        HudManager.register(hud, 0.02f, 0.3f)
    }

    private fun create() {
        ensureLoaded()
        if (trackers.size >= CollectionTrackerStore.MAX_TRACKERS) return
        add(CollectionTracker(nextId++, "Tracker ${trackers.size + 1}"))
        saveNow()
    }

    private fun delete(tracker: CollectionTracker) {
        trackers.remove(tracker)
        saveNow()
    }

    fun trackers(): List<CollectionTracker> {
        ensureLoaded()
        return Collections.unmodifiableList(trackers)
    }

    override fun groups(): List<SettingGroup> {
        ensureLoaded()
        val groups = ArrayList<SettingGroup>()
        groups.add(SettingGroup(null, s.create, s.folders, s.resetSessions))
        val library = ArrayList<SettingGroup>()
        for (folder in folders.childrenOf(null)) library.add(folderGroup(folder))
        for (tracker in trackers) if (!folders.contains(tracker.folderId)) library.add(trackerGroup(tracker))
        groups.add(SettingGroup("Trackers", null, false, emptyList(), library, false, "collection-trackers"))
        return groups
    }

    private fun folderGroup(folder: FolderTree.Folder): SettingGroup {
        val children = ArrayList<SettingGroup>()
        for (child in folders.childrenOf(folder.id)) children.add(folderGroup(child))
        for (tracker in trackers) if (tracker.folderId == folder.id) children.add(trackerGroup(tracker))
        return SettingGroup(folder.name, null, false, emptyList(), children, false, "collection-folder:${folder.id}")
    }

    private fun trackerGroup(t: CollectionTracker): SettingGroup {
        val items = ModuleAction("Add Items (${t.items.size})", "Search the item list and tick the items this tracker counts.",
            Runnable { openPicker(t) })
        val resetSession = ModuleAction("Reset Session", "Clear this tracker's session counts and time.",
            Runnable { t.ledger.resetAllSessions() })
        val resetTotal = ModuleAction("Reset Totals", "Clear this tracker's all-time counts, time and hidden rows.", Runnable {
            t.ledger.resetTotal()
            saveNow()
        })
        val delete = ModuleAction("Delete Tracker", "Remove this tracker and its totals.", Runnable { delete(t) })
        val group = SettingGroup("${t.name.value()} (${t.items.size} items)", t.enabled, t.name, items,
            *t.common.all().toTypedArray(), resetSession, resetTotal, delete)
        val islands = SettingGroup("Islands", t.islandFilter, true, t.islands.values.toList<Setting>(), emptyList())
            .keyed("collection-islands:${t.id}")
        return group.containing(islands).keyed("collection-tracker:${t.id}")
    }

    override fun settingTooltip(setting: Setting): String? = when (setting.name()) {
        "Island Filter" -> "Only count and show on the ticked islands. Off: every island."
        else -> null
    }

    private fun openPicker(t: CollectionTracker) {
        val mc = Minecraft.getInstance()
        mc.gui.setScreen(ItemPickerScreen(mc.gui.screen(), "Items for ${t.name.value()}", t.items,
            CollectionTrackerStore.MAX_ITEMS) { picked ->
            t.items.clear()
            t.items.addAll(picked)
            diagnostics.event("ITEMS_SET tracker=${t.id} count=${picked.size}")
            saveNow()
        })
    }

    private fun openFolders() {
        ensureLoaded()
        val mc = Minecraft.getInstance()
        mc.gui.setScreen(FolderManagerScreen(mc.gui.screen(), "Collection Trackers", folders,
            Supplier { trackers.map { FolderManagerScreen.Entry(it.id.toString(), it.name.value(), it.folderId) } },
            BiConsumer { entryId, folderId -> trackers.firstOrNull { it.id.toString() == entryId }?.folderId = folderId },
            Runnable { saveNow() }))
    }

    private fun resetAllSessions() {
        trackers.forEach { it.ledger.resetAllSessions() }
    }

    override fun onEnable() {
        ensureLoaded()
        counted = 0
        diagnostics.enable("trackers=${trackers.size} enabled=${trackers.count { it.enabled.value() }}")
    }

    private var lastWanted = false

    override fun onDisable() {
        saveIfChanged()
        lastWanted = false
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        lastWanted = false
    }

    fun tick() {
        if (!isEnabled()) return
        ensureLoaded()
        diagnostics.advance()
        tickCount++
        val now = System.currentTimeMillis()
        val island = HypixelModApi.currentIsland()
        lastWanted = trackers.any { it.enabled.value() && it.items.isNotEmpty() && it.allowedOn(island) }
        for (tracker in trackers) {
            tracker.ledger.pauseMs = tracker.common.pause.intValue() * 1000L
            if (!tracker.shown(island, now)) continue
            val shards = ProfitItems.wantsShardPrices(tracker.items)
            if (shards.isNotEmpty()) ShardPriceFeed.tick(now, true, ShardPriceFeed.extraWanted(shards))
        }
        if (tickCount % SAVE_CHECK_TICKS == 0L) saveIfChanged()
        diagnostics.statusOnChange(200L) {
            "island=$island trackers=${trackers.size} shown=${trackers.count { it.shown(island, now) }} " +
                "wanted=$lastWanted counted=$counted sackUnresolved=${ItemGainFeed.unresolved} " +
                "itemList=${ItemListRepository.compiled != null}"
        }
    }

    override fun wantsGains(): Boolean = isEnabled() && lastWanted

    override fun onGain(gain: ItemGainFeed.Gain) {
        if (gain.source != ItemGainFeed.Source.INVENTORY && gain.source != ItemGainFeed.Source.SACK) return
        dispatch(gain.id, gain.amount, System.currentTimeMillis(), gain.source == ItemGainFeed.Source.SACK)
    }

    private fun dispatch(id: String, amount: Long, now: Long, sack: Boolean) {
        val island = HypixelModApi.currentIsland()
        for (tracker in trackers) {
            if (!tracker.enabled.value() || id !in tracker.items || !tracker.allowedOn(island)) continue
            if (!tracker.record(id, amount, now, sack)) continue
            counted++
            diagnostics.event("GAIN tracker=${tracker.id} item=$id amount=$amount island=$island")
        }
    }

    private fun saveIfChanged() {
        if (!loaded) return
        val json = CollectionTrackerStore.json(CollectionTrackerStore.toSaved(trackers, folders))
        if (json == lastSavedJson) return
        lastSavedJson = json
        CollectionTrackerStore.write(json)
    }

    private fun saveNow() = saveIfChanged()

    /** Called at game exit so the last totals reach disk. */
    fun persistNow() = saveIfChanged()

    /** True while any tracker's panel shows, so prices are asked for. */
    fun anyShown(nowMs: Long): Boolean {
        val island = HypixelModApi.currentIsland()
        return isEnabled() && trackers.any { it.shown(island, nowMs) }
    }

    /** One tracker's panel; looked up by id, as a deleted tracker's HUD stays registered. */
    private inner class Panel(private val trackerId: Int) : ProfitPanelSource {
        /** Stands in once the tracker is deleted. */
        private val gone = CollectionTracker(trackerId, "Tracker")
        private fun tracker(): CollectionTracker = trackers.firstOrNull { it.id == trackerId } ?: gone

        override val common get() = tracker().common
        override val ledger get() = tracker().ledger
        override val fallbackTitle: String get() = tracker().name.value()
        override fun hudName(): String = "Collection: ${tracker().name.value()}"
        override fun hudModule(): Module = this@CollectionTrackerModule
        override fun editorListed(): Boolean = tracker() !== gone
        override fun shown(nowMs: Long): Boolean = isEnabled() && tracker().shown(HypixelModApi.currentIsland(), nowMs)
        override fun panelBucket(view: String): ProfitRules.Bucket = tracker().bucket(view)
        override fun panelTitle(bucket: ProfitRules.Bucket): String = fallbackTitle
        override fun panelActiveMs(view: String, bucket: ProfitRules.Bucket, nowMs: Long): Long = tracker().activeMs(view, nowMs)
        override fun resetShownSession() = ledger.resetSession()
        override fun panelEvent(event: String) = diagnostics.event("tracker=$trackerId $event")
    }

    private class Settings {
        val create = ModuleAction("Create Tracker", "Add a new tracker; open it below to name it and add items.", Runnable { INSTANCE.create() })
        val folders = ModuleAction("Manage Folders", "Organize trackers into nested folders.", Runnable { INSTANCE.openFolders() })
        val resetSessions = ModuleAction("Reset All Sessions", "Clear every tracker's session counts and time.", Runnable { INSTANCE.resetAllSessions() })
    }

    companion object {
        private const val SAVE_CHECK_TICKS = 100L

        @JvmField
        val INSTANCE = CollectionTrackerModule(Settings())
    }
}
