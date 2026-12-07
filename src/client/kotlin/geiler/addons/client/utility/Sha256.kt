package geiler.addons.client.utility

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/** The one SHA-256 helper: lowercase hex of bytes, text or a file, and the digest object for streaming callers. */
object Sha256 {
    /** A fresh digest; every Java runtime ships SHA-256, so this cannot fail. */
    @JvmStatic
    fun newDigest(): MessageDigest = MessageDigest.getInstance("SHA-256")

    @JvmStatic
    fun digest(bytes: ByteArray): ByteArray = newDigest().digest(bytes)

    /** Lowercase hex of the first [bytes] bytes of the hash of [input] (the whole 32 by default). */
    @JvmStatic
    @JvmOverloads
    fun hex(input: ByteArray, bytes: Int = 32): String = HexFormat.of().formatHex(digest(input), 0, bytes)

    @JvmStatic
    @JvmOverloads
    fun hex(text: String, bytes: Int = 32): String = hex(text.toByteArray(Charsets.UTF_8), bytes)

    /** Lowercase hex of an already finished digest. */
    @JvmStatic
    fun hexOf(hash: ByteArray): String = HexFormat.of().formatHex(hash)

    /** Streams [path] through the hash; reads in 64 KB chunks. */
    @JvmStatic
    fun ofFile(path: Path): String {
        val digest = newDigest()
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return hexOf(digest.digest())
    }
}
