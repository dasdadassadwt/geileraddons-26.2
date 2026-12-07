package geiler.addons.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import geiler.addons.client.module.impl.ItemAnimationsModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applies held-item size after vanilla's display transform and before special-model local transforms. */
@Mixin(targets = "net.minecraft.client.renderer.item.ItemStackRenderState$LayerRenderState")
public abstract class ItemAnimationScaleMixin {
	@Inject(method = "applyTransform", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/resources/model/cuboid/ItemTransform;apply(ZLcom/mojang/blaze3d/vertex/PoseStack$Pose;)V",
		shift = At.Shift.AFTER))
	private void geileraddons$scaleAfterDisplayTransform(PoseStack.Pose pose, CallbackInfo ci) {
		ItemAnimationsModule.INSTANCE.applyDeferredItemScale(pose);
		ItemAnimationsModule.INSTANCE.captureArmItemPose(pose);
	}
}
