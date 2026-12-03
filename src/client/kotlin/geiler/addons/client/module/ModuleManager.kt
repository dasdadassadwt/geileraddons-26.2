package geiler.addons.client.module

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.macros.pathing.TerrainCache
import geiler.addons.client.macros.pathing.WalkGraphs
import java.util.Collections
import java.util.IdentityHashMap

object ModuleManager {
    private val modules = ArrayList<Module>()
    private val modulesView: List<Module> = Collections.unmodifiableList(modules)
    private val registeredModules: MutableSet<Module> =
        Collections.newSetFromMap(IdentityHashMap<Module, Boolean>())

    @JvmStatic
    fun register(module: Module?) {
        if (module == null) throw IllegalArgumentException("module must not be null")
        if (modules.any { it === module || it.name() == module.name() }) {
            throw IllegalArgumentException("Module already registered: ${module.name()}")
        }
        modules.add(module)
        registeredModules.add(module)
    }

    @JvmStatic
    fun modules(): List<Module> = modulesView

    @JvmStatic
    fun modules(category: Category?): List<Module> =
        if (category == Category.FAVORITES) {
            Collections.unmodifiableList(modules.filterTo(ArrayList()) {
                it.category().workspace == Workspace.NORMAL && geiler.addons.client.config.ClickGuiState.isFavorite(it)
            })
        } else {
            Collections.unmodifiableList(modules.filterTo(ArrayList()) { it.category() == category })
        }

    /** Tests registry membership without rebuilding and scanning a category list. */
    @JvmStatic
    fun contains(category: Category?, module: Module?): Boolean =
        module != null && registeredModules.contains(module) && module.category() == category

    /** Dispatches [Module.onWorldChanged] to every registered module on the client thread. */
    @JvmStatic
    fun dispatchWorldChanged() {
        for (module in modules) module.onWorldChanged()
    }

    /** Ends the client tick for every enabled module: idle diagnostics heartbeats and skipped clock advances. */
    @JvmStatic
    fun endClientTick() {
        for (module in modules) if (module.isEnabled()) module.endClientTick()
    }

    /** Dispatches [Module.onDisconnect] to every registered module on the client thread. */
    @JvmStatic
    fun dispatchDisconnect() {
        for (module in modules) module.onDisconnect()
        // These caches hold the old ClientLevel; no module owns them.
        ClientEntitySnapshot.clear()
        TerrainCache.clear()
        WalkGraphs.clear()
    }
}
