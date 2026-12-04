package geiler.addons.client.presentation

import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI

/**
 * Show Arm With Item: where to draw vanilla's idle empty-hand pose so its fist sits on the held item.
 *
 * The arm is drawn from the item's hand pose (the pose just before the item model, which already holds every swing,
 * use and pull-out motion) moved by [offset], so it follows those motions and the item's size and shape. The arm may
 * float: it keeps hold of the item, not of the screen edge. The fist lines up with the grip on screen at the size it has
 * at the empty hand's distance. That distance is behind the item, so the whole arm is then shrunk toward the camera until
 * the fist is in front of the grip: it looks the same but covers the item.
 */
object ItemArmAnchor {
    /** Where the hand holds, in item model space (0..1): low and to the side, the handle of a tool sprite. */
    private const val GRIP_X = 0.25f
    private const val GRIP_Y = 0.25f
    private const val GRIP_Z = 0.5f
    private const val NEAREST = 0.05f
    /** Fist depth as a share of the grip's: just clear of a flat item, or of the near corner of a block. */
    private const val OVER_ITEM = 0.85f
    private const val OVER_BLOCK = 0.6f

    /** Applied on top of the hand pose: translate by [offset], then scale by [scale]. */
    class Placement(@JvmField val offset: Vector3f, @JvmField val scale: Float)

    /**
     * The grip point of an item whose model-to-camera matrix is [item]. A block is a solid cube that would hide the
     * hand, and its underside is below the screen, so it is held low on its outer side as the camera sees it.
     */
    @JvmStatic
    @JvmOverloads
    fun grip(item: Matrix4f, block: Boolean = false, side: Float = 1f): Vector3f {
        if (!block) return item.transformPosition(Vector3f(GRIP_X, GRIP_Y, GRIP_Z))
        val grip = item.transformPosition(Vector3f(0.5f, GRIP_Y, 0.5f))
        grip.x += side * 0.5f * (kotlin.math.abs(item.m00()) + kotlin.math.abs(item.m20()))
        return grip
    }

    /** The fist of vanilla's idle first-person arm (`ItemInHandRenderer.renderPlayerArm`, no equip or swing). */
    @JvmStatic
    fun fist(side: Float): Vector3f {
        val arm = Matrix4f()
            .translate(side * 0.64f, -0.6f, -0.72f)
            .rotateY(radians(side * 45f))
            .translate(-side, 3.6f, 3.5f)
            .rotateZ(radians(side * 120f))
            .rotateX(radians(200f))
            .rotateY(radians(side * -135f))
            .translate(side * 5.6f, 0f, 0f)
            // The arm part itself: its shoulder pivot, the slight outward tilt, then down to the palm.
            .translate(side * -5f / 16f, 2f / 16f, 0f)
            .rotateZ(side * 0.1f)
        return arm.transformPosition(Vector3f(side * -1f / 16f, 9f / 16f, 0f))
    }

    /** Where the fist goes for the item matrix [item]: on the line of sight to the grip. Null for a grip at or behind the camera. */
    @JvmStatic
    fun target(item: Matrix4f, side: Float, block: Boolean): Vector3f? {
        val grip = grip(item, block, side)
        if (!grip.isFinite || grip.z > -NEAREST) return null
        return grip.mul(fist(side).z / grip.z)
    }

    /**
     * Puts the idle fist, sized by [scale], on [target] and then in front of the item. Null without a target or when [hand] cannot be inverted (an animation has scaled it to nothing).
     */
    @JvmStatic
    @JvmOverloads
    fun place(root: Matrix4f, hand: Matrix4f, item: Matrix4f, side: Float, scale: Float, block: Boolean = false): Placement? {
        // [root] is the pose the hands start from; it carries the camera's own rotation, so all math is done inside it.
        val view = Matrix4f(root).invert()
        return placeInView(Matrix4f(view).mul(hand), Matrix4f(view).mul(item), side, scale, block)
    }

    private fun placeInView(hand: Matrix4f, item: Matrix4f, side: Float, scale: Float, block: Boolean): Placement? {
        val determinant = hand.determinant()
        if (!determinant.isFinite() || kotlin.math.abs(determinant) < 1.0e-9f) return null
        val target = target(item, side, block) ?: return null
        val toHand = Matrix4f(hand).invert()
        val offset = toHand.transformPosition(target, Vector3f()).sub(fist(side).mul(scale))
        val shrink = grip(item, block, side).z / target.z * if (block) OVER_BLOCK else OVER_ITEM
        // Scaling around the camera keeps every point where it is on screen.
        val camera = toHand.transformPosition(Vector3f())
        val moved = offset.mul(shrink).add(camera.mul(1f - shrink))
        return if (moved.isFinite) Placement(moved, scale * shrink) else null
    }

    private fun radians(degrees: Float): Float = (degrees * PI / 180.0).toFloat()
}
