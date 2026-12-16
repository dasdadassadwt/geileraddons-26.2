package geiler.addons.client.mixin;

import geiler.addons.client.render.EntityGlow;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entity glow: an outline colour a module submitted to [EntityGlow] goes into the render state after vanilla set its own. */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererGlowMixin {
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void geileraddons$glow(Entity entity, EntityRenderState state, float partialTick, CallbackInfo ci) {
		int color = EntityGlow.colorOf(entity.getId());
		if (color != 0) state.outlineColor = color;
	}
}
