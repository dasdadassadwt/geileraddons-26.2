package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import javax.imageio.ImageIO

/**
 * Copies each screenshot (F2) to the system clipboard as an image, so Ctrl+V pastes it into Discord or a browser.
 * Minecraft runs AWT headless, so on Windows the copy goes through a short PowerShell call; AWT is used when available.
 */
class ScreenshotCopyModule private constructor() : Module(
    "Screenshot Copy",
    "Copies every screenshot (F2) to the clipboard as an image, ready to paste.",
    Category.MISCELLANEOUS,
    false,
) {
    private var copied = 0
    private var failed = 0
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { name() }, 4, 200L, 200)

    override fun onEnable() {
        diagnostics.enable("headless=${GraphicsEnvironment.isHeadless()} os=${System.getProperty("os.name", "?")}")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE copied=$copied failed=$failed")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "copied=$copied failed=$failed suppressedEvents=$it" }
    }

    /** Wraps Minecraft's screenshot result callback: once the file is saved, the newest screenshot is copied. */
    fun wrap(callback: Consumer<Component>?): Consumer<Component>? {
        if (!isEnabled() || callback == null) return callback
        val since = System.currentTimeMillis()
        return Consumer { message ->
            callback.accept(message)
            val folder = File(Minecraft.getInstance().gameDirectory, "screenshots")
            Thread({ copy(folder, since) }, "GeilerAddons-ScreenshotCopy").apply { isDaemon = true }.start()
        }
    }

    private fun copy(folder: File, since: Long) {
        val entries = folder.listFiles()?.map { ScreenshotCopyRules.Entry(it.name, it.lastModified()) }.orEmpty()
        val file = ScreenshotCopyRules.pick(entries, since)?.let { File(folder, it.name) }
        val route = if (file == null) "no-file" else try {
            if (!GraphicsEnvironment.isHeadless()) awt(file) else windows(file)
        } catch (e: Exception) {
            "error-" + e.javaClass.simpleName
        }
        val ok = route == "awt" || route == "powershell"
        if (ok) copied++ else failed++
        Minecraft.getInstance().execute {
            diagnostics.event("COPY ok=$ok route=$route files=${entries.size} copied=$copied failed=$failed")
            val text = if (ok) "§a[GA] Screenshot copied to clipboard." else "§c[GA] Screenshot not copied ($route)."
            Minecraft.getInstance().gui.hud.chat.addClientSystemMessage(Component.literal(text))
        }
    }

    private fun awt(file: File): String {
        val image = ImageIO.read(file) ?: return "unreadable"
        Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageSelection(image), null)
        return "awt"
    }

    private fun windows(file: File): String {
        if (!System.getProperty("os.name", "").lowercase(Locale.ROOT).contains("win")) return "headless-no-windows"
        val encoded = Base64.getEncoder().encodeToString(
            ScreenshotCopyRules.windowsScript(file.absolutePath).toByteArray(StandardCharsets.UTF_16LE),
        )
        val process = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-STA", "-EncodedCommand", encoded)
            .redirectErrorStream(true).start()
        process.outputStream.close()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "timeout"
        }
        val out = process.inputStream.readAllBytes().toString(Charsets.UTF_8).trim()
        return if (out.endsWith("OK")) "powershell" else "powershell-failed"
    }

    private class ImageSelection(private val image: Image) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.imageFlavor
        override fun getTransferData(flavor: DataFlavor): Any =
            if (flavor == DataFlavor.imageFlavor) image else throw UnsupportedFlavorException(flavor)
    }

    companion object {
        @JvmField
        val INSTANCE = ScreenshotCopyModule()
    }
}
