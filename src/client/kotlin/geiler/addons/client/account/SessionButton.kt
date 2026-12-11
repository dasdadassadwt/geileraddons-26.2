package geiler.addons.client.account

import geiler.addons.client.gui.SessionDropdown
import geiler.addons.client.module.impl.SessionLoginModule
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.gui.screens.TitleScreen

/** Adds the [SessionDropdown] token login to the title screen's top-right corner. */
object SessionButton {
    fun register() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (!SessionLoginModule.INSTANCE.isEnabled() || screen !is TitleScreen) return@register
            // AFTER_INIT fires once per init, but guard anyway so a second pass cannot stack buttons.
            if (Screens.getWidgets(screen).any { it is SessionDropdown.Header }) return@register
            SessionDropdown(screen).attach()
            SessionLoginModule.INSTANCE.buttonAdded()
        }
    }
}
