package geiler.addons.client.friends

import geiler.addons.client.itemlist.Entry
import geiler.addons.client.itemlist.ItemListData
import geiler.addons.client.itemlist.ItemSearch
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.utility.RomanNumerals
import java.util.Locale

/**
 * Pure rules for BZ & AH Autofill: command detection (`/bz`, `/bazaar`, `/ah`, `/ahs`), strict market membership
 * filtering against the Bazaar and Lowest BIN datasets, clean search names (pets and enchanted books), and ranked
 * suggestion matching.
 */
object MarketAutofillRules {
    enum class Market { BAZAAR, AUCTION }

    class Query(val market: Market, val text: String, val rangeStart: Int, val keepServer: Boolean)

    class Candidate(val id: String, val name: String, val lowerName: String, val acronym: String)

    private val PET_PREFIX = Regex("""^\[Lvl [^\]]+]\s*""")

    /** Parses [beforeCursor] into a Bazaar or Auction House search query, or null for any other input. */
    @JvmStatic
    fun parse(beforeCursor: String): Query? {
        if (!beforeCursor.startsWith("/")) return null
        val space = beforeCursor.indexOf(' ')
        if (space <= 1) return null
        val raw = beforeCursor.substring(space + 1)
        if (raw.isBlank()) return null
        return when (beforeCursor.substring(1, space).lowercase(Locale.ROOT)) {
            "bz", "bazaar" -> Query(Market.BAZAAR, raw, space + 1, keepServer = false)
            "ah" -> Query(Market.AUCTION, raw, space + 1, keepServer = true)
            "ahs" -> Query(Market.AUCTION, raw, space + 1, keepServer = false)
            else -> null
        }
    }

    /** Clean searchable item name: resolves Enchanted Book lore names and strips pet `[Lvl {LVL}] ` prefixes. */
    fun displayName(entry: Entry): String {
        if (entry.plainName == "Enchanted Book") {
            val level = entry.id.substringAfter(';', "").toIntOrNull() ?: return ""
            return entry.lore.asSequence().map(ItemListData::plain).firstOrNull {
                val last = it.substringAfterLast(' ')
                (RomanNumerals.parse(last) ?: last.toIntOrNull()) == level
            }?.trim() ?: ""
        }
        if (entry.category == ItemListData.CAT_PET) {
            return PET_PREFIX.replaceFirst(entry.plainName, "").trim()
        }
        return entry.plainName.trim()
    }

    private fun isOnBazaar(entry: Entry, bazaarIds: Set<String>, shardNames: Map<String, String>): Boolean {
        val apiId = SkyblockItemIds.priceId(entry.id, entry.category == ItemListData.CAT_PET)
        if (apiId in bazaarIds) return true
        if (shardNames.isNotEmpty()) {
            val shardId = SkyblockItemIds.shardApiId(entry.plainName, shardNames)
            if (shardId != null && shardId in bazaarIds) return true
        }
        return false
    }

    private fun isOnAuction(
        entry: Entry,
        bazaarIds: Set<String>,
        lowestBinIds: Set<String>,
        shardNames: Map<String, String>,
    ): Boolean {
        // Skytils lowest-BIN includes some Bazaar items; keep Bazaar items strictly out of Auction House suggestions.
        if (isOnBazaar(entry, bazaarIds, shardNames)) return false
        val isPet = entry.category == ItemListData.CAT_PET
        val apiId = SkyblockItemIds.priceId(entry.id, isPet)
        if (apiId in lowestBinIds) return true
        if (isPet && apiId.startsWith("LVL_1_")) {
            val suffix = apiId.removePrefix("LVL_1_")
            if ("LVL_100_$suffix" in lowestBinIds || "LVL_200_$suffix" in lowestBinIds) return true
        }
        return false
    }

    /** Filters [entries] to only the items that belong to [market] according to the live price datasets. */
    @JvmStatic
    fun buildCandidates(
        entries: List<Entry>,
        market: Market,
        bazaarIds: Set<String>?,
        lowestBinIds: Set<String>?,
        shardNames: Map<String, String>,
    ): List<Candidate> {
        val result = ArrayList<Candidate>()
        when (market) {
            Market.BAZAAR -> {
                if (bazaarIds == null) return emptyList()
                for (entry in entries) {
                    if (!isOnBazaar(entry, bazaarIds, shardNames)) continue
                    val name = displayName(entry)
                    if (name.isEmpty()) continue
                    result.add(Candidate(entry.id, name, name.lowercase(Locale.ROOT), ItemSearch.acronym(name)))
                }
            }
            Market.AUCTION -> {
                if (lowestBinIds == null) return emptyList()
                val bz = bazaarIds ?: emptySet()
                for (entry in entries) {
                    if (!isOnAuction(entry, bz, lowestBinIds, shardNames)) continue
                    val name = displayName(entry)
                    if (name.isEmpty()) continue
                    result.add(Candidate(entry.id, name, name.lowercase(Locale.ROOT), ItemSearch.acronym(name)))
                }
            }
        }
        return result
    }

    /**
     * Ranked item names matching [query] (aliases, prefix, acronym, word boundary, multi-word, substring),
     * deduplicated by name and capped at [limit].
     */
    @JvmStatic
    fun matches(
        candidates: List<Candidate>,
        query: String,
        aliases: Map<String, String>,
        limit: Int,
    ): List<String> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty() || limit <= 0) return emptyList()
        val aliasId = aliases[q]
        val words = q.split(' ').filter { it.isNotEmpty() }
        val bestByName = HashMap<String, Pair<Int, Candidate>>()
        for (c in candidates) {
            val score = when {
                (aliasId != null && c.id == aliasId) || c.lowerName == q -> 0
                c.lowerName.startsWith(q) || (c.acronym.length >= 2 && c.acronym == q) -> 1
                c.lowerName.contains(" $q") -> 2
                words.size > 1 && words.all { c.lowerName.contains(it) } -> 3
                c.lowerName.contains(q) -> 4
                else -> -1
            }
            if (score < 0) continue
            val prev = bestByName[c.lowerName]
            if (prev == null || score < prev.first) bestByName[c.lowerName] = score to c
        }
        return bestByName.values
            .sortedWith(compareBy<Pair<Int, Candidate>>({ it.first }, { it.second.name.length }, { it.second.lowerName }))
            .take(limit)
            .map { it.second.name }
    }
}
