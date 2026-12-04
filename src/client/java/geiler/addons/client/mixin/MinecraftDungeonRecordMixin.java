package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.DungeonAutoRecordModule;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Dungeon Auto Record: notes each attack and use press; read only. */
@Mixin(Minecraft.class)
public abstract class MinecraftDungeonRecordMixin {
	@Inject(method = "startUseItem", at = @At("HEAD"))
	private void geileraddons$recordUse(CallbackInfo ci) {
		DungeonAutoRecordModule.INSTANCE.onClick(false);
	}

	@Inject(method = "startAttack", at = @At("HEAD"))
	private void geileraddons$recordAttack(CallbackInfoReturnable<Boolean> result) {
		DungeonAutoRecordModule.INSTANCE.onClick(true);
	}
}
