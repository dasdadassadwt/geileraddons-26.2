package geiler.addons.client.spotify

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.client.net.RemoteImageCache
import net.minecraft.resources.Identifier

/**
 * Album covers as 64×64 GUI textures, at most 8 kept, through the shared [RemoteImageCache] (Spotify serves JPEG, which
 * the game's PNG-only `NativeImage.read` cannot decode). Client thread.
 */
object SpotifyArt {
    private val cache = RemoteImageCache("spotify_art", 64, 8, square = true, maxBytes = 2_000_000, opaque = true)

    /** Covers that could not be downloaded or decoded; for diagnostics. Client thread. */
    val failures: Int get() = cache.failures

    /** The texture for [key] if loaded; otherwise starts loading it from [url] and returns null. Client thread. */
    fun fromUrl(key: String, url: String): Identifier? = cache.fromUrl(key, url)?.id

    /** Same for raw image bytes (the Windows thumbnail). */
    fun fromBytes(key: String, bytes: ByteArray): Identifier? = cache.fromBytes(key, bytes)?.id

    /** Decodes JPEG/PNG and scales to 64×64 (nearest sample; the HUD draws it at most 64 px). */
    @JvmStatic
    fun decode(bytes: ByteArray): NativeImage? = cache.decode(bytes)
}
