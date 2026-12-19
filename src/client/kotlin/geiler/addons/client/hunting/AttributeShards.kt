package geiler.addons.client.hunting

import com.google.gson.JsonObject
import geiler.addons.client.profileviewer.PvConstants
import geiler.addons.client.utility.str
import java.util.Locale

/**
 * Single cached view of NEU's `constants/attribute_shards.json`, shared across hunting,
 * bazaar, and attribute-menu modules so each caller does not re-parse the JSON.
 */
object AttributeShards {
    class Entry(
        val shardId: String,
        val bazaarName: String,
        val displayName: String,
        val rarity: String,
        /** The NEU item id (`ATTRIBUTE_SHARD_X;1`), or the Bazaar name when the data has none. */
        val itemId: String = bazaarName,
        /** Alignment from NEU (`Combat`, `Water`, `Forest`), or empty when unknown. */
        val alignment: String = "",
    )

    class Catalog(
        val byShardId: Map<String, Entry>,
        val bazaarByShardId: Map<String, String>,
        val bazaarByDisplayKey: Map<String, String>,
        val bazaarByDisplayName: Map<String, String>,
        val levellingCosts: Map<String, List<Int>>,
        val byBazaarName: Map<String, Entry> = emptyMap(),
    )

    @Volatile private var cachedSource: JsonObject? = null
    @Volatile private var cachedCatalog: Catalog? = null

    /** Returns the cached catalog when `attribute_shards` is loaded, or null while still fetching. */
    @JvmStatic
    fun catalog(): Catalog? {
        val json = PvConstants.get("attribute_shards") ?: return null
        val existing = cachedCatalog
        if (existing != null && cachedSource === json) return existing
        val parsed = parse(json)
        cachedSource = json
        cachedCatalog = parsed
        return parsed
    }

    @JvmStatic
    fun parse(json: JsonObject): Catalog {
        val byShardId = HashMap<String, Entry>()
        val byBazaarName = HashMap<String, Entry>()
        val bazaarByShardId = HashMap<String, String>()
        val bazaarByDisplayKey = HashMap<String, String>()
        val bazaarByDisplayName = HashMap<String, String>()

        json.getAsJsonArray("attributes")?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val shardId = obj.str("shardId")
            val bazaar = obj.str("bazaarName") ?: return@forEach
            val display = obj.str("displayName") ?: ""
            val rarity = obj.str("rarity") ?: "COMMON"
            val itemId = obj.str("internalName") ?: bazaar
            val alignment = obj.str("alignment") ?: ""
            val entry = Entry(shardId ?: bazaar, bazaar, display, rarity, itemId, alignment)
            byBazaarName[bazaar] = entry
            if (shardId != null) {
                byShardId[shardId] = entry
                bazaarByShardId[shardId] = bazaar
            }
            if (display.isNotEmpty()) {
                bazaarByDisplayKey[HuntingProfitRules.key(display)] = bazaar
                bazaarByDisplayName[display] = bazaar
            }
        }

        val costs = HashMap<String, List<Int>>()
        json.getAsJsonObject("attribute_levelling")?.entrySet()?.forEach { (rarity, list) ->
            costs[rarity.uppercase(Locale.ROOT)] = if (list.isJsonArray) {
                list.asJsonArray.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asInt }
            } else {
                emptyList()
            }
        }

        return Catalog(byShardId, bazaarByShardId, bazaarByDisplayKey, bazaarByDisplayName, costs, byBazaarName)
    }

}
