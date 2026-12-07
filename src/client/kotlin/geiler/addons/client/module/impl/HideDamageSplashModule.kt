package geiler.addons.client.module.impl

import geiler.addons.client.combat.DamageSplash
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import java.util.function.Supplier

/**
 * Bounded per-world cache keyed by entity id and object-identity reference (`===`), avoiding repeated
 * string extraction, regex matching, or head texture lookups on unchanged entities every frame.
 */
class EntityRefCache<V>(private val maxEntries: Int = 1024) {
    private class Entry<V>(val ref: Any?, val value: V)

    private var lastLevel: Any? = null
    private val entries = object : LinkedHashMap<Int, Entry<V>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Entry<V>>): Boolean =
            size > maxEntries
    }

    fun getOrCompute(level: Any?, entityId: Int, ref: Any?, compute: Supplier<V>): V {
        if (level !== lastLevel) {
            lastLevel = level
            entries.clear()
        }
        val cached = entries[entityId]
        if (cached != null && cached.ref === ref) return cached.value
        val value = compute.get()
        entries[entityId] = Entry(ref, value)
        return value
    }

    fun clear() {
        lastLevel = null
        entries.clear()
    }

    fun size(): Int = entries.size
}

/** SkyHanni's Hide Damage Splash (LGPL-2.1, behavior ported): leaves every damage number name tag out of the world in SkyBlock. */
class HideDamageSplashModule private constructor() : Module(
    "Hide Damage Splash",
    "Hide all damage splashes anywhere in SkyBlock.",
    Category.COMBAT,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val splashVerdicts = EntityRefCache<Boolean>(MAX_VERDICT_CACHE)
    private var hidden = 0L

    override fun onEnable() {
        hidden = 0
        splashVerdicts.clear()
        diagnostics.enable("hide all damage splashes")
    }

    override fun onDisable() {
        splashVerdicts.clear()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        splashVerdicts.clear()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "inSkyblock=${SkyblockItems.inSkyblock()} hidden=$hidden suppressedEvents=$it" }
    }

    fun shouldHide(entity: Entity): Boolean {
        if (entity !is ArmorStand || !isEnabled() || entity.tickCount > 300 || !entity.isAlive) return false
        if (!SkyblockItems.inSkyblock()) return false
        val name = entity.customName ?: return false
        val isSplash = splashVerdicts.getOrCompute(entity.level(), entity.id, name) {
            DamageSplash.matches(ChatText.plain(name.string))
        }
        if (!isSplash) return false
        hidden++
        return true
    }

    companion object {
        private const val MAX_VERDICT_CACHE = 1024

        @JvmField
        val INSTANCE = HideDamageSplashModule()
    }
}
