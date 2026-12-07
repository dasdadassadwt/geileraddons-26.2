package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.GhostVisionModule;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ghost Vision "Show Creeper": the Dwarven Mines ghosts are drawn as normal, visible creepers. */
@Mixin(Entity.class)
public abstract class CreeperGhostInvisibilityMixin {
	@Inject(method = "isInvisible", at = @At("RETURN"), cancellable = true)
	private void geileraddons$ghostVisible(CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ() && (Object) this instanceof Creeper creeper
				&& GhostVisionModule.INSTANCE.suppressInvisibility(creeper)) {
			cir.setReturnValue(false);
		}
	}
}
