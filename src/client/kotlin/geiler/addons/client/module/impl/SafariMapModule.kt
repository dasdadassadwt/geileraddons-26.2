package geiler.addons.client.module.impl

import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.IslandMap
import geiler.addons.client.hunting.SafariMapPicture
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import kotlin.math.floor

/** A map of the Critter Safari with you and every critter the client is rendering, each shown as its shard's head. */
class SafariMapModule private constructor(private val s: Settings) : Module(
    "Safari Map",
    "A Critter Safari map on your HUD with nearby critters shown as icons.",
    Category.HUNTING,
    *s.spec.settings.toTypedArray(),
), HudElement {
    private val diagnostics = moduleDiagnostics(Category.HUNTING)

    override fun isActive(): Boolean = isEnabled() && CritterSafari.inSafari()
    override fun inactiveReason(): String? = if (isEnabled() && !isActive()) "Not in the Critter Safari" else null

    override fun onEnable() = diagnostics.enable("size=${s.mapSize.intValue()} critters=${s.critters.value()} iconSize=${s.iconSize.intValue()}")
    override fun onDisable() = diagnostics.disable()

    /** Call every client tick. */
    fun diagnose() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.statusOnChange { "active=${isActive()} critters=${CritterSafari.sightings().size}" }
    }

    override fun id(): String = "safari_map"
    override fun displayName(): String = "Safari Map"
    override fun module(): Module = this
    override fun hudIslands(): Set<Island> = setOf(Island.SAFARI)
    override fun visible(): Boolean = isEnabled()
    override fun width(font: Font?): Int = s.mapSize.intValue()
    override fun height(font: Font?): Int = s.mapSize.intValue()
    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = render(graphics, font, x, y)

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        val size = s.mapSize.intValue()
        if (s.background.value()) MAP.background(graphics, x, y, size)
        MAP.picture(graphics, x, y, size)
        if (!CritterSafari.inSafari()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        if (s.critters.value()) {
            val iconSize = s.iconSize.value().toFloat()
            for (sighting in CritterSafari.sightings()) {
                val entity = sighting.body ?: sighting.label
                if (entity.isRemoved) continue
                val at = onPicture(level, entity, partial)
                MAP.icon(graphics, x, y, size, at.x, at.y, at.z, ShardIcons.icon(sighting.critter.bazaarId(), sighting.critter.name), iconSize)
            }
        }
        val player = mc.player ?: return
        val at = onPicture(level, player, partial)
        MAP.arrow(graphics, x, y, size, at.x, at.y, at.z, player.getViewYRot(partial))
    }

    /**
     * The entity lifted to the land above it, since the picture shows treetops and cave roofs, not what is under them.
     * Averaged over a few columns, or the marker would jump at every tree.
     */
    private fun onPicture(level: ClientLevel, entity: Entity, partial: Float): Vec3 {
        val at = entity.getPosition(partial)
        var sum = 0.0
        for (dx in -1..1) for (dz in -1..1) {
            val column = level.getHeight(Heightmap.Types.WORLD_SURFACE, floor(at.x).toInt() + dx * COLUMN_GAP, floor(at.z).toInt() + dz * COLUMN_GAP)
            sum += maxOf(at.y, column.toDouble())
        }
        return Vec3(at.x, sum / COLUMNS, at.z)
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Safari Map")
        val mapSize = spec.slider("mapSize")
        val critters = spec.toggle("critters")
        val iconSize = spec.slider("iconSize")
        val background = spec.toggle("background")
    }

    companion object {
        private const val COLUMN_GAP = 4
        private const val COLUMNS = 9
        private val MAP = IslandMap(
            Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/safari_map.png"), 400, SafariMapPicture.UP_YAW, SafariMapPicture::at,
        )

        @JvmField
        val INSTANCE = SafariMapModule(Settings())
    }
}
