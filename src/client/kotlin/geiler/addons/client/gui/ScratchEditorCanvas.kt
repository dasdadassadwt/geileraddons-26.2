package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER_ENABLED
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_TOP
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.TEXT_ERROR
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.selectionOutline
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.gui.ScratchMacroEditorScreen.CBlockLayout
import geiler.addons.client.gui.ScratchMacroEditorScreen.CanvasDetachedPlacement
import geiler.addons.client.gui.ScratchMacroEditorScreen.CanvasScriptPlacement
import geiler.addons.client.gui.ScratchMacroEditorScreen.Category
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.BLOCK_HEIGHT
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.C_BOTTOM_BAR
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.C_INNER_MIN
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.C_MID_BAR
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.C_MIN_WIDTH
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.GRID_STEP
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.HAT_HEIGHT
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.MAX_TREE_DEPTH
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.WHITESPACE_RUN
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.canBindScript
import geiler.addons.client.gui.ScratchMacroEditorScreen.DropSlot
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldBinding
import geiler.addons.client.gui.ScratchMacroEditorScreen.ListLayout
import geiler.addons.client.gui.ScratchMacroEditorScreen.PickerOption
import geiler.addons.client.gui.ScratchMacroEditorScreen.Tab
import geiler.addons.client.macro.MacroFunction
import geiler.addons.client.macro.MacroRisk
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.Risk
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.Locale
import java.util.function.Consumer
import java.util.function.Supplier
import kotlin.math.ceil
import kotlin.math.floor
import net.minecraft.client.gui.GuiGraphicsExtractor

internal fun ScratchMacroEditorScreen.renderPalette(graphics: GuiGraphicsExtractor, pane: GuiRect, mouseX: Int, mouseY: Int) {
    drawPanel(graphics, pane, "Blocks", if (tab == Tab.FUNCTIONS)
        "Search nodes for this reusable block" else "Search a category, then click or drag")
    val viewport = GuiRect(pane.x + 6, pane.y + 39, pane.w - 12, maxOf(18, pane.h - 46))
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    renderBlockPalette(graphics, viewport, mouseX, mouseY)
    graphics.disableScissor()
}

internal fun ScratchMacroEditorScreen.renderBlockPalette(graphics: GuiGraphicsExtractor, viewport: GuiRect, mouseX: Int, mouseY: Int) {
    val search = GuiRect(viewport.x + 3, viewport.y + 1, viewport.w - 6, 20)
    val searchFocused = focusedField == "palette-search"
    roundedRectBordered(graphics, search.x, search.y, search.w, search.h, RADIUS_SMALL,
        MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, if (searchFocused) CARD_BORDER_ENABLED else BORDER)
    val query = if (searchFocused) fieldText else paletteSearch
    val searchLabel = if (JavaStringSemantics.isBlank(query) && !searchFocused) "Search nodes…" else query
    drawBoundedFieldText(graphics, search, viewport, searchLabel, 5, 5, search.y + 6,
        searchFocused, if (JavaStringSemantics.isBlank(query) && !searchFocused) TEXT_MUTED else TEXT_PRIMARY)
    registerHit(search, viewport, null, null, null, null, null, null,
        FieldBinding("palette-search", Supplier { paletteSearch }, Consumer { value ->
            paletteSearch = safe(value)
            paletteScroll = 0
        }, 5, 5))

    val columns = if (viewport.w >= 330) 4 else if (viewport.w >= 190) 3 else 2
    val categoryH = 18
    val chipGap = 2
    val chipW = maxOf(25, (viewport.w - 6 - chipGap * (columns - 1)) / columns)
    val categoryTop = search.y + search.h + 3
    val categories = Category.values()
    for (i in categories.indices) {
        val value = categories[i]
        val row = i / columns
        val column = i % columns
        val x = viewport.x + 3 + column * (chipW + chipGap)
        val w = if (column == columns - 1 || i == categories.size - 1)
            viewport.x + viewport.w - 3 - x else chipW
        val bounds = GuiRect(x, categoryTop + row * (categoryH + 2), w, categoryH)
        button(graphics, value.shortLabel, bounds, mouseX, mouseY, viewport,
            { category = value; paletteSearch = ""; paletteScroll = 0 },
            category == value && JavaStringSemantics.isBlank(query), categoryColor(value))
    }

    val categoryRows = (categories.size + columns - 1) / columns
    val listTop = categoryTop + categoryRows * (categoryH + 2) + 3
    val list = GuiRect(viewport.x + 1, listTop, viewport.w - 2,
        maxOf(8, viewport.y + viewport.h - 2 - listTop))
    val paletteLayout = paletteLayout(query)
    val rows = paletteLayout.rows
    val contentHeight = paletteLayout.contentHeight
    paletteScroll = clamp(paletteScroll, 0, maxOf(0, contentHeight - list.h))
    var y = list.y - paletteScroll
    // The list scrolls under the search box and category chips, so it gets its own clip (scissors nest by intersection).
    graphics.enableScissor(list.x, list.y, list.x + list.w, list.y + list.h)
    for (row in rows) {
        if (row.header) {
            if (y + 18 > list.y && y < list.y + list.h) {
                graphics.fill(list.x + 2, y + 16, list.x + list.w - 2, y + 17,
                    withOpacity(categoryColor(row.category), 0.48f))
                graphics.text(font, trim(row.category.label, list.w - 8), list.x + 4, y + 4,
                    categoryColor(row.category))
            }
            y += 21
            continue
        }
        val block = row.block ?: continue
        if (y + 39 <= list.y || y >= list.y + list.h) {
            y += 39
            continue
        }
        val bounds = GuiRect(list.x + 1, y + 1, list.w - 4, 35)
        val hovered = bounds.contains(mouseX, mouseY)
        val background = if (hovered) MODULE_PANEL_TOP else MODULE_PANEL_BOTTOM
        roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL,
            background, background, BORDER)
        val paletteColor = categoryColor(block.category)
        val labelW = minOf(bounds.w - 8, font.width(block.label) + 18)
        paintShape(graphics, ScratchBlockShapes.stack(labelW, 17, false), bounds.x + 4, bounds.y + 3,
            paletteColor, blockOutline(paletteColor))
        graphics.text(font, trim(block.label, labelW - 14), bounds.x + 11, bounds.y + 8,
            macroAccentText(0xFFFFFFFF.toInt()))
        graphics.text(font, trim(block.hint, bounds.w - 12), bounds.x + 6, bounds.y + 24, TEXT_MUTED)
        registerHit(bounds, list, null, null, null, block, null, null)
        y += 39
    }
    if (rows.isEmpty()) graphics.centeredText(font, trim("No nodes match this search.", list.w - 8),
        list.x + list.w / 2, list.y + 18, TEXT_MUTED)
    graphics.disableScissor()
}

internal fun ScratchMacroEditorScreen.renderCanvas(graphics: GuiGraphicsExtractor, pane: GuiRect, mouseX: Int, mouseY: Int) {
    drawPanel(graphics, pane, "Workspace", if (tab == Tab.CODE)
        "Move event hats freely · blocks snap into stacks and sockets"
    else "Define a reusable block and edit its local inputs")
    renderCanvasToolbar(graphics, pane, mouseX, mouseY)
    val viewport = GuiRect(pane.x + 5, pane.y + 63, pane.w - 10, maxOf(16, pane.h - 70))
    frameMaxNodeWidth = 0
    frameViewportClippedNodes = 0
    frameStackBlocks = 0
    frameCBlocks = 0
    renderGrid(graphics, viewport)
    val hitStart = hitTargets.size
    val dropStart = dropSlots.size
    if (canReuseCanvasTargets(viewport)) {
        hitTargets.addAll(cachedCanvasHitTargets)
        dropSlots.addAll(cachedCanvasDropSlots)
        replayingCanvasTargets = true
    } else {
        replayingCanvasTargets = false
    }
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    val currentMacro = macro
    if (currentMacro == null) {
        graphics.centeredText(font, "No macro to edit.", viewport.x + viewport.w / 2,
            viewport.y + viewport.h / 2, TEXT_MUTED)
    } else {
        val zoom = canvasZoomFactor(currentMacro.canvasZoom())
        canvasTransformX = viewport.x + 16 + currentMacro.canvasPanX()
        canvasTransformY = viewport.y + 14 + currentMacro.canvasPanY()
        canvasTransformScale = zoom
        canvasTransformClip = viewport
        val worldViewport = GuiRect(
            floor((viewport.x - canvasTransformX) / zoom).toInt(),
            floor((viewport.y - canvasTransformY) / zoom).toInt(),
            maxOf(1, ceil(viewport.w / zoom).toInt()),
            maxOf(1, ceil(viewport.h / zoom).toInt()))
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(canvasTransformX, canvasTransformY)
        pose.scale(zoom, zoom)
        canvasTransformActive = true
        if (tab == Tab.CODE) renderScripts(graphics, worldViewport) else renderFunctionStack(graphics, worldViewport)
        canvasTransformActive = false
        pose.popMatrix()
    }
    graphics.disableScissor()
    recordCanvasLayoutMetrics(viewport, currentMacro?.canvasZoom() ?: 100f)
    if (!replayingCanvasTargets) cacheCanvasTargets(viewport, hitStart, dropStart)
    replayingCanvasTargets = false
    renderDropPreview(graphics, viewport, mouseX, mouseY)
    renderZoomControls(graphics, viewport, mouseX, mouseY)
}

internal fun ScratchMacroEditorScreen.recordCanvasNodeBounds(bounds: GuiRect, viewport: GuiRect) {
    frameMaxNodeWidth = maxOf(frameMaxNodeWidth, bounds.w)
    if (bounds.x < viewport.x || bounds.x.toLong() + bounds.w > viewport.x.toLong() + viewport.w) {
        frameViewportClippedNodes++
    }
}

internal fun ScratchMacroEditorScreen.recordCanvasLayoutMetrics(viewport: GuiRect, zoomPercent: Float) {
    if (!editorDiagnosticsActive) return
    val widthPixels = minOf(Int.MAX_VALUE.toDouble(), ceil(maxOf(0, frameMaxNodeWidth) * canvasTransformScale.toDouble())).toInt()
    editorMaxNodeWidthWorld = maxOf(editorMaxNodeWidthWorld, frameMaxNodeWidth)
    editorMaxNodeWidthPixels = maxOf(editorMaxNodeWidthPixels, widthPixels)
    editorLastViewportClippedNodes = frameViewportClippedNodes
    editorMaxViewportClippedNodes = maxOf(editorMaxViewportClippedNodes, frameViewportClippedNodes)
    editorMaxStackBlocks = maxOf(editorMaxStackBlocks, frameStackBlocks)
    editorMaxCBlocks = maxOf(editorMaxCBlocks, frameCBlocks)
    editorLastCanvasViewportWidth = viewport.w
    editorLastCanvasZoomPercent = Math.round(zoomPercent)
}

internal fun ScratchMacroEditorScreen.canReuseCanvasTargets(viewport: GuiRect): Boolean {
    if (!canvasTargetCacheValid || cachedWorkspaceRevision != workspaceRevision ||
        viewport != cachedCanvasViewport || cachedCanvasFont !== font || cachedCanvasTab != tab ||
        cachedCanvasFunction !== selectedFunction) return false
    val currentMacro = macro
    if (currentMacro == null) return cachedCanvasPanX == 0f && cachedCanvasPanY == 0f && cachedCanvasZoom == 100f
    return cachedCanvasPanX == currentMacro.canvasPanX() && cachedCanvasPanY == currentMacro.canvasPanY() &&
        cachedCanvasZoom == currentMacro.canvasZoom()
}

internal fun ScratchMacroEditorScreen.cacheCanvasTargets(viewport: GuiRect, hitStart: Int, dropStart: Int) {
    cachedCanvasHitTargets.clear()
    cachedCanvasDropSlots.clear()
    cachedCanvasHitTargets.addAll(hitTargets.subList(hitStart, hitTargets.size))
    cachedCanvasDropSlots.addAll(dropSlots.subList(dropStart, dropSlots.size))
    cachedCanvasViewport = viewport
    cachedCanvasFont = font
    cachedCanvasTab = tab
    cachedCanvasFunction = selectedFunction
    cachedWorkspaceRevision = workspaceRevision
    cachedCanvasPanX = macro?.canvasPanX() ?: 0f
    cachedCanvasPanY = macro?.canvasPanY() ?: 0f
    cachedCanvasZoom = macro?.canvasZoom() ?: 100f
    canvasTargetCacheValid = true
}

internal fun ScratchMacroEditorScreen.renderCanvasToolbar(graphics: GuiGraphicsExtractor, pane: GuiRect, mouseX: Int, mouseY: Int) {
    val y = pane.y + 39
    val x = pane.x + 8
    if (tab == Tab.CODE) {
        val buttonW = if (pane.w < 560) maxOf(36, minOf(54, (pane.w - 24) / 5)) else 54
        val buttonsX = pane.x + pane.w - 8 - (buttonW * 5 + 12)
        val addKey = GuiRect(buttonsX, y, buttonW, 19)
        val addRegion = GuiRect(addKey.x + buttonW + 3, y, buttonW, 19)
        val addCall = GuiRect(addRegion.x + buttonW + 3, y, buttonW, 19)
        val addChat = GuiRect(addCall.x + buttonW + 3, y, buttonW, 19)
        val addPest = GuiRect(addChat.x + buttonW + 3, y, buttonW, 19)
        button(graphics, "+ Key", addKey, mouseX, mouseY, pane,
            { addScript(MacroScript.Trigger.KEY_PRESS) }, false, categoryColor(Category.ACTIONS))
        button(graphics, "+ Area", addRegion, mouseX, mouseY, pane,
            { addScript(MacroScript.Trigger.WORLD_REGION) }, false, categoryColor(Category.WORLD))
        button(graphics, "+ Call", addCall, mouseX, mouseY, pane,
            { addScript(MacroScript.Trigger.ON_CALL) }, false, categoryColor(Category.FUNCTIONS))
        button(graphics, "+ Chat", addChat, mouseX, mouseY, pane,
            { addScript(MacroScript.Trigger.CHAT) }, false, categoryColor(Category.ACTIONS))
        button(graphics, "+ Pest", addPest, mouseX, mouseY, pane,
            { addScript(MacroScript.Trigger.PEST_SPAWNED) }, false, categoryColor(Category.ACTIONS))
        val script = selectedScript
        val bindable = canBindScript(script)
        if (bindable) {
            val captureW = minOf(102, maxOf(72, pane.w / 5))
            val capture = GuiRect(x, y, captureW, 19)
            if (capture.x + capture.w + 6 <= buttonsX) {
                val binding = ModuleKeybindManager.bindingScript() === script
                button(graphics, if (binding) "Listening…" else "Set key", capture, mouseX, mouseY, pane,
                    this::toggleScriptBinding, false, if (binding) categoryColor(Category.ACTIONS) else 0)
            }
        }
        val currentMacro = macro
        if (script != null && currentMacro != null && currentMacro.scripts().size > 1) {
            val remove = GuiRect(addKey.x - 34, y, 30, 19)
            if (remove.x >= pane.x + 4) button(graphics, "×", remove, mouseX, mouseY, pane,
                this::removeSelectedScript, false, TEXT_ERROR)
        }
    } else {
        val createW = if (pane.w < 360) maxOf(72, pane.w / 3) else 96
        val selectorX = x
        val selectorW = maxOf(72, pane.x + pane.w - 16 - selectorX - createW - 4)
        val selector = GuiRect(selectorX, y, selectorW, 19)
        val function = selectedFunction
        val name = if (function == null) "Function · choose" else "Function · ${function.name()}"
        button(graphics, name, selector, mouseX, mouseY, pane, this::openFunctionSelector,
            false, categoryColor(Category.FUNCTIONS))
        val create = GuiRect(pane.x + pane.w - 8 - createW, y, createW, 19)
        button(graphics, "+ New block", create, mouseX, mouseY, pane,
            this::createFunction, false, categoryColor(Category.FUNCTIONS))
    }
}

internal fun ScratchMacroEditorScreen.openFunctionSelector() {
    val options = ArrayList<PickerOption>()
    for (function in MacrosModule.INSTANCE.functions()) {
        options.add(PickerOption(function.name()) { selectFunction(function) })
    }
    options.add(PickerOption("+ Create a function", this::createFunction))
    openPicker("Select a function to edit", options)
}

internal fun ScratchMacroEditorScreen.renderScripts(graphics: GuiGraphicsExtractor, viewport: GuiRect) {
    val currentMacro = macro ?: return
    if (visibleScriptsRevision != workspaceRevision || viewport != visibleScriptsViewport ||
        visibleScriptsPanX != currentMacro.canvasPanX() || visibleScriptsPanY != currentMacro.canvasPanY() ||
        visibleScriptsZoom != currentMacro.canvasZoom() || visibleScriptsFont !== font) {
        val visible = ArrayList<CanvasScriptPlacement>()
        val zoom = canvasZoomFactor(currentMacro.canvasZoom())
        for (script in currentMacro.scripts()) {
            val stackW = requiredStackWidth(scriptHeaderLabel(script), script.steps(), 320)
            val x = Math.round(script.canvasX())
            val y = Math.round(script.canvasY())
            val stackH = HAT_HEIGHT + measureList(script.steps(), 0) + ScratchBlockShapes.NOTCH_DEPTH
            if (intersectsViewport(x, y, stackW, stackH, viewport)) {
                visible.add(CanvasScriptPlacement(script, x, y, stackW, zoom))
            }
        }
        visibleScriptPlacements = visible.toList()
        visibleScriptsRevision = workspaceRevision
        visibleScriptsViewport = viewport
        visibleScriptsPanX = currentMacro.canvasPanX()
        visibleScriptsPanY = currentMacro.canvasPanY()
        visibleScriptsZoom = currentMacro.canvasZoom()
        visibleScriptsFont = font
    }
    for (placement in visibleScriptPlacements) {
        renderScriptStack(graphics, viewport, placement.script, placement.x, placement.y,
            placement.width, placement.zoom)
    }
    renderDetachedBlocks(graphics, viewport)
}

/** Draws editor-only blocks that are deliberately absent from every executable script list. */
internal fun ScratchMacroEditorScreen.renderDetachedBlocks(graphics: GuiGraphicsExtractor, viewport: GuiRect) {
    val currentMacro = macro ?: return
    if (currentMacro.detachedBlocks().isEmpty()) return
    if (visibleDetachedRevision != workspaceRevision || viewport != visibleDetachedViewport ||
        visibleDetachedPanX != currentMacro.canvasPanX() || visibleDetachedPanY != currentMacro.canvasPanY() ||
        visibleDetachedZoom != currentMacro.canvasZoom() || visibleDetachedFont !== font) {
        val width = 304
        val visible = ArrayList<CanvasDetachedPlacement>()
        for (index in currentMacro.detachedBlocks().indices) {
            val step = currentMacro.detachedBlocks()[index]
            val base = step as? MacroStep.Base ?: continue
            val x = Math.round(base.editorX())
            val y = Math.round(base.editorY())
            val note = step is MacroStep.Comment
            val height = if (note) 128 else measureStep(step, 0)
            val nodeWidth = if (note) maxOf(width, font.width((step as MacroStep.Comment).text()) + 16)
                else ownStepWidth(step)
            // Cull by the full extent: expanded children can stick out past the block's own width.
            val extent = if (note) nodeWidth else requiredStepWidth(step, 0)
            if (intersectsViewport(x, y, extent, height + 12, viewport)) {
                visible.add(CanvasDetachedPlacement(step, index, x, y, nodeWidth, height, note))
            }
        }
        visibleDetachedPlacements = visible.toList()
        visibleDetachedRevision = workspaceRevision
        visibleDetachedViewport = viewport
        visibleDetachedPanX = currentMacro.canvasPanX()
        visibleDetachedPanY = currentMacro.canvasPanY()
        visibleDetachedZoom = currentMacro.canvasZoom()
        visibleDetachedFont = font
    }
    for (placement in visibleDetachedPlacements) {
        val step = placement.step
        graphics.text(font, if (placement.note) "Note" else "Stored · inactive",
            placement.x + 5, placement.y - 11, TEXT_MUTED)
        drawStepNode(graphics, viewport, step, currentMacro.detachedBlocks(), placement.index,
            GuiRect(placement.x, placement.y, placement.width, placement.height), null, null, 0)
    }
}

internal fun ScratchMacroEditorScreen.intersectsViewport(x: Int, y: Int, w: Int, h: Int, viewport: GuiRect): Boolean =
    x + w >= viewport.x && x <= viewport.x + viewport.w && y + h >= viewport.y && y <= viewport.y + viewport.h

internal fun ScratchMacroEditorScreen.renderScriptStack(graphics: GuiGraphicsExtractor, viewport: GuiRect, script: MacroScript,
    x: Int, y: Int, stackW: Int, zoom: Float) {
    val color = when (script.trigger()) {
        MacroScript.Trigger.KEY_PRESS, MacroScript.Trigger.CHAT,
        MacroScript.Trigger.PEST_SPAWNED, MacroScript.Trigger.PEST_COOLDOWN_READY -> categoryColor(Category.ACTIONS)
        MacroScript.Trigger.WORLD_REGION -> categoryColor(Category.WORLD)
        else -> categoryColor(Category.FUNCTIONS)
    }
    val selected = script === selectedScript
    val hat = drawHat(graphics, x, y, scriptHeaderLabel(script), color, if (selected) TEXT_PRIMARY else blockOutline(color))
    recordCanvasNodeBounds(hat, viewport)
    val state = MacroRunner.scriptState(script.id())
    val stateRect = GuiRect(hat.x + hat.w - 52, hat.y + ScratchBlockShapes.HAT_DOME + 7, 43, 17)
    val stateColor = stateColor(state)
    roundedRect(graphics, stateRect.x, stateRect.y, stateRect.w, stateRect.h, 7, withOpacity(0xFF000000.toInt(), 0.30f))
    graphics.centeredText(font, stateLabel(state), stateRect.x + stateRect.w / 2, stateRect.y + 5, stateColor)
    macro?.let { RiskBadge.draw(graphics, stateRect.x - RiskBadge.WIDTH - 4, stateRect.y + (stateRect.h - RiskBadge.HEIGHT) / 2, MacroRisk.cached(it)) }
    registerHit(hat, viewport, { selectScript(script) }, null, null, null, script, null)

    val contentY = hat.y + hat.h
    val steps = script.steps()
    if (steps.isEmpty()) {
        val socket = GuiRect(x, contentY + ScratchBlockShapes.NOTCH_DEPTH + 2, 140, 22)
        paintSocket(graphics, socket, color, "drop a block here")
        addDropSlot(socket, steps, 0, false, script, null, 0)
        return
    }
    drawStepList(graphics, viewport, steps, x, contentY, stackW, 0, script, null, 0)
}

/** Draws an event hat that hugs its label (with room for the state badge) and returns its bounds. */
internal fun ScratchMacroEditorScreen.drawHat(graphics: GuiGraphicsExtractor, x: Int, y: Int, label: String, color: Int, outline: Int): GuiRect {
    val w = maxOf(font.width(label) + 64, ScratchBlockShapes.HAT_DOME_WIDTH + 24)
    paintShape(graphics, ScratchBlockShapes.hat(w, HAT_HEIGHT), x, y, color, outline)
    graphics.text(font, label, x + 9, y + (HAT_HEIGHT + ScratchBlockShapes.HAT_DOME - 8) / 2 + 1,
        macroAccentText(0xFFFFFFFF.toInt()))
    return GuiRect(x, y, w, HAT_HEIGHT)
}

internal fun ScratchMacroEditorScreen.renderFunctionStack(graphics: GuiGraphicsExtractor, viewport: GuiRect) {
    ensureFunction()
    val function = selectedFunction
    if (function == null) {
        graphics.centeredText(font, trim("Create a reusable block from the left panel.", viewport.w - 12),
            viewport.x + viewport.w / 2, viewport.y + viewport.h / 2, TEXT_MUTED)
        return
    }
    val x = Math.round(function.canvasX())
    val y = Math.round(function.canvasY())
    val w = requiredStackWidth("define  ${function.name()}", function.steps(), 320)
    val functionColor = categoryColor(Category.FUNCTIONS)
    val hat = drawHat(graphics, x, y, "define  ${function.name()}", functionColor, GuiTheme.selectionOutline(functionColor))
    recordCanvasNodeBounds(hat, viewport)
    registerHit(hat, viewport, { selectedStep = null; selectedOwner = null }, null, null, null, null, function)
    val contentY = hat.y + hat.h
    if (function.steps().isEmpty()) {
        val socket = GuiRect(x, contentY + ScratchBlockShapes.NOTCH_DEPTH + 2, 140, 22)
        paintSocket(graphics, socket, functionColor, "drop a block here")
        addDropSlot(socket, function.steps(), 0, true, null, function, 0)
        return
    }
    drawStepList(graphics, viewport, function.steps(), x, contentY, w, 0, null, function, 0)
}

internal fun ScratchMacroEditorScreen.requiredStackWidth(header: String, steps: List<MacroStep>?, minimumWidth: Int): Int {
    val headerWidth = font.width(header) + 64
    val blockWidth = requiredListWidth(steps, maxOf(1, minimumWidth - 16), 0) + 16
    return maxOf(minimumWidth, maxOf(headerWidth, blockWidth))
}

internal fun ScratchMacroEditorScreen.scriptHeaderLabel(script: MacroScript): String = when (script.trigger()) {
    MacroScript.Trigger.KEY_PRESS -> "when  ${script.keybind().displayName()}  pressed"
    MacroScript.Trigger.WORLD_REGION -> regionHatLabel(script.worldRegion())
    MacroScript.Trigger.ON_CALL -> "when this macro is called"
    MacroScript.Trigger.CHAT -> chatHatLabel(script)
    MacroScript.Trigger.PEST_SPAWNED -> "when a pest spawns"
    MacroScript.Trigger.PEST_COOLDOWN_READY -> "when pest cooldown is ready"
}

internal fun ScratchMacroEditorScreen.requiredListWidth(steps: List<MacroStep>?, minimumWidth: Int, nesting: Int): Int {
    var width = minimumWidth
    if (steps == null || nesting > MAX_TREE_DEPTH || steps.isEmpty()) return width
    ensureWidthCacheFont()
    val cachedWidths = measuredListWidths[steps]
    if (cachedWidths != null && cachedWidths[nesting] != 0) return maxOf(minimumWidth, cachedWidths[nesting])
    var measuredWidth = 0
    for (step in steps) measuredWidth = maxOf(measuredWidth, requiredStepWidth(step, nesting))
    val widths = cachedWidths ?: IntArray(MAX_TREE_DEPTH + 1)
    widths[nesting] = measuredWidth
    measuredListWidths[steps] = widths
    width = maxOf(width, measuredWidth)
    return width
}

/** Horizontal extent of a node: its own block plus any expanded children, which may stick out past it. */
internal fun ScratchMacroEditorScreen.requiredStepWidth(step: MacroStep?, nesting: Int): Int {
    if (step == null || nesting > MAX_TREE_DEPTH) return 60
    ensureWidthCacheFont()
    val cachedWidths = measuredStepWidths[step]
    if (cachedWidths != null && cachedWidths[nesting] != 0) return cachedWidths[nesting]
    var width = ownStepWidth(step)
    val layout = if (nesting < MAX_TREE_DEPTH) cBlockLayout(step, nesting) else null
    if (layout != null) for (branch in layout.branches) {
        width = maxOf(width, ScratchBlockShapes.ARM_WIDTH + requiredListWidth(branch, 0, nesting + 1))
    }
    cacheRequiredStepWidth(step, nesting, width, cachedWidths)
    return width
}

/** The block's own width hugs its text, like Scratch. */
internal fun ScratchMacroEditorScreen.ownStepWidth(step: MacroStep): Int {
    ensureWidthCacheFont()
    measuredOwnWidths[step]?.let { return it }
    val preview = inlinePreview(step)
    val container = isContainer(step)
    var width = (if (preview == null) font.width(blockLabel(step)) else previewWidth(preview)) + 18 +
        if (container) 20 else 0
    if (container && ClickGuiState.macroNodeExpanded(step)) {
        width = maxOf(width, C_MIN_WIDTH)
        if (step is MacroStep.Switch) for (b in step.cases()) width = maxOf(width, font.width("case ${b.value()}") + 18)
    }
    width = maxOf(48, width)
    measuredOwnWidths[step] = width
    return width
}

internal fun ScratchMacroEditorScreen.isContainer(step: MacroStep?): Boolean = step is MacroStep.IfElse || step is MacroStep.Repeat ||
    step is MacroStep.RepeatUntil || step is MacroStep.Switch || step is MacroStep.RandomSplit

internal fun ScratchMacroEditorScreen.cacheRequiredStepWidth(step: MacroStep, nesting: Int, width: Int, cachedWidths: IntArray?) {
    val widths = cachedWidths ?: IntArray(MAX_TREE_DEPTH + 1)
    widths[nesting] = width
    measuredStepWidths[step] = widths
}

internal fun ScratchMacroEditorScreen.ensureWidthCacheFont() {
    if (measuredWidthFont === font) return
    measuredWidthFont = font
    measuredStepWidths.clear()
    measuredOwnWidths.clear()
    measuredListWidths.clear()
}

@Suppress("UNCHECKED_CAST")
internal fun ScratchMacroEditorScreen.drawStepList(graphics: GuiGraphicsExtractor, viewport: GuiRect, steps: List<MacroStep>?,
    x: Int, y: Int, w: Int, depth: Int, script: MacroScript?, function: MacroFunction?, nesting: Int): Int {
    if (steps == null || steps.isEmpty() || nesting > MAX_TREE_DEPTH) return y
    val layout = listLayout(steps, nesting)
    val first = layout.firstIntersecting(maxOf(0, viewport.y - y))
    for (i in first until steps.size) {
        val step = steps[i]
        val nodeY = y + layout.starts[i]
        val nodeH = layout.heights[i]
        if (nodeY > viewport.y + viewport.h) break
        val outer = GuiRect(x, nodeY, ownStepWidth(step), nodeH)
        if (intersectsViewport(outer.x, outer.y, requiredStepWidth(step, nesting), outer.h + ScratchBlockShapes.NOTCH_DEPTH, viewport)) {
            drawStepNode(graphics, viewport, step, steps as MutableList<MacroStep>, i, outer, script, function, nesting)
        }
    }
    return y + layout.totalHeight
}

internal fun ScratchMacroEditorScreen.drawStepNode(graphics: GuiGraphicsExtractor, viewport: GuiRect, step: MacroStep,
    owner: MutableList<MacroStep>?, index: Int, bounds: GuiRect, script: MacroScript?, function: MacroFunction?, nesting: Int) {
    val color = blockColor(step)
    val selected = step === selectedStep || extraSelected.contains(step)
    val active = script != null && MacroRunner.activeStep(script.id()) === step
    val control = isContainer(step)
    recordCanvasNodeBounds(bounds, viewport)
    val currentMacro = macro
    val detachedNote = step is MacroStep.Comment && currentMacro != null && owner === currentMacro.detachedBlocks()
    if (detachedNote) {
        drawCommentNote(graphics, viewport, bounds, step as MacroStep.Comment, color, selected)
        registerHit(bounds, viewport, null, step, owner, null, script, function)
        return
    }
    val headH = minOf(BLOCK_HEIGHT, bounds.h)
    val layout = cBlockLayout(step, nesting)
    val shape = if (layout == null) ScratchBlockShapes.stack(bounds.w, headH, false)
        else ScratchBlockShapes.cBlock(bounds.w, layout.bars, layout.inners, layout.cap)
    val fill = if (active) lerpColor(color, 0xFFFFFFFF.toInt(), 0.18f) else color
    val outline = if (active) 0xFFFFFFFF.toInt() else if (selected) GuiTheme.selectionOutline(color) else blockOutline(color)
    if (layout == null) frameStackBlocks++ else frameCBlocks++
    paintShape(graphics, shape, bounds.x, bounds.y, fill, outline)
    val textColor = macroAccentText(0xFFFFFFFF.toInt())
    val head = GuiRect(bounds.x, bounds.y, bounds.w, headH)
    drawInlineBlockPreview(graphics, viewport, head, step, color, textColor)
    val nodeRisk = currentMacro?.let { MacroRisk.node(step, MacroRisk.cached(it)) } ?: Risk.NONE
    if (nodeRisk != Risk.NONE && bounds.w >= 70) {
        RiskBadge.draw(graphics, bounds.x + bounds.w - RiskBadge.WIDTH - (if (control) 22 else 6), bounds.y + (headH - RiskBadge.HEIGHT) / 2, nodeRisk)
    }
    registerHit(head, viewport, null, step, owner, null, script, function)
    val slotW = maxOf(bounds.w, 96)
    val functionScope = function != null
    addDropSlot(GuiRect(bounds.x, bounds.y, slotW, maxOf(1, headH / 2)), owner, index,
        functionScope, script, function, nesting)
    if (layout == null) addDropSlot(GuiRect(bounds.x, bounds.y + headH / 2, slotW, maxOf(1, headH - headH / 2)),
        owner, index + 1, functionScope, script, function, nesting)
    if (control) {
        val toggleX = bounds.x + bounds.w - 18
        graphics.centeredText(font, if (layout != null) "\u25BE" else "\u25B8", toggleX + 9, bounds.y + 10, textColor)
        registerHit(GuiRect(toggleX, bounds.y, 18, headH), viewport, { ClickGuiState.toggleMacroNode(step); dirty() },
            null, null, null, null, null)
    }
    if (layout == null) return

    val armX = bounds.x + ScratchBlockShapes.ARM_WIDTH
    var y = bounds.y
    for (k in layout.branches.indices) {
        val barTop = y
        val barH = layout.bars[k]
        y += barH
        val label = layout.labels[k]
        if (label != null) {
            val labelY = if (k == 0) barTop + BLOCK_HEIGHT + (C_MID_BAR - 8) / 2 else barTop + (barH - 8) / 2
            graphics.text(font, trim(label, bounds.w - 14), bounds.x + 9, labelY, textColor)
        }
        val children = layout.branches[k]
        val innerH = layout.inners[k]
        val gap = GuiRect(armX, y, maxOf(60, bounds.w - ScratchBlockShapes.ARM_WIDTH), innerH)
        val branchArea = if (k == 0) gap else GuiRect(bounds.x, barTop, bounds.w, barH + innerH)
        val branchContext = DropSlot(gap, children, children.size, functionScope, script, function, nesting + 1)
        val branchName = (label ?: if (step is MacroStep.IfElse) "then" else "do").lowercase(Locale.ROOT)
        registerHit(branchArea, viewport, {
            selectedStep = null
            selectedOwner = children
            selectDropContext(branchContext)
            inspectorScroll = 0
            logEditorDiagnostic("EVENT action=select_branch,label=$branchName,blocks=${children.size},expanded=true")
        }, null, null, null, script, function)
        if (k > 0) {
            val previous = layout.branches[k - 1]
            addDropSlot(GuiRect(bounds.x, barTop, slotW, maxOf(1, barH / 2)), previous, previous.size,
                functionScope, script, function, nesting + 1)
        }
        addDropSlot(GuiRect(bounds.x, barTop + barH / 2, slotW, maxOf(1, barH - barH / 2)), children, 0,
            functionScope, script, function, nesting + 1)
        if (selectedStep == null && selectedOwner === children) outlineRect(graphics, gap, withOpacity(0xFFFFFFFF.toInt(), 0.70f))
        if (children.isEmpty()) {
            graphics.text(font, trim("drop blocks here", gap.w - 10), gap.x + 6, gap.y + (innerH - 8) / 2 + 1, TEXT_MUTED)
            addDropSlot(gap, children, 0, functionScope, script, function, nesting + 1)
        } else {
            val after = drawStepList(graphics, viewport, children, armX, y, gap.w, 1, script, function, nesting + 1)
            addDropSlot(GuiRect(armX, maxOf(y, after - 3), slotW, 6), children, children.size,
                functionScope, script, function, nesting + 1)
        }
        y += innerH
    }
    val bottomH = layout.bars[layout.bars.size - 1]
    registerHit(GuiRect(bounds.x, y, bounds.w, bottomH), viewport, null, step, owner, null, script, function)
    val last = layout.branches[layout.branches.size - 1]
    addDropSlot(GuiRect(bounds.x, y, slotW, maxOf(1, bottomH / 2)), last, last.size,
        functionScope, script, function, nesting + 1)
    addDropSlot(GuiRect(bounds.x, y + bottomH / 2, slotW, maxOf(1, bottomH - bottomH / 2)), owner, index + 1,
        functionScope, script, function, nesting)
    if (layout.loop) graphics.text(font, "\u21BB", bounds.x + bounds.w - 14, y + (bottomH - 8) / 2 + 1, textColor)
}

internal fun ScratchMacroEditorScreen.paintShape(graphics: GuiGraphicsExtractor, shape: ScratchBlockShapes.Shape, x: Int, y: Int, fill: Int, outline: Int) =
    ScratchBlockRenderState.draw(graphics, shape, x, y, fill, outline)

internal fun ScratchMacroEditorScreen.outlineRect(graphics: GuiGraphicsExtractor, r: GuiRect, color: Int) {
    graphics.fill(r.x, r.y, r.x + r.w, r.y + 1, color)
    graphics.fill(r.x, r.y + r.h - 1, r.x + r.w, r.y + r.h, color)
    graphics.fill(r.x, r.y + 1, r.x + 1, r.y + r.h - 1, color)
    graphics.fill(r.x + r.w - 1, r.y + 1, r.x + r.w, r.y + r.h - 1, color)
}

internal fun ScratchMacroEditorScreen.blockOutline(color: Int): Int = lerpColor(color, 0xFF000000.toInt(), 0.28f)

internal fun ScratchMacroEditorScreen.drawCommentNote(graphics: GuiGraphicsExtractor, viewport: GuiRect, bounds: GuiRect,
    comment: MacroStep.Comment, color: Int, selected: Boolean) {
    val outline = if (selected) GuiTheme.selectionOutline(color) else withOpacity(color, 0.78f)
    val surface = withOpacity(color, 0.12f)
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, 7,
        surface, surface, outline, if (selected) 2 else 1)
    graphics.fill(bounds.x + 1, bounds.y + 1, bounds.x + bounds.w - 1, bounds.y + 19, withOpacity(color, 0.68f))
    graphics.text(font, "COMMENT", bounds.x + 7, bounds.y + 6, 0xFFFFFFFF.toInt())
    val textY = bounds.y + 27
    val lineHeight = font.lineHeight + 2
    val maxLines = maxOf(1, (bounds.h - 32) / lineHeight)
    var lines = wrapComment(comment.text(), maxOf(32, bounds.w - 14))
    if (lines.isEmpty()) lines = listOf("Add text in Inspect")
    for (i in 0 until minOf(maxLines, lines.size)) {
        graphics.text(font, lines[i], bounds.x + 7, textY + i * lineHeight, TEXT_PRIMARY)
    }
    if (lines.size > maxLines) {
        val moreY = bounds.y + bounds.h - lineHeight - 5
        graphics.text(font, "…", bounds.x + bounds.w - 13, moreY, TEXT_MUTED)
    }
}

/** Cached per (text, width): every detached comment was re-wrapped with a regex each frame (S15-12). */
internal fun ScratchMacroEditorScreen.wrapComment(text: String?, maxWidth: Int): List<String> {
    if (wrappedComments.size >= 128) wrappedComments.clear()
    return wrappedComments.getOrPut(safe(text) to maxWidth) { wrapCommentUncached(text, maxWidth) }
}

internal fun ScratchMacroEditorScreen.wrapCommentUncached(text: String?, maxWidth: Int): List<String> {
    val cleaned = JavaStringSemantics.strip(safe(text).replace('\n', ' ').replace('\r', ' '))
    if (cleaned.isEmpty()) return emptyList()
    val result = ArrayList<String>()
    val line = StringBuilder()
    for (wordValue in cleaned.split(WHITESPACE_RUN)) {
        var word = wordValue
        val candidate = if (line.isEmpty()) word else "$line $word"
        if (line.isNotEmpty() && font.width(candidate) > maxWidth) {
            result.add(line.toString())
            line.setLength(0)
        }
        if (font.width(word) > maxWidth) word = trim(word, maxWidth)
        if (line.isNotEmpty()) line.append(' ')
        line.append(word)
    }
    if (line.isNotEmpty()) result.add(line.toString())
    return result
}

internal fun ScratchMacroEditorScreen.drawRawJsonPreview(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, rawJson: String?) {
    sectionTitle(graphics, viewport, y, "Saved raw data")
    val raw = rawJson ?: "{}"
    val visibleLength = minOf(raw.length, 8_192)
    val maxWidth = maxOf(32, viewport.w - 8)
    for (line in rawJsonLines(raw, visibleLength, maxWidth)) drawRawJsonLine(graphics, viewport, y, line, maxWidth)
    if (visibleLength < raw.length) lineText(graphics, viewport, y, "Preview", "Truncated; saved data remains intact")
}

/** Wrapped once per (text, width): the preview walked up to 8,192 chars with a measure each, every frame (S15-12). */
internal fun ScratchMacroEditorScreen.rawJsonLines(raw: String, visibleLength: Int, maxWidth: Int): List<String> {
    if (rawLinesSource == raw && rawLinesWidth == maxWidth) return rawLines
    val lines = ArrayList<String>()
    val line = StringBuilder()
    var offset = 0
    while (offset < visibleLength) {
        val codePoint = raw.codePointAt(offset)
        val text = String(Character.toChars(codePoint))
        if (codePoint == '\n'.code) {
            lines.add(line.toString())
            line.setLength(0)
        } else {
            if (line.isNotEmpty() && font.width(line.toString() + text) > maxWidth) {
                lines.add(line.toString())
                line.setLength(0)
            }
            line.append(text)
        }
        offset += Character.charCount(codePoint)
    }
    if (line.isNotEmpty() || raw.isEmpty()) lines.add(line.toString())
    rawLinesSource = raw; rawLinesWidth = maxWidth; rawLines = lines
    return lines
}

internal fun ScratchMacroEditorScreen.drawRawJsonLine(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, text: String, maxWidth: Int) {
    graphics.text(font, trim(text, maxWidth), viewport.x + 4, y[0] + 2, TEXT_MUTED)
    y[0] += 12
}

/** Bars, gaps and child lists of an expanded control block; null for plain or collapsed blocks. */
internal fun ScratchMacroEditorScreen.cBlockLayout(step: MacroStep, nesting: Int): CBlockLayout? {
    if (!isContainer(step) || !ClickGuiState.macroNodeExpanded(step)) return null
    val branches = ArrayList<MutableList<MacroStep>>()
    val labels = ArrayList<String?>()
    when (step) {
        is MacroStep.IfElse -> {
            branches.add(step.thenSteps()); labels.add(null)
            if (step.elseEnabled()) { branches.add(step.elseSteps()); labels.add("else") }
        }
        is MacroStep.Repeat -> { branches.add(step.steps()); labels.add(null) }
        is MacroStep.RepeatUntil -> { branches.add(step.steps()); labels.add(null) }
        is MacroStep.Switch -> {
            for (branch in step.cases()) { branches.add(branch.steps()); labels.add("case ${branch.value()}") }
            branches.add(step.defaultSteps()); labels.add("otherwise")
        }
        is MacroStep.RandomSplit -> for ((index, branch) in step.branches().withIndex()) {
            branches.add(branch.steps())
            labels.add(when (step.mode()) {
                MacroStep.RandomSplit.Mode.SHUFFLE_ALL -> "part ${index + 1}"
                MacroStep.RandomSplit.Mode.PARALLEL -> "lane ${index + 1}"
                MacroStep.RandomSplit.Mode.TRY_ON_ERROR -> if (index == 0) "try" else if (index == 1) "on error" else "ignored"
                MacroStep.RandomSplit.Mode.PICK_ONE -> "branch ${index + 1}  ·  ${randomBranchWeightLabel(branch)}"
            })
        }
        else -> return null
    }
    val bars = IntArray(branches.size + 1) { C_MID_BAR }
    // A switch shows its first case label in a second row of the top bar.
    bars[0] = if (labels[0] == null) BLOCK_HEIGHT else BLOCK_HEIGHT + C_MID_BAR
    bars[branches.size] = C_BOTTOM_BAR
    val inners = IntArray(branches.size) { maxOf(C_INNER_MIN, measureList(branches[it], nesting + 1)) }
    return CBlockLayout(bars, inners, branches, labels, step is MacroStep.Repeat && step.mode() == MacroStep.Repeat.Mode.FOREVER,
        step is MacroStep.Repeat || step is MacroStep.RepeatUntil)
}

internal fun ScratchMacroEditorScreen.measureStep(step: MacroStep?, nesting: Int): Int {
    if (step == null || nesting > MAX_TREE_DEPTH) return BLOCK_HEIGHT
    val cached = measuredStepHeights[step]
    if (cached != null) return cached
    val height = cBlockLayout(step, nesting)?.height ?: BLOCK_HEIGHT
    measuredStepHeights[step] = height
    return height
}

internal fun ScratchMacroEditorScreen.measureList(list: List<MacroStep>?, nesting: Int): Int {
    if (list == null || list.isEmpty()) return 20
    return listLayout(list, nesting).totalHeight
}

internal fun ScratchMacroEditorScreen.listLayout(list: List<MacroStep>, nesting: Int): ListLayout {
    val cached = measuredListLayouts[list]
    if (cached != null) return cached
    val starts = IntArray(list.size)
    val heights = IntArray(list.size)
    var total = 0L
    for (index in list.indices) {
        if (list === dropGapOwner && index == dropGapIndex) total += BLOCK_HEIGHT.toLong()
        starts[index] = minOf(Int.MAX_VALUE / 4L, total).toInt()
        heights[index] = measureStep(list[index], nesting)
        total = minOf(Int.MAX_VALUE / 4L, total + heights[index])
    }
    if (list === dropGapOwner && dropGapIndex >= list.size) total += BLOCK_HEIGHT.toLong()
    val layout = ListLayout(starts, heights, total.toInt())
    measuredListLayouts[list] = layout
    return layout
}

internal fun ScratchMacroEditorScreen.paintSocket(graphics: GuiGraphicsExtractor, socket: GuiRect, color: Int, label: String) {
    roundedRectBordered(graphics, socket.x, socket.y, socket.w, socket.h, RADIUS_SMALL,
        withOpacity(color, 0.10f), withOpacity(color, 0.10f), withOpacity(color, 0.62f))
    graphics.text(font, trim(label, socket.w - 12), socket.x + 7, socket.y + maxOf(3, (socket.h - 8) / 2), TEXT_MUTED)
}

internal fun ScratchMacroEditorScreen.addDropSlot(bounds: GuiRect, owner: MutableList<MacroStep>?, index: Int, functionScope: Boolean,
    script: MacroScript?, function: MacroFunction?, depth: Int) {
    if (replayingCanvasTargets || owner == null) return
    // Stored blocks are placed by editorX/editorY; a drop into that list would land with no position.
    if (owner === macro?.detachedBlocks()) return
    val screenBounds = if (canvasTransformActive) canvasToScreen(bounds) else bounds
    val clip = if (canvasTransformActive) canvasTransformClip else lastLayout?.let { canvasViewport(it) }
    val clipped = if (clip == null) screenBounds else screenBounds.intersection(clip) ?: return
    dropSlots.add(DropSlot(clipped, owner, index, functionScope, script, function, depth))
}

internal fun ScratchMacroEditorScreen.renderGrid(graphics: GuiGraphicsExtractor, viewport: GuiRect) {
    graphics.fill(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h,
        withOpacity(TEXT_PRIMARY, 0.025f))
    val panX = macro?.canvasPanX() ?: 0f
    val panY = macro?.canvasPanY() ?: 0f
    val startX = viewport.x + Math.floorMod(Math.round(16 + panX), GRID_STEP)
    val startY = viewport.y + Math.floorMod(Math.round(14 + panY), GRID_STEP)
    val dot = withOpacity(TEXT_MUTED, 0.25f)
    var x = startX
    while (x < viewport.x + viewport.w) {
        var y = startY
        while (y < viewport.y + viewport.h) {
            graphics.fill(x, y, x + 2, y + 2, dot)
            y += GRID_STEP
        }
        x += GRID_STEP
    }
}

internal fun ScratchMacroEditorScreen.renderZoomControls(graphics: GuiGraphicsExtractor, viewport: GuiRect, mouseX: Int, mouseY: Int) {
    val currentMacro = macro ?: return
    val y = viewport.y + viewport.h - 25
    val zoomOut = GuiRect(viewport.x + 8, y, 25, 20)
    val zoomLabel = GuiRect(zoomOut.x + 28, y, 55, 20)
    val zoomIn = GuiRect(zoomLabel.x + 58, y, 25, 20)
    val reset = GuiRect(zoomIn.x + 29, y, 49, 20)
    button(graphics, "−", zoomOut, mouseX, mouseY, viewport,
        { setZoomAround(0.9f, viewport.x + viewport.w / 2.0, viewport.y + viewport.h / 2.0) }, false, 0)
    roundedRect(graphics, zoomLabel.x, zoomLabel.y, zoomLabel.w, zoomLabel.h, RADIUS_SMALL, MODULE_PANEL_TOP)
    graphics.centeredText(font, "${Math.round(currentMacro.canvasZoom())}%", zoomLabel.x + zoomLabel.w / 2,
        zoomLabel.y + 6, TEXT_SECONDARY)
    button(graphics, "+", zoomIn, mouseX, mouseY, viewport,
        { setZoomAround(1.1f, viewport.x + viewport.w / 2.0, viewport.y + viewport.h / 2.0) }, false, 0)
    button(graphics, "Reset", reset, mouseX, mouseY, viewport,
        { currentMacro.setCanvasView(0f, 0f, 100f); dirty() }, false, 0)
}
