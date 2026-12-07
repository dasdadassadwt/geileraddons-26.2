package geiler.addons.client.tablist

import geiler.addons.client.tree.ChatText
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import java.util.Optional

/**
 * Compact Tab List core, after SkyHanni's `TabListReader` and `AdvancedPlayerList`: works on the tab lines as
 * legacy `§` strings, so the parsing and layout are plain functions the offline checks can run.
 */
object CompactTabList {
    const val MAX_LINES = 22
    const val ADVERT = "HYPIXEL.NET"

    enum class Type { TITLE, SUB_TITLE, TEXT, PLAYER }

    enum class Sort(val label: String) {
        RANK("Rank (Default)"), SB_LEVEL("SB Level"), NAME("Name (Abc)"), PROFILE_TYPE("Ironman/Bingo"),
        SOCIAL_STATUS("Party/Friends/Guild"), RANDOM("Random");

        companion object {
            fun of(label: String): Sort = entries.firstOrNull { it.label == label } ?: RANK
        }
    }

    enum class Social(val icon: String, val score: Int) { ME("", 10), PARTY("§9§lP", 5), FRIEND("§d§lF", 4), OTHER("", 1) }

    enum class Faction(val icon: String?, val symbol: String?) {
        BARBARIAN("§c⚒", "⚒"), MAGE("§5ቾ", "ቾ"), NONE(null, null);

        val pattern = symbol?.let { Regex("(?:§.)*" + Regex.escape(it)) }
    }

    /** One line to draw; [customName], when set, replaces [text] (an Advanced Player List name). */
    data class Line(val text: String, val type: Type, val customName: String? = null) {
        /** The tab name for a player line, looked up for the face. */
        fun username(): String? = USERNAME.find(strip(text))?.groups?.get("username")?.value
    }

    class Options(
        val sort: Sort = Sort.RANK,
        val reverse: Boolean = false,
        val hideRankColor: Boolean = false,
        val hideEmblem: Boolean = false,
        val hideLevel: Boolean = false,
        val hideLevelBrackets: Boolean = false,
        val levelColorAsName: Boolean = false,
        val bingoRankNumber: Boolean = false,
        val hideFactions: Boolean = false,
        val markSpecial: Boolean = false,
    )

    /** What the layout needs from the game: island state and who is who. */
    class Context(
        val keepOrder: Boolean = false,
        val crimsonIsle: Boolean = false,
        val social: (String) -> Social = { Social.OTHER },
        val randomOrder: (String) -> Int = { 0 },
    )

    class PlayerData(val sbLevel: Int) {
        var name = "?"
        var coloredName = "?"
        var nameSuffix = "?"
        var levelText = "?"
        var ironman = false
        var bingoLevel: Int? = null
        var faction = Faction.NONE
    }

    /** SkyHanni-REPO `constants/BingoRanks.json`. */
    val BINGO_RANKS = linkedMapOf("§7Ⓑ" to 0, "§aⒷ" to 1, "§9Ⓑ" to 2, "§5Ⓑ" to 3, "§6Ⓑ" to 4)

    val USERNAME = Regex("""^\[(?<sblevel>\d+)] (?:\[\w+] )?(?<username>\w+)""")
    private val LEVEL = Regex("""^(?!SB Level).*\[(?<level>(?:§.)*[\d,]+)(?:§.)*] (?<name>.*)""")
    private val GOD_POT = Regex("""You have a God Potion active! (?<timer>[\w ]+)""")
    private val ACTIVE_EFFECTS = Regex("Active Effects")
    private val NO_EFFECTS = Regex("""No effects active\. Drink Potions or splash them on the|ground to buff yourself!""")
    private val EFFECT_COUNT = Regex("""You have (?<effectCount>[0-9]+) (?:active|non-god) effects?.*""")
    private val COOKIE = Regex("Cookie Buff")
    private val NO_COOKIE = Regex("""Not active! Obtain booster cookies from the community|shop in the hub\.""")
    private val DUNGEON_BUFFS = Regex("Dungeon Buffs")
    private val EFFECTS_COMMAND = Regex("""Use "/effects".*""")
    private val UPGRADES_HEADER = Regex("Upgrades")
    private val UPGRADE = Regex("""(?<firstPart>[A-Za-z ]+)(?<secondPart> [\w ]+)""")
    private val WINTER_POWER_UPS = Regex("Active Power Ups")
    val FIRE_SALE = Regex("""Fire Sales: \([0-9]+\)""")
    /** A section code; stripping goes through ChatText.stripSection, this finds the codes themselves. */
    private val CODE = Regex("§[0-9a-fk-or]")

    fun strip(text: String): String = ChatText.stripSection(text)

    /** A component as legacy text: each styled piece starts with its color and format codes. */
    fun legacy(component: Component): String = legacyLines(component).joinToString("\n")

    /** The component's lines (split at newlines), each with the codes active where it starts. */
    fun legacyLines(component: Component): List<String> {
        val lines = mutableListOf(StringBuilder())
        component.visit(FormattedText.StyledContentConsumer<Unit> { style, text ->
            val codes = codes(style)
            text.split('\n').forEachIndexed { index, part ->
                if (index > 0) lines.add(StringBuilder())
                if (part.isNotEmpty()) {
                    val line = lines.last()
                    if (line.isNotEmpty()) line.append("§r")
                    line.append(codes).append(part)
                }
            }
            Optional.empty()
        }, Style.EMPTY)
        return lines.map { it.toString() }
    }

    private fun codes(style: Style): String = buildString {
        style.color?.let { color -> LEGACY_COLORS[color.value]?.let { append('§').append(it) } }
        if (style.isBold) append("§l")
        if (style.isItalic) append("§o")
        if (style.isUnderlined) append("§n")
        if (style.isStrikethrough) append("§m")
        if (style.isObfuscated) append("§k")
    }

    fun typeOf(text: String): Type {
        val plain = strip(text)
        if (plain.startsWith(" ")) return Type.TEXT
        return if (USERNAME.containsMatchIn(plain)) Type.PLAYER else Type.SUB_TITLE
    }

    /** The result of one rebuild: the render columns and the player names that got a custom name. */
    class Layout(val columns: List<List<Line>>, val players: Int)

    fun layout(tab: List<String>, footer: List<String>?, options: Options, context: Context): Layout {
        val data = HashMap<String, PlayerData>()
        val sorted = sort(tab, options, context, data)
        val columns = ArrayList<Column>()
        if (sorted.isNotEmpty()) columns.addAll(tabColumns(sorted))
        footer?.let { footerColumn(it) }?.let { columns.add(it) }
        val render = combine(columns) { text, type ->
            Line(text, type, data[text]?.let { customName(it, options, context) })
        }
        return Layout(render, data.size)
    }

    /** SkyHanni `AdvancedPlayerList.newSorting`: sorts the player rows of the first column, keeps the rest. */
    fun sort(original: List<String>, options: Options, context: Context, out: MutableMap<String, PlayerData>): List<String> {
        if (context.keepOrder || original.isEmpty()) return original
        val newList = mutableListOf(original.first())
        val current = LinkedHashMap<String, PlayerData>()
        var extraTitles = 0
        for ((index, line) in original.withIndex()) {
            if (index == 0) continue
            if (line.isEmpty() || line.contains("Server Info")) break
            if (line == "               Info") break
            if (line.contains("Players")) {
                extraTitles++
                continue
            }
            val match = LEVEL.find(line) ?: continue
            val levelText = match.groups["level"]!!.value
            val sbLevel = strip(levelText).replace(",", "").toIntOrNull() ?: continue
            current[line] = readPlayer(sbLevel, levelText, match.groups["name"]!!.value, line, context)
        }
        out.putAll(current)
        val prepare = current.entries.toList()
        val sorted = when (options.sort) {
            Sort.SB_LEVEL -> prepare.sortedBy { -it.value.sbLevel }
            Sort.NAME -> prepare.sortedBy { it.value.name.lowercase(java.util.Locale.ROOT).replace("_", "") }
            Sort.PROFILE_TYPE -> prepare.sortedBy { -(if (it.value.ironman) 10 else it.value.bingoLevel ?: -1) }
            Sort.SOCIAL_STATUS -> prepare.sortedBy { -context.social(it.value.name).score }
            Sort.RANDOM -> prepare.sortedBy { context.randomOrder(it.value.name) }
            Sort.RANK -> prepare
        }
        var players = sorted.map { it.key }.toMutableList()
        if (options.reverse) players = players.reversed().toMutableList()
        if (extraTitles > 0 && players.size >= 19) players.add(19, original.first())
        newList.addAll(players)
        newList.addAll(original.drop(current.size + extraTitles + 1))
        return newList
    }

    private fun readPlayer(sbLevel: Int, levelText: String, fullName: String, line: String, context: Context) =
        PlayerData(sbLevel).apply {
            var index = if (fullName.contains("[")) 1 else 0
            val parts = fullName.split(" ")
            val colored = parts.getOrElse(index) { "" }
            coloredName = if (index == 1) parts[0] + " " + colored else colored
            name = strip(colored)
            this.levelText = levelText
            index++
            nameSuffix = if (parts.size > index) {
                var suffix = parts.drop(index).joinToString(" ")
                if (suffix.contains("♲")) ironman = true else bingoLevel = bingoRank(line)
                if (context.crimsonIsle) {
                    Faction.entries.firstOrNull { it.symbol != null && line.contains(it.symbol) }?.let {
                        faction = it
                        suffix = suffix.replace(it.pattern!!, "")
                    }
                }
                suffix
            } else ""
        }

    fun bingoRank(line: String): Int? = BINGO_RANKS.entries.find { line.contains(it.key) }?.value

    private fun bingoIcon(rank: Int): String {
        val icon = BINGO_RANKS.entries.find { it.value == rank }?.key.orEmpty()
        return if (rank != -1) "$icon $rank" else icon
    }

    /** SkyHanni `createCustomName`; parts are joined by a space, each starting from plain style. */
    fun customName(data: PlayerData, options: Options, context: Context): String {
        val parts = mutableListOf<String>()
        fun add(text: String?) { if (!text.isNullOrEmpty()) parts.add(text) }
        if (!options.hideLevel) add(if (options.hideLevelBrackets) data.levelText else "§8[${data.levelText}§8]")
        add(
            when {
                // The last color code of the level, so a level drawn as "§r§b100" or "§b100" colors the name the same.
                options.levelColorAsName -> CODE.findAll(data.levelText).lastOrNull { it.value[1] in COLORS }
                    ?.let { it.value + data.name } ?: data.coloredName
                options.hideRankColor -> "§b" + data.name
                else -> data.coloredName
            },
        )
        if (options.hideEmblem) {
            if (data.ironman) add("§7♲") else data.bingoLevel?.let { add(bingoIcon(if (options.bingoRankNumber) it else -1)) }
        } else {
            add(data.nameSuffix)
        }
        if (context.crimsonIsle && !options.hideFactions) add(data.faction.icon)
        if (options.markSpecial) add(context.social(data.name).icon)
        return parts.joinToString(" §r")
    }

    private const val COLORS = "0123456789abcdef"

    /** RGB of each legacy color to its code; styles from the server use these 16 colors. */
    private val LEGACY_COLORS: Map<Int, Char> by lazy {
        COLORS.mapNotNull { c -> ChatFormatting.getByCode(c)?.let { TextColor.fromLegacyFormat(it) }?.let { it.value to c } }.toMap()
    }

    class Column(val title: String) {
        val lines = mutableListOf<String>()
        val sections = mutableListOf<List<String>>()
    }

    private fun tabColumns(lines: List<String>): List<Column> {
        val columns = ArrayList<Column>()
        for (entry in lines.indices step 20) {
            val title = lines[entry].trim()
            val column = columns.find { it.title == title } ?: Column(title).also { columns.add(it) }
            for (i in (entry + 1) until lines.size.coerceAtMost(entry + 20)) column.lines.add(lines[i])
        }
        return columns
    }

    /** SkyHanni `parseFooterAsColumn`: the footer as an "Other" column, effects and upgrades compacted. */
    fun footerColumn(footer: List<String>): Column? {
        val plain = footer.map(::strip)
        val godPotTimer = plain.firstNotNullOfOrNull { GOD_POT.find(it)?.groups?.get("timer")?.value }
        val effectCount = plain.firstNotNullOfOrNull { EFFECT_COUNT.matchEntire(it)?.groups?.get("effectCount")?.value?.toInt() } ?: 0
        val column = Column("§2§lOther")
        var inUpgrades = false
        for ((index, line) in footer.withIndex()) {
            val text = plain[index]
            val previous = plain.getOrNull(index - 1)
            val lastIsDungeons = previous != null && DUNGEON_BUFFS.matches(previous)
            val lastIsWinter = previous != null && WINTER_POWER_UPS.matches(previous)
            when {
                text.contains(ADVERT) -> {}
                godPotTimer != null && GOD_POT.matches(text) -> {}
                EFFECT_COUNT.matches(text) || EFFECTS_COMMAND.matches(text) -> {}
                ACTIVE_EFFECTS.matches(text) -> if (godPotTimer != null) {
                    column.lines.add("§a§lActive Effects:")
                    column.lines.add(" §cGod Potion§r: $godPotTimer")
                } else {
                    column.lines.add("§a§lActive Effects: §e$effectCount")
                }
                NO_EFFECTS.matches(text) -> {}
                COOKIE.matches(text) -> column.lines.add(line)
                NO_COOKIE.matches(text) -> if (previous == null || !NO_COOKIE.matches(previous)) column.lines.add("§7 Not Active")
                DUNGEON_BUFFS.matches(text) -> column.lines.add(line)
                lastIsDungeons && text.startsWith("No Buffs active.") -> column.lines.add("§7 None Found")
                WINTER_POWER_UPS.matches(text) -> column.lines.add(line)
                lastIsWinter && text.startsWith("No Power Ups active.") -> column.lines.add("§7 None")
                else -> {
                    if (UPGRADES_HEADER.matches(text)) inUpgrades = true
                    val upgrade = if (inUpgrades && firstColor(line) == 'e') UPGRADE.matchEntire(text) else null
                    if (upgrade != null) {
                        val split = upgrade.groups["firstPart"]!!.value.length
                        val first = cutVisible(line, 0, split)
                        val second = activeCodes(line, split) + cutVisible(line, split, text.length)
                        column.lines.add(if (!first.let(::strip).startsWith(" ") && !first.contains("§l")) " $first" else first)
                        column.lines.add(second)
                    } else if (text.trim().isEmpty()) {
                        column.lines.add("")
                        inUpgrades = false
                    } else if (!line.contains("§l")) {
                        column.lines.add(" $line")
                    } else {
                        column.lines.add(line)
                    }
                }
            }
        }
        while (column.lines.isNotEmpty() && strip(column.lines.last()).trim().isEmpty()) column.lines.removeAt(column.lines.size - 1)
        return column.takeIf { it.lines.isNotEmpty() }
    }

    private fun firstColor(line: String): Char? = CODE.findAll(line).map { it.value[1] }.firstOrNull { it in COLORS }

    /** The part of [line] whose visible characters run from [from] to [to], with the codes inside it. */
    private fun cutVisible(line: String, from: Int, to: Int): String {
        val out = StringBuilder()
        var visible = 0
        var i = 0
        while (i < line.length) {
            if (line[i] == '§' && i + 1 < line.length) {
                if (visible in from until to || (visible == from && from == 0)) out.append(line, i, i + 2)
                i += 2
                continue
            }
            if (visible in from until to) out.append(line[i])
            visible++
            i++
        }
        return out.toString()
    }

    /** The color and format codes in effect just before visible character [at]. */
    private fun activeCodes(line: String, at: Int): String {
        var codes = ""
        var visible = 0
        var i = 0
        while (i < line.length && visible < at) {
            if (line[i] == '§' && i + 1 < line.length) {
                val c = line[i + 1]
                codes = if (c in COLORS || c == 'r') "§$c" else codes + "§$c"
                i += 2
                continue
            }
            visible++
            i++
        }
        return codes
    }

    private fun combine(columns: List<Column>, line: (String, Type) -> Line): List<List<Line>> {
        for (column in columns) {
            var section: MutableList<String>? = null
            for (text in column.lines) {
                if (text.isEmpty()) {
                    section = null
                    continue
                }
                if (section == null) section = mutableListOf<String>().also { column.sections.add(it) }
                section.add(text)
            }
        }
        val render = mutableListOf(mutableListOf<Line>())
        var lastTitle: String? = null
        for (column in columns) for (section in column.sections) {
            val needsTitle = lastTitle != column.title
            // SkyHanni forces a new column for large sections only when the current one is already full, same as here.
            if (render.last().size >= MAX_LINES) {
                render.add(mutableListOf())
            } else if (render.last().isNotEmpty()) {
                render.last().add(line("", Type.TEXT))
            }
            if (needsTitle) {
                lastTitle = column.title
                render.last().add(line(column.title, Type.TITLE))
            }
            for (text in section) {
                if (render.last().size >= MAX_LINES) render.add(mutableListOf())
                render.last().add(line(text, typeOf(text)))
            }
        }
        return render.filter { it.isNotEmpty() }
    }

    /** Lines under a "Fire Sales: (N)" sub-title, dropped by Hide Fire Sale Adverts. */
    fun dropFireSales(column: List<Line>, hide: Boolean): List<Line> {
        if (!hide) return column
        var lastSubTitle: Line? = null
        return column.filter { line ->
            when (line.type) {
                Type.TITLE -> lastSubTitle = null
                Type.SUB_TITLE -> lastSubTitle = line
                else -> {}
            }
            !(lastSubTitle != null && FIRE_SALE.matches(strip(lastSubTitle!!.text).trim()))
        }
    }
}
