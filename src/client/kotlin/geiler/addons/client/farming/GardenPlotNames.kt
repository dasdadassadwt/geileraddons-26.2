package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale
import java.util.Optional
import java.util.regex.Pattern

/** The one way a Garden plot name is cleaned, so the scoreboard, pest chat and the infested-plot list agree on it. */
object GardenPlotNames {
    private val safePlotName = Pattern.compile("(?i)^[a-z0-9][a-z0-9 _-]{0,31}$")
    private const val DASHED_PREFIX = "Plot - "
    private const val BARE_PREFIX = "Plot "

    /** Trims formatting and a leading `Plot - ` or `Plot `, keeps The Barn canonical, and rejects names with other characters. */
    @JvmStatic
    fun normalize(plotName: String?): Optional<String> {
        if (plotName == null) return Optional.empty()
        var name = JavaStringSemantics.trim(ChatText.stripForMatch(plotName))
        if (name.regionMatches(0, DASHED_PREFIX, 0, DASHED_PREFIX.length, ignoreCase = true)) {
            name = JavaStringSemantics.trim(name.substring(DASHED_PREFIX.length))
        } else if (name.regionMatches(0, BARE_PREFIX, 0, BARE_PREFIX.length, ignoreCase = true)) {
            name = JavaStringSemantics.trim(name.substring(BARE_PREFIX.length))
        }
        if (name.equals("The Barn", ignoreCase = true)) return Optional.of("The Barn")
        if (!safePlotName.matcher(name).matches()) return Optional.empty()
        return Optional.of(name)
    }

    /** The lower-case key two spellings of one plot share, or empty for a name that cannot be a plot. */
    @JvmStatic
    fun key(plotName: String?): String = normalize(plotName).map { it.lowercase(Locale.ROOT) }.orElse("")
}
