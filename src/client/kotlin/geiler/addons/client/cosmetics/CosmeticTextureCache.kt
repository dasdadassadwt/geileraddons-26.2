package geiler.addons.client.cosmetics

import java.awt.image.BufferedImage
import java.io.InputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-JVM image cache and dual-channel tint compositor for textured cosmetics.
 * Used directly by [CosmeticIconRenderer] (menu cards & offline previews) and as the pixel source
 * for [CosmeticGpuTextures] (in-game DynamicTextures). No Minecraft or GL classes.
 */
object CosmeticTextureCache {
    /** Raw ARGB pixel buffer (`0xAARRGGBB` per pixel, row-major top-to-bottom). */
    class PixelSurface @JvmOverloads constructor(
        @JvmField val width: Int,
        @JvmField val height: Int,
        @JvmField val argb: IntArray,
        @JvmField val version: Long = 0L,
    ) {
        fun sampleBilinear(u: Float, v: Float): Int {
            val cu = u.coerceIn(0f, 1f) * (width - 1)
            val cv = v.coerceIn(0f, 1f) * (height - 1)
            val x0 = cu.toInt().coerceIn(0, width - 1)
            val y0 = cv.toInt().coerceIn(0, height - 1)
            val x1 = min(width - 1, x0 + 1)
            val y1 = min(height - 1, y0 + 1)
            val fx = cu - x0
            val fy = cv - y0

            val p00 = argb[y0 * width + x0]
            val p10 = argb[y0 * width + x1]
            val p01 = argb[y1 * width + x0]
            val p11 = argb[y1 * width + x1]

            val w00 = (1f - fx) * (1f - fy)
            val w10 = fx * (1f - fy)
            val w01 = (1f - fx) * fy
            val w11 = fx * fy

            val a = ((p00 ushr 24) * w00 + (p10 ushr 24) * w10 + (p01 ushr 24) * w01 + (p11 ushr 24) * w11)
            if (a < 1f) return 0
            // Premultiply RGB by alpha when interpolating so transparent borders never bleed dark/white fringes.
            val a00 = (p00 ushr 24) * w00
            val a10 = (p10 ushr 24) * w10
            val a01 = (p01 ushr 24) * w01
            val a11 = (p11 ushr 24) * w11
            val aSum = max(1f, a00 + a10 + a01 + a11)
            val r = (((p00 shr 16 and 0xFF) * a00 + (p10 shr 16 and 0xFF) * a10 +
                (p01 shr 16 and 0xFF) * a01 + (p11 shr 16 and 0xFF) * a11) / aSum).toInt().coerceIn(0, 255)
            val g = (((p00 shr 8 and 0xFF) * a00 + (p10 shr 8 and 0xFF) * a10 +
                (p01 shr 8 and 0xFF) * a01 + (p11 shr 8 and 0xFF) * a11) / aSum).toInt().coerceIn(0, 255)
            val b = (((p00 and 0xFF) * a00 + (p10 and 0xFF) * a10 +
                (p01 and 0xFF) * a01 + (p11 and 0xFF) * a11) / aSum).toInt().coerceIn(0, 255)
            return (a.toInt().coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private const val RESOURCE_PREFIX = "/assets/geileraddons/textures/cosmetics/"
    const val MAX_COMPOSITE_CACHE = 64

    private val rawCache = HashMap<String, PixelSurface?>()

    private data class CompositeKey(val key: String, val color: Int, val color2: Int)

    private val compositeCache = object : LinkedHashMap<CompositeKey, PixelSurface>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CompositeKey, PixelSurface>?): Boolean =
            size > MAX_COMPOSITE_CACHE
    }

    /** Optional hook supplied by [CustomCapeStore] for `"custom_cape:..."` keys. */
    @Volatile
    var customCapeProvider: ((String) -> PixelSurface?)? = null

    /** Hook supplied by [MinecraftCapes] for `"mojang_cape:..."` keys. */
    @Volatile
    var minecraftCapeProvider: ((String) -> PixelSurface?)? = null

    @JvmStatic
    fun loadRaw(textureKey: String): PixelSurface? = synchronized(rawCache) {
        if (rawCache.containsKey(textureKey)) return rawCache[textureKey]
        val loaded = readResource("$RESOURCE_PREFIX$textureKey.png")
        rawCache[textureKey] = loaded
        loaded
    }

    @JvmStatic
    fun exists(textureKey: String): Boolean = loadRaw(textureKey) != null

    // The custom cape mesh samples a stacked (outer over lining) texture, so the placeholder needs the same layout.
    private val stackedPlaceholder by lazy {
        loadRaw("capes/custom_placeholder")?.let { CustomCapeCrop.withLining(it, CustomCapeCrop.InnerStyle.DARKENED_MIRROR) }
    }

    private fun stackedPlaceholder(): PixelSurface? = stackedPlaceholder

    /**
     * Resolves the pixel surface for a [TexturedMesh] and its colors.
     * - `COMPOSITE_DUAL` composites `<key>_c1` (under) + `<key>_c0` + optional `<key>_fixed` (over).
     * - `CUSTOM_CAPE` fetches the active custom cape surface or falls back to `capes/custom_placeholder`.
     * - All other modes return the raw bundled PNG directly.
     */
    @JvmStatic
    fun resolve(mesh: TexturedMesh, color: Int, color2: Int): PixelSurface? = when (mesh.tintMode) {
        TexturedMesh.TintMode.COMPOSITE_DUAL -> compositeDual(mesh.textureKey, color and 0xFFFFFF, color2 and 0xFFFFFF)
        TexturedMesh.TintMode.CUSTOM_CAPE ->
            (if (mesh.textureKey.startsWith(MinecraftCapeRules.KEY_PREFIX)) minecraftCapeProvider else customCapeProvider)
                ?.invoke(mesh.textureKey) ?: stackedPlaceholder()
        else -> loadRaw(mesh.textureKey)
    }

    @JvmStatic
    fun compositeDual(baseKey: String, color: Int, color2: Int): PixelSurface? {
        val cacheKey = CompositeKey(baseKey, color and 0xFFFFFF, color2 and 0xFFFFFF)
        synchronized(compositeCache) {
            compositeCache[cacheKey]?.let { return it }
        }
        val c0 = loadRaw("${baseKey}_c0")
        val c1 = loadRaw("${baseKey}_c1")
        val fixed = loadRaw("${baseKey}_fixed")
        val ref = c0 ?: c1 ?: fixed ?: return null
        val w = ref.width
        val h = ref.height
        val out = IntArray(w * h)

        // Layer order: c1 (membrane / dark base) -> c0 (ribs / main armor / plaid) -> fixed (gold / lace / claws).
        // Exception: capes where c0 is base fabric (dragon_cloak, royal) have c0 opaque & c1 as overlay;
        // detect cleanly by checking whether c0 has higher opaque coverage than c1 at corners.
        val c0Under = c0 != null && c1 != null && cornerAlpha(c0) > cornerAlpha(c1) + 100
        if (c0Under) {
            blendTinted(out, c0!!, color)
            blendTinted(out, c1!!, color2)
        } else {
            if (c1 != null) blendTinted(out, c1, color2)
            if (c0 != null) blendTinted(out, c0, color)
        }
        if (fixed != null) blendRaw(out, fixed)

        val surface = PixelSurface(w, h, out)
        synchronized(compositeCache) {
            compositeCache[cacheKey] = surface
        }
        return surface
    }

    @JvmStatic
    fun compositeCacheSize(): Int = synchronized(compositeCache) { compositeCache.size }

    private fun cornerAlpha(surface: PixelSurface): Int {
        val w = surface.width
        val h = surface.height
        val a0 = surface.argb[0] ushr 24
        val a1 = surface.argb[w - 1] ushr 24
        val a2 = surface.argb[(h - 1) * w] ushr 24
        val a3 = surface.argb[h * w - 1] ushr 24
        return (a0 + a1 + a2 + a3) / 4
    }

    private fun blendTinted(dst: IntArray, src: PixelSurface, rgb: Int) {
        val tr = (rgb shr 16) and 0xFF
        val tg = (rgb shr 8) and 0xFF
        val tb = rgb and 0xFF
        val sp = src.argb
        val n = min(dst.size, sp.size)
        for (i in 0 until n) {
            val s = sp[i]
            val sa = s ushr 24
            if (sa == 0) continue
            // Greyscale luminance is in the green channel (R==G==B).
            val lum = (s shr 8) and 0xFF
            val sr = (tr * lum + 127) / 255
            val sg = (tg * lum + 127) / 255
            val sb = (tb * lum + 127) / 255
            dst[i] = alphaOver(dst[i], (sa shl 24) or (sr shl 16) or (sg shl 8) or sb)
        }
    }

    private fun blendRaw(dst: IntArray, src: PixelSurface) {
        val sp = src.argb
        val n = min(dst.size, sp.size)
        for (i in 0 until n) {
            val s = sp[i]
            if ((s ushr 24) != 0) dst[i] = alphaOver(dst[i], s)
        }
    }

    private fun alphaOver(below: Int, above: Int): Int {
        val sa = above ushr 24
        if (sa == 0) return below
        if (sa == 255 || (below ushr 24) == 0) return above
        val da = below ushr 24
        val inv = 255 - sa
        val outA = sa + (da * inv + 127) / 255
        if (outA <= 0) return 0
        val r = ((above shr 16 and 0xFF) * sa * 255 + (below shr 16 and 0xFF) * da * inv) / (outA * 255)
        val g = ((above shr 8 and 0xFF) * sa * 255 + (below shr 8 and 0xFF) * da * inv) / (outA * 255)
        val b = ((above and 0xFF) * sa * 255 + (below and 0xFF) * da * inv) / (outA * 255)
        return (outA.coerceIn(0, 255) shl 24) or
            (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or
            b.coerceIn(0, 255)
    }

    private fun readResource(path: String): PixelSurface? {
        val stream: InputStream = CosmeticTextureCache::class.java.getResourceAsStream(path) ?: return null
        return stream.use { input ->
            val img: BufferedImage = ImageIO.read(input) ?: return null
            fromBufferedImage(img)
        }
    }

    @JvmStatic
    fun fromBufferedImage(img: BufferedImage, version: Long = 0L): PixelSurface {
        val w = img.width
        val h = img.height
        val argb = IntArray(w * h)
        img.getRGB(0, 0, w, h, argb, 0, w)
        return PixelSurface(w, h, argb, version)
    }
}
