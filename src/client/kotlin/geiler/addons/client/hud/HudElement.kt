package geiler.addons.client.hud

import geiler.addons.client.location.Island
import geiler.addons.client.module.Module
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

/** A movable panel on the HUD. Registered once with [HudManager], which owns its position. */
interface HudElement {
    /** Stable key this element's position is saved under; renaming one loses its placement. */
    fun id(): String

    /** Shown in the Move Elements screen, where the element may not be drawing anything yet. */
    fun displayName(): String

    /** Module whose page configures this element; its enabled state gates the element in Move Elements. */
    fun module(): Module? = this as? Module

    /** Islands this element belongs on; empty means anywhere. The live HUD hides it elsewhere (never on an unknown island). */
    fun hudIslands(): Set<Island> = emptySet()

    /** A value that changes while the element is in use; the live HUD hides it after 30 s without a change. Null never expires. */
    fun activitySignature(): Any? = null

    fun width(font: Font?): Int

    fun height(font: Font?): Int

    /** Width of the editor sample; live elements can use their regular dimensions. */
    fun previewWidth(font: Font?): Int = width(font)

    /** Height of the editor sample; live elements can use their regular dimensions. */
    fun previewHeight(font: Font?): Int = height(font)

    /** The size positions are measured against; a panel whose size changes in use returns 0 so it stays put (it is kept on screen). */
    fun anchorWidth(font: Font?, preview: Boolean): Int = if (preview) previewWidth(font) else width(font)

    fun anchorHeight(font: Font?, preview: Boolean): Int = if (preview) previewHeight(font) else height(font)

    /** Whether Move Elements lists this element at all; a module with many optional panels hides the unused ones. */
    fun editorListed(): Boolean = true

    /** Whether this element is active; Move Elements shows its name when it is inactive. */
    fun visible(): Boolean

    /** Preview source label for the bounded Move Elements diagnostic summary. */
    fun previewMode(): String = if (visible()) "live" else "label"

    /** Draw before the vanilla hotbar and bars, so vanilla HUD pieces land on top of this element. */
    fun rendersBehindVanillaHud(): Boolean = false

    /**
     * While a container screen is open, draw in the screen's foreground pass after the mod's container overlays (Item
     * List), and take clicks before them, instead of under the screen.
     */
    fun drawsOverScreens(): Boolean = false

    /** Whether active content belongs on the live HUD; false is useful for editor-only previews. */
    fun renderOnHud(): Boolean = true

    fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int)

    /** A click on the live element while chat is open, in unscaled element coordinates; true consumes it. */
    fun mouseClicked(localX: Double, localY: Double, button: Int): Boolean = false

    /** Mouse wheel over the live element while chat or an inventory is open ([amount] > 0: up); true consumes it. */
    fun mouseScrolled(localX: Double, localY: Double, amount: Double): Boolean = false

    /**
     * Editor rendering, which may provide a sample when the live widget has no current data.
     * Implementations can override this without changing the live-HUD renderer.
     */
    fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        if (visible()) {
            render(graphics, font, x, y)
        } else {
            graphics.text(font, displayName(), x, y, 0xFFB8C0CC.toInt())
        }
    }
}
