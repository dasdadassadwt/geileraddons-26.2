package geiler.addons.client.farming

import net.minecraft.world.item.ItemStack
import java.util.HashMap
import java.util.Optional
import java.util.UUID
import java.util.function.Supplier

/**
 * Client-thread cache for ArmorStand head classification, including negative results.
 *
 * [SHARED] is the instance production uses; [geiler.addons.client.module.impl.PestHighlighterModule] is its
 * only consumer and clears it on disable and world leave. The class stays instantiable so a test can
 * exercise it in isolation.
 */
class PestDetectionCache {
    private val entries = HashMap<UUID, Entry>()

    fun get(entityId: UUID, head: ItemStack, detector: Supplier<Optional<PestKind>>): Optional<PestKind> {
        val cached = entries[entityId]
        if (cached != null && ItemStack.matches(cached.head, head)) {
            return Optional.ofNullable(cached.kind)
        }

        val detected = detector.get()
        entries[entityId] = Entry(head.copy(), detected.orElse(null))
        return detected
    }

    fun retainAll(visibleEntities: MutableSet<UUID>) {
        entries.keys.retainAll(visibleEntities)
    }

    fun clear() {
        entries.clear()
    }

    private data class Entry(val head: ItemStack, val kind: PestKind?)

    companion object {
        /** The production cache; see the class comment. */
        @JvmField
        val SHARED = PestDetectionCache()
    }
}
