package geiler.addons.client.cosmetics

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier

/**
 * Render-thread GPU texture resolver for [TexturedMesh] placements.
 * - Single-layer bundled PNGs (`FULL_COLOR`, `FULL_TINTABLE`, `TINT_C0`, `TINT_C1`, `CHROMA`) bind their static
 *   resource [Identifier] directly with zero dynamic allocation.
 * - Dual-channel composited cosmetics (`COMPOSITE_DUAL`) and runtime custom capes (`CUSTOM_CAPE`) upload their
 *   [CosmeticTextureCache.PixelSurface] to a bounded LRU of [DynamicTexture]s, releasing evicted entries cleanly.
 */
object CosmeticGpuTextures {
    const val MAX_GPU_TEXTURES = 48

    private data class DynamicKey(val key: String, val color: Int, val color2: Int)

    private class Entry(val id: Identifier, val texture: DynamicTexture, var version: Long)

    private var serial = 0
    private var uploads = 0

    private val dynamicCache = object : LinkedHashMap<DynamicKey, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DynamicKey, Entry>?): Boolean {
            if (size <= MAX_GPU_TEXTURES) return false
            eldest?.value?.let { release(it) }
            return true
        }
    }

    private val PLACEHOLDER = Identifier.fromNamespaceAndPath("geileraddons", "textures/cosmetics/capes/custom_placeholder.png")
    private val staticIds = HashMap<String, Identifier>()

    /** Resolves a renderable texture [Identifier] for [placement]'s [TexturedMesh]. Render thread only. */
    fun resolve(placement: CosmeticRig.Placement): Identifier {
        val mesh = placement.textured ?: return PLACEHOLDER
        return when (mesh.tintMode) {
            TexturedMesh.TintMode.COMPOSITE_DUAL -> {
                val c0 = placement.color and 0xFFFFFF
                val c1 = placement.color2 and 0xFFFFFF
                val key = DynamicKey(mesh.textureKey, c0, c1)
                val existing = dynamicCache[key]
                if (existing != null) return existing.id
                val surface = CosmeticTextureCache.compositeDual(mesh.textureKey, c0, c1) ?: return PLACEHOLDER
                upload(key, surface)
            }
            TexturedMesh.TintMode.CUSTOM_CAPE -> {
                val surface = CosmeticTextureCache.resolve(mesh, placement.color, placement.color2) ?: return PLACEHOLDER
                val key = DynamicKey(mesh.textureKey, 0, 0)
                val existing = dynamicCache[key]
                if (existing != null && existing.version == surface.version &&
                    existing.texture.pixels?.width == surface.width && existing.texture.pixels?.height == surface.height
                ) {
                    return existing.id
                }
                if (existing != null) {
                    if (existing.texture.pixels?.width == surface.width && existing.texture.pixels?.height == surface.height) {
                        copyInto(existing.texture, surface)
                        existing.version = surface.version
                        uploads++
                        return existing.id
                    }
                    dynamicCache.remove(key)
                    release(existing)
                }
                upload(key, surface)
            }
            else -> staticIds.computeIfAbsent(mesh.textureKey) {
                Identifier.fromNamespaceAndPath("geileraddons", "textures/cosmetics/$it.png")
            }
        }
    }

    fun cachedCount(): Int = dynamicCache.size

    fun drainUploads(): Int {
        val count = uploads
        uploads = 0
        return count
    }

    private fun upload(key: DynamicKey, surface: CosmeticTextureCache.PixelSurface): Identifier {
        val mc = Minecraft.getInstance()
        val id = Identifier.fromNamespaceAndPath("geileraddons", "cosmetics/dyn_${serial++}")
        val image = NativeImage(surface.width, surface.height, true)
        val texture = DynamicTexture({ "GeilerAddons cosmetic ${key.key}" }, image)
        copyInto(texture, surface)
        mc.textureManager.register(id, texture)
        val entry = Entry(id, texture, surface.version)
        dynamicCache[key] = entry
        uploads++
        return id
    }

    private fun copyInto(texture: DynamicTexture, surface: CosmeticTextureCache.PixelSurface) {
        val image = texture.pixels ?: return
        val w = surface.width
        val h = surface.height
        val px = surface.argb
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                image.setPixel(x, y, px[row + x])
            }
        }
        texture.upload()
    }

    private fun release(entry: Entry) {
        runCatching { Minecraft.getInstance().textureManager.release(entry.id) }
    }
}
