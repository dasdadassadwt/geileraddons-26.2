package geiler.addons.client.utility

import java.util.Locale

/** Shared OS platform checks using `Locale.ROOT`. */
object Platform {
    @JvmStatic
    fun osName(): String = System.getProperty("os.name", "")

    @JvmStatic
    fun isWindows(): Boolean = isWindows(osName())

    @JvmStatic
    fun isWindows(osName: String): Boolean =
        osName.lowercase(Locale.ROOT).contains("win")
}
