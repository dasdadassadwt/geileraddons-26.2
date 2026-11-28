package geiler.addons.client.discord

import net.minecraft.client.Minecraft
import org.lwjgl.util.tinyfd.TinyFileDialogs
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Where attachments come from: the clipboard (an image or a copied file), the screenshots folder, or a file dialog.
 * Work runs off-thread; callbacks run on the client thread. The game may run AWT headless, so on Windows the clipboard
 * falls back to a short PowerShell read (the same route the Spotify bridge uses for system APIs).
 */
object DiscordAttachments {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-discord-files").also { t -> t.isDaemon = true } }

    private fun done(cb: (DiscordUpload?, String?) -> Unit, upload: DiscordUpload?, error: String?) =
        Minecraft.getInstance().execute { cb(upload, error) }

    @JvmStatic
    fun contentType(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "txt", "log" -> "text/plain"
        "json" -> "application/json"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }

    private fun read(path: Path): DiscordUpload {
        val size = Files.size(path)
        if (size > DiscordCore.MAX_UPLOAD_BYTES) throw IllegalStateException("${path.fileName} is over 10 MB")
        val name = path.fileName.toString()
        return DiscordUpload(name, contentType(name), Files.readAllBytes(path))
    }

    fun fromPath(path: Path, cb: (DiscordUpload?, String?) -> Unit) = worker.execute {
        try { done(cb, read(path), null) } catch (e: Exception) { done(cb, null, e.message ?: "cannot read file") }
    }

    /** Newest screenshots first, at most [limit]. */
    fun screenshots(limit: Int): List<Path> {
        val dir = Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots")
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.list(dir).use { s ->
            s.filter { it.fileName.toString().lowercase(Locale.ROOT).endsWith(".png") }
                .sorted(compareByDescending { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) })
                .limit(limit.toLong()).toList()
        }
    }

    fun pickFile(cb: (DiscordUpload?, String?) -> Unit) = worker.execute {
        val picked = try { TinyFileDialogs.tinyfd_openFileDialog("Attach to Discord", null, null, null, false) } catch (_: Throwable) { null }
        if (picked == null) done(cb, null, null)
        else try { done(cb, read(Path.of(picked)), null) } catch (e: Exception) { done(cb, null, e.message ?: "cannot read file") }
    }

    /** An image or a copied file from the clipboard; (null, null) when it holds neither (plain text is pasted normally). */
    fun fromClipboard(cb: (DiscordUpload?, String?) -> Unit) = worker.execute {
        val awt = try { awtClipboard() } catch (e: Throwable) { lastClipboard = "awt-" + e.javaClass.simpleName; null }
        val upload = awt ?: try { windowsClipboard() } catch (e: Throwable) { lastClipboard += " ps-" + e.javaClass.simpleName; null }
        done(cb, upload, if (upload == null) "the clipboard has no image or file" else null)
    }

    /** How the last clipboard read went (`awt-image`, `awt-empty`, `awt-HeadlessException ps-image`, ...); diagnostics. */
    @Volatile var lastClipboard = "none"
        private set

    private fun png(image: java.awt.Image): ByteArray {
        val buffered = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB)
            .also { it.createGraphics().apply { drawImage(image, 0, 0, null); dispose() } }
        return ByteArrayOutputStream().also { ImageIO.write(buffered, "png", it) }.toByteArray()
    }

    private fun stamp(): String = "clipboard-" + System.currentTimeMillis() + ".png"

    private fun awtClipboard(): DiscordUpload? {
        val clip = Toolkit.getDefaultToolkit().systemClipboard
        if (clip.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
            @Suppress("UNCHECKED_CAST")
            val files = clip.getData(DataFlavor.javaFileListFlavor) as List<File>
            files.firstOrNull()?.let { lastClipboard = "awt-file"; return read(it.toPath()) }
        }
        if (clip.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
            lastClipboard = "awt-image"
            return DiscordUpload(stamp(), "image/png", png(clip.getData(DataFlavor.imageFlavor) as java.awt.Image))
        }
        lastClipboard = "awt-empty"
        return null
    }

    private fun windowsClipboard(): DiscordUpload? {
        if (!System.getProperty("os.name", "").lowercase(Locale.ROOT).contains("win")) return null
        val temp = Files.createTempFile("geileraddons-clip", ".png")
        try {
            val script = "Add-Type -AssemblyName System.Windows.Forms,System.Drawing\n" +
                "\$f=[System.Windows.Forms.Clipboard]::GetFileDropList(); if(\$f.Count -gt 0){'FILE:'+\$f[0]; exit}\n" +
                "\$i=[System.Windows.Forms.Clipboard]::GetImage(); if(\$i){\$i.Save('${temp.toString().replace("'", "''")}'," +
                "[System.Drawing.Imaging.ImageFormat]::Png); 'IMG'}"
            val encoded = Base64.getEncoder().encodeToString(script.toByteArray(StandardCharsets.UTF_16LE))
            val process = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-STA", "-EncodedCommand", encoded)
                .redirectErrorStream(true).start()
            process.outputStream.close()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return null
            }
            val out = process.inputStream.readAllBytes().toString(Charsets.UTF_8).trim()
            lastClipboard += " ps-" + (if (out.startsWith("FILE:")) "file" else if (out.endsWith("IMG")) "image" else "empty")
            return when {
                out.startsWith("FILE:") -> read(Path.of(out.removePrefix("FILE:").trim()))
                out.endsWith("IMG") && Files.size(temp) > 0 -> DiscordUpload(stamp(), "image/png", Files.readAllBytes(temp))
                else -> null
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
