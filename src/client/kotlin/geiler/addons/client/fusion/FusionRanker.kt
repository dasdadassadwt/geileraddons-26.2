package geiler.addons.client.fusion

import geiler.addons.client.hunting.BookLevel
import geiler.addons.client.hunting.ShardPrice
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** The two price references: how inputs are bought and how the output is sold. */
enum class FusionMode(val label: String, val instantBuy: Boolean, val instantSell: Boolean) {
    ORDER_OFFER("Buy Order → Sell Offer", false, false),
    BUY_OFFER("Insta Buy → Sell Offer", true, false),
    BUY_SELL("Insta Buy → Insta Sell", true, true),
    ORDER_SELL("Buy Order → Insta Sell", false, true);

    companion object {
        @JvmStatic
        fun of(label: String): FusionMode = entries.firstOrNull { it.label == label } ?: BUY_SELL
    }
}

enum class FusionSort(val label: String) { PROFIT("Profit"), HOURLY("Profit/h"), PERCENT("Profit %"), SALES("Fastest sell");
    companion object {
        @JvmStatic
        fun of(label: String): FusionSort = entries.firstOrNull { it.label == label } ?: PROFIT
    }
}

data class Ingredient(val name: String, val amount: Int)

data class FusionStep(val first: Ingredient, val second: Ingredient, val output: Ingredient, val repeats: Int)

/** One priced route: [steps] fusion actions ending in [yield] × [output]; [route] runs in order. */
data class Opportunity(
    val output: String,
    val yield: Int,
    val steps: Int,
    val cost: Double,
    val revenue: Double,
    val batchesPerHour: Double,
    val materials: List<Ingredient>,
    val route: List<FusionStep>,
    val weeklySales: Long,
    val boostedOutput: Boolean,
) {
    val profit: Double get() = revenue - cost
    val profitPerHour: Double get() = profit * batchesPerHour
    val profitPercent: Double get() = profit / cost * 100
    val expectedOutput: Double get() = FusionYield.expected(yield, boostedOutput).toDouble() / FusionYield.SCALE
}

/** Each list keeps one route per output and step count, the best for its own ranking. */
class Rankings(val byProfit: List<Opportunity>, val byHour: List<Opportunity>, val byPercent: List<Opportunity>, val inputNames: Set<String>) {
    fun forSort(sort: FusionSort): List<Opportunity> = when (sort) {
        FusionSort.PROFIT, FusionSort.SALES -> byProfit
        FusionSort.HOURLY -> byHour
        FusionSort.PERCENT -> byPercent
    }

    companion object {
        @JvmField val EMPTY = Rankings(emptyList(), emptyList(), emptyList(), emptySet())
    }
}

/** Yields are counted in fifths of a shard, so Crocodile X's 20% double chance stays exact. */
object FusionYield {
    const val SCALE = 5

    @JvmStatic
    fun expected(base: Int, boosted: Boolean): Int = base * if (boosted) SCALE + 1 else SCALE

    @JvmStatic
    fun repeatsFor(amount: Int, yieldUnits: Int): Int = Math.ceilDiv(amount.toLong() * SCALE, yieldUnits.toLong()).toInt()
}

/**
 * Finds the most profitable fusion routes of 1 to [MAX_STEPS] actions. Dynamic programming over (shard, actions,
 * yield): for every intermediate it keeps the cheapest and the most liquid plan, then tries every recipe with every
 * way to supply its two inputs. Shopping lists merge by shard, so a shard used twice is priced at its combined book
 * depth. Pure: no Minecraft, prices come in as [ShardPrice] with a [geiler.addons.client.hunting.ShardBook].
 */
class FusionRanker private constructor(
    private val catalog: FusionCatalog,
    market: Map<String, ShardPrice>,
    mode: FusionMode,
    tax: Double,
    seconds: Int,
    private val inputNames: Set<String>,
    private val crocodile: Boolean,
) {
    private class Purchase(val shard: Int, val quantity: Int)
    private class Supply(val plan: Plan?, val repeats: Int, val purchases: Array<Purchase>)
    private class Plan(val recipe: Int, val first: Supply, val second: Supply?, val purchases: Array<Purchase>,
                       val cost: Double, val inputRate: Double, val steps: Int)
    private class Result(val plan: Plan, val revenue: Double, val rate: Double, val profit: Double, val hourly: Double, val percent: Double)
    private class Best(var cheap: Plan?, var fast: Plan?)

    private val count = catalog.shardCount
    private val maxYield = catalog.recipeYield.maxOrNull() ?: 1
    private val lastYield = FusionYield.expected(maxYield, crocodile)
    private val intermediates = Array(count) { Array(MAX_STEPS + 1) { arrayOfNulls<Best>(lastYield + 1) } }
    private val matching = if (inputNames.isEmpty()) null else Array(count) { Array(MAX_STEPS + 1) { arrayOfNulls<Best>(lastYield + 1) } }
    private val matchesInput = BooleanArray(count) { catalog.names[it] in inputNames }
    private val sources = Array(count) { Array(2) { arrayOfNulls<Array<Supply>>(MAX_STEPS) } }
    private val profit = Array(count) { arrayOfNulls<Result>(MAX_STEPS + 1) }
    private val hourly = Array(count) { arrayOfNulls<Result>(MAX_STEPS + 1) }
    private val percent = Array(count) { arrayOfNulls<Result>(MAX_STEPS + 1) }
    private val buy = Array(count) { DoubleArray(MAX_QUANTITY + 1).also { it.fill(Double.POSITIVE_INFINITY, 1) } }
    private val sell = Array(count) { DoubleArray((if (crocodile) 2 * maxYield else maxYield) + 1) }
    private val buyRate = DoubleArray(count)
    private val weeklySales = LongArray(count)
    private val fusionsPerHour = 3600.0 / maxOf(1, seconds)
    private val merged = arrayOfNulls<Purchase>(2 * MAX_STEPS)

    /**
     * Recipe index runs split into tasks by output. Within one action count a recipe only writes its own output's
     * slots and reads sources built before, so outputs can run side by side; each output's recipes stay in source
     * order inside one task, which keeps every tie broken exactly as in a single pass.
     */
    private val tasks: List<List<IntRange>> = run {
        val byOutput = LinkedHashMap<Int, MutableList<IntRange>>()
        var start = 0
        for (r in 1..catalog.recipeCount) {
            if (r == catalog.recipeCount || catalog.recipeOutput[r] != catalog.recipeOutput[start]) {
                byOutput.getOrPut(catalog.recipeOutput[start]) { ArrayList() }.add(start until r)
                start = r
            }
        }
        val n = if (catalog.recipeCount < PARALLEL_MIN) 1 else PARALLELISM * 4
        val out = List(n) { ArrayList<IntRange>() }
        val load = LongArray(n)
        for (runs in byOutput.values.sortedByDescending { it.sumOf { r -> r.last - r.first + 1 } }) {
            val i = load.indices.minBy { load[it] }
            out[i].addAll(runs)
            load[i] += runs.sumOf { (it.last - it.first + 1).toLong() }
        }
        out.filter { it.isNotEmpty() }
    }

    init {
        for (i in 0 until count) {
            val price = market[catalog.ids[i]] ?: continue
            val book = price.book ?: continue
            buyRate[i] = (if (mode.instantBuy) book.buyMovingWeek else book.sellMovingWeek) / HOURS_PER_WEEK
            weeklySales[i] = maxOf(0L, if (mode.instantSell) book.sellMovingWeek else book.buyMovingWeek)
            fill(buy[i], if (mode.instantBuy) book.sellOffers else emptyList(), price.instantSell, mode.instantBuy, 1.0)
            fill(sell[i], if (mode.instantSell) book.buyOrders else emptyList(), price.sellOffer, mode.instantSell, 1 - tax / 100)
        }
    }

    private fun rank(): Rankings {
        for (steps in 1..MAX_STEPS) {
            buildSources(steps - 1)
            if (tasks.size <= 1) {
                tasks.firstOrNull()?.let { runRecipes(it, steps, merged) }
                continue
            }
            // get() rethrows a task's failure and makes its writes visible before the next action count reads them.
            for (f in POOL.invokeAll(tasks.map { runs -> Callable { runRecipes(runs, steps, arrayOfNulls(2 * MAX_STEPS)) } })) f.get()
        }
        return Rankings(opportunities(profit), opportunities(hourly), opportunities(percent), inputNames)
    }

    private fun runRecipes(runs: List<IntRange>, steps: Int, scratch: Array<Purchase?>) {
        for (range in runs) for (r in range) {
            val a = catalog.recipeFirst[r]
            val b = catalog.recipeSecond[r]
            if (a == b) {
                for (supply in sources[a][1][steps - 1]!!) consider(r, supply, null, steps, scratch)
                continue
            }
            for (left in 0 until steps) {
                val seconds = sources[b][0][steps - 1 - left]!!
                if (seconds.isEmpty()) continue
                for (first in sources[a][0][left]!!) for (second in seconds) consider(r, first, second, steps, scratch)
            }
        }
    }

    private fun buildSources(steps: Int) {
        for (id in 0 until count) for (slot in 0..1) {
            val amount = catalog.amounts[id] * (slot + 1)
            val choices = ArrayList<Supply>()
            if (steps == 0 && buy[id][amount].isFinite()) choices.add(Supply(null, 0, arrayOf(Purchase(id, amount))))
            var repeats = 1
            while (repeats <= amount && repeats <= steps) {
                if (steps % repeats == 0) {
                    addSources(choices, intermediates[id][steps / repeats], amount, repeats, id)
                    matching?.let { addSources(choices, it[id][steps / repeats], amount, repeats, id) }
                }
                repeats++
            }
            sources[id][slot][steps] = choices.toTypedArray()
        }
    }

    private fun addSources(choices: MutableList<Supply>, options: Array<Best?>, amount: Int, repeats: Int, id: Int) {
        for (yieldUnits in 1 until options.size) {
            val best = options[yieldUnits] ?: continue
            if ((repeats - 1) * yieldUnits >= amount * FusionYield.SCALE) continue
            val rest = maxOf(0, amount - repeats * yieldUnits / FusionYield.SCALE)
            addSource(choices, best.cheap, repeats, id, rest)
            if (best.fast !== best.cheap) addSource(choices, best.fast, repeats, id, rest)
        }
    }

    private fun addSource(choices: MutableList<Supply>, plan: Plan?, repeats: Int, id: Int, rest: Int) {
        if (plan == null || !buy[id][rest].isFinite()) return
        if (repeats == 1 && rest == 0) {
            choices.add(Supply(plan, repeats, plan.purchases))
            return
        }
        val scaled = Array(plan.purchases.size) { Purchase(plan.purchases[it].shard, plan.purchases[it].quantity * repeats) }
        val purchases = if (rest == 0) scaled else copyMerged(merged, merge(scaled, arrayOf(Purchase(id, rest)), merged))
        choices.add(Supply(plan, repeats, purchases))
    }

    private fun consider(recipe: Int, first: Supply, second: Supply?, steps: Int, merged: Array<Purchase?>) {
        val usesMerged = second != null
        val n = if (second != null) merge(first.purchases, second.purchases, merged) else first.purchases.size
        val purchases: Array<out Purchase?> = if (usesMerged) merged else first.purchases
        var cost = 0.0
        var inputRate = Double.POSITIVE_INFINITY
        var usesInput = false
        for (i in 0 until n) {
            val p = purchases[i]!!
            if (p.quantity > MAX_QUANTITY) return
            val price = buy[p.shard][p.quantity]
            if (!price.isFinite()) return
            usesInput = usesInput or matchesInput[p.shard]
            cost += price
            inputRate = minOf(inputRate, buyRate[p.shard] / p.quantity)
        }
        val id = catalog.recipeOutput[recipe]
        val baseYield = catalog.recipeYield[recipe]
        val boosted = crocodile && catalog.recipeReptile(recipe)
        val yieldUnits = FusionYield.expected(baseYield, boosted)
        var revenue = sell[id][baseYield]
        if (boosted && revenue > 0) {
            // The bonus is a second stack; shards past the visible bids have no quoted value.
            var doubled = revenue
            for (qty in baseYield + 1..2 * baseYield) doubled = maxOf(doubled, sell[id][qty])
            revenue += (doubled - revenue) / FusionYield.SCALE
        }
        val gain = revenue - cost
        val rate = minOf(fusionsPerHour / steps, minOf(inputRate, weeklySales[id] / HOURS_PER_WEEK / (yieldUnits.toDouble() / FusionYield.SCALE)))
        val coinsPerHour = gain * rate
        val profitPercent = gain / cost * 100
        val byYield = (if (usesInput) matching!! else intermediates)[id][steps]
        var best = byYield[yieldUnits]
        val cheaper = steps < MAX_STEPS && (best == null || cost < best.cheap!!.cost || (cost == best.cheap!!.cost && inputRate > best.cheap!!.inputRate))
        val faster = steps < MAX_STEPS && (best == null || inputRate > best.fast!!.inputRate || (inputRate == best.fast!!.inputRate && cost < best.fast!!.cost))
        val bestProfit = profit[id][steps]
        val bestHourly = hourly[id][steps]
        val bestPercent = percent[id][steps]
        val eligible = gain > 0 && (matching == null || usesInput)
        val moreProfit = eligible && (bestProfit == null || gain > bestProfit.profit || (gain == bestProfit.profit && coinsPerHour > bestProfit.hourly))
        val moreHourly = eligible && (bestHourly == null || coinsPerHour > bestHourly.hourly || (coinsPerHour == bestHourly.hourly && gain > bestHourly.profit))
        val morePercent = eligible && cost > 0 && profitPercent.isFinite() &&
            (bestPercent == null || profitPercent > bestPercent.percent || (profitPercent == bestPercent.percent && gain > bestPercent.profit))
        if (!cheaper && !faster && !moreProfit && !moreHourly && !morePercent) return

        val plan = Plan(recipe, first, second, if (usesMerged) copyMerged(merged, n) else first.purchases, cost, inputRate, steps)
        if (cheaper || faster) {
            if (best == null) best = Best(null, null).also { byYield[yieldUnits] = it }
            if (cheaper) best.cheap = plan
            if (faster) best.fast = plan
        }
        if (moreProfit || moreHourly || morePercent) {
            val result = Result(plan, revenue, rate, gain, coinsPerHour, profitPercent)
            if (moreProfit) profit[id][steps] = result
            if (moreHourly) hourly[id][steps] = result
            if (morePercent) percent[id][steps] = result
        }
    }

    /** Merges two shard-sorted shopping lists into [merged]; returns the length. */
    private fun merge(a: Array<Purchase>, b: Array<Purchase>, merged: Array<Purchase?>): Int {
        var i = 0
        var j = 0
        var size = 0
        while (i < a.size || j < b.size) {
            merged[size++] = when {
                j == b.size || (i < a.size && a[i].shard < b[j].shard) -> a[i++]
                i == a.size || b[j].shard < a[i].shard -> b[j++]
                else -> Purchase(a[i].shard, a[i++].quantity + b[j++].quantity)
            }
        }
        return size
    }

    private fun copyMerged(merged: Array<Purchase?>, n: Int): Array<Purchase> = Array(n) { merged[it]!! }

    private fun opportunities(results: Array<Array<Result?>>): List<Opportunity> {
        val out = ArrayList<Opportunity>()
        for (shard in results) for (result in shard) {
            if (result == null) continue
            val plan = result.plan
            val route = ArrayList<FusionStep>()
            addSteps(plan, 1, route)
            val output = catalog.recipeOutput[plan.recipe]
            out.add(Opportunity(catalog.names[output], catalog.recipeYield[plan.recipe], plan.steps, plan.cost, result.revenue,
                result.rate, plan.purchases.map { Ingredient(catalog.names[it.shard], it.quantity) }, route,
                weeklySales[output], crocodile && catalog.recipeReptile(plan.recipe)))
        }
        return out
    }

    private fun addSteps(plan: Plan, repeats: Int, route: MutableList<FusionStep>) {
        plan.first.plan?.let { addSteps(it, repeats * plan.first.repeats, route) }
        plan.second?.let { s -> s.plan?.let { addSteps(it, repeats * s.repeats, route) } }
        val r = plan.recipe
        val a = catalog.recipeFirst[r]
        val b = catalog.recipeSecond[r]
        route.add(FusionStep(Ingredient(catalog.names[a], catalog.amounts[a]), Ingredient(catalog.names[b], catalog.amounts[b]),
            Ingredient(catalog.names[catalog.recipeOutput[r]], catalog.recipeYield[r]), repeats))
    }

    companion object {
        const val MAX_STEPS = 5
        private const val MAX_QUANTITY = MAX_STEPS * 10
        private const val HOURS_PER_WEEK = 168.0
        private const val PARALLEL_MIN = 2_000
        /** Leaves a core for the game; at most 4 so a ranking never takes the whole machine. */
        private val PARALLELISM = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        private val POOL: ExecutorService = Executors.newFixedThreadPool(PARALLELISM) { task ->
            Thread(task, "geileraddons-fusion-rank").also { it.isDaemon = true; it.priority = Thread.NORM_PRIORITY - 1 }
        }

        /**
         * Ranks every route. [input] limits the list to routes that use a shard named like it (an exact name wins over
         * a part of a name; a trailing " shard" is ignored). [tax] is in percent, [seconds] is the time per fusion.
         */
        @JvmStatic
        fun rank(catalog: FusionCatalog, market: Map<String, ShardPrice>, mode: FusionMode, tax: Double, seconds: Int,
                 input: String = "", crocodile: Boolean = false): Rankings {
            val names = inputNames(catalog, input) ?: return Rankings.EMPTY
            return FusionRanker(catalog, market, mode, tax, seconds, names, crocodile).rank()
        }

        /** Null when [input] is not empty and no shard matches it. */
        @JvmStatic
        fun inputNames(catalog: FusionCatalog, input: String): Set<String>? {
            val query = input.trim().lowercase(Locale.ROOT).replaceFirst(Regex("\\s+shard$"), "")
            if (query.isEmpty()) return emptySet()
            catalog.names.firstOrNull { it.equals(query, ignoreCase = true) }?.let { return setOf(it) }
            return catalog.names.filter { it.lowercase(Locale.ROOT).contains(query) }.toSet().ifEmpty { null }
        }

        /** Units [prices] (index = quantity) cost or earn: a flat order price, or a walk down the visible book. */
        private fun fill(prices: DoubleArray, levels: List<BookLevel>, orderPrice: Double, instant: Boolean, multiplier: Double) {
            if (!instant) {
                if (orderPrice > 0 && orderPrice.isFinite()) for (i in 1 until prices.size) prices[i] = i * orderPrice * multiplier
                return
            }
            var filled = 0
            var total = 0.0
            for (level in levels) {
                val amount = minOf(level.amount, (prices.size - 1 - filled).toLong()).toInt()
                repeat(amount) {
                    total += level.price
                    prices[++filled] = total * multiplier
                }
                if (filled == prices.size - 1) return
            }
        }
    }
}
