package geiler.addons.client.dungeon.f7

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.RomanNumerals
import com.google.gson.JsonParser
import java.util.Random
import java.util.Locale

/**
 * Pure rules of the Chest Roll case-opening animation: chest tier and floor parsing, the card strip, landing maths, the
 * timeline of one roll and the loot-pool file reader. No Minecraft types, so it is covered by offline checks.
 */
object ChestRollRules {
    /** Dungeon reward chest tiers that can be rolled. Iron exists in the title list but is not a roll tier. */
    enum class Tier(val label: String) {
        WOOD("Wood"), GOLD("Gold"), DIAMOND("Diamond"), EMERALD("Emerald"), OBSIDIAN("Obsidian"), BEDROCK("Bedrock")
    }

    enum class Phase { SPIN, SETTLE, REVEAL, DONE }

    /**
     * One card of the strip. [rarity] is 0 (common) to 7 (special); [icon] is a registry id used when there is no real stack;
     * [id] is the NEU internal name of the real item (empty for enchanted books, which are plain vanilla books in SkyBlock too).
     */
    class Card @JvmOverloads constructor(val name: String, val rarity: Int, val weight: Double, val icon: String, val id: String = "")

    private val TIER_TITLE = Regex("""^(Wood|Gold|Diamond|Emerald|Obsidian|Bedrock)(?: Chest)?$""")
    private val FLOOR_TITLE = Regex("""^(Master )?Catacombs - (?:Floor ([IVX]+|\d+)|Entrance)$""")
    private val ESSENCE = Regex("""^\w+ Essence x\d+$""")
    private val RARITIES = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL")

    @JvmStatic
    fun tierOf(title: String?): Tier? {
        val label = TIER_TITLE.matchEntire(title ?: return null)?.groupValues?.get(1) ?: return null
        return Tier.entries.first { it.label == label }
    }

    /** "F7" or "M7" for a Croesus preview title like "Master Catacombs - Floor VII"; "F0" is the Entrance. */
    @JvmStatic
    fun floorKey(previewTitle: String?): String? {
        val match = FLOOR_TITLE.matchEntire(previewTitle ?: return null) ?: return null
        val number = match.groupValues[2]
        val floor = if (number.isEmpty()) 0 else number.toIntOrNull() ?: roman(number)
        return (if (match.groupValues[1].isNotEmpty()) "M" else "F") + floor
    }

    private val FLOOR_LABEL = Regex("""^[FM][1-7]$""")

    /** The loot-pool key for a dungeon floor label ("F7", "M3", "Entrance"); null for anything else. */
    @JvmStatic
    fun floorKeyOf(label: String?): String? = when {
        label == null -> null
        label == "Entrance" -> "F0"
        FLOOR_LABEL.matches(label) -> label
        else -> null
    }

    /** The floor of the run you are in wins over the floor remembered from the last Croesus preview, which can be stale. */
    @JvmStatic
    fun pickFloor(dungeonFloor: String?, croesusFloor: String?): String? = dungeonFloor ?: croesusFloor

    private fun roman(text: String): Int = RomanNumerals.parse(text) ?: 0

    @JvmStatic
    fun rarityIndex(name: String): Int = RARITIES.indexOf(name.uppercase(Locale.ROOT)).coerceAtLeast(0)

    /**
     * The strip of [size] cards with [winner] at [winnerIndex]. Every third filler card is drawn by drop weight, the others
     * uniformly, so rare items still fly by. An empty pool fills the strip with the winner.
     */
    @JvmStatic
    fun buildStrip(winner: Card, pool: List<Card>, size: Int, winnerIndex: Int, rng: Random): List<Card> {
        require(winnerIndex in 0 until size) { "winner index $winnerIndex outside strip of $size" }
        return List(size) { i ->
            when {
                i == winnerIndex || pool.isEmpty() -> winner
                i % 3 == 0 -> draw(pool, rng)
                else -> pool[rng.nextInt(pool.size)]
            }
        }
    }

    /** The best chest a floor can give: the last tier of [tiers] with loot, or null when there is none. */
    @JvmStatic
    fun bestTier(tiers: Map<String, List<Card>>): Tier? = Tier.entries.lastOrNull { !tiers[it.label].isNullOrEmpty() }

    /** One card of a non-empty [pool], drawn by drop weight. */
    @JvmStatic
    fun draw(pool: List<Card>, rng: Random): Card {
        var x = rng.nextDouble() * pool.sumOf { it.weight }
        for (card in pool) {
            x -= card.weight
            if (x <= 0) return card
        }
        return pool.last()
    }

    /** How much stacked case bands shrink so [totalHeight] fits the screen. */
    @JvmStatic
    fun laneScale(lanes: Int, totalHeight: Int, screenHeight: Int): Double =
        if (lanes <= 1 || totalHeight <= screenHeight) 1.0 else screenHeight.toDouble() / totalHeight

    /** Track x so the line at [center] ends on the winner card; [jitter] in -1..1 moves the line inside the card. */
    @JvmStatic
    fun landingTrackX(winnerIndex: Int, pitch: Double, width: Double, center: Double, jitter: Double): Double =
        center - (winnerIndex * pitch + width / 2) + jitter.coerceIn(-1.0, 1.0) * (width / 2 - EDGE_MARGIN)

    /**
     * Every card index, negative and past the strip included, whose card ([width] wide, [pitch] apart, card 0 at [trackX])
     * touches the span [left]..[right].
     */
    @JvmStatic
    fun visibleCards(trackX: Double, pitch: Double, width: Double, left: Double, right: Double): IntRange =
        Math.ceil((left - width - trackX) / pitch).toInt()..Math.floor((right - trackX) / pitch).toInt()

    /** Index of the card under the line at [center] for a track whose first card starts at [trackX]. */
    @JvmStatic
    fun cardUnder(trackX: Double, center: Double, pitch: Double): Int = Math.floor((center - trackX) / pitch).toInt()

    @JvmStatic
    fun easeOut(t: Double): Double {
        val c = t.coerceIn(0.0, 1.0)
        val inv = 1.0 - c
        return 1.0 - inv * inv * inv * inv
    }

    /** The main item of a chest: highest price, essence only when nothing else is there; -1 when empty. */
    @JvmStatic
    fun mainIndex(names: List<String>, prices: List<Double>): Int {
        var best = -1
        var bestEssence = -1
        for (i in names.indices) {
            val price = prices.getOrElse(i) { 0.0 }
            if (ESSENCE.matches(names[i])) {
                if (bestEssence < 0 || price > prices.getOrElse(bestEssence) { 0.0 }) bestEssence = i
            } else if (best < 0 || price > prices.getOrElse(best) { 0.0 }) {
                best = i
            }
        }
        return if (best >= 0) best else bestEssence
    }

    /** Reveal length from the slider's seconds, kept between 0.5 and 4 s. */
    @JvmStatic
    fun revealMs(seconds: Float): Long = (seconds * 1000f).toLong().coerceIn(500L, 4000L)

    /** Progress of the item's grow-and-spin during the first [SPIN_END] of the reveal, eased out. */
    @JvmStatic
    fun revealSpin(fraction: Double): Double = easeOut(fraction / SPIN_END)

    /** Fade-in of the name, rarity and description; it starts at [TEXT_START] of the reveal and is full at its end. */
    @JvmStatic
    fun revealText(fraction: Double): Double = easeOut((fraction - TEXT_START) / (1.0 - TEXT_START))

    /** Timing of one roll in milliseconds: the spin, a short settle on the winner, then the reveal. */
    class Timeline @JvmOverloads constructor(private val spinMs: Long, private val settleMs: Long = SETTLE_MS, private val revealMs: Long = REVEAL_MS) {
        val revealStart = spinMs + settleMs
        private val end = revealStart + revealMs

        /** 0 at the start of the reveal to 1 at its end; an empty reveal is already complete. */
        fun revealFraction(t: Long): Double = if (revealMs <= 0) 1.0 else ((t - revealStart).toDouble() / revealMs).coerceIn(0.0, 1.0)

        fun phase(t: Long): Phase = when {
            t < spinMs -> Phase.SPIN
            t < revealStart -> Phase.SETTLE
            t < end -> Phase.REVEAL
            else -> Phase.DONE
        }

        /** Where a click or Esc jumps to: spin and settle go to the reveal, the reveal ends the roll. */
        fun skip(t: Long): Long = when (phase(t)) {
            Phase.SPIN, Phase.SETTLE -> revealStart
            Phase.REVEAL -> end
            Phase.DONE -> t
        }

        fun spinProgress(t: Long): Double = easeOut(if (spinMs <= 0) 1.0 else t.toDouble() / spinMs)
    }

    /**
     * Decides when a chest screen starts a roll: the same content must be seen on two consecutive ticks (so every slot packet
     * has arrived) and differ from the last handled content, so the first open and each reroll roll once. Null is empty content.
     */
    class ContentWatch {
        private var handled: String? = null
        private var candidate: String? = null

        fun update(signature: String?): Boolean {
            if (signature == null) {
                reset()
                return false
            }
            if (signature == handled) return false
            if (signature != candidate) {
                candidate = signature
                return false
            }
            handled = signature
            candidate = null
            return true
        }

        fun reset() {
            handled = null
            candidate = null
        }
    }

    /**
     * Chests that already rolled, by tier and content, for a limited time. Reopening one (also from Croesus) must not roll
     * again; a reroll has new content and still rolls. Oldest entries go first past [maxEntries].
     */
    class RolledChests(private val maxEntries: Int, private val ttlMs: Long) {
        private val marks = LinkedHashMap<String, Long>()

        fun size(): Int = marks.size

        fun contains(key: String, now: Long): Boolean {
            val at = marks[key] ?: return false
            if (now - at > ttlMs) {
                marks.remove(key)
                return false
            }
            return true
        }

        fun mark(key: String, now: Long) {
            marks.remove(key)
            marks[key] = now
            while (marks.size > maxEntries) marks.remove(marks.keys.first())
        }

        fun clear() = marks.clear()
    }

    /** Loot pools by floor key ("F7", "M7"), then tier label ("Bedrock"). Rejects a non-positive weight. */
    @JvmStatic
    fun parseLoot(json: String): Map<String, Map<String, List<Card>>> {
        val floors = JsonParser.parseString(json).asJsonObject.getAsJsonObject("floors")
            ?: throw IllegalArgumentException("Missing \"floors\" object")
        return floors.entrySet().associate { (floor, tiers) ->
            floor to tiers.asJsonObject.entrySet().associate { (tier, items) ->
                tier to items.asJsonArray.map {
                    val o = it.asJsonObject
                    val weight = o.get("w").asDouble
                    require(weight > 0) { "non-positive weight in $floor/$tier: ${o.get("name")}" }
                    Card(o.get("name").asString, rarityIndex(o.get("r").asString), weight, o.get("icon").asString, o.get("id")?.asString.orEmpty())
                }
            }
        }
    }

    /** Indexes of a Croesus preview chest's loot lines: after "Contents", before the first blank line; null when there are none. */
    @JvmStatic
    fun lootLineRange(lines: List<String>): IntRange? {
        val start = lines.indexOfFirst { it.trim() == "Contents" } + 1
        if (start == 0) return null
        val end = (start until lines.size).firstOrNull { lines[it].isBlank() } ?: return null
        return if (end > start) start until end else null
    }

    /** Index of a preview chest's price line: under the "Cost" header that follows the loot; null when there is none. */
    @JvmStatic
    fun costLine(lines: List<String>): Int? {
        val loot = lootLineRange(lines) ?: return null
        val header = loot.last + 2
        return if (lines.getOrNull(header)?.trim() == "Cost" && header + 1 < lines.size) header + 1 else null
    }

    /** True when a preview lore line reveals an RNG Meter drop (e.g. "Rolled RNG Meter rewards!"). */
    @JvmStatic
    fun isRngMeterLine(line: String): Boolean =
        ChatText.stripSection(line).trim().lowercase(Locale.ROOT).contains("rolled rng meter")

    /**
     * Fixed obfuscated placeholder lines that replace a Croesus preview chest's loot block, so neither the number of
     * loot lines nor their lengths leak whether a rare drop is inside.
     */
    @JvmField
    val HIDDEN_LOOT_PLACEHOLDERS: List<String> = listOf("??????????????", "????????????", "???????????????")

    /** Fixed obfuscated placeholder for the cost line so the coin digit count does not leak the drop. */
    const val HIDDEN_COST_PLACEHOLDER: String = "????????????"

    /**
     * Rewrites a Croesus preview chest's plain lines for an unrolled chest: replaces the variable-length loot block
     * with [HIDDEN_LOOT_PLACEHOLDERS], replaces the cost value with [HIDDEN_COST_PLACEHOLDER], and removes RNG Meter
     * spoiler lines (collapsing any duplicate blank line they leave behind).
     * Returns null when the tooltip has no recognizable loot block.
     */
    @JvmStatic
    fun hidePreviewLines(lines: List<String>): List<PreviewLine>? {
        val range = lootLineRange(lines) ?: return null
        val cost = costLine(lines)
        val out = ArrayList<PreviewLine>(lines.size)
        var i = 0
        while (i < lines.size) {
            when {
                i == range.first -> {
                    for (placeholder in HIDDEN_LOOT_PLACEHOLDERS) out.add(PreviewLine(placeholder, true))
                    i = range.last + 1
                }
                cost != null && i == cost -> {
                    out.add(PreviewLine(HIDDEN_COST_PLACEHOLDER, true))
                    i++
                }
                isRngMeterLine(lines[i]) -> {
                    // Drop the RNG Meter line and a redundant adjacent blank line so layout stays identical.
                    if (out.isNotEmpty() && out.last().text.isBlank() && lines.getOrNull(i + 1)?.isBlank() == true) {
                        i += 2
                    } else {
                        i++
                    }
                }
                else -> {
                    out.add(PreviewLine(lines[i], false, i))
                    i++
                }
            }
        }
        return out
    }

    /** One line of a masked preview tooltip: either an obfuscated placeholder or the original line at [originalIndex]. */
    data class PreviewLine(val text: String, val obfuscated: Boolean, val originalIndex: Int = -1)

    private val COUNT_SUFFIX = Regex("""\s+x\d+$""")

    /** A loot name compared across the preview lore and the opened chest: no colour codes, counts or book enchant names. */
    private fun lootName(name: String): String {
        val plain = ChatText.stripSection(name).trim().replace(COUNT_SUFFIX, "").lowercase(Locale.ROOT)
        return if (plain.startsWith("enchanted book")) "enchanted book" else plain
    }

    /** True when the preview's loot lines and the opened chest's item names are the same items (order free). */
    @JvmStatic
    fun previewMatches(previewLines: List<String>, openedNames: List<String>): Boolean =
        previewLines.isNotEmpty() && previewLines.map(::lootName).sorted() == openedNames.map(::lootName).sorted()

    /** Whether a chest screen is covered before its roll starts, so the loot never shows for a frame. */
    @JvmStatic
    fun covers(tierEnabled: Boolean, known: Boolean, elapsedMs: Long): Boolean =
        tierEnabled && !known && elapsedMs < COVER_MAX_MS

    /**
     * [covers], judged on the frame itself: a chest with no loot in its slots yet shows nothing to hide, and a chest
     * whose loot already rolled shows at once, so neither flashes the dark cover before the tick catches up.
     */
    @JvmStatic
    fun coversNow(tierEnabled: Boolean, hasLoot: Boolean, known: Boolean, elapsedMs: Long): Boolean =
        hasLoot && covers(tierEnabled, known, elapsedMs)

    /** The longest a chest stays covered while waiting for its roll; past it the chest shows (an item packet never came). */
    const val COVER_MAX_MS = 1500L

    private const val EDGE_MARGIN = 4.0
    const val SETTLE_MS = 300L
    const val REVEAL_MS = 1600L

    /** Fraction of the reveal at which the item has finished growing and spinning; the reveal sound plays then. */
    const val SPIN_END = 0.55

    /** Fraction of the reveal at which the text starts to fade in, so it overlaps the end of the spin. */
    const val TEXT_START = 0.4
}
