package geiler.addons.client.update

import net.fabricmc.loader.api.FabricLoader

/** The public project links. The development repository is private, so players are always sent to these. */
object ProjectLinks {
    const val GITHUB_URL = "https://github.com/dasdadassadwt/geileraddons-26.2"
    const val DISCORD_URL = "https://discord.gg/VmHPgB5Jyc"

    /** Resolves the mod's declared sources URL from Fabric metadata, falling back to [GITHUB_URL]. */
    @JvmStatic
    fun repositoryUrl(): String = FabricLoader.getInstance().getModContainer("geileraddons")
        .flatMap { it.metadata.contact.get("sources") }
        .orElse(GITHUB_URL)
}
