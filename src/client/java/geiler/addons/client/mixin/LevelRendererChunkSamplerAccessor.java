package geiler.addons.client.mixin;

import com.mojang.blaze3d.textures.GpuSampler;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Island LODs samples the block atlas with vanilla's own terrain sampler (mipmaps, anisotropic filtering). */
@Mixin(LevelRenderer.class)
public interface LevelRendererChunkSamplerAccessor {
	@Accessor("chunkLayerSampler")
	GpuSampler geileraddons$chunkLayerSampler();
}
