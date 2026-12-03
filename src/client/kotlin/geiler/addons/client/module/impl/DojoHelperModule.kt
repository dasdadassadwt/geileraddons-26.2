package geiler.addons.client.module.impl

import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.render.TracerGeometry
import geiler.addons.client.dojo.DojoRules
import geiler.addons.client.dojo.DojoRules.Test
import geiler.addons.client.dojo.DojoSession
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale

/**
 * Crimson Isle Dojo test helpers, after Skyblocker's `skyblock/crimson/dojo` (LGPL-3.0). Force: hit timers and red
 * boxes on negative zombies. Stamina: wall holes, green when coming at you. Mastery: block order and time to red.
 * Discipline: boxes on the zombies the held sword can hit. Swiftness: the newest wool block. Control: where to aim at
 * the Wither Skeleton. Tenacity: fireball paths and landing blocks. Skyblocker makes zombies glow; this mod boxes them.
 * The tracking lives in [DojoSession], shared with the Dojo Macro; this module draws it.
 */
class DojoHelperModule private constructor(private val s: Settings) : Module(
    "Dojo Helper",
    "Skyblocker's Crimson Isle Dojo helpers: Force, Stamina, Mastery, Discipline, Swiftness, Control and Tenacity.",
    Category.MISCELLANEOUS,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)

    init {
        DojoSession.users.add { isEnabled() }
        DojoSession.logs.add { if (isEnabled()) diagnostics.event(it) }
    }

    override fun onEnable() {
        diagnostics.enable(Test.entries.drop(1).joinToString(" ") { "${it.title.lowercase(Locale.ROOT)}=${enabled(it)}" })
    }

    override fun onDisable() {
        diagnostics.disable()
    }

    private fun enabled(t: Test): Boolean = when (t) {
        Test.NONE -> false
        Test.FORCE -> s.force.value()
        Test.STAMINA -> s.stamina.value()
        Test.MASTERY -> s.mastery.value()
        Test.DISCIPLINE -> s.discipline.value()
        Test.SWIFTNESS -> s.swiftness.value()
        Test.CONTROL -> s.control.value()
        Test.TENACITY -> s.tenacity.value()
    }

    /** The test being drawn: the running one when its helper toggle is on. */
    private fun shown(): Test = if (isEnabled() && DojoSession.live() && enabled(DojoSession.test)) DojoSession.test else Test.NONE

    // The client hooks call these; the session does the tracking for every user.
    override fun onWorldChanged() = DojoSession.onWorldChanged()
    fun onChatMessage(message: String) = DojoSession.onChatMessage(message)
    fun onEntityLoad(entity: Entity) = DojoSession.onEntityLoad(entity)
    fun onEntityUnload(entity: Entity) = DojoSession.onEntityUnload(entity)
    fun onAttack(entity: Entity) = DojoSession.onAttack(entity)
    fun onBlockChanged(pos: BlockPos, new: BlockState) = DojoSession.onBlockChanged(pos, new)
    fun onParticle(packet: ClientboundLevelParticlesPacket) = DojoSession.onParticle(packet)

    fun tick() {
        DojoSession.tick()
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.statusOnChange { DojoSession.status() }
    }

    // ---- drawing ----

    fun render(context: LevelRenderContext) {
        val test = shown()
        if (test == Test.NONE) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val camera = mc.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        fun box(b: AABB, fill: Int, line: Int, width: Float, depth: Boolean) = EspRenderer.renderBox(pose, buffers,
            b.minX - camera.x, b.minY - camera.y, b.minZ - camera.z, b.xsize, b.ysize, b.zsize, fill, line, width, depth)
        fun line(a: Vec3, b: Vec3, color: Int, width: Float) = EspRenderer.renderLine(pose, buffers,
            a.x - camera.x, a.y - camera.y, a.z - camera.z, b.x - camera.x, b.y - camera.y, b.z - camera.z, color, width)
        when (test) {
            Test.FORCE -> DojoSession.forEachTagged(Zombie::class.java) { zombie, tag ->
                if (DojoRules.forceNegative(tag)) box(ProjectedLabelRenderer.entityBox(zombie), 0x30FF0000, 0xFFFF0000.toInt(), 2f, false)
            }
            Test.DISCIPLINE -> {
                val held = SkyblockItems.readTag(player.mainHandItem)?.let { SkyblockItemIds.id(it) } ?: ""
                val color = DojoRules.disciplineColor(held)
                if (color != 0) DojoSession.forEachTagged(Zombie::class.java) { zombie, tag ->
                    if (DojoRules.disciplineMatches(held, tag)) box(ProjectedLabelRenderer.entityBox(zombie), color and 0x30FFFFFF, color, 2f, false)
                }
            }
            Test.SWIFTNESS -> DojoSession.swiftnessBlock?.let { box(AABB(it), 0x8000FF00.toInt(), 0, 0f, false) }
            Test.MASTERY -> {
                val order = DojoSession.masteryOrder
                order.firstOrNull()?.let { first ->
                    val ends = TracerGeometry.endpoints(camera, mc.gameRenderer.mainCamera().forwardVector(), Vec3.atCenterOf(first), 0.5)
                    EspRenderer.renderLine(pose, buffers, ends.start.x, ends.start.y, ends.start.z, ends.end.x, ends.end.y, ends.end.z,
                        0xFFC0C0C0.toInt(), 2f)
                }
                if (order.size >= 2) line(Vec3.atCenterOf(order[0]), Vec3.atCenterOf(order[1]), 0xFFC0C0C0.toInt(), 2f)
            }
            Test.STAMINA -> {
                val p = player.blockPosition()
                for (hole in DojoSession.staminaHoles) {
                    val incoming = DojoRules.incoming(hole, DojoSession.staminaDirections[hole], p.x, p.z)
                    box(hole, if (incoming) 0x4D00FF00 else 0x4DFFA300, 0, 0f, false)
                }
            }
            Test.CONTROL -> DojoSession.controlAim(partial())?.let { aim ->
                val target = AABB(aim.add(-0.5, -0.5, -0.5), aim.add(0.5, 0.5, 0.5))
                val eye = player.getEyePosition(partial())
                val looking = target.clip(eye, eye.add(player.getViewVector(partial()).scale(30.0))).isPresent
                box(target, 0, if (looking) 0xFF00FF00.toInt() else 0xFFC0C0C0.toInt(), 3f, false)
            }
            Test.TENACITY -> for ((fireball, start) in DojoSession.fireballs) {
                val offset = DojoSession.fireballOffsets[fireball] ?: Vec3.ZERO
                val from = start.add(offset)
                val delta = fireball.position().add(offset).subtract(from)
                if (delta.length() <= 0.02) continue
                val to = from.add(delta.scale(100.0))
                line(from, to, 0xFFFF0000.toInt(), 3f)
                val hit = mc.level?.clip(ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, fireball))
                if (hit is BlockHitResult && hit.type == HitResult.Type.BLOCK) box(AABB(hit.blockPos), 0x80FF0000.toInt(), 0, 0f, true)
            }
            Test.NONE -> {}
        }
        GeilerAddonsRenderTypes.endBatches(buffers)
    }

    /** Timers as world labels through the shared projected-label renderer. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        val test = shown()
        if (test == Test.NONE) return
        val mc = Minecraft.getInstance()
        if (mc.gui.hud.isHidden) return
        val camera = mc.gameRenderer.mainCamera()
        val now = System.currentTimeMillis()
        when (test) {
            Test.FORCE -> for ((zombie, end) in DojoSession.forceZombies) {
                if (zombie.isRemoved) continue
                val seconds = maxOf((end - now) / 1000f, 0f)
                val color = when { seconds > 1 -> 0xFF55FF55.toInt(); seconds > 0 -> 0xFFFFFF55.toInt(); else -> 0xFFFF5555.toInt() }
                ProjectedLabelRenderer.drawFloatingText(graphics, camera, mc.font, zombie.getEyePosition(partial()),
                    String.format(Locale.ROOT, "%.1f", seconds), color, 1.5f)
            }
            Test.MASTERY -> for (pos in DojoSession.masteryOrder) {
                val seconds = maxOf(((DojoSession.masteryEnd[pos] ?: now) - now) / 1000f, 0f)
                ProjectedLabelRenderer.drawFloatingText(graphics, camera, mc.font, Vec3.atCenterOf(pos.above()),
                    String.format(Locale.ROOT, "%.2f", seconds), 0xFFFFFFFF.toInt(), 2.0f)
            }
            else -> {}
        }
    }

    private fun partial(): Float = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Dojo Helper")
        val force = spec.toggle("force")
        val stamina = spec.toggle("stamina")
        val mastery = spec.toggle("mastery")
        val discipline = spec.toggle("discipline")
        val swiftness = spec.toggle("swiftness")
        val control = spec.toggle("control")
        val tenacity = spec.toggle("tenacity")
    }

    companion object {
        @JvmField
        val INSTANCE = DojoHelperModule(Settings())
    }
}
