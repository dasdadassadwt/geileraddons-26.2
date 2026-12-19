package geiler.addons.client.utility

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Shared HTTP client instances and bounded stream utilities so modules do not
 * spin up a new [HttpClient] or re-implement byte-capped streams per call.
 */
object HttpFetch {
    @JvmStatic
    val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build()
    }

    @JvmStatic
    val redirectClient: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    /** Sends a GET request and returns the UTF-8 body when status is 200 and size <= [maxBytes], else null. */
    @JvmStatic
    @JvmOverloads
    fun getString(
        url: String,
        timeout: Duration = Duration.ofSeconds(15),
        maxBytes: Int = 2 * 1024 * 1024,
        userAgent: String? = "GeilerAddons",
        followRedirects: Boolean = false,
    ): String? {
        val builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET()
        if (!userAgent.isNullOrBlank()) builder.header("User-Agent", userAgent)
        val http = if (followRedirects) redirectClient else client
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200) {
            response.body().close()
            return null
        }
        return response.body().use { stream ->
            val bytes = CappedInputStream(stream, maxBytes.toLong(), throwOnLimit = true).readAllBytes()
            String(bytes, Charsets.UTF_8)
        }
    }

    /** POSTs [fields] as a form and returns the UTF-8 body when the status is 200 or 201 and the body fits [maxBytes], else null. */
    @JvmStatic
    @JvmOverloads
    fun postForm(
        url: String,
        fields: Map<String, String>,
        timeout: Duration = Duration.ofSeconds(30),
        maxBytes: Int = 64 * 1024,
        userAgent: String? = "GeilerAddons",
    ): String? {
        val form = fields.entries.joinToString("&") {
            java.net.URLEncoder.encode(it.key, Charsets.UTF_8) + "=" + java.net.URLEncoder.encode(it.value, Charsets.UTF_8)
        }
        val builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
        if (!userAgent.isNullOrBlank()) builder.header("User-Agent", userAgent)
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200 && response.statusCode() != 201) {
            response.body().close()
            return null
        }
        return response.body().use { String(CappedInputStream(it, maxBytes.toLong(), throwOnLimit = true).readAllBytes(), Charsets.UTF_8) }
    }

    /**
     * Wraps [input] to cap total bytes read at [limit].
     * When [throwOnLimit] is true, exceeding [limit] throws [IOException];
     * when false, the stream ends cleanly at EOF once [limit] bytes have been read.
     */
    class CappedInputStream @JvmOverloads constructor(
        input: InputStream,
        private val limit: Long,
        private val throwOnLimit: Boolean = true,
    ) : FilterInputStream(input) {
        private var read = 0L

        override fun read(): Int {
            if (!throwOnLimit && read >= limit) return -1
            val value = super.read()
            if (value >= 0) {
                read++
                if (throwOnLimit && read > limit) throw IOException("download too large")
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!throwOnLimit && read >= limit) return -1
            val maxLen = if (throwOnLimit) len else minOf(len.toLong(), limit - read).toInt()
            val count = super.read(b, off, maxLen)
            if (count > 0) {
                read += count
                if (throwOnLimit && read > limit) throw IOException("download too large")
            }
            return count
        }
    }
}
