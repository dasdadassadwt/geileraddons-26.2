package geiler.addons.client.hunting

import java.util.Locale

/**
 * Hunting Profit Tracker without Minecraft types: which chat lines gave shards, how many, and which `/ga hunting`
 * entry they belong to.
 * The line formats are the ones SkyHanni's attribute shard data matches (LGPL-2.1, patterns only, rewritten here).
 * Not counted: fusion results (they use up shards) and "sent to your Hunting Box" lines (they repeat a catch).
 */
object HuntingProfitRules {
    private val PATTERNS = listOf(
        // CAPTURE! You caught a Solsnatcher and gained 2x Solsnatcher Shard!
        Regex("""^CAPTURE! You (?:caught an?|found) .+ and (?:gained|as a reward (?:he|she|they|it) gave you) (?:an?|(\d+)x) (.+?) Shards?!$"""),
        // You caught x2 Bal Shards! / You caught an Invisibug Shard!
        Regex("""^You caught(?: an?)?(?: x(\d+))? (.+?) Shards?!$"""),
        // GOOD CATCH! You caught Water Snake Shard x3! (a private-use icon may lead the line)
        Regex("""^\W*\w+ CATCH! You caught(?: an?)? (.+?) Shard(?: x(\d+))?!$"""),
        // LOOT SHARE! You received 2x Parakeet Shard from someone catching a Parakeet!
        Regex("""^LOOT SHARE!? You received (?:an?|(\d+)x?) (.+?) Shards? (?:for assisting .*|from .*)!$"""),
        // CHARM! You charmed the Haggard and received 3 Haggard Shards!
        Regex("""^CHARM! You charmed the .+ and received (\d+) (.+?) Shards?!$"""),
    )

    /** One-shard lines: floor drop, boss contribution, and the "given" line (last: it can name anything). */
    private val SINGLE = listOf(
        Regex("""^FLOOR DROP! You found (.+?) Shard on the ground!$"""),
        Regex("""^SHARD! Your contribution earned you the (.+?) Shard!$"""),
        Regex("""^You have been given a (.+?)!$"""),
    )

    /** One shard gain: the shard's display name (`Bal`) and how many; [unsure]: count it only if that shard exists. */
    class Gain @JvmOverloads constructor(val shard: String, val amount: Int, val unsure: Boolean = false)

    @JvmStatic
    fun parse(line: String): Gain? {
        val text = line.trim()
        PATTERNS.forEachIndexed { index, pattern ->
            val m = pattern.find(text) ?: return@forEachIndexed
            // The fishing line names the shard before the count; the others name the count first.
            val (count, name) = if (index == 2) m.groupValues[2] to m.groupValues[1] else m.groupValues[1] to m.groupValues[2]
            val amount = count.toIntOrNull() ?: 1
            if (amount in 1..999 && name.isNotBlank()) return Gain(name.trim(), amount)
        }
        SINGLE.forEachIndexed { index, pattern ->
            pattern.find(text)?.let { return Gain(it.groupValues[1].trim(), 1, index == SINGLE.lastIndex) }
        }
        return null
    }

    /** Shard display name to bazaar id, case-insensitive (`bal` -> `SHARD_BAL`). */
    @JvmStatic
    fun key(name: String): String = name.trim().lowercase(Locale.ROOT)

    /**
     * The all-time total the tracker saved to `hunting-profit-total.json` before the shared profit panel, read once by
     * the import; a file from before shards were saved loads with none.
     */
    class TotalTime {
        var activeMs = 0L
            private set
        var mobs = 0
            private set
        @com.google.gson.annotations.SerializedName("counts")
        private var savedCounts: LinkedHashMap<String, Int>? = LinkedHashMap()

        /** Shards by display name; never null, even when the file held `"counts": null`. */
        val counts: LinkedHashMap<String, Int>
            get() = savedCounts ?: LinkedHashMap<String, Int>().also { savedCounts = it }

        fun total(): Int = counts.values.fold(0L) { sum, n -> sum + n }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** One `/ga hunting` method or group the tracker times on its own: [key] is stable, [name] is shown. */
    class MethodRef(val key: String, val name: String)

    /**
     * The `/ga hunting` entry a gained shard belongs to: its group when it is in one, else its own row; null when the
     * shard is not in the list. [bazaarId] is the shard's product id (`SHARD_BAL`).
     */
    @JvmStatic
    fun methodOf(bazaarId: String?, methods: List<HuntingMethods.Method>, groups: List<HuntingMethods.Group>): MethodRef? {
        if (bazaarId == null) return null
        val method = methods.firstOrNull { it.shardId.equals(bazaarId, ignoreCase = true) } ?: return null
        val group = method.group?.let { id -> groups.firstOrNull { it.id == id } }
        if (group != null) return MethodRef("group:${group.id}", group.name)
        return MethodRef("shard:${method.shardId}", method.mob.ifBlank { method.name.removeSuffix(" Shard") })
    }
}
