package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.DungeonAssistModule;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes the server ping packet stream separately from local END_CLIENT_TICK events. */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonPacketListenerMixin {
	/** Minecraft.getCurrentServer() is null while configuring (no player yet), which is when Hypixel pushes its pack. */
	@org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
	protected net.minecraft.client.multiplayer.ServerData serverData;

	/**
	 * Terminal Simulator firewall: while a simulator screen is open, container packets are dropped before they are
	 * sent, so the server can never see a simulator click or close.
	 */
	@Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
	private void geileraddons$termSimFirewall(net.minecraft.network.protocol.Packet<?> packet, CallbackInfo ci) {
		if (geiler.addons.client.termsim.TermSimGuard.shouldDrop(packet)
			|| geiler.addons.client.sim.DeviceSimGuard.shouldDrop(packet)) ci.cancel();
	}

	/**
	 * Legacy Textures: a Hypixel resource pack push is answered as if it had been accepted, downloaded and loaded, so the
	 * server carries on, but the pack is never fetched or applied.
	 */
	@Inject(method = "handleResourcePackPush", at = @At(value = "INVOKE", target =
		"Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
		shift = At.Shift.AFTER), cancellable = true)
	private void geileraddons$declineServerPack(net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket packet,
		CallbackInfo ci) {
		net.minecraft.client.multiplayer.ServerData server = this.serverData;
		String address = server == null ? null : server.ip;
		geiler.addons.client.module.impl.LegacyTexturesModule legacy = geiler.addons.client.module.impl.LegacyTexturesModule.INSTANCE;
		boolean block = legacy.shouldBlockPack(address);
		// No Loading Screen: same early answer, but vanilla still downloads and applies the pack.
		boolean packsAllowed = server != null && server.getResourcePackStatus() == net.minecraft.client.multiplayer.ServerData.ServerPackStatus.ENABLED;
		// Fast Skyblock: a pack already on disk (or fetched in the background) is answered here, the game never loads a second copy.
		boolean cached = !block && geiler.addons.client.module.impl.FastSkyblockModule.INSTANCE.swallowPackPush(packet.id(), packet.url(), packet.hash(), address, packsAllowed);
		boolean early = !cached && geiler.addons.client.module.impl.NoLoadingScreenModule.INSTANCE.answerPackEarly(packet.id(),
			block ? null : address, packsAllowed);
		if (!block && !early && !cached) return;
		ClientCommonPacketListenerImpl self = (ClientCommonPacketListenerImpl) (Object) this;
		for (net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action action : new net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action[] {
			net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action.ACCEPTED,
			net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action.DOWNLOADED,
			net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED }) {
			self.send(new net.minecraft.network.protocol.common.ServerboundResourcePackPacket(packet.id(), action));
		}
		if (!block && !cached) return;
		if (cached) {
			ci.cancel();
			return;
		}
		legacy.notePackBlocked(packet.id(), address);
		ci.cancel();
	}

	@Inject(method = "handlePing", at = @At("TAIL"))
	private void geileraddons$countServerPingPacket(ClientboundPingPacket packet, CallbackInfo ci) {
		geiler.addons.client.dungeon.helpers.ServerTickClock.onPing(packet.getId());
		DungeonAssistModule.INSTANCE.onServerPingPacket(packet.getId());
	}
}
