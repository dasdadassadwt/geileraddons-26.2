package geiler.addons.client.mixin;

import java.util.concurrent.CompletableFuture;
import org.slf4j.LoggerFactory;
import geiler.addons.client.module.impl.SafariFloorDropsModule;
import geiler.addons.client.module.impl.TikiHelperModule;
import geiler.addons.client.module.impl.SpiritLeapPovRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Taps the player's own attack/use input. Injected at HEAD so the skull's state is recorded as it
 * was <em>before</em> the click, which is the half of the before/after pair the block-update packet
 * can't provide, and so a floor drop stops being marked the instant it is acted on.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {

	/** Restore projections before Minecraft replaces the level reference. */
	@Inject(method = "setLevel", at = @At("HEAD"))
	private void geileraddons$restoreDoorOverlayBeforeLevelReplacement(ClientLevel nextLevel, CallbackInfo ci) {
		Minecraft client = (Minecraft) (Object) this;
		ClientLevel previousLevel = client.level;
		if (previousLevel != nextLevel) SpiritLeapPovRenderer.INSTANCE.onWorldChanged(previousLevel, nextLevel);
		if (client.isSameThread() && previousLevel != null && previousLevel != nextLevel)
			geiler.addons.client.dungeon.DungeonDoorBlockOverlayController.restoreAndClear(previousLevel);
	}

	/** Disconnect also clears the connection before clearClientLevel; restore while the old chunk data exists. */
	@Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
	private void geileraddons$restoreDoorOverlayBeforeDisconnect(Screen screen, boolean preserveResourcePacks,
		boolean showTitle, CallbackInfo ci) {
		geileraddons$onLevelLeaving((Minecraft) (Object) this);
	}

	/** Safety net for teardown paths that clear the world without using Minecraft.disconnect. */
	@Inject(method = "clearClientLevel", at = @At("HEAD"))
	private void geileraddons$restoreDoorOverlayBeforeLevelTeardown(Screen screen, CallbackInfo ci) {
		geileraddons$onLevelLeaving((Minecraft) (Object) this);
	}

	private static void geileraddons$onLevelLeaving(Minecraft client) {
		ClientLevel level = client.level;
		if (level == null) return;
		SpiritLeapPovRenderer.INSTANCE.onWorldChanged(level, null);
		if (client.isSameThread())
			geiler.addons.client.dungeon.DungeonDoorBlockOverlayController.restoreAndClear(level);
	}

	/**
	 * Quitting on a server pops its resource pack, which starts a reload. Its font threads then run
	 * into FreeType being destroyed and the JVM dies in freetype.dll. Nothing needs that reload.
	 */
	@Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true)
	private void geileraddons$skipReloadDuringShutdown(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
		if (((Minecraft) (Object) this).isRunning()) return;
		LoggerFactory.getLogger("GeilerAddons").info("Skipped resource reload during shutdown");
		cir.setReturnValue(CompletableFuture.completedFuture(null));
	}

	/** Between two experiments no screen is open, and an unfocused window would get the pause menu there. */
	@Inject(method = "pauseIfInactive", at = @At("HEAD"), cancellable = true)
	private void geileraddons$holdFocusPauseDuringExperimentRun(CallbackInfo ci) {
		if (geiler.addons.client.module.impl.AutoExperimentsModule.INSTANCE.holdsFocusPause()) ci.cancel();
	}

	@Inject(method = "startAttack", at = @At("HEAD"))
	private void geileraddons$onStartAttack(CallbackInfoReturnable<Boolean> cir) {
		TikiHelperModule.INSTANCE.onClick(false);
		geiler.addons.client.macros.tiki.TikiRouteRecorder.onClick(false);
		SafariFloorDropsModule.INSTANCE.onClick();
		geiler.addons.client.module.impl.PestFinderModule.INSTANCE.onAttack();
	}

	@Inject(method = "startUseItem", at = @At("HEAD"))
	private void geileraddons$onStartUseItem(CallbackInfo ci) {
		TikiHelperModule.INSTANCE.onClick(true);
		geiler.addons.client.macros.tiki.TikiRouteRecorder.onClick(true);
		SafariFloorDropsModule.INSTANCE.onClick();
	}
}
