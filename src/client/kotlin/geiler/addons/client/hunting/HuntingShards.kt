package geiler.addons.client.hunting

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import java.io.IOException
import java.io.InputStreamReader
import java.util.Locale

/**
 * The shards caught from mobs with a Black Hole, Lasso or Fishing Net, for the Shards menu of Hunting Methods
 * (SkyShards data, MIT; `tools/hunting_shards_compact.py` builds the file).
 */
object HuntingShards {
    /** [mobs] is empty when the source names none (the shard is named after its mob then); [other] are its other sources. */
    class Shard(val shardId: String, val name: String, val tools: List<String>, val mobs: List<String>, val other: List<String>)

    /** NaN is an unknown price. */
    class Row(val shard: Shard, val sellOffer: Double, val instantSell: Double)

    /** Obtain-method filters: a catch tool by name, or text found in one of the other sources. */
    enum class Method(val label: String, private val tool: String?, private val source: String = "") {
        BLACK_HOLE("Black Hole", "Black Hole"), LASSO("Lasso", "Lasso"), FISHING_NET("Fishing Net", "Fishing Net"),
        TRAPS("Traps", null, "Hunting Traps"), FUSION("Fusion", null, "Fusing "), TREE_GIFTS("Tree Gifts", null, "Tree Gifts"),
        KUUDRA("Kuudra", null, "Kuudra");

        fun matches(shard: Shard): Boolean = if (tool != null) tool in shard.tools else shard.other.any { source in it }
    }

    enum class Column(val label: String) { SHARD("Shard"), OFFER("Offer"), INSTA("Insta") }

    private const val RESOURCE = "/geileraddons/hunting/hunting-shards.json"
    private val bundled: List<Shard> by lazy(::load)

    @JvmStatic
    fun all(): List<Shard> = bundled

    private fun load(): List<Shard> {
        val stream = HuntingShards::class.java.getResourceAsStream(RESOURCE) ?: throw IOException("Hunting shard list is missing")
        val root = InputStreamReader(stream, Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
        fun strings(array: JsonArray): List<String> = array.map { it.asString }
        return root.getAsJsonArray("shards").map { it.asJsonArray }.map {
            Shard(it[0].asString, it[1].asString, strings(it[2].asJsonArray), strings(it[3].asJsonArray), strings(it[4].asJsonArray))
        }
    }

    /**
     * Shards whose name or mob contains [query] (any case) and that any of [methods] gives (empty = all), sorted by
     * [column]; unknown prices go last.
     */
    @JvmStatic
    fun view(shards: List<Shard>, prices: Map<String, ShardPrice>, query: String, methods: Set<Method>, column: Column, descending: Boolean): List<Row> {
        val q = query.trim().lowercase(Locale.ROOT)
        val rows = shards.filter { s ->
            (methods.isEmpty() || methods.any { it.matches(s) }) && (s.mobs + s.name).any { it.lowercase(Locale.ROOT).contains(q) }
        }.sortedBy { it.name }.map { s ->
            val p = prices[s.shardId]
            Row(s, p?.sellOffer?.takeIf { it > 0.0 } ?: Double.NaN, p?.instantSell?.takeIf { it > 0.0 } ?: Double.NaN)
        }
        if (column == Column.SHARD) return if (descending) rows.reversed() else rows
        val value: (Row) -> Double = { if (column == Column.OFFER) it.sellOffer else it.instantSell }
        val (unknown, known) = rows.partition { value(it).isNaN() }
        return (if (descending) known.sortedByDescending(value) else known.sortedBy(value)) + unknown
    }
}
