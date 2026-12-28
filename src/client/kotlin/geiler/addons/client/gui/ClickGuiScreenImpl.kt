package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.hud.HudManager
import geiler.addons.client.module.Category
import geiler.addons.client.module.Workspace
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.DebugState
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleCategoryFilter
import geiler.addons.client.module.ModuleKeybind
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.ModulePreview
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.RangeSetting
import geiler.addons.client.module.TextSetting
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.update.ProjectLinks
import geiler.addons.client.update.UpdateChecker
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ConfirmLinkScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.FormattedCharSequence
import org.lwjgl.glfw.GLFW
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.Deque
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

import geiler.addons.client.gui.ClickGuiSettingsLayout.GROUP_INDENT
import geiler.addons.client.gui.ClickGuiSettingsLayout.PADDING
import geiler.addons.client.gui.ClickGuiSettingsLayout.pickerHeight
import geiler.addons.client.gui.ClickGuiSettingsLayout.previewHeight
import geiler.addons.client.gui.ClickGuiSettingsLayout.ROW_HEIGHT
import geiler.addons.client.gui.ClickGuiSettingsLayout.SWITCH_HEIGHT
import geiler.addons.client.gui.ClickGuiSettingsLayout.SWITCH_WIDTH
import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.BUTTON_BG
import geiler.addons.client.gui.GuiTheme.BUTTON_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BG
import geiler.addons.client.gui.GuiTheme.CARD_BG_ENABLED
import geiler.addons.client.gui.GuiTheme.CARD_BG_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER
import geiler.addons.client.gui.GuiTheme.CATEGORY_HOVER
import geiler.addons.client.gui.GuiTheme.CATEGORY_SELECTED
import geiler.addons.client.gui.GuiTheme.GROUP_HEADER
import geiler.addons.client.gui.GuiTheme.PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.PANEL_HIGHLIGHT
import geiler.addons.client.gui.GuiTheme.PANEL_TOP
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.SCROLLBAR
import geiler.addons.client.gui.GuiTheme.SLIDER_FILL
import geiler.addons.client.gui.GuiTheme.SLIDER_TRACK
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_ON_ACCENT
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.TEXT_WARN
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.roundedRectOutline
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.gui.ClickGuiTextEditing.selection

/** The module and settings screen, rendered through Minecraft's client-thread extractor. */
class ClickGuiScreen @JvmOverloads constructor(
    /** Opened from the Classic menu: leaving a module's settings goes back to it instead of to the module grid. */
    internal val fromClassic: Boolean = false,
) : Screen(Component.literal("GeilerAddons")) {
    /** The protected [minecraft] field, readable from the screen's extension files. */
    internal val mc: Minecraft get() = minecraft

    internal var selectedCategory: Category = ClickGuiState.category() ?: Category.of(ClickGuiState.workspace())[0]
    internal var openSettingsModule: Module? = ClickGuiState.openModule()
    internal var expandedColorSetting: ColorSetting? = ClickGuiState.expandedColor()
    internal var draggingPicker: PickerPart? = null
    internal var draggingNumberSetting: NumberSetting? = null

    /** The range being dragged and which of its two thumbs follows the mouse. */
    internal var draggingRange: RangeSetting? = null
    internal var draggingRangeHigh = false

    /** The preview that took the mouse press now being dragged, if any. */
    internal var draggingPreview: ModulePreview? = null
    /** The card under a held left click; it shrinks slightly and stretches its knob until the release. */
    internal var pressedCard: Module? = null
    internal var focusedTextSetting: TextSetting? = null
    internal var textCursor = 0
    internal var textAnchor = -1
    internal var focusedNumberSetting: NumberSetting? = null
    internal var numberInput = ""
    internal var numberCursor = 0
    internal var numberAnchor = -1
    /** The colour whose hex field has focus, and what has been typed into it so far. */
    internal var focusedHexSetting: ColorSetting? = null
    internal var hexInput = ""
    internal var hexCursor = 0
    internal var hexAnchor = -1
    /**
     * Editing engines behind the four field kinds: they own undo history, word editing and clipboard shortcuts while
     * the fields keep their own text, caret and anchor (the engine adopts them before every edit).
     */
    internal val searchEngine = TextFieldModel(SEARCH_MAX_LENGTH)
    internal val textEngine = TextFieldModel(256)
    internal val hexEngine = TextFieldModel(8, filter = { s -> s.filter { Character.digit(it, 16) >= 0 }.uppercase(Locale.ROOT) })
    internal val numberEngine = TextFieldModel(16)
    /** The field whose selection follows the mouse while the left button is held. */
    internal var selectingField: SelectingField? = null
    internal var settingsScroll = ClickGuiState.settingsScroll()
    internal var gridScroll = ClickGuiState.gridScroll(selectedCategory)
    /** This frame's mouse in design pixels, for [fitLabel]'s full-text tooltip on a cut label. */
    internal var frameMouseX = -1
    internal var frameMouseY = -1
    internal var categoryScroll = ClickGuiState.categoryScroll()
    internal var settingsScrollVisual = settingsScroll.toDouble()
    internal var gridScrollVisual = gridScroll.toDouble()

    /** The current target view is applied immediately; these snapshots let it slide in cleanly. */
    internal var transitionFrom: ViewState? = null
    internal var transitionTo: ViewState? = null
    internal var transitionDirection = 0
    internal var transitionStartedNanos = 0L
    internal val navigationQueue: Deque<NavigationRequest> = ArrayDeque()

    internal val openedAtNanos = System.nanoTime()
    /** When the current view appeared; card entrances run on it, so they keep going after the category slide ends. */
    internal var viewEnteredNanos = openedAtNanos
    internal var lifecycleStartedNanos = openedAtNanos
    internal var closing = false
    internal var pendingScreen: Screen? = null
    internal var lastFrameNanos = openedAtNanos
    /** When a scrollbar last moved; the thin bars fade out shortly after. */
    internal var lastScrollNanos = 0L
    internal var searchQuery = ""
    internal var stashedGridQuery = ""
    internal var searchCursor = 0
    internal var searchFocused = false
    internal var searchAnchor = -1

    /** The release-notes panel: open state, its scroll, and the wrapped lines last drawn in it. */
    internal var changelogOpen = false
    internal var changelogScroll = 0.0
    internal var changelogCacheKey = ""
    internal var changelogLines: List<String> = emptyList()

    /** Last accepted control, used for a short tactile pulse without delaying the next action. */
    internal var lastInteraction: Any? = null
    internal var lastInteractionNanos = 0L
    internal val togglePulses: MutableMap<Any, TogglePulse> = IdentityHashMap()
    internal val cardSummaryLayouts: MutableMap<Module, CardSummaryLayout> = IdentityHashMap()
    internal val moduleSearch = ClickGuiModuleSearch()
    internal var moduleSectionCacheCategory: Category? = null
    internal var moduleSectionCacheModules: List<Module>? = null
    internal var moduleSectionCacheQuery: String? = null
    internal var moduleSectionCache: List<ClickGuiModuleGrid.Section> = emptyList()
    internal var favoriteRevision = 0L
    internal var orderedCategorySnapshot: List<Category>? = null
    internal var orderedCategoryFavoritesRevision = -1L
    internal var categoryWidthCachedFont: Font? = null
    internal var categoryWidthCachedPanelWidth = Int.MIN_VALUE
    internal var categoryWidthCachedPanelHeight = Int.MIN_VALUE
    internal var categoryWidthCachedValue = 0
    internal var settingsLayoutCache: SettingsLayoutCache? = null
    internal var positionedSettingsLayout: SettingsLayoutCache? = null
    internal var positionedSettingsRows: List<Row>? = null
    internal var positionedSettingsStartY = Int.MIN_VALUE
    internal var settingsLayoutRevision = 0L
    internal var guiDiagnosticsActive = false
    internal var guiDiagnosticEvents = 0
    internal var suppressedGuiDiagnosticEvents = 0

    internal var expansionFrom: ColorSetting? = null
    internal var expansionTo: ColorSetting? = null
    internal var expansionStartedNanos = 0L
    internal var settingsLayoutTransition: SettingsLayoutTransition? = null

    init {
        settingsScrollVisual = settingsScroll.toDouble()
        gridScrollVisual = gridScroll.toDouble()
        // A search from the last two minutes carries over; it belongs to the grid, so a module open on top keeps it stashed.
        val recalled = ClickGuiState.recalledSearch()
        if (openSettingsModule == null) {
            searchQuery = recalled
            searchCursor = recalled.length
        } else {
            stashedGridQuery = recalled
        }
    }

    override fun init() {
        super.init()
        if (guiDiagnosticsActive) return
        guiDiagnosticsActive = true
        guiDiagnosticEvents = 0
        suppressedGuiDiagnosticEvents = 0
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, GUI_DIAGNOSTIC_MODULE, true)
        logGuiDiagnostic("STATUS action=open,${gridDiagnosticState(selectedCategory)},${designDiagnostic()}")
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        beginClose(null)
    }

    /** Screen replacement belongs to the client tick, not render extraction. */
    override fun tick() {
        super.tick()
        if (!closing) return
        val motion = motion()
        if (elapsedMillis(lifecycleStartedNanos, System.nanoTime()) < motion.closeMillis()) return
        val next = pendingScreen
        pendingScreen = null
        closing = false
        minecraft.gui.setScreen(next)
    }

    override fun removed() {
        // Written once on the way out rather than on every scroll notch.
        persistView()
        ClickGuiState.rememberSearch(if (openSettingsModule == null) searchQuery else stashedGridQuery)
        ModuleKeybindManager.cancelBinding()
        ModConfig.save()
        if (guiDiagnosticsActive) {
            val tick = guiDiagnosticTick()
            GeilerAddonsLog.write(
                Category.MISCELLANEOUS,
                GUI_DIAGNOSTIC_MODULE,
                tick,
                "STATUS action=close,category=${selectedCategory.name},gridScroll=$gridScroll,suppressedEvents=$suppressedGuiDiagnosticEvents",
            )
            if (suppressedGuiDiagnosticEvents > 0) {
                GeilerAddonsLog.write(
                    Category.MISCELLANEOUS,
                    GUI_DIAGNOSTIC_MODULE,
                    tick,
                    "EVENTS_SUPPRESSED count=$suppressedGuiDiagnosticEvents",
                )
            }
            guiDiagnosticsActive = false
            GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, GUI_DIAGNOSTIC_MODULE, false)
        }
        super.removed()
    }

    internal fun guiDiagnosticTick(): Long =
        if (minecraft == null || minecraft.level == null) 0L else minecraft.level!!.gameTime

    internal fun logGuiDiagnostic(line: String) {
        if (!guiDiagnosticsActive) return
        if (guiDiagnosticEvents >= GUI_DIAGNOSTIC_EVENT_LIMIT) {
            suppressedGuiDiagnosticEvents++
            return
        }
        guiDiagnosticEvents++
        GeilerAddonsLog.write(Category.MISCELLANEOUS, GUI_DIAGNOSTIC_MODULE, guiDiagnosticTick(), line)
    }

    internal fun gridDiagnosticState(category: Category): String {
        val modules = visibleModules(category)
        val layout = moduleGridLayout(category, modules)
        val contentHeight = gridContentHeight(category, modules)
        val viewport = gridCardViewport(panelX() + categoryWidth(), panelY(), category)
        val sectionSummary = StringBuilder()
        for (section in layout.sections()) {
            if (sectionSummary.isNotEmpty()) sectionSummary.append('|')
            val label = section.section().label()
            sectionSummary.append(label?.replace(' ', '_')?.replace('&', '+') ?: "all")
                .append(':').append(section.section().modules().size)
        }
        val scroll = if (category == selectedCategory) gridScroll else ClickGuiState.gridScroll(category)
        return "category=${category.name},filter=${ClickGuiState.moduleFilter(category)},columns=${cardColumns()},queryActive=${searchQuery.isNotBlank()},cards=${modules.size},sections=$sectionSummary" +
            ",categoryScroll=$categoryScroll,categoryViewportHeight=${categoryViewportHeight(panelY())}" +
            ",viewport=${viewport.w}x${viewport.h},contentHeight=$contentHeight,scroll=$scroll" +
            ",maxScroll=${maxOf(0, contentHeight - viewport.h)}" + firstCardHitDiagnostic(category, modules)
    }

    /** Hit-area sizes (heart, switch, key) of the first card, so a dead or overlapping click area shows in the log. */
    internal fun firstCardHitDiagnostic(category: Category, modules: List<Module>): String {
        val card = cardRects(category, modules, panelX() + categoryWidth(), panelY(), 0.0).firstOrNull() ?: return ""
        val bounds = Rect(card.x(), card.y(), card.w(), card.h())
        val hits = cardHitRects(card.module(), bounds)
        return ",hit=" + hits.joinToString("/") { if (it == null) "none" else "${it.w}x${it.h}" }
    }

    internal fun changeSearchQuery(value: String?) {
        var normalized = value ?: ""
        if (normalized.length > SEARCH_MAX_LENGTH) normalized = normalized.substring(0, SEARCH_MAX_LENGTH)
        if (normalized == searchQuery) return
        val leavingSearch = searchQuery.isNotBlank() && normalized.isBlank()
        searchQuery = normalized
        searchCursor = clampCursor(searchQuery, searchCursor)
        gridScroll = if (leavingSearch) ClickGuiState.gridScroll(selectedCategory) else 0
        gridScrollVisual = 0.0
        if (openSettingsModule != null) {
            settingsScroll = 0
            settingsScrollVisual = 0.0
            invalidateSettingsLayout()
        }
    }

    /** Toolbar shortcut: opens one module's settings page (General, Theme). */
    internal fun openModulePage(module: Module, interaction: String) {
        if (!ModuleManager.contains(module.category(), module)) return
        changeSearchQuery("")
        val target = ViewState(module.category(), module, ClickGuiState.gridScroll(module.category()), 0, null)
        if (currentView() == target) return
        markInteraction(interaction)
        playClick()
        requestNavigation(target, Integer.compare(indexOf(module.category()), indexOf(selectedCategory)))
    }

    internal fun repositoryUrl(): String = geiler.addons.client.update.ProjectLinks.repositoryUrl()

    override fun extractRenderState(
        graphics: GuiGraphicsExtractor,
        rawMouseX: Int,
        rawMouseY: Int,
        partialTick: Float,
    ) {
        // Refresh before drawing: a theme colour drag updates the menu on the same frame.
        VisualModule.INSTANCE.refreshTheme()
        val design = designPose()
        val mouseX = Math.floor(rawMouseX / design.toDouble()).toInt()
        val mouseY = Math.floor(rawMouseY / design.toDouble()).toInt()
        val now = System.nanoTime()
        val motion = motion()
        updateAnimationState(now, motion)
        pollSliderDrag(mouseX, mouseY)
        val settingsModule = openSettingsModule
        if (settingsModule != null && !ModuleManager.contains(selectedCategory, settingsModule)) {
            openSettingsModule = null
            expandedColorSetting = null
        }
        clampViewScroll()
        if (closing && elapsedMillis(lifecycleStartedNanos, now) >= motion.closeMillis()) return

        val lifecycle = lifecycleProgress(now, motion)
        val visible = if (closing) 1.0f - lifecycle else lifecycle

        val panelX = panelX()
        val panelY = panelY()
        val panelWidth = panelWidth()
        val categoryWidth = categoryWidth()
        val panelHeight = panelHeight()
        val rightX = panelX + categoryWidth
        val font = this.font
        val centerX = vw() / 2.0f
        val centerY = vh() / 2.0f

        val pose = graphics.pose()
        pose.pushMatrix()
        pose.scale(design, design)
        pose.pushMatrix()
        val scale = when {
            closing -> motion.closeScale(lifecycle)
            motion == ClickGuiMotion.NONE -> 1.0f
            motion == ClickGuiMotion.REDUCED -> 0.90f + 0.10f * lifecycle
            else -> 0.72f + 0.28f * motion.spring(lifecycle)
        }
        pose.translate(centerX, centerY)
        pose.scale(scale, scale)
        pose.translate(-centerX, -centerY)

        // Flat panel: no dim, shadow or outline; one line under the top bar (module side) and one beside the categories.
        roundedRect(graphics, panelX, panelY, panelWidth, panelHeight, PANEL_RADIUS, PANEL_TOP, PANEL_BOTTOM)
        val line = withOpacity(BORDER, 0.9f)
        graphics.fill(rightX - 1, panelY + headerHeight(), rightX, panelY + panelHeight, line)
        graphics.fill(rightX, panelY + headerHeight() - 1, panelX + panelWidth, panelY + headerHeight(), line)

        graphics.enableScissor(panelX, panelY, panelX + panelWidth, panelY + panelHeight)
        frameMouseX = mouseX
        frameMouseY = mouseY
        renderHeader(graphics, font, mouseX, mouseY, panelX, panelY, rightX, now, motion)
        renderCategories(graphics, font, mouseX, mouseY, panelX, panelY, now, motion)
        renderView(graphics, font, mouseX, mouseY, rightX, panelY, now, motion, lifecycle)
        graphics.disableScissor()
        if (visible < 1.0f && motion != ClickGuiMotion.NONE) {
            val fade = (1.0f - visible) * if (motion == ClickGuiMotion.EXPRESSIVE) 0.42f else 0.20f
            roundedRect(graphics, panelX, panelY, panelWidth, panelHeight, PANEL_RADIUS, withOpacity(0xFF000000.toInt(), fade))
        }
        pose.popMatrix()
        renderBindingNotice(graphics, font)
        renderChangelogOverlay(graphics, font, mouseX, mouseY)
        pose.popMatrix()
        renderHoverTooltip(graphics, font, mouseX, mouseY)
    }

    // Input arrives in GUI px; the handlers below work in design px like the layout.
    internal fun superMouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean = super.mouseClicked(event, doubleClick)

    internal fun superMouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean = super.mouseDragged(event, dragX, dragY)

    internal fun superMouseReleased(event: MouseButtonEvent): Boolean = super.mouseReleased(event)

    internal fun superMouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean =
        super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        handleMouseClicked(toDesign(event), doubleClick)

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        val scale = designPose()
        return handleMouseDragged(toDesign(event), dragX / scale, dragY / scale)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean = handleMouseReleased(toDesign(event))

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val scale = designPose()
        return handleMouseScrolled(mouseX / scale, mouseY / scale, scrollX, scrollY)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val codepoint = event.codepoint()
        if (searchFocused) {
            if (Character.isISOControl(codepoint)) return true
            val edit = typeEdit(searchEngine, searchQuery, searchCursor, searchAnchor, Character.toString(codepoint), SEARCH_MAX_LENGTH)
            if (edit.text != searchQuery) changeSearchQuery(edit.text)
            searchCursor = edit.cursor
            searchAnchor = edit.anchor
            return true
        }
        if (Character.isISOControl(codepoint)) {
            return focusedTextSetting != null || focusedNumberSetting != null || focusedHexSetting != null || super.charTyped(event)
        }
        val textSetting = focusedTextSetting
        if (textSetting != null && textSetting.keybindCapture()) return true
        val hexSetting = focusedHexSetting
        if (hexSetting != null) {
            if (Character.digit(codepoint, 16) >= 0) applyHexEdit(hexSetting, Character.toString(codepoint))
            return true
        }
        if (textSetting != null) {
            applyTextEdit(textSetting, Character.toString(codepoint))
            return true
        }
        val numberSetting = focusedNumberSetting
        if (numberSetting != null) {
            applyNumberEdit(numberSetting, Character.toString(codepoint))
            return true
        }
        return super.charTyped(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (changelogOpen && event.key() == GLFW.GLFW_KEY_ESCAPE) {
            closeChangelog()
            return true
        }
        if (searchFocused) {
            val edit = editKey(searchEngine, "click-gui-search", event, searchQuery, searchCursor, searchAnchor, SEARCH_MAX_LENGTH)
            if (edit != null) {
                if (edit.text != searchQuery) changeSearchQuery(edit.text)
                searchCursor = edit.cursor
                searchAnchor = edit.anchor
                return true
            }
            when (event.key()) {
                GLFW.GLFW_KEY_ESCAPE -> {
                    if (searchQuery.isNotEmpty()) { changeSearchQuery(""); searchCursor = 0; searchAnchor = -1 } else blurTextField()
                }
                GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> blurTextField()
                else -> return true
            }
            return true
        }
        val textSetting = focusedTextSetting
        if (textSetting != null && textSetting.keybindCapture()) {
            val key = if (KeybindCapture.clearsBinding(event.key())) InputConstants.UNKNOWN else InputConstants.getKey(event)
            if (key != null) {
                textSetting.setValue(key.name)
                focusedTextSetting = null
                textCursor = 0
                textAnchor = -1
                invalidateSettingsLayout()
                ModConfig.markDirty()
            }
            return true
        }
        val hexSetting = focusedHexSetting
        if (hexSetting != null) {
            val edit = editKey(hexEngine, "click-gui-hex", event, hexInput, hexCursor, hexAnchor, 8)
            if (edit != null) {
                val digits = edit.text.filter { Character.digit(it, 16) >= 0 }.uppercase(Locale.ROOT)
                hexCursor = minOf(edit.cursor, digits.length)
                hexAnchor = if (digits == edit.text) edit.anchor else -1
                if (digits != hexInput) {
                    hexInput = digits
                    hexSetting.setHex(hexInput)
                    ModConfig.markDirty()
                }
                return true
            }
            when (event.key()) {
                GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> blurTextField()
                else -> return super.keyPressed(event)
            }
            return true
        }
        val numberSetting = focusedNumberSetting
        if (numberSetting != null) {
            numberEngine.filter = numberFilter(numberSetting)
            val edit = editKey(numberEngine, "click-gui-number", event, numberInput, numberCursor, numberAnchor, 16)
            if (edit != null) {
                val allowed = sanitizeNumberText(numberSetting, edit.text)
                numberInput = allowed
                numberCursor = minOf(edit.cursor, allowed.length)
                numberAnchor = if (allowed == edit.text) edit.anchor else -1
                return true
            }
            when (event.key()) {
                GLFW.GLFW_KEY_ESCAPE -> {
                    focusedNumberSetting = null
                    numberInput = ""
                    numberAnchor = -1
                }
                GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> blurTextField()
                else -> return true
            }
            return true
        }
        if (textSetting != null) {
            val value = textSetting.value()
            val edit = editKey(textEngine, "click-gui-text", event, value, textCursor, textAnchor, textSetting.maxLength())
            if (edit != null) {
                if (edit.text != value) {
                    textSetting.setValue(edit.text)
                    invalidateSettingsLayout()
                    ModConfig.markDirty()
                }
                textCursor = minOf(textSetting.value().length, edit.cursor)
                textAnchor = if (textSetting.value() == edit.text) edit.anchor else -1
                return true
            }
            when (event.key()) {
                GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> blurTextField()
                else -> return super.keyPressed(event)
            }
            return true
        }
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (draggingPicker != null) { draggingPicker = null; return true }
            if (draggingNumberSetting != null) { draggingNumberSetting = null; return true }
            if (draggingRange != null) { draggingRange = null; return true }
            if (expandedColorSetting != null) {
                expandedColorSetting = null
                invalidateSettingsLayout()
                persistView()
                return true
            }
            if (openSettingsModule != null) {
                if (fromClassic) { returnToClassic(); return true }
                requestNavigation(ViewState(selectedCategory, null, gridScroll, 0, null), -1)
                persistView()
                return true
            }
            return super.keyPressed(event)
        }
        return super.keyPressed(event)
    }

    @JvmRecord
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        fun contains(px: Int, py: Int): Boolean = contains(px.toDouble(), py.toDouble())
    }

    @JvmRecord
    data class CategoryEntry(val category: Category, val filter: ModuleCategoryFilter) {
        fun isParent(): Boolean = filter.id() == "all"
    }

    internal data class TextSlice(val text: String, val start: Int, val end: Int)

    internal enum class SelectingField { SEARCH, TEXT, NUMBER }
    internal data class ViewState(
        val category: Category,
        val module: Module?,
        val gridScroll: Int,
        val settingsScroll: Int,
        val expandedColor: ColorSetting?,
        /** Open subcategory; "all" is the category's tile page. */
        val filterId: String = ClickGuiState.moduleFilter(category),
    )
    internal data class NavigationRequest(val view: ViewState, val direction: Int)
    internal data class TogglePulse(val from: Boolean, val to: Boolean, val startedNanos: Long)
    internal data class RowTransition(val identity: Any, val from: Row?, val to: Row?, val order: Int)
    internal data class CardSummaryLayout(val font: Font, val source: String, val width: Int, val lines: List<String>)
    internal data class SettingsLayoutCache(
        val module: Module,
        val rowX: Int,
        val contentWidth: Int,
        val previewOffset: Int,
        val expandedColor: ColorSetting?,
        val revision: Long,
        val debugEnabled: Boolean,
        val rows: List<Row>,
        val contentHeight: Int,
        val query: String,
    )

    internal data class SettingsLayoutTransition(
        val module: Module,
        val rows: List<RowTransition>,
        val fromReveal: Rect?,
        val toReveal: Rect?,
        val startedNanos: Long,
    ) {
        companion object {
            fun create(module: Module, from: List<Row>, to: List<Row>, startedNanos: Long): SettingsLayoutTransition {
                val fromByIdentity = IdentityHashMap<Any, Row>()
                val toByIdentity = IdentityHashMap<Any, Row>()
                val identities = ArrayList<Any>()
                for (row in from) {
                    val identity = rowIdentity(row)
                    if (!fromByIdentity.containsKey(identity)) {
                        fromByIdentity[identity] = row
                        identities.add(identity)
                    }
                }
                for (row in to) {
                    val identity = rowIdentity(row)
                    if (!toByIdentity.containsKey(identity)) toByIdentity[identity] = row
                    if (!fromByIdentity.containsKey(identity)) identities.add(identity)
                }
                val transitions = ArrayList<RowTransition>(identities.size)
                for (index in identities.indices) {
                    val identity = identities[index]
                    transitions.add(RowTransition(identity, fromByIdentity[identity], toByIdentity[identity], index))
                }
                return SettingsLayoutTransition(module, transitions, revealBounds(transitions, true), revealBounds(transitions, false), startedNanos)
            }

            private fun revealBounds(rows: List<RowTransition>, fromSide: Boolean): Rect? {
                var left = Int.MAX_VALUE
                var top = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                var bottom = Int.MIN_VALUE
                for (row in rows) {
                    val belongs = if (fromSide) row.from != null && row.to == null else row.from == null && row.to != null
                    if (!belongs) continue
                    val bounds = (if (fromSide) row.from else row.to)!!.getBounds()
                    left = minOf(left, bounds.x)
                    top = minOf(top, bounds.y)
                    right = maxOf(right, bounds.x + bounds.w)
                    bottom = maxOf(bottom, bounds.y + bounds.h)
                }
                return if (left == Int.MAX_VALUE) null else Rect(left, top, right - left, bottom - top)
            }
        }
    }

    enum class TopBarIcon { WORKSPACE, GITHUB, DISCORD, SETTINGS, THEME, COSMETICS, MOVE_ELEMENTS }
    internal enum class PickerPart { SQUARE, HUE, ALPHA }

    companion object {
        internal const val TOOLBAR_ICON_TEXTURE_SIZE = ClickGuiScreenRenderBehavior.TOOLBAR_ICON_TEXTURE_SIZE
        internal val ICON_GITHUB = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/octicon-mark-github-16.png")
        internal val ICON_SETTINGS = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/octicon-gear-16.png")
        internal val ICON_THEME = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/octicon-paintbrush-16.png")
        /** A top hat with a sparkle, drawn for this mod (source: icons/cosmetics-hat-16.svg). */
        internal val ICON_COSMETICS = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/cosmetics-hat-16.png")
        /** Discord's brand mark (source: icons/discord-mark-16.svg), only as a link to the project server. */
        internal val ICON_DISCORD = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/discord-mark-16.png")
        internal const val DISCORD_BLURPLE = 0xFF5865F2.toInt()
        internal val ICON_MOVE = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/move-arrows-16.png")
        /** The Macros workspace button: a lightning bolt for "cheats", drawn for this mod. */
        internal val ICON_CHEATS = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/cheats-bolt.png")
        internal val ICON_FAVORITE_OUTLINE = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/favorite-heart-outline.png")
        internal val ICON_FAVORITE_FILLED = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/favorite-heart-filled.png")
        internal const val SEARCH_MAX_LENGTH = 64
        internal const val SEARCH_TEXT_INSET = 8
        internal const val SEARCH_TEXT_RIGHT_PADDING = 8
        internal const val CHANNEL_ROW_HEIGHT = 14
        internal const val SCROLLBAR_WIDTH = 2
        internal const val SCROLLBAR_GUTTER = 9
        internal const val CATEGORY_NOTICE_HEIGHT = 24
        internal const val FAVORITE_COLOR = 0xFFFF4B5C.toInt()
        internal const val GUI_DIAGNOSTIC_MODULE = "Click GUI"
        internal const val GUI_DIAGNOSTIC_EVENT_LIMIT = 32
        internal const val VALUE_GUTTER = 36
        internal const val LINE_HEIGHT = 9
        internal const val TEXT_HEIGHT = 8
        // Text scales are whole or half steps, so at the locked GUI scale 2 every font pixel lands on whole screen pixels.
        internal const val MODULE_TEXT_SCALE = 1.0f
        internal const val CATEGORY_TEXT_SCALE = 1.0f
        internal const val HEADER_TEXT_SCALE = 1.0f
        internal const val KEY_TEXT_SCALE = 1.0f
        internal const val KEY_BOX_HEIGHT = 16
        /** Widest key label the badge shows; longer binds are cut with an ellipsis. */
        internal const val KEY_LABEL_MAX_WIDTH = 56
        /** Visual rects of the card controls grow this far to the left for clicking. */
        internal const val HIT_LEFT = 8
        internal const val HIT_VERTICAL = 4
        internal const val PANEL_RADIUS = 5
        internal const val COMPONENT_RADIUS = 7
        internal const val KEY_SQUARE_RADIUS = 4
        internal const val CARD_PADDING = 8
        internal const val CARD_LINE_HEIGHT = 10
        internal const val CATEGORY_LABEL_X = 11
        internal const val CATEGORY_MIN_WIDTH = 100
        internal const val CARET_BLINK_MILLIS = 500L
        internal const val REPOSITORY_URL = ProjectLinks.GITHUB_URL

        @Suppress("UNCHECKED_CAST")
        @JvmStatic fun categoryEntries(categories: List<Category>, expandedCategories: Set<Category>): List<CategoryEntry> =
            ClickGuiScreenCategoryBehavior.categoryEntries(categories, expandedCategories) as List<CategoryEntry>
        @JvmStatic fun categoryEntrySelected(entry: CategoryEntry, selectedCategory: Category, filterId: String?, expanded: Boolean): Boolean =
            ClickGuiScreenCategoryBehavior.categoryEntrySelected(entry, selectedCategory, filterId, expanded)
        @JvmStatic fun categoryEntryLabel(entry: CategoryEntry, filterId: String?, expanded: Boolean): String =
            ClickGuiScreenCategoryBehavior.categoryEntryLabel(entry, filterId, expanded)
        @Suppress("UNUSED_PARAMETER")
        @JvmStatic fun searchTextInsetForHeight(fieldHeight: Int): Int = SEARCH_TEXT_INSET
        @JvmStatic fun searchTextViewportWidth(fieldWidth: Int, fieldHeight: Int): Int =
            maxOf(1, fieldWidth - searchTextInsetForHeight(fieldHeight) - SEARCH_TEXT_RIGHT_PADDING)
        @JvmStatic fun searchTextFontWidth(fieldWidth: Int, fieldHeight: Int): Int =
            maxOf(1, Math.round(searchTextViewportWidth(fieldWidth, fieldHeight) / HEADER_TEXT_SCALE))
        @JvmStatic fun textOffsetForMouse(mouseX: Double, textX: Int, textScale: Float): Double =
            ClickGuiTextEditing.textOffsetForMouse(mouseX, textX, textScale)
        @JvmStatic fun moduleFavoriteHitRect(card: Rect, showsToggleControl: Boolean, switchTop: Int): Rect {
            var hitSize = maxOf(20, minOf(26, Math.round(card.h * 0.23f)))
            val rightInset = maxOf(6, Math.round(card.w * 0.025f))
            val topInset = maxOf(3, Math.round(card.h * 0.06f))
            var top = card.y + topInset
            var left = card.x + card.w - rightInset - hitSize
            if (showsToggleControl) {
                val toggle = cardSwitchRect(card)
                hitSize = minOf(hitSize, maxOf(12, switchTop - card.y - 2))
                left = toggle.x + toggle.w / 2 - hitSize / 2
                top = maxOf(card.y, minOf(top, switchTop - hitSize - 2))
            }
            return Rect(left, top, hitSize, hitSize)
        }
        /** A compact pill in the iOS 1.65:1 ratio on the card's right side. */
        @JvmStatic fun cardSwitchRect(card: Rect): Rect {
            val height = maxOf(12, Math.round(card.h * 0.22f))
            val width = Math.round(height * 1.65f)
            val inset = maxOf(8, Math.round(card.w * 0.035f))
            return Rect(card.x + card.w - inset - width, card.y + Math.round(card.h * 0.40f) - height / 2, width, height)
        }
        /** The key box under the switch: a square that widens to fit [labelWidth] (already scaled) plus 4 px a side. */
        @JvmStatic fun keySquareRect(card: Rect, showsToggleControl: Boolean, labelWidth: Int): Rect {
            val height = KEY_BOX_HEIGHT
            val width = maxOf(height, labelWidth + 10)
            if (showsToggleControl) {
                val toggle = cardSwitchRect(card)
                // A long bind would stick out past the card's right edge when centred under the switch.
                val left = (toggle.x + (toggle.w - width) / 2).coerceIn(card.x + 4, maxOf(card.x + 4, card.x + card.w - 4 - width))
                return Rect(left, toggle.y + toggle.h + maxOf(2, Math.round(card.h * 0.035f)), width, height)
            }
            val inset = maxOf(8, Math.round(card.w * 0.035f))
            return Rect(card.x + card.w - inset - width, card.y + card.h - maxOf(4, Math.round(card.h * 0.10f)) - height, width, height)
        }
        /** Compact bind text for the key badge: modifier letters (C, S, A, W) then the key, so a combo stays short. */
        @JvmStatic fun keyBadgeLabel(bind: ModuleKeybind): String {
            if (!bind.isBound()) return "–"
            val mods = StringBuilder()
            if ((bind.modifiers() and InputConstants.MOD_CONTROL) != 0) mods.append("C+")
            if ((bind.modifiers() and InputConstants.MOD_SHIFT) != 0) mods.append("S+")
            if ((bind.modifiers() and InputConstants.MOD_ALT) != 0) mods.append("A+")
            if ((bind.modifiers() and InputConstants.MOD_SUPER) != 0) mods.append("W+")
            return mods.toString() + bind.key().displayName.string
        }

        /**
         * Click areas for the heart, switch and key square, in that order (null where a card has no such control): each
         * visual rect grows 8 px left, to the card's right edge and half way up or down to its neighbour, so the three never
         * overlap and stay inside the card.
         */
        @JvmStatic fun cardControlHitRects(card: Rect, heart: Rect, toggle: Rect?, key: Rect?): Array<Rect?> {
            val visuals = arrayOf<Rect?>(heart, toggle, key)
            val order = visuals.indices.filter { visuals[it] != null }.sortedBy { visuals[it]!!.y }
            val out = arrayOfNulls<Rect>(3)
            val right = card.x + card.w
            for ((n, index) in order.withIndex()) {
                val v = visuals[index]!!
                val top = if (n == 0) maxOf(card.y, v.y - HIT_VERTICAL)
                    else (visuals[order[n - 1]]!!.let { it.y + it.h } + v.y) / 2
                val bottom = if (n == order.size - 1) minOf(card.y + card.h, v.y + v.h + HIT_VERTICAL)
                    else (v.y + v.h + visuals[order[n + 1]]!!.y) / 2
                val left = maxOf(card.x, v.x - HIT_LEFT)
                out[index] = Rect(left, top, right - left, bottom - top)
            }
            return out
        }

        /** The category row heart's click area: wider to the left and to the row's edge, never taller. */
        @JvmStatic fun categoryHeartHitRect(row: Rect, heart: Rect): Rect {
            val left = maxOf(row.x, heart.x - HIT_LEFT)
            return Rect(left, heart.y, row.x + row.w - left, heart.h)
        }

        /** Where card text must stop: before the heart, and before the switch when there is one. */
        @JvmStatic fun cardTextRight(card: Rect, toggle: Rect?, heart: Rect): Int = minOf(
            heart.x - maxOf(5, Math.round(card.w * 0.015f)),
            if (toggle != null) toggle.x - maxOf(8, Math.round(card.w * 0.025f))
            else card.x + card.w - maxOf(8, Math.round(card.w * 0.035f)),
        )
        /** Category names as the menu shows them; only Miscellaneous is shortened. */
        @JvmStatic fun categoryLabel(category: Category): String =
            if (category == Category.MISCELLANEOUS) "Misc" else category.displayName()
        @JvmStatic fun scrollbarGutter(): Int = SCROLLBAR_GUTTER
        @JvmStatic fun gridCardContentWidth(viewportWidth: Int): Int = ClickGuiModuleGrid.gridCardContentWidth(viewportWidth, SCROLLBAR_GUTTER)
        @JvmStatic fun cardWidthForGridViewport(viewportWidth: Int, columns: Int, gap: Int): Int =
            ClickGuiModuleGrid.cardWidthForGridViewport(viewportWidth, columns, gap, SCROLLBAR_GUTTER)
        @JvmStatic fun categoryContentHeight(): Int = Category.of(Workspace.NORMAL).size * ClickGuiSettingsLayout.ROW_HEIGHT
        @JvmStatic fun categoryContentHeightForPanelHeight(panelHeight: Int): Int =
            ClickGuiScreenGeometry.categoryContentHeightForPanelHeight(panelHeight)
        @JvmStatic fun categoryContentHeightForPanelHeight(panelHeight: Int, rowCount: Int): Int =
            ClickGuiScreenGeometry.categoryContentHeightForPanelHeight(panelHeight, rowCount)
        @JvmStatic fun categoryMaxScroll(viewportHeight: Int): Int = maxOf(0, categoryContentHeight() - maxOf(1, viewportHeight))
        @JvmStatic fun categoryMaxScroll(panelHeight: Int, viewportHeight: Int): Int =
            ClickGuiScreenGeometry.categoryMaxScroll(panelHeight, viewportHeight)
        @JvmStatic fun categoryMaxScroll(panelHeight: Int, viewportHeight: Int, rowCount: Int): Int =
            ClickGuiScreenGeometry.categoryMaxScroll(panelHeight, viewportHeight, rowCount)

        internal fun numberText(value: Float): String =
            if (value == Math.round(value).toFloat()) Math.round(value).toString() else value.toString()
        internal fun oneLine(text: String?): String = text?.replace('\n', ' ')?.replace('\r', ' ')
            ?.replace(Regex("\\s+"), " ")?.trim() ?: ""
        internal fun conciseSummary(text: String): String {
            val summary = oneLine(text)
            val sentenceEnd = summary.indexOf(". ")
            return if (sentenceEnd > 0) summary.substring(0, sentenceEnd + 1) else summary
        }
        internal fun textFit(font: Font, text: String, width: Int): String = ClickGuiScreenRenderBehavior.textFit(font, text, width)
        internal fun drawScaledText(graphics: GuiGraphicsExtractor, font: Font, text: String, x: Int, y: Int, color: Int, scale: Float) =
            ClickGuiScreenRenderBehavior.drawScaledText(graphics, font, text, x, y, color, scale)
        internal fun elapsedMillis(startedNanos: Long, nowNanos: Long): Long =
            ClickGuiMotion.elapsedMillis(startedNanos, nowNanos)
        internal fun clampCursor(text: String, cursor: Int): Int = ClickGuiTextEditing.clampCursor(text, cursor)
        internal fun moveCursor(text: String, cursor: Int, direction: Int): Int = ClickGuiTextEditing.moveCursor(text, cursor, direction)
        internal fun rowIdentity(row: Row): Any = when (row) {
            is GroupRow -> row.group
            is PreviewRow -> row.preview
            is ColorRow -> row.setting
            is NumberRow -> row.setting
            is RangeRow -> row.setting
            is ToggleRow -> row.setting
            is ChoiceRow -> row.setting
            is TextRow -> row.setting
            is ActionRow -> row.action
        }
        internal fun lerp(from: Float, to: Float, progress: Float): Float = from + (to - from) * progress
        internal fun lerp(from: Int, to: Int, progress: Float): Float = lerp(from.toFloat(), to.toFloat(), progress)
    }
}

internal fun ClickGuiScreen.Rect.x(): Int = x
internal fun ClickGuiScreen.Rect.y(): Int = y
internal fun ClickGuiScreen.Rect.w(): Int = w
internal fun ClickGuiScreen.Rect.h(): Int = h
internal fun ClickGuiScreen.CategoryEntry.category(): Category = category
internal fun ClickGuiScreen.CategoryEntry.filter(): ModuleCategoryFilter = filter
internal fun ClickGuiModuleGrid.Section.label(): String? = label
internal fun ClickGuiModuleGrid.Section.modules(): List<Module> = modules
internal fun ClickGuiModuleGrid.SectionLayout.section(): ClickGuiModuleGrid.Section = section
internal fun ClickGuiModuleGrid.SectionLayout.headingY(): Int = headingY
internal fun ClickGuiModuleGrid.Layout.sections(): List<ClickGuiModuleGrid.SectionLayout> = sections
internal fun ClickGuiModuleGrid.Layout.contentHeight(): Int = contentHeight
internal fun ClickGuiModuleGrid.CardRect.module(): Module = module
internal fun ClickGuiModuleGrid.CardRect.x(): Int = x
internal fun ClickGuiModuleGrid.CardRect.y(): Int = y
internal fun ClickGuiModuleGrid.CardRect.w(): Int = w
internal fun ClickGuiModuleGrid.CardRect.h(): Int = h
internal fun ClickGuiModuleGrid.CardRect.index(): Int = index
