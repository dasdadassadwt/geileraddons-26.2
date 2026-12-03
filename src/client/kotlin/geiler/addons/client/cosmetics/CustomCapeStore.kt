package geiler.addons.client.cosmetics

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.Platform
import net.minecraft.client.Minecraft
import org.lwjgl.system.MemoryStack
import org.lwjgl.util.tinyfd.TinyFileDialogs
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.visual.PanoramaImage

/**
 * Local custom cape library stored in `config/geileraddons/cosmetics/capes/`:
 * - `library.json`: active cape id + per-cape framing transforms (pan, zoom, fit, flip, inner lining)
 * - `<id>.png`: downscaled (<= 512x512) PNG source images so Config Sync stays well within its 7 MB limit.
 *
 * File dialogs and clipboard reads run off-thread; callbacks and baked pixel updates run on the client thread.
 */
object CustomCapeStore {
    const val MAX_CAPES = 24
    const val MAX_IMPORT_BYTES = 10L * 1024L * 1024L
    const val ACTIVE_KEY = "custom_cape:active"
    private const val LIBRARY_FILE = "library.json"

    data class Entry(
        val id: String,
        var name: String,
        val file: String,
        var transform: CustomCapeCrop.Transform,
    )

    @JvmRecord
    data class ImportResult(val entry: Entry?, val error: String?) {
        val isSuccess: Boolean get() = entry != null
        val isFailure: Boolean get() = entry == null
    }

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geileraddons-custom-capes").also { it.isDaemon = true }
    }

    private var rootOverride: Path? = null
    private var loaded = false
    private val entries = ArrayList<Entry>()
    private var activeId: String? = null
    private val sourceCache = HashMap<String, CosmeticTextureCache.PixelSurface>()
    private var activeBaked: CosmeticTextureCache.PixelSurface? = null

    /** Incremented every time the active custom cape pixels or library changes. */
    @Volatile
    var generation: Long = 0L
        private set

    init {
        CosmeticTextureCache.customCapeProvider = { key -> provideSurface(key) }
    }

    /** For offline checks: redirects storage to a temporary folder and resets in-memory state. */
    @JvmStatic
    fun setRootForTests(dir: Path?) {
        rootOverride = dir
        loaded = false
        entries.clear()
        sourceCache.clear()
        activeId = null
        activeBaked = null
        generation++
    }

    private fun rootDir(): Path = rootOverride
        ?: ModPaths.dir().resolve("cosmetics").resolve("capes")

    @JvmStatic
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        loadFromDisk()
    }

    @JvmStatic
    fun list(): List<Entry> {
        ensureLoaded()
        return entries.toList()
    }

    @JvmStatic
    fun active(): Entry? {
        ensureLoaded()
        val id = activeId ?: return entries.firstOrNull()
        return entries.firstOrNull { it.id == id } ?: entries.firstOrNull()
    }

    @JvmStatic
    fun activeSurface(): CosmeticTextureCache.PixelSurface? {
        ensureLoaded()
        return activeBaked
    }

    @JvmStatic
    fun sourceOf(id: String): CosmeticTextureCache.PixelSurface? {
        ensureLoaded()
        sourceCache[id]?.let { return it }
        val entry = entries.firstOrNull { it.id == id } ?: return null
        val path = rootDir().resolve(entry.file)
        if (!Files.isRegularFile(path)) return null
        return runCatching {
            val img = PanoramaImage.decodeBounded(path.toFile(), PanoramaImage.MAX_INPUT_SIDE, CustomCapeCrop.MAX_STORED_SIDE).image ?: return null
            CosmeticTextureCache.fromBufferedImage(img)
        }.getOrNull()?.also { sourceCache[id] = it }
    }

    private fun provideSurface(key: String): CosmeticTextureCache.PixelSurface? {
        ensureLoaded()
        if (key == ACTIVE_KEY) return activeBaked
        if (key.startsWith("custom_cape:")) {
            val id = key.removePrefix("custom_cape:")
            val entry = entries.firstOrNull { it.id == id } ?: return null
            val src = sourceOf(id) ?: return null
            return CustomCapeCrop.bake(src, entry.transform, 100, 160, generation)
        }
        return null
    }

    /** Imports an image from raw bytes (PNG/JPG/BMP/GIF), downscales to <= 512 px, saves and activates it. */
    @JvmStatic
    fun importBytes(bytes: ByteArray, rawName: String): ImportResult {
        ensureLoaded()
        if (bytes.isEmpty() || bytes.size > MAX_IMPORT_BYTES) {
            return ImportResult(null, "Image must be between 1 byte and 10 MB")
        }
        if (entries.size >= MAX_CAPES) {
            return ImportResult(null, "Custom cape library is full (max $MAX_CAPES)")
        }
        val decoded = try {
            ByteArrayInputStream(bytes).use { PanoramaImage.decodeBounded(it, PanoramaImage.MAX_INPUT_SIDE, CustomCapeCrop.MAX_STORED_SIDE).image }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } ?: return ImportResult(null, "Unsupported, unreadable or too large image (max ${PanoramaImage.MAX_INPUT_SIDE} px a side)")

        val rawSurface = CosmeticTextureCache.fromBufferedImage(decoded)
        val storedSurface = CustomCapeCrop.downscale(rawSurface, CustomCapeCrop.MAX_STORED_SIDE)
        val id = "cape_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val cleanName = sanitizeName(rawName)
        val fileName = "$id.png"
        try {
            AtomicFiles.write(rootDir().resolve(fileName)) { out ->
                if (!ImageIO.write(CustomCapeCrop.toBufferedImage(storedSurface), "PNG", out)) throw java.io.IOException("no PNG writer")
            }
        } catch (error: java.io.IOException) {
            note("CUSTOM_CAPE IMPORT_FAILED write ${error.javaClass.simpleName}")
            return ImportResult(null, "Could not save the image: ${error.message}")
        }
        val entry = Entry(id, cleanName, fileName, CustomCapeCrop.Transform.DEFAULT)
        entries.add(entry)
        sourceCache[id] = storedSurface
        activeId = id
        rebakeActive()
        saveToDisk()
        note("CUSTOM_CAPE IMPORT count=${entries.size} size=${storedSurface.width}x${storedSurface.height}")
        return ImportResult(entry, null)
    }

    /** Imports an image file from disk (synchronous, for tests or off-thread callers). */
    @JvmStatic
    fun importFile(path: Path): ImportResult {
        if (!Files.isRegularFile(path)) return ImportResult(null, "File not found")
        val size = runCatching { Files.size(path) }.getOrDefault(-1L)
        if (size <= 0L || size > MAX_IMPORT_BYTES) return ImportResult(null, "File exceeds 10 MB limit")
        val bytes = try {
            Files.readAllBytes(path)
        } catch (e: Exception) {
            return ImportResult(null, e.message ?: "Could not read file")
        }
        return importBytes(bytes, path.fileName?.toString() ?: "Custom Cape")
    }

    @JvmStatic
    fun select(id: String): Boolean {
        ensureLoaded()
        if (entries.none { it.id == id }) return false
        activeId = id
        rebakeActive()
        saveToDisk()
        note("CUSTOM_CAPE SELECT count=${entries.size}")
        return true
    }

    @JvmStatic
    fun updateTransform(id: String, transform: CustomCapeCrop.Transform, save: Boolean = true): Boolean {
        ensureLoaded()
        val entry = entries.firstOrNull { it.id == id } ?: return false
        entry.transform = transform.clamped()
        if (active()?.id == id) rebakeActive()
        if (save) saveToDisk()
        return true
    }

    @JvmStatic
    fun rename(id: String, newName: String): Boolean {
        ensureLoaded()
        val entry = entries.firstOrNull { it.id == id } ?: return false
        entry.name = sanitizeName(newName)
        saveToDisk()
        return true
    }

    @JvmStatic
    fun delete(id: String): Boolean {
        ensureLoaded()
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val removed = entries.removeAt(idx)
        sourceCache.remove(id)
        runCatching { Files.deleteIfExists(rootDir().resolve(removed.file)) }
        if (activeId == id) activeId = entries.firstOrNull()?.id
        rebakeActive()
        saveToDisk()
        note("CUSTOM_CAPE DELETE count=${entries.size}")
        return true
    }

    // ---- Async OS file dialog & clipboard import (callbacks run on MC client thread) ------------

    fun pickFileAsync(cb: (Entry?, String?) -> Unit) = worker.execute {
        val picked = try {
            MemoryStack.stackPush().use { stack ->
                val patterns = stack.mallocPointer(5)
                patterns.put(stack.UTF8("*.png"))
                patterns.put(stack.UTF8("*.jpg"))
                patterns.put(stack.UTF8("*.jpeg"))
                patterns.put(stack.UTF8("*.bmp"))
                patterns.put(stack.UTF8("*.gif"))
                patterns.flip()
                TinyFileDialogs.tinyfd_openFileDialog("Select Custom Cape Image", null, patterns, "Image files (*.png, *.jpg, *.bmp, *.gif)", false)
            }
        } catch (_: Throwable) {
            null
        }
        if (picked == null) {
            onClient { cb(null, null) }
            return@execute
        }
        val path = Path.of(picked)
        val bytes = try {
            if (Files.size(path) > MAX_IMPORT_BYTES) {
                onClient { cb(null, "Image is over 10 MB") }
                return@execute
            }
            Files.readAllBytes(path)
        } catch (e: Exception) {
            onClient { cb(null, "Could not read image: ${e.javaClass.simpleName}") }
            return@execute
        }
        val name = path.fileName?.toString() ?: "Custom Cape"
        onClient {
            val res = importBytes(bytes, name)
            cb(res.entry, res.error)
        }
    }

    fun importFileAsync(path: Path, cb: (Entry?, String?) -> Unit) = worker.execute {
        val bytes = try {
            if (!Files.isRegularFile(path)) {
                onClient { cb(null, "Not a regular file") }
                return@execute
            }
            if (Files.size(path) > MAX_IMPORT_BYTES) {
                onClient { cb(null, "Image is over 10 MB") }
                return@execute
            }
            Files.readAllBytes(path)
        } catch (e: Exception) {
            onClient { cb(null, "Could not read image: ${e.javaClass.simpleName}") }
            return@execute
        }
        val name = path.fileName?.toString() ?: "Custom Cape"
        onClient {
            val res = importBytes(bytes, name)
            cb(res.entry, res.error)
        }
    }

    fun importClipboardAsync(cb: (Entry?, String?) -> Unit) = worker.execute {
        val raw = try {
            readAwtClipboard()
        } catch (_: Throwable) {
            null
        } ?: try {
            readWindowsClipboard()
        } catch (_: Throwable) {
            null
        }
        if (raw == null) {
            onClient { cb(null, "No image found in clipboard") }
            return@execute
        }
        onClient {
            val res = importBytes(raw.first, raw.second)
            cb(res.entry, res.error)
        }
    }

    private fun readAwtClipboard(): Pair<ByteArray, String>? {
        val clip = Toolkit.getDefaultToolkit().systemClipboard
        if (clip.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
            @Suppress("UNCHECKED_CAST")
            val files = clip.getData(DataFlavor.javaFileListFlavor) as List<File>
            val file = files.firstOrNull() ?: return null
            val p = file.toPath()
            if (Files.size(p) > MAX_IMPORT_BYTES) return null
            return Files.readAllBytes(p) to (p.fileName?.toString() ?: "Clipboard Cape")
        }
        if (clip.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
            val img = clip.getData(DataFlavor.imageFlavor) as java.awt.Image
            val buffered = img as? BufferedImage ?: BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB).also {
                val g = it.createGraphics()
                g.drawImage(img, 0, 0, null)
                g.dispose()
            }
            val baos = java.io.ByteArrayOutputStream()
            ImageIO.write(buffered, "PNG", baos)
            return baos.toByteArray() to "Clipboard Cape"
        }
        return null
    }

    private fun readWindowsClipboard(): Pair<ByteArray, String>? {
        if (!Platform.isWindows()) return null
        val temp = Files.createTempFile("geileraddons-cape-clip", ".png")
        try {
            val script = "\$ProgressPreference='SilentlyContinue'\nAdd-Type -AssemblyName System.Windows.Forms,System.Drawing\n" +
                "\$f=[System.Windows.Forms.Clipboard]::GetFileDropList(); if(\$f.Count -gt 0){'FILE:'+\$f[0]; exit}\n" +
                "\$i=[System.Windows.Forms.Clipboard]::GetImage(); if(\$i){\$i.Save('${temp.toString().replace("'", "''")}'," +
                "[System.Drawing.Imaging.ImageFormat]::Png); 'IMG'}"
            val encoded = Base64.getEncoder().encodeToString(script.toByteArray(StandardCharsets.UTF_16LE))
            val proc = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-STA", "-EncodedCommand", encoded)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            proc.outputStream.close()
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return null
            }
            val answer = proc.inputStream.readAllBytes().toString(Charsets.UTF_8)
                .lineSequence().map { it.trim() }.firstOrNull { it == "IMG" || it.startsWith("FILE:") } ?: return null
            return if (answer == "IMG") {
                if (Files.size(temp) > 0) Files.readAllBytes(temp) to "Clipboard Cape" else null
            } else {
                val p = Path.of(answer.removePrefix("FILE:"))
                if (Files.isRegularFile(p) && Files.size(p) <= MAX_IMPORT_BYTES) Files.readAllBytes(p) to (p.fileName?.toString() ?: "Clipboard Cape")
                else null
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun onClient(action: () -> Unit) {
        val mc = runCatching { Minecraft.getInstance() }.getOrNull()
        if (mc != null) mc.execute(action) else action()
    }

    // ---- persistence & baking -------------------------------------------------------------------

    private fun rebakeActive() {
        generation++
        val cur = active()
        if (cur == null) {
            activeBaked = null
            return
        }
        val src = sourceOf(cur.id)
        activeBaked = if (src != null) CustomCapeCrop.bake(src, cur.transform, version = generation) else null
    }

    private fun loadFromDisk() {
        entries.clear()
        sourceCache.clear()
        activeId = null
        activeBaked = null
        val file = rootDir().resolve(LIBRARY_FILE)
        if (!Files.isRegularFile(file)) return
        try {
            val root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
            if (!root.isJsonObject) return
            val obj = root.asJsonObject
            activeId = obj.get("activeId")?.takeIf { it.isJsonPrimitive }?.asString
            val arr = obj.getAsJsonArray("capes") ?: return
            for (el in arr) {
                if (entries.size >= MAX_CAPES) break
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                val id = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: "Custom Cape"
                val imgFile = o.get("file")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                // Reject path traversal outside the capes folder.
                if (imgFile.contains('/') || imgFile.contains('\\') || imgFile.contains("..")) continue
                if (!Files.isRegularFile(rootDir().resolve(imgFile))) continue
                val transform = CustomCapeCrop.Transform(
                    offsetX = o.get("offsetX")?.takeIf { it.isJsonPrimitive }?.asFloat ?: 0f,
                    offsetY = o.get("offsetY")?.takeIf { it.isJsonPrimitive }?.asFloat ?: 0f,
                    zoom = o.get("zoom")?.takeIf { it.isJsonPrimitive }?.asFloat ?: 1f,
                    flipX = o.get("flipX")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                    fitMode = CustomCapeCrop.FitMode.byId(o.get("fitMode")?.takeIf { it.isJsonPrimitive }?.asString),
                    innerStyle = CustomCapeCrop.InnerStyle.byId(o.get("innerStyle")?.takeIf { it.isJsonPrimitive }?.asString),
                ).clamped()
                entries.add(Entry(id, sanitizeName(name), imgFile, transform))
            }
            if (activeId == null || entries.none { it.id == activeId }) {
                activeId = entries.firstOrNull()?.id
            }
            rebakeActive()
            note("CUSTOM_CAPE LOAD count=${entries.size}")
        } catch (error: Exception) {
            note("CUSTOM_CAPE LOAD_ERROR ${error.javaClass.simpleName}")
        }
    }

    @JvmStatic
    fun saveToDisk() {
        ensureLoaded()
        val dir = rootDir()
        runCatching {
            Files.createDirectories(dir)
            val root = JsonObject()
            activeId?.let { root.addProperty("activeId", it) }
            val arr = JsonArray()
            for (e in entries) {
                val o = JsonObject()
                o.addProperty("id", e.id)
                o.addProperty("name", e.name)
                o.addProperty("file", e.file)
                o.addProperty("offsetX", e.transform.offsetX)
                o.addProperty("offsetY", e.transform.offsetY)
                o.addProperty("zoom", e.transform.zoom)
                o.addProperty("flipX", e.transform.flipX)
                o.addProperty("fitMode", e.transform.fitMode.id)
                o.addProperty("innerStyle", e.transform.innerStyle.id)
                arr.add(o)
            }
            root.add("capes", arr)
            AtomicFiles.writeString(dir.resolve(LIBRARY_FILE), gson.toJson(root))
        }.onFailure { note("CUSTOM_CAPE SAVE_ERROR ${it.javaClass.simpleName}") }
    }

    private fun sanitizeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        val cleaned = base.trim().replace(Regex("[^\\w\\- ]"), "").take(28).trim()
        return cleaned.ifEmpty { "Custom Cape" }
    }

    private fun note(line: String) {
        if (rootOverride != null) return
        runCatching { CosmeticsModule.INSTANCE.note(line) }
    }
}
