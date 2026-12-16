package geiler.addons.client.render

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.Entity

/**
 * Extra text lines other modules put on an entity's label. Damage Indicator draws them under its own label for the
 * entities it shows ([geiler.addons.client.module.impl.DamageIndicatorModule.showsLabelFor]); for any other entity the
 * owning module calls [drawFloating] itself.
 */
object EntityLabelLines {
    // Damage Indicator's label sizes, so the lines look the same with or without it.
    private const val SCALE = 0.75f
    private const val LINE_SIZE = 1.4f
    private const val LINE_PX = 9f
    private const val MIN_SCALE = 0.8f
    private const val MAX_SCALE = 2.4f
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** Ordered providers with unique ids. */
    class Providers<T> {
        private var ids = arrayOf<String>()
        private var providers = arrayOf<(T, MutableList<String>) -> Unit>()

        fun add(id: String, provider: (T, MutableList<String>) -> Unit) {
            require(id !in ids) { "label line provider '$id' is already registered" }
            ids += id
            providers += provider
        }

        @JvmOverloads
        fun collect(key: T, out: MutableList<String>, include: (String) -> Boolean = { true }) {
            for (i in providers.indices) if (include(ids[i])) providers[i](key, out)
        }
    }

    private val providers = Providers<Entity>()

    fun register(id: String, provider: (Entity, MutableList<String>) -> Unit) = providers.add(id, provider)

    /** Appends the lines for [entity] of every provider whose id [include] accepts to [out]; the caller clears [out]. */
    fun collect(entity: Entity, out: MutableList<String>, include: (String) -> Boolean = { true }) =
        providers.collect(entity, out, include)

    /** Draws [lines] floating above [entity], one per line height, for entities Damage Indicator does not show. */
    fun drawFloating(graphics: GuiGraphicsExtractor, entity: Entity, lines: List<String>) {
        if (lines.isEmpty()) return
        val client = Minecraft.getInstance()
        val camera = client.gameRenderer.mainCamera()
        val box = ProjectedLabelRenderer.entityBox(entity)
        val at = box.center.add(0.0, box.ysize / 2 + 0.5, 0.0)
        val scale = LINE_SIZE * SCALE
        for ((i, text) in lines.withIndex()) {
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, at, text, WHITE, scale, -(lines.size - 1 - i) * LINE_PX * scale, MIN_SCALE, MAX_SCALE)
        }
    }
}
