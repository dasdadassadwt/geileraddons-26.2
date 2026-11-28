package geiler.addons.client.slayer

import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import net.minecraft.world.scores.Scoreboard

/** Reads the sidebar as plain text, one row per line, for `SlayerScoreboardParser`. */
object SlayerSidebar {
    fun read(scoreboard: Scoreboard?): String = ScoreboardSnapshotCapture.sidebarText(scoreboard)
}
