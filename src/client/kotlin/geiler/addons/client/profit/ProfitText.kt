package geiler.addons.client.profit

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.RomanNumerals
import java.util.Locale

/**
 * Chat text shared by the profit trackers: Hypixel's loot blocks (a header line, indented `Name x3` rows, a closing
 * bar) used by tree gifts, corpses, excavations, the Crystal Nucleus and powder chests. All input is plain text.
 * Line formats from SkyHanni's patterns (LGPL-2.1, formats only, rewritten here).
 */
object ProfitText {
    private val BAR = Regex("""^\s*▬{20,}\s*$""")
    private val COUNT_AFTER = Regex("""^(.*?)\s+x(?:0-)?([\d,]+)$""")
    private val COUNT_BEFORE = Regex("""^([\d,]+)x\s+(.+)$""")
    private val CHANCE = Regex("""^(.*?)\s*\([\d.]+%\)$""")
    private val BOOK = Regex("""^Enchanted Book \((.+ [IVXL]+)\)$""")
    private val LEADING_ICONS = Regex("""^[^\p{L}\p{N}\[+]+""")

    class Reward(val name: String, val amount: Long)

    @JvmStatic
    fun isBar(line: String): Boolean = BAR.matches(line)

    /**
     * One loot row: `Tender Wood x3`, `3x Tender Wood`, `Signal Enhancer (0.4%)`, `Enchanted Book (Karma I)`,
     * `☠ Fine Onyx Gemstone x2`; a bare name counts once. Null for a blank line.
     */
    @JvmStatic
    fun reward(line: String): Reward? {
        var text = line.trim().replace(LEADING_ICONS, "")
        if (text.isEmpty()) return null
        var amount = 1L
        val chance = CHANCE.matchEntire(text)
        if (chance != null) {
            text = chance.groupValues[1].trim()
        } else {
            COUNT_AFTER.matchEntire(text)?.let {
                text = it.groupValues[1].trim()
                amount = it.groupValues[2].replace(",", "").toLongOrNull() ?: 1L
            }
            COUNT_BEFORE.matchEntire(text)?.let {
                text = it.groupValues[2].trim()
                amount = it.groupValues[1].replace(",", "").toLongOrNull() ?: 1L
            }
        }
        BOOK.matchEntire(text)?.let { text = it.groupValues[1] }
        return if (text.isEmpty()) null else Reward(text, amount)
    }

    /** Collects the indented rows between a [header] and the closing bar; one block at a time. */
    class Block(private val header: Regex, private val maxLines: Int = 60) {
        private var rows: ArrayList<String>? = null
        var headerMatch: MatchResult? = null
            private set

        /** The block's rows when [line] closes it, else null. */
        fun offer(line: String): List<String>? {
            header.find(line)?.let {
                headerMatch = it
                rows = ArrayList()
                return null
            }
            val open = rows ?: return null
            if (isBar(line)) {
                rows = null
                return open
            }
            if (line.startsWith("    ")) open.add(line)
            if (open.size > maxLines) rows = null
            return null
        }

        fun reset() {
            rows = null
        }
    }

    /** The lore line that names an enchanted book (still colored), skipping blanks and the anvil hint. */
    @JvmStatic
    fun bookLine(lore: List<String>): String? = lore.firstOrNull {
        val plain = ChatText.stripSection(it).trim()
        plain.isNotEmpty() && plain != "Combinable in Anvil"
    }

    /** `Karma I` to ("KARMA", 1), or null when the text does not end in a roman numeral. */
    @JvmStatic
    fun bookName(text: String): Pair<String, Int>? {
        val space = text.lastIndexOf(' ')
        if (space <= 0) return null
        val value = RomanNumerals.parse(text.substring(space + 1)) ?: return null
        return text.substring(0, space).uppercase(Locale.ROOT).replace(' ', '_').replace("'", "") to value
    }
}
