package geiler.addons.client.video

import java.io.IOException
import java.io.InputStream

/** The pure half of the Video Panel: frame sizes, the ffmpeg command and cutting its output into frames. */
object VideoPanelRules {
    const val FPS = 30

    /** RGBA frames, always 16:9; other shapes are letterboxed by ffmpeg. */
    class Size(val width: Int, val height: Int) {
        fun bytes(): Int = width * height * 4
    }

    fun size(quality: String): Size = when (quality) {
        "Low" -> Size(320, 180)
        "High" -> Size(960, 540)
        else -> Size(640, 360)
    }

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
