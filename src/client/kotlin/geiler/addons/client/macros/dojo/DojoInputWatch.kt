package geiler.addons.client.macros.dojo

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.module.impl.AutoClickerModule
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.Options

/**
 * Stops the Dojo Macro when the player takes over: any key or mouse button bound to moving, jumping, sneaking, sprinting,
 * attacking, using, dropping, the inventory or a hotbar slot, read from the physical keyboard and mouse (the macro's own clicks
 * go through the mouse handler and its walk through the input object, so they never show here). Turning the camera never counts.
 * A key already held when the test starts counts only once it was let go.
 */
object DojoInputWatch {
    private val heldAtStart = HashSet<String>()

    /** The first newly pressed key in [held], or null; keys in [heldAtStart] that are no longer held leave it. */
    @JvmStatic
    fun check(held: Set<String>, heldAtStart: MutableSet<String>): String? {
        heldAtStart.retainAll(held)
        return held.firstOrNull { it !in heldAtStart }
    }

    fun begin(mc: Minecraft) {
        heldAtStart.clear()
        heldAtStart.addAll(held(mc))
    }

    /** The name of a key the player pressed since the test started, or null. */
    fun pressed(mc: Minecraft): String? = check(held(mc), heldAtStart)

    private var watchedOptions: Options? = null
    private var watched: List<KeyMapping> = emptyList()

    /** The watched key mappings, built once per options object instead of a 20-element list every tick (S18-15). */
    private fun mappings(o: Options): List<KeyMapping> {
        if (watchedOptions !== o) {
            watched = listOf(o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint, o.keyAttack, o.keyUse,
                o.keyDrop, o.keyInventory) + o.keyHotbarSlots
            watchedOptions = o
        }
        return watched
    }

    private fun held(mc: Minecraft): Set<String> {
        val out = HashSet<String>()
        for (mapping in mappings(mc.options)) if (physical(mapping)) out.add(mapping.name)
        return out
    }

    private fun physical(mapping: KeyMapping): Boolean {
        val key = try {
            InputConstants.getKey(mapping.saveString())
        } catch (_: IllegalArgumentException) {
            return false
        }
        return key != InputConstants.UNKNOWN && AutoClickerModule.ClickKeys.held(key)
    }
}
