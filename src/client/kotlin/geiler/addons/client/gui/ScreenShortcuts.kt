package geiler.addons.client.gui

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.mixin.AbstractSignEditScreenAccessor
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.network.chat.Component

/** General settings "Enter Confirms Signs" and "Quit To Desktop Button". */
object ScreenShortcuts {
    private const val NAME = "Screen Shortcuts"
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { NAME }, 8, 200L, 128)
    private var diagnosticsOn = false
    private var confirmed = 0

    fun register() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractSignEditScreen) bindEnter(screen)
            if (screen is PauseScreen && screen.showsPauseMenu()) addQuitButton(screen)
        }
    }

    /** Client tick: opens or closes the diagnostics with the General switches. */
    fun tick() {
        val general = GeneralModule.INSTANCE
        val on = general.enterConfirmsSigns().value() || general.quitToDesktopButton().value()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) diagnostics.enable("signs=${general.enterConfirmsSigns().value()}") else diagnostics.disable()
        }
        if (!on) return
        diagnostics.advance()
        diagnostics.statusOnChange {
            "enterSigns=${general.enterConfirmsSigns().value()} quitButton=${general.quitToDesktopButton().value()} confirmed=$confirmed"
        }
    }

    private fun bindEnter(screen: AbstractSignEditScreen) {
        ScreenKeyboardEvents.allowKeyPress(screen).register { target, event ->
            val enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
            if (!enter || !GeneralModule.INSTANCE.enterConfirmsSigns().value()) return@register true
            val lines = (target as AbstractSignEditScreenAccessor).`geileraddons$messages`().toList()
            if (!SignPrompt.isInput(lines)) return@register true
            confirmed++
            diagnostics.event("SIGN_ENTER typedLength=${lines.firstOrNull()?.length ?: 0}")
            target.onClose()
            false
        }
    }

    /** One click closes the game, like closing the window: the world is left and saved the vanilla way. */
    private fun addQuitButton(screen: PauseScreen) {
        if (!GeneralModule.INSTANCE.quitToDesktopButton().value()) return
        val widgets = Screens.getWidgets(screen)
        val buttons = widgets.filterIsInstance<AbstractWidget>().filterIsInstance<Button>()
        val bottom = buttons.maxOfOrNull { it.y + it.height } ?: (screen.height / 2 + 60)
        val y = minOf(bottom + 4, screen.height - 24)
        widgets.add(
            Button.builder(Component.literal("Quit to Desktop")) {
                diagnostics.event("QUIT_BUTTON")
                Minecraft.getInstance().stop()
            }.bounds(screen.width / 2 - 102, y, 204, 20).build(),
        )
    }
}
