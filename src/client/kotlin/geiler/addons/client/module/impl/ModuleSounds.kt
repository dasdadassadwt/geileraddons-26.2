package geiler.addons.client.module.impl

import geiler.addons.client.utility.CustomSoundPlayback
import geiler.addons.client.utility.CustomSounds
import geiler.addons.client.utility.JavaStringSemantics
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.RandomSource

/**
 * Plays a UI sound by its id string (surrounding whitespace is ignored): a registered game sound, or a `custom:` file
 * of the player's ([CustomSounds]). Callers keep their own diagnostics from the [outcome]. Call on the client thread.
 */
object ModuleSounds {
    const val PLAYED = "played"
    const val INVALID_ID = "invalid-id"
    const val UNREGISTERED = "unregistered"
    const val TIKI_PHONK = "geileraddons:tiki.phonk"

    /** The mod's own sounds a picker offers; they are in `sounds.json` but not in the game's sound registry. */
    @JvmField
    val BUNDLED: List<String> = listOf(TIKI_PHONK)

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
        val event = BuiltInRegistries.SOUND_EVENT.getValue(identifier)
            ?: if (value in BUNDLED) SoundEvent.createVariableRangeEvent(identifier) else return UNREGISTERED
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, pitch, volume))
        return PLAYED
    }

    /** Plays [lengthMs] of [id] from [startMs] and returns the playing sound, or null when there is no such sound. */
    fun playPart(id: String, startMs: Long, lengthMs: Long, volume: Float): SoundInstance? {
        val value = JavaStringSemantics.trim(id)
        if (CustomSounds.isCustom(value)) {
            val file = CustomSounds.file(value) ?: return null
            return CustomSoundPlayback.playPart(value, startMs, lengthMs, volume) { CustomSoundPlayback.openFile(file) }
        }
        val mc = Minecraft.getInstance()
        val events = Identifier.tryParse(value)?.let(mc.soundManager::getSoundEvent) ?: return null
        val path = events.getSound(RandomSource.create()).path
        return CustomSoundPlayback.playPart(value, startMs, lengthMs, volume) {
            CustomSoundPlayback.playable(CustomSoundPlayback.openOgg(mc.resourceManager.open(path)))
        }
    }

    /** Plays [id]; false when it does not parse or is not registered. */
    @JvmStatic
    @JvmOverloads
    fun play(id: String?, volume: Float = 1f, pitch: Float = 1f): Boolean = outcome(id, volume, pitch) == PLAYED
}
