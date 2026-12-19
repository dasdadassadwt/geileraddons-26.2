package geiler.addons.client.module.impl

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** The local copy of Hypixel's server pack that Fast Skyblock keeps in `resourcepacks/`, named after its SHA-1. */
object FastSkyblockPack {
    private const val PREFIX = "Hypixel SkyBlock "
    private const val SUFFIX = ".zip"
    private val HASH = Regex("[0-9a-f]{40}")

    enum class Decision(@JvmField val swallowsPush: Boolean, @JvmField val downloads: Boolean) {
        /** Not usable (no hash, other server, a prompt is due): the game handles the push as usual. */
        VANILLA(false, false),

        /** First time: the game loads the pack as usual and a copy is cached for next time. */
        VANILLA_AND_CACHE(false, true),

        /** The selected cached pack is already this one: nothing is downloaded or reloaded. */
        SKIP_SAME(true, false),

        /** The cached pack is older: the push is answered, the new pack is fetched in the background. */
        SWAP_IN_BACKGROUND(true, true),
    }

    @JvmStatic
    fun normalizedHash(hash: String?): String? = hash?.trim()?.lowercase(Locale.ROOT)?.takeIf { HASH.matches(it) }

    @JvmStatic
    fun fileName(hash: String): String = "$PREFIX$hash$SUFFIX"

    @JvmStatic
    fun packId(hash: String): String = "file/" + fileName(hash)

    /** The hash a cached pack's pack id or file name stands for, or null for any other pack. */
    @JvmStatic
    fun hashOf(name: String): String? {
        val file = name.removePrefix("file/")
        if (!file.startsWith(PREFIX) || !file.endsWith(SUFFIX)) return null
        return normalizedHash(file.substring(PREFIX.length, file.length - SUFFIX.length))
    }

    @JvmStatic
    fun decide(pushHash: String?, selectedIds: Collection<String>): Decision {
        val hash = normalizedHash(pushHash) ?: return Decision.VANILLA
        val selectedCached = selectedIds.mapNotNull { hashOf(it) }
        if (hash in selectedCached) return Decision.SKIP_SAME
        // A selected cache of another version: the user already sees textures, so the new one waits in the background.
        if (selectedCached.isNotEmpty()) return Decision.SWAP_IN_BACKGROUND
        return Decision.VANILLA_AND_CACHE
    }

    @JvmStatic
    fun cachedHashes(dir: Path): List<String> {
        if (!Files.isDirectory(dir)) return emptyList()
        Files.list(dir).use { files -> return files.map { hashOf(it.fileName.toString()) }.filter { it != null }.map { it!! }.toList() }
    }

    /** Deletes every cached pack except [keep]; a file the game still has open is left for the next time. */
    @JvmStatic
    fun deleteExcept(dir: Path, keep: String) {
        if (!Files.isDirectory(dir)) return
        Files.list(dir).use { files ->
            files.filter { name -> hashOf(name.fileName.toString()).let { it != null && it != keep } }
                .toList().forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }
}
