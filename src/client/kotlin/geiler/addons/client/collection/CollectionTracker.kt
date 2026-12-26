package geiler.addons.client.collection

import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.module.TextSetting
import java.util.EnumMap

/** One Collection Tracker instance: its own name, items, islands, price and HUD settings, and its counts. */
class CollectionTracker(val id: Int, name: String) {
    val enabled = BooleanSetting("Tracker Enabled", true)
    val name = TextSetting("Tracker Name", "Rename Tracker", name, 40)
    /** The same settings and ledger as a profit tracker; the whole tracker is one bucket. */
    val common = ProfitSettings()
    val ledger = ProfitRules.Ledger(ProfitRules.Data())
    val islandFilter = BooleanSetting("Island Filter", false)
    val islands = EnumMap<Island, BooleanSetting>(Island::class.java).apply {
        for (island in Island.values()) if (island.selectable()) put(island, BooleanSetting(island.label(), false))
    }

    /** Tracked item ids (NEU ids, as the item list uses), in the order they were added. */
    val items = ArrayList<String>()
    var folderId: String? = null

    /** Allowed here: no island filter, or the current island is ticked. Never on an unknown island while filtered. */
    fun allowedOn(island: Island): Boolean =
        !islandFilter.value() || (island != Island.NONE && islands[island]?.value() == true)

    fun selectedIslands(): List<Island> = islands.filterValues { it.value() }.keys.toList()

    fun record(id: String, amount: Long, nowMs: Long, sack: Boolean): Boolean {
        ledger.pauseMs = common.pause.intValue() * 1000L
        return ledger.item(BUCKET, "", id, amount, nowMs, sack)
    }

    /** The panel, as for a profit tracker: after a gain, until idle for the hide time; a paused one stays. */
    fun shown(island: Island, nowMs: Long): Boolean =
        enabled.value() && items.isNotEmpty() && island != Island.NONE && allowedOn(island) && ledger.current != null &&
            (ledger.clock.paused || ledger.clock.idle(nowMs) < common.hide.intValue() * 1000L)

    /** [view]'s counts, only for the items ticked now. */
    fun bucket(view: String): ProfitRules.Bucket {
        val all = ledger.view(view).buckets[BUCKET] ?: return ProfitRules.Bucket()
        return ProfitRules.Bucket().also { shown ->
            for (id in items) all.items[id]?.let { shown.items[id] = it }
            shown.activeMs = all.activeMs
        }
    }

    fun activeMs(view: String, nowMs: Long): Long = ledger.activeMs(view, BUCKET, nowMs)

    companion object {
        const val BUCKET = "items"
    }
}
