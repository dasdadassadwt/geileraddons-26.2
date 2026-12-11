package geiler.addons.client.mixin;

import java.util.UUID;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import geiler.addons.client.module.impl.NoLoadingScreenModule;
import net.minecraft.client.resources.server.DownloadedPackSource;
import net.minecraft.client.resources.server.PackLoadFeedback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Loading Screen: marks server pack reloads and drops reports for packs already answered early. */
@Mixin(DownloadedPackSource.class)
public abstract class DownloadedPackSourceMixin {
	@Inject(method = "startReload", at = @At("HEAD"))
	private void geileraddons$reloadStarts(CallbackInfo ci) {
		NoLoadingScreenModule.INSTANCE.serverPackReload(true);
	}

	@Inject(method = "startReload", at = @At("RETURN"))
	private void geileraddons$reloadStarted(CallbackInfo ci) {
		NoLoadingScreenModule.INSTANCE.serverPackReload(false);
	}

	@ModifyReturnValue(method = "createPackResponseSender", at = @At("RETURN"))
	private static PackLoadFeedback geileraddons$dropAnsweredReports(PackLoadFeedback sender) {
		return new PackLoadFeedback() {
			@Override
			public void reportUpdate(UUID id, PackLoadFeedback.Update update) {
				if (!NoLoadingScreenModule.INSTANCE.dropsPackReport(id)) sender.reportUpdate(id, update);
			}

			@Override
			public void reportFinalResult(UUID id, PackLoadFeedback.FinalResult result) {
				if (!NoLoadingScreenModule.INSTANCE.dropsPackReport(id)) sender.reportFinalResult(id, result);
			}
		};
	}
}
