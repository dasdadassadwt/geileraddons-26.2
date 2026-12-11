package geiler.addons.client.mixin;

import java.util.Optional;
import java.util.function.Consumer;
import geiler.addons.client.module.impl.NoLoadingScreenModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.packs.resources.ReloadInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Loading Screen: a hidden server pack overlay is never drawn, so it finishes from tick alone. */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
	@Shadow @Final private Minecraft minecraft;
	@Shadow @Final private ReloadInstance reload;
	@Shadow @Final private Consumer<Optional<Throwable>> onFinish;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void geileraddons$markServerPackOverlay(CallbackInfo ci) {
		NoLoadingScreenModule.INSTANCE.onLoadingOverlay(this);
	}

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void geileraddons$finishHidden(CallbackInfo ci) {
		if (!NoLoadingScreenModule.INSTANCE.isHidden(this)) return;
		ci.cancel();
		if (!this.reload.isDone()) return;
		Throwable error = null;
		try {
			this.reload.checkExceptions();
			this.onFinish.accept(Optional.empty());
		} catch (Throwable thrown) {
			error = thrown;
			this.onFinish.accept(Optional.of(thrown));
		}
		NoLoadingScreenModule.INSTANCE.onHiddenReloadDone(error);
		this.minecraft.gui.setOverlay(null);
		Screen screen = this.minecraft.gui.screen();
		if (screen != null) screen.init(this.minecraft.getWindow().getGuiScaledWidth(), this.minecraft.getWindow().getGuiScaledHeight());
	}
}
