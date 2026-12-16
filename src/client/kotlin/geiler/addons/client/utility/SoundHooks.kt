package geiler.addons.client.utility

import geiler.addons.client.module.impl.HeatAndColdModule
import geiler.addons.client.module.impl.HideF7BossSoundsModule
import geiler.addons.client.module.impl.PestSpawnModule
import geiler.addons.client.module.impl.SoundHiderModule
import geiler.addons.client.module.impl.TerminalSolverModule
import net.minecraft.core.Holder
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.sounds.SoundEvent

/**
 * The one sound hook path. Server sounds pass [cancelsPacket] (`ClientPacketListener.handleSoundEvent`, client thread);
 * every sound the client starts, its own included, passes [cancelsPlay] (`SoundEngine.play`). The sound id is read once
 * here and handed to every module, so no module extracts it itself and the mixins hold no per-module logic.
 */
object SoundHooks {
    /** The id a sound is registered under; a sound without a registry key (a direct holder) falls back to its location. */
    @JvmStatic
    fun id(sound: Holder<SoundEvent>): String = pick(sound.unwrapKey().map { it.identifier().toString() }.orElse(null), sound.value().location().toString())

    @JvmStatic
    fun id(packet: ClientboundSoundPacket): String = id(packet.sound)

    /** The registry id when there is one, else the location. */
    @JvmStatic
    fun pick(registryId: String?, location: String): String = registryId ?: location

    /** True drops the packet before it is played: terminal pling, F7 boss sounds, heat, pest spawn sounds and Sound Hider's vacuum mute. */
    @JvmStatic
    fun cancelsPacket(packet: ClientboundSoundPacket): Boolean {
        val id = id(packet)
        return TerminalSolverModule.INSTANCE.shouldCancelPling(packet, id) ||
            HideF7BossSoundsModule.INSTANCE.onSound(packet, id) ||
            HeatAndColdModule.INSTANCE.onSound(packet, id) ||
            PestSpawnModule.INSTANCE.onSound(packet, id) ||
            SoundHiderModule.INSTANCE.onPacketSound(id)
    }

    /** The volume after Sound Hider's per-sound scale (unchanged while it is off); `SoundEngine.calculateVolume`. */
    @JvmStatic
    fun scaledVolume(id: String, volume: Float): Float =
        if (SoundHiderModule.INSTANCE.isEnabled()) SoundHiderModule.INSTANCE.scale(id, volume) else volume

    /** True drops the sound at the engine: Sound Hider's enderman mute, then its muted list. */
    @JvmStatic
    fun cancelsPlay(id: String): Boolean = SoundHiderModule.INSTANCE.onPlay(id)

    /** True drops a resolved sound at the engine (pitch is only known then): Sound Hider's bugged spade music. */
    @JvmStatic
    fun cancelsResolvedPlay(id: String, pitch: Float, relative: Boolean): Boolean =
        SoundHiderModule.INSTANCE.onResolvedPlay(id, pitch, relative)
}
