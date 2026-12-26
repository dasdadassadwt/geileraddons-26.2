package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudManager
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.LinkedHashMap

/** Drag-to-place editor for the mod's HUD panels. */
open class MoveUiScreen(private val parent: Screen?) : Screen(Component.literal("Move Elements")) {
    private var dragging: HudElement? = null
    /** The selector row: [ALL], [CURRENT], then the categories. */
    private var selected = CURRENT
    /** What was on the HUD when the editor opened, so the Current tab does not change while you drag. */
    private val currentIds: Set<String> by lazy { HudManager.showingIds() }
    private var categoryPopupOpen = false
    private var categoryScrollOffset = 0
    private var diagnosticEventTick = Long.MIN_VALUE
    private var diagnosticEventsThisTick = 0
    private var suppressedDiagnosticEvents = 0

    /** Where inside the panel it was grabbed, so it doesn't jump to the cursor on the first move. */
    private var grabX = 0
    private var grabY = 0

    override fun isPauseScreen(): Boolean = false

    protected override fun init() {
        super.init()
        currentIds.size // read the HUD before the editor has been open long enough to age panels out
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, "Move Elements", true)
        GeilerAddonsLog.write(
            Category.MISCELLANEOUS, "Move Elements", 0,
            "STATUS action=open,elements=${HudManager.elements().size}," +
                "categories=${HudManager.categories().size}," +
                "selector=${if (categoryPopupOpen) "open" else "closed"},selected=${selectedCategoryName()}," +
                "viewport=${width}x$height,current=${currentIds.size},previewModes=${previewModesSummary()}",
        )
    }

    override fun extractRenderState(
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float,
    ) {
        VisualModule.INSTANCE.refreshTheme()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val currentFont = font
        val elements = visibleElements()
        if (elements.isEmpty()) {
            graphics.centeredText(
                currentFont, "No movable elements in this category.", width / 2, height / 2 - 4,
                GuiTheme.TEXT_MUTED,
            )
        }

        // Keep the larger selection outline inside the viewport even when HUD positions are clamped.
        graphics.enableScissor(0, 0, width, height)
        for (element in elements) {
            val x = HudManager.x(element, currentFont, width, true)
            val y = HudManager.y(element, currentFont, height, true)
            val w = HudManager.scaledWidth(element, currentFont, true)
            val h = HudManager.scaledHeight(element, currentFont, true)
            val hovered = dragging === element ||
                (dragging == null && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h)
            if (hovered) {
                GuiTheme.roundedRectOutline(
                    graphics, x - OUTLINE_PADDING, y - OUTLINE_PADDING,
                    w + OUTLINE_PADDING * 2, h + OUTLINE_PADDING * 2,
                    GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BORDER_ENABLED,
                )
            }
            HudManager.renderElement(element, graphics, currentFont, x, y, true)
        }
        graphics.disableScissor()
        // Element previews draw items and text in later strata than plain fills; a new stratum keeps the selector above them.
        graphics.nextStratum()
        renderCategorySelector(graphics, mouseX, mouseY)
        graphics.centeredText(
            currentFont, "Drag to move; right-click for settings; scroll panels to resize or the selector list to browse.",
            width / 2, 8, GuiTheme.TEXT_SECONDARY,
        )
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x().toInt()
        val mouseY = event.y().toInt()
        val selector = categorySelectorLayout()
        if (event.button() != 0) {
            if (categoryPopupOpen && !selector.containsButton(mouseX, mouseY) && !selector.containsPopup(mouseX, mouseY)) {
                categoryPopupOpen = false
                logInteraction("CATEGORY_MENU state=closed,reason=outside,selected=${selectedCategoryName()}")
            }
            if (event.button() == 1 && !selector.containsButton(mouseX, mouseY) && !selector.containsPopup(mouseX, mouseY)) {
                val element = elementAt(mouseX, mouseY)
                val module = element?.let { HudManager.settingsModule(it) }
                if (element != null && module != null) {
                    openModulePage(element, module)
                    return true
                }
                if (element != null) logInteraction("NO_MODULE element=${element.id()}")
            }
            return super.mouseClicked(event, doubleClick)
        }
        if (selector.containsButton(mouseX, mouseY)) {
            setCategoryPopupOpen(!categoryPopupOpen, "button")
            return true
        }
        if (categoryPopupOpen) {
            val row = selector.rowAt(mouseX, mouseY)
            if (row >= 0) {
                val option = selector.firstVisibleRow + row
                if (option < selector.totalRows) {
                    selected = option
                    categoryPopupOpen = false
                    logInteraction("CATEGORY selected=${selectedCategoryName()},selector=closed")
                    return true
                }
            }
            if (selector.containsPopup(mouseX, mouseY)) return true
            categoryPopupOpen = false
            logInteraction("CATEGORY_MENU state=closed,reason=outside,selected=${selectedCategoryName()}")
        }
        val element = elementAt(mouseX, mouseY)
        if (element != null) {
            dragging = element
            grabX = mouseX - HudManager.x(element, font, width, true)
            grabY = mouseY - HudManager.y(element, font, height, true)
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    /** Topmost visible element under the pointer; elements draw back to front. */
    private fun elementAt(mouseX: Int, mouseY: Int): HudElement? {
        val elements = visibleElements()
        for (index in elements.indices.reversed()) {
            val element = elements[index]
            val x = HudManager.x(element, font, width, true)
            val y = HudManager.y(element, font, height, true)
            if (mouseX >= x && mouseX < x + HudManager.scaledWidth(element, font, true) &&
                mouseY >= y && mouseY < y + HudManager.scaledHeight(element, font, true)
            ) return element
        }
        return null
    }

    /** Opens the Click GUI grid with the module's full name typed into the search bar. */
    private fun openModulePage(element: HudElement, module: Module) {
        logInteraction("OPEN_MODULE_SEARCH element=${element.id()},module=${module.configName()},category=${module.category()}")
        ClickGuiState.setWorkspace(module.category().workspace)
        ClickGuiState.setCategory(module.category())
        ClickGuiState.setOpenModule(null)
        ClickGuiState.rememberSearch(module.name())
        ClickGuiState.setExpandedColor(null)
        ClickGuiState.setSettingsScroll(0)
        ModConfig.markDirty()
        minecraft.gui.setScreen(ClickGuiScreen())
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        val element = dragging ?: return super.mouseDragged(event, dragX, dragY)
        HudManager.setPosition(element, event.x().toInt() - grabX, event.y().toInt() - grabY, font, width, height, true)
        ModConfig.markDirty()
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        val element = dragging ?: return super.mouseReleased(event)
        logInteraction("MOVE element=${element.id()},category=${HudManager.category(element)}," +
            "pointer=${event.x().toInt()},${event.y().toInt()}")
        dragging = null
        ModConfig.markDirty()
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY == 0.0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        val selector = categorySelectorLayout()
        if (selector.containsButton(mouseX.toInt(), mouseY.toInt())) return true
        if (categoryPopupOpen && selector.containsPopup(mouseX.toInt(), mouseY.toInt())) {
            val next = maxOf(0, minOf(selector.maxScrollRows, categoryScrollOffset + (if (scrollY > 0) -1 else 1)))
            if (next != categoryScrollOffset) {
                categoryScrollOffset = next
                logInteraction("CATEGORY_SCROLL offset=$categoryScrollOffset,visibleRows=${selector.visibleRows}")
            }
            return true
        }
        val element = elementAt(mouseX.toInt(), mouseY.toInt())
        if (element != null) {
            HudManager.setScalePreservingTopLeft(
                element, HudManager.scale(element) + (if (scrollY > 0) 0.1f else -0.1f),
                font, width, height, true,
            )
            logInteraction("RESIZE element=${element.id()},category=${HudManager.category(element)},scale=${HudManager.scale(element)}")
            ModConfig.markDirty()
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    private fun visibleElements(): List<HudElement> = HudManager.elements().filter { element ->
        HudManager.editorVisible(element) && when (selected) {
            ALL -> true
            CURRENT -> element.id() in currentIds
            else -> HudManager.category(element) == selectedCategory()
        }
    }

    private fun selectedCategory(): Category? = HudManager.categories().getOrNull(selected - FIXED_ROWS)

    private fun setCategoryPopupOpen(open: Boolean, reason: String) {
        if (categoryPopupOpen == open) return
        categoryPopupOpen = open
        if (open) {
            var selector = categorySelectorLayout()
            val selectedRow = selected
            if (selectedRow < categoryScrollOffset) {
                categoryScrollOffset = selectedRow
            } else if (selectedRow >= categoryScrollOffset + selector.visibleRows) {
                categoryScrollOffset = maxOf(0, selectedRow - maxOf(0, selector.visibleRows - 1))
            }
            selector = categorySelectorLayout()
            logInteraction(
                "CATEGORY_MENU state=open,reason=$reason,selected=${selectedCategoryName()}," +
                    "firstRow=${selector.firstVisibleRow},visibleRows=${selector.visibleRows}",
            )
        } else {
            logInteraction("CATEGORY_MENU state=closed,reason=$reason,selected=${selectedCategoryName()}")
        }
    }

    private fun renderCategorySelector(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val selector = categorySelectorLayout()
        val buttonLabel = selectedCategoryName()
        val buttonHovered = selector.containsButton(mouseX, mouseY)
        val buttonBackground = if (categoryPopupOpen || buttonHovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG
        GuiTheme.roundedRectBordered(
            graphics, selector.buttonX, selector.buttonY, selector.buttonWidth, SELECTOR_HEIGHT,
            GuiTheme.RADIUS_SMALL, buttonBackground, buttonBackground,
            if (categoryPopupOpen || buttonHovered) GuiTheme.CARD_BORDER_ENABLED else GuiTheme.CARD_BORDER,
        )
        graphics.text(font, fit(buttonLabel, selector.buttonWidth - 31), selector.buttonX + 9, selector.buttonY + 6,
            GuiTheme.TEXT_PRIMARY)
        graphics.text(font, if (categoryPopupOpen) "▴" else "▾", selector.buttonX + selector.buttonWidth - 14,
            selector.buttonY + 6, GuiTheme.TEXT_SECONDARY)
        if (!categoryPopupOpen || selector.visibleRows == 0) return

        graphics.enableScissor(
            selector.popupX, selector.popupY,
            selector.popupX + selector.popupWidth, selector.popupY + selector.popupHeight,
        )
        GuiTheme.roundedRect(
            graphics, selector.popupX, selector.popupY, selector.popupWidth, selector.popupHeight,
            GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG, GuiTheme.CARD_BG,
        )
        for (visibleRow in 0 until selector.visibleRows) {
            val optionIndex = selector.firstVisibleRow + visibleRow
            if (optionIndex >= selector.totalRows) break
            val top = selector.popupY + visibleRow * POPUP_ROW_PITCH
            val chosen = optionIndex == selected
            val hovered = selector.rowAt(mouseX, mouseY) == visibleRow
            val rowBackground = if (chosen || hovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG
            GuiTheme.roundedRectBordered(
                graphics, selector.popupX, top, selector.popupWidth, POPUP_ROW_HEIGHT,
                GuiTheme.RADIUS_SMALL, rowBackground, rowBackground,
                if (chosen || hovered) GuiTheme.CARD_BORDER_ENABLED else GuiTheme.CARD_BORDER,
            )
            graphics.text(
                font, fit(optionLabel(optionIndex), selector.popupWidth - 16), selector.popupX + 8, top + 5,
                if (chosen) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY,
            )
        }
        graphics.disableScissor()
    }

    private fun categorySelectorLayout(): CategorySelectorLayout {
        val categories = HudManager.categories()
        val totalRows = categories.size + FIXED_ROWS
        val maxWidth = maxOf(1, width - SELECTOR_SIDE_MARGIN * 2)
        var widestLabel = maxOf(font.width(selectedCategoryName()), font.width(optionLabel(CURRENT)))
        for (category in categories) widestLabel = maxOf(widestLabel, font.width(category.displayName()))
        val buttonWidth = minOf(maxWidth, maxOf(88, font.width(selectedCategoryName()) + 33))
        val popupWidth = minOf(maxWidth, maxOf(buttonWidth, widestLabel + 20))
        val buttonX = clamp((width - buttonWidth) / 2, 0, maxOf(0, width - buttonWidth))
        val buttonY = clamp(height - SELECTOR_BOTTOM_MARGIN - SELECTOR_HEIGHT, 0, maxOf(0, height - SELECTOR_HEIGHT))
        val availablePopupHeight = maxOf(0, buttonY - POPUP_GAP - POPUP_TOP_MARGIN)
        val visibleRows = if (availablePopupHeight < POPUP_ROW_HEIGHT) 0
        else minOf(totalRows, 1 + (availablePopupHeight - POPUP_ROW_HEIGHT) / POPUP_ROW_PITCH)
        val popupHeight = if (visibleRows == 0) 0 else (visibleRows - 1) * POPUP_ROW_PITCH + POPUP_ROW_HEIGHT
        val popupX = clamp((width - popupWidth) / 2, 0, maxOf(0, width - popupWidth))
        val popupY = buttonY - POPUP_GAP - popupHeight
        val maxScrollRows = maxOf(0, totalRows - visibleRows)
        categoryScrollOffset = maxOf(0, minOf(categoryScrollOffset, maxScrollRows))
        return CategorySelectorLayout(
            buttonX, buttonY, buttonWidth, popupX, popupY, popupWidth, popupHeight,
            totalRows, visibleRows, categoryScrollOffset, maxScrollRows,
        )
    }

    private fun selectedCategoryName(): String = optionLabel(selected)

    private fun optionLabel(optionIndex: Int): String = when (optionIndex) {
        ALL -> "All"
        CURRENT -> "Current"
        else -> HudManager.categories()[optionIndex - FIXED_ROWS].displayName()
    }

    private fun fit(text: String, maxWidth: Int): String = GuiTheme.fit(font, text, maxWidth)

    private fun previewModesSummary(): String {
        val modes = LinkedHashMap<String, Int>()
        for (element in HudManager.elements()) {
            val mode = element.previewMode()
            modes[mode] = (modes[mode] ?: 0) + 1
        }
        if (modes.isEmpty()) return "none"
        return modes.entries.joinToString("|") { entry -> "${entry.key}:${entry.value}" }
    }

    private fun logInteraction(event: String) {
        val tick = minecraft.level?.gameTime ?: 0L
        if (diagnosticEventTick != tick) {
            diagnosticEventTick = tick
            diagnosticEventsThisTick = 0
        }
        if (diagnosticEventsThisTick >= 16) {
            suppressedDiagnosticEvents++
            return
        }
        diagnosticEventsThisTick++
        GeilerAddonsLog.write(
            Category.MISCELLANEOUS, "Move Elements", tick,
            "$event,suppressedEvents=$suppressedDiagnosticEvents",
        )
        suppressedDiagnosticEvents = 0
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        GeilerAddonsLog.write(
            Category.MISCELLANEOUS, "Move Elements", 0,
            "STATUS action=close,selector=${if (categoryPopupOpen) "open" else "closed"}," +
                "selected=${selectedCategoryName()},suppressedEvents=$suppressedDiagnosticEvents",
        )
        if (suppressedDiagnosticEvents > 0) {
            GeilerAddonsLog.write(
                Category.MISCELLANEOUS, "Move Elements", 0,
                "EVENTS_SUPPRESSED count=$suppressedDiagnosticEvents",
            )
        }
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, "Move Elements", false)
        super.removed()
    }

    private data class CategorySelectorLayout(
        val buttonX: Int,
        val buttonY: Int,
        val buttonWidth: Int,
        val popupX: Int,
        val popupY: Int,
        val popupWidth: Int,
        val popupHeight: Int,
        val totalRows: Int,
        val visibleRows: Int,
        val firstVisibleRow: Int,
        val maxScrollRows: Int,
    ) {
        fun containsButton(x: Int, y: Int): Boolean =
            x >= buttonX && x < buttonX + buttonWidth && y >= buttonY && y < buttonY + SELECTOR_HEIGHT

        fun containsPopup(x: Int, y: Int): Boolean = visibleRows > 0 && x >= popupX && x < popupX + popupWidth &&
            y >= popupY && y < popupY + popupHeight

        fun rowAt(x: Int, y: Int): Int {
            if (!containsPopup(x, y)) return -1
            val row = (y - popupY) / POPUP_ROW_PITCH
            return if (row < visibleRows && (y - popupY) % POPUP_ROW_PITCH < POPUP_ROW_HEIGHT) row else -1
        }
    }

    companion object {
        private const val ALL = 0
        private const val CURRENT = 1
        private const val FIXED_ROWS = 2
        private const val OUTLINE_PADDING = 2
        private const val SELECTOR_HEIGHT = 22
        private const val SELECTOR_BOTTOM_MARGIN = 8
        private const val SELECTOR_SIDE_MARGIN = 8
        private const val POPUP_GAP = 5
        private const val POPUP_ROW_HEIGHT = 19
        private const val POPUP_ROW_PITCH = 21
        private const val POPUP_TOP_MARGIN = 28

        private fun clamp(value: Int, min: Int, max: Int): Int = maxOf(min, minOf(max, value))
    }
}
