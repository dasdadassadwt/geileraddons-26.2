package geiler.addons.client.cosmetics

import geiler.addons.GeilerAddons
import geiler.addons.client.net.BoundedHttpBodyReader
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration
import java.util.concurrent.Executors

/**
 * The one way capes and skins talk to Mojang. The session token is only attached to requests under [PROFILE] on
 * `api.minecraftservices.com` and is never logged; redirects are not followed.
 */
object MojangAccount {
    const val PROFILE = "https://api.minecraftservices.com/minecraft/profile"
    private const val MAX_BYTES = 128 * 1024

    private val client: HttpClient by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build()
    }

    /** One thread, so quick clicks reach the account in the order they were made. */
    val worker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-mojang-account").also { t -> t.isDaemon = true } }

    class Answer(val status: Int, val body: ByteArray) {
        fun text(): String = String(body, Charsets.UTF_8)
    }

    /** Read on the client thread, then passed to the worker. */
    fun token(): String = Minecraft.getInstance().user.accessToken

    /** An unauthenticated GET, for public lookups and textures. */
    fun get(url: String, maxBytes: Int = MAX_BYTES): Answer = send(HttpRequest.newBuilder(URI.create(url)).GET(), maxBytes)

    /** A request under [PROFILE] with the session token; blocks, so only on a worker. */
    fun authorized(token: String, path: String, build: (HttpRequest.Builder) -> HttpRequest.Builder): Answer =
        send(build(HttpRequest.newBuilder(URI.create(PROFILE + path))).header("Authorization", "Bearer $token"), MAX_BYTES)

    private fun send(builder: HttpRequest.Builder, maxBytes: Int): Answer {
        val request = builder.timeout(Duration.ofSeconds(20)).header("User-Agent", GeilerAddons.MOD_ID).build()
        val response = BoundedHttpBodyReader.send(client, request, maxBytes, Duration.ofSeconds(30))
        return Answer(response.statusCode(), response.body())
    }
}
