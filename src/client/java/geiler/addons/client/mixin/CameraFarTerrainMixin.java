package geiler.addons.client.mixin;

import geiler.addons.client.lod.FarTerrainDepth;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Island LODs: raises the far plane right after vanilla sets it in {@code Camera.update}, so the culling projection
 * and {@code setupPerspective} (both read the field later in the same method) and the render state all see it.
 */
@Mixin(Camera.class)
public abstract class CameraFarTerrainMixin {
	@Shadow private float depthFar;

	@Inject(method = "update", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Camera;depthFar:F",
		opcode = org.objectweb.asm.Opcodes.PUTFIELD, shift = At.Shift.AFTER))
	private void geileraddons$extendFarTerrainDepth(CallbackInfo ci) {
		depthFar = FarTerrainDepth.extend(depthFar);
	}
}
