package geiler.addons.client.mixin;

import geiler.addons.client.utility.SoundHooks;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every sound the client starts passes here: server packets and client-side ones such as the enderman stare. */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMuteMixin {
	@Inject(method = "play", at = @At("HEAD"), cancellable = true)
	private void geileraddons$mute(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> result) {
		if (SoundHooks.cancelsPlay(sound.getIdentifier().toString())) result.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
	}

	/** After the sound is resolved, so its pitch can be read (the bugged spade music). */
	@Inject(method = "play", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/resources/sounds/SoundInstance;getVolume()F"), cancellable = true)
	private void geileraddons$muteResolved(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> result) {
		if (SoundHooks.cancelsResolvedPlay(sound.getIdentifier().toString(), sound.getPitch(), sound.isRelative())) {
			result.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
		}
	}

	/** Sound Hider's per-sound volume; also re-applied when tickable sounds update their volume. */
	@Inject(method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F", at = @At("RETURN"), cancellable = true)
	private void geileraddons$scale(SoundInstance sound, CallbackInfoReturnable<Float> result) {
		result.setReturnValue(SoundHooks.scaledVolume(sound.getIdentifier().toString(), result.getReturnValueF()));
	}
}
