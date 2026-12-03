package geiler.addons.client.fusion

import geiler.addons.client.hunting.BookLevel
import geiler.addons.client.hunting.ShardPrice
import java.util.PriorityQueue

/** A shopping list and fusion order for a target amount of a route's output. */
data class FusionBatch(val output: Int, val actions: Long, val materials: List<Ingredient>, val steps: List<FusionStep>, val expectedOutput: Double) {
    companion object {
        const val MAX_TARGET = 999_999

        /** Scales [route] to [target], working back from the output and using intermediate output before buying more. */
        @JvmStatic
        fun plan(route: Opportunity, target: Int, crocodile: Boolean, catalog: FusionCatalog): FusionBatch {
            require(target in 1..MAX_TARGET) { "Target amount out of range" }
            val finalYield = yieldOf(route.route.last(), crocodile, catalog)
            val batches = FusionYield.repeatsFor(target, finalYield)
            val needed = LinkedHashMap<String, Int>()
            needed[route.output] = target
            val reversed = ArrayList<FusionStep>()
            var actions = 0
            for (step in route.route.asReversed()) {
                val output = step.output.name
                val demand = needed[output] ?: 0
                val yieldUnits = yieldOf(step, crocodile, catalog)
                val repeats = minOf(step.repeats * batches, FusionYield.repeatsFor(demand, yieldUnits))
                if (repeats == 0) continue
                val missing = demand - (repeats.toLong() * yieldUnits / FusionYield.SCALE).toInt()
                if (missing > 0) needed[output] = missing else needed.remove(output)
                needed.merge(step.first.name, repeats * step.first.amount, Int::plus)
                needed.merge(step.second.name, repeats * step.second.amount, Int::plus)
                reversed.add(step.copy(repeats = repeats))
                actions += repeats
            }
            return FusionBatch(batches * route.yield, actions.toLong(), needed.map { Ingredient(it.key, it.value) },
                reversed.asReversed().toList(), batches.toDouble() * finalYield / FusionYield.SCALE)
        }

        @JvmStatic
        fun yieldOf(step: FusionStep, crocodile: Boolean, catalog: FusionCatalog): Int = FusionYield.expected(step.output.amount,
            crocodile && (catalog.reptile(step.first.name) || catalog.reptile(step.second.name)))
    }
}

/**
 * Reprices a batch's shopping list, swapping inputs for fusions where that is cheaper (up to [PREP_DEPTH] levels,
 * [RECIPE_CHOICES] shortlisted recipes per shard, [MAX_REPLACEMENTS] swaps). Every direct recipe is repriced at its
 * exact quantity; deeper chains are shortlisted by approximate unit cost.
 */
class FusionBulkOptimizer private constructor(
    private val catalog: FusionCatalog,
    market: Map<String, ShardPrice>,
    private val mode: FusionMode,
    target: Int,
    private val startingInputs: Set<String>,
    private val crocodile: Boolean,
) {
    /** [purchaseCost] is the optimized list; [originalCost] the plain batch list (infinite when the book runs out). */
    class Result(val batch: FusionBatch, val purchaseCost: Double, val originalCost: Double)

    private data class Quote(val cost: Double, val missing: Long) {
        fun betterThan(other: Quote): Boolean = missing < other.missing || (missing == other.missing && cost < other.cost - 0.0001)
        operator fun plus(other: Quote) = Quote(cost + other.cost, missing + other.missing)
        fun completeCost(): Double = if (missing == 0L) cost else Double.POSITIVE_INFINITY
    }

    private class Source(val purchases: Map<Int, Int>, val steps: List<FusionStep>)
    private data class Demand(val shard: Int, val amount: Int, val depth: Int)
    private class Ranked(val recipe: Int, val perShard: Double)

    private val count = catalog.shardCount
    private val orderPrice = DoubleArray(count) { market[catalog.ids[it]]?.instantSell ?: 0.0 }
    private val offers: Array<List<BookLevel>> = Array(count) { market[catalog.ids[it]]?.book?.sellOffers ?: emptyList() }
    private val byOutput: Array<MutableList<Int>> = Array(count) { ArrayList() }
    private val ranked = ArrayList<List<List<Ranked>>>()
    private val memo = HashMap<Demand, Source>()

    init {
        val unit = DoubleArray(count) {
            val sample = price(it, target.toLong())
            val priced = target - sample.missing
            if (priced == 0L) Double.POSITIVE_INFINITY else sample.cost / priced
        }
        for (r in 0 until catalog.recipeCount) byOutput[catalog.recipeOutput[r]].add(r)
        rankRecipes(unit)
    }

    private fun rankRecipes(start: DoubleArray) {
        var unit = start
        ranked.add(emptyList())
        val order = Comparator.comparingDouble<Ranked> { it.perShard }
        for (depth in 1..PREP_DEPTH) {
            val next = unit.copyOf()
            val layer = ArrayList<List<Ranked>>(count)
            for (i in 0 until count) {
                val choices = PriorityQueue(RECIPE_CHOICES, order.reversed())
                for (r in byOutput[i]) {
                    val a = catalog.recipeFirst[r]
                    val b = catalog.recipeSecond[r]
                    val cost = (unit[a] * catalog.amounts[a] + unit[b] * catalog.amounts[b]) / (yieldUnits(r).toDouble() / FusionYield.SCALE)
                    if (!cost.isFinite() || (choices.size == RECIPE_CHOICES && cost >= choices.element().perShard)) continue
                    if (choices.size == RECIPE_CHOICES) choices.remove()
                    choices.add(Ranked(r, cost))
                    next[i] = minOf(next[i], cost)
                }
                layer.add(choices.sortedWith(order))
            }
            ranked.add(layer)
            unit = next
        }
    }

    private fun optimize(base: FusionBatch): Result {
        val purchases = LinkedHashMap<Int, Int>()
        for (item in base.materials) {
            val shard = catalog.index(item.name)
            if (shard < 0) return Result(base, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
            purchases.merge(shard, item.amount, Int::plus)
        }
        var plan = Source(purchases, base.steps)
        val original = quote(purchases).completeCost()
        repeat(MAX_REPLACEMENTS) {
            var best = plan
            var bestPrice = quote(plan.purchases)
            // When two recipes want the same cheap stock, the larger saving goes first.
            for ((shard, amount) in plan.purchases) {
                if (catalog.names[shard] in startingInputs) continue
                val remaining = LinkedHashMap(plan.purchases).apply { remove(shard) }
                val candidate = bestSource(shard, amount, PREP_DEPTH, remaining, plan)
                if (candidate === plan) continue
                val price = quote(candidate.purchases)
                if (price.betterThan(bestPrice)) {
                    best = candidate
                    bestPrice = price
                }
            }
            if (best === plan) return finish(base, plan, original)
            plan = best
        }
        return finish(base, plan, original)
    }

    private fun finish(base: FusionBatch, plan: Source, original: Double): Result {
        val materials = plan.purchases.map { Ingredient(catalog.names[it.key], it.value) }
        return Result(FusionBatch(base.output, plan.steps.sumOf { it.repeats.toLong() }, materials, plan.steps, base.expectedOutput),
            quote(plan.purchases).completeCost(), original)
    }

    private fun source(shard: Int, amount: Int, depth: Int): Source {
        if (depth == 0 || catalog.names[shard] in startingInputs) return Source(mapOf(shard to amount), emptyList())
        val key = Demand(shard, amount, depth)
        memo[key]?.let { return it }
        return bestSource(shard, amount, depth, emptyMap(), Source(mapOf(shard to amount), emptyList())).also { memo[key] = it }
    }

    private fun bestSource(shard: Int, amount: Int, depth: Int, remaining: Map<Int, Int>, original: Source): Source {
        var best = original
        var bestPrice = quote(original.purchases)
        fun offer(candidate: Source?) {
            if (candidate == null) return
            val price = quote(candidate.purchases)
            if (price.betterThan(bestPrice)) {
                best = candidate
                bestPrice = price
            }
        }
        if (depth == PREP_DEPTH) {
            for (r in byOutput[shard]) {
                val repeats = bestDirectRepetitions(r, amount, remaining)
                if (repeats == 0) continue
                offer(prepare(r, amount, amount - produced(amount, repeats, yieldUnits(r)), 0, remaining))
            }
        }
        for (choice in ranked[depth][shard]) {
            val cheap = minOf(amount.toLong(), cheaperOffers(shard, choice.perShard)).toInt()
            offer(prepare(choice.recipe, amount, 0, depth - 1, remaining))
            // Keep the cheaper part of the visible book and fuse the rest.
            if (cheap > 0 && cheap < amount && mode.instantBuy) offer(prepare(choice.recipe, amount, cheap, depth - 1, remaining))
        }
        if (best === original || original.steps.isEmpty()) return best
        return Source(best.purchases, best.steps + original.steps)
    }

    private fun bestDirectRepetitions(recipe: Int, amount: Int, remaining: Map<Int, Int>): Int {
        val yieldUnits = yieldUnits(recipe)
        val full = (amount.toLong() * FusionYield.SCALE / yieldUnits).toInt()
        val period = if (yieldUnits % FusionYield.SCALE == 0) 1 else FusionYield.SCALE
        var count = 0
        var best = directQuote(recipe, amount, 0, remaining)
        // Each residue class adds a whole number of shards per period, so marginal savings fall off.
        var start = 0
        while (start < period && start <= full) {
            var low = 0
            var high = (full - start) / period
            while (low < high) {
                val mid = (low + high) ushr 1
                val repeats = start + mid * period
                if (directQuote(recipe, amount, repeats + period, remaining).betterThan(directQuote(recipe, amount, repeats, remaining))) low = mid + 1
                else high = mid
            }
            val repeats = start + low * period
            val quote = directQuote(recipe, amount, repeats, remaining)
            if (quote.betterThan(best)) {
                count = repeats
                best = quote
            }
            start++
        }
        val finish = FusionYield.repeatsFor(amount, yieldUnits)
        return if (finish > full && directQuote(recipe, amount, finish, remaining).betterThan(best)) finish else count
    }

    private fun directQuote(recipe: Int, amount: Int, repeats: Int, remaining: Map<Int, Int>): Quote {
        val a = catalog.recipeFirst[recipe]
        val b = catalog.recipeSecond[recipe]
        val total = price(catalog.recipeOutput[recipe], (amount - produced(amount, repeats, yieldUnits(recipe))).toLong())
        if (a == b) return total + price(a, (remaining[a] ?: 0) + repeats.toLong() * (catalog.amounts[a] + catalog.amounts[b]))
        return total + price(a, (remaining[a] ?: 0) + repeats.toLong() * catalog.amounts[a]) +
            price(b, (remaining[b] ?: 0) + repeats.toLong() * catalog.amounts[b])
    }

    private fun prepare(recipe: Int, amount: Int, buy: Int, depth: Int, remaining: Map<Int, Int>): Source? {
        val yieldUnits = yieldUnits(recipe)
        val repeats = FusionYield.repeatsFor(amount - buy, yieldUnits)
        val a = catalog.recipeFirst[recipe]
        val b = catalog.recipeSecond[recipe]
        return try {
            val first = source(a, Math.multiplyExact(repeats, catalog.amounts[a] + if (a == b) catalog.amounts[b] else 0), depth)
            val purchases = LinkedHashMap(remaining)
            first.purchases.forEach { (shard, qty) -> purchases.merge(shard, qty, Math::addExact) }
            val steps = ArrayList(first.steps)
            if (a != b) {
                val second = source(b, Math.multiplyExact(repeats, catalog.amounts[b]), depth)
                second.purchases.forEach { (shard, qty) -> purchases.merge(shard, qty, Math::addExact) }
                steps.addAll(second.steps)
            }
            val fromMarket = amount - produced(amount, repeats, yieldUnits)
            if (fromMarket > 0) purchases.merge(catalog.recipeOutput[recipe], fromMarket, Math::addExact)
            steps.add(FusionStep(Ingredient(catalog.names[a], catalog.amounts[a]), Ingredient(catalog.names[b], catalog.amounts[b]),
                Ingredient(catalog.names[catalog.recipeOutput[recipe]], catalog.recipeYield[recipe]), repeats))
            Source(purchases, steps)
        } catch (_: ArithmeticException) {
            null
        }
    }

    private fun produced(demand: Int, repeats: Int, yieldUnits: Int): Int = minOf(demand.toLong(), repeats.toLong() * yieldUnits / FusionYield.SCALE).toInt()

    private fun yieldUnits(recipe: Int): Int = FusionYield.expected(catalog.recipeYield[recipe], crocodile && catalog.recipeReptile(recipe))

    private fun quote(items: Map<Int, Int>): Quote {
        var cost = 0.0
        var missing = 0L
        for ((shard, amount) in items) {
            val p = price(shard, amount.toLong())
            cost += p.cost
            missing += p.missing
        }
        return Quote(cost, missing)
    }

    private fun price(shard: Int, units: Long): Quote {
        if (!mode.instantBuy) {
            val each = orderPrice[shard]
            return if (each > 0) Quote(each * units, 0) else Quote(0.0, units)
        }
        var amount = units
        var cost = 0.0
        for (offer in offers[shard]) {
            val fill = minOf(amount, offer.amount)
            cost += fill * offer.price
            amount -= fill
            if (amount == 0L) break
        }
        return Quote(cost, amount)
    }

    private fun cheaperOffers(shard: Int, price: Double): Long {
        var units = 0L
        for (offer in offers[shard]) {
            if (offer.price >= price) break
            units += offer.amount
        }
        return units
    }

    companion object {
        private const val PREP_DEPTH = 4
        private const val RECIPE_CHOICES = 6
        private const val MAX_REPLACEMENTS = 10

        /**
         * The optimized batch for [target] of [selected]. A shard in [startingInputs] (the input filter) stays an
         * outside purchase; if reusing intermediates removed it, the route repeats whole instead.
         */
        @JvmStatic
        fun optimize(catalog: FusionCatalog, selected: Opportunity, target: Int, market: Map<String, ShardPrice>, mode: FusionMode,
                     startingInputs: Set<String> = emptySet(), crocodile: Boolean = false): Result {
            var base = FusionBatch.plan(selected, target, crocodile, catalog)
            if (startingInputs.isNotEmpty() && base.materials.none { it.name in startingInputs }) {
                val batches = FusionYield.repeatsFor(target, FusionBatch.yieldOf(selected.route.last(), crocodile, catalog))
                base = FusionBatch(base.output, selected.steps.toLong() * batches,
                    selected.materials.map { it.copy(amount = it.amount * batches) },
                    selected.route.map { it.copy(repeats = it.repeats * batches) }, base.expectedOutput)
            }
            return FusionBulkOptimizer(catalog, market, mode, target, startingInputs, crocodile).optimize(base)
        }
    }
}
