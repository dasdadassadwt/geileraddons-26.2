package geiler.addons.client.module.impl

import geiler.addons.client.hunting.AttributeShards
import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitImports
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.util.EnumMap

/**
 * Hunting Profit Tracker: the shards of every hunting method, one list per `/ga hunting` group (or mob). By default
 * only shards in that list count; "Shards" can count all of them, and the island filter limits where.
 */
class HuntingProfitTrackerModule private constructor(private val s: Settings) : ProfitTrackerModule(
    "Hunting Profit Tracker",
    "Shards from every hunting method with their value, mobs and shards per hour, per hunting group.",
    Category.HUNTING,
    "hunting",
    "hunting_profit",
    ProfitSettings(),
    listOf<Setting>(s.shards, s.islandFilter) + s.islands.values,
) {
    private var skipped = 0

    override val fallbackTitle: String = "Hunting"

    override fun isSettingVisible(setting: Setting): Boolean =
        if (setting in s.islands.values) s.islandFilter.value() != FILTER_OFF else true

    private fun islandAllowed(): Boolean {
        val selected = s.islands[HypixelModApi.currentIsland()]?.value() == true
        return when (s.islandFilter.value()) {
            FILTER_ONLY -> selected
            FILTER_IGNORE -> !selected
            else -> true
        }
    }

    override fun wantsGains(): Boolean = isEnabled() && islandAllowed()

    /** The `/ga hunting` entry of a shard id, or null when it is not in the list. */
    private fun method(bazaarId: String?): HuntingProfitRules.MethodRef? {
        val methods = HuntingMethodsModule.INSTANCE
        return HuntingProfitRules.methodOf(bazaarId, methods.methodList(), methods.groupList())
    }

    private fun title(ref: HuntingProfitRules.MethodRef): String = "${ref.name.take(32)} Hunting"

    override fun onGain(gain: ItemGainFeed.Gain) {
        val shard = gain.shard ?: return
        val ref = method(ProfitItems.shardBazaarId(gain.id))
        if (ref == null && s.shards.value() == ONLY_LISTED) {
            skipped++
            diagnostics.event("SKIP shard=${shard.shard.take(32)} amount=${gain.amount} reason=not_in_hunting_list")
            return
        }
        val bucket = ref?.key ?: UNLISTED
        val name = ref?.let(::title) ?: fallbackTitle
        record(bucket, name, gain.id, gain.amount, "shard")
        count(bucket, name, "shards", gain.amount.toDouble())
        count(bucket, name, "mobs")
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> = listOf(
        "§7Mobs: ${rated(bucket.counter("mobs"), activeMs)}",
        "§7Shards: ${rated(bucket.counter("shards"), activeMs)}",
    )

    override fun importOld(data: ProfitRules.Data): Boolean {
        val path = ModPaths.fileOrNull(OLD_FILE) ?: return false
        val result = ClientJsonFile.readResult(path, HuntingProfitRules.TotalTime::class.java)
        val old = result.value ?: return !result.exists
        val catalog = AttributeShards.catalog() ?: return false
        ProfitImports.hunting(data, old, { shard ->
            val ref = method(catalog.bazaarByDisplayKey[HuntingProfitRules.key(shard)])
            if (ref == null) ProfitImports.Target(UNLISTED, fallbackTitle) else ProfitImports.Target(ref.key, title(ref))
        }, ProfitItems::shardId)
        return true
    }

    override fun diagnosticState(): String = "shards=${s.shards.value()} filter=${s.islandFilter.value()} skipped=$skipped"

    private class Settings {
        val shards = ChoiceSetting("Shards", ONLY_LISTED, ONLY_LISTED, ALL)
        val islandFilter = ChoiceSetting("Island Filter", FILTER_OFF, FILTER_OFF, FILTER_ONLY, FILTER_IGNORE)
        val islands = EnumMap<Island, BooleanSetting>(Island::class.java).apply {
            for (island in Island.values()) if (island.selectable()) put(island, BooleanSetting(island.label(), false))
        }
    }

    companion object {
        private const val ONLY_LISTED = "Only Listed"
        private const val ALL = "All"
        private const val FILTER_OFF = "Off"
        private const val FILTER_ONLY = "Only Selected"
        private const val FILTER_IGNORE = "Ignore Selected"
        private const val UNLISTED = "hunting"
        private const val OLD_FILE = "hunting-profit-total.json"

        @JvmField
        val INSTANCE = HuntingProfitTrackerModule(Settings())

    }
}
