package geiler.addons.client.render

import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** Shared themed label treatment and per-frame placement for labels projected from the world. */
object ProjectedLabelRenderer {
    private val projection = ThreadLocal.withInitial { FloatArray(2) }
    private var screenWidth = 0
    private var screenHeight = 0

    /** Called once before the mod's projected label elements are drawn each HUD frame. */
    @JvmStatic
    fun beginFrame() {
        val window = Minecraft.getInstance().window
        screenWidth = window.guiScaledWidth
        screenHeight = window.guiScaledHeight
    }

    /** Top edge of a label [height] tall centred on [projectedY]; the fraction is kept so labels glide with the camera. */
    @JvmStatic
    fun centeredTop(projectedY: Float, height: Float): Float = projectedY - height / 2f

    /** The box an entity is drawn in this frame (its tick box moved to the interpolated position), so labels follow it as smoothly as the camera. */
    @JvmStatic
    fun entityBox(entity: Entity): AABB {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(true)
        return entity.boundingBox.move(entity.getPosition(partial).subtract(entity.position()))
    }

    /** Draws a world label centred on [world]; it never moves to dodge other labels, overlapping ones simply overlap. */
    @JvmStatic
    fun draw(
        graphics: GuiGraphicsExtractor,
        camera: Camera?,
        font: Font?,
        world: Vec3?,
        text: String?,
        signalColor: Int,
        requestedScale: Float,
    ): Boolean {
        if (text.isNullOrBlank() || camera == null || font == null || world == null) return false
        if (screenWidth <= 0 || screenHeight <= 0) beginFrame()
        val projected = projection.get()
        if (!WorldToScreen.projectInto(camera, world, projected)) return false

        val scale = if (requestedScale.isFinite()) Math.max(0.5f, Math.min(3.0f, requestedScale)) else 1.0f
        val maxWidth = Math.max(1, screenWidth - 8)
        val shown = fit(font, text, Math.max(1, (maxWidth / scale).toInt()))
        val width = Math.min(maxWidth, Math.ceil((font.width(shown) * scale).toDouble()).toInt())
        val height = Math.max(1, Math.ceil((font.lineHeight * scale).toDouble()).toInt())
        if (width >= screenWidth || height >= screenHeight) return false
        if (projected[0] < -width || projected[0] > screenWidth + width ||
            projected[1] < -height || projected[1] > screenHeight + height
        ) return false

        // Whole-pixel rounding made labels step 2-4 real pixels at a time as the camera moved; keep the fraction.
        val left = clampF(projected[0] - width / 2.0f, 2f, Math.max(2, screenWidth - width - 2).toFloat())
        val top = clampF(centeredTop(projected[1], height.toFloat()), 2f, Math.max(2, screenHeight - height - 2).toFloat())
        drawText(graphics, font, shown, left, top, scale, signalColor)
        return true
    }

    /** Draws unboxed text centered exactly on a projected world position. */
    @JvmStatic
    fun drawFloatingText(
        graphics: GuiGraphicsExtractor,
        camera: Camera?,
        font: Font?,
        world: Vec3?,
        text: String?,
        color: Int,
        requestedScale: Float,
        pixelOffsetY: Float = 0f,
        minScale: Float = 0.55f,
        maxScale: Float = 2.0f,
    ): Boolean {
        if (text.isNullOrBlank() || camera == null || font == null || world == null) return false
        val minecraft = Minecraft.getInstance()
        val width = minecraft.window.guiScaledWidth
        val height = minecraft.window.guiScaledHeight
        if (width <= 0 || height <= 0) return false
        val projected = projection.get()
        if (!WorldToScreen.projectInto(camera, world, projected)) return false

        val scale = if (requestedScale.isFinite()) Math.max(minScale, Math.min(maxScale, requestedScale)) else 1.0f
        val textWidth = font.width(text) * scale
        val textHeight = font.lineHeight * scale
        if (projected[0] + textWidth / 2 < 0 || projected[0] - textWidth / 2 > width ||
            projected[1] + textHeight / 2 < 0 || projected[1] - textHeight / 2 > height
        ) return false

        drawText(graphics, font, text, projected[0] - textWidth / 2, projected[1] - textHeight / 2 + pixelOffsetY, scale, color)
        return true
    }

    private fun drawText(
        graphics: GuiGraphicsExtractor,
        font: Font,
        text: String,
        x: Float,
        y: Float,
        scale: Float,
        color: Int,
    ) {
        graphics.pose().pushMatrix()
        graphics.pose().translate(x, y)
        graphics.pose().scale(scale, scale)
        graphics.text(font, text, 0, 0, color)
        graphics.pose().popMatrix()
    }

    private fun fit(font: Font, text: String, maxWidth: Int): String {
        if (font.width(text) <= maxWidth) return text
        val ellipsis = "…"
        val prefixWidth = Math.max(0, maxWidth - font.width(ellipsis))
        return font.plainSubstrByWidth(text, prefixWidth) + ellipsis
    }

    private fun clampF(value: Float, min: Float, max: Float): Float = Math.max(min, Math.min(max, value))
}
