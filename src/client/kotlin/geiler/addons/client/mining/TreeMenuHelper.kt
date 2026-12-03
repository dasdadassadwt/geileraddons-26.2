package geiler.addons.client.mining

import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

/**
 * Shared rendering and tooltip insertion helpers for Heart of the Mountain and
 * Heart of the Forest perk tree menus.
 */
object TreeMenuHelper {
    @JvmStatic
    fun drawSlotHighlights(
        graphics: GuiGraphicsExtractor,
        slots: List<Slot>,
        read: (ItemStack) -> HotmText.Reading?,
    ) {
        for (slot in slots) {
            if (!slot.isActive || slot.item.isEmpty) continue
            val reading = read(slot.item) ?: continue
            val color = HotmText.highlight(reading)
            if (color == 0) continue
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, color)
        }
    }

    @JvmStatic
    fun heartTokens(stack: ItemStack, menuTitle: String, showTokens: Boolean): String {
        if (!showTokens || !stack.hoverName.string.equals(menuTitle, ignoreCase = true)) return ""
        return HotmText.tokens(SkyblockItems.loreLines(stack))?.takeIf { it > 0 }?.toString().orEmpty()
    }

    @JvmStatic
    fun drawSlotText(graphics: GuiGraphicsExtractor, text: String, x: Int, y: Int, color: Int) {
        val font = Minecraft.getInstance().font
        graphics.text(font, text, x + 17 - font.width(text), y + 9, color, true)
    }

    /** Inserts [extra] lines below a perk's `Cost` line, or at the end when no `Cost` line is present. */
    @JvmStatic
    fun insertUnderCost(lines: MutableList<Component>, extra: List<String>) {
        if (extra.isEmpty()) return
        val costIndex = lines.indexOfFirst { it.string.trim() == "Cost" }
        var at = if (costIndex >= 0) (costIndex + 2).coerceAtMost(lines.size) else lines.size
        lines.add(at++, Component.literal(" "))
        for (line in extra) lines.add(at++, Component.literal(line))
    }
}
