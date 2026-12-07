package geiler.addons.client.module.impl

import geiler.addons.client.fishing.WormholeRules
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f

/**
 * SkyHanni's Wormhole Finder (LGPL-2.1, behavior ported): while wearing Froggles on the Lotus Atoll or the Crimson Isle,
 * the arrows Hypixel shows near the player point at a wormhole; the matched wormholes get a waypoint and the nearest one
 * a guide line. A title warns when a nearby wormhole departs.
 */
class WormholeFinderModule private constructor(
    private val departureAlert: BooleanSetting,
) : Module(
    "Wormhole Finder",
    "Detect wormhole arrows and set a waypoint to the nearest wormhole.",
    Category.FISHING,
    false,
    departureAlert,
) {
    private val diagnostics = moduleDiagnostics(Category.FISHING, 8, 100L, 300)
    private var matched: List<Vec3> = emptyList()
    private var target: Vec3? = null
    private var lastPlayer: Vec3? = null
    private var lastAlertAt = Long.MIN_VALUE / 2
    private var lastIsland = Island.NONE
    private var ticks = 0
    private var arrowsSeen = 0
    private var alerts = 0

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        departureAlert -> "Show a title alert when a nearby wormhole departs."
        else -> null
    }

    override fun onEnable() {
        clear()
        diagnostics.enable("departureAlert=${departureAlert.value()}")
    }

    override fun onDisable() {
        clear()
        diagnostics.disable()
    }

    private fun clear() {
        matched = emptyList()
        target = null
        lastPlayer = null
    }

    private fun active(): Boolean {
        if (!isEnabled()) return false
        val island = HypixelModApi.currentIsland()
        if (island != Island.LOTUS_ATOLL && island != Island.CRIMSON_ISLE) return false
        val helmet = Minecraft.getInstance().player?.getItemBySlot(EquipmentSlot.HEAD) ?: return false
        return WormholeRules.isFroggles(SkyblockItems.skyBlockId(helmet))
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val island = HypixelModApi.currentIsland()
        if (island != lastIsland) {
            lastIsland = island
            clear()
        }
        if (++ticks < 10) return
        ticks = 0
        val player = Minecraft.getInstance().player
        val level = Minecraft.getInstance().level
        if (!active() || player == null || level == null) {
            diagnostics.statusOnChange { "island=$island froggles=false matched=0" }
            return
        }
        val here = player.position()
        val arrows = level.getEntitiesOfClass(Display.TextDisplay::class.java, AABB.ofSize(here, 6.0, 6.0, 6.0)) {
            it.distanceToSqr(here) <= 9.0
        }
        arrowsSeen = arrows.size
        val wormholes = WormholeRules.wormholes(island)
        matched = arrows.mapNotNull { arrow ->
            val rotation = arrow.renderState()?.transformation()?.get(1f)?.leftRotation()
            val forward = Vector3f(0f, 1f, 0f)
            if (rotation != null) rotation.transform(forward) else forward.set(0f, 0f, 1f)
            WormholeRules.match(arrow.position(), forward.x.toDouble(), forward.z.toDouble(), wormholes)
        }.distinct()
        if (matched.isNotEmpty()) {
            val nearest = matched.minBy { it.distanceToSqr(here) }
            if (nearest != target) {
                target = nearest
                diagnostics.event("TARGET at=${nearest.x.toInt()},${nearest.y.toInt()},${nearest.z.toInt()} arrows=${arrows.size} matched=${matched.size}")
            }
        } else {
            val last = lastPlayer
            val moving = last != null && (here.x - last.x).let { it * it } + (here.z - last.z).let { it * it } > 0.25
            if (arrows.isNotEmpty() && !moving) target = null
        }
        // SkyHanni drops the path once the player reaches the wormhole.
        target?.let { if (it.distanceToSqr(here) < 9.0) target = null }
        lastPlayer = here
        diagnostics.statusOnChange { "island=$island froggles=true arrows=$arrowsSeen matched=${matched.size} target=${target != null} alerts=$alerts" }
    }

    fun onSound(soundId: String, pitch: Float) {
        if (!departureAlert.value() || soundId != WormholeRules.DEPARTURE_SOUND || pitch != WormholeRules.DEPARTURE_PITCH || !active()) return
        val now = System.currentTimeMillis()
        if (now - lastAlertAt < 3000) return
        lastAlertAt = now
        alerts++
        TitleAlertStack.show(Component.literal("§cWormhole closed!"), null, 20)
        diagnostics.event("DEPARTED alerts=$alerts")
    }

    fun render(context: LevelRenderContext) {
        if (matched.isEmpty() && target == null || !active()) return
        val camera = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        for (w in matched) {
            EspRenderer.renderBox(
                context.poseStack(), buffers, w.x - camera.x, w.y - camera.y, w.z - camera.z, 1.0, 1.0, 1.0,
                FILL, OUTLINE, 2f, false,
            )
        }
        // shortcut: a straight guide line instead of SkyHanni's island-graph path; add graph paths if the line misleads.
        target?.let { WorldTracer.draw(context.poseStack(), buffers, it.add(0.5, 0.5, 0.5), OUTLINE, 2f) }
        GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (matched.isEmpty() || !active()) return
        val client = Minecraft.getInstance()
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        for (w in matched) {
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, w.add(0.5, 1.5, 0.5), "§dWormhole", LABEL, 1.5f)
        }
    }

    companion object {
        private const val FILL = 0x55FF55FF
        private const val OUTLINE = 0xFFFF55FF.toInt()
        private const val LABEL = 0xFFFF55FF.toInt()

        @JvmField
        val INSTANCE = WormholeFinderModule(BooleanSetting("Departure Alert", true))
    }
}
