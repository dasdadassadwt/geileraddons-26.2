package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.WolfSlayerModule;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Wolf Slayer, Hide Other Chiefs: the wrong Alpha Chiefs are not drawn. Only the drawing stops; their hitboxes stay. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherWolfMixin {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private void geileraddons$hideWrongChiefs(Entity entity, Frustum frustum, double x, double y, double z,
		CallbackInfoReturnable<Boolean> cir) {
		if (WolfSlayerModule.INSTANCE.hides(entity.getId())) cir.setReturnValue(false);
	}
}
