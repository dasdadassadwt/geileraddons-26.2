package geiler.addons.client.mixin;

import geiler.addons.client.macros.input.MouseRelease;
import geiler.addons.client.module.impl.GeneralModule;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the pause menu from opening when the window loses focus while a macro runs with the mouse let go: the point of
 * letting it go is to use another window, and with a screen open the macro stands still. No Pause (General) does the same
 * for normal play.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMacroMixin {
	@Inject(method = "pauseIfInactive", at = @At("HEAD"), cancellable = true)
	private void geileraddons$keepRunningUnfocused(CallbackInfo info) {
		if (MouseRelease.active()) info.cancel();
	}

	@Unique private boolean geileraddons$leftUnpaused;

	/** Runs once per frame. GLFW itself releases held keys and buttons when the window loses focus. */
	@Inject(method = "pauseIfInactive", at = @At("HEAD"), cancellable = true)
	private void geileraddons$noPause(CallbackInfo info) {
		Minecraft client = (Minecraft) (Object) this;
		if (!client.isWindowActive()) {
			if (GeneralModule.INSTANCE.noPause().value()) {
				geileraddons$leftUnpaused = true;
				info.cancel();
			}
			return;
		}
		if (!geileraddons$leftUnpaused) return;
		geileraddons$leftUnpaused = false;
		// A screen that closed while unfocused could not take the mouse back; vanilla relies on the pause menu for that.
		if (client.player != null && client.gui.screen() == null) client.mouseHandler.grabMouse();
	}
}
