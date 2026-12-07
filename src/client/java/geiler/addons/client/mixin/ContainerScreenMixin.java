package geiler.addons.client.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops or themes the vanilla chest texture: hidden under custom surfaces, replaced by the Click GUI look when set. */
@Mixin(ContainerScreen.class)
public abstract class ContainerScreenMixin {
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void geileraddons$hideExperimentContainerBackground(GuiGraphicsExtractor graphics,
		int mouseX, int mouseY, float delta, CallbackInfo ci) {
		AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
		if (geiler.addons.client.gui.ContainerSurfaces.ownsBackground(screen)) ci.cancel();
	}

	/** Theme "Click GUI Inventories": one themed panel replaces both halves of the chest texture. */
	@com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(method = "extractBackground",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blit(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIFFIIII)V"))
	private void geileraddons$themeBackground(GuiGraphicsExtractor graphics, com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
		net.minecraft.resources.Identifier texture, int x, int y, float u, float v, int width, int height, int textureWidth,
		int textureHeight, com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original) {
		if (!geiler.addons.client.gui.InventoryTheme.applies(this)) {
			original.call(graphics, pipeline, texture, x, y, u, v, width, height, textureWidth, textureHeight);
		} else if (v == 0.0F) {
			geiler.addons.client.gui.InventoryTheme.draw((net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) (Object) this, graphics);
		}
	}
}
