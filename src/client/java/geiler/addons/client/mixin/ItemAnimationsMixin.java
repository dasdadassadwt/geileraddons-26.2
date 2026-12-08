package geiler.addons.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import geiler.addons.client.module.impl.ItemAnimationsModule;
import geiler.addons.client.presentation.ItemArmAnchor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionfc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Applies the local Item Animations settings only to the first-person item renderer. */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemAnimationsMixin {
	@Inject(method = "submitArmWithItem", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", shift = At.Shift.AFTER))
	private void geileraddons$applyItemTransform(AbstractClientPlayer player, float partialTick, float pitch,
		InteractionHand hand, float swingProgress, ItemStack stack, float equipProgress, PoseStack pose,
		SubmitNodeCollector collector, int packedLight, CallbackInfo ci) {
		ItemAnimationsModule.INSTANCE.applyTransform(pose, stack);
		ItemAnimationsModule.INSTANCE.applyPullOut(pose, hand == InteractionHand.MAIN_HAND);
		boolean heldItem = !stack.isEmpty() && !stack.has(DataComponents.MAP_ID) && !player.isScoping() && !player.isInvisible();
		geileraddons$armWanted = ItemAnimationsModule.INSTANCE.showsArm(hand == InteractionHand.MAIN_HAND, heldItem);
	}

	/** The pose both hands start from, before sway: Show Arm With Item measures the item inside it. */
	@Unique
	private final Matrix4f geileraddons$handRoot = new Matrix4f();

	@Inject(method = "submitHandsWithItems", at = @At("HEAD"))
	private void geileraddons$rememberHandRoot(float partialTick, PoseStack pose, SubmitNodeCollector collector,
		LocalPlayer player, int packedLight, CallbackInfo ci) {
		geileraddons$handRoot.set(pose.last().pose());
	}

	/** Set for the main hand by the hook above, taken by the item submission that follows it. */
	@Unique
	private boolean geileraddons$armWanted;

	@Shadow
	private void renderPlayerArm(PoseStack pose, SubmitNodeCollector collector, int packedLight, float equipProgress,
		float swingProgress, HumanoidArm arm) {
		throw new AssertionError();
	}

	@WrapMethod(method = "renderItem")
	private void geileraddons$withItemScaleScope(net.minecraft.world.entity.LivingEntity entity, ItemStack stack,
		net.minecraft.world.item.ItemDisplayContext displayContext, PoseStack pose,
		SubmitNodeCollector collector, int packedLight, Operation<Void> original) {
		boolean right = displayContext == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
		boolean arm = geileraddons$armWanted && (right || displayContext == ItemDisplayContext.FIRST_PERSON_LEFT_HAND);
		geileraddons$armWanted = false;
		// The hand pose before the item model: it already holds every swing, use and pull-out motion.
		Matrix4f handPose = arm ? new Matrix4f(pose.last().pose()) : null;
		if (arm) ItemAnimationsModule.INSTANCE.beginArmCapture();
		Matrix4f itemPose = null;
		ItemAnimationsModule.INSTANCE.beginItemScale(stack, displayContext);
		try {
			original.call(entity, stack, displayContext, pose, collector, packedLight);
		} finally {
			ItemAnimationsModule.INSTANCE.endItemScale();
			if (arm) itemPose = ItemAnimationsModule.INSTANCE.endArmCapture();
		}
		if (!arm) return;
		float scale = ItemAnimationsModule.INSTANCE.armScale(stack);
		boolean block = stack.getItem() instanceof BlockItem;
		ItemArmAnchor.Placement placement = itemPose == null ? null : ItemArmAnchor.place(geileraddons$handRoot, handPose, itemPose, right ? 1.0F : -1.0F, scale, block);
		ItemAnimationsModule.INSTANCE.countArm(placement != null, stack,
			itemPose == null ? null : ItemArmAnchor.grip(new Matrix4f(geileraddons$handRoot).invert().mul(itemPose), block, right ? 1.0F : -1.0F));
		if (placement == null) return;
		pose.pushPose();
		pose.translate(placement.offset.x(), placement.offset.y(), placement.offset.z());
		pose.scale(placement.scale, placement.scale, placement.scale);
		renderPlayerArm(pose, collector, packedLight, 0.0F, 0.0F, right ? HumanoidArm.RIGHT : HumanoidArm.LEFT);
		pose.popPose();
	}

	/** Change Empty Hand: vanilla's only arm call here is the empty hand; it takes the Scale setting around its fist. */
	@WrapOperation(method = "submitArmWithItem", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderPlayerArm(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IFFLnet/minecraft/world/entity/HumanoidArm;)V"))
	private void geileraddons$scaleEmptyHand(ItemInHandRenderer renderer, PoseStack pose, SubmitNodeCollector collector,
		int packedLight, float equipProgress, float swingProgress, HumanoidArm arm, Operation<Void> original) {
		float scale = ItemAnimationsModule.INSTANCE.emptyHandScale();
		if (scale == 1.0F) {
			original.call(renderer, pose, collector, packedLight, equipProgress, swingProgress, arm);
			return;
		}
		org.joml.Vector3f fist = ItemArmAnchor.fist(arm == HumanoidArm.RIGHT ? 1.0F : -1.0F);
		pose.pushPose();
		pose.translate(fist.x(), fist.y(), fist.z());
		pose.scale(scale, scale, scale);
		pose.translate(-fist.x(), -fist.y(), -fist.z());
		try {
			original.call(renderer, pose, collector, packedLight, equipProgress, swingProgress, arm);
		} finally {
			pose.popPose();
		}
	}

	@Inject(method = "renderMap", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitCustomGeometry(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/client/renderer/SubmitNodeCollector$CustomGeometryRenderer;)V",
		ordinal = 0, shift = At.Shift.BEFORE))
	private void geileraddons$applyMapScaleAtCenter(PoseStack pose, SubmitNodeCollector collector, int packedLight,
		ItemStack stack, CallbackInfo ci) {
		ItemAnimationsModule.INSTANCE.applyMapScaleAtCenter(pose, stack);
	}

	@Redirect(method = "submitHandsWithItems", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;getAttackAnim(F)F"))
	private float geileraddons$useConfiguredSwing(LocalPlayer player, float partialTick) {
		float vanilla = player.getAttackAnim(partialTick);
		return ItemAnimationsModule.INSTANCE.swingProgress(partialTick, vanilla);
	}

	/** Vanilla applies exactly two hand-sway rotations in this method; both are dropped together. */
	@WrapOperation(method = "submitHandsWithItems", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPose(Lorg/joml/Quaternionfc;)V"))
	private void geileraddons$removeHandSway(PoseStack pose, Quaternionfc rotation, Operation<Void> original) {
		if (!ItemAnimationsModule.INSTANCE.noHandSway()) original.call(pose, rotation);
	}

	@Inject(method = "shouldInstantlyReplaceVisibleItem", at = @At("HEAD"), cancellable = true)
	private void geileraddons$skipReequipReset(ItemStack previous, ItemStack next,
		CallbackInfoReturnable<Boolean> cir) {
		if (ItemAnimationsModule.INSTANCE.noReequipReset() || ItemAnimationsModule.INSTANCE.customPullOut()) cir.setReturnValue(true);
	}
}
