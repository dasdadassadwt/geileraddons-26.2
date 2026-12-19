package geiler.addons.client.hunting


/**
 * One product's two top-of-book bazaar prices; 0 where the book is empty. [book] is set only by a deep fetch.
 * [buyOrdersAtTop] and [sellOffersAtTop] are how many orders sit at each top price (Bazaar order alerts).
 */
class ShardPrice @JvmOverloads constructor(
    val instantSell: Double,
    val sellOffer: Double,
    val book: ShardBook? = null,
    val buyOrdersAtTop: Int = 0,
    val sellOffersAtTop: Int = 0,
) {
    /** The price one shard fetches: the sell offer when [offers], else the instant sell. */
    fun each(offers: Boolean): Double = if (offers) sellOffer else instantSell
}

/** One visible order-book level: [amount] units at [price] each, in [orders] orders. */
class BookLevel @JvmOverloads constructor(val amount: Long, val price: Double, val orders: Int = 0)

/**
 * A shard's visible bazaar depth (Shard Fusion needs it to price several units at once). [sellOffers] is
 * `buy_summary` (cheapest first, what an instant buy fills), [buyOrders] is `sell_summary` (highest first, what an
 * instant sell fills); the week volumes are `quick_status.buyMovingWeek` and `sellMovingWeek`.
 */
class ShardBook(val sellOffers: List<BookLevel>, val buyOrders: List<BookLevel>, val buyMovingWeek: Long, val sellMovingWeek: Long)

/** Which price a shard is valued at. */
enum class PriceMode { INSTANT_SELL, SELL_OFFER, BOTH }

/**
 * What a run's shards are worth: money per run, time per run and money per hour.
 *
 * A catch gives a random number of shards and each species trades for a different price, so value is the
 * shards received (own catches plus loot share) priced one species at a time. Both prices are sell-side,
 * so the bazaar tax comes off both. Pure so the arithmetic can be checked offline.
 */
object ShardValue {
    /** Bazaar tax on the sell side. */
    const val TAX = 0.0125

    /** Coins for [shards] at one price column. Species with no price count as 0, never as an error. */
    @JvmStatic
    fun value(shards: Map<Critter, Int>, prices: Map<String, ShardPrice>, offers: Boolean): Double {
        var total = 0.0
        for ((critter, count) in shards) {
            val price = prices[critter.bazaarId()] ?: continue
            val each = price.each(offers)
            if (each > 0.0 && count > 0) total += each * count * (1.0 - TAX)
        }
        return total
    }

    /** Coins for bazaar-id keyed [shards] (used by Session/Total stats). */
    @JvmStatic
    fun valueById(shards: Map<String, Long>, prices: Map<String, ShardPrice>, offers: Boolean): Double {
        var total = 0.0
        for ((id, count) in shards) {
            val price = prices[id] ?: continue
            val each = price.each(offers)
            if (each > 0.0 && count > 0L) total += each * count * (1.0 - TAX)
        }
        return total
    }

    /** Coins per hour at the current run length; 0 until a full minute has passed, since seconds extrapolate wildly. */
    @JvmStatic
    fun perHour(coins: Double, elapsedMillis: Long): Double {
        if (elapsedMillis < 60_000L || coins <= 0.0) return 0.0
        return coins * 3_600_000.0 / elapsedMillis
    }
}
