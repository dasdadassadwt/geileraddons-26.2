package geiler.addons.client.friends

import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.suggestion.Suggestion
import com.mojang.brigadier.suggestion.Suggestions
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.itemlist.ItemSearch
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.module.impl.PriceDisplayModule
import geiler.addons.client.pricing.BazaarProduct
import geiler.addons.client.utility.SkyblockItems

/**
 * General setting "BZ & AH Autofill" (off by default): Tab suggestions in chat for `/bz` / `/bazaar` (Bazaar items
 * only) and `/ah` / `/ahs` (Auction House items only), reusing the shared NEU item list and live price datasets.
 */
object MarketAutofill {
    private const val MAX_SUGGESTIONS = 25

    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { "BZ & AH Autofill" }, 8, 200L, 64)
    private var enabledState = false
    private var merges = 0

    private var cachedCompiled: ItemListRepository.Compiled? = null
    private var cachedBazaar: Map<String, BazaarProduct>? = null
    private var cachedLowestBin: Map<String, Double>? = null
    private var cachedShards: Map<String, String>? = null
    private var bazaarCandidates: List<MarketAutofillRules.Candidate> = emptyList()
    private var auctionCandidates: List<MarketAutofillRules.Candidate> = emptyList()

    @JvmStatic
    fun isEnabled(): Boolean = GeneralModule.INSTANCE.marketAutofill().value()

    fun tick() {
        val on = isEnabled()
        if (on != enabledState) {
            enabledState = on
            PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.MARKET_AUTOFILL, on)
            if (on) diagnostics.enable("on") else diagnostics.disable()
        }
        if (!on) return
        diagnostics.advance()
        if (SkyblockItems.inSkyblock() && ItemListRepository.compiled == null) ItemListRepository.request()
        diagnostics.statusOnChange { "bz=${bazaarCandidates.size} ah=${auctionCandidates.size} merges=$merges" }
    }

    @JvmStatic
    fun merge(beforeCursor: String, server: Suggestions): Suggestions {
        if (!isEnabled() || !SkyblockItems.inSkyblock()) return server
        val query = MarketAutofillRules.parse(beforeCursor) ?: return server
        val candidates = candidatesFor(query.market)
        if (candidates.isEmpty()) return server
        val found = MarketAutofillRules.matches(candidates, query.text, ItemSearch.DEFAULT_ALIASES, MAX_SUGGESTIONS)
        if (found.isEmpty()) return server
        val range = StringRange.between(query.rangeStart, beforeCursor.length)
        val own = Suggestions(range, found.map { Suggestion(range, it) })
        merges++
        return if (!query.keepServer || server.isEmpty) own else Suggestions.merge(beforeCursor, listOf(server, own))
    }

    private fun candidatesFor(market: MarketAutofillRules.Market): List<MarketAutofillRules.Candidate> {
        val compiled = ItemListRepository.compiled ?: return emptyList()
        val prices = PriceDisplayModule.INSTANCE.prices()
        val bazaar = prices.bazaar
        val lowestBin = prices.lowestBin
        val shards = PriceDisplayModule.INSTANCE.shardNames()
        if (compiled !== cachedCompiled || bazaar !== cachedBazaar || lowestBin !== cachedLowestBin || shards !== cachedShards) {
            cachedCompiled = compiled
            cachedBazaar = bazaar
            cachedLowestBin = lowestBin
            cachedShards = shards
            val bzIds = bazaar?.keys
            val binIds = lowestBin?.keys
            bazaarCandidates = MarketAutofillRules.buildCandidates(compiled.entries, MarketAutofillRules.Market.BAZAAR, bzIds, binIds, shards)
            auctionCandidates = MarketAutofillRules.buildCandidates(compiled.entries, MarketAutofillRules.Market.AUCTION, bzIds, binIds, shards)
        }
        return if (market == MarketAutofillRules.Market.BAZAAR) bazaarCandidates else auctionCandidates
    }
}
