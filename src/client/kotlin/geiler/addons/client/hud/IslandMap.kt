package geiler.addons.client.hud

import geiler.addons.client.gui.GuiTheme
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec2

/**
 * A square top-down island map for the HUD: a picture, markers on it and an arrow for the player. An island supplies
 * its [texture], the yaw that points up on it and where a world position lies on it ([project], 0 to 1 each way);
 * positions off the picture sit on its edge.
 */
class IslandMap(
    private val texture: Identifier,
    private val textureSize: Int,
    private val upYaw: Float,
    private val project: (Double, Double, Double) -> Vec2,
) {
    fun background(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int) =
        GuiTheme.roundedRectBordered(graphics, x - 1, y - 1, size + 2, size + 2, GuiTheme.RADIUS_SMALL, BACKGROUND, BACKGROUND, GuiTheme.CARD_BORDER)

    fun picture(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(size / textureSize.toFloat(), size / textureSize.toFloat())
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0.0f, 0.0f, textureSize, textureSize, textureSize, textureSize)
        pose.popMatrix()
    }

    /** A cross through the given world position, for a map shown without its picture. */
    fun crosshair(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, wx: Double, wy: Double, wz: Double) {
        val at = pixel(size, wx, wy, wz)
        graphics.fill(x + at.x.toInt(), y, x + at.x.toInt() + 1, y + size, GRID)
        graphics.fill(x, y + at.y.toInt(), x + size, y + at.y.toInt() + 1, GRID)
    }

    fun dot(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, wx: Double, wy: Double, wz: Double, argb: Int) {
        val at = pixel(size, wx, wy, wz)
        val px = x + at.x.toInt()
        val py = y + at.y.toInt()
        graphics.fill(px - DOT_RADIUS, py - DOT_RADIUS, px + DOT_RADIUS + 1, py + DOT_RADIUS + 1, argb)
    }

    /** An item [iconSize] pixels wide, centred on the position. */
    fun icon(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, wx: Double, wy: Double, wz: Double, stack: ItemStack, iconSize: Float) {
        val at = pixel(size, wx, wy, wz)
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x + at.x - iconSize / 2, y + at.y - iconSize / 2)
        pose.scale(iconSize / ITEM_SIZE, iconSize / ITEM_SIZE)
        graphics.item(stack, 0, 0)
        pose.popMatrix()
    }

    /** A small arrow turned to face where the player looks. */
    fun arrow(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, wx: Double, wy: Double, wz: Double, yaw: Float) {
        val at = pixel(size, wx, wy, wz)
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x + at.x, y + at.y)
        pose.rotate(arrowRadians(yaw, upYaw).toFloat())
        graphics.fill(-1, -4, 1, -3, WHITE)
        graphics.fill(-2, -3, 2, -1, WHITE)
        graphics.fill(-3, -1, 3, 1, WHITE)
        graphics.fill(-1, 1, 1, 3, WHITE)
        pose.popMatrix()
    }

    private fun pixel(size: Int, wx: Double, wy: Double, wz: Double): Vec2 {
        val at = project(wx, wy, wz)
        return Vec2(at.x.coerceIn(0f, 1f) * (size - 1), at.y.coerceIn(0f, 1f) * (size - 1))
    }

    companion object {
        private const val BACKGROUND = 0xB0101418.toInt()
        private const val GRID = 0x40FFFFFF
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val DOT_RADIUS = 2
        private const val ITEM_SIZE = 16f

        /** Screen rotation of an arrow drawn pointing up so it faces where a player with this [yaw] looks. */
        @JvmStatic
        fun arrowRadians(yaw: Float, upYaw: Float): Double = Math.toRadians((yaw - upYaw).toDouble())
    }
}
