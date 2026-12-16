package geiler.addons.client.profit

import geiler.addons.client.tree.ChatText
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * The Diana Drop Announcer's messages and the Diana party command answers, without Minecraft types. Placeholders,
 * default messages and reply texts follow SBO (Apache-2.0, behavior only).
 */
object DianaMessages {
    /** A rare drop the announcer knows: [key] names its settings, [id] is the tracker's item id. */
    class Drop(val key: String, val name: String, val id: String, val color: String, private val match: Regex) {
        fun matches(text: String): Boolean = match.containsMatchIn(text)
    }

    @JvmField
    val DROPS = listOf(
        Drop("chimera", "Chimera", "ULTIMATE_CHIMERA;1", "§d", Regex("""Enchanted Book.*Chimera""")),
        Drop("wool", "Shimmering Wool", "SHIMMERING_WOOL", "§c", Regex("Shimmering Wool")),
        Drop("core", "Manti-core", "MANTI_CORE", "§c", Regex("Manti-core")),
        Drop("stinger", "Fateful Stinger", "FATEFUL_STINGER", "§d", Regex("Fateful Stinger")),
        Drop("brainFood", "Brain Food", "BRAIN_FOOD", "§5", Regex("Brain Food")),
        Drop("looting", "Looting 7", "LOOTING_NEW;7", "§d", Regex("""Enchanted Book.*Looting (?:7|VII)\b""")),
        Drop("relic", "Minos Relic", "MINOS_RELIC", "§5", Regex("Minos Relic")),
        Drop("stick", "Daedalus Stick", "DAEDALUS_STICK", "§6", Regex("Daedalus Stick")),
    )

    /** A drop line: the drop, its Magic Find (0 when the line has none) and its drop chance (`0.5%`, or empty). */
    class Parsed(val drop: Drop, val magicFind: Int, val percentage: String)

    private val RARE_DROP = Regex("""^RARE DROP! (.+)$""")
    private val MAGIC_FIND = Regex("""\(\+([\d,]+)[^)]*Magic Find\)""")
    private val CHANCE = Regex("""\((\d+(?:\.\d+)?)%\)""")
    private val COLOR = Regex("&([0-9a-fk-orA-FK-OR])")
    /** What is left of `+{mf} ✯ Magic Find` when the line had no Magic Find (someone else's kill). */
    private val NO_MAGIC_FIND = Regex("""\+ ✯ Magic Find ?""")

    @JvmStatic
    fun parseDrop(line: String): Parsed? {
        val text = RARE_DROP.find(line)?.groupValues?.get(1) ?: return null
        if (text.startsWith("You dug out")) return null
        val drop = DROPS.firstOrNull { it.matches(text) } ?: return null
        val magicFind = MAGIC_FIND.find(text)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: 0
        return Parsed(drop, magicFind, CHANCE.find(text)?.groupValues?.get(1)?.let { "$it%" } ?: "")
    }

    /** [template] with its placeholders filled and `&` colour codes turned into section codes. */
    @JvmStatic
    fun fill(template: String, magicFind: Int, amount: String, since: String, price: String, percentage: String, lootshare: Boolean): String =
        template.replace("{mf}", if (magicFind > 0) magicFind.toString() else "")
            .replace("{amount}", amount)
            .replace("{since}", since)
            .replace("{price}", price)
            .replace("{percentage}", percentage)
            .replace("{lstext}", if (lootshare) " (LS)" else "")
            .replace(COLOR, "§$1")
            .replace(NO_MAGIC_FIND, "")

    /** A filled message for party chat: no colours. */
    @JvmStatic
    fun partyText(text: String): String = ChatText.stripSection(text).trim()

    /** The since stat a rare [mob] restarts (`mobsSinceInq`), or null for other mobs. */
    @JvmStatic
    fun rareMobSince(mob: String): String? = DianaRules.SINCE.firstOrNull { it.per == null && it.until == mob }?.key

    @JvmStatic
    fun mobsSinceText(mob: String, mobs: Long): String = "§eTook §c$mobs §emobs to get a $mob!"

    /** [count] of [of] in percent, two decimals, more when a share above zero would show as 0.00. */
    @JvmStatic
    fun percent(count: Long, of: Long): String {
        if (of <= 0) return "0.00"
        val value = BigDecimal.valueOf(count * 100.0 / of)
        var digits = 2
        var text = value.setScale(digits, RoundingMode.HALF_UP)
        while (count > 0 && text.signum() == 0) text = value.setScale(++digits, RoundingMode.HALF_UP)
        return text.toPlainString()
    }

    private fun share(label: String, count: Long, of: Long): String = "$label: $count (${percent(count, of)}%)"

    private fun rate(value: Long, activeMs: Long): String =
        BigDecimal.valueOf(ProfitRules.perHour(value.toDouble(), activeMs)).setScale(2, RoundingMode.HALF_UP).toDouble().toString()

    /** `!since <stat>`: words → (since stat, reply label). No lootshare stats are kept, so those words get no answer. */
    private val SINCE_REPLIES: Map<String, Pair<String, String>> = listOf(
        listOf("chimera", "chim", "chims", "chimeras", "book", "books") to ("inqsSinceChim" to "Inqs since chim"),
        listOf("stick", "sticks") to ("minotaursSinceStick" to "Minos since stick"),
        listOf("relic", "relics") to ("champsSinceRelic" to "Champs since relic"),
        listOf("inq", "inqs", "inquisitor", "inquisitors", "inquis") to ("mobsSinceInq" to "Mobs since inq"),
        listOf("king", "kings") to ("mobsSinceKing" to "Mobs since king"),
        listOf("manti") to ("mobsSinceManti" to "Mobs since manti"),
        listOf("core", "cores") to ("mantisSinceCore" to "Mantis since core"),
        listOf("wool", "wools") to ("kingsSinceWool" to "Kings since wool"),
        listOf("looting", "looting7", "loot7") to ("sphinxesSinceLooting" to "Sphinx since looting 7"),
        listOf("sphinx", "sphinxs") to ("mobsSinceSphinx" to "Mobs since sphinx"),
        listOf("food", "brainfood", "brain") to ("sphinxesSinceFood" to "Sphinx since brain food"),
        listOf("stinger", "stingers", "fatefulstinger") to ("mantisSinceStinger" to "Mantis since stinger"),
    ).flatMap { (words, reply) -> words.map { it to reply } }.toMap()

    /**
     * The answer to Diana party [command] (`chim`, `since`...) from the [mayor] term; since stats come from the
     * [total]. Null: nothing to answer.
     */
    @JvmStatic
    fun reply(command: String, argument: String, mayor: ProfitRules.Bucket?, total: ProfitRules.Bucket?): String? {
        val term = mayor ?: ProfitRules.Bucket()
        fun mob(name: String): Long = term.counter(DianaRules.MOB + name).toLong()
        fun item(id: String): Long = term.items[id] ?: 0L
        val mobs = DianaRules.creatures(term).sumOf { it.count }
        return when (command) {
            "chim" -> {
                val lootshared = term.counter(DianaRules.LOOTSHARE + CHIMERA).toLong()
                share("Chimera", item(CHIMERA) - lootshared, mob("Minos Inquisitor")) + " +$lootshared LS"
            }
            "inq" -> share("Inquisitor", mob("Minos Inquisitor"), mobs)
            "king" -> share("King", mob("King Minos"), mobs)
            "manti" -> share("Manticore", mob("Manticore"), mobs)
            "sphinx" -> share("Sphinx", mob("Sphinx"), mobs)
            "relic" -> share("Relics", item("MINOS_RELIC"), mob("Minos Champion"))
            "stick" -> share("Sticks", item("DAEDALUS_STICK"), mob("Minotaur"))
            "burrow" -> {
                val burrows = term.counter(DianaRules.BURROWS).toLong()
                "Burrows: ${String.format(Locale.ROOT, "%,d", burrows)} (${rate(burrows, term.activeMs)}/h)"
            }
            "mob" -> "Mobs: $mobs (${rate(mobs, term.activeMs)}/h)"
            "since" -> SINCE_REPLIES[argument.lowercase(Locale.ROOT)]?.let { (key, label) ->
                "$label: ${total?.counter(DianaRules.SINCE_PREFIX + key)?.toLong() ?: 0L}"
            }
            else -> null
        }
    }

    private const val CHIMERA = "ULTIMATE_CHIMERA;1"
}
