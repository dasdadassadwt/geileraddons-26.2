package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import geiler.addons.client.module.impl.BlazeSlayerModule;
import geiler.addons.client.module.impl.NoRenderModule;
import geiler.addons.client.module.impl.NoRenderModule.Flag;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** No Render: the fire drawn on burning entities; Blaze Slayer Hide Fight Visuals: on your boss and its demons. */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererNoRenderMixin {
	@ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Entity;displayFireAnimation()Z"))
	private boolean geileraddons$noEntityFire(boolean original, Entity entity, EntityRenderState state, float partialTick) {
		if (!original) return false;
		return !NoRenderModule.INSTANCE.active(Flag.ENTITY_FIRE) && !BlazeSlayerModule.INSTANCE.hidesFire(entity.getId());
	}
}
