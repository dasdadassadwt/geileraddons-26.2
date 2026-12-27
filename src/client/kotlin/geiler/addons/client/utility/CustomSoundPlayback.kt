package geiler.addons.client.utility

import geiler.addons.GeilerAddons
import net.fabricmc.fabric.api.client.sound.v1.FabricSoundInstance
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.AudioStream
import net.minecraft.client.sounds.JOrbisAudioStream
import net.minecraft.client.sounds.SoundBufferLibrary
import net.minecraft.client.sounds.SoundManager
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import net.minecraft.util.Util
import net.minecraft.util.valueproviders.SampledFloat
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CompletableFuture
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.io.path.extension

/** Plays a player's own `.ogg` or `.wav` file through the game's sound engine, by default as a UI sound like the built-in ones. */
object CustomSoundPlayback {
    /** The id every custom sound plays under. */
    const val INSTANCE_ID = "geileraddons:custom_sound"

    private val ID: Identifier by lazy { Identifier.parse(INSTANCE_ID) }

    /** [source] picks the volume slider. */
    @JvmOverloads
    fun play(file: Path, volume: Float, pitch: Float, source: SoundSource = SoundSource.UI) {
        Minecraft.getInstance().soundManager.play(Instance({ openStream(file) }, volume, pitch, source))
    }

    /** Plays [lengthMs] of the audio behind [open] from [startMs] (see [AudioPartStream]); the result can be stopped. */
    fun playPart(name: String, startMs: Long, lengthMs: Long, volume: Float, open: () -> AudioStream): SoundInstance {
        val instance = Instance({ orSilence(name) { AudioPartStream(open, startMs, lengthMs) } }, volume, 1f, SoundSource.UI)
        Minecraft.getInstance().soundManager.play(instance)
        return instance
    }

    /** The audio of [file]. Never throws: a failed stream would leave the engine's channel occupied for good. */
    @JvmStatic
    fun openStream(file: Path): AudioStream = orSilence(file.fileName.toString()) { openFile(file) }

    /** The audio of [file]; throws when it cannot be played. */
    fun openFile(file: Path): AudioStream =
        playable(if (file.extension.lowercase(Locale.ROOT) == "ogg") openOgg(Files.newInputStream(file)) else openWav(file))

    private fun orSilence(name: String, open: () -> AudioStream): AudioStream = try {
        open()
    } catch (error: Exception) {
        GeilerAddons.LOGGER.warn("Could not play custom sound {}", name, error)
        silence()
    }

    /**
     * The engine only survives mono or stereo audio whose reads fail with [IOException]; anything else leaves its
     * channel occupied for good. Closes [stream] and throws for more channels.
     */
    @JvmStatic
    fun playable(stream: AudioStream): AudioStream {
        val channels = stream.format.channels
        if (channels != 1 && channels != 2) {
            stream.close()
            throw IllegalArgumentException("$channels channels; only mono and stereo can be played")
        }
        return object : AudioStream by stream {
            override fun read(size: Int): ByteBuffer = try {
                stream.read(size)
            } catch (error: RuntimeException) {
                throw IOException("unreadable audio data", error)
            }
        }
    }

    fun openOgg(raw: InputStream): AudioStream {
        val input = BufferedInputStream(raw)
        return try {
            JOrbisAudioStream(input)
        } catch (error: Exception) {
            input.close()
            throw error
        }
    }

    private fun openWav(file: Path): AudioStream {
        val input = BufferedInputStream(Files.newInputStream(file))
        return try {
            val source = AudioSystem.getAudioInputStream(input)
            val channels = source.format.channels
            val pcm = pcm16(source.format.sampleRate, channels)
            PcmStream(pcm, AudioSystem.getAudioInputStream(pcm, source))
        } catch (error: Exception) {
            input.close()
            throw error
        }
    }

    private fun silence(): AudioStream {
        val format = pcm16(44100f, 1)
        return PcmStream(format, ByteArrayInputStream(ByteArray(882)))
    }

    private fun pcm16(rate: Float, channels: Int): AudioFormat =
        AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16, channels, channels * 2, rate, false)

    private class PcmStream(private val pcm: AudioFormat, private val input: InputStream) : AudioStream {
        override fun getFormat(): AudioFormat = pcm

        override fun read(size: Int): ByteBuffer {
            val bytes = input.readNBytes(size)
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes).flip()
            return buffer
        }

        override fun close() = input.close()
    }

    private class Instance(private val open: () -> AudioStream, level: Float, speed: Float, category: SoundSource) :
        AbstractSoundInstance(ID, category, RandomSource.create()), FabricSoundInstance {
        init {
            volume = level
            pitch = speed
            relative = true
            attenuation = SoundInstance.Attenuation.NONE
        }

        override fun resolve(manager: SoundManager): WeighedSoundEvents {
            sound = Sound(ID, SampledFloat { 1f }, SampledFloat { 1f }, 1, Sound.Type.FILE, true, false, 16)
            return WeighedSoundEvents(ID, null)
        }

        override fun getAudioStream(loader: SoundBufferLibrary, id: Identifier, looping: Boolean): CompletableFuture<AudioStream> =
            CompletableFuture.supplyAsync({ open() }, Util.nonCriticalIoPool())
    }
}
