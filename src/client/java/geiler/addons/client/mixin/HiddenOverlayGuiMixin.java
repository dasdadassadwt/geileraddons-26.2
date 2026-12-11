package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import geiler.addons.client.module.impl.NoLoadingScreenModule;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Overlay;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** No Loading Screen: draws the open screen as usual and keeps chat keys while a hidden overlay is active. */
@Mixin(Gui.class)
public abstract class HiddenOverlayGuiMixin {
	@ModifyExpressionValue(method = { "extractRenderState", "handleKeybinds" }, at = @At(value = "FIELD",
		target = "Lnet/minecraft/client/gui/Gui;overlay:Lnet/minecraft/client/gui/screens/Overlay;", opcode = Opcodes.GETFIELD))
	private Overlay geileraddons$ignoreHiddenOverlay(Overlay overlay) {
		return NoLoadingScreenModule.INSTANCE.isHidden(overlay) ? null : overlay;
	}
}
