package geiler.addons.client.gui

import geiler.addons.client.gui.GuiTheme.SLIDER_FILL
import geiler.addons.client.gui.GuiTheme.TEXT_ERROR
import geiler.addons.client.gui.GuiTheme.TEXT_ON_ACCENT
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.ScratchMacroEditorScreen.BlockPreview
import geiler.addons.client.gui.ScratchMacroEditorScreen.Category
import geiler.addons.client.gui.ScratchMacroEditorScreen.ChipKind
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.CHIP_HEIGHT
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.CHIP_TEXT_MAX
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.PALETTE_BLOCKS
import geiler.addons.client.gui.ScratchMacroEditorScreen.Companion.PILL_TEXT
import geiler.addons.client.gui.ScratchMacroEditorScreen.PaletteBlock
import geiler.addons.client.gui.ScratchMacroEditorScreen.PaletteLayout
import geiler.addons.client.gui.ScratchMacroEditorScreen.PaletteRow
import geiler.addons.client.macro.MacroCondition
import geiler.addons.client.macro.MacroFlowRules
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.macro.MacroValue
import geiler.addons.client.macro.MacroWorldRegion
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.Locale
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen

internal fun ScratchMacroEditorScreen.paletteLayout(search: String): PaletteLayout {
    val input = safe(search)
    val cached = cachedPaletteLayout
    if (cached != null && input == cachedPaletteInput && cachedPaletteCategory == category) return cached
    val query = JavaStringSemantics.strip(input).lowercase(Locale.ROOT)
    val rows = ArrayList<PaletteRow>()
    var contentHeight = 0
    if (query.isEmpty()) {
        for (block in PALETTE_BLOCKS) {
            if (block.category == category) {
                rows.add(PaletteRow(category, block, false))
                contentHeight += 39
            }
        }
    } else {
        for (group in Category.values()) {
            val matches = ArrayList<PaletteBlock>()
            for (block in PALETTE_BLOCKS) {
                if (block.category != group) continue
                if (block.label.lowercase(Locale.ROOT).contains(query) ||
                    block.hint.lowercase(Locale.ROOT).contains(query) ||
                    group.label.lowercase(Locale.ROOT).contains(query)) matches.add(block)
            }
            if (matches.isEmpty()) continue
            rows.add(PaletteRow(group, null, true))
            contentHeight += 21
            for (block in matches) {
                rows.add(PaletteRow(group, block, false))
                contentHeight += 39
            }
        }
    }
    cachedPaletteInput = input
    cachedPaletteCategory = category
    return PaletteLayout(rows.toList(), contentHeight).also { cachedPaletteLayout = it }
}

internal fun ScratchMacroEditorScreen.categoryColor(category: Category): Int {
    val custom = when (category) {
        Category.ACTIONS -> MacrosModule.INSTANCE.actionsNodeColor()
        Category.CONTROL -> MacrosModule.INSTANCE.controlNodeColor()
        Category.INPUT -> MacrosModule.INSTANCE.inputNodeColor()
        Category.INVENTORY -> MacrosModule.INSTANCE.inventoryNodeColor()
        Category.DISPLAY -> MacrosModule.INSTANCE.displayNodeColor()
        Category.VARIABLES -> MacrosModule.INSTANCE.dataNodeColor()
        Category.FUNCTIONS -> MacrosModule.INSTANCE.reusableNodeColor()
        Category.WORLD -> MacrosModule.INSTANCE.worldNodeColor()
    }
    if (!VisualModule.INSTANCE.themeSurfaces().value()) return custom
    // Keep macro category hues distinct while integrating them with the selected theme.
    return lerpColor(custom, SLIDER_FILL, 0.42f)
}

internal fun ScratchMacroEditorScreen.macroAccentText(fallback: Int): Int =
    if (VisualModule.INSTANCE.themeSurfaces().value()) TEXT_ON_ACCENT else fallback

internal fun ScratchMacroEditorScreen.blockLabel(step: MacroStep): String =
    if (step.disabled()) "[off]  " + baseBlockLabel(step) else baseBlockLabel(step)

/** "weight 2" or "weight from <variable>" for the label above a Random split branch. */
internal fun randomBranchWeightLabel(branch: MacroStep.RandomBranch): String =
    if (branch.weightVariable().isNotEmpty()) "weight from ${branch.weightVariable()}"
    else "weight ${MacroFlowRules.formatNumber(branch.weight())}"

private fun ScratchMacroEditorScreen.baseBlockLabel(step: MacroStep): String {
    if (step is MacroStep.Unknown) return "unknown block  ${step.originalType()}"
    if (step is MacroStep.Command) return "run command  ${step.command()}"
    if (step is MacroStep.Chat) return "send chat  ${step.message()}"
    if (step is MacroStep.Key) return when (step.inputMode()) {
        MacroStep.Key.InputMode.KEYBOARD -> (if (step.hold()) "hold key  " else "press key  ") +
            (if (JavaStringSemantics.isBlank(step.key())) "[capture]" else step.key())
        MacroStep.Key.InputMode.MOUSE -> (if (step.hold()) "hold " else "click ") +
            step.mouseButton().name.lowercase(Locale.ROOT) + " mouse"
        MacroStep.Key.InputMode.HOTBAR -> "select hotbar slot  ${step.hotbarSlot()}"
    }
    if (step is MacroStep.Wait) return "wait  ${step.minMillis()}–${step.maxMillis()} ms"
    if (step is MacroStep.Comment) return "comment  ${step.text()}"
    if (step is MacroStep.StopRun) return "stop this macro run"
    if (step is MacroStep.Scroll) return "scroll ${step.direction().name.lowercase(Locale.ROOT)}  ${step.amount()} step" +
        if (step.amount() == 1) "" else "s"
    if (step is MacroStep.InventoryClick) return when (step.action()) {
        MacroStep.InventoryClick.Action.DROP_ONE -> "drop one"
        MacroStep.InventoryClick.Action.DROP_STACK -> "drop stack"
        MacroStep.InventoryClick.Action.SWAP_HOTBAR -> "swap with hotbar ${step.hotbarSlot()}"
        MacroStep.InventoryClick.Action.CLICK -> "inventory click"
    } + if (step.target() == MacroStep.InventoryClick.Target.SLOT) "  slot ${step.slotId()}"
        else "  ${if (JavaStringSemantics.isBlank(step.name())) "[item name]" else step.name()}"
    if (step is MacroStep.UpdateVariable) return "${step.operation().name.lowercase(Locale.ROOT)} variable  ${liveVariableName(step.name(), step.globalVariableId())}"
    if (step is MacroStep.CloseScreen) return "close current screen"
    if (step is MacroStep.SelectHotbarSlot) return "select hotbar slot  ${step.slot()}"
    if (step is MacroStep.MouseButton) return (if (step.hold()) "hold " else "click ") +
        step.button().name.lowercase(Locale.ROOT) + " mouse"
    if (step is MacroStep.BlockPlayerInput) return "block player input  ${step.durationMillis()} ms"
    if (step is MacroStep.SetView) return "set view  yaw ${"%.1f".format(Locale.ROOT, step.yaw())}  pitch ${"%.1f".format(Locale.ROOT, step.pitch())}"
    if (step is MacroStep.StartBlockPlayerInput) return "start blocking player input"
    if (step is MacroStep.StopBlockPlayerInput) return "stop blocking player input"
    if (step is MacroStep.FunctionCall) {
        val function = MacrosModule.INSTANCE.function(step.functionId())
        return "call function  ${function?.name() ?: "[choose block]"}"
    }
    if (step is MacroStep.MacroCall) {
        val target = MacrosModule.INSTANCE.macro(step.macroId())
        val base = "call macro  ${target?.name() ?: "[choose macro]"}"
        return step.condition()?.let { "$base  if  ${conditionLabel(it)}" } ?: base
    }
    if (step is MacroStep.IfElse) return "if  ${conditionLabel(step.condition())}  then"
    if (step is MacroStep.Repeat) return when (step.mode()) {
        MacroStep.Repeat.Mode.COUNT -> "repeat  ${step.count()}  times"
        MacroStep.Repeat.Mode.FOREVER -> "repeat forever"
        MacroStep.Repeat.Mode.UNTIL -> "repeat until  ${conditionLabel(step.condition())}"
    }
    if (step is MacroStep.RepeatUntil) return "repeat until  ${conditionLabel(step.condition())}"
    if (step is MacroStep.WaitUntil) return "wait until  ${conditionLabel(step.condition())}"
    if (step is MacroStep.Switch) return "switch  ${step.name()}  ·  ${step.cases().size} cases"
    if (step is MacroStep.Log) return "log  ${step.text()}"
    if (step is MacroStep.Break) return "break out of repeat"
    if (step is MacroStep.Continue) return "continue with next pass"
    if (step is MacroStep.Return) return "return from function or macro"
    if (step is MacroStep.ReadValue) return "read ${step.source().name.lowercase(Locale.ROOT).replace('_', ' ')}  into  ${liveVariableName(step.name(), step.globalVariableId())}"
    if (step is MacroStep.LookAtMob) return "look at nearest mob  " +
        listOf(step.mobName(), step.entityType()).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "[any]" }
    if (step is MacroStep.Etherwarp) return "etherwarp  ${step.x()} ${step.y()} ${step.z()}"
    if (step is MacroStep.TypeText) return "type text  ${step.text()}"
    if (step is MacroStep.LookAtBlock) return "look at block  ${step.x()} ${step.y()} ${step.z()}"
    if (step is MacroStep.HotbarItem) return "select hotbar item  ${step.name().ifBlank { "[choose]" }}"
    if (step is MacroStep.RunControl) return when (step.action()) {
        MacroStep.RunControl.Action.START_MACRO -> "start macro  ${MacrosModule.INSTANCE.macro(step.macroId())?.name() ?: "[choose]"}"
        MacroStep.RunControl.Action.STOP_MACRO -> "stop macro  ${MacrosModule.INSTANCE.macro(step.macroId())?.name() ?: "[choose]"}"
        MacroStep.RunControl.Action.STOP_ALL_MACROS -> "stop all macros"
        MacroStep.RunControl.Action.ENABLE_MODULE -> "enable module  ${step.moduleName().ifBlank { "[name]" }}"
        MacroStep.RunControl.Action.DISABLE_MODULE -> "disable module  ${step.moduleName().ifBlank { "[name]" }}"
        MacroStep.RunControl.Action.TOGGLE_MODULE -> "toggle module  ${step.moduleName().ifBlank { "[name]" }}"
    }
    if (step is MacroStep.RandomSplit) return "random split  ·  ${step.branches().size} branches" +
        when (step.mode()) {
            MacroStep.RandomSplit.Mode.SHUFFLE_ALL -> "  ·  shuffled"
            MacroStep.RandomSplit.Mode.PARALLEL -> "  ·  parallel"
            MacroStep.RandomSplit.Mode.TRY_ON_ERROR -> "  ·  try / on error"
            MacroStep.RandomSplit.Mode.PICK_ONE -> ""
        }
    if (step is MacroStep.Title) return "show title  ${step.text()}"
    if (step is MacroStep.Sound) return "play sound  ${step.soundId()}"
    if (step is MacroStep.WorldSwitch) return "switch world  ${step.target().label()}"
    return step.type()
}

internal fun ScratchMacroEditorScreen.drawInlineBlockPreview(graphics: GuiGraphicsExtractor, viewport: GuiRect, head: GuiRect,
    step: MacroStep, blockColor: Int, color: Int) {
    val clip = head.intersection(viewport) ?: return
    graphics.enableScissor(clip.x, clip.y, clip.x + clip.w, clip.y + clip.h)
    try {
        val textY = head.y + (head.h - 8) / 2 + 1
        val preview = inlinePreview(step)
        if (preview == null) {
            graphics.text(font, blockLabel(step), head.x + 9, textY, color)
            return
        }
        var x = head.x + 9
        graphics.text(font, preview.prefix, x, textY, color)
        x += font.width(preview.prefix) + 4
        val chipW = chipWidth(preview)
        val chipY = head.y + (head.h - CHIP_HEIGHT) / 2 + 1
        val value = chipText(preview)
        val edge = blockOutline(blockColor)
        val dark = lerpColor(blockColor, 0xFF000000.toInt(), 0.16f)
        when (preview.kind) {
            ChipKind.VALUE -> {
                roundedRectBordered(graphics, x, chipY, chipW, CHIP_HEIGHT, CHIP_HEIGHT / 2,
                    0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), edge)
                graphics.text(font, value, x + (chipW - font.width(value)) / 2, chipY + 5, PILL_TEXT, false)
            }
            ChipKind.CHOICE -> {
                roundedRectBordered(graphics, x, chipY, chipW, CHIP_HEIGHT, CHIP_HEIGHT / 2, dark, dark, edge)
                graphics.text(font, value, x + 7, chipY + 5, color)
                graphics.text(font, "\u25BE", x + chipW - 12, chipY + 5, color)
            }
            ChipKind.CONDITION -> {
                paintShape(graphics, ScratchBlockShapes.hexagon(chipW, CHIP_HEIGHT), x, chipY, dark, edge)
                graphics.text(font, value, x + (chipW - font.width(value)) / 2, chipY + 5, color)
            }
        }
        x += chipW + 4
        if (!JavaStringSemantics.isBlank(preview.suffix)) graphics.text(font, preview.suffix, x, textY, color)
    } finally {
        graphics.disableScissor()
    }
}

internal fun ScratchMacroEditorScreen.chipText(preview: BlockPreview): String = trim(preview.value, CHIP_TEXT_MAX)

internal fun ScratchMacroEditorScreen.chipWidth(preview: BlockPreview): Int {
    val text = font.width(chipText(preview))
    return when (preview.kind) {
        ChipKind.VALUE -> maxOf(22, text + 12)
        ChipKind.CHOICE -> text + 22
        ChipKind.CONDITION -> maxOf(30, text + 20)
    }
}

internal fun ScratchMacroEditorScreen.previewWidth(preview: BlockPreview): Int =
    font.width(preview.prefix) + 4 + chipWidth(preview) +
        if (JavaStringSemantics.isBlank(preview.suffix)) 0 else 4 + font.width(preview.suffix)

internal fun ScratchMacroEditorScreen.inlinePreview(step: MacroStep): BlockPreview? {
    if (step.disabled()) return null
    if (step is MacroStep.Unknown) return BlockPreview("preserved block", step.originalType(), "stops this run")
    if (step is MacroStep.Command) return BlockPreview("run command", step.command(), "")
    if (step is MacroStep.Chat) return BlockPreview("send chat", step.message(), "")
    if (step is MacroStep.Key) return when (step.inputMode()) {
        MacroStep.Key.InputMode.KEYBOARD -> BlockPreview(if (step.hold()) "hold key" else "press key",
            if (JavaStringSemantics.isBlank(step.key())) "capture" else step.key(), "", ChipKind.CHOICE)
        MacroStep.Key.InputMode.MOUSE -> BlockPreview(if (step.hold()) "hold" else "click",
            step.mouseButton().name.lowercase(Locale.ROOT), "mouse", ChipKind.CHOICE)
        MacroStep.Key.InputMode.HOTBAR -> BlockPreview("select hotbar slot", step.hotbarSlot().toString(), "")
    }
    if (step is MacroStep.Wait) return if (step.mode() == MacroStep.Wait.Mode.CONDITION)
        BlockPreview("wait until", conditionLabel(step.condition()), "", ChipKind.CONDITION)
    else BlockPreview("wait", "${step.minMillis()}–${step.maxMillis()} ms", "")
    if (step is MacroStep.Comment) return BlockPreview("note", step.text(), "")
    if (step is MacroStep.Scroll) return BlockPreview("scroll", step.direction().name.lowercase(Locale.ROOT),
        "${step.amount()} step(s)", ChipKind.CHOICE)
    if (step is MacroStep.InventoryClick) return BlockPreview("inventory click",
        if (step.target() == MacroStep.InventoryClick.Target.SLOT) "slot ${step.slotId()}" else step.name(), "")
    if (step is MacroStep.UpdateVariable) return BlockPreview(step.operation().name.lowercase(Locale.ROOT), liveVariableName(step.name(), step.globalVariableId()),
        if (step.operation() == MacroStep.UpdateVariable.Operation.SET) step.value().value() else step.amount().toString(),
        ChipKind.CHOICE)
    if (step is MacroStep.SelectHotbarSlot) return BlockPreview("select hotbar slot", step.slot().toString(), "")
    if (step is MacroStep.MouseButton) return BlockPreview(if (step.hold()) "hold" else "click",
        step.button().name.lowercase(Locale.ROOT), "mouse", ChipKind.CHOICE)
    if (step is MacroStep.BlockPlayerInput) return BlockPreview("block player input", "${step.durationMillis()} ms", "")
    if (step is MacroStep.SetView) return BlockPreview("set view", "yaw ${"%.0f".format(Locale.ROOT, step.yaw())}",
        "pitch ${"%.0f".format(Locale.ROOT, step.pitch())}")
    if (step is MacroStep.FunctionCall) {
        val function = MacrosModule.INSTANCE.function(step.functionId())
        return BlockPreview("call function", function?.name() ?: "choose", "", ChipKind.CHOICE)
    }
    if (step is MacroStep.MacroCall) {
        val target = MacrosModule.INSTANCE.macro(step.macroId())
        val suffix = step.condition()?.let { "if ${conditionLabel(it)}" } ?: ""
        return BlockPreview("call macro", target?.name() ?: "choose", suffix, ChipKind.CHOICE)
    }
    if (step is MacroStep.IfElse) return BlockPreview("if", conditionLabel(step.condition()), "then", ChipKind.CONDITION)
    if (step is MacroStep.Repeat) return when (step.mode()) {
        MacroStep.Repeat.Mode.COUNT -> BlockPreview("repeat", step.count().toString(), "times")
        MacroStep.Repeat.Mode.FOREVER -> null
        MacroStep.Repeat.Mode.UNTIL -> BlockPreview("repeat until", conditionLabel(step.condition()), "", ChipKind.CONDITION)
    }
    if (step is MacroStep.RepeatUntil) return BlockPreview("repeat until", conditionLabel(step.condition()), "", ChipKind.CONDITION)
    if (step is MacroStep.WaitUntil) return BlockPreview("wait until", conditionLabel(step.condition()), "", ChipKind.CONDITION)
    if (step is MacroStep.Switch) return BlockPreview("switch", step.name(), "", ChipKind.CHOICE)
    if (step is MacroStep.StopRun) return null
    if (step is MacroStep.Title) return BlockPreview("show title", step.text(), "")
    if (step is MacroStep.Sound) return BlockPreview("play sound", step.soundId(), "", ChipKind.CHOICE)
    return null
}

/** A global variable shows its current name, so renaming it never leaves an old name on the canvas. */
internal fun liveVariableName(localName: String, globalId: String?): String =
    if (globalId == null) localName else MacrosModule.INSTANCE.globalVariables().definition(globalId)?.name() ?: localName

internal fun ScratchMacroEditorScreen.blockColor(step: MacroStep): Int {
    if (step is MacroStep.Unknown) return TEXT_ERROR
    if (step is MacroStep.IfElse || step is MacroStep.Repeat || step is MacroStep.RepeatUntil ||
        step is MacroStep.Switch || step is MacroStep.WaitUntil || step is MacroStep.Comment ||
        step is MacroStep.Wait || step is MacroStep.MacroCall || step is MacroStep.RandomSplit ||
        step is MacroStep.Break || step is MacroStep.Continue || step is MacroStep.Return || step is MacroStep.RunControl) return categoryColor(Category.CONTROL)
    if (step is MacroStep.UpdateVariable || step is MacroStep.ReadValue) {
        return categoryColor(Category.VARIABLES)
    }
    if (step is MacroStep.FunctionCall) return categoryColor(Category.FUNCTIONS)
    if (step is MacroStep.WorldSwitch) return categoryColor(Category.WORLD)
    if (step is MacroStep.InventoryClick) {
        return categoryColor(Category.INVENTORY)
    }
    if (step is MacroStep.Title || step is MacroStep.Sound || step is MacroStep.CloseScreen || step is MacroStep.Log) {
        return categoryColor(Category.DISPLAY)
    }
    if (step is MacroStep.Key || step is MacroStep.MouseButton || step is MacroStep.SelectHotbarSlot ||
        step is MacroStep.BlockPlayerInput || step is MacroStep.StartBlockPlayerInput || step is MacroStep.SetView ||
        step is MacroStep.StopBlockPlayerInput || step is MacroStep.Scroll || step is MacroStep.StopRun ||
        step is MacroStep.LookAtMob || step is MacroStep.Etherwarp || step is MacroStep.LookAtBlock || step is MacroStep.HotbarItem || step is MacroStep.TypeText) {
        return categoryColor(Category.INPUT)
    }
    return categoryColor(Category.ACTIONS)
}

internal fun ScratchMacroEditorScreen.regionHatLabel(region: MacroWorldRegion?): String {
    if (region == null || !region.placed()) return "when inside  [area not placed]"
    return "when inside  ${region.shape().name.lowercase(Locale.ROOT)}" +
        if (region.oncePerWorld()) "  · once" else "  · repeat ${region.repeatDelayMillis()}ms"
}

/** The hat line describes the chat match and any manual key binding. */
internal fun ScratchMacroEditorScreen.chatHatLabel(script: MacroScript): String {
    val pattern = if (JavaStringSemantics.isBlank(script.chatPattern())) "…" else script.chatPattern()
    val base = "when chat  ${if (script.chatContains()) "contains" else "matches"}  “$pattern”"
    return if (script.keybind().isBound()) "$base  · ${script.keybind().displayName()}" else base
}

internal fun ScratchMacroEditorScreen.triggerName(trigger: MacroScript.Trigger): String = when (trigger) {
    MacroScript.Trigger.KEY_PRESS -> "Key pressed"
    MacroScript.Trigger.WORLD_REGION -> "World area"
    MacroScript.Trigger.ON_CALL -> "On Call"
    MacroScript.Trigger.CHAT -> "Chat message"
    MacroScript.Trigger.PEST_SPAWNED -> "Pest spawned"
    MacroScript.Trigger.PEST_COOLDOWN_READY -> "Pest cooldown ready"
}

internal fun ScratchMacroEditorScreen.stateColor(state: MacroRunner.RunState): Int = when (state) {
    MacroRunner.RunState.RUNNING -> 0xFF37D997.toInt()
    MacroRunner.RunState.WAITING -> 0xFFFFC55C.toInt()
    MacroRunner.RunState.PAUSED -> 0xFFFF755D.toInt()
    MacroRunner.RunState.FINISHED -> 0xFF8CB7FF.toInt()
    MacroRunner.RunState.IDLE -> 0xFF394653.toInt()
}

internal fun ScratchMacroEditorScreen.stateLabel(state: MacroRunner.RunState): String = when (state) {
    MacroRunner.RunState.RUNNING -> "RUN"
    MacroRunner.RunState.WAITING -> "WAIT"
    MacroRunner.RunState.PAUSED -> "PAUSE"
    MacroRunner.RunState.FINISHED -> "DONE"
    MacroRunner.RunState.IDLE -> "IDLE"
}

internal fun ScratchMacroEditorScreen.isActiveRunState(state: MacroRunner.RunState): Boolean =
    state == MacroRunner.RunState.RUNNING || state == MacroRunner.RunState.WAITING ||
        state == MacroRunner.RunState.PAUSED

internal fun ScratchMacroEditorScreen.conditionLabel(condition: MacroCondition?): String {
    if (condition is MacroCondition.Always) return if (condition.expected()) "always" else "never"
    if (condition is MacroCondition.World) return if (condition.mustBeInWorld()) "in world" else "not in world"
    if (condition is MacroCondition.Screen) return "screen title"
    if (condition is MacroCondition.Slot) return "slot ${condition.slotId()}"
    if (condition is MacroCondition.Item) {
        val itemName = condition.name() ?: ""
        return "item ${if (JavaStringSemantics.isBlank(itemName)) "exists" else itemName}"
    }
    if (condition is MacroCondition.InventoryCount) return "inventory count " +
        "${condition.operator().name.lowercase(Locale.ROOT)} ${condition.threshold()}"
    if (condition is MacroCondition.Chat) {
        val chatText = condition.text() ?: ""
        return "chat ${if (JavaStringSemantics.isBlank(chatText)) "matches" else chatText}"
    }
    if (condition is MacroCondition.Variable) return "variable ${condition.operator().name.lowercase(Locale.ROOT)}"
    if (condition is MacroCondition.Hypixel) return "Hypixel ${condition.field().name.lowercase(Locale.ROOT)}"
    if (condition is MacroCondition.Player) return "player ${condition.field().name.lowercase(Locale.ROOT)}"
    if (condition is MacroCondition.All) return "all (${condition.children().size})"
    if (condition is MacroCondition.Any) return "any (${condition.children().size})"
    if (condition is MacroCondition.Not) return "not"
    return condition?.javaClass?.simpleName?.lowercase(Locale.ROOT) ?: "always"
}

internal fun ScratchMacroEditorScreen.next(value: MacroWorldRegion.Shape): MacroWorldRegion.Shape {
    val values = MacroWorldRegion.Shape.values()
    return values[(value.ordinal + 1) % values.size]
}

internal fun ScratchMacroEditorScreen.next(value: MacroStep.MouseButton.Button): MacroStep.MouseButton.Button {
    val values = MacroStep.MouseButton.Button.values()
    return values[(value.ordinal + 1) % values.size]
}

internal fun ScratchMacroEditorScreen.next(value: MacroStep.Key.InputMode): MacroStep.Key.InputMode {
    val values = MacroStep.Key.InputMode.values()
    return values[(value.ordinal + 1) % values.size]
}

internal fun ScratchMacroEditorScreen.next(value: MacroStep.Repeat.Mode): MacroStep.Repeat.Mode {
    val values = MacroStep.Repeat.Mode.values()
    return values[(value.ordinal + 1) % values.size]
}

internal fun ScratchMacroEditorScreen.next(value: MacroValue.Type): MacroValue.Type {
    val values = MacroValue.Type.values()
    return values[(value.ordinal + 1) % values.size]
}

@Suppress("UNCHECKED_CAST")
internal fun <E : Enum<E>> ScratchMacroEditorScreen.nextEnum(value: E): E {
    val enumClass = value.javaClass.let { if (it.isEnum) it else it.superclass }
    val values = enumClass.enumConstants!!
    return values[(value.ordinal + 1) % values.size] as E
}

internal fun ScratchMacroEditorScreen.trim(value: String?, width: Int): String = GuiTheme.fit(font, value, width)

internal fun ScratchMacroEditorScreen.title(value: String): String {
    val lower = value.lowercase(Locale.ROOT)
    return if (lower.isEmpty()) lower else Character.toUpperCase(lower[0]).toString() + lower.substring(1)
}

internal fun ScratchMacroEditorScreen.safe(value: String?): String = value ?: ""

internal fun ScratchMacroEditorScreen.clamp(value: Int, min: Int, max: Int): Int = maxOf(min, minOf(max, value))

internal fun ScratchMacroEditorScreen.clamp(value: Float, min: Float, max: Float): Float = maxOf(min, minOf(max, value))
