package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.tablist.CompactTabList
import geiler.addons.client.utility.SkyblockEligibility
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.player.Player
import java.util.Locale

/**
 * Boxes, tracers and name labels on real players (never NPCs), optionally only on chosen islands or for chosen names.
 * The full label is the tab list's own line: SkyBlock level, rank and name.
 */
class PlayerEspModule private constructor(private val s: Settings) : Module(
    "Player ESP",
    "Highlights real players with a box, a tracer and their full tab-list name. Can be limited to islands or names.",
    Category.VISUAL,
    false,
    *(s.spec.settings + s.islands.values).toTypedArray(),
) {
    private val diagnostics = moduleDiagnostics(Category.VISUAL)

    @Volatile private var targets: List<Player> = emptyList()

    init {
        group(*s.spec.groups.toTypedArray(), SettingGroup.folded("Only On Islands (none = every island)", *s.islands.values.toTypedArray()))
    }

    override fun onEnable() {
        diagnostics.enable("range=${s.range.intValue()} onlyPlayers=${names().size} islands=${selectedIslands().size}")
    }

    override fun onDisable() {
        diagnostics.disable()
        targets = emptyList()
    }

    override fun onWorldChanged() {
        targets = emptyList()
    }

    private fun names(): Set<String> = parseNames(s.onlyPlayers.value())

    private fun selectedIslands(): Set<String> = s.islands.filterValues { it.value() }.keys.mapTo(HashSet()) { it.name }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val self = client.player
        val connection = client.connection
        if (level == null || self == null || connection == null || DungeonContextTracker.inDungeon() ||
            !islandAllowed(selectedIslands(), HypixelModApi.currentIsland().name)
        ) {
            targets = emptyList()
            diagnostics.statusOnChange { "idle" }
            return
        }
        val only = names()
        val found = ArrayList<Player>()
        for (entity in level.players()) {
            if (entity === self || entity.isRemoved() || !entity.isAlive()) continue
            val real = SkyblockEligibility.isRealPlayer(entity.uuid) && connection.getPlayerInfo(entity.uuid) != null
            if (real && nameAllowed(only, entity.gameProfile.name)) found.add(entity)
        }
        targets = java.util.List.copyOf(found)
        diagnostics.statusOnChange { "active shown=${found.size}" }
    }

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || targets.isEmpty()) return
        val client = Minecraft.getInstance()
        val self = client.player ?: return
        val camera = client.gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val rangeSquared = s.range.intValue().toDouble() * s.range.intValue()
        val depth = s.depthCheck.value()
        var drew = false
        for (entity in targets) {
            if (entity.isRemoved() || !entity.isAlive() || self.distanceToSqr(entity) > rangeSquared) continue
            if (s.box.value()) {
                val b = ProjectedLabelRenderer.entityBox(entity)
                EspRenderer.renderBox(
                    context.poseStack(), buffers, b.minX - camera.x, b.minY - camera.y, b.minZ - camera.z,
                    b.xsize, b.ysize, b.zsize, s.fill.argb(), s.outline.argb(), 2.0f, depth,
                )
                drew = true
            }
            if (s.tracers.value()) {
                WorldTracer.draw(context.poseStack(), buffers, entity.position().add(0.0, entity.bbHeight / 2.0, 0.0), s.outline.argb(), 1.5f, depth)
                drew = true
            }
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || !s.names.value() || targets.isEmpty()) return
        val client = Minecraft.getInstance()
        val self = client.player ?: return
        val connection = client.connection ?: return
        val camera = client.gameRenderer.mainCamera()
        val partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(true)
        val rangeSquared = s.range.intValue().toDouble() * s.range.intValue()
        for (entity in targets) {
            if (entity.isRemoved() || !entity.isAlive() || self.distanceToSqr(entity) > rangeSquared) continue
            val tab = if (s.fullName.value()) connection.getPlayerInfo(entity.uuid)?.tabListDisplayName?.let { CompactTabList.legacy(it) } else null
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, client.font, entity.getPosition(partialTick).add(0.0, entity.bbHeight + 0.6, 0.0),
                tab ?: entity.gameProfile.name, s.outline.argb() or 0xFF000000.toInt(), s.nameScale.value(),
            )
        }
    }

    /** Declared in `module-settings.json`; the island switches are built here from the island list. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Player ESP")
        val range = spec.slider("range")
        val depthCheck = spec.toggle("depthCheck")
        val box = spec.toggle("box")
        val fill = spec.color("fill")
        val outline = spec.color("outline")
        val tracers = spec.toggle("tracers")
        val names = spec.toggle("names")
        val fullName = spec.toggle("fullName")
        val nameScale = spec.slider("nameScale")
        val onlyPlayers = spec.text("onlyPlayers")
        val islands: Map<Island, BooleanSetting> = Island.entries.filter { it != Island.OTHER && it != Island.NONE }
            .associateWith { BooleanSetting(it.label(), false) }
    }

    companion object {
        @JvmField
        val INSTANCE = PlayerEspModule(Settings())

        /** Names from a comma, space or semicolon separated list, lower case; empty means every player. */
        @JvmStatic
        fun parseNames(text: String?): Set<String> =
            (text ?: "").split(',', ';', ' ', '\n').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()

        @JvmStatic
        fun nameAllowed(only: Set<String>, name: String): Boolean = only.isEmpty() || name.lowercase(Locale.ROOT) in only

        /** [islands] are `Island` constant names; none selected means every island. */
        @JvmStatic
        fun islandAllowed(islands: Set<String>, island: String): Boolean = islands.isEmpty() || island in islands
    }
}
