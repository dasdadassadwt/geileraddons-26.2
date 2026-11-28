package geiler.addons.client.slayer

import geiler.addons.client.render.WorldTracer
import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.client.render.WorldRenderBuffer
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** Shared drawing helpers for the Slayer modules. Client thread only. */
object SlayerRender {
    const val TRACER_WIDTH = 2.0f

    fun partialTick(): Float = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(true)

    /** The entity's box at the interpolated render position, so highlights move smoothly between 20 TPS ticks. */
    fun interpolatedBox(entity: Entity, partialTick: Float): AABB {
        val now = entity.position()
        val shown = entity.getPosition(partialTick)
        return entity.boundingBox.move(shown.x - now.x, shown.y - now.y, shown.z - now.z)
    }

    /** A line from the crosshair to [target] (world coordinates); the caller flushes the buffers. */
    fun tracer(
        poseStack: PoseStack,
        buffers: WorldRenderBuffer.BufferSource,
        target: Vec3,
        color: Int,
        depthTested: Boolean,
    ) {
        WorldTracer.draw(poseStack, buffers, target, color, TRACER_WIDTH, depthTested)
    }
}
