package geiler.addons.client.dungeon.f7

import java.util.Locale

/**
 * Single parser for Floor 7 Goldor terminal/lever/device completion chat and title lines,
 * shared across section tracking, splits, titles, and guide segments.
 */
object TerminalTaskLine {
    @JvmRecord
    data class Match(
        val player: String,
        val verb: String,
        val kind: String,
        val done: Int,
        val total: Int,
    )

    private val PATTERN = Regex(
        "^([A-Za-z0-9_]{1,16}) (activated|completed) a (terminal|lever|device)! \\((\\d{1,2})/(\\d{1,2})\\)$",
        RegexOption.IGNORE_CASE,
    )

    @JvmStatic
    fun parse(line: String?): Match? {
        if (line.isNullOrBlank()) return null
        val m = PATTERN.matchEntire(line.trim()) ?: return null
        val done = m.groupValues[4].toIntOrNull() ?: return null
        val total = m.groupValues[5].toIntOrNull() ?: return null
        return Match(
            player = m.groupValues[1],
            verb = m.groupValues[2].lowercase(Locale.ROOT),
            kind = m.groupValues[3].lowercase(Locale.ROOT),
            done = done,
            total = total,
        )
    }

    @JvmStatic
    fun matches(line: String?): Boolean = parse(line) != null
}
