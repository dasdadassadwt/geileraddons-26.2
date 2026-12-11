package geiler.addons.client.mixin;

import geiler.addons.client.lod.FarTerrainRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Island LODs: vanilla fades a new section in from fog colour (white by day), drawn in front of the far terrain, so a
 * chunk the far terrain already shows flashed white while it loaded. Such sections show at full colour at once.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class RenderSectionLodFadeMixin {
	@Shadow @Final private BlockPos.MutableBlockPos renderOrigin;

	@Inject(method = "getVisibility", at = @At("HEAD"), cancellable = true, require = 1)
	private void geileraddons$skipFadeOverFarTerrain(long now, CallbackInfoReturnable<Float> cir) {
		if (FarTerrainRenderer.coversSection(renderOrigin.getX(), renderOrigin.getZ())) cir.setReturnValue(1f);
	}
}
