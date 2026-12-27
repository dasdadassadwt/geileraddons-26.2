package geiler.addons.client.utility

import net.minecraft.client.sounds.AudioStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat

/**
 * [lengthMs] of the 16-bit audio behind [open], starting at [startMs]. Longer audio wraps around at its end; audio
 * no longer than the part plays once from its beginning.
 */
// shortcut: decodes everything before the start (a full pass at most twice), seek instead if hour-long files lag.
class AudioPartStream(private val open: () -> AudioStream, startMs: Long, lengthMs: Long) : AudioStream {
    private var source = open()
    private val audioFormat: AudioFormat = source.format
    private val length = bytes(lengthMs)
    private var left = length
    private var chunk: ByteBuffer = ByteBuffer.allocate(0)
    /** Bytes used since the audio's beginning; its size once the end is reached. */
    private var position = 0L

    init {
        try {
            skip(bytes(startMs))
        } catch (error: Exception) {
            source.close()
            throw error
        }
    }

    override fun getFormat(): AudioFormat = audioFormat

    override fun read(size: Int): ByteBuffer {
        val out = ByteBuffer.allocateDirect(minOf(size.toLong(), left).toInt()).order(ByteOrder.nativeOrder())
        while (out.hasRemaining()) {
            if (!fill()) {
                if (position <= length) {
                    left = 0
                    break
                }
                rewind()
                continue
            }
            val count = minOf(out.remaining(), chunk.remaining())
            out.put(chunk.slice(chunk.position(), count))
            advance(count)
            left -= count
        }
        return out.flip()
    }

    override fun close() = source.close()

    private fun skip(bytes: Long) {
        var rest = bytes
        while (rest > 0) {
            if (fill()) {
                val count = minOf(rest, chunk.remaining().toLong()).toInt()
                advance(count)
                rest -= count
            } else {
                rest = if (position <= length) 0 else rest % position
                rewind()
            }
        }
    }

    /** False at the end of the audio. */
    private fun fill(): Boolean {
        if (!chunk.hasRemaining()) chunk = source.read(CHUNK_BYTES)
        return chunk.hasRemaining()
    }

    private fun advance(count: Int) {
        chunk.position(chunk.position() + count)
        position += count
    }

    private fun rewind() {
        source.close()
        source = open()
        position = 0
    }

    private fun bytes(ms: Long): Long = (ms * audioFormat.sampleRate / 1000.0).toLong() * audioFormat.frameSize

    private companion object {
        const val CHUNK_BYTES = 65_536
    }
}
