package geiler.addons.client.account

import geiler.addons.client.gui.SessionScreen
import geiler.addons.client.module.impl.SessionLoginModule
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.network.chat.Component

/** A "Session" button in the title screen's top-right corner that opens the [SessionScreen] token login. */
object SessionButton {
    private const val LABEL = "Session"
    private const val WIDTH = 100
    private const val HEIGHT = 20
    private const val MARGIN = 4

    fun register() {
        ScreenEvents.AFTER_INIT.register { _, screen, width, _ ->
            if (!SessionLoginModule.INSTANCE.isEnabled() || screen !is TitleScreen) return@register
            val widgets = Screens.getWidgets(screen)
            // AFTER_INIT fires once per init, but guard anyway so a second pass cannot stack buttons.
            if (widgets.any { it is Button && it.message.string == LABEL }) return@register
            widgets.add(
                Button.builder(Component.literal(LABEL)) {
                    Minecraft.getInstance().gui.setScreen(SessionScreen(screen))
                }.bounds(width - MARGIN - WIDTH, MARGIN, WIDTH, HEIGHT).build(),
            )
            SessionLoginModule.INSTANCE.buttonAdded()
        }
    }
}
