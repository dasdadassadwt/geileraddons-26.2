package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.NoRenderModule;
import geiler.addons.client.module.impl.NoRenderModule.Flag;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Render: no rain splash particles and no rain sound. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelNoRenderMixin {
	@Inject(method = "tickWeatherEffects", at = @At("HEAD"), cancellable = true)
	private void geileraddons$noRainSplashes(CallbackInfo ci) {
		if (NoRenderModule.INSTANCE.active(Flag.RAIN)) ci.cancel();
	}
}
