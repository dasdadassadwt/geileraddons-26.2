package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import java.util.ArrayList
import java.util.Optional
import java.util.regex.Pattern

/** Static-call-compatible parser and immutable spawn value for Java callers. */
object PestSpawnChatParser {
    private val singleSpawn = Pattern.compile(
        "(?i)^\\w+! A Pest has appeared in (?:Plot - )?(?<plot>.+)!$",
    )
    private val multipleSpawn = Pattern.compile(
        "(?i)^\\w+! (?<amount>\\d{1,2}) Pests? have spawned in (?:Plot - )?(?<plot>.+)!$",
    )
    private val offlineSpawn = Pattern.compile(
        "(?i)^\\w+! While you were offline, Pests? spawned in Plots (?<plots>.+)!$",
    )
    private val cleanPlot = Pattern.compile("(?i)^Plot - (?<plot>.+) is now clean!$")
    private val plotSeparator = Pattern.compile("(?i)\\s*,\\s*|\\s+and\\s+")
    private val pestKill = Pattern.compile(killPattern(), Pattern.CASE_INSENSITIVE)

    /**
     * One chat line parsed at most once per kind: the pest core and five modules each ask about every chat line, so the
     * last line's results are kept (single entry; the chat handlers all run on the client thread).
     */
    private class Parsed(val raw: String) {
        val line: String by lazy(LazyThreadSafetyMode.NONE) { ChatText.stripForMatch(raw) }
        val spawn: Optional<Spawn> by lazy(LazyThreadSafetyMode.NONE) { computeSpawn(line) }
        val cleanPlot: Optional<String> by lazy(LazyThreadSafetyMode.NONE) { computeCleanPlot(line) }
        val kill: Optional<Kill> by lazy(LazyThreadSafetyMode.NONE) { computeKill(line) }
    }

    @Volatile
    private var last: Parsed? = null

    private fun parsed(raw: String): Parsed {
        val cached = last
        if (cached != null && (cached.raw === raw || cached.raw == raw)) return cached
        return Parsed(raw).also { last = it }
    }

    @JvmStatic
    fun parseSpawn(rawMessage: String): Optional<Spawn> = parsed(rawMessage).spawn

    @JvmStatic
    fun parseCleanPlot(rawMessage: String): Optional<String> = parsed(rawMessage).cleanPlot

    @JvmStatic
    fun isPestKill(rawMessage: String): Boolean = parsed(rawMessage).line.let { pestKill.matcher(it).matches() }

    private fun computeSpawn(line: String): Optional<Spawn> {
        val single = singleSpawn.matcher(line)
        if (single.matches()) return spawn(1, listOf(single.group("plot")), false)

        val multiple = multipleSpawn.matcher(line)
        if (multiple.matches()) {
            val amount = try {
                Integer.parseInt(multiple.group("amount"))
            } catch (_: NumberFormatException) {
                return Optional.empty()
            }
            return spawn(amount, listOf(multiple.group("plot")), false)
        }

        val offline = offlineSpawn.matcher(line)
        if (!offline.matches()) return Optional.empty()
        return spawn(0, splitPlotNames(offline.group("plots")), true)
    }

    private fun computeCleanPlot(line: String): Optional<String> {
        val matcher = cleanPlot.matcher(line)
        return if (matcher.matches()) GardenPlotNames.normalize(matcher.group("plot")) else Optional.empty()
    }

    /** One pest death line with loot: `You received 7x Enchanted Potato for killing a Locust!`. */
    class Kill(val pest: PestKind, val item: String, val amount: Long)

    private val loot = Regex("^(\\d+)x (.+)$")

    @JvmStatic
    fun parseKill(rawMessage: String): Optional<Kill> = parsed(rawMessage).kill

    private fun computeKill(line: String): Optional<Kill> {
        val matcher = pestKill.matcher(line)
        if (!matcher.matches()) return Optional.empty()
        val found = loot.matchEntire(matcher.group("loot")) ?: return Optional.empty()
        val amount = found.groupValues[1].toLongOrNull() ?: return Optional.empty()
        val pest = PestKind.values().firstOrNull { it.displayName().equals(matcher.group("pest"), ignoreCase = true) }
            ?: return Optional.empty()
        return Optional.of(Kill(pest, found.groupValues[2], amount))
    }

    private fun spawn(
        amount: Int,
        plotNames: List<String>,
        offline: Boolean,
    ): Optional<Spawn> {
        val safeNames = ArrayList<String>(plotNames.size)
        for (plotName in plotNames) GardenPlotNames.normalize(plotName).ifPresent { safeNames.add(it) }
        if (safeNames.isEmpty()) return Optional.empty()
        return Optional.of(Spawn.of(amount, safeNames, offline))
    }

    private fun splitPlotNames(value: String): List<String> {
        val values = plotSeparator.split(value)
        val names = ArrayList<String>(values.size)
        for (candidate in values) GardenPlotNames.normalize(candidate).ifPresent { names.add(it) }
        return java.util.List.copyOf(names)
    }

    private fun killPattern(): String {
        val names = StringBuilder()
        for (kind in PestKind.values()) {
            if (names.isNotEmpty()) names.append('|')
            names.append(Pattern.quote(kind.displayName()))
        }
        return "^You received (?<loot>.+) for killing an? (?<pest>$names)!$"
    }

    @ConsistentCopyVisibility
    data class Spawn private constructor(
        private val amountValue: Int,
        private val plotNamesValue: List<String>,
        private val whileOfflineValue: Boolean,
    ) {
        fun amount(): Int = amountValue

        fun plotNames(): List<String> = plotNamesValue

        fun whileOffline(): Boolean = whileOfflineValue

        fun knownAmount(): Int = maxOf(0, amountValue)

        companion object {
            /** Copies the plot names; a missing list becomes empty. */
            @JvmStatic
            fun of(amount: Int, plotNames: List<String>?, whileOffline: Boolean): Spawn =
                Spawn(amount, plotNames?.let { java.util.List.copyOf(it) } ?: java.util.List.of(), whileOffline)
        }
    }
}
