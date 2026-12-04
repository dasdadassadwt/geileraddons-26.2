package geiler.addons.client.module.impl

import geiler.addons.client.crimson.CrimsonGraph
import geiler.addons.client.crimson.MatriarchRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.utility.SkullTextures
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.AABB

/** Marks the Heavy Pearls in the Belly of the Beast and draws the way through them and back out. */
class MatriarchHelperModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Matriarch Helper",
    "Marks Heavy Pearls in the Belly of the Beast and draws a line through them.",
    Category.COMBAT,
    false,
    *spec.settings.toTypedArray(),
) {
    private val highlight = spec.toggle("highlight")
    private val highlightColor = spec.color("highlightColor")
    private val line = spec.toggle("line")
    private val simpleLine = spec.toggle("simpleLine")
    private val shortestDistance = spec.toggle("shortestDistance")
    private val lineColor = spec.color("lineColor")

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val pearls = ArrayList<Slime>()
    private var route = emptyList<MatriarchRules.Point>()
    private var lastLevel: ClientLevel? = null
    private var inCave = false
    private var ticks = 0
    private var exitNodes = 0

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && HypixelModApi.currentIsland() == Island.CRIMSON_ISLE

    override fun inactiveReason(): String? {
        if (!isEnabled() || isActive()) return null
        return HypixelModApi.reasonNotOn(Island.CRIMSON_ISLE)
    }

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "highlight=${highlight.value()} line=${line.value()} simple=${simpleLine.value()} " +
                "shortest=${shortestDistance.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() = reset()

    private fun reset() {
        pearls.clear()
        route = emptyList()
        inCave = false
        ticks = 0
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        if (level == null || player == null || !isActive()) {
            if (inCave) reset()
            return
        }
        if (++ticks < SCAN_TICKS) return
        ticks = 0
        val here = MatriarchRules.inBelly(SlayerSidebar.read(level.scoreboard))
        if (here != inCave) diagnostics.event("AREA inBelly=$here")
        if (!here) {
            reset()
            return
        }
        inCave = true
        scan(level, player)
        diagnostics.status {
            "inBelly=true pearls=${pearls.size} routePoints=${route.size} exitNodes=$exitNodes " +
                "graph=${CrimsonGraph.get()?.size() ?: 0} suppressedEvents=$it"
        }
    }

    private fun scan(level: ClientLevel, player: LocalPlayer) {
        val before = pearls.size
        pearls.clear()
        val area = AABB.ofSize(player.position(), SCAN_RANGE, SCAN_RANGE, SCAN_RANGE)
        for (stand in level.getEntities(EntityTypeTest.forClass(ArmorStand::class.java), area) { true }) {
            if (SkullTextures.textureHash(stand.getItemBySlot(EquipmentSlot.HEAD)) != PEARL_TEXTURE) continue
            // Several stacked stands share one slime; a decoration pearl in mid air has none.
            val slime = level.getEntities(EntityTypeTest.forClass(Slime::class.java), stand.boundingBox) { true }
                .firstOrNull() ?: continue
            if (slime !in pearls) pearls.add(slime)
        }
        if (pearls.size > MatriarchRules.MAX_PEARLS) {
            diagnostics.event("TOO_MANY pearls=${pearls.size}")
            pearls.clear()
        }
        if (pearls.size != before) diagnostics.event("PEARLS count=${pearls.size}")
        route = if (line.value()) plan(player) else emptyList()
    }

    private fun plan(player: LocalPlayer): List<MatriarchRules.Point> {
        val spots = pearls.map { MatriarchRules.Point(it.x, it.y + PEARL_LIFT, it.z) }
        val order = if (shortestDistance.value()) {
            MatriarchRules.shortest(MatriarchRules.Point(player.x, player.y, player.z), spots) { a, b ->
                val graph = CrimsonGraph.get()
                val goal = graph?.nearest(b.x, b.y, b.z)
                goal?.let { CrimsonGraph.route(a.x, a.y, a.z, it)?.length }
                    ?: Math.sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y) + (a.z - b.z) * (a.z - b.z))
            }
        } else {
            MatriarchRules.byHeight(spots)
        }
        if (simpleLine.value()) return order
        val exits = CrimsonGraph.get()?.named(MatriarchRules.EXIT_NODE).orEmpty()
        exitNodes = exits.size
        val exit = exits.firstOrNull() ?: return order
        val from = order.lastOrNull() ?: MatriarchRules.Point(player.x, player.y, player.z)
        val out = CrimsonGraph.route(from.x, from.y, from.z, exit)?.nodes?.drop(1).orEmpty()
        return order + out.map { MatriarchRules.Point(it.x + 0.5, it.y + 0.5, it.z + 0.5) }
    }

    fun render(context: LevelRenderContext) {
        if (!isActive() || !inCave) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val cam = client.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        if (highlight.value()) {
            for (pearl in pearls) {
                if (pearl.isRemoved) continue
                val box = ProjectedLabelRenderer.entityBox(pearl).inflate(BOX_GROW)
                EspRenderer.renderBox(
                    pose, buffer, box.minX - cam.x, box.minY - cam.y, box.minZ - cam.z, box.xsize, box.ysize, box.zsize,
                    highlightColor.argb(), highlightColor.argb(), LINE_WIDTH, true,
                )
            }
        }
        if (line.value() && route.isNotEmpty()) {
            val eye = player.getEyePosition(client.deltaTracker.getGameTimeDeltaPartialTick(true))
            var previous = MatriarchRules.Point(eye.x, eye.y - LINE_DROP, eye.z)
            for (point in route) {
                EspRenderer.renderLine(
                    pose, buffer, previous.x - cam.x, previous.y - cam.y, previous.z - cam.z,
                    point.x - cam.x, point.y - cam.y, point.z - cam.z, lineColor.argb(), PATH_WIDTH, true,
                )
                previous = point
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    companion object {
        private const val SCAN_TICKS = 5
        private const val SCAN_RANGE = 128.0
        private const val PEARL_LIFT = 1.2
        private const val LINE_DROP = 0.2
        private const val LINE_WIDTH = 2.0f
        private const val PATH_WIDTH = 5.0f
        private const val BOX_GROW = 0.002

        /** SkyHanni-REPO `constants/Skulls.json` (MIT) `HEAVY_PEARL` head, as a skin hash. */
        private const val PEARL_TEXTURE = "2dbd4e5d3d9c05a036fb62e6e70faf9e6f98d294f9d006781c144c9f15b87715"

        @JvmField
        val INSTANCE = MatriarchHelperModule(ModuleSettingsSpec.of("Matriarch Helper"))
    }
}
