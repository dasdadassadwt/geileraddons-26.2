package geiler.addons.client.account

import com.google.gson.JsonParser
import geiler.addons.GeilerAddons
import geiler.addons.client.cosmetics.MojangAccount
import net.minecraft.client.Minecraft
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Supplier

/**
 * Signs the running game into the Microsoft account a pasted session token belongs to, by looking the token up at
 * Mojang and then handing it to [SessionSwitcher]. In memory only: the token is never stored or logged, and a restart
 * restores the launcher's account. The decode helpers are pure so they can be checked offline.
 */
object TokenLogin {
    /** Default lifetime assumed when a token carries no readable `exp`, so a built account is not instantly expired. */
    private const val FALLBACK_LIFETIME_SECONDS = 24L * 60 * 60
    private val EXPIRY_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

    sealed interface Result {
        data class Ok(val name: String) : Result
        /** 401: the token was rejected; the screen keeps the field so it can be fixed. */
        data object Denied : Result
        data class Error(val message: String) : Result
    }

    /** The `exp` claim (epoch seconds) of a JWT access token, or null when the token is not a decodable JWT. */
    fun expirySeconds(token: String): Long? {
        val parts = token.split('.')
        if (parts.size < 2) return null
        return try {
            val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
            JsonParser.parseString(payload).asJsonObject.get("exp")?.asLong
        } catch (_: RuntimeException) {
            null
        }
    }

    /** A 32-hex (undashed) account id as a [UUID], or null when it is not 32 hex characters. */
    fun uuidFromUndashed(id: String): UUID? {
        if (!id.matches(Regex("[0-9a-fA-F]{32}"))) return null
        return UUID(
            java.lang.Long.parseUnsignedLong(id.substring(0, 16), 16),
            java.lang.Long.parseUnsignedLong(id.substring(16), 16),
        )
    }

    /** The status line for the Fetch-token button: the first 12 characters, then when the token expires. */
    fun preview(token: String): String {
        val head = token.take(12) + "..."
        val exp = expirySeconds(token)
        return if (exp == null) "$head · expiry unknown" else "$head · expires ${EXPIRY_FORMAT.format(Instant.ofEpochSecond(exp))}"
    }

    /**
     * Looks the token up on [MojangAccount.worker] (off the render thread) and reports back on the client thread, where
     * the account can be switched safely. [onResult] is always called on the client thread.
     */
    fun login(token: String, onResult: (Result) -> Unit) {
        val client = Minecraft.getInstance()
        CompletableFuture
            .supplyAsync(Supplier { MojangAccount.authorized(token, "") { it.GET() } }, MojangAccount.worker)
            .whenCompleteAsync({ answer, error -> onResult(apply(token, answer, error)) }, client)
    }

    /** On the client thread: turn the profile response into a result, switching the account on 200. */
    private fun apply(token: String, answer: MojangAccount.Answer?, error: Throwable?): Result {
        if (error != null || answer == null) {
            GeilerAddons.LOGGER.warn("Session login error={}", error?.javaClass?.simpleName ?: "no response")
            return Result.Error("Could not reach Mojang (${error?.javaClass?.simpleName ?: "no response"}).")
        }
        if (answer.status == 401) {
            GeilerAddons.LOGGER.info("Session login denied")
            return Result.Denied
        }
        if (answer.status != 200) {
            GeilerAddons.LOGGER.info("Session login status={}", answer.status)
            return Result.Error("Login failed (HTTP ${answer.status}).")
        }
        return try {
            val profile = JsonParser.parseString(answer.text()).asJsonObject
            val name = profile.get("name").asString
            val uuid = uuidFromUndashed(profile.get("id").asString)
                ?: return Result.Error("Mojang returned an unreadable profile id.")
            if (SessionSwitcher.inWorld()) return Result.Error("Leave the world before switching accounts.")
            val account = LauncherAccounts.Account(
                name, uuid, token, expirySeconds(token) ?: (System.currentTimeMillis() / 1000 + FALLBACK_LIFETIME_SECONDS),
            )
            SessionSwitcher.switchTo(account)
            GeilerAddons.LOGGER.info("Session login ok name={}", name)
            Result.Ok(name)
        } catch (failure: RuntimeException) {
            GeilerAddons.LOGGER.warn("Session switch failed={}", failure.javaClass.simpleName)
            Result.Error("Switching failed (${failure.javaClass.simpleName}).")
        }
    }
}
