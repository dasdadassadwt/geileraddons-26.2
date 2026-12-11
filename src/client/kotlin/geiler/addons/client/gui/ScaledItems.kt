package geiler.addons.client.gui

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Minecraft draws a GUI item into an atlas at 16 * GUI scale pixels and stretches that bitmap by the pose, so enlarged
 * items get jagged edges. The item mixins send enlarged items through vanilla's own-texture path at this pixel scale.
 */
object ScaledItems {
    /** Texture pixels per item GUI pixel for a pose of [m00] [m01] [m10] [m11]; 0 keeps the vanilla atlas. */
    @JvmStatic
    fun textureScale(guiScale: Int, m00: Float, m01: Float, m10: Float, m11: Float): Int {
        // shortcut: only uniform, unrotated enlargement, handle other poses if a screen ever needs them.
        if (m01 != 0f || m10 != 0f || m00 <= 1.01f || abs(m00 - m11) > 0.001f) return 0
        return (guiScale * m00).roundToInt()
    }
}
