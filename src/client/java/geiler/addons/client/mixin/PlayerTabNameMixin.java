package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.PlayerPresentationModule;
import geiler.addons.client.presentation.ModUserBadge;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;

@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabNameMixin {
	/** Compact Tab List: draws its own tab list on SkyBlock instead of vanilla's. */
	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;ILnet/minecraft/world/scores/Scoreboard;Lnet/minecraft/world/scores/Objective;)V",
		at = @At("HEAD"), cancellable = true)
	private void geileraddons$compactTabList(GuiGraphicsExtractor graphics, int width, Scoreboard scoreboard, Objective objective, CallbackInfo ci) {
		if (geiler.addons.client.module.impl.CompactTabListModule.INSTANCE.replaceVanilla(graphics)) ci.cancel();
	}

	@Redirect(
		method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;ILnet/minecraft/world/scores/Scoreboard;Lnet/minecraft/world/scores/Objective;)V",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/components/PlayerTabOverlay;getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;"))
	private Component geileraddons$replaceTabPlayerName(PlayerTabOverlay overlay, PlayerInfo info) {
		Component renderedName = overlay.getNameForDisplay(info);
		if (info == null || renderedName == null) return renderedName;
		Component badged = ModUserBadge.decorateTabPlayer(
			info.getProfile().id(), info.getProfile().name(), renderedName);
		return PlayerPresentationModule.INSTANCE.replaceRenderedName(info.getProfile().name(), badged);
	}
}
