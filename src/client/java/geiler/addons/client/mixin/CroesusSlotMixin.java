package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.CroesusModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Croesus: hides claimed runs, tints slots behind their items, and draws opened chest profit in the title bar. */
@Mixin(AbstractContainerScreen.class)
public abstract class CroesusSlotMixin {
	@Shadow
	protected int imageWidth;
	@Shadow
	protected int titleLabelX;
	@Shadow
	protected int titleLabelY;

	@Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true)
	private void geileraddons$croesusSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY,
		CallbackInfo ci) {
		AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
		if (CroesusModule.INSTANCE.onExtractSlot(graphics, screen, slot)) ci.cancel();
		else if (geiler.addons.client.module.impl.BazaarVolumeModule.INSTANCE.onExtractSlot(graphics, screen, slot)) ci.cancel();
	}

	/** Croesus: draws the opened dungeon chest's profit right-aligned in the container title bar. */
	@Inject(method = "extractLabels", at = @At("TAIL"))
	private void geileraddons$croesusChestTitleProfit(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		CroesusModule.INSTANCE.drawChestTitleProfit(
			graphics, (AbstractContainerScreen<?>) (Object) this, Minecraft.getInstance().font,
			imageWidth, titleLabelX, titleLabelY);
	}

	/** Bazaar Volume: the sign's own tooltip replaces the filler pane's. */
	@Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true)
	private void geileraddons$bazaarVolumeTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
		if (geiler.addons.client.module.impl.BazaarVolumeModule.INSTANCE.onExtractTooltip(graphics, screen, mouseX, mouseY)) ci.cancel();
	}

	/** The profit list goes above the chest screen, which would cover or dim the normal HUD layer. */
	@Inject(method = "extractTooltip", at = @At("HEAD"))
	private void geileraddons$croesusList(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		CroesusModule.INSTANCE.drawOverScreen(graphics, (AbstractContainerScreen<?>) (Object) this);
		geiler.addons.client.module.impl.RareDropRatModule.INSTANCE.drawOverScreen(graphics);
	}
}
