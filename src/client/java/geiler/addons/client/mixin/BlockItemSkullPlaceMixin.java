package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.DontPlaceSkullsModule;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Don't Place Skulls: every vanilla check has passed, so SUCCESS leaves the swing and packets as they were. */
@Mixin(BlockItem.class)
public abstract class BlockItemSkullPlaceMixin {
	@Inject(method = "place(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/InteractionResult;",
		at = @At(value = "INVOKE", target =
			"Lnet/minecraft/world/item/BlockItem;placeBlock(Lnet/minecraft/world/item/context/BlockPlaceContext;Lnet/minecraft/world/level/block/state/BlockState;)Z"),
		cancellable = true)
	private void geileraddons$skipSkull(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
		if (context.getLevel().isClientSide() && DontPlaceSkullsModule.INSTANCE.shouldSkipPlacement(context.getItemInHand())) {
			cir.setReturnValue(InteractionResult.SUCCESS);
		}
	}
}
