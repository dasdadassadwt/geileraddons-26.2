package geiler.addons.client.worldpaint

import geiler.addons.client.macros.area.BrushLevel
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

/** The brush: the exposed blocks of a disc on the face looked at, so floors, walls and ceilings paint alike. */
object WorldPaintBrush {
    private const val REACH = 64.0
    private const val SPAN = BrushLevel.AIM_REACH + BrushLevel.TOLERANCE

    /** The block face looked at, or null. */
    fun aim(client: Minecraft): BlockHitResult? {
        val player = client.player ?: return null
        val level = client.level ?: return null
        val eye = player.eyePosition
        val hit = level.clip(ClipContext(eye, eye.add(player.lookAngle.scale(REACH)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        return hit.takeIf { it.type == HitResult.Type.BLOCK }
    }

    /**
     * The cells a click on [face] of [centre] covers. [BrushLevel] picks one level for the area brush; here its "height"
     * is the depth along the face's normal and its ground plane is the plane of the face.
     */
    fun surface(level: BlockGetter, centre: BlockPos, face: Direction, radius: Int): List<BlockPos> {
        val axis = face.axis
        val sign = face.axisDirection.step
        val stands = ArrayList<BrushLevel.Stand>()
        forEachInDisc(centre, face, radius) { pos ->
            val state = level.getBlockState(pos)
            val shape = state.getCollisionShape(level, pos)
            if (shape.isEmpty) return@forEachInDisc
            val front = pos.relative(face)
            if (level.getBlockState(front).isCollisionShapeFullBlock(level, front)) return@forEachInDisc
            val depth = pos.get(axis) * sign
            val top = depth + if (sign > 0) shape.max(axis) else 1.0 - shape.min(axis)
            stands.add(BrushLevel.Stand(pos.get(across(axis)), depth, pos.get(along(axis)), top))
        }
        val reference = BrushLevel.reference(stands, centre.get(across(axis)), centre.get(axis) * sign, centre.get(along(axis)))
        return BrushLevel.select(stands, reference).map { at(axis, it.x, it.y * sign, it.z) }
    }

    /** Every cell within [radius] across the face's plane and a few in front of or behind [centre]. */
    fun forEachInDisc(centre: BlockPos, face: Direction, radius: Int, action: (BlockPos) -> Unit) {
        val axis = face.axis
        val u = centre.get(across(axis))
        val w = centre.get(axis)
        val v = centre.get(along(axis))
        for (du in -radius..radius) for (dv in -radius..radius) {
            if (du * du + dv * dv > radius * radius) continue
            for (dw in -SPAN..SPAN) action(at(axis, u + du, w + dw, v + dv))
        }
    }

    /** The two axes of the plane whose normal is [normal]. */
    fun across(normal: Direction.Axis): Direction.Axis = if (normal == Direction.Axis.X) Direction.Axis.Z else Direction.Axis.X

    fun along(normal: Direction.Axis): Direction.Axis = if (normal == Direction.Axis.Y) Direction.Axis.Z else Direction.Axis.Y

    private fun at(normal: Direction.Axis, u: Int, depth: Int, v: Int): BlockPos = when (normal) {
        Direction.Axis.X -> BlockPos(depth, v, u)
        Direction.Axis.Y -> BlockPos(u, depth, v)
        Direction.Axis.Z -> BlockPos(u, v, depth)
    }
}
