package geiler.addons.client.gui

import geiler.addons.client.module.impl.ExperimentSolverModule
import geiler.addons.client.module.impl.StorageOverlayModule
import geiler.addons.client.module.impl.TerminalSolverModule
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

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
}
