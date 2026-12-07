package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.gui.MobPickerScreen
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.module.TextSetting
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.EntityHitResult
import org.lwjgl.glfw.GLFW
import java.util.Locale
import java.util.Random

/**
 * Trigger Bot: left clicks while the crosshair is on a mob, after a short reaction delay, at a random rate inside the
 * CPS range ([ClickTimingRules]). Real players, armor stands and dead mobs are never targets; invisible mobs are, since
 * Skyblock mobs are often an invisible base entity under a visible model. An optional mob list (chosen in a mob browser)
 * limits it to those mob types. An optional hold key limits it to while that key is down. Hypixel may punish automated
 * clicking.
 */
class TriggerBotModule private constructor() : Module(
    "Trigger Bot",
    "Clicks while your crosshair is on a mob, after a short reaction delay, at a human-like rate. Never targets players.",
    Category.COMBAT,
    false,
    holdKey, minCps, maxCps, reactionMin, reactionMax, waitCooldown, mobs,
    ModuleAction("Choose Mobs", "Open the mob browser and tick the mobs it clicks on. None ticked = every mob.",
        Runnable { INSTANCE.openPicker() }),
) {
    private val diagnostics = moduleDiagnostics(Category.COMBAT, 4, 200L, 300)
    private val schedule = ClickTimingRules.Schedule()
    private val rnd = Random()
    private var targetId = -1
    private var clicks = 0L
    private var targets = 0

    override fun onEnable() {
        reset()
        diagnostics.enable(settingsText())
    }

    override fun onDisable() {
        reset()
        diagnostics.event("DISABLE clicks=$clicks targets=$targets")
        diagnostics.disable()
    }

    private fun reset() {
        schedule.stop()
        targetId = -1
    }

    private fun settingsText() =
        "hold=${AutoClickerModule.ClickKeys.name(holdKey.value())} cps=${minCps.value()}-${maxCps.value()} " +
            "reaction=${reactionMin.intValue()}-${reactionMax.intValue()} waitCooldown=${waitCooldown.value()} " +
            "mobs=${TriggerBotRules.parseMobs(mobs.value()).size}"

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        val player = mc.player
        val hold = AutoClickerModule.ClickKeys.key(holdKey.value())
        val allowed = player != null && player.isAlive && mc.gui.screen() == null && (hold == null || AutoClickerModule.ClickKeys.held(hold))
        val entity = (mc.hitResult as? EntityHitResult)?.entity
        val kind = entity?.let { kindOf(it, player) }
        hit = kind?.name ?: "none"
        val typeId = entity?.let { BuiltInRegistries.ENTITY_TYPE.getKey(it.type).toString() } ?: ""
        val listed = TriggerBotRules.allowedType(TriggerBotRules.parseMobs(mobs.value()), typeId)
        if (kind == TriggerBotRules.Kind.MOB && !listed) hit = "UNLISTED"
        val target = if (allowed && entity != null && kind != null && TriggerBotRules.isTarget(kind) && listed) entity else null
        val now = System.currentTimeMillis()
        if (target == null) {
            if (schedule.running) diagnostics.event("TARGET_LOST clicks=$clicks")
            reset()
        } else if (target.id != targetId) {
            targetId = target.id
            targets++
            schedule.start(now, ClickTimingRules.between(reactionMin.intValue().toLong(), reactionMax.intValue().toLong(), rnd))
            diagnostics.event("TARGET type=${target.type.descriptionId.substringAfterLast('.')} targets=$targets")
        }
        if (target != null && (!waitCooldown.value() || player!!.getAttackStrengthScale(0f) >= 0.9f)) {
            val due = schedule.due(now) { ClickTimingRules.gap(minCps.value().toDouble(), maxCps.value().toDouble(), rnd) }
            repeat(due) { KeyMapping.click(InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_LEFT)) }
            clicks += due
        }
        diagnostics.statusOnChange {
            "allowed=$allowed hit=$hit onTarget=${target != null} targets=$targets clicks=$clicks settings{${settingsText()}}"
        }
    }

    /** Only the kind of the entity under the crosshair is kept (no names), for the STATUS line. */
    private var hit = "none"

    /**
     * Skyblock creatures are player entities that are not a real account (see [MobNames.isRealPlayer]), so only a real
     * person counts as a player here; the creature is a mob.
     */
    private fun kindOf(entity: Entity, self: Player?): TriggerBotRules.Kind = TriggerBotRules.classify(
        self = entity === self,
        realPlayer = entity is Player && MobNames.isRealPlayer(entity),
        armorStand = entity is ArmorStand,
        living = entity is LivingEntity,
        dead = entity is LivingEntity && (!entity.isAlive || entity.isDeadOrDying),
    )

    private fun openPicker() {
        val mc = Minecraft.getInstance()
        mc.gui.setScreen(MobPickerScreen(mc.gui.screen(), "Trigger Bot mobs", TriggerBotRules.parseMobs(mobs.value())) { picked ->
            mobs.setValue(picked.joinToString(","))
            diagnostics.event("MOBS_SET count=${picked.size}")
        })
    }

    companion object {
        private val holdKey = TextSetting("Hold Key", "Hold Key (empty = always on)", "", 64, true)
        private val minCps = NumberSetting("Min CPS", 1f, 20f, 8f, false)
        private val maxCps = NumberSetting("Max CPS", 1f, 20f, 11f, false)
        private val reactionMin = NumberSetting("Reaction Min (ms)", 0f, 500f, 120f, true)
        private val reactionMax = NumberSetting("Reaction Max (ms)", 0f, 500f, 220f, true)
        private val waitCooldown = BooleanSetting("Wait For Attack Cooldown", false)
        private val mobs = TextSetting("Mobs", "Mobs (empty = all; use Choose Mobs)", "", 2048)

        @JvmField
        val INSTANCE = TriggerBotModule()
    }
}

/** Trigger Bot's target rule without Minecraft types. */
object TriggerBotRules {
    enum class Kind { MOB, PLAYER, SELF, ARMOR_STAND, DEAD, OTHER }

    /** Only living mobs: never players, yourself, armor stands or dead entities. Invisible mobs count (Skyblock bases). */
    @JvmStatic
    fun isTarget(kind: Kind): Boolean = kind == Kind.MOB

    /** The kind of one entity from its flags; [realPlayer] is a person with an account, not a server's creature. */
    @JvmStatic
    fun classify(self: Boolean, realPlayer: Boolean, armorStand: Boolean, living: Boolean, dead: Boolean): Kind = when {
        self -> Kind.SELF
        realPlayer -> Kind.PLAYER
        armorStand -> Kind.ARMOR_STAND
        !living -> Kind.OTHER
        dead -> Kind.DEAD
        else -> Kind.MOB
    }

    /** The stored comma list as entity type ids: trimmed, lower case, `minecraft:` added when missing. */
    @JvmStatic
    fun parseMobs(text: String): List<String> = text.split(',').map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }.map { if (it.contains(':')) it else "minecraft:$it" }

    /** An empty list allows every mob type. */
    @JvmStatic
    fun allowedType(mobs: List<String>, typeId: String): Boolean = mobs.isEmpty() || typeId in mobs
}
