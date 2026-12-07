package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.ItemStack

/**
 * The one reader of the Configure Plots menu (the desk's plot map): which slot holds which plot, the plot's name, and
 * how many pests it has. Pest Finder's pest core ([PestApi]) reads it when the menu opens; the Garden Plots overlay reads
 * it when the menu closes. Slot `2 + 9 * row + column` holds grid cell `row * 5 + column` (see [GardenPlotsRules]).
 */
object GardenPlotMenu {
    const val TITLE = "Configure Plots"
    const val BARN_NAME = "The Barn"

    private val pestLore = Regex("This plot has (\\d+) Pests?!")
    private val cleanupLore = Regex("^Cleanup: .* Completed")
    private val NOT_PLOT_ITEMS = setOf("red_stained_glass_pane", "black_stained_glass_pane", "oak_button")

    /**
     * One plot's item. [name] is the plot name ("The Barn" for the barn), null when the item is not a plot with a plain
     * name. [pests] is the pest count from the lore, null for a locked or not yet cleaned plot (its lore shows a cost or
     * the cleanup progress instead).
     */
    class Cell(val gridIndex: Int, val plotId: Int, val name: String?, val pests: Int?, val stack: ItemStack?) {
        val barn: Boolean get() = gridIndex == GardenPlotsRules.BARN
    }

    /** Menu slot of grid cell [gridIndex]. */
    @JvmStatic
    fun slotOf(gridIndex: Int): Int = 2 + (gridIndex / GardenPlotsRules.GRID) * 9 + gridIndex % GardenPlotsRules.GRID

    /** The plot name of an item named [hoverName] (colors already removed), or null when it is not a plain plot name. */
    @JvmStatic
    fun plotName(hoverName: String): String? = if (hoverName == BARN_NAME) BARN_NAME else GardenPlotsRules.plotName(hoverName)

    /** Pests from a plot item's lore lines (colors removed): null for a locked or uncleaned plot, else the count (0 when none). */
    @JvmStatic
    fun pests(lore: List<String>): Int? {
        if (lore.any { it.startsWith("Cost:") || cleanupLore.containsMatchIn(it) }) return null
        return lore.firstNotNullOfOrNull { pestLore.find(it)?.groupValues?.get(1)?.toInt() } ?: 0
    }

    /** Every plot item of the menu that [item] answers for (by menu slot), left out when empty or a pane or button. */
    @JvmStatic
    fun read(item: (Int) -> ItemStack?): List<Cell> {
        val cells = ArrayList<Cell>()
        for (plot in GardenPlotGrid.plots()) {
            val index = GardenPlotsRules.gridIndexOfPlot(plot.id)
            val stack = item(slotOf(index)) ?: continue
            if (stack.isEmpty || BuiltInRegistries.ITEM.getKey(stack.item).path in NOT_PLOT_ITEMS) continue
            val name = plotName(ChatText.stripForMatch(stack.hoverName.string).trim())
            val lore = SkyblockItems.loreLines(stack).map { ChatText.stripForMatch(it).trim() }
            cells += Cell(index, plot.id, name, pests(lore), stack)
        }
        return cells
    }
}
