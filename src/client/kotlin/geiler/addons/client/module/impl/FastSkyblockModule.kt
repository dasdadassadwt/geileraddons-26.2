package geiler.addons.client.module.impl

import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.HttpFetch
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Joins SkyBlock for you and keeps Hypixel's server pack on disk: a push whose hash matches the selected local copy is
 * answered without downloading or reloading, so custom items never show the missing texture. A changed pack is fetched in
 * the background and swapped in while no world is open.
 */
class FastSkyblockModule private constructor(private val s: Settings) : Module(
    "Fast Skyblock",
    "Runs /play skyblock after you join the Hypixel lobby and keeps a local copy of the Hypixel resource pack.",
    Category.MISCELLANEOUS,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS)
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "GeilerAddons-FastSkyblock").also { it.isDaemon = true } }

    private var joinSent = false
    private var lobbySeenAt = 0L

    @Volatile private var downloading: String? = null

    @Volatile private var pendingSwap: String? = null
    private var reloading = false

    init {
        group(*s.spec.groups.toTypedArray())
    }

    override fun onEnable() {
        joinSent = false
        lobbySeenAt = 0L
        diagnostics.enable("autoJoin=${s.autoJoin.value()} packCache=${s.packCache.value()} maxMb=${s.maxPackMb.intValue()}")
    }

    override fun onDisable() {
        diagnostics.disable()
        lobbySeenAt = 0L
    }

    /** A new world on the same connection keeps the once-per-connection flag. */
    override fun onWorldChanged() {
        lobbySeenAt = 0L
    }

    override fun onDisconnect() {
        joinSent = false
        lobbySeenAt = 0L
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        tickAutoJoin(client)
        applyPendingSwap(client)
    }

    private fun tickAutoJoin(client: Minecraft) {
        if (!s.autoJoin.value() || joinSent) return
        if (!LegacyTexturesRules.isHypixelAddress(client.currentServer?.ip) || client.player == null) return
        if (!HypixelModApi.hasLocation()) return
        if (HypixelModApi.currentIsland() != Island.OTHER) {
            joinSent = true
            diagnostics.event("JOIN skipped reason=alreadyInSkyblock")
            return
        }
        if (!isLobby(HypixelModApi.serverName())) return
        val now = System.currentTimeMillis()
        if (lobbySeenAt == 0L) lobbySeenAt = now
        if (now - lobbySeenAt < (s.joinDelay.value() * 1000f).toLong()) return
        joinSent = true
        client.player?.connection?.sendCommand("play skyblock")
        diagnostics.event("JOIN sent server=${HypixelModApi.serverName()}")
    }

    /**
     * Called for every server pack push before the game handles it. True when the push must be answered as loaded and
     * dropped; the caller sends those answers.
     */
    fun swallowPackPush(id: UUID, url: String, hash: String?, address: String?, packsAllowed: Boolean): Boolean {
        if (!isEnabled() || !s.packCache.value() || !packsAllowed || !LegacyTexturesRules.isHypixelAddress(address)) return false
        val dir = packDir()
        val decision = FastSkyblockPack.decide(hash, Minecraft.getInstance().resourcePackRepository.selectedIds)
        diagnostics.event("PACK push id=$id hash=${hash ?: "none"} decision=${decision.name}")
        val normalized = FastSkyblockPack.normalizedHash(hash)
        if (decision.downloads && normalized != null) fetchInBackground(url, normalized, dir)
        return decision.swallowsPush
    }

    private fun fetchInBackground(url: String, hash: String, dir: Path) {
        if (downloading == hash || pendingSwap == hash) return
        downloading = hash
        val maxBytes = s.maxPackMb.intValue() * 1024L * 1024L
        worker.execute {
            try {
                val target = dir.resolve(FastSkyblockPack.fileName(hash))
                if (!Files.isRegularFile(target)) download(url, hash, dir, target, maxBytes)
                pendingSwap = hash
                diagnostics.event("PACK cached hash=$hash")
            } catch (e: Exception) {
                diagnostics.event("PACK download failed hash=$hash error=${e.javaClass.simpleName}")
            } finally {
                downloading = null
            }
        }
    }

    private fun download(url: String, hash: String, dir: Path, target: Path, maxBytes: Long) {
        val uri = URI.create(url)
        require(uri.scheme.equals("https", ignoreCase = true)) { "pack url is not https" }
        Files.createDirectories(dir)
        val part = dir.resolve(FastSkyblockPack.fileName(hash) + ".part")
        try {
            val request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5)).header("User-Agent", "GeilerAddons").GET().build()
            val response = HttpFetch.redirectClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { body ->
                check(response.statusCode() == 200) { "HTTP ${response.statusCode()}" }
                val digest = MessageDigest.getInstance("SHA-1")
                Files.newOutputStream(part).use { out ->
                    HttpFetch.CappedInputStream(body, maxBytes).use { capped ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = capped.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                        }
                    }
                }
                check(HexFormat.of().formatHex(digest.digest()) == hash) { "hash mismatch" }
            }
            AtomicFiles.move(part, target)
        } finally {
            runCatching { Files.deleteIfExists(part) }
        }
    }

    /** Selects the downloaded pack and reloads, only while no world is open so play is never interrupted. */
    private fun applyPendingSwap(client: Minecraft) {
        val hash = pendingSwap ?: return
        if (reloading || client.level != null || client.gui.screen() == null) return
        pendingSwap = null
        val repo = client.resourcePackRepository
        repo.reload()
        val id = FastSkyblockPack.packId(hash)
        if (!repo.isAvailable(id)) return
        repo.selectedIds.filter { FastSkyblockPack.hashOf(it) != null && it != id }.forEach { repo.removePack(it) }
        repo.addPack(id)
        client.options.updateResourcePacks(repo)
        client.options.save()
        reloading = true
        diagnostics.event("PACK swap hash=$hash")
        client.reloadResourcePacks().whenComplete { _, _ ->
            client.execute {
                reloading = false
                FastSkyblockPack.deleteExcept(packDir(), hash)
            }
        }
    }

    private fun packDir(): Path = FabricLoader.getInstance().gameDir.resolve("resourcepacks")

    companion object {
        @JvmField
        val INSTANCE = FastSkyblockModule(Settings())

        /** Hypixel names its lobby servers dynamiclobbyNNX (formerly lobbyNN). */
        @JvmStatic
        fun isLobby(serverName: String): Boolean = serverName.contains("lobby", ignoreCase = true)
    }

    private class Settings {
        val spec = ModuleSettingsSpec.of("Fast Skyblock")
        val autoJoin = spec.toggle("autoJoin")
        val joinDelay = spec.slider("joinDelay")
        val packCache = spec.toggle("packCache")
        val maxPackMb = spec.slider("maxPackMb")
    }
}
