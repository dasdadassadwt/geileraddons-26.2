package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import geiler.addons.client.worldpaint.WorldPaintStore;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * World Paint: the chunk mesh, and only the chunk mesh, sees the painted block. The world itself is not touched.
 * Runs on mesh worker threads for every block read, so it allocates nothing (no CallbackInfo).
 */
@Mixin(RenderSectionRegion.class)
public abstract class RenderSectionRegionPaintMixin {
	@ModifyReturnValue(method = "getBlockState", at = @At("RETURN"))
	private BlockState geileraddons$worldPaint(BlockState real, BlockPos pos) {
		return WorldPaintStore.apply(pos, real);
	}
}
