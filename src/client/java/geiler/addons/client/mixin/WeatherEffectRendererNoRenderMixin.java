package geiler.addons.client.mixin;

import geiler.addons.client.module.impl.NoRenderModule;
import geiler.addons.client.module.impl.NoRenderModule.Flag;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Render: skips drawing falling rain and snow. */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererNoRenderMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void geileraddons$noRain(Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
		if (NoRenderModule.INSTANCE.active(Flag.RAIN)) ci.cancel();
	}
}
