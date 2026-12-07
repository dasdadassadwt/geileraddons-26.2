package geiler.addons.client.gui

import geiler.addons.client.module.impl.CustomPartyFinderModule
import geiler.addons.client.module.impl.ItemListModule
import geiler.addons.client.module.impl.StorageOverlayModule
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen

/**
 * True while the player is typing into a text box on [screen]: a vanilla box, or one of the mod's own search boxes
 * drawn over menus. Menu keybinds (capture, wardrobe, pets, leap, slot binding) stay quiet then, so letters reach the box.
 */
object TextInputFocus {
    @JvmStatic
    fun active(screen: Screen?): Boolean =
        screen?.focused is EditBox ||
            ItemListModule.INSTANCE.panel.searchFocused ||
            StorageOverlayModule.INSTANCE.searchFocused ||
            CustomPartyFinderModule.INSTANCE.searchFocused
}
