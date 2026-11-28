package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.ThirdPersonCameraModule;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Third Person Camera: Crosshair In Third Person passes vanilla's first-person-only crosshair check. */
@Mixin(Hud.class)
public abstract class HudThirdPersonCrosshairMixin {
	@Redirect(method = "extractCrosshair", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/CameraType;isFirstPerson()Z"))
	private boolean geileraddons$crosshairInThirdPerson(CameraType cameraType) {
		return cameraType.isFirstPerson() || ThirdPersonCameraModule.INSTANCE.showCrosshairInThirdPerson();
	}
}
