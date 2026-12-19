package geiler.addons.client.macro

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.gui.ClickGuiScreen
import geiler.addons.client.gui.InventoryButtonEditScreen
import geiler.addons.client.gui.InventoryButtonPickerScreen
import geiler.addons.client.gui.InventoryButtonTextScreen
import geiler.addons.client.gui.ScratchMacroEditorScreen
import geiler.addons.client.macro.MacroRunner.ConditionResult
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.Locale
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

internal fun MacroRunner.contextAllowed(context: MacroTriggerContext, screen: Screen?): Boolean {
    if (isTextOrEditorScreen(screen)) return false
    val world = screen == null
    val container = screen is AbstractContainerScreen<*>
    return when (context) {
        MacroTriggerContext.WORLD_ONLY -> world
        MacroTriggerContext.CONTAINER_ONLY -> container
        MacroTriggerContext.WORLD_AND_CONTAINER -> world || container
        MacroTriggerContext.ANY_NON_TEXT_SCREEN -> true
    }
}

internal fun MacroRunner.isTextOrEditorScreen(screen: Screen?): Boolean = screen is ChatScreen || screen is ClickGuiScreen || screen is geiler.addons.client.gui.ClickGuiClassicScreen ||
    screen is ScratchMacroEditorScreen || screen is InventoryButtonPickerScreen || screen is InventoryButtonEditScreen ||
    screen is InventoryButtonTextScreen || geiler.addons.client.gui.TextInputFocus.active(screen)

internal fun MacroRunner.message(minecraft: Minecraft?, text: String?) {
    if (minecraft != null && minecraft.gui != null && text != null) {
        minecraft.gui.hud.chat.addClientSystemMessage(Component.literal("[Macros] $text"))
    }
}

internal fun MacroRunner.log(macro: MacroDefinition?, text: String?) {
    if (macro == null || text == null) return
    writeRuntimeDiagnostic(Minecraft.getInstance(), "macroId=${macro.id()} $text")
}

/** Remembers a refused chat trigger so the replay key can start exactly that stack later. */
internal fun MacroRunner.blockChatTrigger(macro: MacroDefinition, script: MacroScript, reason: String,
    nowNanos: Long, minecraft: Minecraft) {
    lastBlockedChatTrigger = MacroChatTrigger.Blocked(macro.id(), script.id(), reason, nowNanos)
    log(macro, "CHAT_TRIGGER blocked contains=${script.chatContains()} patternLength=" +
        (script.chatPattern()?.length ?: 0) + " reason=$reason")
}

internal fun MacroRunner.chatDebug(minecraft: Minecraft, text: String) = writeRuntimeDiagnostic(minecraft, text)

internal fun MacroRunner.writeRuntimeDiagnostic(minecraft: Minecraft?, text: String?) {
    val bucket = System.nanoTime() / DIAGNOSTIC_BUCKET_NANOS
    if (bucket != diagnosticBucket) {
        diagnosticBucket = bucket
        diagnosticsInBucket = 0
        val suppressed = suppressedDiagnostics
        suppressedDiagnostics = 0
        if (suppressed > 0) {
            writeRuntimeDiagnosticLine(minecraft, "SUPPRESSED events=$suppressed")
            diagnosticsInBucket++
        }
    }
    if (diagnosticsInBucket >= MAX_RUNTIME_DIAGNOSTICS_PER_BUCKET) {
        suppressedDiagnostics++
        return
    }
    writeRuntimeDiagnosticLine(minecraft, text)
    diagnosticsInBucket++
}

internal fun MacroRunner.writeRuntimeDiagnosticLine(minecraft: Minecraft?, text: String?) {
    if (text == null) return
    var line = text.replace('\r', ' ').replace('\n', ' ')
    if (line.length > 320) line = line.substring(0, 317) + "…"
    GeilerAddonsLog.write(Category.MISCELLANEOUS, "Macros", tickOf(minecraft), line)
}

internal fun MacroRunner.logRuntimeStatus(minecraft: Minecraft?) {
    if (minecraft == null || minecraft.level == null) return
    val tick = tickOf(minecraft)
    if (lastStatusTick != Long.MIN_VALUE && tick >= lastStatusTick && tick - lastStatusTick < 100) return
    lastStatusTick = tick
    val enabledMacros = MacrosModule.INSTANCE.macros().count { it.enabled() }
    var waitingRuns = 0
    var pausedRuns = 0
    for (run in activeRuns) {
        if (run.isPaused()) pausedRuns++ else if (run.isWaiting()) waitingRuns++
    }
    writeRuntimeDiagnostic(minecraft, "STATUS macros=${MacrosModule.INSTANCE.macros().size} enabledMacros=$enabledMacros " +
        "activeRuns=${activeRuns.size} waitingRuns=$waitingRuns pausedRuns=$pausedRuns chatHistory=${chatHistory.size}")
}

/** Records chat this client just sent, so its echo cannot retrigger the stack that sent it. */
internal fun MacroRunner.rememberSentChat(value: String) {
    val now = System.nanoTime()
    val updated = ArrayList(sentChatLines)
    updated.add(MacroChatTrigger.SentLine(value, now))
    sentChatLines = MacroChatTrigger.pruneSent(updated, now)
}

internal fun MacroRunner.tickOf(minecraft: Minecraft?): Long {
    val level = minecraft?.level ?: return 0
    return level.gameTime
}

internal fun MacroRunner.parseKey(value: String?): InputConstants.Key {
    if (JavaStringSemantics.isBlank(value)) return InputConstants.UNKNOWN
    return try {
        val trimmedValue = JavaStringSemantics.trimOrNull(value)!!
        var key: InputConstants.Key? = InputConstants.getKey(trimmedValue)
        if (key == null || key == InputConstants.UNKNOWN) {
            val shorthand = trimmedValue.lowercase(Locale.ROOT)
            if (shorthand.length == 1 || !shorthand.contains('.')) key = InputConstants.getKey("key.keyboard.$shorthand")
        }
        key ?: InputConstants.UNKNOWN
    } catch (_: RuntimeException) {
        InputConstants.UNKNOWN
    }
}

/** A global variable by stable id or, failing that, by name (so `${global:Counter}` works without knowing the id). */
internal fun MacroRunner.globalByIdOrName(key: String): Any? {
    val store = MacrosModule.INSTANCE.globalVariables()
    if (store.definition(key) != null) return store.value(key)
    val definition = store.definitions().firstOrNull { it.name().equals(key, ignoreCase = true) } ?: return null
    return store.value(definition.id())
}

/** Text of a variable value: numbers show without a trailing ".0". */
internal fun formatVariableValue(value: Any?): String = if (value is Number) MacroFlowRules.formatNumber(value.toDouble()) else value.toString()

/** Expands `${name}` and `${global:name}`; [onMissing] hears each name that has no value (it is then left as written). */
internal fun MacroRunner.expandVariables(source: String?, variables: Map<String, Any?>?,
    onMissing: ((String) -> Unit)? = null): String {
    if (source.isNullOrEmpty()) return source ?: ""
    val result = StringBuilder(minOf(MacroFlowRules.MAX_CHAT_LENGTH, source.length + 32))
    var index = 0
    while (index < source.length && result.length < MacroFlowRules.MAX_CHAT_LENGTH) {
        if (source[index] == '$' && index + 1 < source.length && source[index + 1] == '{') {
            val end = source.indexOf('}', index + 2)
            if (end > index + 2) {
                val name = source.substring(index + 2, end)
                val value = if (name.startsWith("global:")) globalByIdOrName(name.substring("global:".length)) else variables?.get(name)
                if (value == null) onMissing?.invoke(name)
                result.append(if (value == null) source.substring(index, end + 1) else formatVariableValue(value))
                index = end + 1
                continue
            }
        }
        result.append(source[index++])
    }
    // A variable is appended whole, so the result can pass the protocol limit; cut it without splitting a pair.
    var end = minOf(result.length, MacroFlowRules.MAX_CHAT_LENGTH)
    if (end < result.length && Character.isHighSurrogate(result[end - 1])) end--
    return result.substring(0, end)
}

internal fun MacroRunner.itemMatches(stack: ItemStack?, wanted: String?, contains: Boolean): Boolean {
    if (stack == null || stack.isEmpty) return false
    val actual = ChatText.stripForMatch(geiler.addons.client.utility.SkyblockItems.realName(stack))
    val needle = ChatText.stripForMatch(wanted ?: "")
    return MacroFlowRules.itemNameMatchesAny(actual, needle, contains)
}

internal fun MacroRunner.condition(condition: MacroCondition?, minecraft: Minecraft, minimumChatSequence: Long): ConditionResult =
    condition(condition, minecraft, minimumChatSequence, emptyMap())

internal fun MacroRunner.condition(condition: MacroCondition?, minecraft: Minecraft, minimumChatSequence: Long,
    variables: Map<String, Any?>?): ConditionResult =
    condition(condition, minecraft, minimumChatSequence, variables, false)

internal fun MacroRunner.condition(condition: MacroCondition?, minecraft: Minecraft, minimumChatSequence: Long,
    variables: Map<String, Any?>?, matchAnyChatSinceSequence: Boolean): ConditionResult {
    when (condition) {
        null -> return ConditionResult.TRUE
        is MacroCondition.Always -> return ConditionResult.of(condition.expected())
        is MacroCondition.World -> return ConditionResult.of((minecraft.level != null && minecraft.player != null) == condition.mustBeInWorld())
        is MacroCondition.Screen -> {
            val open = minecraft.gui.screen() != null
            val screenTitle = condition.title()
            if (open != condition.mustBeOpen()) return ConditionResult.FALSE
            if (!open || JavaStringSemantics.isBlank(screenTitle)) return ConditionResult.TRUE
            val title = ChatText.stripForMatch(minecraft.gui.screen()!!.title.string).lowercase(Locale.ROOT)
            val wanted = ChatText.stripForMatch(screenTitle ?: "").lowercase(Locale.ROOT)
            return ConditionResult.of(if (condition.contains()) title.contains(wanted) else title == wanted)
        }
        is MacroCondition.Slot -> {
            val slot = findSlot(minecraft.gui.screen(), condition.slotId())
            val exists = slot != null && (!condition.requireItem() || !slot.item.isEmpty)
            return ConditionResult.of(exists == condition.mustExist())
        }
        is MacroCondition.Item -> {
            val found = hasItem(minecraft, condition.name(), condition.contains(), condition.scope())
            return ConditionResult.of(condition.matches(found))
        }
        is MacroCondition.InventoryCount -> {
            if (minecraft.player == null) return ConditionResult.UNKNOWN
            val actual = MacroCarriedInventory.count(minecraft, condition.skyBlockItemId(), condition.vanillaItemId())
            return ConditionResult.of(compareNumeric(actual.toDouble(), condition.threshold().toDouble(), condition.operator()))
        }
        is MacroCondition.Chat -> {
            val wanted = ChatText.stripForMatch(condition.text() ?: "").lowercase(Locale.ROOT)
            if (wanted.isEmpty()) return ConditionResult.FALSE
            if (matchAnyChatSinceSequence) {
                for (line in chatHistory) {
                    if (line.sequence <= minimumChatSequence) continue
                    val actual = line.text.lowercase(Locale.ROOT)
                    if (if (condition.contains()) actual.contains(wanted) else actual == wanted) return ConditionResult.TRUE
                }
                return ConditionResult.FALSE
            }
            if (lastChatSequence <= minimumChatSequence) return ConditionResult.FALSE
            val actual = lastChat.lowercase(Locale.ROOT)
            return ConditionResult.of(if (condition.contains()) actual.contains(wanted) else actual == wanted)
        }
        is MacroCondition.Variable -> {
            val globals = MacrosModule.INSTANCE.globalVariables()
            val leftValue: Any? = if (condition.comparesGlobal()) globals.value(condition.globalVariableId()) else variables?.get(condition.name())
            val right = resolveValue(condition.value(), variables, globals, minecraft)
            val left = leftValue ?: MacroValue.defaultValue(condition.value().type())
            val comparison = MacroFlowRules.compareValues(left, right)
            return ConditionResult.of(when (condition.operator()) {
                MacroCondition.Variable.Operator.EQUALS -> comparison == 0
                MacroCondition.Variable.Operator.NOT_EQUALS -> comparison != 0
                MacroCondition.Variable.Operator.GREATER_THAN -> comparison > 0
                MacroCondition.Variable.Operator.GREATER_OR_EQUAL -> comparison >= 0
                MacroCondition.Variable.Operator.LESS_THAN -> comparison < 0
                MacroCondition.Variable.Operator.LESS_OR_EQUAL -> comparison <= 0
                MacroCondition.Variable.Operator.CONTAINS ->
                    left.toString().lowercase(Locale.ROOT).contains(right.toString().lowercase(Locale.ROOT))
                MacroCondition.Variable.Operator.STARTS_WITH ->
                    left.toString().lowercase(Locale.ROOT).startsWith(right.toString().lowercase(Locale.ROOT))
            })
        }
        is MacroCondition.Hypixel -> {
            val value = HypixelConditionData.read(condition, minecraft)
            if (!value.available) return ConditionResult.UNKNOWN
            return compareHypixel(condition, value.value)
        }
        is MacroCondition.Player -> {
            val matched = PlayerConditionData.evaluate(condition, minecraft) ?: return ConditionResult.UNKNOWN
            return ConditionResult.of(matched)
        }
        is MacroCondition.All -> {
            var unknown = false
            for (child in condition.children()) {
                val result = condition(child, minecraft, minimumChatSequence, variables, matchAnyChatSinceSequence)
                if (result == ConditionResult.FALSE) return ConditionResult.FALSE
                if (result == ConditionResult.UNKNOWN) unknown = true
            }
            return if (unknown) ConditionResult.UNKNOWN else ConditionResult.TRUE
        }
        is MacroCondition.Any -> {
            var unknown = false
            for (child in condition.children()) {
                val result = condition(child, minecraft, minimumChatSequence, variables, matchAnyChatSinceSequence)
                if (result == ConditionResult.TRUE) return ConditionResult.TRUE
                if (result == ConditionResult.UNKNOWN) unknown = true
            }
            return if (unknown) ConditionResult.UNKNOWN else ConditionResult.FALSE
        }
        is MacroCondition.Not -> return condition(condition.child(), minecraft, minimumChatSequence,
            variables, matchAnyChatSinceSequence).not()
    }
}

internal fun MacroRunner.compareHypixel(condition: MacroCondition.Hypixel, actual: Any?): ConditionResult {
    val expected = JavaStringSemantics.trimOrNull(condition.expected())!!
    val comparison: Int
    when (actual) {
        is Number -> comparison = try { java.lang.Double.compare(actual.toDouble(), expected.toDouble()) }
            catch (_: NumberFormatException) { return ConditionResult.UNKNOWN }
        is Boolean -> {
            if (!expected.equals("true", true) && !expected.equals("false", true)) return ConditionResult.UNKNOWN
            comparison = java.lang.Boolean.compare(actual, expected.toBoolean())
        }
        else -> {
            val value = actual.toString()
            comparison = value.compareTo(expected, ignoreCase = true)
            if (condition.operator() == MacroCondition.Hypixel.Operator.CONTAINS) {
                return ConditionResult.of(value.lowercase(Locale.ROOT).contains(expected.lowercase(Locale.ROOT)))
            }
        }
    }
    return ConditionResult.of(when (condition.operator()) {
        MacroCondition.Hypixel.Operator.EQUALS -> comparison == 0
        MacroCondition.Hypixel.Operator.NOT_EQUALS -> comparison != 0
        MacroCondition.Hypixel.Operator.GREATER_THAN -> comparison > 0
        MacroCondition.Hypixel.Operator.GREATER_OR_EQUAL -> comparison >= 0
        MacroCondition.Hypixel.Operator.LESS_THAN -> comparison < 0
        MacroCondition.Hypixel.Operator.LESS_OR_EQUAL -> comparison <= 0
        MacroCondition.Hypixel.Operator.CONTAINS -> false
    })
}

internal fun MacroRunner.switchCaseMatches(value: Any?, caseValue: String?): Boolean {
    val expectedText = caseValue ?: ""
    if (value is Number) {
        return try {
            val actual = value.toDouble()
            val expected = JavaStringSemantics.trimOrNull(expectedText)!!.toDouble()
            actual.isFinite() && expected.isFinite() && actual == expected
        } catch (_: NumberFormatException) { false }
    }
    return (value?.toString() ?: "") == expectedText
}

internal fun MacroRunner.compareNumeric(left: Double, right: Double, operator: MacroCondition.Variable.Operator): Boolean {
    val comparison = java.lang.Double.compare(left, right)
    return when (operator) {
        MacroCondition.Variable.Operator.EQUALS -> comparison == 0
        MacroCondition.Variable.Operator.NOT_EQUALS -> comparison != 0
        MacroCondition.Variable.Operator.GREATER_THAN -> comparison > 0
        MacroCondition.Variable.Operator.GREATER_OR_EQUAL -> comparison >= 0
        MacroCondition.Variable.Operator.LESS_THAN -> comparison < 0
        MacroCondition.Variable.Operator.LESS_OR_EQUAL -> comparison <= 0
        // Text-only operators have no meaning for a number; the inventory count picker never offers them.
        MacroCondition.Variable.Operator.CONTAINS, MacroCondition.Variable.Operator.STARTS_WITH -> false
    }
}

internal fun MacroRunner.resolveValue(value: MacroValue?, variables: Map<String, Any?>?,
    globals: MacroVariableStore?, minecraft: Minecraft): Any? {
    if (value != null && value.type() == MacroValue.Type.ITEM_COUNT && !value.variableReference()) {
        return MacroCarriedInventory.count(minecraft, value.skyblockItemId(), value.vanillaItemId()).toDouble()
    }
    return value?.resolve(variables, globals) ?: MacroValue.defaultValue(MacroValue.Type.TEXT)
}

internal fun MacroRunner.findSlot(screen: Screen?, slotId: Int): Slot? {
    if (screen !is AbstractContainerScreen<*>) return null
    for (slot in screen.menu.slots) if (slot.index == slotId) return slot
    return null
}

internal fun MacroRunner.findItem(minecraft: Minecraft, name: String?, contains: Boolean, scope: String?, occurrence: Int): Slot? {
    val screen = minecraft.gui.screen()
    if (screen !is AbstractContainerScreen<*>) return null
    val playerInventory = minecraft.player?.inventory
    val searchScope = MacroCondition.ItemScope.fromSerialized(scope, MacroCondition.ItemScope.CONTAINER_AND_PLAYER)
    var found = 0
    for (slot in screen.menu.slots) {
        val playerSlot = playerInventory != null && slot.container === playerInventory
        if (searchScope?.includesPlayerSlot(playerSlot) != true || !itemMatches(slot.item, name, contains)) continue
        if (found++ == maxOf(0, occurrence)) return slot
    }
    return null
}

internal fun MacroRunner.hasItem(minecraft: Minecraft?, name: String?, contains: Boolean, scope: MacroCondition.ItemScope?): Boolean {
    if (minecraft == null || scope == null) return false
    val playerInventory: Inventory? = minecraft.player?.inventory
    if (scope != MacroCondition.ItemScope.CONTAINER && playerInventory != null) {
        for (slot in 0 until playerInventory.containerSize) if (itemMatches(playerInventory.getItem(slot), name, contains)) return true
    }
    val screen = minecraft.gui.screen()
    if (scope == MacroCondition.ItemScope.PLAYER_INVENTORY || screen !is AbstractContainerScreen<*>) return false
    for (slot in screen.menu.slots) {
        if (playerInventory != null && slot.container === playerInventory) continue
        if (itemMatches(slot.item, name, contains)) return true
    }
    return false
}

internal fun MacroRunner.delay(min: Int, max: Int): Int = MacroFlowRules.randomDelay(min, max, RANDOM)
