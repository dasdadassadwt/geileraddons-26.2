package geiler.addons.client.currency

import geiler.addons.client.pricing.PriceSnapshot
import java.util.EnumMap

/**
 * The session memory of Currency Value: every costed shop item seen so far, per currency. Values are recomputed from
 * the current price snapshot on every read, so a rate follows price refreshes and a price source change.
 */
class CurrencyBook {
    /** One priced item: [perUnit] coins per currency unit and its whole [value] in coins. */
    class Row(val name: String, val perUnit: Double, val value: Double)

    private class Seen(val apiId: String, val count: Int, val cost: Long)

    private val seen = EnumMap<Currency, LinkedHashMap<String, Seen>>(Currency::class.java)

    /** Remembers (or refreshes) [name]: [count] of [apiId] costs [cost] of [c]. */
    fun record(c: Currency, name: String, apiId: String, count: Int, cost: Long) {
        seen.getOrPut(c) { LinkedHashMap() }[name] = Seen(apiId, count.coerceAtLeast(1), cost)
    }

    /** The remembered items of [c] that have a price under [source], best coins per unit first. */
    fun rows(c: Currency, data: PriceSnapshot, source: PriceSource): List<Row> {
        val items = seen[c] ?: return emptyList()
        val out = ArrayList<Row>(items.size)
        for ((name, item) in items) {
            if (item.cost <= 0L) continue
            val unit = CurrencyRules.itemValue(data, item.apiId, source) ?: continue
            val value = unit * item.count
            out.add(Row(name, value / item.cost, value))
        }
        out.sortByDescending { it.perUnit }
        return out
    }

    /** The best row of [c], whose [Row.perUnit] is the coin value of one unit; null until something is priced. */
    fun rate(c: Currency, data: PriceSnapshot, source: PriceSource): Row? = rows(c, data, source).firstOrNull()

    fun clear() = seen.clear()
}
