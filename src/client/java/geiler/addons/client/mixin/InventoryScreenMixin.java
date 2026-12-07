package geiler.addons.client.mixin;

import geiler.addons.client.gui.InventoryButtonOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps the button strip above the complete vanilla player-inventory surface. */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin {
	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
		at = @At("TAIL"))
	private void geileraddons$renderInventoryButtons(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
		float delta, CallbackInfo ci) {
		InventoryButtonOverlay.render((InventoryScreen) (Object) this, graphics, mouseX, mouseY);
		geiler.addons.client.rename.RenamePaintbrush.render((InventoryScreen) (Object) this, graphics, mouseX, mouseY);
		geiler.addons.client.module.impl.GardenPlotsOverlayModule.INSTANCE.renderOnInventory((InventoryScreen) (Object) this, graphics, mouseX, mouseY);
		geiler.addons.client.module.impl.EquipmentInInventoryModule.INSTANCE.renderOnInventory((InventoryScreen) (Object) this, graphics, mouseX, mouseY);
	}

	@Inject(method = "getRecipeBookButtonPosition", at = @At("RETURN"), cancellable = true)
	private void geileraddons$recipeButtonClearOfOffhand(CallbackInfoReturnable<ScreenPosition> cir) {
		int shift = geiler.addons.client.module.impl.EquipmentInInventoryModule.INSTANCE.recipeButtonShift();
		if (shift != 0) cir.setReturnValue(new ScreenPosition(cir.getReturnValue().x() + shift, cir.getReturnValue().y()));
	}

	@Inject(method = "mouseReleased", at = @At("TAIL"))
	private void geileraddons$releaseInventoryButtonDrag(MouseButtonEvent event,
		CallbackInfoReturnable<Boolean> cir) {
		InventoryButtonOverlay.mouseReleased((InventoryScreen) (Object) this);
	}

	/** Theme "Click GUI Inventories": a themed panel replaces the inventory texture. */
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

	/** Theme "Click GUI Inventories": the dark vanilla label color is unreadable on the themed panel. */
	@com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(method = "extractLabels",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V"))
	private void geileraddons$themeLabels(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font,
		net.minecraft.network.chat.Component text, int x, int y, int color, boolean shadow,
		com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original) {
		if (geiler.addons.client.gui.InventoryTheme.hidesLabel(this, text)) return;
		original.call(graphics, font, text, x, y, geiler.addons.client.gui.InventoryTheme.labelColor(this, color), shadow);
	}
}
