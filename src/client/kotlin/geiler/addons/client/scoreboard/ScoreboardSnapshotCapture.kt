package geiler.addons.client.scoreboard

import geiler.addons.client.module.impl.PlayerPresentationModule
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import net.minecraft.world.scores.Scoreboard
import java.util.ArrayList
import java.util.Comparator

/** Client-thread capture for the immutable Java boundary record. */
object ScoreboardSnapshotCapture {
    @JvmStatic
    fun capture(minecraft: Minecraft?): ScoreboardSnapshot {
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return ScoreboardSnapshot.empty()
        val scoreboard: Scoreboard = minecraft.level!!.scoreboard
        val objective: Objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return ScoreboardSnapshot.empty()

        val ordered = orderedEntries(scoreboard.listPlayerScores(objective))

        val rows = ArrayList<ScoreboardSnapshot.Entry>(minOf(15, ordered.size))
        for (score in ordered) {
            if (rows.size >= 15) break
            var label: Component? = score.display()
            if (label == null) {
                val owner: Component = score.ownerName()
                val team: PlayerTeam? = scoreboard.getPlayersTeam(score.owner())
                label = if (team == null) owner else team.getFormattedName(owner)
            }
            // Custom score display components bypass PlayerTeam.formatNameForTeam. The score owner is
            // still available, so apply the same username-token transform before snapshotting the row.
            label = PlayerPresentationModule.replaceRenderedName(score.owner(), label)
            val value = score.formatValue(objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT))
            rows.add(ScoreboardSnapshot.Entry(score.owner(), label, value))
        }
        return ScoreboardSnapshot.of(true, objective.formattedDisplayName, rows)
    }

    /** Visible sidebar entries in on-screen order: highest score first, then owner name. */
    @JvmStatic
    fun orderedEntries(entries: Iterable<PlayerScoreEntry?>): List<PlayerScoreEntry> {
        val ordered = ArrayList<PlayerScoreEntry>()
        for (entry in entries) {
            if (entry != null && !entry.isHidden()) ordered.add(entry)
        }
        ordered.sortWith(
            Comparator.comparingInt<PlayerScoreEntry> { it.value() }
                .reversed()
                .thenComparing { it.owner() },
        )
        return ordered
    }

    /**
     * The one sidebar reader for parsers: the title, then each row as the player sees it (team prefix and suffix
     * applied), in on-screen order, as component strings. Empty without a sidebar.
     */
    @JvmStatic
    fun sidebarRows(scoreboard: Scoreboard?): List<String> {
        val objective = scoreboard?.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return emptyList()
        val rows = ArrayList<String>()
        rows.add(objective.displayName.string)
        for (entry in orderedEntries(scoreboard.listPlayerScores(objective))) {
            val label: Component = entry.display() ?: run {
                val team: PlayerTeam? = scoreboard.getPlayersTeam(entry.owner())
                if (team == null) entry.ownerName() else team.getFormattedName(entry.ownerName())
            }
            rows.add(label.string)
        }
        return rows
    }

    /** Markers that start the sidebar's location row: the font glyph Hypixel uses now, the old one, and the Rift's. */
    private val LOCATION_MARKERS = charArrayOf('', '⏣', 'ф')

    /** The area name on the sidebar's location row (`Village`, `Restless Cave`), or null when no row has a marker. */
    @JvmStatic
    fun locationArea(sidebar: String?): String? {
        for (line in sidebar?.lines().orEmpty()) {
            val plain = ChatText.stripSection(line)
            val marker = plain.indexOfAny(LOCATION_MARKERS)
            if (marker >= 0) return ChatText.stripForMatch(plain.substring(marker + 1))
        }
        return null
    }

    /** [sidebarRows] as plain text, one row per line; blank rows are dropped when [skipBlank]. */
    @JvmStatic
    @JvmOverloads
    fun sidebarText(scoreboard: Scoreboard?, skipBlank: Boolean = false): String {
        val rows = sidebarRows(scoreboard)
        if (rows.isEmpty()) return ""
        val text = StringBuilder(ChatText.plain(rows[0]))
        for (i in 1 until rows.size) {
            if (skipBlank && rows[i].isBlank()) continue
            text.append('\n').append(ChatText.plain(rows[i]))
        }
        return text.toString()
    }
}
