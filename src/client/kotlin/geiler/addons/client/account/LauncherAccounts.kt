package geiler.addons.client.account

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.Reader
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * The account list of the launcher that started this game (Prism layout: `accounts.json` beside `instances/`, whatever
 * the launcher is called). Read only, never written, and only the account type, name, id, game token and its expiry
 * are taken; every other value, the Microsoft refresh token among them, is skipped unread.
 */
object LauncherAccounts {
    const val FILE = "accounts.json"
    private const val FORMAT = 3
    private const val MAX_DEPTH = 8
    private const val MAX_BYTES = 4L * 1024 * 1024
    private const val EXPIRY_MARGIN_SECONDS = 60
    private val UNDASHED = Regex("[0-9a-fA-F]{32}")

    /** Not a data class: its `toString` must never show the token. */
    class Account(val name: String, val id: UUID, val token: String, val expiresSeconds: Long) {
        fun expired(nowSeconds: Long): Boolean = expiresSeconds <= nowSeconds + EXPIRY_MARGIN_SECONDS
    }

    /** The accounts file above [instDir] (the launcher's `INST_DIR`) or [gameDir]; no other folder is searched. */
    fun find(gameDir: Path, instDir: String?): Path? {
        val starts = listOfNotNull(instDir?.takeIf { it.isNotBlank() }?.let { Path.of(it) }, gameDir.toAbsolutePath().normalize())
        for (start in starts) {
            var folder: Path? = start
            var depth = 0
            while (folder != null && depth++ < MAX_DEPTH) {
                val file = folder.resolve(FILE)
                if (Files.isRegularFile(file) && Files.isDirectory(folder.resolve("instances"))) return file
                folder = folder.parent
            }
        }
        return null
    }

    @Throws(IOException::class)
    fun read(file: Path): List<Account> {
        if (Files.size(file) > MAX_BYTES) throw IOException("The accounts file is too large.")
        return Files.newBufferedReader(file).use { parse(it) }
    }

    @Throws(IOException::class)
    fun parse(source: Reader): List<Account> {
        try {
            val reader = JsonReader(source)
            val accounts = ArrayList<Account>()
            var version = 0
            reader.fields { key ->
                when (key) {
                    "formatVersion" -> version = nextInt()
                    "accounts" -> {
                        beginArray()
                        while (hasNext()) account(this)?.let { accounts.add(it) }
                        endArray()
                    }
                    else -> skipValue()
                }
            }
            if (version != FORMAT) throw IOException("Unsupported accounts file format $version.")
            return accounts
        } catch (failure: RuntimeException) {
            // Gson's message can quote file content, so it is not passed on.
            throw IOException("The accounts file could not be read (${failure.javaClass.simpleName}).")
        }
    }

    private fun JsonReader.fields(each: JsonReader.(String) -> Unit) {
        beginObject()
        while (hasNext()) {
            val key = nextName()
            if (peek() == JsonToken.NULL) nextNull() else each(key)
        }
        endObject()
    }

    /** One entry, or null when it is not a complete Microsoft account. */
    private fun account(reader: JsonReader): Account? {
        var type = ""
        var name = ""
        var id = ""
        var token = ""
        var expires = 0L
        reader.fields { key ->
            when (key) {
                "type" -> type = nextString()
                "profile" -> fields {
                    when (it) {
                        "name" -> name = nextString()
                        "id" -> id = nextString()
                        else -> skipValue()
                    }
                }
                "ygg" -> fields {
                    when (it) {
                        "token" -> token = nextString()
                        "exp" -> expires = nextLong()
                        else -> skipValue()
                    }
                }
                else -> skipValue()
            }
        }
        if (type != "MSA" || name.isEmpty() || token.isEmpty() || !UNDASHED.matches(id)) return null
        val uuid = UUID(java.lang.Long.parseUnsignedLong(id.substring(0, 16), 16), java.lang.Long.parseUnsignedLong(id.substring(16), 16))
        return Account(name, uuid, token, expires)
    }
}
