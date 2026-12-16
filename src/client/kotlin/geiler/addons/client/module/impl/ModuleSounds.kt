package geiler.addons.client.module.impl

import geiler.addons.client.utility.CustomSoundPlayback
import geiler.addons.client.utility.CustomSounds
import geiler.addons.client.utility.JavaStringSemantics
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier

/**
 * Plays a UI sound by its id string (surrounding whitespace is ignored): a registered game sound, or a `custom:` file
 * of the player's ([CustomSounds]). Callers keep their own diagnostics from the [outcome]. Call on the client thread.
 */
object ModuleSounds {
    const val PLAYED = "played"
    const val INVALID_ID = "invalid-id"
    const val UNREGISTERED = "unregistered"

    /** Plays [id] and returns [PLAYED], or [INVALID_ID] / [UNREGISTERED] when nothing was played. */
    @JvmStatic
    @JvmOverloads
    fun outcome(id: String?, volume: Float = 1f, pitch: Float = 1f): String {
        val value = JavaStringSemantics.trim(id ?: return INVALID_ID)
        // Before parsing: file names may hold spaces and capitals, which a game sound id cannot.
        if (CustomSounds.isCustom(value)) {
            val file = CustomSounds.file(value) ?: return UNREGISTERED
            CustomSoundPlayback.play(file, volume, pitch)
            return PLAYED
        }
        val identifier = Identifier.tryParse(value) ?: return INVALID_ID
        val event = BuiltInRegistries.SOUND_EVENT.getValue(identifier) ?: return UNREGISTERED
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, pitch, volume))
        return PLAYED
    }

    /** Plays [id]; false when it does not parse or is not registered. */
    @JvmStatic
    @JvmOverloads
    fun play(id: String?, volume: Float = 1f, pitch: Float = 1f): Boolean = outcome(id, volume, pitch) == PLAYED
}
