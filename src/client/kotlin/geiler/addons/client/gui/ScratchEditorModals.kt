package geiler.addons.client.gui

import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER_ENABLED
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_TOP
import geiler.addons.client.gui.GuiTheme.PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.PANEL_HIGHLIGHT
import geiler.addons.client.gui.GuiTheme.PANEL_TOP
import geiler.addons.client.gui.GuiTheme.RADIUS
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.TEXT_ERROR
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_WARN
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.gui.ScratchMacroEditorScreen.Category
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.BLOCK_HEIGHT
import geiler.addons.client.gui.ScratchMacroEditorScreen.DragKind
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldBinding
import geiler.addons.client.gui.ScratchMacroEditorScreen.Layout
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.macro.MacroVariableStore
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.utility.JavaStringSemantics
import java.util.function.Consumer
import java.util.function.Supplier
import net.minecraft.client.gui.GuiGraphicsExtractor

internal fun ScratchMacroEditorScreen.renderFooter(graphics: GuiGraphicsExtractor, layout: Layout) {
    val historyHint = (if (documentHistory.canUndo()) "Ctrl+Z undo" else "") +
        (if (documentHistory.canRedo()) (if (documentHistory.canUndo()) "  ·  " else "") + "Ctrl+Y redo" else "")
    val hint = if (noticeUntil > System.currentTimeMillis()) notice else
        (if (historyHint.isEmpty()) "" else "$historyHint  ·  ") +
            "Drag empty canvas to pan  ·  Scroll to zoom  ·  Drag blocks to snap  ·  Esc to close"
    graphics.text(font, trim(hint, layout.panel.w - 20), layout.panel.x + 11,
        layout.panel.y + layout.panel.h - 16, if (noticeUntil > System.currentTimeMillis()) TEXT_WARN else TEXT_MUTED)
}

/** Highlights the exact insertion socket that will receive a dragged block. */
internal fun ScratchMacroEditorScreen.setDropGap(owner: List<MacroStep>?, index: Int) {
    if (owner === dropGapOwner && index == dropGapIndex) return
    dropGapOwner = owner
    dropGapIndex = index
    measuredStepHeights.clear()
    measuredListLayouts.clear()
    measuredStepWidths.clear()
    measuredOwnWidths.clear()
    measuredListWidths.clear()
    // A gap shifts blocks by BLOCK_HEIGHT; replaying pre-gap drop slots or placements would misplace them.
    canvasTargetCacheValid = false
    visibleScriptsRevision = -1
}

internal fun ScratchMacroEditorScreen.renderDropPreview(graphics: GuiGraphicsExtractor, viewport: GuiRect, mouseX: Int, mouseY: Int) {
    val currentDrag = drag
    if (currentDrag == null || !currentDrag.moved || (currentDrag.kind != DragKind.PALETTE && currentDrag.kind != DragKind.STEP)) {
        setDropGap(null, -1)
        return
    }
    val target = findDropSlot(mouseX, mouseY)
    // Empty lists already show a socket; only non-empty lists need a reserved gap.
    setDropGap(target?.owner?.takeIf { it.isNotEmpty() }, target?.index ?: -1)
    if (target == null) return
    val color = if (currentDrag.kind == DragKind.PALETTE) categoryColor(currentDrag.palette!!.category)
        else blockColor(currentDrag.step!!)
    val label = if (currentDrag.kind == DragKind.PALETTE) currentDrag.palette!!.label else blockLabel(currentDrag.step!!)
    val nodeWidth = if (currentDrag.kind == DragKind.STEP) ownStepWidth(currentDrag.step!!)
        else maxOf(96, font.width(label) + 18)
    val zoom = canvasTransformScale
    val scaledH = Math.round(BLOCK_HEIGHT * zoom)
    val x = target.bounds.x
    val y = target.bounds.y + maxOf(0, (target.bounds.h - scaledH) / 2)
    if (GuiRect(x, y, maxOf(1, Math.round(nodeWidth * zoom)), maxOf(1, scaledH)).intersection(viewport) == null) return
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(x.toFloat(), y.toFloat())
    pose.scale(zoom, zoom)
    val node = GuiRect(0, 0, nodeWidth, BLOCK_HEIGHT)
    paintShape(graphics, ScratchBlockShapes.stack(nodeWidth, BLOCK_HEIGHT, false), 0, 0,
        withOpacity(color, 0.55f), withOpacity(0xFFFFFFFF.toInt(), 0.80f))
    val textColor = macroAccentText(0xFFFFFFFF.toInt())
    if (currentDrag.kind == DragKind.STEP) {
        drawInlineBlockPreview(graphics, node, node, currentDrag.step!!, color, textColor)
    } else {
        graphics.text(font, label, 9, 10, textColor)
    }
    pose.popMatrix()
    graphics.disableScissor()
}

internal fun ScratchMacroEditorScreen.renderDragPreview(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
    val currentDrag = drag
    if (currentDrag == null || !currentDrag.moved || currentDrag.kind == DragKind.PAN) {
        dragGhostInitialized = false
        return
    }
    val label = when (currentDrag.kind) {
        DragKind.PALETTE -> currentDrag.palette!!.label
        DragKind.STEP -> blockLabel(currentDrag.step!!)
        else -> triggerName(currentDrag.script!!.trigger())
    }
    val w = minOf(230, maxOf(92, font.width(label) + 20))
    val targetX = mouseX + 12f
    val targetY = mouseY + 12f
    if (!dragGhostInitialized) {
        dragGhostX = targetX
        dragGhostY = targetY
        dragGhostInitialized = true
    } else {
        dragGhostX += (targetX - dragGhostX) * 0.58f
        dragGhostY += (targetY - dragGhostY) * 0.58f
    }
    val x = clamp(kotlin.math.round(dragGhostX).toInt(), 3, maxOf(3, width - w - 3))
    val y = clamp(kotlin.math.round(dragGhostY).toInt(), 3, maxOf(3, height - 24))
    val color = when (currentDrag.kind) {
        DragKind.PALETTE -> categoryColor(currentDrag.palette!!.category)
        DragKind.STEP -> blockColor(currentDrag.step!!)
        else -> categoryColor(Category.ACTIONS)
    }
    paintShape(graphics, ScratchBlockShapes.stack(w, 21, false), x, y, withOpacity(color, 0.94f), TEXT_PRIMARY)
    // Keep ghost text readable on pale category fills and the bright event color.
    graphics.text(font, trim(label, w - 12), x + 7, y + 7, macroAccentText(0xFFFAFCFF.toInt()))
}

internal fun ScratchMacroEditorScreen.renderPicker(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
    val currentPicker = picker ?: return
    graphics.fill(0, 0, width, height, withOpacity(0xFF000000.toInt(), 0.52f))
    val options = currentPicker.visibleOptions()
    val maxHeight = maxOf(90, height - 24)
    val headerHeight = if (currentPicker.searchable) 88 else 64
    val maxRows = maxOf(1, minOf(8, (maxHeight - headerHeight) / 24))
    currentPicker.visibleRows = minOf(maxOf(1, options.size), maxRows)
    currentPicker.maxScroll = maxOf(0, options.size - currentPicker.visibleRows)
    currentPicker.scroll = clamp(currentPicker.scroll, 0, currentPicker.maxScroll)
    currentPicker.selected = if (options.isEmpty()) 0 else clamp(currentPicker.selected, 0, options.size - 1)
    if (currentPicker.selected < currentPicker.scroll) currentPicker.scroll = currentPicker.selected
    if (currentPicker.selected >= currentPicker.scroll + currentPicker.visibleRows) {
        currentPicker.scroll = currentPicker.selected - currentPicker.visibleRows + 1
    }
    val modalW = minOf(420, maxOf(230, width - 24))
    val modalH = minOf(maxHeight, headerHeight + currentPicker.visibleRows * 24)
    val x = maxOf(8, (width - modalW) / 2)
    val y = maxOf(8, (height - modalH) / 2)
    val modal = GuiRect(x, y, minOf(modalW, width - 16), minOf(modalH, height - 16))
    roundedRectBordered(graphics, modal.x, modal.y, modal.w, modal.h, RADIUS,
        PANEL_TOP, PANEL_BOTTOM, BORDER)
    graphics.text(font, trim(currentPicker.title, modal.w - 20), modal.x + 10, modal.y + 9, TEXT_PRIMARY)
    registerHit(GuiRect(0, 0, width, height), null, Runnable { picker = null },
        null, null, null, null, null)
    // Clicks on the modal's padding hit this no-op blocker instead of the close-on-outside target.
    registerHit(modal, null, null, null, null, null, null, null)
    var rowsTop = modal.y + 31
    if (currentPicker.searchable) {
        val search = GuiRect(modal.x + 8, modal.y + 28, modal.w - 16, 20)
        roundedRectBordered(graphics, search.x, search.y, search.w, search.h, RADIUS_SMALL,
            MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, CARD_BORDER_ENABLED)
        if (JavaStringSemantics.isBlank(currentPicker.search)) {
            graphics.enableScissor(search.x + 5, search.y + 3, search.x + search.w - 5, search.y + search.h - 3)
            graphics.text(font, trim("Type to filter sound events", search.w - 12),
                search.x + 6, search.y + 6, TEXT_MUTED)
            graphics.disableScissor()
        } else {
            drawEditableFieldText(graphics, search, modal, currentPicker.search, currentPicker.searchCursor,
                currentPicker.searchSelectionAnchor, 6, 6, search.y + 6, true, TEXT_PRIMARY)
        }
        registerHit(search, null, Runnable {
            val activePicker = picker
            if (activePicker != null && activePicker.searchable) {
                activePicker.searchCursor = pickerCursorAtMouse(search, currentMouseX)
                activePicker.searchSelectionAnchor = -1
                val clicks = TextFieldInput.clickCount(currentMouseX, currentMouseY)
                if (clicks >= 2) {
                    val place = TextFieldInput.caretPlace(activePicker.search, activePicker.searchCursor, clicks)
                    activePicker.searchCursor = place.cursor
                    activePicker.searchSelectionAnchor = place.anchor
                } else {
                    pickerSearchSelecting = activePicker
                    pickerSearchSelectionBounds = search
                    pickerSearchDragAnchor = activePicker.searchCursor
                }
            }
        }, null, null, null, null, null)
        rowsTop = modal.y + 55
    }
    val rows = GuiRect(modal.x + 7, rowsTop, modal.w - 14, currentPicker.visibleRows * 24)
    graphics.enableScissor(rows.x, rows.y, rows.x + rows.w, rows.y + rows.h)
    if (options.isEmpty()) {
        graphics.text(font, "No matching sound events", rows.x + 7, rows.y + 7, TEXT_MUTED)
    } else {
        for (visible in 0 until currentPicker.visibleRows) {
            val index = currentPicker.scroll + visible
            if (index >= options.size) break
            val option = options[index]
            val row = GuiRect(rows.x, rows.y + visible * 24, rows.w, 21)
            button(graphics, option.label, row, mouseX, mouseY, rows, Runnable {
                option.action.run()
                picker = null
            }, currentPicker.selected == index, categoryColor(Category.FUNCTIONS))
        }
    }
    graphics.disableScissor()
    val hint = if (currentPicker.searchable)
        "Type to search  ·  Backspace delete  ·  ↑ / ↓  ·  Enter select  ·  Esc close"
    else "↑ / ↓ select  ·  Enter confirm  ·  Esc close  ·  Scroll for more"
    graphics.centeredText(font, trim(hint, modal.w - 20), modal.x + modal.w / 2,
        modal.y + modal.h - 17, TEXT_MUTED)
}

internal fun ScratchMacroEditorScreen.renderGlobalManager(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
    if (!globalManagerOpen || picker != null) return
    val modal = globalModalRect()
    graphics.fill(0, 0, width, height, withOpacity(0xFF000000.toInt(), 0.68f))
    roundedRectBordered(graphics, modal.x, modal.y, modal.w, modal.h, RADIUS,
        PANEL_TOP, PANEL_BOTTOM, BORDER)
    graphics.fill(modal.x + 1, modal.y + 1, modal.x + modal.w - 1, modal.y + 3, PANEL_HIGHLIGHT)
    graphics.text(font, "Global variables", modal.x + 12, modal.y + 10, TEXT_PRIMARY)
    graphics.text(font, trim("Shared across macros and function calls · values stay local to this client", modal.w - 24),
        modal.x + 12, modal.y + 25, TEXT_MUTED)
    registerHit(modal, null, null, null, null, null, null, null)
    val close = GuiRect(modal.x + modal.w - 54, modal.y + 7, 42, 20)
    button(graphics, "Done", close, mouseX, mouseY, modal,
        Runnable { commitFocusedField(); globalManagerOpen = false }, false, 0)

    val y = intArrayOf(modal.y + 43)
    val inputPane = GuiRect(modal.x + 8, y[0], modal.w - 16, 69)
    drawTextField(graphics, inputPane, y, "New variable name", "global-create-name",
        Supplier { globalNameDraft }, Consumer { value -> globalNameDraft = value })
    val controlsY = y[0] - 2
    val type = GuiRect(inputPane.x + 4, controlsY, 94, 21)
    button(graphics, "Type · ${globalNewType.name}", type, mouseX, mouseY, inputPane,
        Runnable { globalNewType = next(globalNewType) }, false, categoryColor(Category.VARIABLES))
    val create = GuiRect(inputPane.x + inputPane.w - 100, controlsY, 96, 21)
    button(graphics, "Create global", create, mouseX, mouseY, inputPane,
        Runnable { createGlobalVariable() }, false, categoryColor(Category.VARIABLES))
    y[0] = inputPane.y + inputPane.h + 7
    val store = MacrosModule.INSTANCE.globalVariables()
    val definitions = store.definitions()
    graphics.text(font, "${definitions.size} / ${MacroVariableStore.MAX_VARIABLES} variables",
        modal.x + 12, y[0], TEXT_MUTED)
    y[0] += 13
    val rows = GuiRect(modal.x + 8, y[0], modal.w - 16, maxOf(24, modal.y + modal.h - y[0] - 27))
    val rowHeight = 51
    val visibleRows = maxOf(1, rows.h / rowHeight)
    val maxScroll = maxOf(0, definitions.size - visibleRows)
    globalScroll = clamp(globalScroll, 0, maxScroll)
    graphics.enableScissor(rows.x, rows.y, rows.x + rows.w, rows.y + rows.h)
    for (visible in 0 until visibleRows) {
        val index = globalScroll + visible
        if (index >= definitions.size) break
        val definition = definitions[index]
        val row = GuiRect(rows.x, rows.y + visible * rowHeight, rows.w, rowHeight - 3)
        roundedRectBordered(graphics, row.x, row.y, row.w, row.h, RADIUS_SMALL,
            MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, BORDER)
        drawGlobalVariableRow(graphics, row, definition, mouseX, mouseY)
    }
    graphics.disableScissor()
    if (definitions.isEmpty()) graphics.centeredText(font,
        trim("Create a global variable above to share a value across macros.", rows.w - 12),
        rows.x + rows.w / 2, rows.y + 8, TEXT_MUTED)
    graphics.centeredText(font,
        trim("Unsaved live values reset on restart. Enable Save value per variable to keep it locally.", modal.w - 24),
        modal.x + modal.w / 2, modal.y + modal.h - 17, TEXT_MUTED)
}

internal fun ScratchMacroEditorScreen.drawGlobalVariableRow(graphics: GuiGraphicsExtractor, row: GuiRect,
    definition: MacroVariableStore.Definition, mouseX: Int, mouseY: Int) {
    val store = MacrosModule.INSTANCE.globalVariables()
    val x = row.x + 4
    val name = GuiRect(x, row.y + 3, row.w - 8, 18)
    drawInlineField(graphics, name, row, "global-name-${definition.id()}",
        Supplier {
            val current = store.definition(definition.id())
            if (current == null) "" else current.name() ?: ""
        }, Consumer { value -> store.rename(definition.id(), value); dirty() })
    val buttonY = row.y + 25
    val gap = 3
    val controlsW = maxOf(1, row.w - 8 - gap * 3)
    val deleteW = minOf(48, maxOf(32, controlsW / 5))
    val saveW = minOf(61, maxOf(44, controlsW / 4))
    val typeW = minOf(67, maxOf(46, controlsW / 3))
    val valueW = maxOf(40, controlsW - deleteW - saveW - typeW)
    val value = GuiRect(x, buttonY, valueW, 19)
    drawInlineField(graphics, value, row, "global-value-${definition.id()}",
        Supplier { store.value(definition.id()).toString() },
        Consumer { input -> store.setValue(definition.id(), input); dirty() })
    val typeX = value.x + value.w + gap
    val type = GuiRect(typeX, buttonY, typeW, 19)
    button(graphics, definition.type().name, type, mouseX, mouseY, row,
        Runnable { store.setType(definition.id(), next(definition.type())); dirty() }, false,
        categoryColor(Category.VARIABLES))
    val saveX = typeX + typeW + gap
    val save = GuiRect(saveX, buttonY, saveW, 19)
    button(graphics, if (definition.persistValue()) "Saved" else "Save value", save, mouseX, mouseY, row,
        Runnable { store.setPersistValue(definition.id(), !definition.persistValue()); dirty() },
        definition.persistValue(), if (definition.persistValue()) categoryColor(Category.VARIABLES) else 0)
    val deleteX = saveX + saveW + gap
    val delete = GuiRect(deleteX, buttonY, deleteW, 19)
    button(graphics, "Remove", delete, mouseX, mouseY, row,
        Runnable { store.remove(definition.id()); globalScroll = maxOf(0, globalScroll - 1); dirty() },
        false, TEXT_ERROR)
}

internal fun ScratchMacroEditorScreen.drawInlineField(graphics: GuiGraphicsExtractor, bounds: GuiRect, clip: GuiRect,
    id: String, getter: Supplier<String>, setter: Consumer<String>) {
    val focused = id == focusedField
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL,
        MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, if (focused) CARD_BORDER_ENABLED else BORDER)
    drawBoundedFieldText(graphics, bounds, clip, if (focused) fieldText else safe(getter.get()),
        4, 4, bounds.y + 5, focused, TEXT_PRIMARY)
    registerHit(bounds, clip, null, null, null, null, null, null,
        FieldBinding(id, getter, setter, 4, 4))
}

internal fun ScratchMacroEditorScreen.createGlobalVariable() {
    val store = MacrosModule.INSTANCE.globalVariables()
    var name = JavaStringSemantics.strip(globalNameDraft)
    if (name.isEmpty()) name = "Global ${store.definitions().size + 1}"
    val definition = store.create(name, globalNewType)
    if (definition == null) {
        flash("Choose a unique name and make room under the 256 variable limit.")
        return
    }
    globalNameDraft = ""
    globalScroll = Int.MAX_VALUE
    dirty()
    flash("Created ${definition.name()}")
}

internal fun ScratchMacroEditorScreen.globalModalRect(): GuiRect {
    val modalW = minOf(620, maxOf(230, width - 24))
    val modalH = minOf(maxOf(170, height - 24), 500)
    return GuiRect(maxOf(8, (width - modalW) / 2), maxOf(8, (height - modalH) / 2),
        minOf(modalW, width - 16), minOf(modalH, height - 16))
}
