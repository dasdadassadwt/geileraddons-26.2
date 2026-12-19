package geiler.addons.client.macro

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.macro.MacroRunner.MacroScriptOwner
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.MacrosModule
import java.util.ArrayList
import net.minecraft.client.Minecraft

/** Keyboard and mouse hotkeys share these rules: a matching script starts unless a module owns the same key. */
internal fun MacroRunner.handleHotkey(
    minecraft: Minecraft?, action: Int,
    scriptMatches: (MacroScript) -> Boolean, moduleMatches: (geiler.addons.client.module.Module) -> Boolean,
): Boolean {
    if (action != InputConstants.PRESS || minecraft == null || minecraft.level == null || minecraft.player == null ||
        !MacrosModule.INSTANCE.isActive()) return false
    if (isTextOrEditorScreen(minecraft.gui.screen())) return false
    val matches = ArrayList<MacroScriptOwner>()
    var stopped = false
    for (macro in MacrosModule.INSTANCE.macros()) {
        if (!macro.enabled() || !contextAllowed(macro.triggerContext(), minecraft.gui.screen()) ||
            !macro.allowsIsland(HypixelModApi.currentIsland())) continue
        for (script in macro.scripts()) {
            val hotkeyed = script.trigger() == MacroScript.Trigger.KEY_PRESS || script.trigger() == MacroScript.Trigger.CHAT
            if (!hotkeyed || !scriptMatches(script)) continue
            if (!isScriptRunning(script.id())) matches.add(MacroScriptOwner(macro, script))
            else if (script.trigger() == MacroScript.Trigger.KEY_PRESS && MacrosModule.INSTANCE.stopOnRepress()) {
                // The same hotkey pressed while its stack runs ends that stack (opt-in setting).
                for (run in java.util.List.copyOf(activeRuns)) if (run.isExecutingScript(script.id())) {
                    finishRun(run, "hotkey pressed again", false)
                    stopped = true
                }
            }
        }
    }
    if (matches.isEmpty()) return stopped
    for (module in ModuleManager.modules()) if (module.showsKeybindControl() && moduleMatches(module)) {
        message(minecraft, "Macro hotkey conflicts with module '" + module.name() + "'; nothing started.")
        return true
    }
    for (owner in matches) start(owner.macro, owner.script)
    return true
}

/** Starts every chat-triggered stack whose pattern matches a received line. */
internal fun MacroRunner.tickChatTriggers(normalized: String) {
    val minecraft = Minecraft.getInstance()
    val now = System.nanoTime()
    sentChatLines = MacroChatTrigger.pruneSent(sentChatLines, now)
    if (minecraft.level == null || minecraft.player == null || !MacrosModule.INSTANCE.isActive()) return
    if (MacroChatTrigger.isOwnEcho(normalized, sentChatLines, now)) {
        chatDebug(minecraft, "a chat trigger ignored this macro's own sent line")
        return
    }
    val island = HypixelModApi.currentIsland()
    val typing = isTextOrEditorScreen(minecraft.gui.screen())
    val heldBack = if (typing && !GeneralModule.INSTANCE.chatTriggersInTextScreens().value())
        "a text or editor screen is open" else null
    for (macro in MacrosModule.INSTANCE.macros()) {
        if (!macro.enabled() || !macro.allowsIsland(island)) continue
        for (script in macro.scripts()) {
            if (script.trigger() != MacroScript.Trigger.CHAT ||
                !MacroChatTrigger.matches(script.chatPattern(), script.chatContains(), normalized)) continue
            if (heldBack != null) {
                blockChatTrigger(macro, script, heldBack, now, minecraft)
                continue
            }
            if (isScriptRunning(script.id())) {
                blockChatTrigger(macro, script, "that stack is already running", now, minecraft)
                continue
            }
            val lastStart = chatTriggerStarts.getOrDefault(script.id(), 0L)
            if (!MacroChatTrigger.cooldownElapsed(lastStart, now, script.chatCooldownMillis())) {
                blockChatTrigger(macro, script, "its repeat delay has not elapsed", now, minecraft)
                continue
            }
            if (!start(macro, script)) {
                blockChatTrigger(macro, script, "the macro runner refused the start", now, minecraft)
                continue
            }
            chatTriggerStarts[script.id()] = System.nanoTime()
        }
    }
}
