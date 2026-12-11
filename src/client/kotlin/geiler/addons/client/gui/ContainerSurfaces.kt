package geiler.addons.client.gui

import geiler.addons.client.module.impl.ExperimentSolverModule
import geiler.addons.client.module.impl.StorageOverlayModule
import geiler.addons.client.module.impl.TerminalSolverModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ContainerInput

/**
 * Single registry for container screens whose vanilla chest background is replaced
 * by a custom overlay or skin, so container mixins never drift out of sync.
 */
object ContainerSurfaces {
    @JvmStatic
    fun ownsBackground(screen: AbstractContainerScreen<*>): Boolean =
        ExperimentSolverModule.INSTANCE.ownsScreen(screen) ||
            TerminalSolverModule.INSTANCE.ownsScreen(screen) ||
            StorageOverlayModule.INSTANCE.ownsScreen(screen) ||
            ContainerSkins.owns(screen)

    /** Clicks a menu slot as a plain left click (or a middle click); false when there is no player or no such slot. */
    fun clickSlot(screen: AbstractContainerScreen<*>, slot: Int, middle: Boolean = false): Boolean {
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        val gameMode = client.gameMode ?: return false
        if (!client.isSameThread || slot !in screen.menu.slots.indices) return false
        if (middle) gameMode.handleContainerInput(screen.menu.containerId, slot, 2, ContainerInput.CLONE, player)
        else gameMode.handleContainerInput(screen.menu.containerId, slot, 0, ContainerInput.PICKUP, player)
        return true
    }
}
