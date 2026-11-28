package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.ScreenshotCopyModule;
import java.util.function.Consumer;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Screenshot Copy: wraps the result callback so the saved screenshot can be copied to the clipboard. */
@Mixin(Screenshot.class)
public abstract class ScreenshotCopyMixin {
	@ModifyVariable(method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V",
		at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private static Consumer<Component> geileraddons$copyScreenshot(Consumer<Component> callback) {
		return ScreenshotCopyModule.INSTANCE.wrap(callback);
	}
}
