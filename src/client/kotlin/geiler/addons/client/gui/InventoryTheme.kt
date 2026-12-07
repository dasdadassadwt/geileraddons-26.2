package geiler.addons.client.gui

import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot

/**
 * The Theme setting "Click GUI Inventories": chest menus and the player inventory get a themed panel and slots in place
 * of the vanilla texture. Slots stay where vanilla puts them, so clicks, tooltips and other overlays are unchanged.
 */
object InventoryTheme {
    private var logged: AbstractContainerScreen<*>? = null

    @JvmStatic
    fun applies(screen: Any?): Boolean =
        (screen is ContainerScreen || screen is InventoryScreen) && VisualModule.INSTANCE.clickGuiInventories().value()

    /** Pure rule: player-menu slot [index] hidden by the theme toggles (0 result, 1-4 the 2x2 grid, 45 offhand). */
    @JvmStatic
    fun hiddenSlotIndex(index: Int, hideOffhand: Boolean, hideCrafting: Boolean): Boolean =
        (hideCrafting && index in 0..4) || (hideOffhand && index == OFFHAND_SLOT)

    /** `Slot.isActive`: false for a hidden slot of the themed player inventory, so it is not drawn, hovered or clicked. */
    @JvmStatic
    fun hidesSlot(slot: Slot): Boolean {
        val visual = VisualModule.INSTANCE
        if (!visual.hideOffhandSlot() && !visual.hideCraftingGrid()) return false
        val client = Minecraft.getInstance() ?: return false
        val screen = client.gui?.screen() as? InventoryScreen ?: return false
        if (!applies(screen) || !hiddenSlotIndex(slot.index, visual.hideOffhandSlot(), visual.hideCraftingGrid())) return false
        return screen.menu.slots.getOrNull(slot.index) === slot
    }

    /** Whether the themed player inventory leaves out [text] (its "Crafting" title while the grid is hidden). */
    @JvmStatic
    fun hidesLabel(screen: Any?, text: Component): Boolean =
        screen is InventoryScreen && applies(screen) && VisualModule.INSTANCE.hideCraftingGrid() && text === screen.title

    /** The offhand slot is gone from the themed inventory. */
    @JvmStatic
    fun offhandHidden(screen: Any?): Boolean = screen is InventoryScreen && applies(screen) && VisualModule.INSTANCE.hideOffhandSlot()

    private const val OFFHAND_SLOT = 45

    /** The color of the "Chest" / "Inventory" labels: the theme's text color while themed, else [vanilla]. */
    @JvmStatic
    fun labelColor(screen: Any?, vanilla: Int): Int = if (applies(screen)) GuiTheme.TEXT_PRIMARY else vanilla

    @JvmStatic
    fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor) {
        VisualModule.INSTANCE.refreshTheme()
        val access = screen as AbstractContainerScreenAccess
        val left = access.`geileraddons$getLeftPos`()
        val top = access.`geileraddons$getTopPos`()
        InventorySurfaces.panel(graphics, left, top, access.`geileraddons$getImageWidth`(), access.`geileraddons$getImageHeight`(), false)
        if (screen is InventoryScreen) {
            // The player model box and the crafting arrow were part of the texture.
            InventorySurfaces.card(graphics, left + 25, top + 7, 51, 72, false, false)
            if (!VisualModule.INSTANCE.hideCraftingGrid()) {
                graphics.text(Minecraft.getInstance().font, "→", left + 139, top + 32, GuiTheme.TEXT_SECONDARY, false)
            }
        }
        // Bordered cards with a gap: the flat Click GUI slot fills 18x18 and neighbouring slots merge into one block.
        for (slot in screen.menu.slots) {
            if (slot.isActive) InventorySurfaces.card(graphics, left + slot.x, top + slot.y, 16, 16, false, false)
        }
        if (logged !== screen) {
            logged = screen
            GeilerAddonsLog.write(Category.VISUAL, VisualModule.INSTANCE.name(), Minecraft.getInstance().level?.gameTime ?: 0L,
                "INVENTORY themed screen=${screen.javaClass.simpleName} slots=${screen.menu.slots.size} " +
                    "hideOffhand=${VisualModule.INSTANCE.hideOffhandSlot()} hideCrafting=${VisualModule.INSTANCE.hideCraftingGrid()}")
        }
    }
}
