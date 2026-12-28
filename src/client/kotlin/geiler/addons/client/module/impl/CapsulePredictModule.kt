package geiler.addons.client.module.impl

import geiler.addons.client.hunting.CapsuleFlight
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** Shows where the Critter Capsule in hand would land if thrown now, and whether it would hit a critter. */
class CapsulePredictModule private constructor(private val s: Settings) : Module(
    "Capsule Predict",
    "Shows where your Critter Capsule will land.",
    Category.HUNTING,
    s.showPath, s.landColor, s.hitColor,
) {
    /** A throw's path and how it ends: on [critter] (its box), on a block at [landing], or neither within the longest flight. */
    private class Throw(val path: List<Vec3>, val critter: AABB?, val landing: BlockHitResult?)

    private val diagnostics = moduleDiagnostics(Category.HUNTING)
    private var lastResult = "none"

    override fun isActive(): Boolean = isEnabled() && CritterSafari.inSafari()
    override fun inactiveReason(): String? = if (isEnabled() && !isActive()) "Not in the Critter Safari" else null

    override fun onEnable() {
        lastResult = "none"
        diagnostics.enable("path=${s.showPath.value()}")
    }

    override fun onDisable() = diagnostics.disable()

    /** Call every client tick while enabled. */
    fun diagnose() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.statusOnChangeBy(20L, { lastResult }) {
            "active=${isActive()} result=$lastResult targets=${CapsuleTargets.targets.size} delayTicks=${CapsuleTargets.delay}"
        }
    }

    fun render(context: LevelRenderContext) {
        lastResult = "none"
        if (!isActive() || !CapsuleTargets.holding()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        val thrown = predict(level, player, mc.deltaTracker.getGameTimeDeltaPartialTick(false))
        val argb = if (thrown.critter != null) s.hitColor.argb() else s.landColor.argb()
        lastResult = if (thrown.critter != null) "critter" else if (thrown.landing != null) "block" else "far"

        val camera = mc.gameRenderer.mainCamera()
        val origin = camera.position()
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        if (s.showPath.value()) {
            // Seen from the eye it leaves, the path is a flat streak. Starting it at the hand shows its curve and depth.
            val hand = Vec3(camera.leftVector()).scale(-HAND_SIDE).add(Vec3(camera.upVector()).scale(-HAND_DOWN))
            val last = thrown.path.lastIndex
            val points = (1..last).map { i ->
                val away = 1.0 - i.toDouble() / last
                thrown.path[i].subtract(origin).add(hand.scale(away * away))
            }
            EspRenderer.renderTube(pose, buffer, points, PATH_RADIUS, argb, true)
        }
        thrown.critter?.let {
            val fill = (argb and 0x00FFFFFF) or (0x40 shl 24)
            EspRenderer.renderBox(
                pose, buffer, it.minX - origin.x, it.minY - origin.y, it.minZ - origin.z, it.xsize, it.ysize, it.zsize, fill, argb, BOX_LINE_WIDTH,
            )
        }
        thrown.landing?.let { hit ->
            // Rings lying on the block face that is hit, so the marker shows the surface too.
            val normal = Vec3.atLowerCornerOf(hit.direction.unitVec3i)
            val across = if (hit.direction.axis.isVertical) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
            val along = normal.cross(across)
            val centre = hit.location.subtract(origin).add(normal.scale(PATH_RADIUS))
            for (radius in LANDING_RADII) {
                val ring = (0..RING_POINTS).map {
                    val angle = Math.PI * 2.0 * it / RING_POINTS
                    centre.add(across.scale(Math.cos(angle) * radius)).add(along.scale(Math.sin(angle) * radius))
                }
                EspRenderer.renderTube(pose, buffer, ring, PATH_RADIUS, argb, false)
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    private fun predict(level: ClientLevel, player: LocalPlayer, partial: Float): Throw {
        val eye = player.getEyePosition(partial)
        val direction = player.getViewVector(partial)
        val boxes = CapsuleTargets.targets.map { it to it.box() }
        val path = arrayListOf(eye)
        for (tick in 1..CapsuleFlight.MAX_TICKS) {
            val from = path.last()
            val to = CapsuleFlight.point(eye, direction, tick.toDouble())
            val block = CapsuleTargets.blockHit(level, player, from, to)
            val end = block?.location ?: to

            var hit: Vec3? = null
            var hitBox: AABB? = null
            for ((target, box) in boxes) {
                // Where the critter will be by then, so aiming at its Critter Predict marker reads as a hit.
                val reach = box.move(target.leadAt(tick.toDouble())).inflate(HIT_MARGIN)
                val at = if (reach.contains(from)) from else reach.clip(from, end).orElse(null) ?: continue
                if (hit == null || at.distanceToSqr(from) < hit.distanceToSqr(from)) {
                    hit = at
                    hitBox = box
                }
            }
            path.add(hit ?: end)
            if (hit != null || block != null) return Throw(path, hitBox, block)
        }
        return Throw(path, null, null)
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        private val spec = ModuleSettingsSpec.of("Capsule Predict")
        val showPath = spec.toggle("showPath")
        val landColor = spec.color("landColor")
        val hitColor = spec.color("hitColor")
    }

    companion object {
        @JvmField
        val INSTANCE = CapsulePredictModule(Settings())

        private const val HAND_SIDE = 0.35
        private const val HAND_DOWN = 0.3
        private const val PATH_RADIUS = 0.03
        private const val BOX_LINE_WIDTH = 2.0f
        private const val RING_POINTS = 24
        private val LANDING_RADII = doubleArrayOf(0.35, 0.12)
        private const val HIT_MARGIN = 0.1
    }
}
