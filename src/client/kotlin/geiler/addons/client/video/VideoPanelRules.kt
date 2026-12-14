package geiler.addons.client.video

import java.io.IOException
import java.io.InputStream

/** The pure half of the Video Panel: frame sizes, the ffmpeg command and cutting its output into frames. */
object VideoPanelRules {
    const val FPS = 30

    /** RGBA frames. The quality gives a 16:9 bound; [fit] shrinks it to the video's own shape so no bars are drawn. */
    class Size(val width: Int, val height: Int) {
        fun bytes(): Int = width * height * 4
    }

    fun size(quality: String): Size = when (quality) {
        "Low" -> Size(320, 180)
        "High" -> Size(960, 540)
        else -> Size(640, 360)
    }

    const val DEFAULT_ASPECT = 16.0 / 9.0

    private val DIMENSIONS = Regex(",\\s*(\\d{2,5})x(\\d{2,5})")
    private val ROTATION = Regex("rotation of (-?\\d+(?:\\.\\d+)?) degrees")

    /** Width of the largest [aspect] (width / height) rectangle that fits in [maxWidth] x [maxHeight]. */
    fun fitWidth(maxWidth: Int, maxHeight: Int, aspect: Double): Int =
        if (aspect >= maxWidth.toDouble() / maxHeight) maxWidth else maxOf(1, (maxHeight * aspect).toInt())

    fun fitHeight(maxWidth: Int, maxHeight: Int, aspect: Double): Int =
        if (aspect >= maxWidth.toDouble() / maxHeight) maxOf(1, (maxWidth / aspect).toInt()) else maxHeight

    fun fit(bound: Size, aspect: Double): Size = Size(fitWidth(bound.width, bound.height, aspect), fitHeight(bound.width, bound.height, aspect))

    /** Width / height of the first video stream in `ffmpeg -i` output, turned upright by its rotation tag; null when absent. */
    fun parseAspect(info: String): Double? {
        val line = info.lineSequence().firstOrNull { it.contains("Video:") } ?: return null
        val match = DIMENSIONS.find(line) ?: return null
        var width = match.groupValues[1].toDouble()
        var height = match.groupValues[2].toDouble()
        val rotation = ROTATION.find(info)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        if (Math.abs(rotation) % 180.0 == 90.0) width = height.also { height = width }
        return (width / height).coerceIn(0.2, 5.0)
    }

    /** Runs `ffmpeg -i` on [video] and reads its shape; blocking, so call it off the client thread. Null when unknown. */
    fun probeAspect(ffmpeg: String, video: String): Double? = try {
        val process = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", video).redirectErrorStream(true).start()
        process.outputStream.close()
        val text = String(process.inputStream.readNBytes(PROBE_BYTES), Charsets.UTF_8)
        if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
        parseAspect(text)
    } catch (_: IOException) {
        null
    }

    private const val PROBE_BYTES = 65_536

    /** Real-time, looping, no audio, raw RGBA on stdout. */
    fun command(ffmpeg: String, video: String, size: Size): List<String> = listOf(
        ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-re", "-stream_loop", "-1", "-i", video, "-an",
        "-vf", "scale=${size.width}:${size.height}:force_original_aspect_ratio=decrease," +
            "pad=${size.width}:${size.height}:(ow-iw)/2:(oh-ih)/2,fps=$FPS",
        "-f", "rawvideo", "-pix_fmt", "rgba", "pipe:1",
    )

    /** An ffmpeg error line without the video's path, bounded for diagnostics. */
    fun shortError(line: String, video: String): String = line.replace(video, "<video>").take(160)

    /** Hands every whole frame of [input] to [publish], filling buffers from [buffer]; returns at end of stream. */
    @Throws(IOException::class)
    fun readFrames(input: InputStream, frameBytes: Int, buffer: () -> ByteArray, publish: (ByteArray) -> Unit) {
        while (true) {
            val frame = buffer()
            if (input.readNBytes(frame, 0, frameBytes) < frameBytes) return
            publish(frame)
        }
    }
}
