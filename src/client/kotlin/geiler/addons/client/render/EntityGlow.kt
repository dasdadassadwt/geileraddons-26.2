package geiler.addons.client.render

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap

/**
 * Glow outlines that modules ask for: each tick a module submits the entities it wants outlined, and
 * `EntityRendererGlowMixin` puts the colour into the entity's render state. Colours last one tick, so an entity id that
 * is reused by a new entity never inherits a glow.
 */
object EntityGlow {
    private val colors = Int2IntOpenHashMap()

    /** Start of the client tick, before any module submits. */
    fun beginTick() = colors.clear()

    /** Outlines [entityId] in [argb] this tick; a later submit for the same id wins. */
    fun submit(entityId: Int, argb: Int) {
        colors.put(entityId, argb)
    }

    /** The colour to outline [entityId] in, 0 for none. */
    @JvmStatic
    fun colorOf(entityId: Int): Int = colors.get(entityId)
}
