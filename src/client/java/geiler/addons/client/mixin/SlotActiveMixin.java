package geiler.addons.client.mixin;

import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Theme "Hide Offhand Slot" / "Hide Crafting Grid": an inactive slot is not drawn, hovered or clicked by vanilla. */
@Mixin(Slot.class)
public abstract class SlotActiveMixin {
	@Inject(method = "isActive", at = @At("HEAD"), cancellable = true)
	private void geileraddons$hideThemedSlot(CallbackInfoReturnable<Boolean> cir) {
		if (geiler.addons.client.gui.InventoryTheme.hidesSlot((Slot) (Object) this)) cir.setReturnValue(false);
	}
}
