package geiler.addons.client.utility

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

/**
 * Shared Base64 skull texture reader and bounded decoder cache.
 *
 * Avoids per-frame / per-packet Base64 decoding and regex scans across dungeon, slayer, carnival, and
 * no-render features.
 */
object SkullTextures {
    private const val MAX_CACHE_ENTRIES = 256
    private const val MAX_TEXTURE_PROPERTY_BYTES = 4096
    private const val NEGATIVE = ""

    private val HASH_REGEX = Regex("textures\\.minecraft\\.net/texture/([0-9a-f]{16,})")

    private val decodedCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private val hashCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    /** Returns the first non-null Base64 `textures` property on a player-head stack, or `""`. */
    @JvmStatic
    fun headTexture(stack: ItemStack?): String {
        if (stack == null || !stack.`is`(Items.PLAYER_HEAD)) return ""
        val profile: ResolvableProfile = stack.get(DataComponents.PROFILE) ?: return ""
        for (property in profile.partialProfile().properties().get("textures")) {
            val value = property?.value()
            if (value != null) return value
        }
        return ""
    }

    /** Decodes a Base64 skull `textures` property to UTF-8 JSON, cached by raw string. Returns `null` if invalid. */
    @JvmStatic
    @Synchronized
    fun decodeBase64(base64: String?): String? {
        if (base64.isNullOrBlank()) return null
        val cached = decodedCache[base64]
        if (cached != null) return if (cached === NEGATIVE) null else cached
        val trimmed = base64.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_TEXTURE_PROPERTY_BYTES) {
            decodedCache[base64] = NEGATIVE
            return null
        }
        val decoded = try {
            val bytes = Base64.getDecoder().decode(trimmed)
            if (bytes.size > MAX_TEXTURE_PROPERTY_BYTES) null else String(bytes, StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }
        decodedCache[base64] = decoded ?: NEGATIVE
        return decoded
    }

    /** Extracts the lowercase `textures.minecraft.net/texture/<hash>` id from a Base64 `textures` value, cached. */
    @JvmStatic
    @Synchronized
    fun textureHash(base64: String?): String? {
        if (base64.isNullOrBlank()) return null
        val cached = hashCache[base64]
        if (cached != null) return if (cached === NEGATIVE) null else cached
        val json = decodeBase64(base64)
        val hash = if (json != null) {
            HASH_REGEX.find(json.lowercase(Locale.ROOT))?.groupValues?.get(1)
        } else {
            null
        }
        hashCache[base64] = hash ?: NEGATIVE
        return hash
    }

    /** Extracts the lowercase texture hash from a player-head [ItemStack], or `""` when absent/invalid. */
    @JvmStatic
    fun textureHash(stack: ItemStack?): String {
        val raw = headTexture(stack)
        if (raw.isEmpty()) return ""
        return textureHash(raw) ?: ""
    }

    /** Returns true when the decoded Base64 `textures` JSON contains [needle]. */
    @JvmStatic
    fun textureContains(base64: String?, needle: String): Boolean {
        val decoded = decodeBase64(base64) ?: return false
        return decoded.contains(needle)
    }

    /** Clears caches (intended for tests). */
    @JvmStatic
    @Synchronized
    fun clearCachesForTest() {
        decodedCache.clear()
        hashCache.clear()
    }
}
