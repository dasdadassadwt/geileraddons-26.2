package geiler.addons.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import geiler.addons.client.inventory.PlayerInventoryControls;
import geiler.addons.client.macro.MacroRunner;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(KeyMapping.class)
public abstract class KeyMappingInputBlockMixin {
	@Shadow @Final private String name;
	@Shadow protected InputConstants.Key key;
	@Shadow private int clickCount;

	/** True when slot-lock rules block this binding (offhand swap or drop); the one check all three hooks share. */
	@Unique
	private boolean geileraddons$lockedBySlotRules() {
		Minecraft client = Minecraft.getInstance();
		return ("key.swapOffhand".equals(name) && PlayerInventoryControls.INSTANCE.blocksOffhandSwap(client))
			|| ("key.drop".equals(name) && PlayerInventoryControls.INSTANCE.blocksWorldDrop(client));
	}

	@Inject(method = "setDown", at = @At("HEAD"), cancellable = true)
	private void geileraddons$blockPhysicalGameplayPress(boolean down, CallbackInfo ci) {
		if (down && geileraddons$lockedBySlotRules()) {
			ci.cancel();
			return;
		}
		if (!down || !MacroRunner.isPlayerInputBlocked() || MacroRunner.isApplyingSyntheticInput()) return;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.gui.screen() == null && isGameplayControl(name)) ci.cancel();
	}

	@Inject(method = "isDown", at = @At("HEAD"), cancellable = true)
	private void geileraddons$maskGameplayInputWhileBlocked(CallbackInfoReturnable<Boolean> cir) {
		if (geileraddons$lockedBySlotRules()) {
			clickCount = 0;
			cir.setReturnValue(false);
			return;
		}
		if (!MacroRunner.isPlayerInputBlocked() || MacroRunner.isApplyingSyntheticInput()) return;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.gui.screen() != null || !isGameplayControl(name)) return;
		if (key != null && MacroRunner.isSyntheticKeyDown(key.getValue())) return;
		cir.setReturnValue(false);
	}

	@Inject(method = "consumeClick", at = @At("HEAD"), cancellable = true)
	private void geileraddons$discardLockedDropPress(CallbackInfoReturnable<Boolean> cir) {
		if (!geileraddons$lockedBySlotRules()) return;
		clickCount = 0;
		cir.setReturnValue(false);
	}

	// KeyMapping.click(key) counts clicks inside this lambda; dropping physical attack/use/hotbar clicks here keeps
	// consumeClick from firing them while a macro blocks input, and macro clicks (applying synthetic input) still count.
	@Inject(method = "lambda$click$0", at = @At("HEAD"), cancellable = true)
	private static void geileraddons$dropPhysicalClickWhileBlocked(KeyMapping mapping, CallbackInfo ci) {
		if (!MacroRunner.isPlayerInputBlocked() || MacroRunner.isApplyingSyntheticInput()) return;
		if (Minecraft.getInstance().gui.screen() == null && isGameplayControl(mapping.getName())) ci.cancel();
	}

	private static boolean isGameplayControl(String name) {
		if (name == null) return false;
		return name.equals("key.forward") || name.equals("key.back")
			|| name.equals("key.left") || name.equals("key.right")
			|| name.equals("key.jump") || name.equals("key.sneak") || name.equals("key.sprint")
			|| name.equals("key.attack") || name.equals("key.use") || name.equals("key.pickItem")
			|| isHotbarKey(name);
	}

	private static boolean isHotbarKey(String name) {
		return name.length() == 12 && name.startsWith("key.hotbar.")
			&& name.charAt(11) >= '1' && name.charAt(11) <= '9';
	}
}
