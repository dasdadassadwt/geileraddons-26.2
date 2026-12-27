package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import geiler.addons.client.module.impl.TikiHelperModule;
import geiler.addons.client.tiki.TikiClickGuard;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Tiki Helper's Wrong Clicks. Wraps the calls instead of cancelling inside them, so a dropped click reaches no other
 * hook and no packet code, and a replaced one is the game's own click with the other button.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftTikiClickMixin {
	@Shadow
	private boolean startAttack() {
		throw new AssertionError();
	}

	@Shadow
	private void startUseItem() {
		throw new AssertionError();
	}

	@WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/Minecraft;startAttack()Z"))
	private boolean geileraddons$guardAttack(Minecraft client, Operation<Boolean> original) {
		TikiHelperModule tiki = TikiHelperModule.INSTANCE;
		TikiClickGuard.Action action = tiki.guardClick(false, true);
		if (action == null) return original.call(client);
		if (action == TikiClickGuard.Action.PASS) {
			boolean broke = original.call(client);
			tiki.onGuardedLeftSent(false);
			return broke;
		}
		if (action == TikiClickGuard.Action.REPLACE) {
			tiki.beforeReplacedRight();
			startUseItem();
			tiki.onGuardedRightSent();
		}
		return false;
	}

	@WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE", ordinal = 0,
		target = "Lnet/minecraft/client/Minecraft;startUseItem()V"))
	private void geileraddons$guardUse(Minecraft client, Operation<Void> original) {
		geileraddons$use(client, original, true);
	}

	/** The repeat of a held use button. */
	@WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE", ordinal = 1,
		target = "Lnet/minecraft/client/Minecraft;startUseItem()V"))
	private void geileraddons$guardHeldUse(Minecraft client, Operation<Void> original) {
		geileraddons$use(client, original, false);
	}

	private void geileraddons$use(Minecraft client, Operation<Void> original, boolean newPress) {
		TikiHelperModule tiki = TikiHelperModule.INSTANCE;
		TikiClickGuard.Action action = tiki.guardClick(true, newPress);
		if (action == null) {
			original.call(client);
		} else if (action == TikiClickGuard.Action.PASS) {
			original.call(client);
			tiki.onGuardedRightSent();
		} else if (action == TikiClickGuard.Action.REPLACE) {
			startAttack();
			tiki.onGuardedLeftSent(true);
		}
	}

	/** With the button down this starts a hit on its own, in the same tick as a dropped press. */
	@WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/Minecraft;continueAttack(Z)V"))
	private void geileraddons$guardHeldAttack(Minecraft client, boolean down, Operation<Void> original) {
		original.call(client, TikiHelperModule.INSTANCE.guardHeldLeft(down));
	}
}
