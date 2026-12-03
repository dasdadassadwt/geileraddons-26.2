package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import java.util.Optional
import java.util.regex.Pattern

/** Reads and normalizes plot names from Garden scoreboard text. */
object GardenCurrentPlotParser {
    private val currentPlot = Pattern.compile(
        "(?i)^(?:current\\s+)?plot\\s*(?:-|:)\\s*(?<name>[a-z0-9][a-z0-9 _-]{0,31})$",
    )
    private val lineBreak = Pattern.compile("\\R")

    @JvmStatic
    fun parse(scoreboardText: String?): Optional<String> {
        if (scoreboardText == null || JavaStringSemantics.isBlank(scoreboardText)) return Optional.empty()
        for (rawLine in lineBreak.split(scoreboardText)) {
            val matcher = currentPlot.matcher(JavaStringSemantics.trim(ChatText.stripForMatch(rawLine)))
            if (!matcher.matches()) continue
            val name = JavaStringSemantics.trim(matcher.group("name"))
            if (name.equals("the barn", ignoreCase = true)) return Optional.of("The Barn")
            return Optional.of(name)
        }
        return Optional.empty()
    }
}
