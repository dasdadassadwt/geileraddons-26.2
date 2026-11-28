package geiler.addons.client.discord

import geiler.addons.client.dungeon.ClientJsonFile
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Path

/**
 * The bot token and guild for Discord Chat, in `config/geileraddons/discord-token.json`: its own file, not a module
 * setting, so config profiles and exports never carry it. Never logged or shown unmasked.
 */
object DiscordTokenStore {
    const val DEFAULT_GUILD = "1519367309301645312"

    class Saved {
        @JvmField var token: String = ""
        @JvmField var guild: String = DEFAULT_GUILD
    }

    @Volatile private var saved: Saved? = null

    private fun path(): Path? = FabricLoader.getInstance().configDir?.resolve("geileraddons")?.resolve("discord-token.json")

    private fun current(): Saved = saved ?: (path()?.let { ClientJsonFile.read(it, Saved::class.java) } ?: Saved()).also { saved = it }

    fun token(): String = current().token.trim()
    fun guild(): String = current().guild.trim().ifEmpty { DEFAULT_GUILD }
    fun maskOrEmpty(): String = token().let { if (it.isEmpty()) "" else DiscordCore.maskToken(it) }

    fun save(token: String, guild: String) {
        val next = Saved()
        next.token = token.trim()
        next.guild = guild.trim().filter(Char::isDigit).ifEmpty { DEFAULT_GUILD }
        saved = next
        path()?.let { ClientJsonFile.writeAsync(it, ClientJsonFile.GSON.toJson(next)) }
    }
}
