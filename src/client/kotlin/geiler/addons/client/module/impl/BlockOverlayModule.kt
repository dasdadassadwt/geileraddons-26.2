package geiler.addons.client.module.impl

import com.mojang.math.Axis
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.shapes.CollisionContext

/**
 * Replaces the vanilla block outline with a configurable outline and fill. Selection always follows the player's own
 * hit result, so it stays on the player's target even while Freecam moves the camera.
 */
class BlockOverlayModule private constructor(settings: Settings) : Module(
    "Block Overlay",
    "Draws a custom outline and fill on the block you look at, replacing the vanilla outline.",
    Category.VISUAL,
    false,
    settings.boxEntity,
    settings.wireColor,
    settings.fillColor,
    settings.wireWidth,
    settings.wirePhase,
    settings.fillPhase,
    settings.dynamicPhase,
) {
    private val boxEntity = settings.boxEntity
    private val wireColor = settings.wireColor
    private val fillColor = settings.fillColor
    private val wireWidth = settings.wireWidth
    private val wirePhase = settings.wirePhase
    private val fillPhase = settings.fillPhase
    private val dynamicPhase = settings.dynamicPhase
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 100L, 320)
    private var drawnFrames = 0L
    private var cancelledOutlines = 0L
    private var lastTarget = "none"

    override fun onEnable() {
        drawnFrames = 0L
        cancelledOutlines = 0L
        lastTarget = "none"
        diagnostics.enable(settingsLine())
    }

    override fun onDisable() {
        diagnostics.event("DISABLE drawnFrames=$drawnFrames cancelledOutlines=$cancelledOutlines")
        diagnostics.disable()
    }

    /** Called by the shared client tick registration for the bounded status heartbeat. */
    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status {
            "enabled=true target=$lastTarget drawnFrames=$drawnFrames cancelledOutlines=$cancelledOutlines " +
                "${settingsLine()} suppressedEvents=$it"
        }
    }

    /** The mixin asks this before the vanilla block outline is submitted. */
    fun cancelsVanillaOutline(): Boolean {
        if (!isEnabled()) return false
        val cancel = shouldCancelVanillaOutline(true, Minecraft.getInstance().hitResult != null)
        if (cancel) cancelledOutlines++
        return cancel
    }

    fun render(context: LevelRenderContext) {
        if (!isEnabled()) return
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val player = minecraft.player ?: return
        val hit = minecraft.hitResult ?: return
        val camera = minecraft.gameRenderer.mainCamera().position()
        val firstPerson = minecraft.options.cameraType.isFirstPerson
        val wire = wireColor.argb()
        val fill = fillColor.argb()
        val outlinePhase = BlockOverlayRules.phase(dynamicPhase.value(), firstPerson, wirePhase.value())
        val fillThrough = BlockOverlayRules.phase(dynamicPhase.value(), firstPerson, fillPhase.value())

        var skullYaw = 0f
        val boxes: List<DoubleArray> = when (hit.type) {
            HitResult.Type.BLOCK -> {
                val position = (hit as BlockHitResult).blockPos
                lastTarget = "block@${position.x},${position.y},${position.z}"
                val state = level.getBlockState(position)
                if (state.block is SkullBlock) {
                    skullYaw = BlockOverlayRules.skullYaw(state.getValue(SkullBlock.ROTATION))
                    lastTarget += " skullYaw=$skullYaw"
                }
                val shape = state
                    .getShape(EmptyBlockGetter.INSTANCE, position, CollisionContext.of(player))
                shape.toAabbs().map {
                    BlockOverlayRules.box(
                        position.x + it.minX, position.y + it.minY, position.z + it.minZ,
                        it.maxX - it.minX, it.maxY - it.minY, it.maxZ - it.minZ,
                    )
                }
            }
            HitResult.Type.ENTITY -> {
                val entity = (hit as EntityHitResult).entity
                lastTarget = "entity:${entity.type.descriptionId}"
                if (!boxEntity.value()) return
                val b = ProjectedLabelRenderer.entityBox(entity)
                listOf(BlockOverlayRules.box(b.minX, b.minY, b.minZ, b.xsize, b.ysize, b.zsize))
            }
            else -> {
                lastTarget = "none"
                return
            }
        }
        if (boxes.isEmpty()) return

        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        val width = wireWidth.value()
        val drawFill = BlockOverlayRules.hasAlpha(fill)
        val drawWire = width > 0f && BlockOverlayRules.hasAlpha(wire)
        pose.pushPose()
        if (skullYaw != 0f) {
            // A floor head's shape stays on the block grid, but the head is drawn turned around the block's center.
            val block = (hit as BlockHitResult).blockPos
            val centerX = block.x + 0.5 - camera.x
            val centerZ = block.z + 0.5 - camera.z
            pose.translate(centerX, 0.0, centerZ)
            pose.mulPose(Axis.YP.rotationDegrees(skullYaw))
            pose.translate(-centerX, 0.0, -centerZ)
        }
        if (drawFill && drawWire && fillThrough == outlinePhase) {
            for (b in boxes) {
                EspRenderer.renderBox(
                    pose, buffers, b[0] - camera.x, b[1] - camera.y, b[2] - camera.z, b[3], b[4], b[5],
                    fill, wire, width, !fillThrough,
                )
            }
        } else {
            if (drawFill) {
                for (b in boxes) {
                    EspRenderer.renderBox(
                        pose, buffers, b[0] - camera.x, b[1] - camera.y, b[2] - camera.z, b[3], b[4], b[5],
                        fill, 0, 0f, !fillThrough,
                    )
                }
            }
            if (drawWire) {
                for (b in boxes) {
                    EspRenderer.renderBox(
                        pose, buffers, b[0] - camera.x, b[1] - camera.y, b[2] - camera.z, b[3], b[4], b[5],
                        0, wire, width, !outlinePhase,
                    )
                }
            }
        }
        pose.popPose()
        GeilerAddonsRenderTypes.endBatches(buffers)
        drawnFrames++
    }

    private fun settingsLine(): String =
        "entity=${boxEntity.value()} wire=${Integer.toHexString(wireColor.argb())} fill=${Integer.toHexString(fillColor.argb())} " +
            "width=${wireWidth.value()} wirePhase=${wirePhase.value()} fillPhase=${fillPhase.value()} " +
            "dynamicPhase=${dynamicPhase.value()}"

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Block Overlay")
        val boxEntity = spec.toggle("boxEntity")
        val wireColor = spec.color("wireColor")
        val fillColor = spec.color("fillColor")
        val wireWidth = spec.slider("wireWidth")
        val wirePhase = spec.toggle("wirePhase")
        val fillPhase = spec.toggle("fillPhase")
        val dynamicPhase = spec.toggle("dynamicPhase")
    }

    companion object {
        @JvmField
        val INSTANCE = BlockOverlayModule(Settings())

        /** Vanilla's outline is cancelled whenever the player has any hit result, as Devonian does. */
        @JvmStatic
        fun shouldCancelVanillaOutline(enabled: Boolean, hasHit: Boolean): Boolean = enabled && hasHit
    }
}

/** Pure rules of the Block Overlay, kept apart from Minecraft so offline checks can run them. */
object BlockOverlayRules {
    /** Dynamic phase draws through walls in first person and never in third person; otherwise the setting decides. */
    @JvmStatic
    fun phase(dynamic: Boolean, firstPerson: Boolean, configured: Boolean): Boolean =
        if (dynamic) firstPerson else configured

    /** Degrees around Y of a floor head with block state [rotation] (0 to 15), as vanilla draws it. */
    @JvmStatic
    fun skullYaw(rotation: Int): Float = -22.5f * rotation

    @JvmStatic
    fun hasAlpha(argb: Int): Boolean = argb ushr 24 != 0

    /** One world-space box as {x, y, z, sizeX, sizeY, sizeZ}. */
    @JvmStatic
    fun box(x: Double, y: Double, z: Double, sizeX: Double, sizeY: Double, sizeZ: Double): DoubleArray =
        doubleArrayOf(x, y, z, sizeX, sizeY, sizeZ)
}
