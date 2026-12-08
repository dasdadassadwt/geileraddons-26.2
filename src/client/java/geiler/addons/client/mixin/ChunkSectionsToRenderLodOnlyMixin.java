package geiler.addons.client.mixin;

import geiler.addons.client.lod.FarTerrainRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Island LODs "Only Render LODs": skips vanilla terrain so the far terrain is drawn on every chunk instead. */
@Mixin(ChunkSectionsToRender.class)
public abstract class ChunkSectionsToRenderLodOnlyMixin {
	@Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true, require = 1)
	private void geileraddons$skipVanillaTerrain(ChunkSectionLayerGroup group,
		com.mojang.blaze3d.textures.GpuSampler sampler, CallbackInfo ci) {
		if (FarTerrainRenderer.hidesVanillaTerrain()) ci.cancel();
	}
}
