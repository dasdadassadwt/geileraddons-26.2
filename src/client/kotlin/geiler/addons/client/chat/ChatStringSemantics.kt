package geiler.addons.client.chat

import java.util.regex.Pattern

/** Minecraft player-name syntax shared by the chat tools. */
internal object ChatStringSemantics {
    /** Minecraft player-name rule: 1-16 ASCII letters, digits or underscores (whole string). */
    const val MINECRAFT_USERNAME_REGEX = "[A-Za-z0-9_]{1,16}"

    /** Precompiled [MINECRAFT_USERNAME_REGEX]; use with `matcher(...).matches()` or `find()` as the caller needs. */
    val MINECRAFT_USERNAME: Pattern = Pattern.compile(MINECRAFT_USERNAME_REGEX)

    fun isMinecraftUsername(value: String?): Boolean = value != null && MINECRAFT_USERNAME.matcher(value).matches()
}
