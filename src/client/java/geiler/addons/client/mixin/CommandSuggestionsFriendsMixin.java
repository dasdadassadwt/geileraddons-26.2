package geiler.addons.client.mixin;

import com.mojang.brigadier.suggestion.Suggestions;
import geiler.addons.client.friends.CallAutofill;
import geiler.addons.client.friends.FriendsAutofill;
import geiler.addons.client.friends.MarketAutofill;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;

/** Friends, Call, and BZ & AH Autofill: merges remembered friend names, Abiphone contacts, and market items into the chat box's command suggestions. */
@Mixin(CommandSuggestions.class)
abstract class CommandSuggestionsFriendsMixin {
	@Shadow @Final private EditBox input;
	@Shadow private CompletableFuture<Suggestions> pendingSuggestions;
	/** The future this mixin built last, so a kept suggestion list is not merged twice. */
	@Unique private CompletableFuture<Suggestions> geileraddons$merged;

	@Inject(method = "updateCommandInfo", at = @At("TAIL"))
	private void geileraddons$mergeFriends(CallbackInfo ci) {
		CompletableFuture<Suggestions> pending = pendingSuggestions;
		if (pending == null || pending == geileraddons$merged || !(FriendsAutofill.isEnabled() || CallAutofill.isEnabled() || MarketAutofill.isEnabled())) return;
		String text = input.getValue();
		int cursor = Math.min(input.getCursorPosition(), text.length());
		String beforeCursor = text.substring(0, cursor);
		CompletableFuture<Suggestions> merged = pending.thenApply(server ->
			MarketAutofill.merge(beforeCursor, CallAutofill.merge(beforeCursor, FriendsAutofill.merge(beforeCursor, server))));
		geileraddons$merged = merged;
		pendingSuggestions = merged;
	}
}
