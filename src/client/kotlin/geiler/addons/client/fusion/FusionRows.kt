package geiler.addons.client.fusion

import geiler.addons.client.utility.CoinFormat
import java.util.Locale

/** One table row: an output shard and its routes (one per step count), best first by the active sort. */
class FusionGroup(val output: String, val routes: List<Opportunity>) {
    val best: Opportunity get() = routes.first()
}

/** A line of a planned route as copied or pinned; [heading] lines start a section. */
data class RouteLine(val text: String, val heading: Boolean)

object FusionRows {
    private val PROFIT: Comparator<Opportunity> = compareByDescending<Opportunity> { it.profit }.thenBy { it.output }.thenBy { it.steps }

    @JvmStatic
    fun comparator(sort: FusionSort): Comparator<Opportunity> = when (sort) {
        FusionSort.PROFIT -> PROFIT
        FusionSort.HOURLY -> compareByDescending<Opportunity> { it.profitPerHour }.then(PROFIT)
        FusionSort.PERCENT -> compareByDescending<Opportunity> { it.profitPercent }.then(PROFIT)
        FusionSort.SALES -> compareByDescending<Opportunity> { it.weeklySales }.then(PROFIT)
    }

    /** Routes for [sort], limited to [steps] actions (0 = any) and outputs containing [outputQuery], grouped by output. */
    @JvmStatic
    fun group(rankings: Rankings, sort: FusionSort, steps: Int, outputQuery: String): List<FusionGroup> {
        val name = outputQuery.trim().lowercase(Locale.ROOT)
        val order = comparator(sort)
        return rankings.forSort(sort).asSequence()
            .filter { steps == 0 || it.steps == steps }
            .filter { it.output.lowercase(Locale.ROOT).contains(name) }
            .sortedWith(order)
            .groupBy { it.output }
            .map { (output, routes) -> FusionGroup(output, routes) }
    }

    /**
     * The shopping list and fusion order for [target] of [output], shared by Copy route and the pinned HUD. [cost] is
     * left out when the visible book cannot price it.
     */
    @JvmStatic
    fun routeText(output: String, target: Int, batch: FusionBatch, crocodile: Boolean, cost: Double): List<RouteLine> {
        val out = ArrayList<RouteLine>()
        out += RouteLine("$output Shard - target $target", true)
        if (batch.expectedOutput > batch.output) out += RouteLine("Average output ${trim(batch.expectedOutput)} · base output ${batch.output}", false)
        if (cost.isFinite()) out += RouteLine("Buy cost ${CoinFormat.coins(cost)}", false)
        out += RouteLine(if (crocodile) "Estimated materials to buy" else "Materials to buy", true)
        for (m in batch.materials) out += RouteLine("${m.amount}× ${m.name} Shard", false)
        out += RouteLine("Fusion order", true)
        for ((i, step) in batch.steps.withIndex()) out += RouteLine("${i + 1}. ${stepText(step.first, step.second, step.output, step.repeats)}", false)
        return out
    }

    @JvmStatic
    fun stepText(first: Ingredient, second: Ingredient, output: Ingredient, repeats: Int): String =
        "${repeats}× (${first.amount} ${first.name} + ${second.amount} ${second.name} → ${output.amount} ${output.name})"

    @JvmStatic
    fun trim(value: Double): String = if (value == Math.rint(value)) value.toLong().toString() else String.format(Locale.ROOT, "%.2f", value)
}
