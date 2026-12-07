package geiler.addons.client.cosmetics

import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import org.lwjgl.system.MemoryStack
import org.lwjgl.util.tinyfd.TinyFileDialogs
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * The skin changer: a saved list of skin PNGs (from a file or another player) and the two calls that change the real
 * account skin, upload and reset, through [MojangAccount]. Before either, the skin being worn is saved to the list, and
 * nothing is changed if that fails. State belongs to the client thread; network and disk reads run on workers.
 */
object MinecraftSkins {
    const val MAX_ENTRIES = 50
    private const val SKINS = "/skins"
    private const val ACTIVE_SKIN = "/skins/active"
    private const val LOOKUP = "https://api.minecraftservices.com/minecraft/profile/lookup/name/"
    private const val SESSION = "https://sessionserver.mojang.com/session/minecraft/profile/"
    private val ID = Regex("[0-9a-f]{16}")

    class Entry {
        var id = ""
        var name = ""
        var slim = false
        /** The Mojang address this skin had when it was last worn, so it is not saved twice as "Previous skin". */
        var url: String? = null
    }

    private class Library {
        var skins: MutableList<Entry?>? = null
    }

    private val dir: Path by lazy { ModPaths.dir().resolve("cosmetics").resolve("skins") }
    private val libraryPath: Path get() = dir.resolve("library.json")
    private val fileWorker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-skins").also { t -> t.isDaemon = true } }
    private val entries = ArrayList<Entry>()
    private val faces = HashMap<String, IntArray>()
    private val fronts = HashMap<String, IntArray>()
    private var loaded = false
    private var blocked = false

    /** One account change or import at a time. */
    var busy = false
        private set
    var status = "Your account only changes when you press Wear or Reset"
        private set

    fun entries(): List<Entry> {
        load()
        return entries
    }

    fun face(id: String): IntArray? = faces[id]

    /** The front view of a saved skin, see [MinecraftSkinRules.Skin.front]. */
    fun front(id: String): IntArray? = fronts[id]

    /** The saved skin worn through this list in this game session, or null. */
    var wornId: String? = null
        private set

    private fun file(id: String): Path = dir.resolve("$id.png")

    /** Saved skins uploaded as textures for the 3D previews; null marks one that cannot be shown (64x32, unreadable). */
    private val textures = HashMap<String, Identifier?>()

    /** A saved skin's texture, uploaded on first use (client thread). Null falls back to the flat front view. */
    fun texture(id: String): Identifier? {
        if (id in textures) return textures[id]
        val made = try {
            val image = readFile(file(id))?.let { NativeImage.read(java.io.ByteArrayInputStream(it)) }
            if (image == null || image.width != 64 || image.height != 64) {
                image?.close()
                null
            } else {
                Identifier.fromNamespaceAndPath("geileraddons", "saved_skins/$id").also {
                    Minecraft.getInstance().textureManager.register(it, DynamicTexture({ "GeilerAddons saved skin $id" }, image))
                }
            }
        } catch (e: Exception) {
            note("SKIN_TEXTURE failed=${e.javaClass.simpleName}")
            null
        }
        textures[id] = made
        return made
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val result = ClientJsonFile.readResult(libraryPath, Library::class.java)
        if (!result.valid()) {
            blocked = true
            status = "The saved skin list could not be read; it is left untouched"
            note("SKIN_LIBRARY unreadable")
            return
        }
        for (entry in result.value?.skins.orEmpty()) {
            if (entry == null || !ID.matches(entry.id) || entries.size >= MAX_ENTRIES) continue
            val skin = readFile(file(entry.id))?.let(MinecraftSkinRules::read) ?: continue
            entry.name = MinecraftSkinRules.cleanName(entry.name)
            entries.add(entry)
            faces[entry.id] = skin.face
            fronts[entry.id] = skin.front
        }
    }

    private fun readFile(path: Path): ByteArray? = try {
        if (Files.isRegularFile(path) && Files.size(path) <= MinecraftSkinRules.MAX_BYTES) Files.readAllBytes(path) else null
    } catch (_: Exception) {
        null
    }

    private fun save(): Boolean {
        if (blocked) return false
        return try {
            AtomicFiles.writeString(libraryPath, ClientJsonFile.GSON.toJson(Library().also { it.skins = ArrayList(entries) }))
            true
        } catch (e: Exception) {
            note("SKIN_LIBRARY save failed=${e.javaClass.simpleName}")
            false
        }
    }

    /** Adds [png] to the list (or finds it there); null with [status] set when it cannot be kept. */
    private fun add(png: ByteArray, name: String, slim: Boolean?, url: String?): Entry? {
        load()
        val skin = MinecraftSkinRules.read(png)
        if (skin == null) {
            status = "Not a skin: use a 64x64 or 64x32 PNG up to 64 KB"
            return null
        }
        val id = MinecraftSkinRules.id(png)
        entries.firstOrNull { it.id == id }?.let { return it }
        if (blocked) return null
        if (entries.size >= MAX_ENTRIES) {
            status = "The skin list is full; remove one first"
            return null
        }
        val entry = Entry().also {
            it.id = id
            it.name = MinecraftSkinRules.cleanName(name)
            it.slim = slim ?: skin.slim
            it.url = url
        }
        try {
            AtomicFiles.writeBytes(file(id), png)
        } catch (e: Exception) {
            status = "Could not save the skin"
            note("SKIN_ADD failed=${e.javaClass.simpleName}")
            return null
        }
        entries.add(entry)
        faces[id] = skin.face
        fronts[id] = skin.front
        if (!save()) {
            entries.remove(entry)
            status = "Could not save the skin list"
            return null
        }
        note("SKIN_ADD count=${entries.size} slim=${entry.slim}")
        return entry
    }

    fun toggleVariant(entry: Entry) {
        entry.slim = !entry.slim
        entry.url = null
        save()
    }

    fun rename(entry: Entry, name: String) {
        val clean = MinecraftSkinRules.cleanName(name)
        if (blocked || clean.isBlank() || clean == entry.name) return
        val before = entry.name
        entry.name = clean
        if (save()) {
            status = "Renamed to $clean"
            note("SKIN_RENAME")
        } else {
            entry.name = before
            status = "Could not save the skin list"
        }
    }

    /** Adds the skin this account wears now (its public profile) to the list. */
    // shortcut: reads the public session profile, which Mojang caches for about a minute after a skin change; read the
    // authorized profile instead if that delay matters.
    fun saveCurrent() = copyPlayer(Minecraft.getInstance().user.name)

    fun remove(entry: Entry) {
        if (blocked || !entries.remove(entry)) return
        faces.remove(entry.id)
        fronts.remove(entry.id)
        textures.remove(entry.id)?.let { Minecraft.getInstance().textureManager.release(it) }
        if (save()) {
            try {
                Files.deleteIfExists(file(entry.id))
            } catch (_: Exception) {
                // A left-over picture does no harm; the list no longer names it.
            }
        }
        status = "Removed ${entry.name} from the list"
        note("SKIN_REMOVE count=${entries.size}")
    }

    fun pickFile() {
        if (busy) return
        busy = true
        status = "Pick a skin file…"
        fileWorker.execute {
            val picked = try {
                MemoryStack.stackPush().use { stack ->
                    val patterns = stack.mallocPointer(1)
                    patterns.put(stack.UTF8("*.png")).flip()
                    TinyFileDialogs.tinyfd_openFileDialog("Select Skin", null, patterns, "PNG skins (*.png)", false)
                }
            } catch (_: Throwable) {
                null
            }
            val path = picked?.let(Path::of)
            val bytes = path?.let(::readFile)
            onClient {
                busy = false
                if (path == null) {
                    status = "No file picked"
                } else if (bytes == null) {
                    status = "Could not read it: skins are PNG files up to 64 KB"
                } else {
                    add(bytes, path.fileName.toString(), null, null)?.let { status = "Added ${it.name}; press Wear to use it" }
                }
            }
        }
    }

    /** Dropped onto the screen. */
    fun importFile(path: Path) {
        if (busy) return
        busy = true
        fileWorker.execute {
            val bytes = readFile(path)
            onClient {
                busy = false
                if (bytes == null) status = "Could not read it: skins are PNG files up to 64 KB"
                else add(bytes, path.fileName.toString(), null, null)?.let { status = "Added ${it.name}; press Wear to use it" }
            }
        }
    }

    fun copyPlayer(name: String) {
        if (busy) return
        if (!MinecraftSkinRules.isPlayerName(name)) {
            status = "Type a Minecraft player name"
            return
        }
        busy = true
        status = "Looking up $name…"
        fileWorker.execute {
            var failure = "Could not get that skin"
            var skin: MinecraftSkinRules.RemoteSkin? = null
            var bytes: ByteArray? = null
            try {
                val lookup = MojangAccount.get(LOOKUP + name)
                val id = if (lookup.status == 200) MinecraftSkinRules.lookupId(lookup.text()) else null
                if (id == null) {
                    failure = if (lookup.status == 404) "No player called $name" else "Name lookup failed (HTTP ${lookup.status})"
                } else {
                    val profile = MojangAccount.get(SESSION + id)
                    skin = if (profile.status == 200) MinecraftSkinRules.sessionSkin(profile.text()) else null
                    if (skin == null) failure = "$name has no skin to copy (HTTP ${profile.status})"
                    else bytes = download(skin.url)
                }
                note("SKIN_COPY lookup=${lookup.status} found=${bytes != null}")
            } catch (e: Exception) {
                note("SKIN_COPY failed=${e.javaClass.simpleName}")
            }
            onClient {
                busy = false
                val data = bytes
                if (data == null) status = failure
                else add(data, name, skin?.slim, skin?.url)?.let { status = "Added ${it.name}; press Wear to use it" }
            }
        }
    }

    private fun download(url: String): ByteArray? {
        val answer = MojangAccount.get(url, MinecraftSkinRules.MAX_BYTES)
        return if (answer.status == 200) answer.body else null
    }

    /** Called only from a Wear click. */
    fun wear(entry: Entry) {
        val png = readFile(file(entry.id))
        if (png == null) {
            status = "That skin file is missing"
            return
        }
        val boundary = "geileraddons-${entry.id}-${System.nanoTime()}"
        val body = MinecraftSkinRules.uploadBody(boundary, entry.slim, png)
        change("WEAR", "Wearing ${entry.name}", entry) { token ->
            MojangAccount.authorized(token, SKINS) {
                it.header("Content-Type", "multipart/form-data; boundary=$boundary").POST(HttpRequest.BodyPublishers.ofByteArray(body))
            }
        }
    }

    /** Called only from a confirmed Reset click. */
    fun reset() {
        change("RESET", "Resetting your skin", null) { token -> MojangAccount.authorized(token, ACTIVE_SKIN) { it.DELETE() } }
    }

    /** Saves the worn skin, then runs [call]. */
    private fun change(action: String, doing: String, worn: Entry?, call: (String) -> MojangAccount.Answer) {
        if (busy) return
        load()
        busy = true
        status = "$doing…"
        val token = MojangAccount.token()
        val known = entries.mapNotNull { it.url }.toSet()
        MojangAccount.worker.execute {
            var current: MinecraftSkinRules.RemoteSkin? = null
            var previous: ByteArray? = null
            var readStatus = 0
            var readable = false
            try {
                val profile = MojangAccount.authorized(token, "") { it.GET() }
                readStatus = profile.status
                if (profile.status == 200) {
                    current = MinecraftSkinRules.activeSkin(profile.text())
                    val url = current?.url
                    if (url == null || url in known) {
                        readable = true
                    } else {
                        previous = download(url)
                        readable = previous != null
                    }
                }
            } catch (e: Exception) {
                note("SKIN_ACCOUNT action=$action read failed=${e.javaClass.simpleName}")
            }
            onClient {
                val saved = readable && (previous == null || add(previous!!, "Previous skin", current?.slim, current?.url) != null)
                if (!saved) {
                    busy = false
                    status = "Could not save your current skin first, so nothing changed" +
                        if (readStatus != 200 && readStatus != 0) " (HTTP $readStatus)" else ""
                    note("SKIN_ACCOUNT action=$action aborted read=$readStatus")
                } else {
                    MojangAccount.worker.execute { send(action, token, worn, call) }
                }
            }
        }
    }

    private fun send(action: String, token: String, worn: Entry?, call: (String) -> MojangAccount.Answer) {
        var answer: MojangAccount.Answer? = null
        try {
            answer = call(token)
            note("SKIN_ACCOUNT action=$action http=${answer.status}")
        } catch (e: Exception) {
            // The message can quote request details, so only the type is kept.
            note("SKIN_ACCOUNT action=$action failed=${e.javaClass.simpleName}")
        }
        onClient {
            busy = false
            val result = answer
            if (result != null && result.status in 200..299) {
                if (worn != null) {
                    worn.url = MinecraftSkinRules.activeSkin(result.text())?.url
                    save()
                }
                wornId = worn?.id
                status = "Done. Rejoin the server to see the new skin everywhere"
            } else {
                status = "Your skin was not changed" + (result?.let { " (HTTP ${it.status})" } ?: "")
            }
        }
    }

    private fun onClient(action: () -> Unit) = Minecraft.getInstance().execute(action)

    private fun note(line: String) = CosmeticsModule.INSTANCE.note(line)
}
