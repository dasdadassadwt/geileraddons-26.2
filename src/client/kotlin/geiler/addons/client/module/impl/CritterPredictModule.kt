package geiler.addons.client.module.impl

import geiler.addons.client.hunting.CapsuleFlight
import geiler.addons.client.hunting.Critter
import geiler.addons.client.hunting.CritterSpecies
import geiler.addons.client.module.BooleanSetting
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
import net.minecraft.world.phys.Vec3
import java.util.Locale

/** Draws a marker to aim at for each critter: throw a Critter Capsule at the marker and it meets the critter. */
class CritterPredictModule private constructor(private val s: Settings) : Module(
    "Critter Predict",
    "Shows where to aim your Critter Capsule to hit each critter.",
    Category.HUNTING,
    *s.spec.settings.toTypedArray(),
) {
    /** A critter with a marker. [height] is the part of its box aimed at, [lastClear] when a throw last had a free path. */
    private class Shown(val target: CapsuleTargets.Target, var height: Double, var lastClear: Long) {
        /** [height] approached step by step, so switching parts glides instead of jumping. */
        var shownHeight = height
        var previousHeight = height
    }

    private val diagnostics = moduleDiagnostics(Category.HUNTING, maxLineChars = 480)

    /** Checked against blocks once a tick; the aim itself is solved every frame. */
    private val shown = LinkedHashMap<Int, Shown>()
    private var clock = 0L
    private var excluded = 0
    private var outOfRange = 0
    private var blocked = 0

    init {
        group(*s.spec.groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && CritterSafari.inSafari()
    override fun inactiveReason(): String? = if (isEnabled() && !isActive()) "Not in the Critter Safari" else null

    override fun onEnable() = diagnostics.enable("range=${s.range.intValue()}")

    override fun onDisable() {
        shown.clear()
        diagnostics.disable()
    }

    override fun onWorldChanged() = shown.clear()

    /** Whether [critter] gets a marker (its own switch in the settings). */
    fun wants(critter: Critter): Boolean = s.critters[critter]?.value() ?: true

    /** Call every client tick, after [CapsuleTargets.tick]. */
    fun tick() {
        if (!isEnabled()) return
        val mc = Minecraft.getInstance()
        val level = mc.level
        val player = mc.player
        if (!isActive() || level == null || player == null) shown.clear() else refresh(level, player)
        diagnostics.advance()
        diagnostics.statusOnChangeBy(20L, { "${shown.size}/${CapsuleTargets.targets.size}/$blocked/$outOfRange/$excluded" }) {
            "active=${isActive()} markers=${shown.size} targets=${CapsuleTargets.targets.size} blocked=$blocked outOfRange=$outOfRange " +
                "excluded=$excluded delayTicks=${CapsuleTargets.delay} missAt10Ticks(led/unled)=${CapsuleTargets.accuracy()} " +
                "jitter(shown/raw)=${CapsuleTargets.jitter()}"
        }
    }

    private fun refresh(level: ClientLevel, player: LocalPlayer) {
        clock++
        excluded = 0
        outOfRange = 0
        blocked = 0
        val eye = player.eyePosition
        for (target in CapsuleTargets.targets) {
            val id = target.entity.id
            val old = shown[id]?.takeIf { it.target === target }
            if (!wants(target.critter)) {
                excluded++
                shown.remove(id)
                continue
            }
            val range = s.range.value() + if (old != null) RANGE_SLACK else 0.0
            if (target.box().center.distanceTo(eye) > range) {
                outOfRange++
                shown.remove(id)
                continue
            }
            // The height already in use goes first, so the marker does not jump between two that both work.
            val height = (listOfNotNull(old?.height) + HEIGHTS).firstOrNull { height ->
                aim(eye, target, height)?.let { CapsuleTargets.isClear(level, player, eye, it, target) } == true
            }
            when {
                height == null -> blocked++
                old != null -> { old.height = height; old.lastClear = clock }
                else -> shown[id] = Shown(target, height, clock)
            }
        }
        for (entry in shown.values) {
            entry.previousHeight = entry.shownHeight
            entry.shownHeight += (entry.height - entry.shownHeight) * HEIGHT_SHARE
        }
        // A twig in the way for a moment must not blink the marker.
        shown.values.removeIf { clock - it.lastClear > HOLD_TICKS || it.target !in CapsuleTargets.targets }
    }

    private fun aim(eye: Vec3, target: CapsuleTargets.Target, height: Double): CapsuleFlight.Aim? {
        val box = target.box()
        val point = Vec3(box.center.x, box.minY + box.ysize * height, box.center.z)
        return CapsuleFlight.aim(eye) { ticks -> point.add(target.leadAt(ticks)) }
    }

    fun render(context: LevelRenderContext) {
        if (!isActive() || shown.isEmpty()) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val eye = player.getEyePosition(partial)
        val view = player.getViewVector(partial)
        val camera = mc.gameRenderer.mainCamera()
        val origin = camera.position()
        val left = Vec3(camera.leftVector())
        val up = Vec3(camera.upVector())
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        for (entry in shown.values) {
            val height = entry.previousHeight + (entry.shownHeight - entry.previousHeight) * partial
            val aim = aim(eye, entry.target, height) ?: continue
            val box = entry.target.box()
            val distance = maxOf(box.center.distanceTo(eye), MIN_DISTANCE)
            val centre = eye.add(aim.direction.scale(distance)).subtract(origin)
            // Grows with distance, so the marker looks equally large near and far.
            val half = distance * HALF_SIZE_PER_BLOCK * s.size.value()
            val aimed = view.subtract(aim.direction).length() * distance <= half
            val argb = if (aimed) s.aimedColor.argb() else s.color.argb()

            if (s.showSpot.value()) {
                val lead = entry.target.leadAt(aim.ticks)
                val spot = box.move(lead).move(origin.scale(-1.0))
                // Fades in with the distance led, so a critter setting off or stopping does not make the box blink.
                val strength = ((lead.length() - FAINT_LEAD) / (FULL_LEAD - FAINT_LEAD)).coerceIn(0.0, 1.0)
                if (strength > 0.0) {
                    EspRenderer.renderBox(
                        pose, buffer, spot.minX, spot.minY, spot.minZ, spot.xsize, spot.ysize, spot.zsize,
                        withAlpha(argb, (0x30 * strength).toInt()), withAlpha(argb, (0xC0 * strength).toInt()), 1.5f,
                    )
                }
                val end = spot.center
                EspRenderer.renderLine(pose, buffer, centre.x, centre.y, centre.z, end.x, end.y, end.z, withAlpha(argb, 0x90), 1.5f)
            }
            // Color between black edges stands out on any background. Each layer sits a little nearer to draw on top.
            fun layer(depth: Int, outer: Double, inner: Double, color: Int) {
                val near = 1.0 - depth * LAYER_GAP
                EspRenderer.renderFacingFrame(pose, buffer, centre.scale(near), left, up, half * outer * near, half * inner * near, color)
            }
            layer(0, 1.2, 0.6, BLACK)
            layer(1, 1.0, 0.75, argb)
            layer(0, 0.35, 0.0, BLACK)
            layer(1, 0.2, 0.0, argb)
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    private fun withAlpha(argb: Int, alpha: Int): Int = (argb and 0x00FFFFFF) or (alpha shl 24)

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Critter Predict")
        val color = spec.color("color")
        val aimedColor = spec.color("aimedColor")
        val size = spec.slider("size")
        val range = spec.slider("range")
        val showSpot = spec.toggle("showSpot")
        val critters: Map<Critter, BooleanSetting> =
            CritterSpecies.all().associateWith { spec.toggle(it.name.lowercase(Locale.ROOT).replace(' ', '_')) }
    }

    companion object {
        @JvmField
        val INSTANCE = CritterPredictModule(Settings())

        /** Middle first, then high and low, for a critter half behind a ledge. */
        private val HEIGHTS = listOf(0.5, 0.8, 0.2)
        private const val HOLD_TICKS = 20
        private const val RANGE_SLACK = 2.0
        private const val HALF_SIZE_PER_BLOCK = 0.014
        private const val MIN_DISTANCE = 1.0
        private const val FAINT_LEAD = 0.3
        private const val FULL_LEAD = 1.0
        private const val HEIGHT_SHARE = 0.2
        private const val LAYER_GAP = 0.01
        private const val BLACK = 0xE0000000.toInt()
    }
}
