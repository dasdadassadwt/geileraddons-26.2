package geiler.addons.client.gui

import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.MacroScriptConfigCodec
import geiler.addons.client.config.MacroStepConfigCodec
import geiler.addons.client.config.ModConfig
import geiler.addons.client.location.Island
import geiler.addons.client.macro.MacroCondition
import geiler.addons.client.macro.MacroDefinition
import geiler.addons.client.macro.MacroFunction
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.macro.MacroTreeRules
import geiler.addons.client.macro.MacroValue
import geiler.addons.client.macro.MacroVariableStore
import geiler.addons.client.macro.MacroWorldRegion
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.utility.JavaStringSemantics
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import java.util.ArrayList
import java.util.IdentityHashMap
import java.util.Locale
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.Supplier
import kotlin.math.ceil
import kotlin.math.floor
import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.BUTTON_BG
import geiler.addons.client.gui.GuiTheme.CARD_BG_ENABLED
import geiler.addons.client.gui.GuiTheme.CARD_BG_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER_ENABLED
import geiler.addons.client.gui.GuiTheme.CATEGORY_SELECTED
import geiler.addons.client.gui.GuiTheme.DIALOG_SHADE
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_TOP
import geiler.addons.client.gui.GuiTheme.PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.PANEL_TOP
import geiler.addons.client.gui.GuiTheme.RADIUS
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.SLIDER_FILL
import geiler.addons.client.gui.GuiTheme.TEXT_ERROR
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_ON_ACCENT
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.TEXT_WARN
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.selectionOutline
import geiler.addons.client.gui.GuiTheme.toggleSwitch
import geiler.addons.client.gui.GuiTheme.withOpacity

/** A self-contained Scratch-inspired editor for the existing macro and function models. */
class ScratchMacroEditorScreen(internal val parent: Screen?, internal val macro: MacroDefinition?) :
    Screen(Component.literal("Macro Editor")) {
    companion object {
        internal val WHITESPACE_RUN = Regex("\\s+")
        internal const val MARGIN = 8
        internal const val HEADER_HEIGHT = 70
        internal const val FOOTER_HEIGHT = 22
        internal const val GRID_STEP = 26
        internal const val MAX_TREE_DEPTH = MacroTreeRules.MAX_DEPTH
        internal const val MAX_CONDITION_DEPTH = 6
        internal const val MAX_COMPOUND_TERMS = 12
        internal const val BLOCK_HEIGHT = 27
        internal const val C_MID_BAR = 20
        internal const val C_BOTTOM_BAR = 16
        internal const val C_INNER_MIN = 18
        internal const val C_MIN_WIDTH = 110
        internal const val CHIP_HEIGHT = 17
        internal const val CHIP_TEXT_MAX = 180
        internal const val PILL_TEXT = 0xFF575E75.toInt()
        internal const val EDITOR_DIAGNOSTIC_EVENT_LIMIT = 16
        internal const val EDITOR_DIAGNOSTIC_MODULE = "Macro Editor"
        internal const val HAT_HEIGHT = 40
        internal const val DRAG_THRESHOLD_SQUARED = 25

        internal const val COLOR_MOTION = 0xFF4C97FF.toInt()
        internal const val COLOR_EVENT = 0xFFFFBF00.toInt()
        internal const val COLOR_CONTROL = 0xFFFFAB19.toInt()
        internal const val COLOR_INPUT = 0xFF0FBD8C.toInt()
        internal const val COLOR_VARIABLE = 0xFFFF8C1A.toInt()
        internal const val COLOR_FUNCTION = 0xFFFF6680.toInt()
        internal const val COLOR_REGION = 0xFF45C9B0.toInt()
        internal const val HISTORY_LIMIT = 50

        @JvmStatic
        fun canBindScript(script: MacroScript?): Boolean =
            script != null && (script.trigger() == MacroScript.Trigger.KEY_PRESS ||
                script.trigger() == MacroScript.Trigger.CHAT)

        internal val EDITOR_DIAGNOSTIC_CATEGORY = geiler.addons.client.module.Category.MISCELLANEOUS
        internal val PALETTE_BLOCKS: List<PaletteBlock> = listOf(
            PaletteBlock("Send message", "Send chat text; a leading / runs it as a command", Category.ACTIONS,
                Supplier { MacroStep.Chat("") }),
            PaletteBlock("Wait", "Pause for time or until a condition is met", Category.CONTROL,
                Supplier { MacroStep.Wait(250, 250) }),
            PaletteBlock("If / else", "Branch into then and else stacks", Category.CONTROL,
                Supplier { MacroStep.IfElse(MacroCondition.Always(true)) }),
            PaletteBlock("Repeat", "Repeat a nested stack a set number of times", Category.CONTROL,
                Supplier { MacroStep.Repeat(false, 3) }),
            PaletteBlock("Switch", "Choose a nested stack from a variable value", Category.CONTROL,
                Supplier { MacroStep.Switch() }),
            PaletteBlock("Parallel split", "Run several stacks at the same time, each as its own run", Category.CONTROL,
                Supplier { MacroStep.RandomSplit().also { it.setMode(MacroStep.RandomSplit.Mode.PARALLEL) } }),
            PaletteBlock("Try / on error", "Run a stack; if a block in it fails run the error stack instead of stopping", Category.CONTROL,
                Supplier { MacroStep.RandomSplit().also { it.setMode(MacroStep.RandomSplit.Mode.TRY_ON_ERROR) } }),
            PaletteBlock("Random split", "Run one random branch (weighted) or every branch in random order", Category.CONTROL,
                Supplier { MacroStep.RandomSplit() }),
            PaletteBlock("Break", "Leave the innermost Repeat", Category.CONTROL,
                Supplier { MacroStep.Break() }),
            PaletteBlock("Continue", "Jump to the next pass of the innermost Repeat", Category.CONTROL,
                Supplier { MacroStep.Continue() }),
            PaletteBlock("Return", "End the current function or called macro", Category.CONTROL,
                Supplier { MacroStep.Return() }),
            PaletteBlock("Comment", "Leave a note in this macro", Category.CONTROL,
                Supplier { MacroStep.Comment("Comment") }),
            PaletteBlock("Stop run", "Stop this macro and release held input", Category.CONTROL,
                Supplier { MacroStep.StopRun() }),
            PaletteBlock("Call another macro", "Run that macro’s On Call stack", Category.CONTROL,
                Supplier { MacroStep.MacroCall(-1) }),
            PaletteBlock("Start / stop macro or module", "Start or stop another macro without waiting, stop all, or switch a module", Category.CONTROL,
                Supplier { MacroStep.RunControl() }),
            PaletteBlock("Type text", "Type into the open sign, anvil, book or other text field", Category.INPUT,
                Supplier { MacroStep.TypeText() }),
            PaletteBlock("Select hotbar item", "Select the hotbar slot whose item name contains a text", Category.INPUT,
                Supplier { MacroStep.HotbarItem() }),
            PaletteBlock("Look at block", "Turn to a fixed block position and hold the aim", Category.INPUT,
                Supplier { MacroStep.LookAtBlock() }),
            PaletteBlock("Press or hold key", "Capture a keyboard key in the inspector", Category.INPUT,
                Supplier { MacroStep.Key("", false, 250) }),
            PaletteBlock("Scroll", "Mouse wheel; scroll the hotbar, inventory, or menu up or down", Category.INPUT,
                Supplier { MacroStep.Scroll(MacroStep.Scroll.Direction.DOWN, 1) }),
            PaletteBlock("Block player input", "Block controls for a duration", Category.INPUT,
                Supplier { MacroStep.BlockPlayerInput(500) }),
            PaletteBlock("Set view angle", "Turn to a yaw and pitch with the Rotation Engine", Category.INPUT,
                Supplier { MacroStep.SetView(0.0f, 0.0f, 1_000) }),
            PaletteBlock("Look at nearest mob", "Turn to the closest mob by name and/or type", Category.INPUT,
                Supplier { MacroStep.LookAtMob() }),
            PaletteBlock("Etherwarp", "Etherwarp to a fixed block with the held item", Category.INPUT,
                Supplier { MacroStep.Etherwarp() }),
            PaletteBlock("Start input block", "Block controls until stopped", Category.INPUT,
                Supplier { MacroStep.StartBlockPlayerInput() }),
            PaletteBlock("Stop input block", "Release a started input block", Category.INPUT,
                Supplier { MacroStep.StopBlockPlayerInput() }),
            PaletteBlock("Inventory click", "Click a slot directly or find an item by name", Category.INVENTORY,
                Supplier { MacroStep.InventoryClick() }),
            PaletteBlock("Show title", "Display text over the game view", Category.DISPLAY,
                Supplier { MacroStep.Title() }),
            PaletteBlock("Play sound", "Play a sound by registry id", Category.DISPLAY,
                Supplier { MacroStep.Sound("minecraft:entity.player.levelup") }),
            PaletteBlock("Log message", "Show a line only you can see (variables allowed)", Category.DISPLAY,
                Supplier { MacroStep.Log() }),
            PaletteBlock("Close screen", "Close the currently open menu", Category.DISPLAY,
                Supplier { MacroStep.CloseScreen() }),
            PaletteBlock("Update variable", "Set or adjust a local or global variable", Category.VARIABLES,
                Supplier { MacroStep.UpdateVariable() }),
            PaletteBlock("Read into variable", "Copy chat, an item, the sidebar or player stats into a variable", Category.VARIABLES,
                Supplier { MacroStep.ReadValue() }),
            PaletteBlock("Call a function", "Run a reusable My Block", Category.FUNCTIONS,
                Supplier { MacroStep.FunctionCall("") }),
            PaletteBlock("Switch world", "Wait for the destination world to load", Category.WORLD,
                Supplier { MacroStep.WorldSwitch(Island.HUB) })
        )

        @JvmField
        val MACRO_CATEGORY_COLORS: IntArray = intArrayOf(
            COLOR_MOTION, COLOR_EVENT, COLOR_CONTROL, COLOR_INPUT, COLOR_VARIABLE, COLOR_FUNCTION, COLOR_REGION
        )
    }

    internal val hitTargets = ArrayList<HitTarget>()
    internal val dropSlots = ArrayList<DropSlot>()
    internal val cachedCanvasHitTargets = ArrayList<HitTarget>()
    internal val cachedCanvasDropSlots = ArrayList<DropSlot>()
    internal var visibleScriptPlacements: List<CanvasScriptPlacement> = emptyList()
    internal val measuredStepHeights = IdentityHashMap<MacroStep, Int>()
    /** While dragging, the hovered insertion point reserves a node-sized gap so neighbours reflow instead of overlapping. */
    internal var dropGapOwner: List<MacroStep>? = null
    internal var dropGapIndex = -1
    internal val measuredListLayouts = IdentityHashMap<List<MacroStep>, ListLayout>()
    internal val measuredStepWidths = IdentityHashMap<MacroStep, IntArray>()
    internal val measuredOwnWidths = IdentityHashMap<MacroStep, Int>()
    internal val measuredListWidths = IdentityHashMap<List<MacroStep>, IntArray>()
    internal var measuredWidthFont: Font? = null
    internal var cachedPaletteLayout: PaletteLayout? = null
    internal var cachedPaletteInput: String? = null
    internal var cachedPaletteCategory: Category? = null

    internal var tab = Tab.CODE
    internal var category = Category.ACTIONS
    internal var selectedScript: MacroScript? = null
    internal var selectedFunction: MacroFunction? = null
    internal var selectedStep: MacroStep? = null
    /** More blocks selected together with [selectedStep] (Ctrl+click, Shift+click); always in the same stack. */
    internal val extraSelected: MutableSet<MacroStep> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    internal var selectedOwner: MutableList<MacroStep>? = null
    internal var paletteScroll = 0
    internal var paletteSearch = ""
    internal var inspectorScroll = 0
    internal var inspectorMaxScroll = 0
    internal var focusedField: String? = null
    internal var fieldText = ""
    internal var fieldInitialText = ""
    internal var fieldCursor = 0
    internal var fieldSelectionAnchor = -1
    internal var fieldSelecting: FieldBinding? = null
    internal var fieldSelectingBounds: GuiRect? = null
    internal var fieldSelectionDragAnchor = -1
    internal var focusedSetter: Consumer<String>? = null
    // Setters rebuilt each frame by field id. Multi-field editors of immutable records close over the record they
    // were drawn with, so a commit must use the newest setter, not the one captured when the field was clicked.
    internal val liveSetters = HashMap<String, Consumer<String>?>()
    internal var drag: DragState? = null
    internal var lastLayout: Layout? = null
    internal var currentMouseX = 0
    internal var currentMouseY = 0
    internal var dragGhostX = 0f
    internal var dragGhostY = 0f
    internal var dragGhostInitialized = false
    internal val documentHistory: BoundedUndoHistory<DocumentSnapshot>
    internal var fieldHistory: BoundedUndoHistory<FieldDraftState>? = null
    internal var restoringHistory = false
    internal var picker: PickerState? = null
    /** Editing engine (undo, word editing, clipboard) behind the picker's search box; it adopts the picker's state per edit. */
    internal val pickerEngine = TextFieldModel(128)
    internal var pickerSearchSelecting: PickerState? = null
    internal var pickerSearchSelectionBounds: GuiRect? = null
    internal var pickerSearchDragAnchor = -1
    internal var globalManagerOpen = false
    internal var globalNameDraft = ""
    internal var globalNewType = MacroValue.Type.TEXT
    internal var globalScroll = 0
    internal var notice = ""
    internal var noticeUntil = 0L
    internal var replayingCanvasTargets = false
    internal var canvasTransformScale = 1.0f
    internal var canvasTransformX = 0f
    internal var canvasTransformY = 0f
    internal var canvasTransformClip: GuiRect? = null
    internal var canvasTransformActive = false
    internal var canvasTargetCacheValid = false
    internal var editorDiagnosticsActive = false
    internal var editorDiagnosticTick = Long.MIN_VALUE
    internal var editorDiagnosticEvents = 0
    internal var suppressedEditorDiagnosticEvents = 0
    internal var frameMaxNodeWidth = 0
    internal var frameViewportClippedNodes = 0
    internal var frameStackBlocks = 0
    internal var frameCBlocks = 0
    internal var editorMaxStackBlocks = 0
    internal var editorMaxCBlocks = 0
    internal var editorMaxNodeWidthWorld = 0
    internal var editorMaxNodeWidthPixels = 0
    internal var editorLastViewportClippedNodes = 0
    internal var editorMaxViewportClippedNodes = 0
    internal var editorLastCanvasViewportWidth = 0
    internal var editorLastCanvasZoomPercent = 100
    internal var workspaceRevision = 0
    internal var cachedWorkspaceRevision = -1
    internal var cachedCanvasViewport: GuiRect? = null
    internal var cachedCanvasFont: Font? = null
    internal var cachedCanvasTab: Tab? = null
    internal var cachedCanvasFunction: MacroFunction? = null
    internal var cachedCanvasPanX = 0f
    internal var cachedCanvasPanY = 0f
    internal var cachedCanvasZoom = 0f
    internal var visibleScriptsRevision = -1
    internal var visibleScriptsViewport: GuiRect? = null
    internal var visibleScriptsPanX = 0f
    internal var visibleScriptsPanY = 0f
    internal var visibleScriptsZoom = 0f
    internal var visibleScriptsFont: Font? = null
    internal var visibleDetachedPlacements: List<CanvasDetachedPlacement> = emptyList()
    internal var visibleDetachedRevision = -1
    internal var visibleDetachedViewport: GuiRect? = null
    internal var visibleDetachedPanX = 0f
    internal var visibleDetachedPanY = 0f
    internal var visibleDetachedZoom = 0f
    internal var visibleDetachedFont: Font? = null

    /** The blocks as they were when the editor opened; "Discard changes" goes back to this. */
    internal val openingSnapshot: DocumentSnapshot
    internal var discardArmedUntilNanos = 0L

    init {
        selectedScript = macro?.primaryKeyScript()
        selectedFunction = firstFunction()
        openingSnapshot = captureDocumentSnapshot()
        documentHistory = BoundedUndoHistory(HISTORY_LIMIT, openingSnapshot)
    }

    override fun init() {
        super.init()
        if (editorDiagnosticsActive) return
        editorDiagnosticsActive = true
        editorDiagnosticTick = Long.MIN_VALUE
        editorDiagnosticEvents = 0
        suppressedEditorDiagnosticEvents = 0
        GeilerAddonsLog.setModuleDiagnosticsEnabled(EDITOR_DIAGNOSTIC_CATEGORY, EDITOR_DIAGNOSTIC_MODULE, true)
        logEditorDiagnostic("STATUS action=open,macroId=${macro?.id() ?: -1},scripts=${macro?.scripts()?.size ?: 0},viewport=${width}x$height")
    }

    internal fun editorDiagnosticGameTick(): Long {
        val level = minecraft?.level
        return level?.gameTime ?: System.currentTimeMillis() / 50L
    }

    internal fun logEditorDiagnostic(line: String) {
        if (!editorDiagnosticsActive) return
        val tick = editorDiagnosticGameTick()
        if (editorDiagnosticTick != tick) {
            editorDiagnosticTick = tick
            editorDiagnosticEvents = 0
        }
        if (editorDiagnosticEvents >= EDITOR_DIAGNOSTIC_EVENT_LIMIT) {
            suppressedEditorDiagnosticEvents++
            return
        }
        editorDiagnosticEvents++
        GeilerAddonsLog.write(EDITOR_DIAGNOSTIC_CATEGORY, EDITOR_DIAGNOSTIC_MODULE, tick,
            "$line,suppressedEvents=$suppressedEditorDiagnosticEvents")
        suppressedEditorDiagnosticEvents = 0
    }

    internal fun finishEditorDiagnostics() {
        if (!editorDiagnosticsActive) return
        val tick = editorDiagnosticGameTick()
        GeilerAddonsLog.write(EDITOR_DIAGNOSTIC_CATEGORY, EDITOR_DIAGNOSTIC_MODULE, tick,
            "STATUS action=close,macroId=${macro?.id() ?: -1},maxNodeWidthWorld=$editorMaxNodeWidthWorld," +
                "maxNodeWidthPx=$editorMaxNodeWidthPixels,canvasViewportWidthPx=$editorLastCanvasViewportWidth," +
                "canvasZoomPercent=$editorLastCanvasZoomPercent,viewportClippedNodesLast=$editorLastViewportClippedNodes," +
                "viewportClippedNodesMax=$editorMaxViewportClippedNodes,stackBlocksMax=$editorMaxStackBlocks," +
                "cBlocksMax=$editorMaxCBlocks,suppressedEvents=$suppressedEditorDiagnosticEvents")
        if (suppressedEditorDiagnosticEvents > 0) {
            GeilerAddonsLog.write(EDITOR_DIAGNOSTIC_CATEGORY, EDITOR_DIAGNOSTIC_MODULE, tick,
                "EVENTS_SUPPRESSED count=$suppressedEditorDiagnosticEvents")
        }
        editorDiagnosticsActive = false
        GeilerAddonsLog.setModuleDiagnosticsEnabled(EDITOR_DIAGNOSTIC_CATEGORY, EDITOR_DIAGNOSTIC_MODULE, false)
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        currentMouseX = mouseX
        currentMouseY = mouseY
        hitTargets.clear()
        liveSetters.clear()
        dropSlots.clear()
        graphics.fill(0, 0, width, height, DIALOG_SHADE)

        val layout = layout()
        lastLayout = layout
        roundedRectBordered(graphics, layout.panel.x, layout.panel.y, layout.panel.w, layout.panel.h,
            RADIUS, PANEL_TOP, PANEL_BOTTOM, BORDER)
        renderHeader(graphics, layout, mouseX, mouseY)

        renderPalette(graphics, layout.palette, mouseX, mouseY)
        renderCanvas(graphics, layout.canvas, mouseX, mouseY)
        renderInspector(graphics, layout.inspector, mouseX, mouseY)
        renderFooter(graphics, layout)
        renderDragPreview(graphics, mouseX, mouseY)
        renderPicker(graphics, mouseX, mouseY)
        renderGlobalManager(graphics, mouseX, mouseY)
    }

    internal fun layout(): Layout {
        val panelW = maxOf(280, width - MARGIN * 2)
        val panelH = maxOf(180, height - MARGIN * 2)
        val panel = GuiRect(MARGIN, MARGIN, panelW, panelH)
        val footerY = panel.y + panel.h - FOOTER_HEIGHT
        val contentY = panel.y + HEADER_HEIGHT + 2
        val contentH = maxOf(100, footerY - contentY - 4)
        val innerX = panel.x + 7
        val innerW = panel.w - 14
        val gap = 6
        val paletteW = maxOf(92, minOf(194, Math.round(innerW * 0.20f)))
        var inspectorW = maxOf(150, minOf(310, Math.round(innerW * 0.27f)))
        var canvasW = innerW - paletteW - inspectorW - gap * 2
        var adjustedPaletteW = paletteW
        if (canvasW < 220) {
            adjustedPaletteW = maxOf(68, minOf(paletteW, Math.round(innerW * 0.18f)))
            inspectorW = maxOf(120, minOf(inspectorW, Math.round(innerW * 0.27f)))
            canvasW = innerW - adjustedPaletteW - inspectorW - gap * 2
        }
        val palette = GuiRect(innerX, contentY, adjustedPaletteW, contentH)
        val canvas = GuiRect(palette.x + palette.w + gap, contentY, canvasW, contentH)
        val inspector = GuiRect(canvas.x + canvas.w + gap, contentY, inspectorW, contentH)
        return Layout(panel, palette, canvas, inspector)
    }

    internal fun renderHeader(graphics: GuiGraphicsExtractor, layout: Layout, mouseX: Int, mouseY: Int) {
        val panel = layout.panel
        graphics.text(font, "Macro Editor", panel.x + 13, panel.y + 8, TEXT_PRIMARY)
        val subtitle = if (macro == null) "No macro selected" else "Macro ${macro.id()}  ·  ${macro.name()}"
        graphics.text(font, trim(subtitle, panel.w - 170), panel.x + 13, panel.y + 22, TEXT_MUTED)

        val doneW = minOf(68, maxOf(50, panel.w / 7))
        val done = GuiRect(panel.x + panel.w - doneW - 9, panel.y + 7, doneW, 20)
        button(graphics, "Done", done, mouseX, mouseY, null, this::closeToParent, false, 0)

        var x = panel.x + 12
        val y = panel.y + 42
        val code = GuiRect(x, y, 65, 20)
        button(graphics, "Code", code, mouseX, mouseY, null,
            { commitFocusedField(); tab = Tab.CODE; clearSelection() }, tab == Tab.CODE, categoryColor(Category.ACTIONS))
        x += code.w + 4
        val functions = GuiRect(x, y, 87, 20)
        button(graphics, "My Blocks", functions, mouseX, mouseY, null,
            { commitFocusedField(); tab = Tab.FUNCTIONS; clearSelection(); ensureFunction() },
            tab == Tab.FUNCTIONS, categoryColor(Category.FUNCTIONS))
        val globals = GuiRect(functions.x + functions.w + 4, y, 72, 20)
        button(graphics, "Globals", globals, mouseX, mouseY, null,
            { commitFocusedField(); globalManagerOpen = true }, false, categoryColor(Category.VARIABLES))
        val discard = GuiRect(globals.x + globals.w + 4, y, 96, 20)
        button(graphics, if (System.nanoTime() < discardArmedUntilNanos) "Really discard?" else "Discard changes", discard, mouseX, mouseY, null,
            this::discardChanges, false, TEXT_ERROR)
        val saveAs = GuiRect(discard.x + discard.w + 4, y, 70, 20)
        button(graphics, "Save as…", saveAs, mouseX, mouseY, null, this::saveAsCopy, false, categoryColor(Category.ACTIONS))
        val boundScript = ModuleKeybindManager.bindingScript()
        val right = if (boundScript != null && macro != null && macro.scripts().contains(boundScript))
            "Listening for a key…" else "Drag stacks · snap blocks · live run status"
        val textX = saveAs.x + saveAs.w + 7
        val available = done.x - textX - 7
        if (available > 30) graphics.text(font, trim(right, available), textX, y + 6,
            if (right.startsWith("Listening")) TEXT_WARN else TEXT_MUTED)
    }

    internal val wrappedComments = HashMap<Pair<String, Int>, List<String>>()

    internal var rawLinesSource: String? = null
    internal var rawLinesWidth = -1
    internal var rawLines = emptyList<String>()

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = event.x().toInt()
        val y = event.y().toInt()
        currentMouseX = x
        currentMouseY = y
        if (globalManagerOpen) {
            if (event.button() != 0) return true
            if (!globalModalRect().contains(x, y)) {
                commitFocusedField()
                globalManagerOpen = false
                return true
            }
        }
        if (picker != null && event.button() != 0) return true
        if (event.button() == 2 && canvasViewportContains(x, y)) {
            val activeMacro = macro ?: return true
            drag = DragState.pan(x, y, activeMacro.canvasPanX(), activeMacro.canvasPanY())
            return true
        }
        if (event.button() != 0) return super.mouseClicked(event, doubleClick)
        for (i in hitTargets.indices.reversed()) {
            val target = hitTargets[i]
            if (!target.bounds.contains(x, y)) continue
            val targetField = target.field
            if (targetField != null) {
                if (focusedField != null && focusedField != targetField.id) commitFocusedField()
                focusField(targetField)
                fieldCursor = fieldCursorAtMouse(targetField, target.bounds, x)
                fieldSelectionAnchor = -1
                val clicks = TextFieldInput.clickCount(x, y)
                if (clicks >= 2) {
                    // Double click selects a word, triple click the whole field; no drag selection from these.
                    val place = TextFieldInput.caretPlace(fieldText, fieldCursor, clicks)
                    fieldCursor = place.cursor
                    fieldSelectionAnchor = place.anchor
                } else {
                    fieldSelecting = targetField
                    fieldSelectingBounds = target.bounds
                    fieldSelectionDragAnchor = fieldCursor
                }
                updateFieldHistoryCursor()
                return true
            }
            if (focusedField != null) commitFocusedField()
            if (target.paletteBlock != null) {
                drag = DragState.palette(target.paletteBlock, x, y)
                return true
            }
            if (target.step != null) {
                val owner = target.owner as? MutableList<MacroStep> ?: run {
                    selectStep(target.step, target.owner, target.script, target.function)
                    return true
                }
                val control = (event.modifiers() and InputConstants.MOD_CONTROL) != 0
                val shift = (event.modifiers() and GLFW.GLFW_MOD_SHIFT) != 0
                val alt = (event.modifiers() and GLFW.GLFW_MOD_ALT) != 0
                if ((control || shift) && selectedStep != null && selectedOwner === owner && target.step !== selectedStep) {
                    if (shift) selectRange(owner, target.step) else toggleExtraSelection(target.step)
                    return true
                }
                val inGroup = extraSelected.isNotEmpty() && (target.step === selectedStep || extraSelected.contains(target.step))
                if (!inGroup) selectStep(target.step, target.owner, target.script, target.function)
                drag = DragState.step(target.step, owner, target.script, target.function, x, y, target.bounds)
                // Dragging a block of a multi-selection takes the whole selection; Alt+drag takes it with every block below it.
                drag?.group = if (inGroup) selectionGroup() else if (alt) owner.subList(maxOf(0, owner.indexOf(target.step)), owner.size).toList() else null
                return true
            }
            if (target.script != null) {
                selectScript(target.script)
                drag = DragState.script(target.script, x, y)
                return true
            }
            if (target.function != null) {
                selectFunction(target.function)
                drag = DragState.function(target.function, x, y)
                return true
            }
            target.action?.run()
            return true
        }
        if (focusedField != null) commitFocusedField()
        if (canvasViewportContains(x, y)) {
            val activeMacro = macro ?: return true
            drag = DragState.pan(x, y, activeMacro.canvasPanX(), activeMacro.canvasPanY())
            return true
        }
        val layout = lastLayout
        if (layout != null && layout.panel.contains(x, y)) return true
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        val selectingPicker = pickerSearchSelecting
        val activePicker = picker
        if (selectingPicker != null && activePicker === selectingPicker && event.button() == 0 &&
            pickerSearchSelectionBounds != null) {
            currentMouseX = event.x().toInt()
            currentMouseY = event.y().toInt()
            activePicker.searchCursor = pickerCursorAtMouse(pickerSearchSelectionBounds!!, currentMouseX)
            activePicker.searchSelectionAnchor = if (pickerSearchDragAnchor == activePicker.searchCursor) -1
                else pickerSearchDragAnchor
            return true
        }
        val selectingField = fieldSelecting
        val focused = focusedField
        val fieldBounds = fieldSelectingBounds
        if (selectingField != null && event.button() == 0 && focused != null && selectingField.id == focused &&
            fieldBounds != null) {
            currentMouseX = event.x().toInt()
            currentMouseY = event.y().toInt()
            fieldCursor = fieldCursorAtMouse(selectingField, fieldBounds, currentMouseX)
            fieldSelectionAnchor = if (fieldSelectionDragAnchor == fieldCursor) -1 else fieldSelectionDragAnchor
            updateFieldHistoryCursor()
            return true
        }
        val activeDrag = drag ?: return super.mouseDragged(event, dragX, dragY)
        if (event.button() != 0 && event.button() != 2) return super.mouseDragged(event, dragX, dragY)
        val x = event.x().toInt()
        val y = event.y().toInt()
        currentMouseX = x
        currentMouseY = y
        val dx = x - activeDrag.startX
        val dy = y - activeDrag.startY
        if (!activeDrag.moved && dx * dx + dy * dy >= DRAG_THRESHOLD_SQUARED) activeDrag.moved = true
        if (!activeDrag.moved) return true
        when (activeDrag.kind) {
            DragKind.PAN -> macro?.let { activeMacro ->
                activeMacro.setCanvasView(activeDrag.startPanX + dx, activeDrag.startPanY + dy, activeMacro.canvasZoom())
                viewChanged()
            }
            DragKind.SCRIPT -> {
                val script = activeDrag.script!!
                val activeMacro = macro
                if (activeMacro != null) {
                    val zoom = canvasZoomFactor(activeMacro.canvasZoom())
                    script.setCanvasPosition(activeDrag.startCanvasX + dx / zoom, activeDrag.startCanvasY + dy / zoom)
                    viewChanged()
                }
            }
            DragKind.FUNCTION -> {
                val function = activeDrag.function!!
                val activeMacro = macro
                if (activeMacro != null) {
                    val zoom = canvasZoomFactor(activeMacro.canvasZoom())
                    function.setCanvasPosition(activeDrag.startCanvasX + dx / zoom, activeDrag.startCanvasY + dy / zoom)
                    viewChanged()
                }
            }
            else -> Unit
        }
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (pickerSearchSelecting != null && event.button() == 0) {
            pickerSearchSelecting = null
            pickerSearchSelectionBounds = null
            pickerSearchDragAnchor = -1
            val activePicker = picker
            if (activePicker != null && activePicker.searchSelectionAnchor == activePicker.searchCursor) {
                activePicker.searchSelectionAnchor = -1
            }
            return true
        }
        if (fieldSelecting != null && event.button() == 0) {
            fieldSelecting = null
            fieldSelectingBounds = null
            fieldSelectionDragAnchor = -1
            if (fieldSelectionAnchor == fieldCursor) fieldSelectionAnchor = -1
            updateFieldHistoryCursor()
            return true
        }
        if (drag == null || (event.button() != 0 && event.button() != 2)) return super.mouseReleased(event)
        val released = drag!!
        val x = event.x().toInt()
        val y = event.y().toInt()
        currentMouseX = x
        currentMouseY = y
        drag = null
        when (released.kind) {
            DragKind.PALETTE -> {
                val palette = released.palette!!
                if (!released.moved) insertPalette(palette, null) else {
                    val target = findDropSlot(x, y)
                    if (target != null) insertPalette(palette, target)
                    else if (tab == Tab.CODE && canvasViewportContains(x, y)) insertPaletteDetached(palette, x - 40, y - 10)
                }
                return true
            }
            DragKind.STEP -> if (!released.moved) {
                // A plain click on one block of a multi-selection selects just that block.
                if (extraSelected.isNotEmpty() && released.step != null) {
                    extraSelected.clear()
                    selectedStep = released.step
                }
            } else {
                val step = released.step!!
                val activeMacro = macro
                if ((released.group?.size ?: 0) > 1 && findDropSlot(x, y) == null && lastLayout?.palette?.contains(x, y) != true) {
                    flash("Drop several blocks into a stack")
                    return true
                }
                if (lastLayout?.palette?.contains(x, y) == true) {
                    deleteDraggedStep(released)
                    return true
                }
                if (step is MacroStep.Comment && activeMacro != null && released.owner === activeMacro.detachedBlocks()) {
                    val target = findDropSlot(x, y)
                    if (target != null) moveStep(released, target)
                    else if (tab == Tab.CODE && canvasViewportContains(x, y)) {
                        moveStepToDetached(released, x - released.pointerOffsetX, y - released.pointerOffsetY)
                    }
                    return true
                }
                val target = findDropSlot(x, y)
                if (target != null) moveStep(released, target)
                else if (tab == Tab.CODE && canvasViewportContains(x, y) &&
                    (released.function == null || released.owner === activeMacro?.detachedBlocks())) {
                    moveStepToDetached(released, x - released.pointerOffsetX, y - released.pointerOffsetY)
                }
                return true
            }
            DragKind.SCRIPT, DragKind.FUNCTION -> {
                recordDocumentEdit()
                viewChanged()
                return true
            }
            DragKind.PAN -> {
                viewChanged()
                return true
            }
            else -> return true
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val layout = lastLayout ?: return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        val x = mouseX.toInt()
        val y = mouseY.toInt()
        if (globalManagerOpen) {
            // The modal owns the wheel; outside it the canvas behind must not zoom or scroll.
            if (!globalModalRect().contains(x, y)) return true
            val definitions = MacrosModule.INSTANCE.globalVariables().definitions()
            val visibleRows = maxOf(1, (globalModalRect().h - 166) / 51)
            val maxScroll = maxOf(0, definitions.size - visibleRows)
            globalScroll = clamp(globalScroll - kotlin.math.sign(scrollY).toInt() * 2, 0, maxScroll)
            return true
        }
        val activePicker = picker
        if (activePicker != null) {
            activePicker.scroll = clamp(activePicker.scroll - kotlin.math.sign(scrollY).toInt() * 3,
                0, activePicker.maxScroll)
            return true
        }
        // Side panels win over the canvas: the inspector sits inside the canvas bounds and its wheel was zooming instead.
        if (layout.palette.contains(x, y)) paletteScroll = maxOf(0, paletteScroll - kotlin.math.sign(scrollY).toInt() * 30)
        else if (layout.inspector.contains(x, y)) inspectorScroll = clamp(
            inspectorScroll - kotlin.math.sign(scrollY).toInt() * 28, 0, inspectorMaxScroll)
        else if (canvasViewportContains(x, y)) {
            if (scrollY != 0.0) {
                val factor = Math.pow(1.20, maxOf(-4.0, minOf(4.0, scrollY))).toFloat()
                setZoomAround(factor, mouseX, mouseY)
            }
        } else return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val activePicker = picker
        if (activePicker != null) {
            if (activePicker.searchable && event.isAllowedChatCharacter()) replacePickerSearch(event.codepointAsString())
            return true
        }
        if (focusedField == null || !event.isAllowedChatCharacter()) return super.charTyped(event)
        replaceFocusedFieldText(event.codepointAsString())
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val control = (event.modifiers() and InputConstants.MOD_CONTROL) != 0
        val shift = (event.modifiers() and GLFW.GLFW_MOD_SHIFT) != 0
        val activePicker = picker
        if (activePicker != null) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                picker = null
                return true
            }
            if (activePicker.searchable) {
                pickerEngine.maxLength = 128
                pickerEngine.adopt(activePicker.search, activePicker.searchCursor, activePicker.searchSelectionAnchor)
                val outcome = TextFieldInput.handleKey(pickerEngine, event, "macro-picker-search")
                if (outcome != TextFieldInput.Outcome.IGNORED) {
                    if (outcome == TextFieldInput.Outcome.CHANGED) activePicker.updateSearch(pickerEngine.text)
                    activePicker.searchCursor = pickerEngine.cursor
                    activePicker.searchSelectionAnchor = pickerEngine.anchor
                    return true
                }
            }
            val options = activePicker.visibleOptions()
            if (event.key() == GLFW.GLFW_KEY_UP || event.key() == GLFW.GLFW_KEY_DOWN) {
                if (options.isNotEmpty()) {
                    val direction = if (event.key() == GLFW.GLFW_KEY_UP) -1 else 1
                    activePicker.selected = clamp(activePicker.selected + direction, 0, options.size - 1)
                    if (activePicker.selected < activePicker.scroll) activePicker.scroll = activePicker.selected
                    if (activePicker.selected >= activePicker.scroll + activePicker.visibleRows) {
                        activePicker.scroll = activePicker.selected - activePicker.visibleRows + 1
                    }
                }
                return true
            }
            if (event.key() == InputConstants.KEY_RETURN && options.isNotEmpty()) {
                options[activePicker.selected].action.run()
                picker = null
                return true
            }
            return true
        }
        // Canvas shortcuts (Delete, Backspace, undo, redo) must not edit the canvas behind the open global variables modal.
        if (globalManagerOpen && focusedField == null && event.key() != InputConstants.KEY_ESCAPE) return true
        if (control && event.key() == GLFW.GLFW_KEY_Z) {
            if (focusedField != null) {
                if (focusedField != "palette-search") {
                    if (shift) redoFieldDraft() else undoFieldDraft()
                }
                return true
            }
            if (shift) redoLastEdit() else undoLastEdit()
            return true
        }
        if (control && event.key() == GLFW.GLFW_KEY_Y) {
            if (focusedField != null) {
                if (focusedField != "palette-search") redoFieldDraft()
                return true
            }
            redoLastEdit()
            return true
        }
        if (focusedField != null) {
            if (control && event.key() == GLFW.GLFW_KEY_A) {
                fieldSelectionAnchor = if (fieldText.isEmpty()) -1 else 0
                fieldCursor = fieldText.length
                updateFieldHistoryCursor()
                return true
            }
            if ((control && event.key() == GLFW.GLFW_KEY_C) ||
                (control && event.key() == GLFW.GLFW_KEY_INSERT)) {
                copySelectionToClipboard(fieldText, fieldSelectionAnchor, fieldCursor)
                return true
            }
            if ((control && event.key() == GLFW.GLFW_KEY_X) ||
                (shift && event.key() == GLFW.GLFW_KEY_DELETE)) {
                if (hasTextSelection(fieldSelectionAnchor, fieldCursor)) {
                    copySelectionToClipboard(fieldText, fieldSelectionAnchor, fieldCursor)
                    replaceFocusedFieldText("")
                }
                return true
            }
            if ((control && event.key() == GLFW.GLFW_KEY_V) ||
                (shift && event.key() == GLFW.GLFW_KEY_INSERT)) {
                replaceFocusedFieldText(minecraft?.keyboardHandler?.clipboard ?: "")
                return true
            }
            if (control && (event.key() == InputConstants.KEY_BACKSPACE || event.key() == GLFW.GLFW_KEY_DELETE)) {
                deleteFocusedFieldWord(event.key() == InputConstants.KEY_BACKSPACE)
                return true
            }
            if (control && (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT)) {
                moveFocusedFieldCursor(if (event.key() == GLFW.GLFW_KEY_LEFT) ClickGuiTextEditing.wordLeft(fieldText, fieldCursor)
                    else ClickGuiTextEditing.wordRight(fieldText, fieldCursor), shift)
                updateFieldHistoryCursor()
                return true
            }
            if (event.key() == InputConstants.KEY_BACKSPACE || event.key() == GLFW.GLFW_KEY_DELETE) {
                deleteFocusedField(event.key() == InputConstants.KEY_BACKSPACE)
                return true
            }
            if (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT) {
                val direction = if (event.key() == GLFW.GLFW_KEY_LEFT) -1 else 1
                if (!shift && hasTextSelection(fieldSelectionAnchor, fieldCursor)) {
                    fieldCursor = if (direction < 0) minOf(fieldSelectionAnchor, fieldCursor)
                        else maxOf(fieldSelectionAnchor, fieldCursor)
                    fieldSelectionAnchor = -1
                } else {
                    var next = fieldCursor
                    if (direction < 0 && next > 0) next -= Character.charCount(fieldText.codePointBefore(next))
                    else if (direction > 0 && next < fieldText.length) {
                        next += Character.charCount(fieldText.codePointAt(next))
                    }
                    moveFocusedFieldCursor(next, shift)
                }
                updateFieldHistoryCursor()
                return true
            }
            if (event.key() == GLFW.GLFW_KEY_HOME || event.key() == GLFW.GLFW_KEY_END) {
                moveFocusedFieldCursor(if (event.key() == GLFW.GLFW_KEY_HOME) 0 else fieldText.length, shift)
                updateFieldHistoryCursor()
                return true
            }
            if (event.key() == InputConstants.KEY_RETURN) {
                commitFocusedField()
                return true
            }
            if (event.key() == InputConstants.KEY_ESCAPE) {
                cancelFocusedField()
                return true
            }
        }
        if (control && focusedField == null && !globalManagerOpen) {
            when (event.key()) {
                GLFW.GLFW_KEY_C -> { copySelectedStep(); return true }
                GLFW.GLFW_KEY_V -> { pasteStep(); return true }
                GLFW.GLFW_KEY_D -> { duplicateSelectedStep(); return true }
            }
        }
        if (globalManagerOpen && event.key() == InputConstants.KEY_ESCAPE) {
            globalManagerOpen = false
            return true
        }
        if (event.key() == InputConstants.KEY_ESCAPE) {
            if (isBindingInThisEditor()) ModuleKeybindManager.cancelBinding() else onClose()
            return true
        }
        if (event.key() == GLFW.GLFW_KEY_DELETE || event.key() == InputConstants.KEY_BACKSPACE) {
            removeSelectedStep()
            return true
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        commitFocusedField()
        if (isBindingInThisEditor()) ModuleKeybindManager.cancelBinding()
        closeToParent()
    }

    override fun removed() {
        drag = null
        if (isBindingInThisEditor()) ModuleKeybindManager.cancelBinding()
        finishEditorDiagnostics()
        super.removed()
    }

    internal fun closeToParent() {
        drag = null
        commitFocusedField()
        if (isBindingInThisEditor()) ModuleKeybindManager.cancelBinding()
        dirty()
        minecraft?.gui?.setScreen(parent)
    }

    internal fun isBindingInThisEditor(): Boolean {
        val script = ModuleKeybindManager.bindingScript()
        val key = ModuleKeybindManager.bindingKeyStep()
        return (macro != null && ((script != null && macro.scripts().contains(script)) ||
            ModuleKeybindManager.bindingMacro() === macro)) || (key != null && selectedStep === key)
    }

    internal data class Layout(val panel: GuiRect, val palette: GuiRect, val canvas: GuiRect, val inspector: GuiRect)

    internal enum class Tab { CODE, FUNCTIONS }

    internal enum class Category(val label: String, val shortLabel: String, val color: Int) {
        ACTIONS("Actions", "Act", COLOR_MOTION),
        CONTROL("Control", "Ctrl", COLOR_CONTROL),
        INPUT("Player Input", "Input", COLOR_INPUT),
        INVENTORY("Inventory", "Inv", COLOR_INPUT),
        DISPLAY("Display", "View", 0xFF2EB8D4.toInt()),
        VARIABLES("Data", "Data", COLOR_VARIABLE),
        FUNCTIONS("Reusable", "Reuse", COLOR_FUNCTION),
        WORLD("World", "Wld", 0xFF668E3D.toInt())
    }

    internal enum class DragKind { PAN, SCRIPT, FUNCTION, STEP, PALETTE }

    internal data class PaletteBlock(val label: String, val hint: String, val category: Category,
        val factory: Supplier<MacroStep>)

    internal data class PaletteRow(val category: Category, val block: PaletteBlock?, val header: Boolean)

    internal data class PaletteLayout(val rows: List<PaletteRow>, val contentHeight: Int)

    internal enum class ChipKind { VALUE, CHOICE, CONDITION }

    internal data class BlockPreview(val prefix: String, val value: String, val suffix: String,
        val kind: ChipKind = ChipKind.VALUE)

    internal class CBlockLayout(val bars: IntArray, val inners: IntArray, val branches: List<MutableList<MacroStep>>,
        val labels: List<String?>, val cap: Boolean, val loop: Boolean) {
        val height: Int = bars.sum() + inners.sum()
    }

    internal data class PickerOption(val label: String, val action: Runnable)

    internal data class CanvasScriptPlacement(val script: MacroScript, val x: Int, val y: Int,
        val width: Int, val zoom: Float)

    internal data class CanvasDetachedPlacement(val step: MacroStep, val index: Int, val x: Int, val y: Int,
        val width: Int, val height: Int, val note: Boolean)

    internal data class ListLayout(val starts: IntArray, val heights: IntArray, val totalHeight: Int) {
        fun firstIntersecting(y: Int): Int {
            var low = 0
            var high = heights.size
            while (low < high) {
                val middle = (low + high) ushr 1
                if (starts[middle] + heights[middle] < y) low = middle + 1 else high = middle
            }
            return low
        }
    }

    internal class PickerState(title: String?, options: List<PickerOption>, val searchable: Boolean) {
        val title: String = title ?: "Choose an option"
        private val options: List<PickerOption> = options.toList()
        var search = ""
        var searchCursor = 0
        var searchSelectionAnchor = -1
        private var cachedSearch: String? = null
        private var cachedVisibleOptions: List<PickerOption>? = null
        var scroll = 0
        var maxScroll = 0
        var visibleRows = 1
        var selected = 0

        fun updateSearch(value: String?) {
            search = value ?: ""
            searchCursor = search.length
            searchSelectionAnchor = -1
            selected = 0
            scroll = 0
            cachedSearch = null
            cachedVisibleOptions = null
        }

        fun visibleOptions(): List<PickerOption> {
            if (!searchable || JavaStringSemantics.isBlank(search)) return options
            if (search != cachedSearch) {
                val query = search.lowercase(Locale.ROOT)
                cachedVisibleOptions = options.filter { it.label.lowercase(Locale.ROOT).contains(query) }
                cachedSearch = search
            }
            return cachedVisibleOptions ?: emptyList()
        }
    }

    internal data class DocumentSnapshot(val scriptsJson: String?, val detachedJson: String?,
        val functions: List<FunctionSnapshot>, val globals: List<GlobalVariableSnapshot>)

    internal data class FunctionSnapshot(val id: String, val name: String, val parameters: List<MacroFunction.Parameter?>,
        val stepsJson: String, val canvasX: Float, val canvasY: Float)

    internal data class GlobalVariableSnapshot(val definition: MacroVariableStore.Definition, val liveValue: String)

    internal data class FieldDraftState(val text: String, val cursor: Int, val selectionAnchor: Int)

    internal data class FieldBinding(val id: String, val getter: Supplier<String>, val setter: Consumer<String>,
        val leftInset: Int = 7, val rightInset: Int = 5)

    internal data class VisibleFieldLayout(val text: String, val startIndex: Int, val cursorIndex: Int,
        val endIndex: Int, val prefixWidth: Int, val caretWidth: Int)

    internal data class HitTarget(val bounds: GuiRect, val action: Runnable?, val step: MacroStep?,
        val owner: List<MacroStep>?, val paletteBlock: PaletteBlock?, val script: MacroScript?,
        val function: MacroFunction?, val field: FieldBinding?)

    internal data class DropSlot(val bounds: GuiRect, val owner: MutableList<MacroStep>, val index: Int,
        val functionScope: Boolean, val script: MacroScript?, val function: MacroFunction?, val depth: Int)

    internal class DragState private constructor(
        val kind: DragKind,
        val startX: Int,
        val startY: Int,
        val startPanX: Float,
        val startPanY: Float,
        val startCanvasX: Float,
        val startCanvasY: Float,
        val script: MacroScript?,
        val function: MacroFunction?,
        val step: MacroStep?,
        val owner: MutableList<MacroStep>?,
        val palette: PaletteBlock?,
        val pointerOffsetX: Int,
        val pointerOffsetY: Int
    ) {
        var moved = false
        /** Blocks moved together with [step] (a multi-selection or Alt+drag); null for a single block. */
        var group: List<MacroStep>? = null

        companion object {
            fun pan(x: Int, y: Int, panX: Float, panY: Float) = DragState(
                DragKind.PAN, x, y, panX, panY, 0f, 0f, null, null, null, null, null, 0, 0)

            fun palette(block: PaletteBlock, x: Int, y: Int) = DragState(
                DragKind.PALETTE, x, y, 0f, 0f, 0f, 0f, null, null, null, null, block, 0, 0)

            fun script(script: MacroScript, x: Int, y: Int) = DragState(
                DragKind.SCRIPT, x, y, 0f, 0f, script.canvasX(), script.canvasY(), script, null, null, null, null, 0, 0)

            fun function(function: MacroFunction, x: Int, y: Int) = DragState(
                DragKind.FUNCTION, x, y, 0f, 0f, function.canvasX(), function.canvasY(), null, function,
                null, null, null, 0, 0)

            fun step(step: MacroStep, owner: MutableList<MacroStep>, script: MacroScript?,
                function: MacroFunction?, x: Int, y: Int, bounds: GuiRect) = DragState(
                DragKind.STEP, x, y, 0f, 0f, 0f, 0f, script, function, step, owner, null,
                x - bounds.x, y - bounds.y)
        }
    }
}
