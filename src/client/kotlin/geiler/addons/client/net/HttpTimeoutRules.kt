package geiler.addons.client.net

import java.net.http.HttpTimeoutException

/**
 * Timeouts for the profile lookups (`/pv`, `/ga cata`): how long one profile request may wait for its answer, how many
 * tries a timed out request gets, and how a failure is worded for the screen. Without Minecraft types.
 */
object HttpTimeoutRules {
    /** Seconds a profile request may wait before it counts as timed out (the profile answer can take a while). */
    const val PROFILE_TIMEOUT_SECONDS = 20L

    /** Tries for a profile request that times out in a row. Rate limits and refusals are not retried here. */
    const val PROFILE_ATTEMPTS = 2

    /** True when the failure, or a cause of it, is an HTTP timeout (the JDK says `request timed out`). */
    @JvmStatic
    fun isTimeout(failure: Throwable): Boolean {
        var cause: Throwable? = failure
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause is HttpTimeoutException) return true
            cause = cause.cause
        }
        return false
    }

    /** What a lookup shows for a failure: a timeout reads as the server not answering, other failures keep their text. */
    @JvmStatic
    fun failureText(failure: Throwable): String = if (isTimeout(failure)) {
        "Profile server did not answer in $PROFILE_TIMEOUT_SECONDS s, try again"
    } else {
        failure.message?.takeIf { it.isNotBlank() } ?: "Request failed"
    }
}
