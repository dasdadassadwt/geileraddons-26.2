package geiler.addons.client.module.impl;

import com.mojang.blaze3d.vertex.PoseStack;
import geiler.addons.client.module.NumberSetting;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Focused offline checks for first-person item scale and swing semantics. */
public final class ItemAnimationScaleChecks {
	private ItemAnimationScaleChecks() { }

	public static void main(String[] args) throws IOException {
		run();
		System.out.println("Item animation checks passed.");
	}

	public static void run() throws IOException {
		String source = Files.readString(Path.of(
			"src", "client", "kotlin", "geiler", "addons", "client", "module", "impl", "ItemAnimationsModule.kt"));
		check(source.contains("private const val ITEM_MODEL_CENTER = 0.5f"),
			"item scaling must use the model's centered origin");
		check(source.contains("NumberSetting(\"scale\", \"Scale\", -4.0f, 4.0f, -1.53f)"),
			"item scale's saved default must remain unchanged");
		check(source.contains("pose.mulPose(Axis.XP.rotationDegrees(pitchOffset.value()))")
				&& source.contains("pose.mulPose(Axis.YP.rotationDegrees(yawOffset.value()))")
				&& source.contains("pose.mulPose(Axis.ZP.rotationDegrees(rollOffset.value()))")
				&& source.contains("pose.translate(xOffset.value(), yOffset.value(), zOffset.value())"),
			"XYZ position and pitch/yaw/roll must remain independent transform settings");
		checkRuntimeTransformAndScale();
		checkSwingProgressParity(source);

		check(source.contains("fun applyDeferredItemScale(pose: PoseStack.Pose?)"), "deferred item scale hook must exist");
		String method = methodBody(source, "fun applyModelScale(pose: PoseStack.Pose, multiplier: Float, skull: Boolean)");
		int centerBefore = method.indexOf("pose.translate(ITEM_MODEL_CENTER, ITEM_MODEL_CENTER, ITEM_MODEL_CENTER)");
		int scale = method.indexOf("pose.scale(multiplier, multiplier, multiplier)", centerBefore);
		int centerAfter = method.indexOf("pose.translate(-ITEM_MODEL_CENTER, -ITEM_MODEL_CENTER, -ITEM_MODEL_CENTER)", scale);
		check(centerBefore >= 0 && scale > centerBefore && centerAfter > scale,
			"uniform scale must be applied around the model center");
		check(!method.contains("xOffset") && !method.contains("yOffset") && !method.contains("zOffset")
				&& !method.contains("yawOffset") && !method.contains("pitchOffset") && !method.contains("rollOffset"),
			"the scale hook must not modify position or rotation settings");

		String mixinSource = Files.readString(Path.of(
			"src", "client", "java", "geiler", "addons", "client", "mixin", "ItemAnimationScaleMixin.java"));
		check(mixinSource.contains("method = \"applyTransform\"")
				&& mixinSource.contains("Lnet/minecraft/client/resources/model/cuboid/ItemTransform;apply(ZLcom/mojang/blaze3d/vertex/PoseStack$Pose;)V")
				&& mixinSource.contains("shift = At.Shift.AFTER"),
			"scale mixin must inject inside applyTransform right after ItemTransform.apply and before localTransform");

		for (double multiplier : new double[] { 0.25, 0.5, 1.0, 2.0 }) {
			double center = scaleCoordinateAroundCenter(0.5, multiplier);
			check(close(center, 0.5), "centered scaling must keep the model center fixed");
			double scaledUnitWidth = scaleCoordinateAroundCenter(1.0, multiplier)
				- scaleCoordinateAroundCenter(0.0, multiplier);
			check(close(scaledUnitWidth, multiplier), "scale must change rendered dimensions uniformly");
		}
	}

	private static void checkRuntimeTransformAndScale() {
		ItemAnimationsModule module = ItemAnimationsModule.INSTANCE;
		NumberSetting xOffset = numberSetting(module, "xOffset");
		NumberSetting yOffset = numberSetting(module, "yOffset");
		NumberSetting zOffset = numberSetting(module, "zOffset");
		NumberSetting yawOffset = numberSetting(module, "yawOffset");
		NumberSetting pitchOffset = numberSetting(module, "pitchOffset");
		NumberSetting rollOffset = numberSetting(module, "rollOffset");
		NumberSetting scale = numberSetting(module, "scale");
		NumberSetting[] settings = { xOffset, yOffset, zOffset, yawOffset, pitchOffset, rollOffset, scale };
		float[] originalValues = new float[settings.length];
		for (int index = 0; index < settings.length; index++) originalValues[index] = settings[index].value();
		boolean originalEnabled = module.isEnabled();
		try {
			module.setEnabled(true);
			xOffset.setValue(0.25f);
			yOffset.setValue(-0.5f);
			zOffset.setValue(0.75f);
			yawOffset.setValue(0.0f);
			pitchOffset.setValue(0.0f);
			rollOffset.setValue(0.0f);
			scale.setValue(1.0f);

			PoseStack transformed = new PoseStack();
			module.applyTransform(transformed, ItemStack.EMPTY);
			check(close(transformed.last().pose().m30(), 0.25)
					&& close(transformed.last().pose().m31(), -0.5)
					&& close(transformed.last().pose().m32(), 0.75),
				"enabled empty-hand transforms apply the configured XYZ offsets");

			PoseStack firstPersonItem = new PoseStack();
			module.beginItemScale(ItemStack.EMPTY, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND);
			try {
				module.applyDeferredItemScale(firstPersonItem.last());
			} finally {
				module.endItemScale();
			}
			check(close(firstPersonItem.last().pose().m00(), 2.0)
					&& close(firstPersonItem.last().pose().m11(), 2.0)
					&& close(firstPersonItem.last().pose().m22(), 2.0)
					&& close(firstPersonItem.last().pose().m30(), -0.5)
					&& close(firstPersonItem.last().pose().m31(), -0.5)
					&& close(firstPersonItem.last().pose().m32(), -0.5),
				"first-person scale changes all three axes around the item model center");

			checkPlayerHeadLocalTransformScaling(module, scale);
			checkSkullLift();
			checkEmptyHandScale(module, scale);

			PoseStack thirdPersonItem = new PoseStack();
			module.beginItemScale(ItemStack.EMPTY, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND);
			try {
				module.applyDeferredItemScale(thirdPersonItem.last());
			} finally {
				module.endItemScale();
			}
			check(close(thirdPersonItem.last().pose().m00(), 1.0)
					&& close(thirdPersonItem.last().pose().m30(), 0.0),
				"the held-item scale scope excludes third-person render contexts");

			module.setEnabled(false);
			PoseStack disabled = new PoseStack();
			module.applyTransform(disabled, ItemStack.EMPTY);
			check(close(disabled.last().pose().m00(), 1.0)
					&& close(disabled.last().pose().m30(), 0.0)
					&& close(disabled.last().pose().m31(), 0.0)
					&& close(disabled.last().pose().m32(), 0.0),
				"disabled Item Animations leaves the vanilla pose unchanged");

			module.setEnabled(true);
			module.applyTransform(null, null);
			module.beginItemScale(null, null);
			module.applyDeferredItemScale(null);
			module.endItemScale();
		} finally {
			for (int index = 0; index < settings.length; index++) settings[index].setValue(originalValues[index]);
			module.setEnabled(originalEnabled);
		}
	}

	private static void checkPlayerHeadLocalTransformScaling(ItemAnimationsModule module, NumberSetting scale) {
		scale.setValue(-1.53f);
		float multiplier = (float) Math.pow(2.0, -1.53);
		PoseStack headPose = new PoseStack();
		// Vanilla right-hand origin + ItemTransform.NO_TRANSFORM (-0.5, -0.5, -0.5).
		headPose.translate(0.56f, -0.52f, -0.72f);
		headPose.translate(-0.5f, -0.5f, -0.5f);
		module.beginItemScale(ItemStack.EMPTY, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND);
		try {
			module.applyDeferredItemScale(headPose.last());
		} finally {
			module.endItemScale();
		}
		// Vanilla player_head.json localTransform: translate(0.5, 0, 0.5) * rotateX(180 deg).
		Matrix4f localTransform = new Matrix4f().translate(0.5f, 0.0f, 0.5f).rotateX((float) Math.PI);
		headPose.last().mulPose(localTransform);
		// SkullModel cube center is (0, -0.25, 0) in local skull space.
		Vector3f center = headPose.last().pose().transformPosition(new Vector3f(0.0f, -0.25f, 0.0f));
		check(Math.abs(center.x - 0.56f) < 1.0e-5f
				&& Math.abs(center.y - (-0.52f - 0.25f * multiplier)) < 1.0e-5f
				&& Math.abs(center.z - (-0.72f)) < 1.0e-5f,
			"scaling before localTransform keeps a held player head centered in the hand");
	}

	/** A held head's centre is lifted to a sprite item's centre height (handheld.json: 3.2/16 above the hand) at any scale. */
	private static void checkSkullLift() {
		for (float multiplier : new float[] { 0.35F, 1.0F, 2.0F }) {
			PoseStack headPose = new PoseStack();
			headPose.translate(0.56f, -0.52f, -0.72f);
			headPose.translate(-0.5f, -0.5f, -0.5f);
			ItemAnimationsModule.applyModelScale(headPose.last(), multiplier, true);
			headPose.last().mulPose(new Matrix4f().translate(0.5f, 0.0f, 0.5f).rotateX((float) Math.PI));
			Vector3f center = headPose.last().pose().transformPosition(new Vector3f(0.0f, -0.25f, 0.0f));
			check(Math.abs(center.x - 0.56f) < 1.0e-5f && Math.abs(center.y - (-0.52f + ItemAnimationsModule.SKULL_LIFT)) < 1.0e-5f
					&& Math.abs(center.z - (-0.72f)) < 1.0e-5f,
				"a held head is centred at the height of a held item's centre, scale " + multiplier);
		}
		check(!ItemAnimationsModule.isSkull(ItemStack.EMPTY) && !ItemAnimationsModule.isSkull(null), "an empty hand is not a head");
	}

	/** Change Empty Hand: the bare arm takes the same size as a held item; off, it stays vanilla. */
	private static void checkEmptyHandScale(ItemAnimationsModule module, NumberSetting scale) {
		scale.setValue(-1.53f);
		check(Math.abs(module.emptyHandScale() - (float) Math.pow(2.0, -1.53)) < 1.0e-5f, "the empty hand is scaled like an item");
		module.setEnabled(false);
		check(module.emptyHandScale() == 1.0f, "a disabled module leaves the empty hand vanilla size");
		module.setEnabled(true);
	}

	private static NumberSetting numberSetting(ItemAnimationsModule module, String name) {
		return module.numberSettings().stream().filter(setting -> name.equals(setting.name()))
			.findFirst().orElseThrow(() -> new AssertionError("missing Item Animations setting: " + name));
	}

	private static void checkSwingProgressParity(String source) {
		String targetMethod = methodBody(source, "fun swingProgress(partialTick: Float, vanillaProgress: Float): Float");
		String[] parityFragments = {
			"if (!isEnabled()) return vanillaProgress",
			"noSwing.value() || (noSwingTerm.value() && isTerminator(held))",
			"if (delta < 0.0f) delta++",
			"Math.max(0.0f, Math.min(1.0f, partialTick))",
			"return previousAttackAnimation + delta *",
			"return 0.0f",
		};
		for (String fragment : parityFragments) {
			check(targetMethod.contains(fragment),
				"swing progress must preserve expected behavior: " + fragment);
		}
	}

	private static String methodBody(String source, String signature) {
		int methodStart = source.indexOf(signature);
		check(methodStart >= 0, "expected method must exist: " + signature);
		int bodyStart = source.indexOf('{', methodStart);
		check(bodyStart >= 0, "expected method body must exist: " + signature);
		int depth = 0;
		for (int index = bodyStart; index < source.length(); index++) {
			if (source.charAt(index) == '{') depth++;
			else if (source.charAt(index) == '}' && --depth == 0) return source.substring(bodyStart, index + 1);
		}
		throw new AssertionError("unterminated method body: " + signature);
	}

	private static double scaleCoordinateAroundCenter(double coordinate, double multiplier) {
		return (coordinate - 0.5) * multiplier + 0.5;
	}

	private static boolean close(double left, double right) {
		return Math.abs(left - right) < 1.0e-9;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
