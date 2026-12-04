package geiler.addons.client.voice

import net.minecraft.client.Minecraft
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread

/**
 * Records the microphone until [stop] (at most 60 s) and turns it into text with the player's own whisper.cpp. The
 * recording is a temporary file that is deleted right after. One recording at a time; [state] is read on the client
 * thread and results are delivered there.
 */
object VoiceInput {
    enum class State { IDLE, RECORDING, TRANSCRIBING }

    class Result(val text: String?, val error: String?, val audioMs: Long)

    private val FORMAT = AudioFormat(16_000f, 16, 1, true, false)
    private const val MAX_BYTES = 16_000 * 2 * 60
    private const val TIMEOUT_SECONDS = 120L

    @Volatile
    var state = State.IDLE
        private set

    @Volatile
    private var stopping = false

    @Volatile
    private var cancelled = false

    /** Starts recording; [done] runs once on the client thread, unless [cancel] was called. */
    fun start(program: String, model: String, language: String, done: (Result) -> Unit) {
        if (state != State.IDLE) return
        state = State.RECORDING
        stopping = false
        cancelled = false
        thread(isDaemon = true, name = "geileraddons-voice") {
            val result = try {
                run(program, model, language)
            } catch (_: LineUnavailableException) {
                Result(null, "No microphone available.", 0)
            } catch (_: IllegalArgumentException) {
                Result(null, "No microphone supports recording.", 0)
            } catch (_: SecurityException) {
                Result(null, "Microphone access was refused.", 0)
            } catch (_: IOException) {
                Result(null, "Could not run Whisper. Check the Whisper Program setting.", 0)
            }
            Minecraft.getInstance().execute {
                state = State.IDLE
                if (!cancelled) done(result)
            }
        }
    }

    /** Ends the recording and transcribes it. */
    fun stop() {
        stopping = true
    }

    /** Ends the recording and throws it away. */
    fun cancel() {
        if (state == State.IDLE) return
        cancelled = true
        stopping = true
    }

    private fun record(): ByteArray {
        val line: TargetDataLine = AudioSystem.getTargetDataLine(FORMAT)
        val out = ByteArrayOutputStream()
        try {
            line.open(FORMAT)
            line.start()
            val chunk = ByteArray(3200)
            while (!stopping && out.size() < MAX_BYTES) {
                val read = line.read(chunk, 0, chunk.size)
                if (read > 0) out.write(chunk, 0, read)
            }
            line.stop()
        } finally {
            line.close()
        }
        return out.toByteArray()
    }

    private fun run(program: String, model: String, language: String): Result {
        val audio = record()
        val ms = audio.size / 32L
        if (cancelled) return Result(null, null, ms)
        Minecraft.getInstance().execute { if (state == State.RECORDING) state = State.TRANSCRIBING }
        val wav = Files.createTempFile("geileraddons-voice", ".wav")
        val output = Files.createTempFile("geileraddons-voice", ".txt")
        try {
            AudioInputStream(ByteArrayInputStream(audio), FORMAT, audio.size / 2L).use {
                AudioSystem.write(it, AudioFileFormat.Type.WAVE, wav.toFile())
            }
            val process = ProcessBuilder(VoiceRules.command(program, model, wav.toString(), language))
                .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process.outputStream.close()
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return Result(null, "Whisper took too long.", ms)
            }
            if (process.exitValue() != 0) return Result(null, "Whisper failed (exit ${process.exitValue()}). Check the model.", ms)
            val text = VoiceRules.text(Files.readString(output))
            return if (text.isEmpty()) Result(null, "No speech heard.", ms) else Result(text, null, ms)
        } finally {
            Files.deleteIfExists(wav)
            Files.deleteIfExists(output)
        }
    }
}
