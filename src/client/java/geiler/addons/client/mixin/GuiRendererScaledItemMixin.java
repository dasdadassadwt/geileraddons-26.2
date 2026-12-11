package geiler.addons.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import geiler.addons.client.gui.ScaledItems;
import java.util.List;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import org.joml.Matrix3x2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Vanilla sizes an own-texture item by the GUI scale alone and lets the pose stretch the result. Enlarged items get the
 * pose scale in their texture size too, and their own renderer per size so two sizes never share one texture.
 * The lambda is the own-texture branch of {@code prepareItemElements}.
 */
@Mixin(GuiRenderer.class)
public class GuiRendererScaledItemMixin {
	@ModifyVariable(method = "lambda$prepareItemElements$1", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private int geileraddons$textureAtDrawnSize(int guiScale, @Local(argsOnly = true) GuiItemRenderState item) {
		Matrix3x2f pose = item.pose();
		int scaled = ScaledItems.textureScale(guiScale, pose.m00, pose.m01, pose.m10, pose.m11);
		return scaled > 0 ? scaled : guiScale;
	}

	@ModifyExpressionValue(method = "lambda$prepareItemElements$1", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/item/TrackingItemStackRenderState;getModelIdentity()Ljava/lang/Object;"))
	private Object geileraddons$rendererPerSize(Object identity, @Local(argsOnly = true) GuiItemRenderState item) {
		Matrix3x2f pose = item.pose();
		int scaled = ScaledItems.textureScale(100, pose.m00, pose.m01, pose.m10, pose.m11);
		return scaled > 0 ? List.of(identity, scaled) : identity;
	}
}
