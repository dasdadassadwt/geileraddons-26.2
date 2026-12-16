package geiler.addons.client.utility

import geiler.addons.GeilerAddons
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.extension
import kotlin.io.path.name

/** The player's own sound files (`config/geileraddons/sounds/`) and the `custom:<file name>` id a sound setting stores. */
object CustomSounds {
    const val PREFIX = "custom:"

    /** The longest id a sound setting keeps; a longer file name is not offered. */
    const val MAX_ID_LENGTH = 128

    private val EXTENSIONS = setOf("ogg", "wav")

    @JvmStatic
    fun folder(): Path? = ModPaths.fileOrNull("sounds")

    /** Creates the folder so the player finds it. */
    @JvmStatic
    fun ensureFolder() {
        val folder = folder() ?: return
        try {
            Files.createDirectories(folder)
        } catch (error: IOException) {
            GeilerAddons.LOGGER.warn("Could not create the custom sound folder {}", folder, error)
        }
    }

    @JvmStatic
    fun isCustom(id: String?): Boolean = id != null && id.startsWith(PREFIX)

    @JvmStatic
    fun name(id: String): String = id.removePrefix(PREFIX)

    /** The ids of the usable files, sorted by name; empty without a folder. */
    @JvmStatic
    @JvmOverloads
    fun list(folder: Path? = folder()): List<String> {
        if (folder == null || !Files.isDirectory(folder)) return emptyList()
        val files = try {
            Files.newDirectoryStream(folder).use { entries -> entries.filter(::usable) }
        } catch (error: IOException) {
            GeilerAddons.LOGGER.warn("Could not list the custom sound folder {}", folder, error)
            return emptyList()
        }
        val (fitting, tooLong) = files.map { it.name }.sortedBy { it.lowercase(Locale.ROOT) }
            .partition { PREFIX.length + it.length <= MAX_ID_LENGTH }
        tooLong.forEach { GeilerAddons.LOGGER.warn("Custom sound name is too long, rename it: {}", it) }
        return fitting.map { PREFIX + it }
    }

    /** The file behind [id], or null: not a custom id, not a plain file name directly in the folder, or gone. */
    @JvmStatic
    @JvmOverloads
    fun file(id: String, folder: Path? = folder()): Path? {
        if (folder == null || !isCustom(id)) return null
        // Ids also arrive in shared configs and macros, so a path in one must not leave the folder.
        val file = try {
            folder.resolve(name(id))
        } catch (_: InvalidPathException) {
            return null
        }
        return file.takeIf { it.parent == folder && usable(it) }
    }

    private fun usable(file: Path): Boolean =
        file.extension.lowercase(Locale.ROOT) in EXTENSIONS && Files.isRegularFile(file)
}
