package geiler.addons.client.hunting

import java.util.Locale

/**
 * Hunting Profit Tracker without Minecraft types: which chat lines gave shards, how many, and the session's value.
 * The line formats are the ones SkyHanni's attribute shard data matches (LGPL-2.1, patterns only, rewritten here).
 * Not counted: fusion results (they use up shards) and "sent to your Hunting Box" lines (they repeat a catch).
 */
object HuntingProfitRules {
    /** Price modes; the HUD click switches between them. */
    const val INSTA_SELL = "Insta-Sell"
    const val SELL_OFFER = "Sell Offer"

    private const val MIN_RATE_MS = 60_000L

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

    private const val LOOT_SHARE_INDEX = 3

    /**
     * One shard gain: the shard's display name (`Bal`), how many, and whether it was a mob you caught or charmed.
     * Loot share is a mob someone else caught, so it adds shards but not a mob.
     */
    class Gain @JvmOverloads constructor(val shard: String, val amount: Int, val mob: Boolean = true)

    @JvmStatic
    fun parse(line: String): Gain? {
        val text = line.trim()
        PATTERNS.forEachIndexed { index, pattern ->
            val m = pattern.find(text) ?: return@forEachIndexed
            // The fishing line names the shard before the count; the others name the count first.
            val (count, name) = if (index == 2) m.groupValues[2] to m.groupValues[1] else m.groupValues[1] to m.groupValues[2]
            val amount = count.toIntOrNull() ?: 1
            if (amount in 1..999 && name.isNotBlank()) return Gain(name.trim(), amount, index != LOOT_SHARE_INDEX)
        }
        return null
    }

    /** Shard display name to bazaar id, case-insensitive (`bal` -> `SHARD_BAL`). */
    @JvmStatic
    fun key(name: String): String = name.trim().lowercase(Locale.ROOT)

    /**
     * Shards gained in one session. Time only runs while hunting: after [pauseMs] without a gain the clock stops
     * ([isPaused]), and a gap between gains counts at most [pauseMs], so a break does not drag the rates down.
     */
    class Session(private val pauseMs: Long) {
        val counts = LinkedHashMap<String, Int>()
        var activeMs = 0L
            private set
        var mobs = 0
            private set
        private var lastMs = -1L

        fun add(gain: Gain, nowMs: Long) {
            if (lastMs >= 0) activeMs += (nowMs - lastMs).coerceIn(0L, pauseMs)
            lastMs = nowMs
            counts.merge(gain.shard, gain.amount, Int::plus)
            if (gain.mob) mobs++
        }

        /** Active time including the running gap since the last gain (capped). */
        fun activeAt(nowMs: Long): Long = if (lastMs < 0) 0L else activeMs + (nowMs - lastMs).coerceIn(0L, pauseMs)

        /** True once nothing has been gained for longer than the pause length; the session keeps its totals. */
        fun isPaused(nowMs: Long): Boolean = lastMs >= 0 && nowMs - lastMs > pauseMs

        fun total(): Int = counts.values.sum()

        fun reset() {
            counts.clear()
            activeMs = 0L
            mobs = 0
            lastMs = -1L
        }
    }

    /** Count per hour over [activeMs]; zero until a minute has passed, so the first gain does not spike the rate. */
    @JvmStatic
    fun perHour(count: Int, activeMs: Long): Double =
        if (count <= 0 || activeMs < MIN_RATE_MS) 0.0 else count * 3_600_000.0 / activeMs

    /** The price mode after a HUD click. */
    @JvmStatic
    fun nextPrice(current: String): String = if (current == SELL_OFFER) INSTA_SELL else SELL_OFFER

    /** Coins after bazaar tax for each shard, highest first; [bazaarId] maps a display name to its product. */
    @JvmStatic
    fun values(
        counts: Map<String, Int>, bazaarId: (String) -> String?, prices: Map<String, ShardPrice>, offers: Boolean,
    ): List<Pair<String, Double>> = counts.map { (shard, count) ->
        val price = bazaarId(shard)?.let { prices[it] }
        val each = when {
            price == null -> 0.0
            offers -> price.sellOffer
            else -> price.instantSell
        }
        shard to each * count * (1.0 - ShardValue.TAX)
    }.sortedByDescending { it.second }
}
