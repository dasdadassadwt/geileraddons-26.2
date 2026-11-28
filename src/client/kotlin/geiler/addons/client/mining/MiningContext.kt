package geiler.addons.client.mining

import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.farming.PestWidgetReader
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island

/** Where the player is, for every Mining module: one place so the island rules cannot drift apart. */
object MiningContext {
    /** Islands that have mining content the Mining HUDs read. */
    @JvmStatic
    fun inMiningIsland(): Boolean = when (HypixelModApi.currentIsland()) {
        Island.DWARVEN_MINES, Island.CRYSTAL_HOLLOWS, Island.MINESHAFT, Island.DEEP_CAVERNS, Island.GOLD_MINE -> true
        else -> false
    }

    @JvmStatic
    fun on(island: Island): Boolean = HypixelModApi.currentIsland() == island

    /** The sidebar scoreboard as plain lines (title first), or empty when none is shown. */
    @JvmStatic
    fun sidebarLines(): List<String> {
        val scoreboard = net.minecraft.client.Minecraft.getInstance().level?.scoreboard ?: return emptyList()
        val rows = ScoreboardSnapshotCapture.sidebarRows(scoreboard)
            .filterIndexed { index, row -> index == 0 || row.isNotBlank() }
            .map { geiler.addons.client.tree.ChatText.plain(it) }
        return rows
    }

    /** The tab list in vanilla order, or empty off the client thread or outside a world. */
    @JvmStatic
    fun tabLines(): List<String> = PestWidgetReader.currentTabList()
}
