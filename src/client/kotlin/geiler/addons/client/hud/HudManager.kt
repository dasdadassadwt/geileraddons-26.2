package geiler.addons.client.hud

import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.gui.MoveUiScreen
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.impl.VisualModule
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.Items
import java.util.HashMap
import java.util.LinkedHashMap

/**
 * The registry of movable HUD panels and where each one sits.
 *
 * Positions are stored as a fraction of the room the element has to move in, not as pixels:
 * 0 is flush against the left or top edge and 1 is flush against the right or bottom, so an
 * element placed on one resolution stays fully on screen at any other, and changing the GUI scale
 * doesn't push a panel off the edge.
 */
object HudManager {
    private val elements = ArrayList<HudElement>()
    private val positions = LinkedHashMap<String, FloatArray>()
    private val defaults = LinkedHashMap<String, FloatArray>()
    private val categories = LinkedHashMap<String, Category?>()
    private var registeredCategories: List<Category> = emptyList()
    private val idleClock = HudExpiry.Clock()

    @JvmStatic
    fun register(element: HudElement, defaultX: Float, defaultY: Float) {
        val category = element.module()?.category() ?: Category.MISCELLANEOUS
        register(element, category, defaultX, defaultY)
    }

    @JvmStatic
    fun register(element: HudElement, category: Category?, defaultX: Float, defaultY: Float) {
        elements.add(element)
        categories[element.id()] = category
        registeredCategories = java.util.List.copyOf(
            Category.values().filter { categories.containsValue(it) },
        )
        val initial = floatArrayOf(clamp(defaultX), clamp(defaultY), 1.0f)
        defaults.putIfAbsent(element.id(), initial.copyOf())
        positions.putIfAbsent(element.id(), initial)
    }

    @JvmStatic
    fun elements(): List<HudElement> = java.util.List.copyOf(elements)

    /** Move Elements hides elements of disabled modules; modules without a toggle are always listed. */
    @JvmStatic
    fun editorVisible(element: HudElement): Boolean {
        if (!element.editorListed()) return false
        val module = element.module() ?: return true
        return !module.showsToggleControl() || module.isEnabled()
    }

    /** The page right-click opens in Move Elements. Every owner has one, whether or not it lists settings (the page still holds its toggle and keybind). */
    @JvmStatic
    fun settingsModule(element: HudElement): Module? = element.module()

    @JvmStatic
    fun category(element: HudElement): Category? = categories[element.id()]

    @JvmStatic
    fun categories(): List<Category> = registeredCategories

    /** Top-left position; [preview] clamps with the editor preview's dimensions instead of the live ones. */
    @JvmStatic
    @JvmOverloads
    fun x(element: HudElement, font: Font?, screenWidth: Int, preview: Boolean = false): Int = place(
        Math.round(fraction(element)[0] * travel(screenWidth, scaled(element, element.anchorWidth(font, preview)))),
        screenWidth, scaledWidth(element, font, preview),
    )

    @JvmStatic
    @JvmOverloads
    fun y(element: HudElement, font: Font?, screenHeight: Int, preview: Boolean = false): Int = place(
        Math.round(fraction(element)[1] * travel(screenHeight, scaled(element, element.anchorHeight(font, preview)))),
        screenHeight, scaledHeight(element, font, preview),
    )

    /** Stores a pixel position as a fraction of the room left on screen (relative to the preview when [preview]). */
    @JvmStatic
    @JvmOverloads
    fun setPosition(
        element: HudElement,
        x: Int,
        y: Int,
        font: Font?,
        screenWidth: Int,
        screenHeight: Int,
        preview: Boolean = false,
    ) {
        val position = fraction(element)
        position[0] = clamp(x / travel(screenWidth, scaled(element, element.anchorWidth(font, preview))).toFloat())
        position[1] = clamp(y / travel(screenHeight, scaled(element, element.anchorHeight(font, preview))).toFloat())
    }

    @JvmStatic
    fun scale(element: HudElement): Float = fraction(element)[2]

    /** Changes one panel's editor/live scale while keeping it anchored at its top-left corner. */
    @JvmStatic
    fun setScale(element: HudElement, scale: Float) {
        if (!scale.isFinite()) return
        fraction(element)[2] = maxOf(0.4f, minOf(3.0f, scale))
    }

    /** Resizes one panel while preserving its pixel top-left when the screen bounds allow it. */
    @JvmStatic
    @JvmOverloads
    fun setScalePreservingTopLeft(
        element: HudElement,
        scale: Float,
        font: Font?,
        screenWidth: Int,
        screenHeight: Int,
        preview: Boolean = false,
    ) {
        val x = x(element, font, screenWidth, preview)
        val y = y(element, font, screenHeight, preview)
        setScale(element, scale)
        setPosition(element, x, y, font, screenWidth, screenHeight, preview)
    }

    @JvmStatic
    @JvmOverloads
    fun scaledWidth(element: HudElement, font: Font?, preview: Boolean = false): Int =
        scaled(element, if (preview) element.previewWidth(font) else element.width(font))

    @JvmStatic
    @JvmOverloads
    fun scaledHeight(element: HudElement, font: Font?, preview: Boolean = false): Int =
        scaled(element, if (preview) element.previewHeight(font) else element.height(font))

    private fun scaled(element: HudElement, size: Int): Int = maxOf(1, Math.round(size * scale(element)))

    /** A panel larger than its anchor is still kept on screen. */
    private fun place(position: Int, screenSize: Int, size: Int): Int = minOf(position, maxOf(0, screenSize - size))

    /** Draws one element with its per-id scale, shared by the live HUD and placement preview. */
    @JvmStatic
    fun renderElement(element: HudElement, graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, preview: Boolean) {
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), y.toFloat())
        val scale = scale(element)
        graphics.pose().scale(scale, scale)
        try {
            if (preview) safePreview(element.id()) { element.renderPreview(graphics, font, 0, 0) }
            else element.render(graphics, font, 0, 0)
        } finally {
            graphics.pose().popMatrix()
        }
    }

    private val skippedPreviews = HashSet<String>()

    /**
     * Runs a preview draw. Item default components are bound only once a world loads, so on the title screen
     * any preview that builds an ItemStack throws; that preview is skipped (false) instead of crashing the game.
     */
    @JvmStatic
    fun safePreview(name: String, draw: Runnable): Boolean =
        safePreview(name, Items.DIAMOND.builtInRegistryHolder().areComponentsBound(), draw)

    @JvmStatic
    fun safePreview(name: String, componentsBound: Boolean, draw: Runnable): Boolean {
        try {
            draw.run()
            return true
        } catch (e: NullPointerException) {
            if (componentsBound) throw e
            // Once per element, so a frame-rate loop cannot flood the log.
            if (skippedPreviews.add(name)) {
                GeilerAddonsLog.write(Category.DEV, "HUD Preview", 0L,
                    "PREVIEW_SKIPPED element=$name reason=item-components-unbound")
            }
            return false
        }
    }

    /** Draws visible live-HUD elements; skipped while Move Elements has its own previews up. */
    @JvmStatic
    fun render(graphics: GuiGraphicsExtractor) = render(graphics, false)

    /** The pass before the vanilla hotbar, for elements that sit behind the vanilla HUD. */
    @JvmStatic
    fun renderBehindVanilla(graphics: GuiGraphicsExtractor) {
        // The behind layer runs inside the vanilla hotbar call, which a mixin may have translated to move the bars; undo that so panels stay where placed.
        val shift = vanillaShift
        if (shift == null) {
            render(graphics, true)
            return
        }
        graphics.pose().pushMatrix()
        graphics.pose().translate(-shift[0].toFloat(), -shift[1].toFloat())
        try {
            render(graphics, true)
        } finally {
            graphics.pose().popMatrix()
        }
    }

    /** [dx, dy] a mixin currently adds to the vanilla hotbar call; null outside it. Client thread only. */
    @JvmField
    var vanillaShift: IntArray? = null

    private fun render(graphics: GuiGraphicsExtractor, behind: Boolean) {
        val overScreen = Minecraft.getInstance().gui.screen() is AbstractContainerScreen<*>
        draw(graphics) { it.rendersBehindVanillaHud() == behind && !(overScreen && it.drawsOverScreens()) }
    }

    /**
     * Container screens: [HudElement.drawsOverScreens] elements draw in a foreground phase after the default one, so
     * over the Item List and other container overlays, and their clicks run in a phase before the overlays' clicks.
     */
    @JvmStatic
    fun registerScreenEvents() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> || screen is ChatScreen) {
                ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, vertical -> !scroll(x, y, vertical) }
            }
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenEvents.afterForeground(screen).apply {
                addPhaseOrdering(Event.DEFAULT_PHASE, OVER_SCREEN_PHASE)
                register(OVER_SCREEN_PHASE, ScreenEvents.AfterForeground { _, graphics, _, _, _ -> drawOverScreen(graphics) })
            }
            ScreenMouseEvents.allowMouseClick(screen).apply {
                addPhaseOrdering(OVER_SCREEN_PHASE, Event.DEFAULT_PHASE)
                register(OVER_SCREEN_PHASE, ScreenMouseEvents.AllowMouseClick { _, event ->
                    !click(event.x(), event.y(), event.button()) { it.drawsOverScreens() }
                })
            }
        }
    }

    private val OVER_SCREEN_PHASE = GeilerAddons.id("hud_over_screen")

    /** The [HudElement.drawsOverScreens] pass. A screen that replaces vanilla extraction calls it, as the event never fires there. */
    @JvmStatic
    fun drawOverScreen(graphics: GuiGraphicsExtractor) = draw(graphics) { it.drawsOverScreens() }

    private fun draw(graphics: GuiGraphicsExtractor, include: (HudElement) -> Boolean) {
        val mc = Minecraft.getInstance()
        if (hudSuppressed(mc)) return
        VisualModule.INSTANCE.refreshTheme()

        val font = mc.font
        val width = graphics.guiWidth()
        val height = graphics.guiHeight()
        // Fractions keep normal placements inside the screen, but a user-sized label can still be
        // wider than a tiny viewport. Keep every custom HUD element inside the framebuffer as well.
        graphics.enableScissor(0, 0, width, height)
        val island = HypixelModApi.currentIsland()
        val now = System.nanoTime()
        for (element in elements) {
            if (!include(element)) continue
            val showing = element.renderOnHud() && element.visible() && HudExpiry.onIsland(element.hudIslands(), island)
            val idle = idleClock.idle(element.id(), showing, element.activitySignature(), now)
            if (!showing || idle) continue
            renderElement(element, graphics, font, x(element, font, width), y(element, font, height), false)
        }
        graphics.disableScissor()
    }

    /**
     * Offers a click (GUI coordinates, chat open) to the topmost live element under it; true when one consumed it.
     * Only elements that are showing right now can be clicked.
     */
    @JvmStatic
    fun click(mouseX: Double, mouseY: Double, button: Int): Boolean = click(mouseX, mouseY, button) { true }

    private fun click(mouseX: Double, mouseY: Double, button: Int, include: (HudElement) -> Boolean): Boolean =
        offer(mouseX, mouseY, include) { element, x, y -> element.mouseClicked(x, y, button) }

    private fun offer(mouseX: Double, mouseY: Double, include: (HudElement) -> Boolean, use: (HudElement, Double, Double) -> Boolean): Boolean {
        val mc = Minecraft.getInstance()
        if (mc.gui.hud.isHidden()) return false
        val font = mc.font
        val width = mc.window.guiScaledWidth
        val height = mc.window.guiScaledHeight
        val island = HypixelModApi.currentIsland()
        val now = System.nanoTime()
        for (element in elements.asReversed()) {
            if (!include(element) || !showing(element, island, now)) continue
            val x = x(element, font, width)
            val y = y(element, font, height)
            val scale = scale(element)
            if (mouseX < x || mouseY < y || mouseX >= x + scaledWidth(element, font) || mouseY >= y + scaledHeight(element, font)) continue
            if (use(element, (mouseX - x) / scale, (mouseY - y) / scale)) return true
        }
        return false
    }

    /** F1 hidden HUD or the Move UI screen: no live panel draws. */
    private fun hudSuppressed(mc: Minecraft): Boolean = mc.gui.hud.isHidden() || mc.gui.screen() is MoveUiScreen

    /** True when [draw] will draw [element] this frame (same conditions; an idle panel counts as hidden). Allocation-free. */
    @JvmStatic
    fun shown(element: HudElement): Boolean {
        if (hudSuppressed(Minecraft.getInstance())) return false
        return showing(element, HypixelModApi.currentIsland(), System.nanoTime())
    }

    private fun showing(element: HudElement, island: Island?, now: Long): Boolean = element.renderOnHud() &&
        element.visible() && HudExpiry.onIsland(element.hudIslands(), island) && !idleClock.isIdle(element.id(), now)

    /** The panels on the live HUD right now, for the Current tab in Move Elements. */
    @JvmStatic
    fun showingIds(): Set<String> {
        val island = HypixelModApi.currentIsland()
        val now = System.nanoTime()
        return elements.filter { showing(it, island, now) }.mapTo(HashSet()) { it.id() }
    }

    /** Offers a mouse wheel step (GUI coordinates) to the topmost live element under it; true when one consumed it. */
    @JvmStatic
    fun scroll(mouseX: Double, mouseY: Double, amount: Double): Boolean =
        offer(mouseX, mouseY, { true }) { element, x, y -> element.mouseScrolled(x, y, amount) }

    /**
     * [click] from an inventory or container screen. Clicks on the menu panel stay with the menu, which is drawn over
     * the HUD there. shortcut: the open recipe book is not excluded; exclude it if it ever overlaps a clickable element.
     */
    @JvmStatic
    fun clickInContainer(left: Int, top: Int, imageWidth: Int, imageHeight: Int, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (insidePanel(left, top, imageWidth, imageHeight, mouseX, mouseY)) return false
        return click(mouseX, mouseY, button)
    }

    @JvmStatic
    fun insidePanel(left: Int, top: Int, imageWidth: Int, imageHeight: Int, mouseX: Double, mouseY: Double): Boolean =
        mouseX >= left && mouseX < left + imageWidth && mouseY >= top && mouseY < top + imageHeight

    @JvmStatic
    fun positions(): Map<String, FloatArray> = snapshot()

    /** Applies saved positions; anything not mentioned keeps the default it registered with. */
    @JvmStatic
    fun restore(saved: Map<String, FloatArray?>) {
        for ((id, value) in saved) {
            if (value == null || value.size < 2) continue
            val restoredScale =
                if (value.size >= 3 && value[2].isFinite()) maxOf(0.4f, minOf(3.0f, value[2])) else 1.0f
            positions[id] = floatArrayOf(clamp(value[0]), clamp(value[1]), restoredScale)
        }
    }

    /** Restores every registered panel to its declared factory position. */
    @JvmStatic
    fun resetPositions() {
        positions.clear()
        for ((id, value) in defaults) positions[id] = value.copyOf()
    }

    private fun fraction(element: HudElement): FloatArray =
        positions.getOrPut(element.id()) { floatArrayOf(0f, 0f, 1.0f) }

    /** How many pixels the element can travel; never zero, so the division above is always safe. */
    private fun travel(screenSize: Int, elementSize: Int): Int = maxOf(1, screenSize - elementSize)

    private fun clamp(value: Float): Float = maxOf(0f, minOf(1f, value))

    /** Snapshot for the config, copied so a later drag can't rewrite what is being serialized. */
    @JvmStatic
    fun snapshot(): Map<String, FloatArray> = HashMap<String, FloatArray>().apply {
        for ((id, value) in positions) put(id, value.copyOf())
    }
}
