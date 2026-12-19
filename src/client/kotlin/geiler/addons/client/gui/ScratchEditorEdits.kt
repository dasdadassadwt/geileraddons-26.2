package geiler.addons.client.gui

import com.google.gson.JsonParser
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.MacroScriptConfigCodec
import geiler.addons.client.config.MacroStepConfigCodec
import geiler.addons.client.config.ModConfig
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.HISTORY_LIMIT
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.MAX_TREE_DEPTH
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.canBindScript
import geiler.addons.client.gui.ScratchMacroEditorScreen.DocumentSnapshot
import geiler.addons.client.gui.ScratchMacroEditorScreen.DragKind
import geiler.addons.client.gui.ScratchMacroEditorScreen.DragState
import geiler.addons.client.gui.ScratchMacroEditorScreen.DropSlot
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldBinding
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldDraftState
import geiler.addons.client.gui.ScratchMacroEditorScreen.FunctionSnapshot
import geiler.addons.client.gui.ScratchMacroEditorScreen.GlobalVariableSnapshot
import geiler.addons.client.gui.ScratchMacroEditorScreen.Layout
import geiler.addons.client.gui.ScratchMacroEditorScreen.PaletteBlock
import geiler.addons.client.gui.ScratchMacroEditorScreen.Tab
import geiler.addons.client.macro.MacroFunction
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.macro.MacroTreeRules
import geiler.addons.client.macro.MacroValue
import geiler.addons.client.macro.MacroVariableStore
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.impl.MacrosModule
import java.util.ArrayList
import java.util.HashMap

internal fun ScratchMacroEditorScreen.setZoomAround(factor: Float, mouseX: Double, mouseY: Double) {
    val activeMacro = macro ?: return
    val layout = lastLayout ?: return
    val viewport = canvasViewport(layout)
    val oldZoom = activeMacro.canvasZoom()
    val oldFactor = canvasZoomFactor(oldZoom)
    val newZoom = (activeMacro.canvasZoom().toDouble() * factor).coerceIn(1.0, 100.0).toFloat()
    if (newZoom == oldZoom) return
    val newFactor = canvasZoomFactor(newZoom)
    val worldX = (mouseX - (viewport.x + 16 + activeMacro.canvasPanX())) / oldFactor
    val worldY = (mouseY - (viewport.y + 14 + activeMacro.canvasPanY())) / oldFactor
    val panX = (mouseX - viewport.x - 16 - worldX * newFactor).toFloat()
    val panY = (mouseY - viewport.y - 14 - worldY * newFactor).toFloat()
    activeMacro.setCanvasView(panX, panY, newZoom)
    viewChanged()
}

/** Mouse wheel changes only the canvas scale; the user's chosen pan remains fixed. */
internal fun ScratchMacroEditorScreen.canvasZoomFactor(zoomPercent: Float): Float = zoomPercent.coerceIn(1.0f, 100.0f) / 100.0f

internal fun ScratchMacroEditorScreen.canvasViewportContains(x: Int, y: Int): Boolean =
    lastLayout?.let { canvasViewport(it).contains(x, y) } ?: false

internal fun ScratchMacroEditorScreen.canvasViewport(layout: Layout): GuiRect {
    val pane = layout.canvas
    return if (pane == null) GuiRect(0, 0, 0, 0) else
        GuiRect(pane.x + 5, pane.y + 63, maxOf(1, pane.w - 10), maxOf(1, pane.h - 70))
}

internal fun ScratchMacroEditorScreen.findDropSlot(x: Int, y: Int): DropSlot? {
    for (i in dropSlots.indices.reversed()) {
        val slot = dropSlots[i]
        if (!slot.bounds.contains(x, y)) continue
        val activeDrag = drag
        if (activeDrag != null && activeDrag.kind == DragKind.STEP) {
            if ((activeDrag.function != null) != slot.functionScope) continue
            val step = activeDrag.step ?: continue
            if (isDescendantOwner(step, slot.owner)) continue
            if (slot.depth + subtreeDepth(step) > MAX_TREE_DEPTH) continue
        }
        return slot
    }
    return null
}

internal fun ScratchMacroEditorScreen.insertPalette(block: PaletteBlock?, target: DropSlot?) {
    if (block == null) return
    val owner: MutableList<MacroStep>?
    val index: Int
    if (target != null) {
        owner = target.owner
        index = target.index
    } else {
        owner = insertionList()
        index = owner?.let { insertionIndex(it) } ?: 0
    }
    if (owner == null) return
    val step = ClickGuiState.expandNewMacroNode(block.factory.get()) ?: return
    owner.add(clamp(index, 0, owner.size), step)
    selectedStep = step
    selectedOwner = owner
    if (target != null) selectDropContext(target)
    else if (tab == Tab.CODE && selectedScript == null) selectedScript = macro!!.primaryKeyScript()
    inspectorScroll = 0
    dirty()
}

internal fun ScratchMacroEditorScreen.insertPaletteDetached(block: PaletteBlock?, screenX: Int, screenY: Int) {
    val activeMacro = macro ?: return
    if (block == null) return
    val step = ClickGuiState.expandNewMacroNode(block.factory.get())
    val base = step as? MacroStep.Base ?: return
    base.setEditorPosition(canvasWorldX(screenX), canvasWorldY(screenY))
    val detached = activeMacro.detachedBlocks()
    detached.add(step)
    selectedStep = step
    selectedOwner = detached
    inspectorScroll = 0
    dirty()
}

internal fun ScratchMacroEditorScreen.moveStepToDetached(source: DragState?, screenX: Int, screenY: Int) {
    val activeMacro = macro ?: return
    if (source?.step == null || source.owner == null) return
    val base = source.step as? MacroStep.Base ?: return
    val originalIndex = source.owner.indexOf(source.step)
    if (originalIndex < 0) return
    val originalOwner = source.owner
    val detached = activeMacro.detachedBlocks()
    if (originalOwner === detached) {
        base.setEditorPosition(canvasWorldX(screenX), canvasWorldY(screenY))
    } else {
        originalOwner.removeAt(originalIndex)
        base.setEditorPosition(canvasWorldX(screenX), canvasWorldY(screenY))
        detached.add(source.step)
    }
    selectedStep = source.step
    selectedOwner = detached
    selectedScript = null
    selectedFunction = null
    dirty()
}

internal fun ScratchMacroEditorScreen.canvasWorldX(screenX: Int): Float {
    val activeMacro = macro!!
    val viewport = canvasViewport(lastLayout!!)
    return (screenX - viewport.x - 16 - activeMacro.canvasPanX()) / canvasZoomFactor(activeMacro.canvasZoom())
}

internal fun ScratchMacroEditorScreen.canvasWorldY(screenY: Int): Float {
    val activeMacro = macro!!
    val viewport = canvasViewport(lastLayout!!)
    return (screenY - viewport.y - 14 - activeMacro.canvasPanY()) / canvasZoomFactor(activeMacro.canvasZoom())
}

internal fun ScratchMacroEditorScreen.moveStep(source: DragState?, target: DropSlot?) {
    if (source?.owner == null || source.step == null || target == null) return
    val group = source.group
    if (group != null && group.size > 1) {
        moveGroup(source.owner, group, target, source.function != null)
        return
    }
    if ((source.function != null) != target.functionScope || isDescendantOwner(source.step, target.owner) ||
        target.depth + subtreeDepth(source.step) > MAX_TREE_DEPTH) return
    val sourceIndex = source.owner.indexOf(source.step)
    if (sourceIndex < 0) return
    val destinationOwner = target.owner
    var destination = clamp(target.index, 0, destinationOwner.size)
    if (source.owner === destinationOwner && (destination == sourceIndex || destination == sourceIndex + 1)) return
    source.owner.removeAt(sourceIndex)
    if (source.owner === destinationOwner && sourceIndex < destination) destination--
    destinationOwner.add(clamp(destination, 0, destinationOwner.size), source.step)
    selectedStep = source.step
    selectedOwner = destinationOwner
    selectDropContext(target)
    dirty()
}

/** Moves several blocks of one stack together to a drop slot, keeping their order. */
private fun ScratchMacroEditorScreen.moveGroup(sourceOwner: MutableList<MacroStep>, group: List<MacroStep>, target: DropSlot,
    fromFunction: Boolean) {
    if (fromFunction != target.functionScope) return
    for (step in group) {
        if (isDescendantOwner(step, target.owner) || target.depth + subtreeDepth(step) > MAX_TREE_DEPTH) {
            flash("That does not fit there (nesting too deep or into itself)")
            return
        }
    }
    val indices = group.map { member -> sourceOwner.indexOfFirst { it === member } }
    if (indices.any { it < 0 }) return
    var destination = clamp(target.index, 0, target.owner.size)
    if (sourceOwner === target.owner) destination -= indices.count { it < destination }
    sourceOwner.removeIf { existing -> group.any { it === existing } }
    target.owner.addAll(clamp(destination, 0, target.owner.size), group)
    selectedStep = group.first()
    selectedOwner = target.owner
    extraSelected.clear()
    extraSelected.addAll(group.drop(1))
    selectDropContext(target)
    flash("Moved ${group.size} blocks")
    dirty()
}

/** The selected blocks in stack order (just the one block when nothing else is selected with it). */
internal fun ScratchMacroEditorScreen.selectionGroup(): List<MacroStep> {
    val primary = selectedStep ?: return emptyList()
    val owner = selectedOwner
    if (owner == null || extraSelected.isEmpty()) return listOf(primary)
    return owner.filter { it === primary || extraSelected.contains(it) }
}

internal fun ScratchMacroEditorScreen.toggleExtraSelection(step: MacroStep) {
    if (!extraSelected.remove(step)) extraSelected.add(step)
}

/** Shift+click: selects every block between the selected one and [step] in the same stack. */
internal fun ScratchMacroEditorScreen.selectRange(owner: List<MacroStep>, step: MacroStep) {
    val from = owner.indexOfFirst { it === selectedStep }
    val to = owner.indexOfFirst { it === step }
    if (from < 0 || to < 0) return
    extraSelected.clear()
    for (index in minOf(from, to)..maxOf(from, to)) if (owner[index] !== selectedStep) extraSelected.add(owner[index])
}

internal fun ScratchMacroEditorScreen.selectDropContext(target: DropSlot) {
    if (target.functionScope) {
        tab = Tab.FUNCTIONS
        if (target.function != null) selectedFunction = target.function
    } else {
        tab = Tab.CODE
        if (target.script != null) selectedScript = target.script
    }
}

internal fun ScratchMacroEditorScreen.isDescendantOwner(step: MacroStep, owner: List<MacroStep>): Boolean =
    MacroTreeRules.containsDescendantList(step, owner)

internal fun ScratchMacroEditorScreen.subtreeDepth(step: MacroStep): Int = MacroTreeRules.subtreeDepth(step)

internal fun ScratchMacroEditorScreen.removeSelectedStep() {
    val step = selectedStep ?: return
    val owner = selectedOwner ?: return
    val index = owner.indexOf(step)
    if (index < 0) return
    val group = selectionGroup()
    owner.removeIf { existing -> group.any { it === existing } }
    extraSelected.clear()
    selectedStep = null
    selectedOwner = null
    inspectorScroll = 0
    flash("Block deleted · Ctrl+Z restores it")
    dirty()
}

/** Dropping a block back on the palette throws it away, like Scratch. Ctrl+Z restores it. */
internal fun ScratchMacroEditorScreen.deleteDraggedStep(source: DragState) {
    val owner = source.owner ?: return
    val index = owner.indexOf(source.step ?: return)
    if (index < 0) return
    val group = source.group
    if (group != null && group.size > 1) owner.removeIf { existing -> group.any { it === existing } } else owner.removeAt(index)
    if (selectedStep === source.step) {
        selectedStep = null
        selectedOwner = null
        inspectorScroll = 0
    }
    flash("Block deleted · Ctrl+Z restores it")
    dirty()
}

/** One block (with everything nested in it) copied with Ctrl+C; shared by every editor window so it can move between macros. */
internal object MacroBlockClipboard {
    @JvmField var json: String? = null
}

internal fun ScratchMacroEditorScreen.copySelectedStep() {
    val step = selectedStep ?: run { flash("Select a block first"); return }
    val group = selectionGroup()
    MacroBlockClipboard.json = MacroStepConfigCodec.encode(group).toString()
    flash(if (group.size > 1) "${group.size} blocks copied · Ctrl+V pastes them below the selected block" else "Block copied · Ctrl+V pastes it below the selected block")
}

/** Ctrl+D: copies the selected block and inserts the copy right below it. */
internal fun ScratchMacroEditorScreen.duplicateSelectedStep() {
    if (selectedStep == null) { flash("Select a block first"); return }
    pasteStep(MacroStepConfigCodec.encode(selectionGroup()).toString())
}

internal fun ScratchMacroEditorScreen.pasteStep(source: String? = MacroBlockClipboard.json) {
    if (source == null) { flash("Nothing copied yet · select a block and press Ctrl+C"); return }
    val steps = try {
        MacroStepConfigCodec.decode(JsonParser.parseString(source).asJsonArray)
    } catch (_: RuntimeException) { emptyList() }
    if (steps.isEmpty()) { flash("The copied block could not be read"); return }
    val owner = insertionList() ?: return
    // Without a known slot depth only a flat block is safe to paste: a too-deep tree would not save.
    val slot = dropSlots.firstOrNull { it.owner === owner }
    val ownerDepth = slot?.depth ?: (MAX_TREE_DEPTH - 1)
    if (steps.any { ownerDepth + subtreeDepth(it) > MAX_TREE_DEPTH }) { flash("Too deeply nested to paste here"); return }
    val detached = macro?.detachedBlocks()
    if (owner === detached) for (step in steps) (step as? MacroStep.Base)?.let { it.setEditorPosition(it.editorX() + 28f, it.editorY() + 28f) }
    owner.addAll(clamp(insertionIndex(owner), 0, owner.size), steps)
    extraSelected.clear()
    selectedStep = steps.first()
    extraSelected.addAll(steps.drop(1))
    selectedOwner = owner
    inspectorScroll = 0
    dirty()
}

/** Two clicks: the first arms it, the second puts every block back the way it was when the editor opened. */
internal fun ScratchMacroEditorScreen.discardChanges() {
    commitFocusedField()
    val now = System.nanoTime()
    if (now >= discardArmedUntilNanos) {
        discardArmedUntilNanos = now + 4_000_000_000L
        flash("Click Discard changes again to put the blocks back as they were when you opened the editor")
        return
    }
    discardArmedUntilNanos = 0L
    restoreDocumentSnapshot(openingSnapshot)
    dirty()
    flash("Changes discarded · Ctrl+Z brings them back")
}

/** Saves the open macro as a new, switched-off copy and leaves this one untouched. */
internal fun ScratchMacroEditorScreen.saveAsCopy() {
    val source = macro ?: return
    commitFocusedField()
    val copy = MacrosModule.INSTANCE.duplicateMacro(source)
    flash("Saved a copy: '${copy.name()}' (switched off, no hotkey) · find it in the macro list")
}

internal fun ScratchMacroEditorScreen.undoLastEdit() {
    val previous = documentHistory.undo() ?: return
    restoreDocumentSnapshot(previous)
    flash("Undid the previous edit")
}

internal fun ScratchMacroEditorScreen.redoLastEdit() {
    val next = documentHistory.redo() ?: return
    restoreDocumentSnapshot(next)
    flash("Redid the edit")
}

internal fun ScratchMacroEditorScreen.insertionList(): MutableList<MacroStep>? {
    val owner = selectedOwner
    if (owner != null && (selectedStep == null || owner.contains(selectedStep))) return owner
    if (tab == Tab.FUNCTIONS) {
        ensureFunction()
        return selectedFunction?.steps()
    }
    val activeMacro = macro ?: return null
    if (selectedScript == null) selectedScript = activeMacro.primaryKeyScript()
    return selectedScript?.steps()
}

internal fun ScratchMacroEditorScreen.insertionIndex(owner: List<MacroStep>): Int {
    if (selectedStep != null && selectedOwner === owner) {
        val index = owner.indexOf(selectedStep)
        if (index >= 0) return index + 1
    }
    return owner.size
}

internal fun ScratchMacroEditorScreen.addScript(trigger: MacroScript.Trigger) {
    val activeMacro = macro ?: return
    commitFocusedField()
    val script = activeMacro.addScript(trigger)
    val n = activeMacro.scripts().size - 1
    script.setCanvasPosition((280 + (n % 3) * 300).toFloat(), ((n / 3) * 210).toFloat())
    selectScript(script)
    tab = Tab.CODE
    dirty()
}

internal fun ScratchMacroEditorScreen.removeSelectedScript() {
    val activeMacro = macro ?: return
    val script = selectedScript ?: return
    val keyScripts = activeMacro.scripts().count { it.trigger() == MacroScript.Trigger.KEY_PRESS }
    if (script.trigger() == MacroScript.Trigger.KEY_PRESS && keyScripts <= 1) {
        flash("Keep at least one key event stack in each macro.")
        return
    }
    if (ModuleKeybindManager.bindingScript() === script) ModuleKeybindManager.cancelBinding()
    activeMacro.scripts().remove(script)
    selectedScript = activeMacro.primaryKeyScript()
    clearSelection()
    dirty()
}

internal fun ScratchMacroEditorScreen.toggleScriptBinding() {
    val script = selectedScript ?: return
    if (!canBindScript(script)) return
    if (ModuleKeybindManager.bindingScript() === script) ModuleKeybindManager.cancelBinding()
    else ModuleKeybindManager.beginScriptBinding(script)
}

internal fun ScratchMacroEditorScreen.createFunction() {
    val function = MacrosModule.INSTANCE.createFunction()
    selectFunction(function)
    tab = Tab.FUNCTIONS
    dirty()
}

internal fun ScratchMacroEditorScreen.ensureFunction() {
    val function = selectedFunction
    if (function == null || MacrosModule.INSTANCE.function(function.id()) == null) selectedFunction = firstFunction()
}

internal fun ScratchMacroEditorScreen.firstFunction(): MacroFunction? {
    val functions = MacrosModule.INSTANCE.functions()
    return if (functions.isEmpty()) null else functions.first()
}

internal fun ScratchMacroEditorScreen.addFunctionParameter(function: MacroFunction?) {
    if (function == null) return
    val number = function.parameters().size + 1
    function.parameters().add(MacroFunction.Parameter("input$number", MacroValue.Type.TEXT, ""))
    dirty()
}

internal fun ScratchMacroEditorScreen.updateParameter(function: MacroFunction?, index: Int, name: String?,
    type: MacroValue.Type?, defaultValue: String?) {
    if (function == null || index < 0 || index >= function.parameters().size) return
    val old = function.parameters()[index]!!
    function.parameters()[index] = MacroFunction.Parameter(name ?: old.name(), type ?: old.type(),
        defaultValue ?: old.defaultValue())
    dirty()
}

internal fun ScratchMacroEditorScreen.removeFunctionParameter(function: MacroFunction?, index: Int) {
    if (function != null && index >= 0 && index < function.parameters().size) {
        function.parameters().removeAt(index)
        // Arguments are positional: drop the matching one at every call site so later inputs keep their values.
        for (call in MacrosModule.INSTANCE.functionCalls(function.id())) {
            if (index < call.arguments().size) call.arguments().removeAt(index)
        }
        dirty()
    }
}

internal fun ScratchMacroEditorScreen.deleteFunction(function: MacroFunction) {
    val uses = MacrosModule.INSTANCE.functionCalls(function.id()).size
    if (uses > 0) {
        flash("'${function.name()}' is still used by $uses call block${if (uses == 1) "" else "s"} · remove those first")
        return
    }
    if (!MacrosModule.INSTANCE.removeFunction(function)) return
    selectedFunction = firstFunction()
    selectedStep = null
    selectedOwner = null
    inspectorScroll = 0
    flash("Reusable block deleted · Ctrl+Z restores it")
    dirty()
}

internal fun ScratchMacroEditorScreen.selectScript(script: MacroScript?) {
    if (script == null) return
    selectedScript = script
    selectedStep = null
    selectedOwner = null
    inspectorScroll = 0
}

internal fun ScratchMacroEditorScreen.selectFunction(function: MacroFunction?) {
    if (function == null) return
    selectedFunction = function
    selectedStep = null
    selectedOwner = null
    inspectorScroll = 0
}

internal fun ScratchMacroEditorScreen.selectStep(step: MacroStep, owner: List<MacroStep>?, script: MacroScript?, function: MacroFunction?) {
    extraSelected.clear()
    selectedStep = step
    selectedOwner = owner as? MutableList<MacroStep>
    if (function != null) {
        tab = Tab.FUNCTIONS
        selectedFunction = function
    } else {
        tab = Tab.CODE
        if (script != null) selectedScript = script
    }
    inspectorScroll = 0
}

internal fun ScratchMacroEditorScreen.clearSelection() {
    extraSelected.clear()
    selectedStep = null
    selectedOwner = null
    inspectorScroll = 0
}

internal fun ScratchMacroEditorScreen.focusField(binding: FieldBinding?) {
    if (binding == null) return
    if (binding.id == focusedField) {
        // Clicking the active field must retain its draft and per-field undo history.
        focusedSetter = binding.setter
        return
    }
    focusedField = binding.id
    focusedSetter = binding.setter
    fieldText = safe(binding.getter.get())
    fieldInitialText = fieldText
    fieldCursor = fieldText.length
    fieldSelectionAnchor = -1
    fieldHistory = if (focusedField == "palette-search") null
        else BoundedUndoHistory(HISTORY_LIMIT, currentFieldDraft())
}

internal fun ScratchMacroEditorScreen.applyFocusedField() {
    (focusedField?.let { liveSetters[it] } ?: focusedSetter)?.accept(fieldText)
    if (focusedField != "palette-search") dirty()
}

internal fun ScratchMacroEditorScreen.commitFocusedField() {
    if (focusedField == null) return
    applyFocusedField()
    focusedField = null
    focusedSetter = null
    fieldCursor = 0
    fieldSelectionAnchor = -1
    fieldSelecting = null
    fieldSelectingBounds = null
    fieldSelectionDragAnchor = -1
    fieldHistory = null
}

internal fun ScratchMacroEditorScreen.cancelFocusedField() {
    if (focusedField == "palette-search") {
        paletteSearch = fieldInitialText
        paletteScroll = 0
    }
    fieldText = fieldInitialText
    focusedField = null
    focusedSetter = null
    fieldCursor = 0
    fieldSelectionAnchor = -1
    fieldSelecting = null
    fieldSelectingBounds = null
    fieldSelectionDragAnchor = -1
    fieldHistory = null
}

internal fun ScratchMacroEditorScreen.dirty() {
    // Running stacks hold the live block lists; editing one under them could skip or repeat blocks.
    val editing = macro
    if (editing != null && MacroRunner.isMacroRunning(editing)) {
        MacroRunner.cancelMacro(editing, "edited while running")
        flash("Stopped the running macro: editing a running stack could skip or repeat blocks")
    }
    recordDocumentEdit()
    workspaceRevision++
    canvasTargetCacheValid = false
    measuredStepHeights.clear()
    measuredListLayouts.clear()
    measuredStepWidths.clear()
    measuredOwnWidths.clear()
    measuredListWidths.clear()
    visibleScriptsRevision = -1
    visibleDetachedRevision = -1
    ModConfig.markDirty()
}

internal fun ScratchMacroEditorScreen.recordDocumentEdit() {
    if (!restoringHistory) documentHistory.record(captureDocumentSnapshot())
}

internal fun ScratchMacroEditorScreen.captureDocumentSnapshot(): DocumentSnapshot {
    val activeMacro = macro
    val scripts = activeMacro?.let { MacroScriptConfigCodec.encode(it.scripts()).toString() }
    val detached = activeMacro?.let { MacroStepConfigCodec.encode(it.detachedBlocks()).toString() }
    val functionSnapshots = ArrayList<FunctionSnapshot>()
    for (function in MacrosModule.INSTANCE.functions()) {
        functionSnapshots.add(FunctionSnapshot(function.id(), function.name(),
    function.parameters().toList(), MacroStepConfigCodec.encode(function.steps()).toString(),
            function.canvasX(), function.canvasY()))
    }
    val store = MacrosModule.INSTANCE.globalVariables()
    val globalSnapshots = ArrayList<GlobalVariableSnapshot>()
    for (definition in store.definitions()) {
        globalSnapshots.add(GlobalVariableSnapshot(definition, safe(store.value(definition.id()).toString())))
    }
    return DocumentSnapshot(scripts, detached, functionSnapshots.toList(), globalSnapshots.toList())
}

internal fun ScratchMacroEditorScreen.restoreDocumentSnapshot(snapshot: DocumentSnapshot) {
    restoringHistory = true
    try {
        val activeMacro = macro
        if (activeMacro != null) {
            activeMacro.scripts().clear()
            activeMacro.scripts().addAll(MacroScriptConfigCodec.decode(
                JsonParser.parseString(snapshot.scriptsJson!!).asJsonArray))
            activeMacro.primaryKeyScript()
            activeMacro.detachedBlocks().clear()
            activeMacro.detachedBlocks().addAll(MacroStepConfigCodec.decode(
                JsonParser.parseString(snapshot.detachedJson!!).asJsonArray))
        }
        val restoredFunctions = ArrayList<MacroFunction>(snapshot.functions.size)
        for (saved in snapshot.functions) {
            val function = MacroFunction(saved.id)
            function.setName(saved.name)
            function.parameters().addAll(saved.parameters)
            function.steps().addAll(MacroStepConfigCodec.decode(JsonParser.parseString(saved.stepsJson).asJsonArray))
            function.setCanvasPosition(saved.canvasX, saved.canvasY)
            restoredFunctions.add(function)
        }
        MacrosModule.INSTANCE.restoreFunctions(restoredFunctions)

        val store = MacrosModule.INSTANCE.globalVariables()
        // A variable that still exists keeps the value a running macro gave it; only a restored (deleted) one gets its old value.
        val live = HashMap<String, Any?>()
        for (definition in store.definitions()) live[definition.id()] = store.value(definition.id())
        fun valueFor(saved: GlobalVariableSnapshot): Any? =
            if (live.containsKey(saved.definition.id())) live[saved.definition.id()] else saved.liveValue
        val savedVariables = snapshot.globals.map { saved ->
            MacroVariableStore.SavedVariable(saved.definition,
                if (saved.definition.persistValue()) valueFor(saved)?.toString() else null)
        }
        store.restore(savedVariables)
        for (saved in snapshot.globals) store.setValue(saved.definition.id(), valueFor(saved))
    } finally {
        restoringHistory = false
    }

    clearSelection()
    selectedScript = macro?.primaryKeyScript()
    selectedFunction = firstFunction()
    if (tab == Tab.FUNCTIONS) ensureFunction()
    focusedField = null
    focusedSetter = null
    fieldHistory = null
    fieldCursor = 0
    fieldSelectionAnchor = -1
    fieldSelecting = null
    fieldSelectingBounds = null
    fieldSelectionDragAnchor = -1
    drag = null
    workspaceRevision++
    canvasTargetCacheValid = false
    measuredStepHeights.clear()
    measuredListLayouts.clear()
    measuredStepWidths.clear()
    measuredOwnWidths.clear()
    measuredListWidths.clear()
    visibleScriptsRevision = -1
    visibleDetachedRevision = -1
    documentHistory.resetCurrent(captureDocumentSnapshot())
    ModConfig.markDirty()
}

internal fun ScratchMacroEditorScreen.currentFieldDraft(): FieldDraftState = FieldDraftState(fieldText, fieldCursor, fieldSelectionAnchor)

internal fun ScratchMacroEditorScreen.recordFieldDraft() {
    fieldHistory?.record(currentFieldDraft())
}

internal fun ScratchMacroEditorScreen.updateFieldHistoryCursor() {
    fieldHistory?.resetCurrent(currentFieldDraft())
}

internal fun ScratchMacroEditorScreen.undoFieldDraft() {
    val previous = fieldHistory?.undo() ?: return
    restoreFieldDraft(previous)
}

internal fun ScratchMacroEditorScreen.redoFieldDraft() {
    val next = fieldHistory?.redo() ?: return
    restoreFieldDraft(next)
}

internal fun ScratchMacroEditorScreen.restoreFieldDraft(draft: FieldDraftState) {
    fieldText = draft.text
    fieldCursor = clampCursor(fieldText, draft.cursor)
    fieldSelectionAnchor = if (draft.selectionAnchor < 0) -1 else clampCursor(fieldText, draft.selectionAnchor)
    if (focusedField == "palette-search") {
        paletteSearch = fieldText
        paletteScroll = 0
    }
}

internal fun ScratchMacroEditorScreen.viewChanged() {
    workspaceRevision++
    canvasTargetCacheValid = false
    visibleScriptsRevision = -1
    ModConfig.markDirty()
}

internal fun ScratchMacroEditorScreen.flash(text: String?) {
    notice = text ?: ""
    noticeUntil = System.currentTimeMillis() + 2_400
}
