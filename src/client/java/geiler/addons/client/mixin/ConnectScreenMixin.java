package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.NoLoadingScreenModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No Loading Screen: while connecting there is no world to show yet, so the screen the player came from stays drawn
 * (without hover) with a small "Connecting" line in the corner instead of the full-screen connecting page.
 */
@Mixin(ConnectScreen.class)
public abstract class ConnectScreenMixin extends Screen {
	@Shadow @Final private Screen parent;
	@Shadow private Component status;
	@Unique private boolean geileraddons$recorded;

	private ConnectScreenMixin(Component title) {
		super(title);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		if (geileraddons$hide()) parent.extractBackground(graphics, -1, -1, delta);
		else super.extractBackground(graphics, mouseX, mouseY, delta);
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void geileraddons$drawParent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (!geileraddons$hide()) return;
		if (!geileraddons$recorded) {
			geileraddons$recorded = true;
			NoLoadingScreenModule.INSTANCE.recordConnectHidden(parent.getClass().getSimpleName());
		}
		parent.extractRenderState(graphics, -1, -1, delta);
		String line = NoLoadingScreenModule.connectingLine(status == null ? null : status.getString());
		graphics.text(font, line, 6, height - font.lineHeight - 6, 0xFFFFFFFF, true);
		ci.cancel();
	}

	@Unique
	private boolean geileraddons$hide() {
		return parent != null && NoLoadingScreenModule.INSTANCE.shouldSkip();
	}
}
