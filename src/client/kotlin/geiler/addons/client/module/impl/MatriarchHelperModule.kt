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
import java.util.UUID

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

    /** Bounded Heavy Pearl slime latch + negative-cached non-pearl stand head cache. */
    class PearlLatchCache(maxEntries: Int = MAX_CACHE) {
        private class CachedStand(val uuid: UUID, val headRef: Any?, val pearlHead: Boolean, var slimeId: Int = -1)

        private val latchedPearls = BoundedIntMap<UUID>(maxEntries)
        private val standCache = BoundedIntMap<CachedStand>(maxEntries)

        fun pearlCount(): Int = latchedPearls.size

        fun standCacheCount(): Int = standCache.size

        fun clear() {
            latchedPearls.clear()
            standCache.clear()
        }

        fun clearPearls() = latchedPearls.clear()

        fun prunePearls(keep: (Int, UUID) -> Boolean) = latchedPearls.prune(keep)

        fun pruneStands(keep: (Int, UUID) -> Boolean) = standCache.prune { id, s -> keep(id, s.uuid) }

        fun pearlEntries(): Set<Map.Entry<Int, UUID>> = latchedPearls.entries()

        /** Returns true only when [standId] has a Heavy Pearl head and is not already linked to a live latched pearl. */
        fun needsSlimeCheck(standId: Int, standUuid: UUID, headRef: Any?, isPearlHead: () -> Boolean): Boolean {
            var cached = standCache[standId]
            if (cached == null || cached.uuid != standUuid || cached.headRef !== headRef) {
                cached = CachedStand(standUuid, headRef, isPearlHead())
                standCache.put(standId, cached)
            }
            if (!cached.pearlHead) return false
            return !(cached.slimeId >= 0 && cached.slimeId in latchedPearls)
        }

        fun linkSlime(standId: Int, slimeId: Int, slimeUuid: UUID) {
            standCache[standId]?.slimeId = slimeId
            latchedPearls.put(slimeId, slimeUuid)
        }

        fun unlinkStand(standId: Int) {
            standCache[standId]?.slimeId = -1
        }
    }

    /** Recomputes the CrimsonGraph route only when the latched pearl set changes, flags/graph change, or player moves > 1.5 blocks. */
    class RouteGate {
        private var lastPearls: Map<Int, UUID> = emptyMap()
        private var lastX = Double.NaN
        private var lastY = Double.NaN
        private var lastZ = Double.NaN
        private var lastFlags = -1
        private var lastGraph: Any? = null
        private var valid = false

        fun clear() {
            lastPearls = emptyMap()
            lastX = Double.NaN
            lastY = Double.NaN
            lastZ = Double.NaN
            lastFlags = -1
            lastGraph = null
            valid = false
        }

        fun needsRecompute(pearls: Map<Int, UUID>, x: Double, y: Double, z: Double, flags: Int, graph: Any?): Boolean {
            if (!valid || flags != lastFlags || graph !== lastGraph || pearls != lastPearls) return true
            val dx = x - lastX
            val dy = y - lastY
            val dz = z - lastZ
            return dx * dx + dy * dy + dz * dz > REPLAN_DISTANCE_SQ
        }

        fun record(pearls: Map<Int, UUID>, x: Double, y: Double, z: Double, flags: Int, graph: Any?) {
            lastPearls = HashMap(pearls)
            lastX = x
            lastY = y
            lastZ = z
            lastFlags = flags
            lastGraph = graph
            valid = true
        }
    }

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val pearls = ArrayList<Slime>()
    private val pearlCache = PearlLatchCache(MAX_CACHE)
    private val routeGate = RouteGate()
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
        pearlCache.clear()
        routeGate.clear()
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
            if (inCave || pearlCache.standCacheCount() > 0 || pearlCache.pearlCount() > 0) reset()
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
        pearlCache.prunePearls { slimeId, uuid ->
            val entity = level.getEntity(slimeId)
            entity is Slime && !entity.isRemoved && entity.isAlive && entity.uuid == uuid
        }
        pearlCache.pruneStands { standId, uuid ->
            val entity = level.getEntity(standId)
            entity is ArmorStand && !entity.isRemoved && entity.isAlive && entity.uuid == uuid
        }
        val area = AABB.ofSize(player.position(), SCAN_RANGE, SCAN_RANGE, SCAN_RANGE)
        for (stand in level.getEntities(EntityTypeTest.forClass(ArmorStand::class.java), area) { true }) {
            val head = stand.getItemBySlot(EquipmentSlot.HEAD)
            if (!pearlCache.needsSlimeCheck(stand.id, stand.uuid, head) {
                    SkullTextures.textureHash(head) == PEARL_TEXTURE
                }
            ) {
                continue
            }
            // Several stacked stands share one slime; a decoration pearl in mid air has none.
            val slime = level.getEntities(EntityTypeTest.forClass(Slime::class.java), stand.boundingBox) { true }
                .firstOrNull()
            if (slime != null) {
                pearlCache.linkSlime(stand.id, slime.id, slime.uuid)
            } else {
                pearlCache.unlinkStand(stand.id)
            }
        }
        pearls.clear()
        for ((slimeId, _) in pearlCache.pearlEntries()) {
            val slime = level.getEntity(slimeId) as? Slime ?: continue
            pearls.add(slime)
        }
        if (pearls.size > MatriarchRules.MAX_PEARLS) {
            diagnostics.event("TOO_MANY pearls=${pearls.size}")
            pearls.clear()
            pearlCache.clearPearls()
        }
        if (pearls.size != before) diagnostics.event("PEARLS count=${pearls.size}")
        if (!line.value()) {
            route = emptyList()
            routeGate.clear()
            return
        }
        val pearlSnapshot = HashMap<Int, UUID>(pearlCache.pearlCount())
        for ((slimeId, uuid) in pearlCache.pearlEntries()) pearlSnapshot[slimeId] = uuid
        val flags = (if (simpleLine.value()) 1 else 0) or (if (shortestDistance.value()) 2 else 0)
        val graph = CrimsonGraph.get()
        if (routeGate.needsRecompute(pearlSnapshot, player.x, player.y, player.z, flags, graph)) {
            route = plan(player)
            routeGate.record(pearlSnapshot, player.x, player.y, player.z, flags, graph)
        }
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
                if (pearl.isRemoved || !pearl.isAlive) continue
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
        const val MAX_CACHE = 512
        const val REPLAN_DISTANCE_SQ = 1.5 * 1.5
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
