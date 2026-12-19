package geiler.addons.client.config

import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.HttpFetch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.Base64

/**
 * The config profile as one line of text: `GA1:` and the profile archive in Base64. It is copied to the clipboard or
 * uploaded to an anonymous paste site, whose short id is the share code. Importing goes through the normal profile checks.
 */
object ConfigClipboard {
    const val PREFIX = "GA1:"

    /** The paste site's own limit is 1,000,000 characters; a longer line is only copied. */
    const val MAX_UPLOAD_CHARS = 1_000_000

    /** 32 MB archives are about 43 million characters in Base64. */
    private const val MAX_CHARS = 44_000_000
    private const val PASTE_HOST = "https://dpaste.com"
    private const val EXPIRY_DAYS = "7"
    private val CODE = Regex("[A-Za-z0-9]{4,16}")

    @Volatile
    private var pending: Path? = null

    @JvmStatic
    fun encode(archive: ByteArray): String = PREFIX + Base64.getEncoder().encodeToString(archive)

    /** The archive in [text], ignoring surrounding and inner whitespace (chats and mails wrap lines). */
    @JvmStatic
    @Throws(IOException::class)
    fun decode(text: String?): ByteArray {
        if (text == null || text.length > MAX_CHARS + 64) throw IOException("The text is too long to be a config.")
        val trimmed = text.trim()
        if (!trimmed.startsWith(PREFIX)) throw IOException("The text is not a GeilerAddons config.")
        val body = trimmed.substring(PREFIX.length).filterNot { it.isWhitespace() }
        if (body.isEmpty() || body.length > MAX_CHARS) throw IOException("The config text is empty or too long.")
        try {
            return Base64.getDecoder().decode(body)
        } catch (_: IllegalArgumentException) {
            throw IOException("The config text is damaged.")
        }
    }

    @JvmStatic
    fun isCode(value: String?): Boolean = value != null && CODE.matches(value.trim())

    /** Uploads [text] and returns the share code, or null when the host refused it. Blocking: never on the client thread. */
    @JvmStatic
    fun upload(text: String): String? {
        if (text.length > MAX_UPLOAD_CHARS) return null
        val url = HttpFetch.postForm("$PASTE_HOST/api/v2/", mapOf("content" to text, "expiry_days" to EXPIRY_DAYS, "syntax" to "text"))
            ?.trim() ?: return null
        val code = url.substringAfterLast('/')
        return code.takeIf { url.startsWith("$PASTE_HOST/") && isCode(it) }
    }

    /** The config text behind [code]. Blocking: never on the client thread. */
    @JvmStatic
    @Throws(IOException::class)
    fun download(code: String): String {
        if (!isCode(code)) throw IOException("That is not a config code.")
        return HttpFetch.getString("$PASTE_HOST/${code.trim()}.txt", Duration.ofSeconds(20), 2 * 1024 * 1024, followRedirects = true)
            ?: throw IOException("The code was not found (codes expire after $EXPIRY_DAYS days).")
    }

    /** Writes [archive] into the exports folder as the profile that `/ga config confirm` imports. */
    @JvmStatic
    @Throws(IOException::class)
    fun stage(archive: ByteArray): Path {
        val exports = ConfigTransferService.configDirectory().resolve("exports")
        Files.createDirectories(exports)
        val target = exports.resolve("received-${System.currentTimeMillis()}.gacfg.zip")
        AtomicFiles.writeBytes(target, archive)
        pending = target
        return target
    }

    @JvmStatic
    fun takePending(): Path? = pending.also { pending = null }
}
