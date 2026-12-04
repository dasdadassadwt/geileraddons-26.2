package geiler.addons.client.video

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * One ffmpeg process and its reader thread. Only the newest frame is kept: a frame nobody took is reused for the next
 * read. [close] kills the process; so does leaving the game.
 */
class FfmpegStream @Throws(IOException::class) constructor(ffmpeg: String, video: String, val size: VideoPanelRules.Size) {
    private val latest = AtomicReference<ByteArray?>()
    private val spare = AtomicReference<ByteArray?>()
    private val count = AtomicLong()
    private val process: Process = ProcessBuilder(VideoPanelRules.command(ffmpeg, video, size)).start()
    private val hook = Thread { process.destroyForcibly() }

    @Volatile
    var error: String? = null
        private set

    val alive: Boolean get() = process.isAlive
    val frames: Long get() = count.get()

    init {
        Runtime.getRuntime().addShutdownHook(hook)
        process.outputStream.close()
        daemon("geileraddons-video") {
            VideoPanelRules.readFrames(process.inputStream, size.bytes(), { spare.getAndSet(null) ?: ByteArray(size.bytes()) }) { frame ->
                count.incrementAndGet()
                latest.getAndSet(frame)?.let { spare.set(it) }
            }
        }
        // stderr must be drained or ffmpeg stalls on a full pipe.
        daemon("geileraddons-video-errors") {
            process.errorStream.bufferedReader().forEachLine { error = VideoPanelRules.shortError(it, video) }
        }
    }

    private fun daemon(name: String, body: () -> Unit) {
        Thread({
            try {
                body()
            } catch (_: IOException) {
                // The stream was closed with the process.
            }
        }, name).apply { isDaemon = true }.start()
    }

    /** The newest unseen frame, or null; hand it back with [recycle] once copied. */
    fun take(): ByteArray? = latest.getAndSet(null)

    fun recycle(frame: ByteArray) = spare.set(frame)

    fun close() {
        process.destroyForcibly()
        try {
            Runtime.getRuntime().removeShutdownHook(hook)
        } catch (_: IllegalStateException) {
            // Already shutting down; the hook runs anyway.
        }
    }
}
