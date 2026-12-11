package geiler.addons.client.mixin;

import geiler.addons.client.gui.ScaledItems;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import org.joml.Matrix3x2f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sends enlarged items down vanilla's own-texture path so they are not stretched out of the item atlas. */
@Mixin(GuiItemRenderState.class)
public class GuiItemRenderStateMixin {
	@Shadow @Final private Matrix3x2f pose;
	@Shadow @Final private int x;
	@Shadow @Final private int y;

	@Inject(method = "oversizedItemBounds", at = @At("RETURN"), cancellable = true)
	private void geileraddons$ownTextureForEnlarged(CallbackInfoReturnable<ScreenRectangle> info) {
		if (info.getReturnValue() == null && ScaledItems.textureScale(1, pose.m00, pose.m01, pose.m10, pose.m11) > 0) {
			info.setReturnValue(new ScreenRectangle(x, y, 16, 16));
		}
	}
}
