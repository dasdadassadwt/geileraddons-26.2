package geiler.addons.client.bazaar

import java.util.Locale

/**
 * Which Bazaar menus the Fancy Bazaar skin draws: the category and product-group pages (`Bazaar ➜ ...`) and a
 * product's page (the one with Buy Instantly / Sell Instantly). Amount, order and confirm pages stay vanilla. Pure.
 */
object BazaarMenus {
    @JvmStatic
    fun isBazaar(title: String, itemNames: List<String>): Boolean =
        title.startsWith("Bazaar ➜") || (title.contains("➜") && itemNames.any { it == "Buy Instantly" } && itemNames.any { it == "Sell Instantly" })

    /** Lore lines that carry a price, in order. */
    @JvmStatic
    fun priceLines(lore: List<String>): List<String> = lore.map { it.trim() }.filter {
        val lower = it.lowercase(Locale.ROOT)
        lower.contains("price:") || lower.contains("price per unit") || (lower.contains("coins") && lower.contains(":"))
    }

    /**
     * [priceLines] made short enough for a card: `Buy price: 13,855.1 coins` becomes `§aBuy 13.9k`, sell lines are red,
     * other labels keep their name. The exact lore stays in the item tooltip.
     */
    @JvmStatic
    fun compactPrices(lore: List<String>): List<String> = priceLines(lore).map { line ->
        val m = PRICE_LINE.find(line) ?: return@map "§7$line"
        val label = m.groupValues[1].trim()
        val value = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: return@map "§7$line"
        val lower = label.lowercase(Locale.ROOT)
        when {
            lower.startsWith("buy") -> "§aBuy " + compactCoins(value)
            lower.startsWith("sell") -> "§cSell " + compactCoins(value)
            else -> "§7$label " + compactCoins(value)
        }
    }

    /** Only the Buy and Sell lines of [compactPrices], for the small cards of a subcategory page. */
    @JvmStatic
    fun buySellPrices(lore: List<String>): List<String> =
        compactPrices(lore).filter { it.startsWith("\u00a7aBuy ") || it.startsWith("\u00a7cSell ") }.take(2)

    private val BOTTOM_LABELS = mapOf(
        "Sell Inventory Now" to "Sell Inv", "Sell Inventory" to "Sell Inv", "Sell Sacks Now" to "Sell Sax", "Sell Sacks" to "Sell Sax",
        "Manage Orders" to "Orders", "Bazaar History" to "History", "Bazaar Settings" to "Settings",
    )

    /** Short bottom-bar label for a real slot name; other names stay as they are. Matching always uses the real name. */
    @JvmStatic
    fun bottomLabel(name: String): String = BOTTOM_LABELS[name.trim()] ?: name

    /** The "Go Back" item: drawn as an arrow button in the header of every AH and Bazaar menu. */
    @JvmStatic
    fun isBack(name: String): Boolean = name.trim() == "Go Back"

    /** 950, 13.9k, 1.2M, 3.45B. */
    @JvmStatic
    fun compactCoins(value: Double): String = when {
        value >= 1e9 -> String.format(Locale.ROOT, "%.2fB", value / 1e9)
        value >= 1e6 -> String.format(Locale.ROOT, "%.1fM", value / 1e6)
        value >= 1e3 -> String.format(Locale.ROOT, "%.1fk", value / 1e3)
        value == Math.floor(value) -> value.toLong().toString()
        else -> String.format(Locale.ROOT, "%.1f", value)
    }

    /**
     * A Bazaar page whose items have not arrived yet: a `➜` title with every slot empty, opened right after a Bazaar
     * page was drawn ([recent]). The skin keeps showing the last page instead of flashing the vanilla menu.
     */
    @JvmStatic
    fun loadingPage(title: String, allEmpty: Boolean, recent: Boolean): Boolean = allEmpty && recent && title.contains("➜")

    /** Auction House menus without a page of their own, drawn by the generic Fancy skin. */
    private val AUCTION_GENERIC_TITLES = setOf(
        "Auction House", "Co-op Auction House", "Manage Auctions", "Manage Bids", "Your Bids", "View Bids",
        "Auction Stats", "Create Auction", "Create BIN Auction",
    )

    /** Bazaar menus without a page of their own, drawn by the generic Fancy skin only when Bazaar skinning is on. */
    private val BAZAAR_GENERIC_TITLES = setOf(
        "Bazaar Orders", "Co-op Bazaar Orders",
    )

    /** Titles Hypixel reuses outside the AH and Bazaar too; owned only right after an AH or Bazaar menu. */
    private val FOLLOW_UP = listOf("are you sure", "how many do you want", "how much do you want", "confirm", "auction duration")

    /**
     * Whether the generic Fancy skin draws this menu: a known AH/Bazaar title, a menu whose "Go Back" leads to the
     * Bazaar or Auction House, or a follow-up page (amount, confirm) opened right after one ([recentContext]).
     */
    @JvmStatic
    @JvmOverloads
    fun isGeneric(title: String, backLore: String?, recentContext: Boolean, allowBazaar: Boolean = true): Boolean {
        if (title in AUCTION_GENERIC_TITLES) return true
        if (allowBazaar && title in BAZAAR_GENERIC_TITLES) return true
        val back = backLore?.lowercase(Locale.ROOT).orEmpty()
        if ((allowBazaar && back.startsWith("to bazaar")) || back.contains("auction house") || back.startsWith("to auctions")) return true
        val lower = title.lowercase(Locale.ROOT)
        return recentContext && FOLLOW_UP.any { lower.startsWith(it) }
    }

    @JvmStatic
    fun isFiller(itemId: String, name: String): Boolean = itemId.endsWith("stained_glass_pane") && name.isBlank()

    /**
     * Bazaar id of an enchanted book from its display name (`Sharpness VII` -> `ENCHANTMENT_SHARPNESS_7`). The book
     * on a bazaar product page has no item id. Null when the name ends without a level.
     */
    @JvmStatic
    fun bookId(name: String): String? {
        val parts = name.trim().split(WHITESPACE_RUN)
        if (parts.size < 2) return null
        val level = roman(parts.last()) ?: parts.last().toIntOrNull() ?: return null
        val base = parts.dropLast(1).joinToString("_").uppercase(Locale.ROOT).replace(NON_ID_CHAR, "_")
        return "ENCHANTMENT_${base}_$level"
    }

    private fun roman(text: String): Int? {
        if (text.isEmpty() || text.any { it !in "IVX" }) return null
        val value = mapOf('I' to 1, 'V' to 5, 'X' to 10)
        var total = 0
        for (i in text.indices) {
            val v = value.getValue(text[i])
            total += if (i + 1 < text.length && v < value.getValue(text[i + 1])) -v else v
        }
        return total.takeIf { it > 0 }
    }

    /** A product's own page: Buy Instantly in slot 10, Sell Instantly in slot 11, the product in slot 13. */
    @JvmStatic
    fun isProductPage(title: String, itemNames: List<String>): Boolean =
        title.contains("➜") && !title.startsWith("Bazaar ➜") && itemNames.size > 13 &&
            itemNames[10] == "Buy Instantly" && itemNames[11] == "Sell Instantly"

    /**
     * Resolves a Bazaar product's API id from its NBT [apiId], falling back to enchanted-book name parsing
     * ([bookId]), attribute-shard lookup ([shards]), and an optional display-name map ([fallbackByName]).
     */
    @JvmStatic
    @JvmOverloads
    fun resolveProductId(
        apiId: String?,
        isBook: Boolean,
        realName: String,
        shards: Map<String, String>,
        fallbackByName: Map<String, String> = emptyMap(),
    ): String? {
        if (!apiId.isNullOrEmpty() && apiId != "ENCHANTED_BOOK") return apiId
        val trimmed = realName.trim()
        if (isBook || apiId == "ENCHANTED_BOOK") {
            bookId(trimmed)?.let { return it }
        }
        geiler.addons.client.pricing.SkyblockItemIds.shardApiId(trimmed, shards)?.let { return it }
        val bare = trimmed.removePrefix("BUY ").removePrefix("SELL ").trim()
        return fallbackByName[bare]?.ifEmpty { null }
    }

    /**
     * True once the orders chest has received its footer chrome ("Go Back" / "Close") in addition to enough filled
     * slots, so border glass panes alone never trigger a partial-load overwrite.
     */
    @JvmStatic
    fun isOrdersMenuLoaded(itemNames: List<String>, nonEmptyCount: Int, minLoaded: Int = 10): Boolean =
        nonEmptyCount >= minLoaded && itemNames.any {
            val t = it.trim()
            t == "Go Back" || t == "Close"
        }

    /**
     * The Bazaar Volume sign's tooltip. Units only; "per day" is the rolling 7-day total over 7, since Hypixel sends
     * no daily history. [ageSeconds] below 0 hides the age line. [missing]: with no [book], null means still loading,
     * empty means the item's bazaar id is unknown, an id means a fetch came back without that product.
     */
    @JvmStatic
    @JvmOverloads
    fun volumeLines(book: geiler.addons.client.hunting.ShardBook?, ageSeconds: Long, missing: String? = null): List<String> {
        if (book == null) return listOf(
            "§6Bazaar Volume",
            when {
                missing == null -> "§7Loading…"
                missing.isEmpty() -> "§7No bazaar id for this item."
                else -> "§7No bazaar data for $missing."
            },
        )
        fun n(v: Long) = String.format(Locale.ROOT, "%,d", v)
        val out = mutableListOf(
            "§6Bazaar Volume",
            "",
            "§aInsta-Buys per day: §f" + n(Math.round(book.buyMovingWeek / 7.0)),
            "§aInsta-Buys per week: §f" + n(book.buyMovingWeek),
            "§cInsta-Sells per day: §f" + n(Math.round(book.sellMovingWeek / 7.0)),
            "§cInsta-Sells per week: §f" + n(book.sellMovingWeek),
            "",
            "§8Per day = last 7 days / 7.",
        )
        if (ageSeconds >= 0) out += "§8Updated ${ageSeconds}s ago."
        return out
    }
}

private val WHITESPACE_RUN = Regex("\\s+")
private val PRICE_LINE = Regex("^(.*?):\\s*([\\d,]+(?:\\.\\d+)?)\\s*coins?", RegexOption.IGNORE_CASE)
private val NON_ID_CHAR = Regex("[^A-Z0-9_]")
