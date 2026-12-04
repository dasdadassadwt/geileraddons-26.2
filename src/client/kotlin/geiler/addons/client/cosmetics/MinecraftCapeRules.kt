package geiler.addons.client.cosmetics

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.awt.image.BufferedImage

/** Pure rules for Minecraft's own capes: the profile service's answer and the cape texture layout. */
object MinecraftCapeRules {
    const val KEY_PREFIX = "mojang_cape:"

    class OwnedCape(val id: String, val alias: String, val url: String, val active: Boolean)

    /** The capes of a `/minecraft/profile` answer, or null when the text is not such an answer. */
    @JvmStatic
    fun parseProfile(json: String): List<OwnedCape>? = try {
        JsonParser.parseString(json).asJsonObject.getAsJsonArray("capes")?.mapNotNull { element ->
            val cape = element as? JsonObject ?: return@mapNotNull null
            val id = cape.get("id")?.asString ?: return@mapNotNull null
            OwnedCape(
                id, cape.get("alias")?.asString ?: "", cape.get("url")?.asString ?: "",
                cape.get("state")?.asString == "ACTIVE",
            )
        }
    } catch (_: RuntimeException) {
        null
    }

    /** The owned cape that [style] stands for: same texture id, else same alias. */
    @JvmStatic
    fun find(owned: List<OwnedCape>, style: CosmeticStyle): OwnedCape? {
        val hash = style.textureHash ?: return null
        return owned.firstOrNull { it.url.substringAfterLast('/') == hash }
            ?: owned.firstOrNull { style.capeAlias.isNotEmpty() && it.alias.equals(style.capeAlias, ignoreCase = true) }
    }

    @JvmStatic
    fun equipBody(capeId: String): String = JsonObject().apply { addProperty("capeId", capeId) }.toString()

    /**
     * Cuts a cape texture (64x32 layout, any whole multiple, or the old 22x17) into the stacked layout of
     * [TexturedMesh.capeBox]: the outer 10x16 face on top of the inner one. Null for any other size.
     */
    @JvmStatic
    fun surface(image: BufferedImage): CosmeticTextureCache.PixelSurface? {
        val w = image.width
        val h = image.height
        val scale = when {
            w % 64 == 0 && h * 2 == w -> w / 64
            w % 22 == 0 && h * 22 == w * 17 -> w / 22
            else -> return null
        }
        if (scale < 1) return null
        val faceW = 10 * scale
        val faceH = 16 * scale
        val argb = IntArray(faceW * faceH * 2)
        image.getRGB(scale, scale, faceW, faceH, argb, 0, faceW)
        image.getRGB(12 * scale, scale, faceW, faceH, argb, faceW * faceH, faceW)
        return CosmeticTextureCache.PixelSurface(faceW, faceH * 2, argb, 1L)
    }
}
