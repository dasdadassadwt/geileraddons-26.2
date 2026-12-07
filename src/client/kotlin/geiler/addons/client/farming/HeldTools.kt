package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.world.item.ItemStack
import java.util.Locale

/**
 * The one held-tool classifier of the Garden: farming tools, the pest vacuum and the pest lasso. It reads the three facts
 * an item offers, in this order: the category at the end of the rarity line (`LEGENDARY VACUUM`), the SkyBlock id, and
 * (only when a caller asks for it) the display name. Pest Finder, Pest Timer, Farming Profit Tracker, the Garden
 * keybinds and the Stereo Harmony / Mantid displays all read it.
 */
object HeldTools {
    enum class Group { FARMING_TOOL, VACUUM, LASSO, OTHER }

    private val EXTRA_TOOLS = setOf("SQUEAKY_MOUSEMAT")
    private val TOOL_WORDS = setOf("HOE", "DICER")
    private val NAME_TOOLS = listOf("hoe", "chopper", "dicer", "scythe", "knife", "cutter", "sunder", "melonking", "farming axe")

    /** Any fact may be null. [name] is only read when given; leave it null for the id-and-category classification. */
    @JvmStatic
    @JvmOverloads
    fun group(skyblockId: String?, category: String? = null, name: String? = null): Group {
        val line = category?.let { ChatText.stripForMatch(it).trim() }
        if (line != null) {
            if (line.endsWith(" VACUUM")) return Group.VACUUM
            if (line.endsWith(" LASSO")) return Group.LASSO
        }
        if (skyblockId != null) {
            val words = skyblockId.split('_')
            if ("VACUUM" in words) return Group.VACUUM
            if (skyblockId in EXTRA_TOOLS || CropMilestones.Crop.byTool(skyblockId) != null || words.any { it in TOOL_WORDS }) return Group.FARMING_TOOL
        }
        if (name != null) {
            val lower = ChatText.stripForMatch(name).lowercase(Locale.ROOT)
            if (lower.isBlank()) return Group.OTHER
            if ("vacuum" in lower) return Group.VACUUM
            if ("lasso" in lower) return Group.LASSO
            if (NAME_TOOLS.any { it in lower }) return Group.FARMING_TOOL
        }
        return Group.OTHER
    }

    /** Hoes, dicers, the other crop tools, the mousemat and pest vacuums, by SkyBlock id. */
    @JvmStatic
    fun isFarmingTool(skyblockId: String?): Boolean = group(skyblockId).let { it == Group.FARMING_TOOL || it == Group.VACUUM }

    /** Client thread. With [useName] an item without a known id or category is also classified by its display name. */
    @JvmStatic
    @JvmOverloads
    fun of(stack: ItemStack?, useName: Boolean = false): Group {
        if (stack == null || stack.isEmpty) return Group.OTHER
        val category = SkyblockItems.loreLines(stack).lastOrNull { it.isNotBlank() }
        val id = SkyblockItems.skyBlockId(stack).ifEmpty { null }
        return group(id, category, if (useName) SkyblockItems.realName(stack) else null)
    }

    /** True for a vacuum or lasso. */
    @JvmStatic
    fun isPestTool(group: Group): Boolean = group == Group.VACUUM || group == Group.LASSO

    /** A disabled filter always shows; an enabled filter shows only the selected groups of the main or off hand. */
    @JvmStatic
    fun shouldShow(filterEnabled: Boolean, farmingTool: Boolean, vacuum: Boolean, lasso: Boolean, mainHand: Group, offHand: Group): Boolean {
        if (!filterEnabled) return true
        fun selected(group: Group) = when (group) {
            Group.FARMING_TOOL -> farmingTool
            Group.VACUUM -> vacuum
            Group.LASSO -> lasso
            Group.OTHER -> false
        }
        return selected(mainHand) || selected(offHand)
    }
}
