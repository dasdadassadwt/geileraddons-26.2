package geiler.addons.client.cosmetics

import java.awt.image.BufferedImage
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-JVM framing and resampling math for user-uploaded custom capes.
 * Takes any source image ([CosmeticTextureCache.PixelSurface]) plus a [Transform] (pan, zoom, fit/fill, flip,
 * inner lining) and produces a crisp 10:16 ([OUT_WIDTH] x [OUT_HEIGHT]) cape texture with bilinear sampling.
 */
object CustomCapeCrop {
    const val OUT_WIDTH = 200
    const val OUT_HEIGHT = 320
    const val MAX_STORED_SIDE = 512
    const val MIN_ZOOM = 0.25f
    const val MAX_ZOOM = 4.0f
    const val MAX_OFFSET = 2.0f

    enum class FitMode(val id: String, val label: String) {
        FILL("fill", "Fill"),
        FIT("fit", "Fit"),
        ;

        companion object {
            @JvmStatic
            fun byId(id: String?): FitMode = entries.firstOrNull { it.id == id } ?: FILL
        }
    }

    enum class InnerStyle(val id: String, val label: String) {
        DARKENED_MIRROR("dark_mirror", "Dark Mirror"),
        SOLID_EDGE("solid_edge", "Edge Color"),
        SOLID_DARK("solid_dark", "Charcoal"),
        ;

        fun next(): InnerStyle = entries[(ordinal + 1) % entries.size]

        companion object {
            @JvmStatic
            fun byId(id: String?): InnerStyle = entries.firstOrNull { it.id == id } ?: DARKENED_MIRROR
        }
    }

    /** Framing parameters saved per custom cape in `library.json`. */
    @JvmRecord
    data class Transform(
        val offsetX: Float = 0f,
        val offsetY: Float = 0f,
        val zoom: Float = 1f,
        val flipX: Boolean = false,
        val fitMode: FitMode = FitMode.FILL,
        val innerStyle: InnerStyle = InnerStyle.DARKENED_MIRROR,
    ) {
        fun clamped(): Transform = Transform(
            offsetX.coerceIn(-MAX_OFFSET, MAX_OFFSET),
            offsetY.coerceIn(-MAX_OFFSET, MAX_OFFSET),
            zoom.coerceIn(MIN_ZOOM, MAX_ZOOM),
            flipX,
            fitMode,
            innerStyle,
        )

        companion object {
            @JvmField
            val DEFAULT = Transform()
        }
    }

    /**
     * Bakes [source] into a `outW x outH` (default 200x320, exact 10:16) cape texture using [transform].
     *
     * Coordinate model:
     * - Output canvas normalized center is (0, 0), spanning [-0.5, +0.5] in X and Y.
     * - Base scale maps the source image to either cover (`FILL`) or fit inside (`FIT`) the 10:16 frame at `zoom = 1`.
     * - Positive `offsetX` shifts the image right on the cape; positive `offsetY` shifts it down.
     * - Pixels outside the source bounds (e.g. in `FIT` mode or when zoomed out) fill with the sampled border color.
     * - The result is `outW x 2*outH`: rows `[0, outH)` are the outer face, rows `[outH, 2*outH)` the inner lining
     *   drawn per [InnerStyle] (see [withLining]); [TexturedMesh.capeBox] with `stackedLining` maps the halves.
     */
    @JvmStatic
    @JvmOverloads
    fun bake(
        source: CosmeticTextureCache.PixelSurface,
        transform: Transform,
        outW: Int = OUT_WIDTH,
        outH: Int = OUT_HEIGHT,
        version: Long = 0L,
    ): CosmeticTextureCache.PixelSurface {
        val t = transform.clamped()
        val sw = source.width.toFloat().coerceAtLeast(1f)
        val sh = source.height.toFloat().coerceAtLeast(1f)
        val srcAspect = sw / sh
        val dstAspect = outW.toFloat() / outH.toFloat() // 0.625 (10:16)

        // How many source-UV units span the output width and height at zoom = 1.
        val baseSpanU: Float
        val baseSpanV: Float
        if (t.fitMode == FitMode.FILL) {
            if (srcAspect > dstAspect) {
                // Wider than cape: full height, crop width
                baseSpanV = 1f
                baseSpanU = dstAspect / srcAspect
            } else {
                // Taller than cape: full width, crop height
                baseSpanU = 1f
                baseSpanV = srcAspect / dstAspect
            }
        } else {
            if (srcAspect > dstAspect) {
                // Wider than cape: full width, letterbox height
                baseSpanU = 1f
                baseSpanV = srcAspect / dstAspect
            } else {
                // Taller than cape: full height, pillarbox width
                baseSpanV = 1f
                baseSpanU = dstAspect / srcAspect
            }
        }

        val spanU = baseSpanU / t.zoom
        val spanV = baseSpanV / t.zoom
        val bgRgb = sampleEdgeColor(source)
        val bgArgb = (0xFF shl 24) or (bgRgb and 0xFFFFFF)

        val out = IntArray(outW * outH)
        for (y in 0 until outH) {
            val ny = (y + 0.5f) / outH - 0.5f // [-0.5, +0.5]
            val v = 0.5f + (ny - t.offsetY * 0.5f) * spanV
            val row = y * outW
            for (x in 0 until outW) {
                var nx = (x + 0.5f) / outW - 0.5f
                if (t.flipX) nx = -nx
                val u = 0.5f + (nx - (if (t.flipX) -t.offsetX else t.offsetX) * 0.5f) * spanU
                if (u < 0f || u > 1f || v < 0f || v > 1f) {
                    out[row + x] = bgArgb
                } else {
                    val sample = source.sampleBilinear(u, v)
                    val a = sample ushr 24
                    out[row + x] = if (a >= 254) {
                        (0xFF shl 24) or (sample and 0xFFFFFF)
                    } else if (a == 0) {
                        bgArgb
                    } else {
                        val inv = 255 - a
                        val r = ((sample shr 16 and 0xFF) * a + (bgRgb shr 16 and 0xFF) * inv) / 255
                        val g = ((sample shr 8 and 0xFF) * a + (bgRgb shr 8 and 0xFF) * inv) / 255
                        val b = ((sample and 0xFF) * a + (bgRgb and 0xFF) * inv) / 255
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
        }
        return withLining(CosmeticTextureCache.PixelSurface(outW, outH, out, version), t.innerStyle, bgRgb)
    }

    /**
     * Stacks the inner lining under [outer]: `DARKENED_MIRROR` repeats the artwork at 55 % brightness (the cape's
     * inner quad already mirrors its UVs), `SOLID_EDGE` fills with [edgeRgb], `SOLID_DARK` with charcoal.
     */
    @JvmStatic
    @JvmOverloads
    fun withLining(outer: CosmeticTextureCache.PixelSurface, style: InnerStyle, edgeRgb: Int = sampleEdgeColor(outer)): CosmeticTextureCache.PixelSurface {
        val size = outer.width * outer.height
        val out = outer.argb.copyOf(size * 2)
        for (i in 0 until size) {
            val src = outer.argb[i]
            out[size + i] = when (style) {
                InnerStyle.DARKENED_MIRROR -> (src and 0xFF000000.toInt()) or
                    (((src shr 16 and 0xFF) * 55 / 100) shl 16) or (((src shr 8 and 0xFF) * 55 / 100) shl 8) or ((src and 0xFF) * 55 / 100)
                InnerStyle.SOLID_EDGE -> (0xFF shl 24) or (edgeRgb and 0xFFFFFF)
                InnerStyle.SOLID_DARK -> (0xFF shl 24) or CHARCOAL
            }
        }
        return CosmeticTextureCache.PixelSurface(outer.width, outer.height * 2, out, outer.version)
    }

    private const val CHARCOAL = 0x1A1C24

    /** Average opaque border pixel RGB (used to pad letterboxed areas and `SOLID_EDGE` lining). */
    @JvmStatic
    fun sampleEdgeColor(source: CosmeticTextureCache.PixelSurface): Int {
        val w = source.width
        val h = source.height
        val px = source.argb
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L
        fun acc(argb: Int) {
            if ((argb ushr 24) < 32) return
            r += (argb shr 16) and 0xFF
            g += (argb shr 8) and 0xFF
            b += argb and 0xFF
            count++
        }
        for (x in 0 until w) {
            acc(px[x])
            acc(px[(h - 1) * w + x])
        }
        for (y in 1 until h - 1) {
            acc(px[y * w])
            acc(px[y * w + (w - 1)])
        }
        if (count == 0L) return CHARCOAL
        return (((r / count).toInt() and 0xFF) shl 16) or
            (((g / count).toInt() and 0xFF) shl 8) or
            ((b / count).toInt() and 0xFF)
    }

    /** Downscales oversized uploaded images so stored files stay compact (<= [maxSide] per edge). */
    @JvmStatic
    @JvmOverloads
    fun downscale(source: CosmeticTextureCache.PixelSurface, maxSide: Int = MAX_STORED_SIDE): CosmeticTextureCache.PixelSurface {
        val longest = max(source.width, source.height)
        if (longest <= maxSide) return source
        val scale = maxSide.toFloat() / longest.toFloat()
        val nw = max(1, (source.width * scale).roundToInt())
        val nh = max(1, (source.height * scale).roundToInt())
        val out = IntArray(nw * nh)
        for (y in 0 until nh) {
            val v = (y + 0.5f) / nh
            val row = y * nw
            for (x in 0 until nw) {
                val u = (x + 0.5f) / nw
                out[row + x] = source.sampleBilinear(u, v)
            }
        }
        return CosmeticTextureCache.PixelSurface(nw, nh, out, source.version)
    }

    @JvmStatic
    fun toBufferedImage(surface: CosmeticTextureCache.PixelSurface): BufferedImage {
        val img = BufferedImage(surface.width, surface.height, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, surface.width, surface.height, surface.argb, 0, surface.width)
        return img
    }
}
