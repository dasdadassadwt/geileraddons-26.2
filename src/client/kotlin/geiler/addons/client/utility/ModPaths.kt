package geiler.addons.client.utility

import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Path

/** The one place that resolves the mod's `geileraddons` folder inside Fabric's config directory. */
object ModPaths {
    const val FOLDER = "geileraddons"

    /** The mod folder; needs a running Fabric loader (a bare harness without one throws). */
    @JvmStatic
    fun dir(): Path = FabricLoader.getInstance().configDir.resolve(FOLDER)

    /** The mod folder, or null while Fabric has no config path yet (a bare offline harness touching singletons throws NullPointerException or RuntimeException). */
    @JvmStatic
    fun dirOrNull(): Path? = try {
        FabricLoader.getInstance().configDir?.resolve(FOLDER)
    } catch (_: RuntimeException) {
        null
    }

    /** [name] below the mod folder (`name` may hold `/`); null when [dirOrNull] is. */
    @JvmStatic
    fun fileOrNull(name: String): Path? = dirOrNull()?.resolve(name)
}
