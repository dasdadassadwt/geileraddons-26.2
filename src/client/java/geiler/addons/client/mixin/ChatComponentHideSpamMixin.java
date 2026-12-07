package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.HideSpamModule;
import geiler.addons.client.tree.ChatText;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hide Spam: drops a spam line at the point it would be added to the chat display. The message events already ran,
 * so every feature that reads the line (Sacks, GEXP, other mods) still gets it. Priority 800 runs before Chat Stacking
 * and Chat Channels, so a hidden line is neither stacked nor copied into a channel tab.
 */
@Mixin(value = ChatComponent.class, priority = 800)
public abstract class ChatComponentHideSpamMixin {
	@Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
		at = @At("HEAD"), cancellable = true)
	private void geileraddons$hideSpamLine(Component component, MessageSignature signature, GuiMessageSource source,
		GuiMessageTag tag, CallbackInfo ci) {
		if (component != null && HideSpamModule.INSTANCE.shouldHide(ChatText.plain(component.getString()).trim())) ci.cancel();
	}
}
