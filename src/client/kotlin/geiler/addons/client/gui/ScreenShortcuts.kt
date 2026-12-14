package geiler.addons.client.gui

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.mixin.AbstractSignEditScreenAccessor
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.CustomMainMenuModule
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.tree.ChatText
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.network.chat.Component

/** General's "Enter Confirms Menus" (input signs and the confirm menus below) and Custom Main Menu's "Quit To Desktop Button". */
object ScreenShortcuts {
    private const val NAME = "Screen Shortcuts"

    /** Menu title to the slot Enter clicks; read from captured Hypixel menus. */
    private val CONFIRM_SLOTS = mapOf(
        "Undersized party!" to 13,
        "Confirm Instant Buy" to 13,
        "Confirm Purchase" to 11,
        "Confirm BIN Auction" to 11,
    )
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { NAME }, 8, 200L, 128)
    private var diagnosticsOn = false
    private var confirmed = 0

    fun register() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractSignEditScreen) bindEnter(screen)
            if (screen is AbstractContainerScreen<*>) bindMenuEnter(screen)
            if (screen is PauseScreen && screen.showsPauseMenu()) addQuitButton(screen)
        }
    }

    /** Client tick: opens or closes the diagnostics with the General switches. */
    fun tick() {
        val general = GeneralModule.INSTANCE
        val on = general.enterConfirmsSigns().value() || CustomMainMenuModule.INSTANCE.showsQuitButton()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) diagnostics.enable("signs=${general.enterConfirmsSigns().value()}") else diagnostics.disable()
        }
        if (!on) return
        diagnostics.advance()
        diagnostics.statusOnChange {
            "enterSigns=${general.enterConfirmsSigns().value()} quitButton=${CustomMainMenuModule.INSTANCE.showsQuitButton()} confirmed=$confirmed"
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

    /** Enter clicks the confirm slot of a known menu, once its item has arrived; a focused text box keeps Enter. */
    private fun bindMenuEnter(screen: AbstractContainerScreen<*>) {
        ScreenKeyboardEvents.allowKeyPress(screen).register { target, event ->
            val enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
            if (!enter || !GeneralModule.INSTANCE.enterConfirmsSigns().value() || TextInputFocus.active(target)) return@register true
            val menu = target as AbstractContainerScreen<*>
            val title = ChatText.stripSection(menu.title.string)
            val slot = CONFIRM_SLOTS[title] ?: return@register true
            if (menu.menu.slots.getOrNull(slot)?.item?.isEmpty != false) return@register true
            if (!ContainerSurfaces.clickSlot(menu, slot)) return@register true
            confirmed++
            diagnostics.event("MENU_ENTER title=$title slot=$slot")
            false
        }
    }

    /** One click closes the game, like closing the window: the world is left and saved the vanilla way. */
    private fun addQuitButton(screen: PauseScreen) {
        if (!CustomMainMenuModule.INSTANCE.showsQuitButton()) return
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
