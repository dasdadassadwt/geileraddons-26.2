package geiler.addons.client.cosmetics

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import javax.imageio.ImageIO

/** Pure rules of the skin changer: skin PNGs, Mojang's profile answers and the upload body. */
object MinecraftSkinRules {
    const val MAX_BYTES = 64 * 1024
    private const val TEXTURE_PATH = "textures.minecraft.net/texture/"
    private val TEXTURE = Regex("https?://textures\\.minecraft\\.net/texture/([0-9a-zA-Z]{1,80})")
    private val NAME = Regex("[A-Za-z0-9_]{1,16}")
    private val UUID = Regex("[0-9a-fA-F]{32}")

    /** [face] is the 8x8 front of the head with its hat layer, as ARGB. */
    class Skin(val slim: Boolean, val face: IntArray)

    class RemoteSkin(val url: String, val slim: Boolean)

    /** A 64x64 or 64x32 PNG within the size bound, or null. Slim is guessed from the unused fourth arm column. */
    @JvmStatic
    fun read(bytes: ByteArray): Skin? {
        if (bytes.size < 24 || bytes.size > MAX_BYTES) return null
        // Checked before decoding: the header's size decides how much memory a decode takes.
        if (bytes[1] != 'P'.code.toByte() || bytes[2] != 'N'.code.toByte() || bytes[3] != 'G'.code.toByte()) return null
        val width = int(bytes, 16)
        val height = int(bytes, 20)
        if (width != 64 || (height != 64 && height != 32)) return null
        val image = try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (_: Exception) {
            null
        } ?: return null
        val face = IntArray(64)
        for (y in 0 until 8) for (x in 0 until 8) {
            val hat = image.getRGB(40 + x, 8 + y)
            // An old 64x32 skin with an opaque hat area would hide the face; only a mostly opaque pixel covers it.
            face[y * 8 + x] = if (height == 64 && hat ushr 24 > 127) hat else image.getRGB(8 + x, 8 + y)
        }
        val slim = height == 64 && image.getRGB(54, 20) ushr 24 == 0
        return Skin(slim, face)
    }

    private fun int(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 255 shl 24) or (b[at + 1].toInt() and 255 shl 16) or (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255)

    /** The https form of a Mojang texture address, or null for any other address. */
    @JvmStatic
    fun textureUrl(url: String): String? = TEXTURE.matchEntire(url)?.let { "https://$TEXTURE_PATH${it.groupValues[1]}" }

    /** The worn skin of a `/minecraft/profile` answer. */
    @JvmStatic
    fun activeSkin(json: String): RemoteSkin? = parse(json) { root ->
        val skin = root.getAsJsonArray("skins")?.map { it.asJsonObject }?.firstOrNull { it.get("state")?.asString == "ACTIVE" }
        val url = skin?.get("url")?.asString?.let(::textureUrl)
        if (url == null) null else RemoteSkin(url, skin.get("variant")?.asString == "SLIM")
    }

    /** The skin in a session server profile answer. */
    @JvmStatic
    fun sessionSkin(json: String): RemoteSkin? = parse(json) { root ->
        val value = root.getAsJsonArray("properties")?.map { it.asJsonObject }
            ?.firstOrNull { it.get("name")?.asString == "textures" }?.get("value")?.asString ?: return@parse null
        val textures = JsonParser.parseString(String(Base64.getDecoder().decode(value), Charsets.UTF_8)).asJsonObject
        val skin = textures.getAsJsonObject("textures")?.getAsJsonObject("SKIN") ?: return@parse null
        val url = skin.get("url")?.asString?.let(::textureUrl) ?: return@parse null
        RemoteSkin(url, skin.getAsJsonObject("metadata")?.get("model")?.asString == "slim")
    }

    /** The id of a name lookup answer. */
    @JvmStatic
    fun lookupId(json: String): String? = parse(json) { root -> root.get("id")?.asString?.takeIf { UUID.matches(it) } }

    private fun <T> parse(json: String, read: (JsonObject) -> T?): T? = try {
        read(JsonParser.parseString(json).asJsonObject)
    } catch (_: RuntimeException) {
        null
    }

    @JvmStatic
    fun isPlayerName(name: String): Boolean = NAME.matches(name)

    @JvmStatic
    fun uploadBody(boundary: String, slim: Boolean, png: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(png.size + 400)
        fun text(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        text("--$boundary\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n${if (slim) "slim" else "classic"}\r\n")
        text("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n")
        out.write(png)
        text("\r\n--$boundary--\r\n")
        return out.toByteArray()
    }

    @JvmStatic
    fun id(png: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png), 0, 8)

    @JvmStatic
    fun cleanName(raw: String): String =
        raw.filter { !it.isISOControl() && it != '§' }.trim().removeSuffix(".png").trim().take(32).ifEmpty { "Skin" }
}
