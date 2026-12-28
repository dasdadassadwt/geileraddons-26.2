package geiler.addons.client.module.impl

import geiler.addons.client.diana.DianaCore
import geiler.addons.client.diana.DianaMobs
import geiler.addons.client.entity.EntityHiding
import geiler.addons.client.entity.RareMob
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EntityGlow
import geiler.addons.client.render.EntityLabelLines
import geiler.addons.client.tree.ChatText
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.world.entity.Entity

/**
 * Diana Mob Highlight: a glow and/or box around rare Diana mobs and the common ones you dug out, tracers to them, the
 * Siamese Lynx that can be hit right now, and a warning on rare mobs no shuriken has hit yet. Mobs come from
 * [DianaMobs]; the warning is a Damage Indicator line or floats on the mob.
 */
class DianaMobHighlightModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Diana Mob Highlight",
    "Highlights rare Diana mobs, your own Diana mobs and the Siamese Lynx you can hit.",
    Category.EVENTS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val inquisitor = spec.toggle("inquisitor")
    private val inquisitorColor = spec.color("inquisitorColor")
    private val king = spec.toggle("king")
    private val kingColor = spec.color("kingColor")
    private val manticore = spec.toggle("manticore")
    private val manticoreColor = spec.color("manticoreColor")
    private val sphinx = spec.toggle("sphinx")
    private val sphinxColor = spec.color("sphinxColor")
    private val ownMobs = spec.toggle("ownMobs")
    private val ownColor = spec.color("ownColor")
    private val style = spec.choice("style")
    private val boxFill = spec.slider("boxFill")
    private val lineWidth = spec.slider("lineWidth")
    private val hideOriginal = spec.toggle("hideOriginal")
    private val tracers = spec.toggle("tracers")
    private val tracerWidth = spec.slider("tracerWidth")
    private val lynx = spec.toggle("lynx")
    private val lynxColor = spec.color("lynxColor")
    private val hideWrongCats = spec.toggle("hideWrongCats")
    private val shuriken = spec.toggle("shuriken")
    private val shurikenInquisitor = spec.toggle("shurikenInquisitor")
    private val shurikenKing = spec.toggle("shurikenKing")
    private val shurikenManticore = spec.toggle("shurikenManticore")
    private val shurikenSphinx = spec.toggle("shurikenSphinx")

    private val diagnostics = moduleDiagnostics(Category.EVENTS, 8, 100L, 300)
    private val shown = ArrayList<LabeledMobTracker.Sighting<String>>()
    private val hidden = IntOpenHashSet()
    private val noShuriken = IntOpenHashSet()
    private var loggedUnpaired = ""
    private var loggedMissed = ""

    init {
        group(*spec.groups.toTypedArray())
        EntityHiding.register("dianaMobHighlight", ::hides)
        EntityLabelLines.register(DamageIndicatorModule.DIANA_SHURIKEN) { entity, out ->
            if (isEnabled() && entity.id in noShuriken) out.add(SHURIKEN_LINE)
        }
    }

    override fun onEnable() = diagnostics.enable("style=${style.value()} lynx=${lynx.value()} shuriken=${shuriken.value()}")

    override fun onDisable() {
        clear()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        clear()
        DianaMobs.onWorldChanged()
        super.onWorldChanged()
    }

    private fun clear() {
        shown.clear()
        hidden.clear()
        noShuriken.clear()
    }

    fun wantsLynx(): Boolean = isEnabled() && lynx.value()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        clear()
        if (!DianaCore.inHub()) return
        val glow = style.value() != BOX
        val box = style.value() != GLOW
        for (s in DianaMobs.sightings()) {
            if (s.body.isRemoved || !s.body.isAlive) continue
            val rare = DianaMobs.rareOf(s.tag)
            val color = colorOf(s.tag, rare) ?: continue
            if (rare == null && !DianaMobs.isOwn(s.body)) continue
            shown.add(s)
            if (glow) EntityGlow.submit(s.body.id, color.opaqueArgb())
            if (box && hideOriginal.value()) hidden.add(s.body.id)
            if (rare != null && wantsShuriken(rare) && !DianaMobs.hasShuriken(plainName(s.label))) noShuriken.add(s.body.id)
        }
        if (lynx.value()) for (id in DianaMobs.hittableCats()) EntityGlow.submit(id, lynxColor.opaqueArgb())
        DianaMobs.tracker.lastUnpaired.let { if (it.isNotEmpty() && it != loggedUnpaired) {
            loggedUnpaired = it
            diagnostics.event("UNPAIRED $it")
        } }
        DianaMobs.lastMissedRare.let { if (it != loggedMissed) {
            loggedMissed = it
            diagnostics.event("RARE_NOT_CLASSIFIED $it")
        } }
        diagnostics.status {
            "mobs=${DianaMobs.sightings().size} shown=${shown.size} hittable=${DianaMobs.hittableCats().size} " +
                "noShuriken=${noShuriken.size} scan=${DianaMobs.tracker.lastScan} suppressedEvents=$it"
        }
    }

    private fun plainName(label: Entity): String = label.customName?.let { ChatText.plain(it.string) } ?: ""

    /** The colour of a mob called [name], null when its switch is off. */
    private fun colorOf(name: String, rare: RareMob?): ColorSetting? = when (rare) {
        RareMob.MINOS_INQUISITOR -> inquisitorColor.takeIf { inquisitor.value() }
        RareMob.KING_MINOS -> kingColor.takeIf { king.value() }
        RareMob.MANTICORE -> manticoreColor.takeIf { manticore.value() }
        RareMob.SPHINX -> sphinxColor.takeIf { sphinx.value() }
        else -> ownColor.takeIf { ownMobs.value() && name.isNotEmpty() }
    }

    private fun wantsShuriken(mob: RareMob): Boolean = shuriken.value() && when (mob) {
        RareMob.MINOS_INQUISITOR -> shurikenInquisitor.value()
        RareMob.KING_MINOS -> shurikenKing.value()
        RareMob.MANTICORE -> shurikenManticore.value()
        else -> shurikenSphinx.value()
    }

    /** Hide Original Mob (Box style) and Hide Wrong Cats, asked by the shared entity hiding list. */
    private fun hides(entity: Entity): Boolean =
        isEnabled() && (entity.id in hidden || (hideWrongCats.value() && lynx.value() && DianaMobs.isWrongCat(entity)))

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || shown.isEmpty()) return
        val boxes = style.value() != GLOW
        if (!boxes && !tracers.value()) return
        val fillAlpha = (boxFill.value() / 100f * 255).toInt().coerceIn(0, 255) shl 24
        DianaMobs.tracker.render(
            context, shown, tracers.value(), lineWidth = lineWidth.value(),
            fillColor = { (rgbOf(it) and 0xFFFFFF) or fillAlpha },
            outlineColor = { rgbOf(it) or OPAQUE },
            tracerWidth = tracerWidth.value(),
            boxes = boxes,
        )
    }

    private fun rgbOf(name: String): Int = (colorOf(name, DianaMobs.rareOf(name)) ?: ownColor).opaqueArgb()

    companion object {
        private const val GLOW = "Glow"
        private const val BOX = "Box"
        private const val OPAQUE = 0xFF shl 24
        private const val SHURIKEN_LINE = "§c§m✯§r §cNo Shuriken"

        @JvmField
        val INSTANCE = DianaMobHighlightModule(ModuleSettingsSpec.of("Diana Mob Highlight"))
    }
}
