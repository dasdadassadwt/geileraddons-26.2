package geiler.addons.client.net

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * Downloaded images as GUI textures, at most [maxTextures] kept (oldest released first). JPEG and other formats the
 * game's PNG-only `NativeImage.read` cannot decode go through ImageIO and are copied pixel by pixel, scaled so the long
 * side is at most [maxSide] (or to exactly [maxSide]² when [square]). Loads run off-thread; textures are registered on
 * the client thread, and every public call is for the client thread.
 */
class RemoteImageCache(
    private val name: String,
    private val maxSide: Int,
    private val maxTextures: Int,
    private val square: Boolean,
    private val maxBytes: Int = 4_000_000,
    /** Drop alpha (covers and thumbnails are drawn on a solid card). */
    private val opaque: Boolean = false,
    /** Parallel downloads, so one slow image does not hold up the rest. */
    threads: Int = 4,
) {
    class Image(val id: Identifier, val width: Int, val height: Int)

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build() }
    private val worker = Executors.newFixedThreadPool(threads) { Thread(it, "geileraddons-$name").also { t -> t.isDaemon = true } }
    private val failedKeys = LinkedHashSet<String>()
    private val textures = LinkedHashMap<String, Image>()
    private val pending = HashSet<String>()
    private var serial = 0

    /** Images that could not be downloaded or decoded; for diagnostics. */
    var failures = 0
        private set

    val loaded: Int get() = textures.size

    /** True once [key] could not be downloaded or decoded (it is not retried). */
    fun failed(key: String): Boolean = key in failedKeys

    /** The texture for [key] if loaded; otherwise starts loading it from [url] and returns null. */
    fun fromUrl(key: String, url: String): Image? = textures[key] ?: run {
        if (pending.add(key)) worker.execute {
            val bytes = try {
                val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build()
                val response = BoundedHttpBodyReader.send(http, request, maxBytes, Duration.ofSeconds(20))
                if (response.statusCode() == 200) response.body() else null
            } catch (_: Exception) {
                null
            }
            publish(key, bytes)
        }
        null
    }

    /** Same for raw image bytes. */
    fun fromBytes(key: String, bytes: ByteArray): Image? = textures[key] ?: run {
        if (pending.add(key)) worker.execute { publish(key, bytes) }
        null
    }

    /** Same for a local file (read off-thread). */
    fun fromFile(key: String, path: java.nio.file.Path): Image? = textures[key] ?: run {
        if (pending.add(key)) worker.execute {
            publish(key, try { java.nio.file.Files.readAllBytes(path).takeIf { it.size <= maxBytes * 4 } } catch (_: Exception) { null })
        }
        null
    }

    private fun publish(key: String, bytes: ByteArray?) {
        val image = bytes?.let { decode(it) }
        Minecraft.getInstance().execute {
            // A failed key stays pending, so a broken image is not fetched and decoded again every frame.
            if (image == null) {
                failures++
                // Bounded: the oldest failure is forgotten (and may be retried) once 2,000 are kept, so `pending` cannot
                // grow without limit (S32-20).
                if (failedKeys.size >= 2_000) {
                    val oldest = failedKeys.iterator().next()
                    failedKeys.remove(oldest)
                    pending.remove(oldest)
                }
                failedKeys.add(key)
                return@execute
            }
            pending.remove(key)
            val id = GeilerAddons.id("$name/${Integer.toHexString(key.hashCode())}_${serial++}")
            Minecraft.getInstance().textureManager.register(id, DynamicTexture({ "GeilerAddons $name" }, image))
            textures[key] = Image(id, image.width, image.height)
            while (textures.size > maxTextures) {
                val oldest = textures.keys.first()
                textures.remove(oldest)?.let { Minecraft.getInstance().textureManager.release(it.id) }
            }
        }
    }

    /** Decodes and scales (nearest sample). Null for unreadable data. */
    fun decode(bytes: ByteArray): NativeImage? {
        val source = try { ImageIO.read(ByteArrayInputStream(bytes)) } catch (_: Exception) { null } ?: return null
        if (source.width <= 0 || source.height <= 0) return null
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(source.width, source.height))
        val w = if (square) maxSide else (source.width * scale).toInt().coerceAtLeast(1)
        val h = if (square) maxSide else (source.height * scale).toInt().coerceAtLeast(1)
        val image = NativeImage(w, h, false)
        for (y in 0 until h) for (x in 0 until w) {
            val argb = source.getRGB(x * source.width / w, y * source.height / h)
            image.setPixel(x, y, if (opaque || !source.colorModel.hasAlpha()) argb or (0xFF shl 24) else argb)
        }
        return image
    }
}
