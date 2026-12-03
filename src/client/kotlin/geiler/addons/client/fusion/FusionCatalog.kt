package geiler.addons.client.fusion

import com.google.gson.JsonParser
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader

/**
 * The bundled shard fusion recipes (SkyShards data, MIT; `tools/fusion_data_compact.py` builds the file). Shards and
 * recipes are plain arrays indexed by number; recipe order is the source order, which decides ties when ranking.
 */
class FusionCatalog(
    val ids: Array<String>,
    val names: Array<String>,
    /** How many of the shard one fusion takes. */
    val amounts: IntArray,
    val reptile: BooleanArray,
    val recipeFirst: IntArray,
    val recipeSecond: IntArray,
    val recipeOutput: IntArray,
    val recipeYield: IntArray,
) {
    val shardCount: Int get() = ids.size
    val recipeCount: Int get() = recipeOutput.size
    private val byName: Map<String, Int> = names.withIndex().associate { (i, name) -> name to i }

    fun index(name: String): Int = byName[name] ?: -1

    fun reptile(name: String): Boolean = byName[name]?.let { reptile[it] } ?: false

    fun recipeReptile(recipe: Int): Boolean = reptile[recipeFirst[recipe]] || reptile[recipeSecond[recipe]]

    companion object {
        private const val RESOURCE = "/geileraddons/fusion/fusion-data.json"
        @Volatile private var cached: FusionCatalog? = null

        /** The bundled catalog, read once; call off the client thread (about 1 MB of JSON). */
        @JvmStatic
        fun load(): FusionCatalog = cached ?: synchronized(this) {
            cached ?: (FusionCatalog::class.java.getResourceAsStream(RESOURCE) ?: throw IOException("Fusion catalog is missing"))
                .use { parse(InputStreamReader(it, Charsets.UTF_8)) }.also { cached = it }
        }

        /** Reads the compact format: `shards` = [[id, name, amount, reptile]], `recipes` = [[output, yield, a, b, a, b, ...]]. */
        @JvmStatic
        fun parse(reader: Reader): FusionCatalog {
            val root = JsonParser.parseReader(reader).asJsonObject
            val shards = root.getAsJsonArray("shards")
            val n = shards.size()
            val ids = Array(n) { shards[it].asJsonArray[0].asString }
            val names = Array(n) { shards[it].asJsonArray[1].asString }
            val amounts = IntArray(n) { shards[it].asJsonArray[2].asInt }
            val reptile = BooleanArray(n) { shards[it].asJsonArray[3].asInt != 0 }
            val groups = root.getAsJsonArray("recipes")
            var total = 0
            for (g in groups) total += (g.asJsonArray.size() - 2) / 2
            val first = IntArray(total)
            val second = IntArray(total)
            val output = IntArray(total)
            val yields = IntArray(total)
            var r = 0
            for (g in groups) {
                val a = g.asJsonArray
                val out = a[0].asInt
                val quantity = a[1].asInt
                require(out in 0 until n && quantity > 0) { "bad recipe group" }
                var i = 2
                while (i + 1 < a.size()) {
                    first[r] = a[i].asInt
                    second[r] = a[i + 1].asInt
                    require(first[r] in 0 until n && second[r] in 0 until n) { "bad recipe input" }
                    output[r] = out
                    yields[r] = quantity
                    r++
                    i += 2
                }
            }
            return FusionCatalog(ids, names, amounts, reptile, first, second, output, yields)
        }
    }
}
