package geiler.addons.client.utility

import net.minecraft.client.Minecraft
import org.lwjgl.util.tinyfd.TinyFileDialogs
import kotlin.concurrent.thread

/**
 * Paths to programs and files on this PC, in `local-paths.json`. Kept out of the module config on purpose: a shared or
 * synced profile must never choose which program the mod starts. Client thread only.
 */
object LocalPaths {
    const val FILE = "local-paths.json"

    private class Saved(var paths: MutableMap<String, String> = mutableMapOf())

    private var saved: Saved? = null

    private fun data(): Saved = saved ?: (ClientJsonFile.read(ModPaths.fileOrNull(FILE), Saved::class.java) ?: Saved()).also { saved = it }

    fun get(key: String): String? = data().paths[key]?.takeIf { it.isNotBlank() }

    fun set(key: String, path: String?) {
        if (path == null) data().paths.remove(key) else data().paths[key] = path
        val file = ModPaths.fileOrNull(FILE) ?: return
        if (!ClientJsonFile.isLoadFailed(file)) ClientJsonFile.writeAsync(file, ClientJsonFile.GSON.toJson(data()))
    }

    /** Opens the system file dialog off the client thread; a chosen path is stored under [key], then [chosen] runs. */
    fun choose(key: String, title: String, chosen: (String) -> Unit) {
        thread(isDaemon = true, name = "geileraddons-file-dialog") {
            val picked = runCatching { TinyFileDialogs.tinyfd_openFileDialog(title, null, null, null, false) }.getOrNull()
            if (picked != null) {
                Minecraft.getInstance().execute {
                    set(key, picked)
                    chosen(picked)
                }
            }
        }
    }
}
