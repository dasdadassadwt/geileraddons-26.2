package geiler.addons.client.render

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3

/** The one tracer every module draws: a line from just ahead of the crosshair to a world point. Client thread only. */
object WorldTracer {
    /** Start distance ahead of the camera; a line from the exact eye point lies on the near plane and gets clipped. */
    const val START_DISTANCE = 0.5

    /** Camera-relative endpoints for a tracer to [target] (world coordinates) from the main camera. */
    @JvmStatic
    fun endpoints(target: Vec3): TracerGeometry.Endpoints {
        val camera = Minecraft.getInstance().gameRenderer.mainCamera()
        return TracerGeometry.endpoints(camera.position(), camera.forwardVector(), target, START_DISTANCE)
    }

    /** World-space start point, for callers that build their own tracer segments. */
    @JvmStatic
    fun startWorld(): Vec3 {
        val camera = Minecraft.getInstance().gameRenderer.mainCamera()
        val position = camera.position()
        return position.add(TracerGeometry.endpoints(position, camera.forwardVector(), position, START_DISTANCE).start)
    }

    /** Draws a tracer to [target] (world coordinates); the caller flushes the buffers. */
    @JvmStatic
    @JvmOverloads
    fun draw(
        poseStack: PoseStack,
        buffers: WorldRenderBuffer.BufferSource,
        target: Vec3,
        color: Int,
        width: Float,
        depthTested: Boolean = false,
    ) {
        val ends = endpoints(target)
        EspRenderer.renderLine(
            poseStack, buffers, ends.start.x, ends.start.y, ends.start.z, ends.end.x, ends.end.y, ends.end.z,
            color, width, depthTested,
        )
    }
}
