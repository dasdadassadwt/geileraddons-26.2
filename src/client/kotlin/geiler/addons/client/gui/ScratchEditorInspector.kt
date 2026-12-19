package geiler.addons.client.gui

import net.minecraft.client.Minecraft
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.GuiTheme.TEXT_ERROR
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.gui.ScratchMacroEditorScreen.Category
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.MAX_COMPOUND_TERMS
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.MAX_CONDITION_DEPTH
import geiler.addons.client.gui.ScratchMacroEditorScreen.PickerOption
import geiler.addons.client.gui.ScratchMacroEditorScreen.PickerState
import geiler.addons.client.gui.ScratchMacroEditorScreen.Tab
import geiler.addons.client.location.Island
import geiler.addons.client.macro.MacroCondition
import geiler.addons.client.macro.MacroDefinition
import geiler.addons.client.macro.MacroFunction
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.start
import geiler.addons.client.macro.startDry
import geiler.addons.client.macro.formatVariableValue
import geiler.addons.client.macro.MacroVariableScan
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.macro.MacroValue
import geiler.addons.client.macro.MacroVariableStore
import geiler.addons.client.macro.MacroWorldRegion
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.Locale
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.Supplier
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen

internal fun ScratchMacroEditorScreen.renderInspector(graphics: GuiGraphicsExtractor, pane: GuiRect, mouseX: Int, mouseY: Int) {
    drawPanel(graphics, pane, "Inspector", "Edit the selected block or event")
    val viewport = GuiRect(pane.x + 6, pane.y + 39, pane.w - 12, maxOf(18, pane.h - 46))
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    val startY = viewport.y + 6
    val y = intArrayOf(startY - inspectorScroll)
    val function = selectedFunction
    val step = selectedStep
    val owner = selectedOwner
    val script = selectedScript
    if (tab == Tab.FUNCTIONS && function != null && step == null) {
        drawFunctionProperties(graphics, viewport, y, function, mouseX, mouseY)
    } else if (step != null && owner != null && owner.contains(step)) {
        drawStepProperties(graphics, viewport, y, step, mouseX, mouseY)
    } else if (tab == Tab.CODE && script != null) {
        drawScriptProperties(graphics, viewport, y, script, mouseX, mouseY)
    } else {
        graphics.text(font, trim("Select a block, event hat, or", viewport.w - 12), viewport.x + 6, y[0] + 4, TEXT_SECONDARY)
        graphics.text(font, trim("function to edit its settings.", viewport.w - 12), viewport.x + 6, y[0] + 17, TEXT_MUTED)
    }
    graphics.disableScissor()
    val contentHeight = maxOf(0, y[0] + inspectorScroll - startY)
    inspectorMaxScroll = maxOf(0, contentHeight - maxOf(0, viewport.h - 12))
    inspectorScroll = clamp(inspectorScroll, 0, inspectorMaxScroll)
    if (inspectorMaxScroll > 0) {
        // Scrollbar: the thumb shows how much of the option list is hidden and where the view sits.
        val track = GuiRect(pane.x + pane.w - 5, viewport.y, 3, viewport.h)
        val thumbH = maxOf(12, track.h * viewport.h / (viewport.h + inspectorMaxScroll))
        val thumbY = track.y + (track.h - thumbH) * inspectorScroll / inspectorMaxScroll
        graphics.fill(track.x, track.y, track.x + track.w, track.y + track.h, withOpacity(TEXT_MUTED, 0.25f))
        graphics.fill(track.x, thumbY, track.x + track.w, thumbY + thumbH, TEXT_SECONDARY)
    }
}

internal fun ScratchMacroEditorScreen.drawScriptProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    script: MacroScript, mouseX: Int, mouseY: Int) {
    sectionTitle(graphics, viewport, y, "Event stack")
    lineText(graphics, viewport, y, "Trigger", triggerName(script.trigger()))
    val runState = MacroRunner.scriptState(script.id())
    lineText(graphics, viewport, y, "Run state", stateLabel(runState))
    if (runState == MacroRunner.RunState.PAUSED) {
        lineText(graphics, viewport, y, "Paused because", MacroRunner.pausedReason(script.id()))
        lineText(graphics, viewport, y, "Resume rule", "Remove or replace the preserved block first")
        button(graphics, "Resume after resolving block", rowRect(viewport, y[0], 23), mouseX, mouseY,
            viewport, {
                if (MacroRunner.resumePausedScript(script.id())) flash("Macro resumed after the preserved block.")
                else flash("Remove or replace the highlighted preserved block before resuming.")
            }, false, categoryColor(Category.WORLD))
        y[0] += 28
    }
    if (isActiveRunState(runState)) {
        val live = MacroRunner.liveVariables(script.id())
        if (live.isNotEmpty()) {
            sectionTitle(graphics, viewport, y, "Live variables")
            for ((name, value) in live.entries.take(12)) lineText(graphics, viewport, y, name, formatVariableValue(value))
        }
        button(graphics, "Stop Run", rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
            MacroRunner.cancelMacro(macro!!, "macro run stopped in the editor")
            flash("Macro run stopped.")
        }, false, TEXT_ERROR)
        y[0] += 28
    } else {
        button(graphics, "Run this stack now (closes the editor)", rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
            val target = macro
            if (target == null) return@button
            if (!MacrosModule.INSTANCE.isActive()) { flash("The macro system is switched off."); return@button }
            if (target.islandRestricted() && !target.allowsIsland(geiler.addons.client.location.HypixelModApi.currentIsland())) {
                flash("This macro is not allowed on the current island."); return@button
            }
            onClose()
            MacroRunner.start(target, script)
        }, false, categoryColor(Category.ACTIONS))
        y[0] += 28
        button(graphics, "Dry run (nothing is sent or clicked)", rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
            val target = macro
            if (target != null && MacrosModule.INSTANCE.isActive()) { onClose(); MacroRunner.startDry(target, script, false) }
            else flash("The macro system is switched off.")
        }, false, categoryColor(Category.DISPLAY))
        y[0] += 28
        button(graphics, "Step through (dry, block by block)", rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
            val target = macro
            if (target != null && MacrosModule.INSTANCE.isActive()) { onClose(); MacroRunner.startDry(target, script, true) }
            else flash("The macro system is switched off.")
        }, false, categoryColor(Category.DISPLAY))
        y[0] += 28
    }
    when (script.trigger()) {
        MacroScript.Trigger.KEY_PRESS -> {
            lineText(graphics, viewport, y, "Hotkey", script.keybind().displayName())
            button(graphics, if (ModuleKeybindManager.bindingScript() === script) "Listening for key…" else "Capture hotkey",
                rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, this::toggleScriptBinding,
                false, categoryColor(Category.ACTIONS))
            y[0] += 28
        }
        MacroScript.Trigger.WORLD_REGION -> drawRegionProperties(graphics, viewport, y, script.worldRegion(), script, mouseX, mouseY)
        MacroScript.Trigger.CHAT -> drawChatProperties(graphics, viewport, y, script, mouseX, mouseY)
        MacroScript.Trigger.PEST_SPAWNED, MacroScript.Trigger.PEST_COOLDOWN_READY -> {
            sectionTitle(graphics, viewport, y, "Garden event")
            val next = if (script.trigger() == MacroScript.Trigger.PEST_SPAWNED)
                "Switch to Pest Cooldown Ready" else "Switch to Pest Spawned"
            button(graphics, next, rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
                script.setTrigger(if (script.trigger() == MacroScript.Trigger.PEST_SPAWNED)
                    MacroScript.Trigger.PEST_COOLDOWN_READY else MacroScript.Trigger.PEST_SPAWNED)
                dirty()
            }, false, categoryColor(Category.ACTIONS))
            y[0] += 28
        }
        else -> Unit
    }
    button(graphics, "Remove this event stack", rowRect(viewport, y[0], 23), mouseX, mouseY,
        viewport, this::removeSelectedScript, false, TEXT_ERROR)
    y[0] += 28
}

internal fun ScratchMacroEditorScreen.drawRegionProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    region: MacroWorldRegion, script: MacroScript, mouseX: Int, mouseY: Int) {
    sectionTitle(graphics, viewport, y, "World area")
    button(graphics, if (region.placed()) "Recapture current position" else "Capture current position",
        rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, {
            if (MacroRunner.captureWorldRegion(script)) dirty() else flash("Join a world before capturing an area.")
        }, false, categoryColor(Category.WORLD))
    y[0] += 28
    if (region.placed()) {
        button(graphics, "Clear placement", rowRect(viewport, y[0], 21), mouseX, mouseY, viewport,
            { region.clearPlacement(); dirty() }, false, TEXT_ERROR)
        y[0] += 25
        lineText(graphics, viewport, y, "Center",
            String.format(Locale.ROOT, "%.1f, %.1f, %.1f", region.x(), region.y(), region.z()))
        lineText(graphics, viewport, y, "World", trim(region.worldKey(), viewport.w - 68))
    } else {
        lineText(graphics, viewport, y, "Placement", "Not set")
    }
    button(graphics, "Shape  ·  ${title(region.shape().name)}", rowRect(viewport, y[0], 22),
        mouseX, mouseY, viewport, { region.setShape(next(region.shape())); dirty() }, false, categoryColor(Category.WORLD))
    y[0] += 26
    drawDoubleField(graphics, viewport, y, "Size / radius", "region-size", region::size, region::setSize)
    if (region.shape() == MacroWorldRegion.Shape.RING) {
        drawDoubleField(graphics, viewport, y, "Inner radius", "region-inner", region::innerSize, region::setInnerSize)
    }
    drawDoubleField(graphics, viewport, y, "Vertical tolerance", "region-y", region::yTolerance, region::setYTolerance)
    drawIntField(graphics, viewport, y, "Repeat delay (ms)", "region-delay", region::repeatDelayMillis,
        region::setRepeatDelayMillis)
    drawFloatField(graphics, viewport, y, "Outline width", "region-width", region::lineWidth, region::setLineWidth)
    drawIntField(graphics, viewport, y, "Fill opacity", "region-fill", region::fillOpacity, region::setFillOpacity)
    drawColorPickerControl(graphics, viewport, y, "Region color", region.color(),
        IntConsumer { argb -> region.setColor(argb and 0x00FFFFFF) }, mouseX, mouseY, Category.WORLD)
    toggleRow(graphics, viewport, y, "Once per loaded world", region.oncePerWorld(),
        { region.setOncePerWorld(!region.oncePerWorld()); dirty() }, mouseX, mouseY)
}

/** Chat event settings keep the trigger phrase, cooldown, comparison, and replay key together. */
internal fun ScratchMacroEditorScreen.drawChatProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    script: MacroScript, mouseX: Int, mouseY: Int) {
    sectionTitle(graphics, viewport, y, "Chat message")
    drawTextField(graphics, viewport, y, "Text to look for", "chat-pattern-${script.id()}",
        script::chatPattern, script::setChatPattern)
    toggleRow(graphics, viewport, y, "Match anywhere in the line", script.chatContains(),
        { script.setChatContains(!script.chatContains()); dirty() }, mouseX, mouseY)
    drawIntField(graphics, viewport, y, "Minimum repeat delay (ms)", "chat-delay-${script.id()}",
        script::chatCooldownMillis, script::setChatCooldownMillis)
    lineText(graphics, viewport, y, "Replay hotkey", script.keybind().displayName())
    button(graphics, if (ModuleKeybindManager.bindingScript() === script)
        "Listening for key…" else "Capture replay hotkey",
        rowRect(viewport, y[0], 23), mouseX, mouseY, viewport, this::toggleScriptBinding,
        false, categoryColor(Category.ACTIONS))
    y[0] += 28
    if (JavaStringSemantics.isBlank(script.chatPattern())) lineText(graphics, viewport, y, "Status", "Needs text before it can fire")
    lineText(graphics, viewport, y, "Behaviour", "Chat triggers never run while typing")
}

internal fun ScratchMacroEditorScreen.drawFunctionProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    function: MacroFunction, mouseX: Int, mouseY: Int) {
    sectionTitle(graphics, viewport, y, "Reusable block")
    drawTextField(graphics, viewport, y, "Name", "function-name-${function.id()}",
        function::name, function::setName)
    lineText(graphics, viewport, y, "Body", "${function.steps().size} blocks")
    button(graphics, "Delete this reusable block", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
        { deleteFunction(function) }, false, TEXT_ERROR)
    y[0] += 26
    sectionTitle(graphics, viewport, y, "Inputs")
    button(graphics, "+  Add input", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
        { addFunctionParameter(function) }, false, categoryColor(Category.FUNCTIONS))
    y[0] += 26
    val count = minOf(function.parameters().size, 24)
    for (i in 0 until count) {
        val index = i
        val parameter = function.parameters()[i]!!
        graphics.text(font, trim("Input ${i + 1}", viewport.w - 8), viewport.x + 4, y[0] + 2, TEXT_MUTED)
        y[0] += 13
        val removeW = 25
        val typeW = minOf(68, maxOf(52, viewport.w / 3))
        val nameW = maxOf(48, viewport.w - typeW - removeW - 16)
        drawCompactField(graphics, viewport, y, "Name", "param-name-${function.id()}-$i",
            parameter::name, { value -> updateParameter(function, index, value, null, null) }, nameW)
        val type = GuiRect(viewport.x + 4, y[0], typeW, 19)
        button(graphics, parameter.type().name, type, mouseX, mouseY, viewport,
            { updateParameter(function, index, null, next(parameter.type()), null) }, false, categoryColor(Category.VARIABLES))
        val remove = GuiRect(type.x + type.w + 3, y[0], removeW, 19)
        button(graphics, "×", remove, mouseX, mouseY, viewport,
            { removeFunctionParameter(function, index) }, false, TEXT_ERROR)
        y[0] += 23
        drawTextField(graphics, viewport, y, "Default value", "param-default-${function.id()}-$i",
            parameter::defaultValue, { value -> updateParameter(function, index, null, null, value) })
        y[0] += 2
    }
    if (function.parameters().size > count) lineText(graphics, viewport, y, "More inputs", "Scroll to edit")
}

/** The steps and input names of the stack the selected block sits in, or null for a loose block. */
private fun ScratchMacroEditorScreen.selectedStack(): Pair<List<MacroStep>, List<String>>? {
    val function = selectedFunction
    if (tab == Tab.FUNCTIONS && function != null) return function.steps() to function.parameters().mapNotNull { it?.name() }
    val script = selectedScript
    if (tab == Tab.CODE && script != null) return script.steps() to emptyList()
    return null
}

/** Names the stack writes, shown so a typed variable name can be matched against them. */
internal fun ScratchMacroEditorScreen.knownLocalNames(): List<String> {
    val (steps, parameters) = selectedStack() ?: return emptyList()
    return MacroVariableScan.writtenLocals(steps, parameters).toList()
}

private fun ScratchMacroEditorScreen.drawVariableWarnings(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, step: MacroStep) {
    val (steps, parameters) = selectedStack() ?: return
    val unset = MacroVariableScan.unsetLocals(step, MacroVariableScan.writtenLocals(steps, parameters))
    if (unset.isNotEmpty()) {
        graphics.text(font, trim("⚠ never set in this stack: ${unset.joinToString(", ")}", viewport.w - 8), viewport.x + 4, y[0] + 4, TEXT_ERROR)
        y[0] += 17
    }
    if (step is MacroStep.UpdateVariable || step is MacroStep.ReadValue || step is MacroStep.Switch) {
        val known = knownLocalNames()
        if (known.isNotEmpty()) lineText(graphics, viewport, y, "Locals here", known.joinToString(", "))
    }
}

internal fun ScratchMacroEditorScreen.drawStepProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    step: MacroStep, mouseX: Int, mouseY: Int) {
    sectionTitle(graphics, viewport, y, "Block settings")
    lineText(graphics, viewport, y, "Block", blockLabel(step))
    drawVariableWarnings(graphics, viewport, y, step)
    val actions = rowRect(viewport, y[0], 21)
    val actionW = maxOf(1, (actions.w - 3) / 2)
    button(graphics, "Delete", GuiRect(actions.x, actions.y, actionW, actions.h),
        mouseX, mouseY, viewport, this::removeSelectedStep, false, TEXT_ERROR)
    button(graphics, "Undo", GuiRect(actions.x + actionW + 3, actions.y, actions.w - actionW - 3, actions.h),
        mouseX, mouseY, viewport, this::undoLastEdit, false,
        if (documentHistory.canUndo()) categoryColor(Category.FUNCTIONS) else 0)
    y[0] += 25
    if (step is MacroStep.Unknown) {
        sectionTitle(graphics, viewport, y, "Unavailable block")
        lineText(graphics, viewport, y, "Original type", step.originalType())
        lineText(graphics, viewport, y, "Execution", "This macro stops here")
        lineText(graphics, viewport, y, "Storage", "Raw settings are preserved")
        if (step.depthLimited()) lineText(graphics, viewport, y, "Reason", "Too deeply nested")
        drawRawJsonPreview(graphics, viewport, y, step.rawJson())
        return
    }
    drawIntField(graphics, viewport, y, "Delay before (ms)", "delay-min", step::delayMin,
        { value -> step.setDelayMin(value) })
    drawIntField(graphics, viewport, y, "Delay maximum (ms)", "delay-max", step::delayMax,
        { value -> step.setDelayMax(value) })
    toggleRow(graphics, viewport, y, "Block disabled (skipped)", step.disabled(),
        { step.setDisabled(!step.disabled()); dirty() }, mouseX, mouseY)

    when (step) {
        is MacroStep.Command -> drawTextField(graphics, viewport, y, "Command", "command", step::command, step::setCommand)
        is MacroStep.Chat -> {
            drawTextField(graphics, viewport, y, "Message or command", "chat", step::message, step::setMessage)
            lineText(graphics, viewport, y, "Commands", "Start the message with /.")
            lineText(graphics, viewport, y, "Variables", "\${name} or \${global:name}; works in title, sound, log and item names too")
        }
        is MacroStep.Comment -> drawTextField(graphics, viewport, y, "Editor note", "comment-text", step::text, step::setText)
        is MacroStep.Wait -> {
            button(graphics, "Mode  ·  ${title(step.mode().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, {
                    step.setMode(if (step.mode() == MacroStep.Wait.Mode.DURATION)
                        MacroStep.Wait.Mode.CONDITION else MacroStep.Wait.Mode.DURATION)
                    dirty()
                }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            if (step.mode() == MacroStep.Wait.Mode.DURATION) {
                drawIntField(graphics, viewport, y, "Minimum wait (ms)", "wait-min", step::minMillis,
                    { value -> step.setMinMillis(value) })
                drawIntField(graphics, viewport, y, "Maximum wait (ms)", "wait-max", step::maxMillis,
                    { value -> step.setMaxMillis(value) })
            } else {
                drawConditionButton(graphics, viewport, y, "Wait until", step.condition(), step::setCondition, mouseX, mouseY, 0)
                drawConditionProperties(graphics, viewport, y, step.condition(), step::setCondition, mouseX, mouseY, 0)
                drawIntField(graphics, viewport, y, "Give up after (ms, 0 = never)", "wait-timeout", step::timeoutMillis,
                    step::setTimeoutMillis)
                if (step.timeoutMillis() > 0) toggleRow(graphics, viewport, y, "Continue after timeout (else stop)",
                    step.continueOnTimeout(), { step.setContinueOnTimeout(!step.continueOnTimeout()); dirty() }, mouseX, mouseY)
            }
        }
        is MacroStep.Key -> {
            button(graphics, "Input  ·  ${title(step.inputMode().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { step.setInputMode(next(step.inputMode())); dirty() }, false, categoryColor(Category.INPUT))
            y[0] += 26
            when (step.inputMode()) {
                MacroStep.Key.InputMode.KEYBOARD -> {
                    lineText(graphics, viewport, y, "Key", if (JavaStringSemantics.isBlank(step.key())) "Not set" else step.key())
                    button(graphics, if (ModuleKeybindManager.bindingKeyStep() === step)
                        "Listening for key…" else "Capture key",
                        rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                            if (ModuleKeybindManager.bindingKeyStep() === step) ModuleKeybindManager.cancelBinding()
                            else ModuleKeybindManager.beginKeyStepBinding(step)
                        }, false, categoryColor(Category.INPUT))
                    y[0] += 26
                }
                MacroStep.Key.InputMode.MOUSE -> {
                    button(graphics, "Button  ·  ${title(step.mouseButton().name)}", rowRect(viewport, y[0], 22),
                        mouseX, mouseY, viewport, { step.setMouseButton(next(step.mouseButton())); dirty() },
                        false, categoryColor(Category.INPUT))
                    y[0] += 26
                }
                else -> {
                    drawIntField(graphics, viewport, y, "Hotbar slot (1–9)", "input-hotbar-slot",
                        step::hotbarSlot, step::setHotbarSlot)
                    lineText(graphics, viewport, y, "Safety", "Only outside inventories")
                }
            }
            if (step.inputMode() != MacroStep.Key.InputMode.HOTBAR) {
                toggleRow(graphics, viewport, y, "Hold instead of press", step.hold(),
                    { step.setHold(!step.hold()); dirty() }, mouseX, mouseY)
                if (step.hold()) {
                    drawIntField(graphics, viewport, y, "Minimum hold (ms)", "key-hold-min", step::holdMinMillis,
                        { value -> step.setHoldRange(minOf(value, step.holdMaxMillis()), step.holdMaxMillis()) })
                    drawIntField(graphics, viewport, y, "Maximum hold (ms)", "key-hold-max", step::holdMaxMillis,
                        { value -> step.setHoldRange(step.holdMinMillis(), maxOf(step.holdMinMillis(), value)) })
                }
            }
        }
        is MacroStep.SelectHotbarSlot -> {
            drawIntField(graphics, viewport, y, "Hotbar slot (1–9)", "hotbar-slot", step::slot, step::setSlot)
            lineText(graphics, viewport, y, "Safety", "Only outside inventories")
        }
        is MacroStep.MouseButton -> {
            button(graphics, "Button  ·  ${title(step.button().name)}", rowRect(viewport, y[0], 22),
                mouseX, mouseY, viewport, { step.setButton(next(step.button())); dirty() }, false, categoryColor(Category.INPUT))
            y[0] += 26
            toggleRow(graphics, viewport, y, "Hold instead of click", step.hold(),
                { step.setHold(!step.hold()); dirty() }, mouseX, mouseY)
            if (step.hold()) drawIntField(graphics, viewport, y, "Hold duration (ms)", "mouse-hold",
                step::holdMillis, step::setHoldMillis)
        }
        is MacroStep.BlockPlayerInput -> drawIntField(graphics, viewport, y, "Block duration (ms)",
            "input-block-duration", step::durationMillis, step::setDurationMillis)
        is MacroStep.SetView -> {
            drawFloatField(graphics, viewport, y, "Yaw (-180 to 180)", "set-view-yaw", step::yaw, step::setYaw)
            drawFloatField(graphics, viewport, y, "Pitch (-90 to 90)", "set-view-pitch", step::pitch, step::setPitch)
            drawIntField(graphics, viewport, y, "Give up after (ms)", "set-view-time", step::maxMillis, step::setMaxMillis)
            lineText(graphics, viewport, y, "Turn", "Speed follows Rotation Engine; ends once aimed or on timeout")
        }
        is MacroStep.UpdateVariable -> {
            drawVariableTarget(graphics, viewport, y, "Target", step.name(), step.targetsGlobal(), step.globalVariableId(),
                { definition ->
                    step.setGlobalVariableId(definition.id()); step.setName(definition.name())
                    step.setValue(withType(step.value(), definition.type())); dirty()
                }, { step.setGlobalVariableId(null); dirty() }, mouseX, mouseY)
            if (!step.targetsGlobal()) drawTextField(graphics, viewport, y, "Local variable name",
                "update-var-name", step::name, step::setName)
            button(graphics, "Operation  ·  ${title(step.operation().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { step.setOperation(nextEnum(step.operation())); dirty() }, false, categoryColor(Category.VARIABLES))
            y[0] += 26
            if (step.operation() == MacroStep.UpdateVariable.Operation.SET) {
                drawMacroValueEditor(graphics, viewport, y, "Value", "update-var-value", step.value(),
                    step.value().type(), step::setValue, mouseX, mouseY, !step.targetsGlobal())
            } else if (step.operation() == MacroStep.UpdateVariable.Operation.RANDOM) {
                drawDoubleField(graphics, viewport, y, "Random from", "update-var-amount", step::amount, step::setAmount)
                drawDoubleField(graphics, viewport, y, "Random to", "update-var-amount-max", step::amountMax, step::setAmountMax)
                lineText(graphics, viewport, y, "Whole numbers", "Both ends whole: a whole number, both ends included")
            } else drawDoubleField(graphics, viewport, y, "Amount", "update-var-amount", step::amount, step::setAmount)
        }
        is MacroStep.Log -> drawTextField(graphics, viewport, y, "Message (only you see it)", "log-text", step::text, step::setText)
        is MacroStep.Break -> lineText(graphics, viewport, y, "Action", "Leaves the innermost Repeat")
        is MacroStep.Continue -> lineText(graphics, viewport, y, "Action", "Jumps to the next pass of the innermost Repeat")
        is MacroStep.Return -> lineText(graphics, viewport, y, "Action", "Ends this function or called macro; at the top it ends the run")
        is MacroStep.ReadValue -> {
            drawVariableTarget(graphics, viewport, y, "Store in", step.name(), step.targetsGlobal(), step.globalVariableId(),
                { definition -> step.setGlobalVariableId(definition.id()); step.setName(definition.name()); dirty() },
                { step.setGlobalVariableId(null); dirty() }, mouseX, mouseY)
            if (!step.targetsGlobal()) drawTextField(graphics, viewport, y, "Local variable name",
                "read-var-name", step::name, step::setName)
            button(graphics, "Read  ·  ${title(step.source().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { step.setSource(nextEnum(step.source())); dirty() }, false, categoryColor(Category.VARIABLES))
            y[0] += 26
            val source = step.source()
            if (source == MacroStep.ReadValue.Source.SLOT_ITEM_NAME || source == MacroStep.ReadValue.Source.SLOT_ITEM_COUNT ||
                source == MacroStep.ReadValue.Source.SLOT_LORE_NUMBER) {
                drawIntField(graphics, viewport, y, "Slot id", "read-slot", step::slotId, step::setSlotId)
                lineText(graphics, viewport, y, "Menu", "Waits up to 5 s for the slot to exist")
            } else if (source == MacroStep.ReadValue.Source.CHAT_CAPTURE) {
                drawTextField(graphics, viewport, y, "Pattern (regex, e.g. Coins: ([\\d,]+))", "read-pattern", step::pattern, step::setPattern)
                drawIntField(graphics, viewport, y, "Group number (0 = whole match)", "read-group", step::slotId, step::setSlotId)
            } else if (source == MacroStep.ReadValue.Source.SIDEBAR_LINE || source == MacroStep.ReadValue.Source.SIDEBAR_LINE_NUMBER) {
                drawIntField(graphics, viewport, y, "Sidebar line (0 = title)", "read-line", step::slotId, step::setSlotId)
            }
            lineText(graphics, viewport, y, "Numbers", "1,234 and 1.2M style text become numbers")
        }
        is MacroStep.LookAtMob -> {
            drawTextField(graphics, viewport, y, "Mob name (whole words)", "look-mob-name", step::mobName, step::setMobName)
            drawTextField(graphics, viewport, y, "Entity type (zombie, enderman…)", "look-mob-type", step::entityType, step::setEntityType)
            drawDoubleField(graphics, viewport, y, "Search range (blocks)", "look-mob-range", step::range, step::setRange)
            drawIntField(graphics, viewport, y, "Give up after (ms)", "look-mob-time", step::maxMillis, step::setMaxMillis)
            drawTextField(graphics, viewport, y, "Store name in variable (optional)", "look-mob-store", step::storeName, step::setStoreName)
            button(graphics, "No mob found  ·  ${if (step.onMissing() == MacroStep.LookAtMob.OnMissing.SKIP) "skip" else "wait 5 s, then stop"}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
                { step.setOnMissing(nextEnum(step.onMissing())); dirty() }, false, categoryColor(Category.INPUT))
            y[0] += 26
            lineText(graphics, viewport, y, "Match", "Leave both blank for the nearest creature")
        }
        is MacroStep.Etherwarp -> {
            drawIntField(graphics, viewport, y, "Block X", "etherwarp-x", step::x, step::setX)
            drawIntField(graphics, viewport, y, "Block Y", "etherwarp-y", step::y, step::setY)
            drawIntField(graphics, viewport, y, "Block Z", "etherwarp-z", step::z, step::setZ)
            button(graphics, "Use the block under me", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                val player = net.minecraft.client.Minecraft.getInstance().player
                if (player == null) flash("Join a world first.") else {
                    step.setX(Math.floor(player.x).toInt()); step.setY(Math.floor(player.y).toInt() - 1)
                    step.setZ(Math.floor(player.z).toInt()); dirty()
                }
            }, false, categoryColor(Category.INPUT))
            y[0] += 26
            drawIntField(graphics, viewport, y, "Give up after (ms)", "etherwarp-time", step::maxMillis, step::setMaxMillis)
            lineText(graphics, viewport, y, "Needs", "An Etherwarp item in hand (Press or hold key → hotbar slot)")
            lineText(graphics, viewport, y, "Steps", "Turns, crouches, right clicks, waits for the landing")
        }
        is MacroStep.RunControl -> {
            val action = step.action()
            button(graphics, "Action  ·  ${title(action.name)}", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
                { step.setAction(nextEnum(action)); dirty() }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            if (action == MacroStep.RunControl.Action.START_MACRO || action == MacroStep.RunControl.Action.STOP_MACRO) {
                val current = MacrosModule.INSTANCE.macro(step.macroId())
                button(graphics, "Macro  ·  ${if (current == null) "Choose macro" else trim(current.name(), 100)}",
                    rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                        val options = ArrayList<PickerOption>()
                        for (candidate in MacrosModule.INSTANCE.macros()) {
                            options.add(PickerOption(candidate.name()) { step.setMacroId(candidate.id()); dirty() })
                        }
                        openPicker("Choose a macro", options)
                    }, false, categoryColor(Category.CONTROL))
                y[0] += 27
                if (action == MacroStep.RunControl.Action.START_MACRO) {
                    lineText(graphics, viewport, y, "Starts", "Its On Call stack, else its hotkey stack; does not wait for it")
                } else lineText(graphics, viewport, y, "Stops", "Every running stack of that macro")
            } else if (action == MacroStep.RunControl.Action.STOP_ALL_MACROS) {
                lineText(graphics, viewport, y, "Stops", "Every running macro stack, including this one")
            } else {
                drawTextField(graphics, viewport, y, "Module name (as in the Click GUI)", "run-control-module",
                    step::moduleName, step::setModuleName)
                lineText(graphics, viewport, y, "Note", "The Macros module itself cannot be switched from here")
            }
        }
        is MacroStep.TypeText -> {
            drawTextField(graphics, viewport, y, "Text to type", "type-text", step::text, step::setText)
            toggleRow(graphics, viewport, y, "Clear the field first", step.clearFirst(),
                { step.setClearFirst(!step.clearFirst()); dirty() }, mouseX, mouseY)
            toggleRow(graphics, viewport, y, "Press Enter afterwards", step.pressEnter(),
                { step.setPressEnter(!step.pressEnter()); dirty() }, mouseX, mouseY)
            lineText(graphics, viewport, y, "Needs", "A screen with a focused text field (anvil, sign, book); ${'$'}{variables} work")
        }
        is MacroStep.HotbarItem -> {
            drawTextField(graphics, viewport, y, "Item name contains", "hotbar-item-name", step::name, step::setName)
            toggleRow(graphics, viewport, y, "Stop the macro when no slot matches", step.required(),
                { step.setRequired(!step.required()); dirty() }, mouseX, mouseY)
            lineText(graphics, viewport, y, "Match", "Case does not matter; ${'$'}{variables} work; hotbar slots only")
        }
        is MacroStep.LookAtBlock -> {
            drawIntField(graphics, viewport, y, "Block X", "lookblock-x", step::x, step::setX)
            drawIntField(graphics, viewport, y, "Block Y", "lookblock-y", step::y, step::setY)
            drawIntField(graphics, viewport, y, "Block Z", "lookblock-z", step::z, step::setZ)
            button(graphics, "Use the block under me", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                val player = net.minecraft.client.Minecraft.getInstance().player
                if (player == null) flash("Join a world first.") else {
                    step.setX(Math.floor(player.x).toInt()); step.setY(Math.floor(player.y).toInt() - 1)
                    step.setZ(Math.floor(player.z).toInt()); dirty()
                }
            }, false, categoryColor(Category.INPUT))
            y[0] += 26
            drawIntField(graphics, viewport, y, "Hold the aim up to (ms)", "lookblock-time", step::maxMillis, step::setMaxMillis)
        }
        is MacroStep.RandomSplit -> {
            val tryMode = step.mode() == MacroStep.RandomSplit.Mode.TRY_ON_ERROR
            button(graphics, "Mode  ·  ${when (step.mode()) {
                MacroStep.RandomSplit.Mode.PICK_ONE -> "pick one (weighted)"
                MacroStep.RandomSplit.Mode.SHUFFLE_ALL -> "run all, shuffled"
                MacroStep.RandomSplit.Mode.PARALLEL -> "run all at once (parallel)"
                MacroStep.RandomSplit.Mode.TRY_ON_ERROR -> "try / on error"
            }}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
                { step.setMode(nextEnum(step.mode())); dirty() }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            if (step.mode() == MacroStep.RandomSplit.Mode.PICK_ONE) {
                drawTextField(graphics, viewport, y, "Store picked branch no. in variable", "random-store", step::storeIndex, step::setStoreIndex)
            } else if (tryMode) {
                drawTextField(graphics, viewport, y, "Store the error text in variable (optional)", "random-store", step::storeIndex, step::setStoreIndex)
                lineText(graphics, viewport, y, "Try", "Branch 1 runs; if a block in it fails (its 5 s retry runs out, a Wait times out, a key can't be applied) branch 2 runs instead of stopping the macro")
            } else if (step.mode() == MacroStep.RandomSplit.Mode.PARALLEL) {
                toggleRow(graphics, viewport, y, "Continue only after every branch finished", step.waitForAll(),
                    { step.setWaitForAll(!step.waitForAll()); dirty() }, mouseX, mouseY)
                lineText(graphics, viewport, y, "Parallel", "Each branch is its own run with a copy of the variables; stopping this stack stops them")
            }
            for (index in step.branches().indices) {
                val branchIndex = index
                val branch = step.branches()[index]
                sectionTitle(graphics, viewport, y, if (tryMode) (if (index == 0) "Try" else if (index == 1) "On error" else "Branch ${index + 1} (ignored)") else "Branch ${index + 1}")
                if (tryMode) continue
                if (step.mode() == MacroStep.RandomSplit.Mode.PICK_ONE) {
                    drawDoubleField(graphics, viewport, y, "Weight", "random-weight-$index", branch::weight, branch::setWeight)
                    drawTextField(graphics, viewport, y, "Weight from variable (optional)", "random-weight-var-$index",
                        branch::weightVariable, branch::setWeightVariable)
                }
                toggleRow(graphics, viewport, y, "Only when a condition holds", branch.condition() != null, {
                    branch.setCondition(if (branch.condition() == null) MacroCondition.Always(true) else null); dirty()
                }, mouseX, mouseY)
                if (branch.condition() != null) {
                    drawConditionButton(graphics, viewport, y, "Condition", branch.condition(), branch::setCondition, mouseX, mouseY, 0)
                    drawConditionProperties(graphics, viewport, y, branch.condition(), branch::setCondition, mouseX, mouseY, 0)
                }
                if (step.branches().size > 1) {
                    button(graphics, "Remove branch ${index + 1}", rowRect(viewport, y[0], 19), mouseX, mouseY,
                        viewport, { step.branches().removeAt(branchIndex); dirty() }, false, TEXT_ERROR)
                    y[0] += 23
                }
            }
            if (step.branches().size < 16 && !tryMode) {
                button(graphics, "+ Add branch", rowRect(viewport, y[0], 21), mouseX, mouseY, viewport,
                    { step.addBranch(); dirty() }, false, categoryColor(Category.CONTROL))
                y[0] += 25
            }
        }
        is MacroStep.FunctionCall -> drawFunctionCallProperties(graphics, viewport, y, step, mouseX, mouseY)
        is MacroStep.MacroCall -> drawMacroCallProperties(graphics, viewport, y, step, mouseX, mouseY)
        is MacroStep.IfElse -> {
            toggleRow(graphics, viewport, y, "Else branch", step.elseEnabled(), {
                val enabled = !step.elseEnabled()
                step.setElseEnabled(enabled)
                val autoExpanded = enabled && !ClickGuiState.macroNodeExpanded(step)
                if (autoExpanded) ClickGuiState.toggleMacroNode(step)
                dirty()
                logEditorDiagnostic("EVENT action=else_branch,enabled=$enabled,expanded=${ClickGuiState.macroNodeExpanded(step)}," +
                    "autoExpanded=$autoExpanded,thenBlocks=${step.thenSteps().size},elseBlocks=${step.elseSteps().size}")
            }, mouseX, mouseY)
            drawConditionButton(graphics, viewport, y, "Condition", step.condition(), step::setCondition, mouseX, mouseY, 0)
            drawConditionProperties(graphics, viewport, y, step.condition(), step::setCondition, mouseX, mouseY, 0)
        }
        is MacroStep.Repeat -> {
            button(graphics, "Mode  ·  ${title(step.mode().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { step.setMode(next(step.mode())); dirty() }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            when (step.mode()) {
                MacroStep.Repeat.Mode.COUNT -> drawIntField(graphics, viewport, y, "Repeat count", "repeat-count",
                    step::count, step::setCount)
                MacroStep.Repeat.Mode.UNTIL -> {
                    drawConditionButton(graphics, viewport, y, "Stop condition", step.condition(), step::setCondition, mouseX, mouseY, 0)
                    drawConditionProperties(graphics, viewport, y, step.condition(), step::setCondition, mouseX, mouseY, 0)
                }
                else -> Unit
            }
        }
        is MacroStep.RepeatUntil -> {
            drawConditionButton(graphics, viewport, y, "Stop condition", step.condition(), step::setCondition, mouseX, mouseY, 0)
            drawConditionProperties(graphics, viewport, y, step.condition(), step::setCondition, mouseX, mouseY, 0)
        }
        is MacroStep.Switch -> {
            drawVariableTarget(graphics, viewport, y, "Switch value", step.name(), step.targetsGlobal(), step.globalVariableId(),
                { definition -> step.setGlobalVariableId(definition.id()); step.setName(definition.name()); dirty() },
                { step.setGlobalVariableId(null); dirty() }, mouseX, mouseY)
            if (!step.targetsGlobal()) drawTextField(graphics, viewport, y, "Local variable name",
                "switch-var-name", step::name, step::setName)
            for (index in step.cases().indices) {
                val caseIndex = index
                val branch = step.cases()[index]
                drawTextField(graphics, viewport, y, "Case ${index + 1} value", "switch-case-$index",
                    branch::value, branch::setValue)
                button(graphics, "Remove case ${index + 1}", rowRect(viewport, y[0], 19), mouseX, mouseY,
                    viewport, { step.cases().removeAt(caseIndex); dirty() }, false, TEXT_ERROR)
                y[0] += 23
            }
            if (step.cases().size < 16) {
                button(graphics, "+ Add case", rowRect(viewport, y[0], 21), mouseX, mouseY, viewport,
                    { step.addCase(); dirty() }, false, categoryColor(Category.CONTROL))
                y[0] += 25
            }
        }
        is MacroStep.WaitUntil -> {
            drawConditionButton(graphics, viewport, y, "Wait condition", step.condition(), step::setCondition, mouseX, mouseY, 0)
            drawConditionProperties(graphics, viewport, y, step.condition(), step::setCondition, mouseX, mouseY, 0)
        }
        is MacroStep.InventoryClick -> {
            button(graphics, "Target  ·  ${title(step.target().name)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { step.setTarget(if (step.target() == MacroStep.InventoryClick.Target.SLOT)
                    MacroStep.InventoryClick.Target.ITEM else MacroStep.InventoryClick.Target.SLOT); dirty() },
                false, categoryColor(Category.INVENTORY))
            y[0] += 26
            if (step.target() == MacroStep.InventoryClick.Target.SLOT) {
                drawIntField(graphics, viewport, y, "Slot id", "inventory-click-slot", step::slotId, step::setSlotId)
                lineText(graphics, viewport, y, "Slot IDs", "Enable Dev → Slot IDs while a menu is open")
            } else {
                drawTextField(graphics, viewport, y, "Item name", "inventory-click-name", step::name, step::setName)
                toggleRow(graphics, viewport, y, "Partial name match", step.contains(),
                    { step.setContains(!step.contains()); dirty() }, mouseX, mouseY)
                drawIntField(graphics, viewport, y, "Occurrence", "inventory-click-occurrence", step::occurrence, step::setOccurrence)
                button(graphics, "Search area · ${itemScopeLabel(step.scope())}", rowRect(viewport, y[0], 22),
                    mouseX, mouseY, viewport, { step.setScope(nextItemScope(step.scope())); dirty() }, false, categoryColor(Category.INVENTORY))
                y[0] += 26
            }
            button(graphics, "Mouse button · ${mouseButtonLabel(step.button())}", rowRect(viewport, y[0], 22),
                mouseX, mouseY, viewport, { step.setButton((step.button() + 1) % 3); dirty() }, false, categoryColor(Category.INVENTORY))
            y[0] += 26
            toggleRow(graphics, viewport, y, "Shift click", step.shift(),
                { step.setShift(!step.shift()); dirty() }, mouseX, mouseY)
            button(graphics, "Action  ·  ${when (step.action()) {
                MacroStep.InventoryClick.Action.CLICK -> "click"
                MacroStep.InventoryClick.Action.DROP_ONE -> "drop one item"
                MacroStep.InventoryClick.Action.DROP_STACK -> "drop the whole stack"
                MacroStep.InventoryClick.Action.SWAP_HOTBAR -> "swap with a hotbar slot"
            }}", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
                { step.setAction(nextEnum(step.action())); dirty() }, false, categoryColor(Category.INVENTORY))
            y[0] += 26
            if (step.action() == MacroStep.InventoryClick.Action.SWAP_HOTBAR) {
                drawIntField(graphics, viewport, y, "Hotbar slot (1–9)", "inventory-click-hotbar", step::hotbarSlot, step::setHotbarSlot)
            }
            toggleRow(graphics, viewport, y, "Double click", step.doubleClick(),
                { step.setDoubleClick(!step.doubleClick()); dirty() }, mouseX, mouseY)
        }
        is MacroStep.Scroll -> {
            button(graphics, "Direction · ${title(step.direction().name)}", rowRect(viewport, y[0], 22),
                mouseX, mouseY, viewport, { step.setDirection(nextEnum(step.direction())); dirty() }, false, categoryColor(Category.INPUT))
            y[0] += 26
            drawIntField(graphics, viewport, y, "Wheel steps", "scroll-amount", step::amount, step::setAmount)
        }
        is MacroStep.Title -> {
            drawTextField(graphics, viewport, y, "Title text", "title-text", step::text, step::setText)
            button(graphics, "Font · ${titleFontLabel(step.font())}", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { openTitleFontPicker(step) }, false, categoryColor(Category.DISPLAY))
            y[0] += 26
            drawFloatField(graphics, viewport, y, "Text scale", "title-scale", step::scale, step::setScale)
            drawColorPickerControl(graphics, viewport, y, "Title text color", step.textColor(),
                IntConsumer { argb -> step.setTextColor(argb and 0x00FFFFFF) }, mouseX, mouseY, Category.DISPLAY)
            toggleRow(graphics, viewport, y, "Show background", step.showBackground(),
                { step.setShowBackground(!step.showBackground()); dirty() }, mouseX, mouseY)
            if (step.showBackground()) {
                drawColorPickerControl(graphics, viewport, y, "Title background color", step.backgroundColor(),
                    IntConsumer { argb -> step.setBackgroundColor(argb and 0x00FFFFFF) }, mouseX, mouseY, Category.DISPLAY)
                drawIntField(graphics, viewport, y, "Background opacity (0–255)", "title-background-opacity",
                    step::backgroundOpacity, step::setBackgroundOpacity)
            }
            drawIntField(graphics, viewport, y, "Fade in (ms)", "title-fade-in", step::fadeInMillis, step::setFadeInMillis)
            drawIntField(graphics, viewport, y, "Visible (ms)", "title-hold", step::holdMillis, step::setHoldMillis)
            drawIntField(graphics, viewport, y, "Fade out (ms)", "title-fade-out", step::fadeOutMillis, step::setFadeOutMillis)
        }
        is MacroStep.Sound -> {
            drawTextField(graphics, viewport, y, "Sound id", "sound-id", step::soundId, step::setSoundId)
            button(graphics, "Browse registered sounds", rowRect(viewport, y[0], 22), mouseX, mouseY,
                viewport, { openSoundPicker(step) }, false, categoryColor(Category.DISPLAY))
            y[0] += 26
        }
        is MacroStep.WorldSwitch -> {
            button(graphics, "Destination · ${step.target().label()}", rowRect(viewport, y[0], 22),
                mouseX, mouseY, viewport, { openWorldSwitchPicker(step) }, false, categoryColor(Category.WORLD))
            y[0] += 26
        }
        is MacroStep.StartBlockPlayerInput -> {
            lineText(graphics, viewport, y, "Input", "Starts blocking gameplay controls")
            lineText(graphics, viewport, y, "Safety", "Released on every run exit")
        }
        is MacroStep.StopBlockPlayerInput -> lineText(graphics, viewport, y, "Input", "Stops the current input block")
        is MacroStep.CloseScreen -> lineText(graphics, viewport, y, "Action", "Closes the current screen")
        else -> lineText(graphics, viewport, y, "Type", step.type())
    }
    val script = selectedScript
    if (script != null && script.trigger() == MacroScript.Trigger.WORLD_REGION) {
        sectionTitle(graphics, viewport, y, "Event area")
        drawRegionProperties(graphics, viewport, y, script.worldRegion(), script, mouseX, mouseY)
    }
}

internal fun ScratchMacroEditorScreen.drawFunctionCallProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    call: MacroStep.FunctionCall, mouseX: Int, mouseY: Int) {
    val current = MacrosModule.INSTANCE.function(call.functionId())
    button(graphics, "Function  ·  ${if (current == null) "Choose" else trim(current.name(), 100)}",
        rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
            val options = ArrayList<PickerOption>()
            for (function in MacrosModule.INSTANCE.functions()) {
                options.add(PickerOption(function.name()) {
                    call.setFunctionId(function.id())
                    call.arguments().clear()
                    dirty()
                })
            }
            if (options.isEmpty()) { flash("Create a function in My Blocks first."); return@button }
            openPicker("Choose a function", options)
        }, false, categoryColor(Category.FUNCTIONS))
    y[0] += 26
    if (current == null) {
        lineText(graphics, viewport, y, "Inputs", "Unresolved function reference")
        return
    }
    lineText(graphics, viewport, y, "Inputs", "${current.parameters().size} named values")
    for (i in current.parameters().indices) {
        val parameter = current.parameters()[i]!!
        while (call.arguments().size <= i) call.arguments().add(MacroValue.literal(parameter.type(), parameter.defaultValue()))
        val value = call.arguments()[i]
        drawMacroValueEditor(graphics, viewport, y, "${parameter.name()}  ·  ${parameter.type().name}",
            "call-arg-${call.functionId()}-$i", value, parameter.type(), Consumer { input ->
                if (i < call.arguments().size) call.arguments()[i] = input
            }, mouseX, mouseY)
    }
}

internal fun ScratchMacroEditorScreen.openTitleFontPicker(title: MacroStep.Title) {
    val options = listOf(
        PickerOption("Minecraft Default") { title.setFont("minecraft:default"); dirty() },
        PickerOption("Uniform Unicode") { title.setFont("minecraft:uniform"); dirty() })
    openPicker("Choose title font", options)
}

internal fun ScratchMacroEditorScreen.openSoundPicker(sound: MacroStep.Sound) {
    SoundPickerScreen.open("Choose sound event", sound.soundId()) { sound.setSoundId(it); dirty() }
}

internal fun ScratchMacroEditorScreen.openWorldSwitchPicker(worldSwitch: MacroStep.WorldSwitch) {
    val options = ArrayList<PickerOption>()
    for (island in Island.values()) if (island.selectable()) {
        options.add(PickerOption(island.label()) { worldSwitch.setTarget(island); dirty() })
    }
    openPicker("Choose destination", options)
}

internal fun ScratchMacroEditorScreen.titleFontLabel(font: String?): String =
    if (font == "minecraft:uniform") "Uniform Unicode" else "Minecraft Default"

internal fun ScratchMacroEditorScreen.colorText(color: Int): String = String.format(Locale.ROOT, "%06X", color and 0xFFFFFF)

internal fun ScratchMacroEditorScreen.drawColorPickerControl(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    label: String, color: Int, setter: IntConsumer, mouseX: Int, mouseY: Int, category: Category) {
    val opaque = 0xFF000000.toInt() or (color and 0x00FFFFFF)
    button(graphics, "$label · #${colorText(color)}", rowRect(viewport, y[0], 22), mouseX, mouseY,
        viewport, {
            Minecraft.getInstance().gui.setScreen(GuiColorPickerScreen(this, label, opaque, false) { argb ->
                setter.accept(argb)
                dirty()
            })
        }, false, categoryColor(category))
    y[0] += 26
}

internal fun ScratchMacroEditorScreen.drawMacroCallProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    call: MacroStep.MacroCall, mouseX: Int, mouseY: Int) {
    val macros = MacrosModule.INSTANCE.macros()
    val targets = ArrayList<MacroDefinition>()
    for (candidate in macros) if (candidate !== macro) targets.add(candidate)
    val current = MacrosModule.INSTANCE.macro(call.macroId())
    button(graphics, "Target  ·  ${if (current == null) "Choose macro" else trim(current.name(), 100)}",
        rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
            val options = ArrayList<PickerOption>()
            for (candidate in MacrosModule.INSTANCE.macros()) {
                if (candidate === macro) continue
                options.add(PickerOption(candidate.name()) { call.setMacroId(candidate.id()); dirty() })
            }
            if (options.isEmpty()) { flash("Create another macro before adding a call."); return@button }
            openPicker("Choose a macro", options)
        }, false, categoryColor(Category.FUNCTIONS))
    y[0] += 27
    drawConditionButton(graphics, viewport, y, "Condition", call.condition(), call::setCondition, mouseX, mouseY, 0)
    drawConditionProperties(graphics, viewport, y, call.condition(), call::setCondition, mouseX, mouseY, 0)
    lineText(graphics, viewport, y, "Behavior", "Waits for the target’s On Call stack")
    if (call.condition() != null) lineText(graphics, viewport, y, "When false", "The call is skipped; the workflow continues")
    lineText(graphics, viewport, y, "Available", "${targets.size} other macros")
}

internal fun ScratchMacroEditorScreen.drawVariableTarget(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    localName: String, global: Boolean, globalId: String?, selectGlobal: Consumer<MacroVariableStore.Definition>,
    selectLocal: Runnable, mouseX: Int, mouseY: Int) {
    val target = if (global) globalVariableName(globalId) else "Local · $localName"
    button(graphics, "$label  ·  $target", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
        val options = ArrayList<PickerOption>()
        options.add(PickerOption("Use a local variable") { selectLocal.run(); dirty() })
        for (definition in MacrosModule.INSTANCE.globalVariables().definitions()) {
            options.add(PickerOption("Global · ${definition.name()} · ${definition.type().name}") {
                selectGlobal.accept(definition)
                dirty()
            })
        }
        if (options.size == 1) {
            flash("Create a global variable with the Globals button first.")
            return@button
        }
        openPicker("Choose the variable scope", options)
    }, false, if (global) categoryColor(Category.VARIABLES) else 0)
    y[0] += 26
}

internal fun ScratchMacroEditorScreen.drawMacroValueEditor(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    fieldLabel: String, fieldId: String, value: MacroValue, expectedType: MacroValue.Type?,
    setter: Consumer<MacroValue>, mouseX: Int, mouseY: Int, allowTypeChange: Boolean = false) {
    val type = expectedType ?: MacroValue.Type.TEXT
    if (allowTypeChange && type != MacroValue.Type.ITEM_COUNT) {
        button(graphics, "Value type  ·  ${title(type.name)}", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
            val next = when (type) {
                MacroValue.Type.TEXT -> MacroValue.Type.NUMBER
                MacroValue.Type.NUMBER -> MacroValue.Type.BOOLEAN
                else -> MacroValue.Type.TEXT
            }
            setter.accept(withType(value, next)); dirty()
        }, false, categoryColor(Category.VARIABLES))
        y[0] += 26
    }
    val mode = if (type == MacroValue.Type.ITEM_COUNT && value.scope() == MacroValue.Scope.NONE)
        "Carried inventory count" else when (value.scope()) {
        MacroValue.Scope.GLOBAL -> "Global · ${globalVariableName(value.value())}"
        MacroValue.Scope.LOCAL -> "Local variable"
        MacroValue.Scope.NONE -> "Literal value"
    }
    button(graphics, "Source  ·  $mode", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
        val options = ArrayList<PickerOption>()
        if (type == MacroValue.Type.ITEM_COUNT) {
            options.add(PickerOption("Carried inventory item count") {
                setter.accept(MacroValue.itemCount("", "")); dirty()
            })
        } else options.add(PickerOption("Literal value") { setter.accept(MacroValue.literal(type, "")); dirty() })
        options.add(PickerOption("Local variable") { setter.accept(MacroValue.variable(type, "value")); dirty() })
        for (definition in MacrosModule.INSTANCE.globalVariables().definitions()) {
            options.add(PickerOption("Global · ${definition.name()}") {
                setter.accept(MacroValue.globalVariable(type, definition.id())); dirty()
            })
        }
        openPicker("Choose the input source", options)
    }, false, if (value.scope() == MacroValue.Scope.GLOBAL) categoryColor(Category.VARIABLES) else 0)
    y[0] += 26
    if (value.scope() == MacroValue.Scope.GLOBAL) {
        lineText(graphics, viewport, y, fieldLabel, "${globalVariableName(value.value())} · shared value")
        return
    }
    if (type == MacroValue.Type.ITEM_COUNT && value.scope() == MacroValue.Scope.NONE) {
        drawTextField(graphics, viewport, y, "$fieldLabel · SkyBlock ID", "$fieldId-skyblock-id",
            value::skyblockItemId, Consumer { input -> setter.accept(MacroValue.itemCount(input, value.vanillaItemId())) })
        drawTextField(graphics, viewport, y, "$fieldLabel · Vanilla ID fallback", "$fieldId-vanilla-id",
            value::vanillaItemId, Consumer { input -> setter.accept(MacroValue.itemCount(value.skyblockItemId(), input)) })
        return
    }
    val label = if (value.scope() == MacroValue.Scope.LOCAL) "$fieldLabel · local name" else fieldLabel
    drawTextField(graphics, viewport, y, label, fieldId, value::value, Consumer { input ->
        setter.accept(if (value.scope() == MacroValue.Scope.LOCAL) MacroValue.variable(type, input)
            else MacroValue.literal(type, input))
    })
}

internal fun ScratchMacroEditorScreen.withType(value: MacroValue?, type: MacroValue.Type): MacroValue {
    if (type == MacroValue.Type.ITEM_COUNT && (value == null || !value.variableReference())) {
        return MacroValue.itemCount(value?.skyblockItemId() ?: "", value?.vanillaItemId() ?: "")
    }
    if (value == null || !value.variableReference()) return MacroValue.literal(type, value?.value() ?: "")
    return if (value.scope() == MacroValue.Scope.GLOBAL) MacroValue.globalVariable(type, value.value())
    else MacroValue.variable(type, value.value())
}

internal fun ScratchMacroEditorScreen.globalVariableName(id: String?): String {
    val definition = MacrosModule.INSTANCE.globalVariables().definition(id)
    return definition?.name() ?: "Missing global"
}

internal fun ScratchMacroEditorScreen.drawConditionButton(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    condition: MacroCondition?, setter: Consumer<MacroCondition>, mouseX: Int, mouseY: Int, depth: Int) {
    val current = conditionLabel(condition)
    button(graphics, "$label  ·  $current", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport,
        { openConditionPicker(label, setter, depth) }, false, categoryColor(Category.CONTROL))
    y[0] += 26
}

internal fun ScratchMacroEditorScreen.drawConditionProperties(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    condition: MacroCondition?, setter: Consumer<MacroCondition>, mouseX: Int, mouseY: Int, depth: Int) {
    if (depth >= MAX_CONDITION_DEPTH && isCompoundCondition(condition)) {
        lineText(graphics, viewport, y, "Nesting limit", "Choose a simpler condition above")
        return
    }
    when (condition) {
        is MacroCondition.Always -> toggleRow(graphics, viewport, y,
            "Result · ${if (condition.expected()) "Always true" else "Always false"}", condition.expected(),
            { setter.accept(MacroCondition.Always(!condition.expected())); dirty() }, mouseX, mouseY)
        is MacroCondition.World -> toggleRow(graphics, viewport, y, "Player is in a world", condition.mustBeInWorld(),
            { setter.accept(MacroCondition.World(!condition.mustBeInWorld())); dirty() }, mouseX, mouseY)
        is MacroCondition.Screen -> {
            drawTextField(graphics, viewport, y, "Screen title (blank = any)", "condition-screen-title",
                Supplier { condition.title().orEmpty() }, Consumer { value ->
                    setter.accept(MacroCondition.Screen(value, condition.mustBeOpen(), condition.contains()))
                })
            toggleRow(graphics, viewport, y, "Screen must be open", condition.mustBeOpen(),
                { setter.accept(MacroCondition.Screen(condition.title(), !condition.mustBeOpen(), condition.contains())); dirty() }, mouseX, mouseY)
            toggleRow(graphics, viewport, y, "Match title contains", condition.contains(),
                { setter.accept(MacroCondition.Screen(condition.title(), condition.mustBeOpen(), !condition.contains())); dirty() }, mouseX, mouseY)
        }
        is MacroCondition.Slot -> {
            drawIntField(graphics, viewport, y, "Slot id", "condition-slot-id", condition::slotId,
                IntConsumer { value -> setter.accept(MacroCondition.Slot(maxOf(0, value), condition.mustExist(), condition.requireItem())) })
            toggleRow(graphics, viewport, y, "Slot must exist", condition.mustExist(),
                { setter.accept(MacroCondition.Slot(condition.slotId(), !condition.mustExist(), condition.requireItem())); dirty() }, mouseX, mouseY)
            toggleRow(graphics, viewport, y, "Slot must hold an item", condition.requireItem(),
                { setter.accept(MacroCondition.Slot(condition.slotId(), condition.mustExist(), !condition.requireItem())); dirty() }, mouseX, mouseY)
        }
        is MacroCondition.Item -> {
            drawTextField(graphics, viewport, y, "Item name", "condition-item-name",
                Supplier { condition.name().orEmpty() }, Consumer { value ->
                    setter.accept(MacroCondition.Item(value, condition.mustExist(), condition.contains(), condition.scope()))
                })
            toggleRow(graphics, viewport, y, "Item must exist", condition.mustExist(),
                { setter.accept(MacroCondition.Item(condition.name(), !condition.mustExist(), condition.contains(), condition.scope())); dirty() }, mouseX, mouseY)
            toggleRow(graphics, viewport, y, "Partial name match", condition.contains(),
                { setter.accept(MacroCondition.Item(condition.name(), condition.mustExist(), !condition.contains(), condition.scope())); dirty() }, mouseX, mouseY)
            button(graphics, "Search area · ${itemScopeLabel(condition.scope().serializedName())}", rowRect(viewport, y[0], 22),
                mouseX, mouseY, viewport, {
                    val scopes = MacroCondition.ItemScope.values()
                    val nextIndex = (condition.scope().ordinal + 1) % scopes.size
                    setter.accept(MacroCondition.Item(condition.name(), condition.mustExist(), condition.contains(), scopes[nextIndex]))
                    dirty()
                }, false, categoryColor(Category.INPUT))
            y[0] += 26
        }
        is MacroCondition.InventoryCount -> {
            drawTextField(graphics, viewport, y, "SkyBlock item ID (preferred)", "condition-count-skyblock-id",
                condition::skyBlockItemId, Consumer { value -> setter.accept(MacroCondition.InventoryCount(value,
                    condition.vanillaItemId(), condition.operator(), condition.threshold())) })
            drawTextField(graphics, viewport, y, "Vanilla item ID (fallback)", "condition-count-vanilla-id",
                condition::vanillaItemId, Consumer { value -> setter.accept(MacroCondition.InventoryCount(
                    condition.skyBlockItemId(), value, condition.operator(), condition.threshold())) })
            button(graphics, "Compare · ${title(condition.operator().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (operator in MacroCondition.Variable.Operator.values()) {
                        // CONTAINS and STARTS WITH are text comparisons; an item count is always a number.
                        if (operator == MacroCondition.Variable.Operator.CONTAINS ||
                            operator == MacroCondition.Variable.Operator.STARTS_WITH) continue
                        options.add(PickerOption(title(operator.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.InventoryCount(condition.skyBlockItemId(),
                                condition.vanillaItemId(), operator, condition.threshold()))
                            dirty()
                        })
                    }
                    openPicker("Choose count comparison", options)
                }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            drawIntField(graphics, viewport, y, "Item count threshold", "condition-count-threshold",
                condition::threshold, IntConsumer { value -> setter.accept(MacroCondition.InventoryCount(
                    condition.skyBlockItemId(), condition.vanillaItemId(), condition.operator(), value)) })
        }
        is MacroCondition.Chat -> {
            drawTextField(graphics, viewport, y, "Chat text", "condition-chat-text", { condition.text() ?: "" },
                Consumer { value -> setter.accept(MacroCondition.Chat(value, condition.contains())) })
            toggleRow(graphics, viewport, y, "Match contains", condition.contains(),
                { setter.accept(MacroCondition.Chat(condition.text(), !condition.contains())); dirty() }, mouseX, mouseY)
        }
        is MacroCondition.All -> drawCompoundConditionChildren(graphics, viewport, y, "AND requirement",
            condition.children(), Consumer { children -> setter.accept(MacroCondition.All(children)) },
            true, mouseX, mouseY, depth)
        is MacroCondition.Any -> drawCompoundConditionChildren(graphics, viewport, y, "OR option",
            condition.children(), Consumer { children -> setter.accept(MacroCondition.Any(children)) },
            false, mouseX, mouseY, depth)
        is MacroCondition.Not -> {
            drawConditionButton(graphics, viewport, y, "Inverted condition", condition.child(),
                Consumer { child -> setter.accept(MacroCondition.Not(child)); dirty() }, mouseX, mouseY, depth + 1)
            drawConditionProperties(graphics, viewport, y, condition.child(),
                Consumer { child -> setter.accept(MacroCondition.Not(child)); dirty() }, mouseX, mouseY, depth + 1)
        }
        is MacroCondition.Variable -> {
            drawVariableTarget(graphics, viewport, y, "Compare variable", condition.name(), condition.comparesGlobal(),
                condition.globalVariableId(), Consumer { definition -> setter.accept(MacroCondition.Variable(
                    definition.name(), condition.operator(), condition.value(), definition.id())) },
                Runnable { setter.accept(MacroCondition.Variable(condition.name(), condition.operator(), condition.value(), null)) },
                mouseX, mouseY)
            if (!condition.comparesGlobal()) drawTextField(graphics, viewport, y, "Local variable",
                "condition-variable-name", condition::name, Consumer { value ->
                    setter.accept(MacroCondition.Variable(value, condition.operator(), condition.value(), null))
                })
            button(graphics, "Compare  ·  ${title(condition.operator().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (operator in MacroCondition.Variable.Operator.values()) {
                        options.add(PickerOption(title(operator.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.Variable(condition.name(), operator,
                                condition.value(), condition.globalVariableId()))
                            dirty()
                        })
                    }
                    openPicker("Choose comparison", options)
                }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            drawMacroValueEditor(graphics, viewport, y, "Compare to", "condition-variable-value",
                condition.value(), condition.value().type(), Consumer { value ->
                    setter.accept(MacroCondition.Variable(condition.name(), condition.operator(), value,
                        condition.globalVariableId()))
                }, mouseX, mouseY, !condition.comparesGlobal())
        }
        is MacroCondition.Hypixel -> {
            button(graphics, "Hypixel value · ${title(condition.field().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (field in MacroCondition.Hypixel.Field.values()) {
                        options.add(PickerOption(title(field.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.Hypixel(field, MacroCondition.Hypixel.Operator.EQUALS,
                                condition.expected(), condition.argument(), condition.plotId()))
                            dirty()
                        })
                    }
                    openPicker("Choose a Hypixel value", options)
                }, false, categoryColor(Category.WORLD))
            y[0] += 26
            button(graphics, "Compare · ${title(condition.operator().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (operator in MacroCondition.Hypixel.Operator.values()) {
                        options.add(PickerOption(title(operator.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.Hypixel(condition.field(), operator, condition.expected(),
                                condition.argument(), condition.plotId()))
                            dirty()
                        })
                    }
                    openPicker("Choose comparison", options)
                }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            if (condition.field() == MacroCondition.Hypixel.Field.PARTY_HAS_MEMBER) {
                drawTextField(graphics, viewport, y, "Party member name", "hypixel-party-member",
                    Supplier { condition.argument() }, Consumer { value -> setter.accept(MacroCondition.Hypixel(
                        condition.field(), condition.operator(), condition.expected(), value, condition.plotId())) })
            }
            if (condition.field() == MacroCondition.Hypixel.Field.GARDEN_PEST_STATUS ||
                condition.field() == MacroCondition.Hypixel.Field.GARDEN_PEST_COUNT) {
                drawIntField(graphics, viewport, y, "Plot id (-1 = current)", "hypixel-plot-id", condition::plotId,
                    IntConsumer { value -> setter.accept(MacroCondition.Hypixel(condition.field(), condition.operator(),
                        condition.expected(), condition.argument(), value)) })
            }
            drawTextField(graphics, viewport, y, "Expected value", "hypixel-expected", condition::expected,
                Consumer { value -> setter.accept(MacroCondition.Hypixel(condition.field(), condition.operator(),
                    value, condition.argument(), condition.plotId())) })
            lineText(graphics, viewport, y, "Data requirement", "Missing or stale values stop this macro.")
        }
        is MacroCondition.Player -> {
            button(graphics, "Player value · ${title(condition.field().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (field in MacroCondition.Player.Field.values()) {
                        options.add(PickerOption(title(field.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.Player(field, condition.operator(), "", ""))
                            dirty()
                        })
                    }
                    openPicker("Choose a player value", options)
                }, false, categoryColor(Category.WORLD))
            y[0] += 26
            button(graphics, "Compare · ${title(condition.operator().name.replace('_', ' '))}",
                rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
                    val options = ArrayList<PickerOption>()
                    for (operator in MacroCondition.Hypixel.Operator.values()) {
                        options.add(PickerOption(title(operator.name.replace('_', ' '))) {
                            setter.accept(MacroCondition.Player(condition.field(), operator, condition.expected(),
                                condition.argument()))
                            dirty()
                        })
                    }
                    openPicker("Choose comparison", options)
                }, false, categoryColor(Category.CONTROL))
            y[0] += 26
            val expectedLabel = when (condition.field()) {
                MacroCondition.Player.Field.YAW -> "Yaw (-180 to 180)"
                MacroCondition.Player.Field.PITCH -> "Pitch (-90 to 90)"
                MacroCondition.Player.Field.X, MacroCondition.Player.Field.Y,
                MacroCondition.Player.Field.Z -> "Block coordinate"
                else -> "Block id (stone, minecraft:dirt)"
            }
            drawTextField(graphics, viewport, y, expectedLabel, "player-expected", condition::expected,
                Consumer { value -> setter.accept(MacroCondition.Player(condition.field(), condition.operator(),
                    value, condition.argument())) })
            if (condition.field() == MacroCondition.Player.Field.YAW || condition.field() == MacroCondition.Player.Field.PITCH) {
                drawTextField(graphics, viewport, y, "Tolerance (degrees, default 5)", "player-tolerance",
                    condition::argument, Consumer { value -> setter.accept(MacroCondition.Player(condition.field(),
                        condition.operator(), condition.expected(), value)) })
            }
            if (condition.field() == MacroCondition.Player.Field.BLOCK_AT) {
                drawTextField(graphics, viewport, y, "Position (x y z)", "player-block-pos", condition::argument,
                    Consumer { value -> setter.accept(MacroCondition.Player(condition.field(), condition.operator(),
                        condition.expected(), value)) })
            }
            lineText(graphics, viewport, y, "Data requirement", "Unloaded chunks or bad values stop this macro.")
        }
        else -> if (condition != null && condition !is MacroCondition.Always) {
            lineText(graphics, viewport, y, "Logic", "Choose a condition type above")
        }
    }
}

internal fun ScratchMacroEditorScreen.drawCompoundConditionChildren(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray,
    childLabel: String, children: List<MacroCondition>, setter: Consumer<List<MacroCondition>>,
    conjunction: Boolean, mouseX: Int, mouseY: Int, depth: Int) {
    val kind = if (conjunction) "AND" else "OR"
    button(graphics, "Add $kind requirement", rowRect(viewport, y[0], 22), mouseX, mouseY, viewport, {
        if (children.size >= MAX_COMPOUND_TERMS) {
            flash("A condition group can contain at most $MAX_COMPOUND_TERMS entries.")
            return@button
        }
        val updated = ArrayList(children)
        updated.add(MacroCondition.Always(true))
        setter.accept(updated)
        dirty()
    }, false, categoryColor(Category.CONTROL))
    y[0] += 26
    for (i in children.indices) {
        val childIndex = i
        val child = children[i]
        drawConditionButton(graphics, viewport, y, "$childLabel ${i + 1}", child,
            Consumer { updatedChild ->
                val updated = ArrayList(children)
                updated[childIndex] = updatedChild
                setter.accept(updated)
                dirty()
            }, mouseX, mouseY, depth + 1)
        drawConditionProperties(graphics, viewport, y, child, Consumer { updatedChild ->
            val updated = ArrayList(children)
            updated[childIndex] = updatedChild
            setter.accept(updated)
            dirty()
        }, mouseX, mouseY, depth + 1)
        button(graphics, "Remove $kind requirement ${i + 1}", rowRect(viewport, y[0], 22), mouseX, mouseY,
            viewport, {
                val updated = ArrayList(children)
                updated.removeAt(childIndex)
                setter.accept(updated)
                dirty()
            }, false, TEXT_ERROR)
        y[0] += 26
    }
}

internal fun ScratchMacroEditorScreen.isCompoundCondition(condition: MacroCondition?): Boolean =
    condition is MacroCondition.All || condition is MacroCondition.Any || condition is MacroCondition.Not

internal fun ScratchMacroEditorScreen.openConditionPicker(label: String, setter: Consumer<MacroCondition>, depth: Int) {
    val options = ArrayList<PickerOption>()
    addConditionOption(options, "Always true", MacroCondition.Always(true), setter)
    addConditionOption(options, "Always false", MacroCondition.Always(false), setter)
    addConditionOption(options, "In world", MacroCondition.World(true), setter)
    addConditionOption(options, "Screen title", MacroCondition.Screen("", true, false), setter)
    addConditionOption(options, "Slot exists", MacroCondition.Slot(0, true), setter)
    addConditionOption(options, "Item exists", MacroCondition.Item("", true, false,
        MacroCondition.ItemScope.CONTAINER), setter)
    addConditionOption(options, "Inventory item count", MacroCondition.InventoryCount("", "minecraft:diamond",
        MacroCondition.Variable.Operator.GREATER_OR_EQUAL, 1), setter)
    addConditionOption(options, "Chat contains", MacroCondition.Chat("", true), setter)
    addConditionOption(options, "Variable comparison", MacroCondition.Variable("value",
        MacroCondition.Variable.Operator.EQUALS, MacroValue.literal(MacroValue.Type.TEXT, "")), setter)
    addConditionOption(options, "Hypixel state", MacroCondition.Hypixel(
        MacroCondition.Hypixel.Field.ISLAND, MacroCondition.Hypixel.Operator.EQUALS, "GARDEN"), setter)
    addConditionOption(options, "Player view, position or block", MacroCondition.Player(
        MacroCondition.Player.Field.YAW, MacroCondition.Hypixel.Operator.EQUALS, "0", ""), setter)
    if (depth < MAX_CONDITION_DEPTH) {
        addConditionOption(options, "AND · all requirements", MacroCondition.All(listOf(
            MacroCondition.Always(true), MacroCondition.Always(true))), setter)
        addConditionOption(options, "OR · any requirement", MacroCondition.Any(listOf(
            MacroCondition.Always(true), MacroCondition.Always(false))), setter)
        addConditionOption(options, "NOT · invert condition", MacroCondition.Not(MacroCondition.Always(true)), setter)
    }
    openPicker("Choose a ${label.lowercase(Locale.ROOT)}", options)
}

internal fun ScratchMacroEditorScreen.addConditionOption(options: MutableList<PickerOption>, label: String, condition: MacroCondition,
    setter: Consumer<MacroCondition>) {
    options.add(PickerOption(label) { setter.accept(condition); dirty() })
}

internal fun ScratchMacroEditorScreen.openPicker(title: String, options: List<PickerOption>) = openPicker(title, options, false)

internal fun ScratchMacroEditorScreen.openPicker(title: String, options: List<PickerOption>, searchable: Boolean) {
    if (options.isEmpty()) return
    picker = PickerState(title, options, searchable)
}

internal fun ScratchMacroEditorScreen.mouseButtonLabel(button: Int): String = when (button) {
    1 -> "Right"
    2 -> "Middle"
    else -> "Left"
}

internal fun ScratchMacroEditorScreen.itemScopeLabel(scope: String?): String = when ((scope ?: "container").lowercase(Locale.ROOT)) {
    "player" -> "Player inventory"
    "all" -> "Container + player"
    else -> "Container only"
}

internal fun ScratchMacroEditorScreen.nextItemScope(scope: String?): String = when ((scope ?: "container").lowercase(Locale.ROOT)) {
    "container" -> "player"
    "player" -> "all"
    else -> "container"
}
