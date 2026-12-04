package geiler.addons.client.cosmetics

import geiler.addons.GeilerAddons
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import java.io.ByteArrayInputStream
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * Minecraft's own capes. Textures are downloaded from Mojang when first shown and cached. The account's owned capes are
 * read when the Cosmetics menu opens, and wearing or taking off an owned one changes the real active cape, through
 * [MojangAccount].
 */
object MinecraftCapes {
    private const val ACTIVE = "/capes/active"
    private const val TEXTURES = "https://textures.minecraft.net/texture/"
    private const val MAX_TEXTURE_BYTES = 512 * 1024
    private const val RETRY_MS = 60_000L

    private val textureWorker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-capes").also { t -> t.isDaemon = true } }
    private val surfaces = ConcurrentHashMap<String, CosmeticTextureCache.PixelSurface>()
    private val tried = ConcurrentHashMap<String, Long>()
    private val dir: Path by lazy { ModPaths.dir().resolve("cosmetics").resolve("mojang-capes") }

    /** Grows with every texture that arrives, so menu pictures redraw. */
    @Volatile
    var generation = 0L
        private set

    @Volatile
    private var owned: List<MinecraftCapeRules.OwnedCape>? = null

    /** One line for the menu's cape section. */
    @Volatile
    var status = "Reading your capes…"
        private set

    private var lastRefreshMs = 0L

    /** The cape id last asked to be active, so a quick take-off right after wearing still hides it. */
    private var wantedId: String? = null

    fun install() {
        CosmeticTextureCache.minecraftCapeProvider = ::surface
    }

    private fun surface(key: String): CosmeticTextureCache.PixelSurface? {
        val hash = key.removePrefix(MinecraftCapeRules.KEY_PREFIX)
        surfaces[hash]?.let { return it }
        val now = System.currentTimeMillis()
        val last = tried[hash]
        if (last == null || now - last >= RETRY_MS) {
            tried[hash] = now
            textureWorker.execute { load(hash) }
        }
        return null
    }

    private fun load(hash: String) {
        try {
            val file = dir.resolve("$hash.png")
            val cached = Files.isRegularFile(file) && Files.size(file) <= MAX_TEXTURE_BYTES
            val bytes = if (cached) Files.readAllBytes(file) else {
                val response = MojangAccount.get(TEXTURES + hash, MAX_TEXTURE_BYTES)
                if (response.status != 200) return note("CAPE_TEXTURE http=${response.status} id=${hash.take(8)}")
                response.body
            }
            val surface = ImageIO.read(ByteArrayInputStream(bytes))?.let { MinecraftCapeRules.surface(it) }
                ?: return note("CAPE_TEXTURE unreadable id=${hash.take(8)}")
            if (!cached) AtomicFiles.writeBytes(file, bytes)
            surfaces[hash] = surface
            generation++
        } catch (e: Exception) {
            note("CAPE_TEXTURE failed=${e.javaClass.simpleName} id=${hash.take(8)}")
        }
    }

    fun owns(style: CosmeticStyle): Boolean = owned?.let { MinecraftCapeRules.find(it, style) } != null

    /** Reads the owned capes, at most once a minute. */
    fun refresh() {
        val now = System.currentTimeMillis()
        if (now - lastRefreshMs < RETRY_MS) return
        lastRefreshMs = now
        val token = MojangAccount.token()
        MojangAccount.worker.execute { call("READ", token, "") { it.GET() } }
    }

    /** Called only from a menu click: [before] and [after] are the worn cape around that click. */
    fun onClicked(before: CosmeticStyle?, after: CosmeticStyle?) {
        if (before == after) return
        val capes = owned ?: return
        val wear = after?.let { MinecraftCapeRules.find(capes, it) }
        val token = MojangAccount.token()
        if (wear != null) {
            wantedId = wear.id
            status = "Changing your Minecraft cape…"
            val body = HttpRequest.BodyPublishers.ofString(MinecraftCapeRules.equipBody(wear.id))
            MojangAccount.worker.execute {
                call("EQUIP", token, ACTIVE) { it.header("Content-Type", "application/json").PUT(body) }
            }
        } else if (after == null && before != null) {
            val old = MinecraftCapeRules.find(capes, before) ?: return
            if (old.id != (wantedId ?: capes.firstOrNull { it.active }?.id)) return
            wantedId = null
            status = "Hiding your Minecraft cape…"
            MojangAccount.worker.execute { call("HIDE", token, ACTIVE) { it.DELETE() } }
        }
    }

    private fun call(action: String, token: String, path: String, build: (HttpRequest.Builder) -> HttpRequest.Builder) {
        try {
            val response = MojangAccount.authorized(token, path, build)
            val capes = if (response.status == 200) MinecraftCapeRules.parseProfile(response.text()) else null
            if (capes != null) {
                owned = capes
                status = "You own ${capes.size}; wearing one changes your real Minecraft cape"
            } else {
                status = if (action == "READ") "Could not read your capes (HTTP ${response.status})"
                else "Your Minecraft cape was not changed (HTTP ${response.status})"
            }
            note("CAPE_ACCOUNT action=$action http=${response.status} owned=${capes?.size} active=${capes?.count { it.active }}")
        } catch (e: Exception) {
            // The message can quote request details, so only the type is kept.
            status = if (action == "READ") "Could not read your capes" else "Your Minecraft cape was not changed"
            note("CAPE_ACCOUNT action=$action failed=${e.javaClass.simpleName}")
        }
    }

    private fun note(line: String) {
        GeilerAddons.LOGGER.debug("[Cosmetics] {}", line)
        Minecraft.getInstance().execute { CosmeticsModule.INSTANCE.note(line) }
    }
}
