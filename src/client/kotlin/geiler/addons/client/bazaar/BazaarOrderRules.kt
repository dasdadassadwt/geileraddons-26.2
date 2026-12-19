package geiler.addons.client.bazaar

import geiler.addons.client.hunting.BookLevel
import geiler.addons.client.pricing.SkyblockItemIds
import kotlin.math.abs
import kotlin.math.roundToLong
import java.util.Locale

/**
 * Bazaar order alerts: your orders out of the Bazaar chat lines and the "Your Bazaar Orders" menu, and whether the
 * top of the public order book has gone past them. The method (chat + orders-menu lore, compared with the book top)
 * follows what several open Skyblock mods do; this is an independent implementation. Pure so it checks offline.
 */
object BazaarOrderRules {
    enum class Side { BUY, SELL }

    /** OK: yours is best. MATCHED: another order shares your price. OUTBID: a better price exists. UNKNOWN: no data. */
    enum class State { OK, MATCHED, OUTBID, UNKNOWN }

    /** [approx]: the price came from a chat total divided by the amount, not from the menu. */
    data class Order @JvmOverloads constructor(
        val side: Side,
        val name: String,
        val productId: String?,
        val unitPrice: Double,
        val amount: Int,
        val filled: Int,
        val approx: Boolean,
        val expired: Boolean = false,
    ) {
        /** No longer on the book: filled completely, or expired with whatever it filled. */
        val full: Boolean get() = filled >= amount || expired
    }

    sealed class ChatEvent {
        class Setup(val order: Order) : ChatEvent()
        class Filled(val side: Side, val name: String, val amount: Int) : ChatEvent()
        class Claimed @JvmOverloads constructor(val side: Side, val name: String, val amount: Int, val unitPrice: Double = 0.0) : ChatEvent()
        /** A buy cancel names only the refunded [coins]; a sell cancel names the item and [amount]. */
        class Cancelled(val side: Side, val name: String?, val amount: Int, val coins: Double) : ChatEvent()
        class Flipped @JvmOverloads constructor(val name: String, val amount: Int, val profit: Double = 0.0) : ChatEvent()
    }

    private const val N = "([\\d,]+)"
    private const val C = "([\\d,.]+)"
    private val SETUP = Regex("^\\[Bazaar] (Buy Order|Sell Offer) Setup! ${N}x (.+) for $C coins\\.?$")
    private val FILLED = Regex("^\\[Bazaar] Your (Buy Order|Sell Offer) for ${N}x (.+) was filled!$")
    private val CLAIM_BUY = Regex("^\\[Bazaar] Claimed ${N}x (.+) worth $C coins bought for $C each!$")
    private val CLAIM_SELL = Regex("^\\[Bazaar] Claimed $C coins from selling ${N}x (.+) at $C each!$")
    private val CANCEL_BUY = Regex("^\\[Bazaar] Cancelled! Refunded $C coins from cancelling Buy Order!$")
    private val CANCEL_SELL = Regex("^\\[Bazaar] Cancelled! Refunded ${N}x (.+) from cancelling Sell Offer!$")
    private val FLIPPED = Regex("^\\[Bazaar] Order Flipped! ${N}x (.+) for $C coins.*$")

    private val MENU_NAME = Regex("^(BUY|SELL) (.+)$")
    private val MENU_AMOUNT = Regex("^(?:Order|Offer) amount: ${N}x")
    private val MENU_FILLED = Regex("^Filled: $C([kKmM]?)/")
    private val MENU_PRICE = Regex("^Price per unit: $C coins")
    private val ORDER_MENUS = setOf("Your Bazaar Orders", "Co-op Bazaar Orders", "Bazaar Orders")

    /** `63`, `1,200`, `71k`, `1.2M` as the orders menu writes fill counts. */
    private fun count(digits: String, suffix: String): Int {
        val mult = when (suffix.lowercase(Locale.ROOT)) { "k" -> 1_000.0; "m" -> 1_000_000.0; else -> 1.0 }
        return (num(digits) * mult).roundToLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun int(s: String): Int = s.replace(",", "").toLongOrNull()?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0
    private fun num(s: String): Double = s.replace(",", "").toDoubleOrNull() ?: 0.0
    private fun side(s: String): Side = if (s.startsWith("Buy")) Side.BUY else Side.SELL

    /** One plain chat line, or null when it is not a Bazaar order line. */
    @JvmStatic
    fun parseChat(line: String): ChatEvent? {
        val t = line.trim()
        if (!t.startsWith("[Bazaar] ")) return null
        SETUP.find(t)?.let { m ->
            val amount = int(m.groupValues[2])
            if (amount <= 0) return null
            val total = num(m.groupValues[4])
            return ChatEvent.Setup(Order(side(m.groupValues[1]), m.groupValues[3].trim(), null, total / amount, amount, 0, true))
        }
        FILLED.find(t)?.let { m -> return ChatEvent.Filled(side(m.groupValues[1]), m.groupValues[3].trim(), int(m.groupValues[2])) }
        CLAIM_BUY.find(t)?.let { m -> return ChatEvent.Claimed(Side.BUY, m.groupValues[2].trim(), int(m.groupValues[1]), num(m.groupValues[4])) }
        CLAIM_SELL.find(t)?.let { m -> return ChatEvent.Claimed(Side.SELL, m.groupValues[3].trim(), int(m.groupValues[2]), num(m.groupValues[4])) }
        CANCEL_BUY.find(t)?.let { m -> return ChatEvent.Cancelled(Side.BUY, null, 0, num(m.groupValues[1])) }
        CANCEL_SELL.find(t)?.let { m -> return ChatEvent.Cancelled(Side.SELL, m.groupValues[2].trim(), int(m.groupValues[1]), 0.0) }
        FLIPPED.find(t)?.let { m -> return ChatEvent.Flipped(m.groupValues[2].trim(), int(m.groupValues[1]), num(m.groupValues[3])) }
        return null
    }

    /**
     * The order list after [event]. A new order takes [pageId] when [pageName] (the product page seen last) is the
     * same item, and [confirmPrice] (read from the Confirm Buy Order / Sell Offer screen, when > 0 and matching side)
     * as its exact unit price so Bazaar tax on the Sell Offer Setup chat total never skews the price.
     */
    @JvmStatic
    @JvmOverloads
    fun apply(
        orders: List<Order>,
        event: ChatEvent?,
        pageId: String?,
        pageName: String?,
        confirmSide: Side? = null,
        confirmPrice: Double = 0.0,
    ): List<Order> = when (event) {
        null -> orders
        is ChatEvent.Setup -> {
            val useConfirm = confirmPrice > 0.0 && confirmSide == event.order.side
            val created = event.order.copy(
                productId = pageId?.takeIf { pageName == event.order.name },
                unitPrice = if (useConfirm) confirmPrice else event.order.unitPrice,
                approx = if (useConfirm) false else event.order.approx,
            )
            (orders + created).takeLast(MAX_ORDERS)
        }
        is ChatEvent.Filled -> replaceFirst(orders, { it.side == event.side && it.name == event.name && !it.full && it.amount == event.amount }) {
            it.copy(filled = it.amount)
        }
        is ChatEvent.Claimed -> applyClaimed(orders, event)
        is ChatEvent.Cancelled -> if (event.side == Side.SELL) {
            // Fill counts are rounded in the menu (`1.8k`), so take the same-name offer whose remainder is closest.
            val match = orders.filter { it.side == Side.SELL && it.name == event.name && event.amount <= it.amount }
                .minByOrNull { abs(it.amount - it.filled - event.amount) }
            if (match == null) orders else removeFirst(orders) { it === match }
        } else {
            val match = orders.filter {
                val left = (it.amount - it.filled) * it.unitPrice
                it.side == Side.BUY && abs(left - event.coins) <= maxOf(1.0, left * 0.002)
            }.minByOrNull { abs((it.amount - it.filled) * it.unitPrice - event.coins) }
            if (match == null) orders else removeFirst(orders) { it === match }
        }
        is ChatEvent.Flipped -> applyFlipped(orders, event)
    }

    private fun priceMatches(order: Order, unitPrice: Double): Boolean =
        unitPrice > 0.0 && abs(order.unitPrice - unitPrice) <= tolerance(order) + 0.05

    private fun applyClaimed(orders: List<Order>, event: ChatEvent.Claimed): List<Order> {
        val hasPrice = event.unitPrice > 0.0
        fun sameItem(o: Order) = o.side == event.side && o.name == event.name
        // 1. Prefer removing a full or exact-amount order whose unit price matches the claim line.
        if (hasPrice) {
            val fullExact = removeFirst(orders) { sameItem(it) && priceMatches(it, event.unitPrice) && it.full }
            if (fullExact !== orders) return fullExact
            val amtExact = removeFirst(orders) { sameItem(it) && priceMatches(it, event.unitPrice) && it.amount == event.amount }
            if (amtExact !== orders) return amtExact
            // Partial claim on a price-matched open order.
            val partialExact = replaceFirst(orders, { sameItem(it) && priceMatches(it, event.unitPrice) && !it.full && event.amount < it.amount }) {
                it.copy(filled = maxOf(it.filled, minOf(it.amount, event.amount)))
            }
            if (partialExact !== orders) return partialExact
        }
        // 2. Fallback when price was unavailable or rounded beyond tolerance: prefer full orders over amount matches.
        val fullFallback = removeFirst(orders) { sameItem(it) && it.full }
        if (fullFallback !== orders) return fullFallback
        val amtFallback = removeFirst(orders) { sameItem(it) && it.amount == event.amount }
        if (amtFallback !== orders) return amtFallback
        // 3. Partial claim proves at least that many are filled.
        return replaceFirst(orders, { sameItem(it) && !it.full }) {
            it.copy(filled = maxOf(it.filled, minOf(it.amount, event.amount)))
        }
    }

    private fun applyFlipped(orders: List<Order>, event: ChatEvent.Flipped): List<Order> {
        val idx = orders.indexOfFirst { it.side == Side.BUY && it.name == event.name && it.amount == event.amount }
        if (idx < 0) return orders
        val flipped = orders[idx]
        val without = orders.filterIndexed { j, _ -> j != idx }
        if (event.profit <= 0.0 || flipped.amount <= 0) return without
        val sellPrice = flipped.unitPrice + event.profit / flipped.amount
        val sellOffer = Order(Side.SELL, flipped.name, flipped.productId, sellPrice, flipped.amount, 0, true, false)
        return (without + sellOffer).takeLast(MAX_ORDERS)
    }

    private fun removeFirst(orders: List<Order>, match: (Order) -> Boolean): List<Order> {
        val i = orders.indexOfFirst(match)
        return if (i < 0) orders else orders.filterIndexed { j, _ -> j != i }
    }

    private fun replaceFirst(orders: List<Order>, match: (Order) -> Boolean, change: (Order) -> Order): List<Order> {
        val i = orders.indexOfFirst(match)
        return if (i < 0) orders else orders.mapIndexed { j, o -> if (j == i) change(o) else o }
    }

    @JvmStatic
    fun isOrdersMenu(title: String): Boolean = title.trim() in ORDER_MENUS

    /**
     * The main Bazaar category page's "Manage Orders" lore when there is nothing on the book at all (a co-op member
     * may have claimed it). Product-page "Manage Orders" lore says "don't have any ... for this item" and must never
     * clear orders of other products.
     */
    @JvmStatic
    fun saysNoOrders(lore: List<String>): Boolean =
        lore.any { it.contains("don't have any", ignoreCase = true) && !it.contains("for this", ignoreCase = true) }

    /**
     * Reads the exact per-unit price from a "Confirm Buy Order" / "Confirm Sell Offer" menu item's lore.
     * Returns null when the menu title is not a confirm screen or no price line is present.
     */
    @JvmStatic
    fun confirmSide(title: String): Side? = when (title.trim()) {
        "Confirm Buy Order" -> Side.BUY
        "Confirm Sell Offer" -> Side.SELL
        else -> null
    }

    @JvmStatic
    fun parseConfirmPrice(lore: List<String>): Double? {
        for (raw in lore) {
            MENU_PRICE.find(raw.trim())?.let {
                val p = num(it.groupValues[1])
                if (p > 0.0) return p
            }
        }
        return null
    }

    /** One item of the orders menu (plain name and lore), or null when it is not an order. */
    @JvmStatic
    fun parseMenuItem(name: String, lore: List<String>, productId: String?): Order? {
        val m = MENU_NAME.find(name.trim()) ?: return null
        var amount = 0
        var filled = 0
        var price = 0.0
        var expired = false
        for (raw in lore) {
            val line = raw.trim()
            MENU_AMOUNT.find(line)?.let { amount = int(it.groupValues[1]) }
            MENU_FILLED.find(line)?.let { filled = count(it.groupValues[1], it.groupValues[2]) }
            if (line == "Expired!") expired = true
            MENU_PRICE.find(line)?.let { price = num(it.groupValues[1]) }
        }
        if (amount <= 0 || price <= 0.0) return null
        val side = if (m.groupValues[1] == "BUY") Side.BUY else Side.SELL
        return Order(side, m.groupValues[2].trim(), productId?.ifEmpty { null }, price, amount, filled.coerceAtMost(amount), false, expired)
    }

    /**
     * Shard items carry no bazaar id; the id comes from the name (`Sneaky Tiki Shard` -> `SHARD_SNEAKY_TIKI`) through
     * [shards] (attribute shard display name -> bazaar name). Orders that already have an id are returned as they are.
     */
    @JvmStatic
    fun withShardId(order: Order, shards: Map<String, String>): Order {
        if (order.productId != null && order.productId != "ENCHANTED_BOOK") return order
        val id = SkyblockItemIds.shardApiId(order.name, shards) ?: return order
        return order.copy(productId = id)
    }

    /**
     * Resolves a missing (or bare `ENCHANTED_BOOK`) product id using shards, enchanted book name parsing, and an
     * optional display-name -> bazaar-id table (e.g. from the NEU item list).
     */
    @JvmStatic
    @JvmOverloads
    fun withResolvedId(order: Order, shards: Map<String, String>, fallbackByName: Map<String, String> = emptyMap()): Order {
        if (order.productId != null && order.productId != "ENCHANTED_BOOK") return order
        val id = BazaarMenus.resolveProductId(order.productId, false, order.name, shards, fallbackByName)
            ?: BazaarMenus.bookId(order.name)
            ?: return order
        return order.copy(productId = id)
    }

    /** How far a chat-derived price may be off: the chat total is whole coins, so 1 coin over the amount. */
    private fun tolerance(order: Order): Double =
        if (!order.approx) 0.0 else ((1.0 / order.amount) * 10).roundToLong() / 10.0 + 0.05

    /**
     * Where [order] stands against the book top. [top] is the best buy order for BUY, the cheapest sell offer for SELL
     * (0 when empty); [topOrders] is how many orders sit there; [ownAtTop] how many of them are yours.
     */
    @JvmStatic
    fun status(order: Order, top: Double, topOrders: Int, ownAtTop: Int): State {
        if (order.full || top <= 0.0) return State.UNKNOWN
        val tol = tolerance(order) + 1e-6
        val better = if (order.side == Side.BUY) top - order.unitPrice else order.unitPrice - top
        return when {
            better > tol -> State.OUTBID
            better < -tol -> State.OK
            topOrders > ownAtTop -> State.MATCHED
            else -> State.OK
        }
    }

    /** How an order is listed on the panel, in sort order: outbid red, matched and open yellow, filled green, expired grey. */
    enum class Kind { OUTBID, MATCHED, OPEN, FILLED, EXPIRED }

    @JvmStatic
    fun kind(order: Order, state: State): Kind = when {
        order.filled >= order.amount -> Kind.FILLED
        order.expired -> Kind.EXPIRED
        state == State.OUTBID -> Kind.OUTBID
        state == State.MATCHED -> Kind.MATCHED
        else -> Kind.OPEN
    }

    /**
     * The fill count the public book proves for [order], never below the known one. Only when the price is exact, it is
     * the player's only order at that price ([ownAtPrice] == 1) and the level holds one order: its amount is what is left.
     */
    @JvmStatic
    fun filledFromBook(order: Order, levels: List<BookLevel>, ownAtPrice: Int): Int {
        if (order.full || order.approx || ownAtPrice != 1) return order.filled
        val level = levels.firstOrNull { abs(it.price - order.unitPrice) < 0.05 } ?: return order.filled
        if (level.orders != 1 || level.amount <= 0L || level.amount > order.amount - order.filled) return order.filled
        return order.amount - level.amount.toInt()
    }

    class Ahead(val items: Long, val orders: Int)

    /**
     * Items and orders priced better than [order]: for a BUY the buy-order [levels] (`sell_summary`, highest first)
     * above it, for a SELL the sell-offer levels (`buy_summary`, cheapest first) below it. The book lists 30 levels.
     */
    @JvmStatic
    fun ahead(order: Order, levels: List<BookLevel>): Ahead {
        val tol = tolerance(order) + 1e-6
        var items = 0L
        var orders = 0
        for (level in levels) {
            val better = if (order.side == Side.BUY) level.price - order.unitPrice else order.unitPrice - level.price
            if (better <= tol) continue
            items += level.amount
            orders += level.orders
        }
        return Ahead(items, orders)
    }

    @JvmStatic
    fun gap(order: Order, top: Double): Double = (abs(top - order.unitPrice) * 10).roundToLong() / 10.0

    /** Alert once when an order gets worse: to OUTBID, or to MATCHED when [alertMatched]. */
    @JvmStatic
    fun shouldAlert(old: State?, now: State, alertMatched: Boolean): Boolean = when (now) {
        State.OUTBID -> old != State.OUTBID
        State.MATCHED -> alertMatched && (old == null || old == State.OK || old == State.UNKNOWN)
        else -> false
    }

    /** Orders-menu slots (slot index -> order read from it) whose order is [State.OUTBID] in [states] (by [key]). */
    @JvmStatic
    fun outbidSlots(slotOrders: Map<Int, Order>, states: Map<String, State>): Set<Int> =
        slotOrders.filterValues { !it.full && states[key(it)] == State.OUTBID }.keys

    /** A stable key for one order (state memory across refreshes). */
    @JvmStatic
    fun key(order: Order): String = "${order.side}|${order.productId ?: order.name}|${order.unitPrice}|${order.amount}"

    /** Disambiguates duplicate identical orders (same side, item, price, amount) so their states never collide. */
    @JvmStatic
    fun stateKey(order: Order, occurrence: Int): String = if (occurrence <= 0) key(order) else "${key(order)}#$occurrence"

    /** How many of [total] order rows a panel with [maxRows] rows shows; at least one. */
    @JvmStatic
    fun shownCount(total: Int, maxRows: Int): Int = total.coerceAtMost(maxRows.coerceAtLeast(1))

    /** How many of [total] order rows a panel with [maxRows] rows leaves out (the `+N more` line). */
    @JvmStatic
    fun hiddenCount(total: Int, maxRows: Int): Int = total - shownCount(total, maxRows)

    const val MAX_ORDERS = 60
}
