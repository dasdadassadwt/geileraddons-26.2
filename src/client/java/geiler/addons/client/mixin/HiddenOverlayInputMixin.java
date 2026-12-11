package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import geiler.addons.client.module.impl.NoLoadingScreenModule;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Overlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** No Loading Screen: a hidden server pack overlay does not block mouse, typing or keybinds. */
@Mixin({ MouseHandler.class, KeyboardHandler.class, Minecraft.class })
public abstract class HiddenOverlayInputMixin {
	@ModifyExpressionValue(method = { "onButton", "onScroll", "handleAccumulatedMovement", "charTyped", "preeditCallback", "tick" },
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;overlay()Lnet/minecraft/client/gui/screens/Overlay;"))
	private Overlay geileraddons$ignoreHiddenOverlay(Overlay overlay) {
		return NoLoadingScreenModule.INSTANCE.isHidden(overlay) ? null : overlay;
	}
}
