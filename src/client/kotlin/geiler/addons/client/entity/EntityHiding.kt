package geiler.addons.client.entity

import geiler.addons.client.module.impl.AshfangHelperModule
import geiler.addons.client.module.impl.DamageIndicatorModule
import geiler.addons.client.module.impl.HideDamageSplashModule
import geiler.addons.client.module.impl.HidePlayersModule
import geiler.addons.client.module.impl.NoRenderModule
import net.minecraft.world.entity.Entity

/**
 * The one list of rules that leave an entity out of rendering, asked once per entity per frame by
 * `LevelExtractorNoRenderMixin`. Rules run in order and stop at the first that hides: the order matters, Damage
 * Indicator's rule counts Dummy splashes as a side effect, so a splash Ashfang hides first is not counted.
 */
object EntityHiding {
    /** Ordered rules with unique ids; [hides] walks an array, so it allocates nothing. */
    class RuleList<T> {
        private var ids = arrayOf<String>()
        private var rules = arrayOf<(T) -> Boolean>()

        fun add(id: String, rule: (T) -> Boolean) {
            require(id !in ids) { "entity hiding rule '$id' is already registered" }
            ids += id
            rules += rule
        }

        fun hides(value: T): Boolean {
            for (rule in rules) if (rule(value)) return true
            return false
        }

        fun ids(): List<String> = ids.toList()
    }

    private val list = RuleList<Entity>().apply {
        add("noRender") { NoRenderModule.INSTANCE.shouldCancelRender(it) }
        add("hidePlayers") { HidePlayersModule.INSTANCE.shouldHide(it) }
        add("ashfang") { AshfangHelperModule.INSTANCE.shouldHide(it) }
        add("damageIndicator") { DamageIndicatorModule.INSTANCE.shouldHide(it) }
        add("hideDamageSplash") { HideDamageSplashModule.INSTANCE.shouldHide(it) }
    }

    /** Adds a rule after the built-in ones. */
    fun register(id: String, rule: (Entity) -> Boolean) = list.add(id, rule)

    @JvmStatic
    fun hides(entity: Entity): Boolean = list.hides(entity)

    fun ids(): List<String> = list.ids()
}
