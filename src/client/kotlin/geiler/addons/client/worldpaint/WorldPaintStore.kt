package geiler.addons.client.worldpaint

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** The paint layers on disk and in memory, one file per island under `config/geileraddons/world-paint/`. */
object WorldPaintStore {
    private const val EXTENSION = ".paint"
    private const val SAVE_AFTER_MILLIS = 1500L

    /** The layer the chunk mesher draws; null when nothing is shown. */
    @Volatile
    private var visible: WorldPaintLayer? = null

    @Volatile
    private var visibleKey: String? = null

    // Client thread only.
    private val layers = LinkedHashMap<String, WorldPaintLayer>()
    private val dirty = HashSet<String>()
    private var scanned = false
    private var lastEditMillis = 0L

    /** `RenderSectionRegion.getBlockState`, on mesh threads. */
    @JvmStatic
    fun apply(pos: BlockPos, real: BlockState): BlockState = visible?.apply(pos, real) ?: real

    fun visible(): WorldPaintLayer? = visible

    /** The shown layer if it is island [key]'s, for the far terrain worker. */
    fun visible(key: String): WorldPaintLayer? = visible?.takeIf { visibleKey == key }

    fun show(key: String?, layer: WorldPaintLayer?) {
        visibleKey = key
        visible = layer
    }

    private fun directory(): Path = ModPaths.dir().resolve("world-paint")

    private fun file(key: String): Path = directory().resolve(key.replace('/', '~') + EXTENSION)

    /** An empty layer for a missing file, null for one that does not load (kept, backed up, never overwritten). */
    @JvmStatic
    fun read(path: Path): WorldPaintLayer? {
        if (!Files.exists(path)) return WorldPaintLayer()
        val layer = try {
            WorldPaintLayer.parse(String(Files.readAllBytes(path), StandardCharsets.UTF_8))
        } catch (_: IOException) {
            null
        }
        if (layer == null) ClientJsonFile.markLoadFailed(path) else ClientJsonFile.clearLoadFailed(path)
        return layer
    }

    /** The layer of island [key] (an `IslandKey.path()`), or null when its file does not load. */
    fun layer(key: String): WorldPaintLayer? =
        layers[key] ?: read(file(key))?.also { layers[key] = it }

    fun loaded(key: String): WorldPaintLayer? = layers[key]

    /** Every island that has a paint. The folder is read once; later islands are added as they are painted. */
    fun keys(): List<String> {
        if (!scanned) {
            scanned = true
            try {
                if (Files.isDirectory(directory())) {
                    Files.list(directory()).use { files ->
                        files.forEach { path ->
                            val name = path.fileName.toString()
                            if (name.endsWith(EXTENSION)) layer(name.removeSuffix(EXTENSION).replace('~', '/'))
                        }
                    }
                }
            } catch (_: IOException) {
                scanned = false
            }
        }
        return layers.filterValues { it.entries().isNotEmpty() }.keys.toList()
    }

    fun touched(key: String) {
        dirty.add(key)
        lastEditMillis = System.currentTimeMillis()
    }

    fun tick() {
        if (dirty.isNotEmpty() && System.currentTimeMillis() - lastEditMillis > SAVE_AFTER_MILLIS) saveAll()
    }

    fun saveAll() {
        for (key in dirty) layers[key]?.let { ClientJsonFile.writeAsync(file(key), it.serialize()) }
        dirty.clear()
    }
}
