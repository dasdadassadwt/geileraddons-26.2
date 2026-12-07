package geiler.addons.client.utility

import geiler.addons.GeilerAddons
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

/** Downloads a file of a known size from a trusted host and hashes it on the way. Blocking: never on the client thread. */
object VerifiedDownload {
    private val CONNECT_TIMEOUT = Duration.ofSeconds(10)

    /**
     * Streams [url] into [target] and returns its SHA-256 as lowercase hex; the caller compares it. Fails when the host
     * after redirects is not [trusted], the length is not exactly [size], or it takes longer than [timeout].
     */
    fun toFile(url: String, target: Path, size: Long, timeout: Duration, trusted: (URI) -> Boolean, progress: (Long) -> Unit = {}): String {
        val deadline = System.nanoTime() + timeout.toNanos()
        HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NORMAL).build().use { client ->
            val request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("User-Agent", GeilerAddons.MOD_ID).GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { body ->
                if (response.statusCode() != 200) throw IOException("HTTP ${response.statusCode()}")
                if (response.uri().scheme != "https" || !trusted(response.uri())) throw IOException("redirected to an untrusted host")
                val digest = Sha256.newDigest()
                var total = 0L
                Files.newOutputStream(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = body.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > size) throw IOException("the download is larger than expected")
                        // shortcut: a connection that stops sending entirely is only noticed at the next chunk.
                        if (System.nanoTime() > deadline) throw IOException("the download took too long")
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                        progress(total)
                    }
                }
                if (total != size) throw IOException("the download is smaller than expected")
                return HexFormat.of().formatHex(digest.digest())
            }
        }
    }
}
