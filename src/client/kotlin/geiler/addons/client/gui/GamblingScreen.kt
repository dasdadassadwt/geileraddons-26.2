package geiler.addons.client.gui

import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GamblingModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.spin.SpinEntry
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * What every game screen shares: the entry editor on the left, the effects, the landed result and the click routing.
 * The games draw and play on the rest of the screen.
 */
internal abstract class GamblingScreen(title: String) : Screen(Component.literal(title)) {
    protected val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { "Gambling" }, 8, 100L, 120)
    protected val panel = GamblingPanel(diagnostics) { dataChanged() }
    protected open val entries: MutableList<SpinEntry> get() = panel.entries
    protected val fx = GamblingModule.INSTANCE
    protected val effects = SpinWheelEffects()

    /** The entry the next play is set to land on (middle click), or -1. */
    protected var armed = -1

    /** The entry the last play landed on, or -1. */
    protected var result = -1

    /** Counts entry and style changes, so cached drawings know when to rebuild. */
    protected var dataVersion = 0
    private var cachedColorsVersion = -1
    private var cachedColors = IntArray(0)

    override fun isPauseScreen(): Boolean = false

    /** True while a play is running: the editor and the game ignore clicks. */
    protected abstract fun running(): Boolean

    /** Where the editor sits: left, top and height. */
    protected abstract fun panelBox(): IntArray

    /** A left click outside the editor. */
    protected abstract fun play(event: MouseButtonEvent)

    /** A middle click: set the result of the play it starts to what is under the cursor. */
    protected abstract fun arm(event: MouseButtonEvent)

    /** The entries or the style changed. */
    protected open fun dataChanged() {
        dataVersion++
        result = -1
        armed = -1
    }

    /** The colour of every entry, in entry order; rebuilt only when the data changed. */
    protected open fun entryColors(): IntArray {
        if (cachedColorsVersion != dataVersion || cachedColors.size != entries.size) {
            cachedColors = GamblingPanel.colors(entries, panel.pastel())
            cachedColorsVersion = dataVersion
        }
        return cachedColors
    }

    protected fun drawEditor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val box = panelBox()
        val lit = result >= 0 && !running() && fx.winnerHighlight()
        panel.draw(graphics, font, box[0], box[1], box[2], mouseX, mouseY, running(),
            if (lit) result else -1, if (lit) GuiTheme.opaque(entryColors()[result]) else 0)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (running()) return true
        when (event.button()) {
            // Middle click picks the result and plays at once.
            2 -> {
                arm(event)
                if (armed >= 0) play(event)
            }
            0 -> {
                val box = panelBox()
                if (!panel.mouseClicked(event, font, box[0], box[1], box[2])) play(event)
            }
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean =
        panel.mouseDragged(event, font) || super.mouseDragged(event, dragX, dragY)

    override fun keyPressed(event: KeyEvent): Boolean = panel.keyPressed(event) || super.keyPressed(event)

    override fun charTyped(event: CharacterEvent): Boolean = panel.charTyped(event)

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        panel.scrolled(scrollY)
        return true
    }

    override fun removed() {
        panel.commit()
        effects.clear()
        diagnostics.disable()
        super.removed()
    }
}
