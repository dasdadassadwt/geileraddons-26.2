package geiler.addons.client.currency

import geiler.addons.client.pricing.PriceSnapshot

/** The shop currencies Currency Value converts; [unit] is the singular used in the panel title. */
enum class Currency(val display: String, val unit: String) {
    GEMS("Gems", "Gem"),
    BITS("Bits", "Bit"),
    COPPER("Copper", "Copper"),
}

/** Where an item's coin value comes from; [label] is what the settings and the panel link show. */
enum class PriceSource(val label: String) {
    SELL_OFFER("Sell Offer"),
    INSTA_SELL("Insta-Sell"),
    NPC("NPC"),
    ;

    fun next(): PriceSource = entries[(ordinal + 1) % entries.size]

    companion object {
        /** The source with this [label]; Insta-Sell for anything unknown. */
        @JvmStatic
        fun of(label: String): PriceSource = entries.firstOrNull { it.label == label } ?: INSTA_SELL
    }
}

/** [amount] of one [currency]: a shop cost or a reward. */
class Amount(val currency: Currency, val amount: Long)

/** A bundle line such as `Booster Cookie x6`: the item [name] and how many of it the slot gives. */
class Bundle(val name: String, val count: Int)

/** Reads currency costs out of menu lore and prices an item in coins. Pure; the module feeds it plain lore lines. */
object CurrencyRules {
    private const val CURRENCIES = "Gems|SkyBlock Gems|Bits|Copper"
    private val COST_AMOUNT = Regex("^([\\d,]+) ($CURRENCIES)$")
    private val INLINE_COST = Regex("^Cost: ([\\d,]+) ($CURRENCIES)$")
    private val REWARD = Regex("^\\+([\\d,]+) ($CURRENCIES)$")
    private val BUNDLE = Regex("^(.+) x(\\d+)$")

    private fun currencyOf(text: String): Currency = when (text) {
        "Bits" -> Currency.BITS
        "Copper" -> Currency.COPPER
        else -> Currency.GEMS
    }

    private fun amountOf(match: MatchResult): Amount? {
        val value = match.groupValues[1].replace(",", "").toLongOrNull() ?: return null
        return Amount(currencyOf(match.groupValues[2]), value)
    }

    /**
     * The pure-currency cost of a menu item: the single line under `Cost`, or a `Cost: 950 SkyBlock Gems` line.
     * A cost that names an item as well (`Sam's Scythe` + `20 Copper`) is not one, and neither are coin costs.
     */
    @JvmStatic
    fun cost(lore: List<String>): Amount? {
        for (line in lore) INLINE_COST.matchEntire(line.trim())?.let { return amountOf(it) }
        val at = lore.indexOfFirst { it.trim() == "Cost" }
        if (at < 0) return null
        val block = lore.drop(at + 1).takeWhile { it.isNotBlank() }
        if (block.size != 1) return null
        return COST_AMOUNT.matchEntire(block[0].trim())?.let { amountOf(it) }
    }

    /** The `+35 Copper` style currency rewards of a visitor offer. */
    @JvmStatic
    fun rewards(lore: List<String>): List<Amount> = lore.mapNotNull { line -> REWARD.matchEntire(line.trim())?.let { amountOf(it) } }

    /** The first `Name xN` lore line, for bundles whose own name is not an item (`Half-Dozen Cookies`). */
    @JvmStatic
    fun bundle(lore: List<String>): Bundle? {
        for (line in lore) {
            val match = BUNDLE.matchEntire(line.trim()) ?: continue
            val count = match.groupValues[2].toIntOrNull() ?: continue
            return Bundle(match.groupValues[1], count)
        }
        return null
    }

    /** A menu item name without its leading symbols (`◆ Snowrider Rune III`). */
    @JvmStatic
    fun cleanName(name: String): String = name.trimStart { !it.isLetterOrDigit() }.trim()

    /** Coins for one [apiId] under [source], or null when that source has no positive price for it. */
    @JvmStatic
    fun itemValue(data: PriceSnapshot, apiId: String, source: PriceSource): Double? {
        val price = when (source) {
            PriceSource.NPC -> data.npc?.get(apiId)
            else -> {
                val product = data.bazaar?.get(apiId)
                if (product != null) {
                    if (source == PriceSource.INSTA_SELL) product.sellPrice else product.buyPrice
                } else {
                    data.lowestBin?.get(apiId)
                }
            }
        }
        return price?.takeIf { it > 0.0 }
    }
}
