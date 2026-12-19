package geiler.addons.client.macro

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.gui.ClickGuiScreen
import geiler.addons.client.gui.InventoryButtonPickerScreen
import geiler.addons.client.gui.InventoryButtonTextScreen
import geiler.addons.client.gui.ScratchMacroEditorScreen
import geiler.addons.client.hud.MacroTitleOverlay
import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.macros.killer.MobIds
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.macros.navigation.TeleportEngine
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.InventoryButtonRules
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.MouseButtonInfo
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.ArrayList
import org.lwjgl.glfw.GLFW
import java.util.Deque
import java.util.HashMap
import java.util.HashSet
import java.util.IdentityHashMap
import java.util.Locale
import java.util.SplittableRandom

/** Client-thread workflow executor for the Macros module. */
object MacroRunner {
    internal const val FAILURE_TIMEOUT_NANOS = 5_000_000_000L
    internal const val MAX_STRUCTURAL_STEPS = 32
    internal const val MAX_CHAT_HISTORY = 128
    internal const val MAX_RUNTIME_DIAGNOSTICS_PER_BUCKET = 16
    internal const val DIAGNOSTIC_BUCKET_NANOS = 50_000_000L
    internal val RANDOM = SplittableRandom()
    /** Shortest gap between two chat lines sent by macros, so a loop of Send message blocks cannot flood the server. */
    internal const val CHAT_MIN_GAP_NANOS = 250_000_000L
    /** A World Switch to the island you are on waits this long after a sent command, in case it started a transfer. */
    internal const val WORLD_SWITCH_GRACE_NANOS = 2_000_000_000L
    internal var lastMacroChatNanos = 0L
    internal var lastChat = ""
    internal var chatSequence = 0L
    internal var lastChatSequence = 0L
    internal val chatHistory: Deque<ChatLine> = ArrayDeque()
    internal var lastLevel: Level? = null
    internal val activeRuns: MutableList<Run> = ArrayList()
    internal val inputBlockOwners: MutableSet<Run> = HashSet()
    internal val heldKeyOwners: MutableMap<Int, MutableSet<Run>> = HashMap()
    internal val worldTriggerStates: MutableMap<String, WorldTriggerState> = HashMap()
    internal val chatTriggerStarts: MutableMap<String, Long> = HashMap()
    /** Chat this client sent from a macro recently enough that its echo could still arrive. */
    internal var sentChatLines: List<MacroChatTrigger.SentLine> = java.util.List.of<MacroChatTrigger.SentLine>()
    /** The last chat-triggered stack that matched a line but could not start. */
    internal var lastBlockedChatTrigger: MacroChatTrigger.Blocked? = null
    internal val finishedScripts: MutableMap<String, Long> = HashMap()
    internal var triggerWorldKey = ""
    internal var triggerLevel: Level? = null
    internal var applyingSyntheticInput = false
    internal var diagnosticBucket = Long.MIN_VALUE
    internal var diagnosticsInBucket = 0
    internal var suppressedDiagnostics = 0L
    internal var lastStatusTick = Long.MIN_VALUE
    internal const val MAX_ACTIVE_RUNS = 64
    internal const val MAX_CALL_DEPTH = 16
    /** The base reach of an Etherwarp item, for the landing trim line of the shared teleport engine. */
    internal const val ETHERWARP_BASE_REACH = 61.0
    /** A Set View step ends once the view is this close (degrees) to the wanted angles. */
    internal const val VIEW_AIMED_DEGREES = 0.5
    /** One shared control: a LookControl registers with the frame pump for the life of the game. */
    internal val viewLook by lazy { LookControl() }
    /** The run whose Set View steers [viewLook]; the newest Set View takes over and only the owner releases it. */
    internal var viewOwner: Any? = null

    internal enum class ConditionResult {
        TRUE, FALSE, UNKNOWN;

        fun not(): ConditionResult = if (this == TRUE) FALSE else if (this == FALSE) TRUE else UNKNOWN

        companion object {
            fun of(value: Boolean): ConditionResult = if (value) TRUE else FALSE
        }
    }

    @JvmStatic
    fun isRunning(): Boolean = activeRuns.isNotEmpty()

    /** Runs a Dungeon Guide link through the target macro's On Call stack when idle. */
    @JvmStatic
    fun triggerGuideMacro(macroId: Int): Boolean {
        val minecraft: Minecraft? = Minecraft.getInstance()
        if (activeRuns.isNotEmpty() || minecraft == null || minecraft.level == null || minecraft.player == null ||
            !MacrosModule.INSTANCE.isActive()) return false
        val macro = MacrosModule.INSTANCE.macro(macroId) ?: return false
        if (!macro.enabled() || !macro.allowsIsland(HypixelModApi.currentIsland())) return false
        for (script in macro.scripts()) if (script.trigger() == MacroScript.Trigger.ON_CALL) return start(macro, script)
        return false
    }

    /** Starts matching Garden event stacks once for a signal emitted by the Garden feature modules. */
    @JvmStatic
    fun triggerExternalEvent(eventTrigger: MacroScript.Trigger?): Int {
        if (eventTrigger != MacroScript.Trigger.PEST_SPAWNED &&
            eventTrigger != MacroScript.Trigger.PEST_COOLDOWN_READY) return 0
        val minecraft: Minecraft? = Minecraft.getInstance()
        if (minecraft == null) return 0
        if (!minecraft.isSameThread()) {
            minecraft.execute { triggerExternalEvent(eventTrigger) }
            return 0
        }
        if (minecraft.level == null || minecraft.player == null || !HypixelModApi.onGarden() ||
            !MacrosModule.INSTANCE.isActive()) return 0
        val island = HypixelModApi.currentIsland()
        var started = 0
        for (macro in MacrosModule.INSTANCE.macros()) {
            if (!macro.enabled() || !macro.allowsIsland(island)) continue
            for (script in macro.scripts()) {
                if (script.trigger() != eventTrigger || isScriptRunning(script.id())) continue
                if (start(macro, script)) started++
            }
        }
        return started
    }

    /** Ends every running macro stack and releases what they held. Returns how many were running. */
    @JvmStatic
    fun stopAll(reason: String): Int {
        val runs = java.util.List.copyOf(activeRuns)
        for (run in runs) finishRun(run, reason, false)
        return runs.size
    }

    /** Whether any stack of [macro] is running now (the editor stops it when its blocks are edited). */
    @JvmStatic
    fun isMacroRunning(macro: MacroDefinition?): Boolean = macro != null && activeRuns.any { it.macro === macro }

    /** The local variables of the innermost running frame of this event stack, for the editor's live view. */
    @JvmStatic
    fun liveVariables(scriptId: String?): Map<String, Any?> {
        if (scriptId == null) return emptyMap()
        for (run in activeRuns) if (run.isExecutingScript(scriptId)) return run.liveVariables()
        return emptyMap()
    }

    /** Lets every dry run that is stepping block by block run its next block. */
    @JvmStatic
    fun stepDryRuns(): Int {
        var released = 0
        for (run in activeRuns) if (run.dryRun && run.stepMode) {
            run.releaseStep()
            released++
        }
        return released
    }

    /** Supplies held macro keys to vanilla input polling while a workflow owns the hold. */
    @JvmStatic
    fun isSyntheticKeyDown(keyCode: Int): Boolean {
        val now = System.nanoTime()
        for (run in activeRuns) if (run.isSyntheticKeyDown(keyCode, now)) return true
        return false
    }

    @JvmStatic fun isPlayerInputBlocked(): Boolean = inputBlockOwners.isNotEmpty()
    @JvmStatic fun isApplyingSyntheticInput(): Boolean = applyingSyntheticInput

    @JvmStatic
    fun isScriptRunning(scriptId: String?): Boolean {
        if (scriptId == null) return false
        for (run in activeRuns) if (run.isExecutingScript(scriptId)) return true
        return false
    }

    enum class RunState { IDLE, RUNNING, WAITING, PAUSED, FINISHED }

    @JvmStatic
    fun scriptState(scriptId: String?): RunState {
        if (scriptId == null) return RunState.IDLE
        for (run in activeRuns) if (run.isExecutingScript(scriptId)) {
            if (run.isPaused()) return RunState.PAUSED
            return if (run.isWaiting()) RunState.WAITING else RunState.RUNNING
        }
        val finished = finishedScripts[scriptId]
        return if (finished != null && System.nanoTime() - finished < 1_500_000_000L) RunState.FINISHED else RunState.IDLE
    }

    @JvmStatic
    fun pausedReason(scriptId: String?): String {
        if (scriptId == null) return ""
        for (run in activeRuns) if (run.isExecutingScript(scriptId) && run.isPaused()) return run.pausedReason()
        return ""
    }

    /** Resumes only after the exact unsupported node that paused the run has been removed or replaced. */
    @JvmStatic
    fun resumePausedScript(scriptId: String?): Boolean {
        if (scriptId == null) return false
        for (run in activeRuns) if (run.isExecutingScript(scriptId) && run.isPaused()) return run.resumeAfterUnknownResolution()
        return false
    }

    @JvmStatic
    fun wasPausedUnknownStepResolved(activeSteps: List<MacroStep>?, pausedStep: MacroStep.Unknown?): Boolean {
        if (pausedStep == null || activeSteps == null) return false
        for (candidate in activeSteps) if (candidate === pausedStep) return false
        return true
    }

    @JvmStatic
    fun activeStep(scriptId: String?): MacroStep? {
        if (scriptId == null) return null
        for (run in activeRuns) if (run.isExecutingScript(scriptId)) return run.activeStepFor(scriptId)
        return null
    }

    /** Invoked on the client thread before Minecraft forwards a raw key event. */
    @JvmStatic
    fun handleKeyEvent(minecraft: Minecraft?, action: Int, event: KeyEvent?): Boolean =
        event != null && handleHotkey(minecraft, action, { it.keybind().matches(event) }, { it.keybind().matches(event) })

    /** Mouse hotkeys share the keyboard trigger rules and can use every GLFW mouse button. */
    @JvmStatic
    fun handleMouseButtonEvent(minecraft: Minecraft?, action: Int, event: MouseButtonInfo?): Boolean =
        event != null && handleHotkey(minecraft, action,
            { it.keybind().matchesMouse(event.button(), event.modifiers()) },
            { it.keybind().matchesMouse(event.button(), event.modifiers()) })

    @JvmStatic
    fun tick() {
        val minecraft = Minecraft.getInstance()
        if (lastLevel !== minecraft.level) {
            if (lastLevel != null && minecraft.level != null) {
                for (run in java.util.List.copyOf(activeRuns)) run.markLevelChanged()
            }
            lastLevel = minecraft.level
            lastChat = ""
            lastChatSequence = chatSequence
            chatHistory.clear()
            // Repeat delays belong to the world they started in; a fresh session is not still cooling down.
            chatTriggerStarts.clear()
        }
        for (run in java.util.List.copyOf(activeRuns)) {
            // Another run's Stop block may have ended this one earlier in the same pass.
            if (!activeRuns.contains(run)) continue
            val disabledMacroId = run.disabledMacroId()
            if (disabledMacroId != null) {
                finishRun(run, "macro $disabledMacroId disabled", false)
                continue
            }
            if (MacroFlowRules.contextEnded(MacrosModule.INSTANCE.isActive(), minecraft.level != null,
                    minecraft.player != null, run.waitingForWorldSwitch())) {
                finishRun(run, "context ended", false)
                continue
            }
            val currentIsland = HypixelModApi.currentIsland()
            if (MacroFlowRules.runEndsOnIsland(run.macro.allowsIsland(currentIsland), run.crossedWorld(),
                    run.waitingForWorldSwitch(), currentIsland)) {
                finishRun(run, "context no longer allowed", false)
                continue
            }
            run.tick(minecraft)
        }
        tickWorldTriggers(minecraft)
        finishedScripts.entries.removeIf { System.nanoTime() - it.value > 2_000_000_000L }
        sentChatLines = MacroChatTrigger.pruneSent(sentChatLines, System.nanoTime())
        logRuntimeStatus(minecraft)
    }

    @JvmStatic
    fun onChatMessage(content: String?) {
        if (content == null) return
        val normalized = ChatText.stripForMatch(content)
        lastChatSequence = ++chatSequence
        lastChat = if (normalized.length > MacroFlowRules.MAX_CHAT_LENGTH) normalized.substring(normalized.length - MacroFlowRules.MAX_CHAT_LENGTH) else normalized
        chatHistory.addLast(ChatLine(lastChatSequence, lastChat))
        while (chatHistory.size > MAX_CHAT_HISTORY) chatHistory.removeFirst()
        tickChatTriggers(normalized)
    }

    /** Starts the chat-triggered stack that was most recently refused. */
    @JvmStatic
    fun replayLastBlocked() {
        val minecraft: Minecraft? = Minecraft.getInstance()
        val blocked = lastBlockedChatTrigger
        if (blocked == null) {
            message(minecraft, "No blocked macro to replay.")
            return
        }
        val macro = MacrosModule.INSTANCE.macro(blocked.macroId)
        if (macro == null) {
            lastBlockedChatTrigger = null
            message(minecraft, "That blocked macro no longer exists.")
            return
        }
        var script: MacroScript? = null
        for (candidate in macro.scripts()) if (candidate.id() == blocked.scriptId) script = candidate
        if (script == null) {
            lastBlockedChatTrigger = null
            message(minecraft, "That blocked event stack no longer exists.")
            return
        }
        if (!macro.enabled()) {
            message(minecraft, "That macro is disabled. Enable it before replaying the stack.")
            return
        }
        if (!MacrosModule.INSTANCE.isActive()) {
            message(minecraft, "The macro system is switched off.")
            return
        }
        if (minecraft == null || minecraft.level == null || minecraft.player == null) {
            message(minecraft, "Join a world before replaying a macro.")
            return
        }
        if (!macro.allowsIsland(HypixelModApi.currentIsland())) {
            message(minecraft, "That macro is not allowed on this island.")
            return
        }
        if (isTextOrEditorScreen(minecraft.gui.screen()) && !GeneralModule.INSTANCE.chatTriggersInTextScreens().value()) {
            message(minecraft, "Close the screen first: that is what blocked this macro.")
            return
        }
        val lastStart = chatTriggerStarts.getOrDefault(script.id(), 0L)
        if (!MacroChatTrigger.cooldownElapsed(lastStart, System.nanoTime(), script.chatCooldownMillis())) {
            message(minecraft, "Macro '" + macro.name() + "' is still inside its repeat delay.")
            return
        }
        if (!start(macro, script)) return
        chatTriggerStarts[script.id()] = System.nanoTime()
        log(macro, "REPLAY after being blocked by " + blocked.reason)
        lastBlockedChatTrigger = null
    }

    @JvmStatic
    fun cancel(reason: String?) {
        for (run in java.util.List.copyOf(activeRuns)) finishRun(run, reason, false)
    }

    @JvmStatic
    fun cancelMacro(macro: MacroDefinition?, reason: String?) {
        if (macro == null) return
        for (run in java.util.List.copyOf(activeRuns)) if (run.macro === macro) finishRun(run, reason, false)
    }

    @JvmStatic
    fun currentWorldKey(): String = currentWorldKey(Minecraft.getInstance())

    @JvmStatic
    fun captureWorldRegion(script: MacroScript?): Boolean {
        val minecraft = Minecraft.getInstance()
        if (script == null) return false
        val player = minecraft.player ?: return false
        if (minecraft.level == null) return false
        script.worldRegion().place(currentWorldKey(minecraft), player.x, player.y, player.z)
        return script.worldRegion().placed()
    }

    @JvmStatic
    fun renderWorld(context: LevelRenderContext?) {
        val minecraft = Minecraft.getInstance()
        if (context == null || !MacrosModule.INSTANCE.isActive() || minecraft.level == null || minecraft.player == null) return
        val current = currentWorldKey(minecraft)
        val camera = minecraft.gameRenderer.mainCamera().position()
        var drew = false
        for (macro in MacrosModule.INSTANCE.macros()) {
            if (!macro.enabled()) continue
            for (script in macro.scripts()) {
                if (script.trigger() != MacroScript.Trigger.WORLD_REGION) continue
                val region = script.worldRegion()
                if (!region.placed() || region.worldKey() != current) continue
                renderWorldRegion(context, camera, region)
                drew = true
            }
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(WorldRenderBuffer.current())
    }

    internal class WorldTriggerState {
        var inside = false
        var firedThisWorld = false
        var lastCompletedNanos = 0L
    }

    internal data class MacroScriptOwner(val macro: MacroDefinition, val script: MacroScript)
    internal data class ChatLine(val sequence: Long, val text: String)

    /** Applies the same live macro, trigger-context and island gates to an inventory button. */
    @JvmStatic
    fun inventoryButtonEligibility(macro: MacroDefinition?, minecraft: Minecraft?, screen: Screen?): InventoryButtonRules.Eligibility {
        val client = minecraft ?: Minecraft.getInstance()
        val exists = macro != null && MacrosModule.INSTANCE.macro(macro.id()) === macro
        val inPlayerContext = client.player != null && client.level != null
        val active = MacrosModule.INSTANCE.isActive() && inPlayerContext
        val triggerAllowed = screen is InventoryScreen && macro != null && contextAllowed(macro.triggerContext(), screen)
        val islandAllowed = macro != null && macro.allowsIsland(HypixelModApi.currentIsland())
        return InventoryButtonRules.evaluate(active, exists, macro?.enabled() == true,
            macro != null && macro.steps().isNotEmpty(), triggerAllowed, islandAllowed)
    }

    /** Starts a button-bound macro only after all current module and macro rules pass. */
    @JvmStatic
    fun activateInventoryButton(macroId: Int): InventoryButtonRules.Eligibility {
        val minecraft = Minecraft.getInstance()
        MacrosModule.INSTANCE.macros() // Pull the latest Click GUI setting values before the click is evaluated.
        val macro = MacrosModule.INSTANCE.macro(macroId)
        val eligibility = inventoryButtonEligibility(macro, minecraft, minecraft.gui.screen())
        if (eligibility.eligible) start(macro)
        return eligibility
    }

    internal class Run(val macro: MacroDefinition, val script: MacroScript) {
        private val frames: Deque<Frame> = ArrayDeque()
        private val waitChatSequenceFloors: MutableMap<MacroStep, Long> = IdentityHashMap()
        val startedNanos = System.nanoTime()
        private val chatStartSequence = chatSequence
        private var nextActionNanos = 0L
        private var blockedSinceNanos = 0L
        private var blockedReason: String? = null
        private val heldKeyState = MacroKeyHoldState()
        private var heldKeyInput: InputConstants.Key? = null
        private var heldKeyScreen: Screen? = null
        private var heldKeyDeliveredToScreen = false
        private var heldMouseInput: InputConstants.Key? = null
        private var heldMouseUntilNanos = 0L
        private var inputBlockUntilNanos = 0L
        private var indefiniteInputBlock = false
        private var viewUntilNanos = 0L
        private var viewYaw = 0.0f
        private var viewPitch = 0.0f
        /** A creature the Look at mob step keeps following until it is aimed at or the step gives up. */
        private var viewEntity: Entity? = null
        /** A fixed point the Look at block step keeps aiming at. */
        private var viewPoint: Vec3? = null
        private val teleportEngine by lazy { TeleportEngine { log(macro, it) } }
        /** Etherwarp step state: 0 idle, 1 turning and crouching, 2 clicked and waiting for the landing. */
        private var etherwarpStage = 0
        private var etherwarpTarget: Vec3? = null
        private var etherwarpSneakTicks = 0
        private var etherwarpDeadlineNanos = 0L
        private var etherwarpSneakKey: InputConstants.Key? = null
        private val waitStartNanos: MutableMap<MacroStep, Long> = IdentityHashMap()
        private var pausedAtUnknown: MacroStep.Unknown? = null
        private var pausedFrame: Frame? = null
        private var pausedReason = ""
        /** The node whose explicit pre-node delay is currently being waited out. */
        private var pendingDelayStep: MacroStep? = null
        private var worldSwitchFrame: Frame? = null
        private var worldSwitchTarget: Island? = null
        private var levelChanged = false
        private var levelChangedNanos = 0L
        private var structuralYieldLogged = false
        private val notices: MutableSet<String> = HashSet()

        init {
            frames.push(Frame(script.steps(), 0, 1, false, null, HashMap(), java.util.Set.of<String>(), java.util.Set.of(macro.id()),
                0, script.id(), null))
            nextActionNanos = System.nanoTime()
        }

        private var crossedWorld = false

        /** The run that started this one through a parallel split; ending that run (not finishing it) ends this one too. */
        var parentRun: Run? = null
        /** Branches this run started in parallel and is waiting for. */
        private val forkChildren = ArrayList<Run>()
        /** Dry run: blocks that touch the game are only reported; variables, waits and branching still run. */
        var dryRun = false
        var stepMode = false
        private var stepRelease = false
        private var stepAnnounced: MacroStep? = null
        /** A timed Wait stays the highlighted block while its delay runs. */
        private var activeWaitStep: MacroStep? = null
        private var activeWaitScriptId: String? = null
        /** When this run last sent chat or a command; a World Switch right after it waits for the transfer to start. */
        private var lastSendNanos = 0L

        fun crossedWorld(): Boolean = crossedWorld

        /** Parallel branches start with a copy of the variables their parent had at the split. */
        fun seedVariables(source: Map<String, Any?>) {
            frames.peek()?.variables?.putAll(source)
        }

        fun releaseStep() { stepRelease = true }

        /** A snapshot of the variables of the stack that is running now (the innermost frame). */
        fun liveVariables(): Map<String, Any?> = frames.peek()?.variables?.let { LinkedHashMap(it) } ?: emptyMap()

        fun markLevelChanged() {
            val hadInputBlock = inputBlockUntilNanos > 0 || indefiniteInputBlock
            releaseAllInputs()
            if (hadInputBlock) message(Minecraft.getInstance(), "Macro '" + macro.name() + "': the world change released its Block player input.")
            crossedWorld = true
            levelChanged = true
            levelChangedNanos = System.nanoTime()
        }

        fun isSyntheticKeyDown(keyCode: Int, nowNanos: Long): Boolean =
            (heldKeyInput != null && heldKeyInput!!.value == keyCode && heldKeyState.isDown(keyCode, nowNanos)) ||
                (heldMouseInput != null && heldMouseInput!!.value == keyCode && nowNanos < heldMouseUntilNanos)

        fun waitingForWorldSwitch(): Boolean = worldSwitchFrame != null || levelChanged

        fun isWaiting(): Boolean {
            val now = System.nanoTime()
            return isPaused() || blockedReason != null || now < nextActionNanos || heldKeyState.isScheduled() || heldMouseInput != null ||
                etherwarpStage != 0
        }

        fun isPaused(): Boolean = pausedAtUnknown != null
        fun pausedReason(): String = pausedReason

        fun disabledMacroId(): Int? {
            for (frame in frames) for (macroId in frame.macroPath) {
                val dependency = MacrosModule.INSTANCE.macro(macroId)
                if (dependency == null || !dependency.enabled()) return macroId
            }
            return null
        }

        fun canResumeAfterUnknownResolution(): Boolean = isPaused() && wasPausedUnknownStepResolved(
            pausedFrame?.steps, pausedAtUnknown)

        fun resumeAfterUnknownResolution(): Boolean {
            if (!canResumeAfterUnknownResolution()) return false
            pausedAtUnknown = null
            pausedFrame = null
            pausedReason = ""
            clearBlocked()
            nextActionNanos = System.nanoTime()
            return true
        }

        fun isExecutingScript(scriptId: String): Boolean {
            for (frame in frames) if (scriptId == frame.eventScriptId) return true
            return false
        }

        fun activeStepFor(scriptId: String): MacroStep? {
            if (isPaused()) return pausedAtUnknown
            val waiting = activeWaitStep
            if (waiting != null) {
                if (System.nanoTime() >= nextActionNanos) activeWaitStep = null
                else if (scriptId == activeWaitScriptId) return waiting
            }
            for (frame in frames) {
                if (scriptId != frame.eventScriptId) continue
                if (frame.pendingCall != null) return frame.pendingCall
                if (frame.index >= 0 && frame.index < frame.steps.size) return frame.steps[frame.index]
            }
            return null
        }

        private fun callFunction(call: MacroStep.FunctionCall, caller: Frame, minecraft: Minecraft): Boolean {
            val function = MacrosModule.INSTANCE.function(call.functionId())
            if (function == null) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: a called function is missing.")
                abort("missing function " + call.functionId())
                return false
            }
            if (!MacroRuntimeRules.canEnterCall(caller.callDepth, MAX_CALL_DEPTH, caller.functionPath.contains(function.id()))) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: recursive function call limit reached.")
                abort("function recursion limit")
                return false
            }
            val arguments = MacroFlowRules.materializeItemCountArguments(call.arguments()) {
                MacroCarriedInventory.count(minecraft, it.skyblockItemId(), it.vanillaItemId())
            }
            val locals = function.bindArguments(arguments, caller.variables, MacrosModule.INSTANCE.globalVariables())
            val functionPath = HashSet(caller.functionPath)
            functionPath.add(function.id())
            caller.index++
            if (function.steps().isNotEmpty()) {
                caller.pendingCall = call
                frames.push(Frame(function.steps(), 0, 1, false, null, locals, java.util.Set.copyOf(functionPath),
                    caller.macroPath, caller.callDepth + 1, null, caller))
            }
            return true
        }

        private fun callMacro(call: MacroStep.MacroCall, caller: Frame, minecraft: Minecraft): Boolean {
            val target = MacrosModule.INSTANCE.macro(call.macroId())
            if (target == null || !target.enabled()) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: the called macro is missing or disabled.")
                abort("missing or disabled macro " + call.macroId())
                return false
            }
            if (!MacroRuntimeRules.canEnterCall(caller.callDepth, MAX_CALL_DEPTH, caller.macroPath.contains(target.id()))) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: recursive macro call limit reached.")
                abort("macro recursion limit")
                return false
            }
            if (!target.allowsIsland(HypixelModApi.currentIsland())) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: the called macro is not allowed on this island.")
                abort("called macro island restriction")
                return false
            }
            var onCall: MacroScript? = null
            for (candidate in target.scripts()) if (candidate.trigger() == MacroScript.Trigger.ON_CALL) {
                onCall = candidate
                break
            }
            if (onCall == null) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: target macro has no On Call stack.")
                abort("missing On Call stack")
                return false
            }
            if (onCall.steps().isNotEmpty() && isScriptRunning(onCall.id())) {
                message(minecraft, "Macro '" + macro.name() + "' skipped a call because that On Call stack is already running.")
                caller.index++
                return true
            }
            caller.index++
            val macroPath = HashSet(caller.macroPath)
            macroPath.add(target.id())
            if (onCall.steps().isNotEmpty()) {
                caller.pendingCall = call
                frames.push(Frame(onCall.steps(), 0, 1, false, null, HashMap(), caller.functionPath,
                    java.util.Set.copyOf(macroPath), caller.callDepth + 1, onCall.id(), caller))
            }
            return true
        }

        private fun finishWorldSwitch() {
            worldSwitchFrame!!.index++
            worldSwitchFrame = null
            worldSwitchTarget = null
            levelChanged = false
            clearBlocked()
            pendingDelayStep = null
            nextActionNanos = System.nanoTime()
        }

        fun tick(minecraft: Minecraft) {
            if (isPaused()) return
            if (levelChanged && worldSwitchFrame == null) {
                val waited = System.nanoTime() - levelChangedNanos
                when (MacroFlowRules.levelChangeDecision(minecraft.level != null, minecraft.player != null,
                        ModConfig.hypixelModApi(), macro.islandRestricted(),
                        HypixelModApi.currentIsland(), waited)) {
                    MacroFlowRules.LevelChange.WAIT -> return
                    MacroFlowRules.LevelChange.ABORT -> {
                        abort("world changed and the island was not reported within 15 seconds")
                        return
                    }
                    MacroFlowRules.LevelChange.RESUME -> {
                        log(macro, "LEVEL_CHANGED resumed island=${HypixelModApi.currentIsland().label()} waitedMs=${waited / 1_000_000L}")
                        levelChanged = false
                    }
                }
            }
            if (levelChanged) {
                if (minecraft.level == null || minecraft.player == null) {
                    waitIndefinitely(minecraft, "world switch to ${worldSwitchTarget!!.label()}")
                    return
                }
                val current = HypixelModApi.currentIsland()
                if (current == Island.NONE) {
                    waitIndefinitely(minecraft, "world switch to ${worldSwitchTarget!!.label()}")
                    return
                }
                if (current != worldSwitchTarget) {
                    abort("world changed to ${current.label()}, expected ${worldSwitchTarget!!.label()}")
                    return
                }
                finishWorldSwitch()
                return
            }
            if (minecraft.level == null || minecraft.player == null) return
            val now = System.nanoTime()
            if (inputBlockUntilNanos > 0 && now >= inputBlockUntilNanos) releaseInputBlock()
            if (etherwarpStage != 0) {
                tickEtherwarp(minecraft, now)
                return
            }
            if (forkChildren.isNotEmpty()) {
                forkChildren.removeAll { !activeRuns.contains(it) }
                if (forkChildren.isNotEmpty()) {
                    waitIndefinitely(minecraft, "parallel branches")
                    return
                }
                clearBlocked()
                nextActionNanos = now
            }
            if (viewUntilNanos > 0) {
                val player = minecraft.player
                if (player != null && viewOwner === this && now < viewUntilNanos &&
                    viewLook.residualDegrees(player) > VIEW_AIMED_DEGREES
                ) {
                    val tracked = viewEntity
                    val point = viewPoint
                    if (tracked != null && tracked.isAlive) viewLook.lookAtEntity(tracked, 0.5, 0.0, 0.0, false)
                    else if (point != null) viewLook.lookAtWarpPoint(point)
                    else viewLook.lookAlong(viewYaw, viewPitch, false)
                    return
                }
                releaseView()
                nextActionNanos = now
            }
            if (heldMouseInput != null) {
                if (MacroRuntimeRules.shouldReleaseHeldMouse(minecraft.gui.screen() != null, now, heldMouseUntilNanos)) {
                    releaseHeldMouse()
                    nextActionNanos = now
                    return
                }
                return
            }
            if (heldKeyState.isScheduled()) {
                if (heldKeyScreen !== minecraft.gui.screen()) {
                    releaseHeldKey()
                    nextActionNanos = now
                } else if (!heldKeyState.isDue(now)) {
                    return
                } else {
                    releaseHeldKey()
                    nextActionNanos = now
                    return
                }
            }
            if (now < nextActionNanos) return

            var structural = 0
            while (structural++ < MAX_STRUCTURAL_STEPS) {
                val cursor = nextCursor(minecraft)
                if (cursor == null) {
                    finishRun(this, "", true)
                    return
                }
                val step = cursor.step
                if (step is MacroStep.Unknown) {
                    pauseForUnknownStep(minecraft, step, cursor.frame)
                    return
                }
                if (step is MacroStep.Comment || step.disabled()) {
                    cursor.frame.index++
                    clearBlocked()
                    continue
                }
                if (step is MacroStep.Break || step is MacroStep.Continue || step is MacroStep.Return) {
                    if (!jump(step, cursor.frame)) return
                    continue
                }
                if (step is MacroStep.WaitUntil) {
                    val chatFloor = waitChatSequenceFloors.getOrPut(step) { chatSequence }
                    val result = condition(step.condition(), minecraft, chatFloor, cursor.frame.variables, true)
                    if (result == ConditionResult.UNKNOWN) {
                        waitIndefinitely(minecraft, "Wait Until condition data unavailable")
                        return
                    }
                    if (result == ConditionResult.FALSE) {
                        waitIndefinitely(minecraft, "Wait Until condition")
                        return
                    }
                }
                if (step is MacroStep.Wait && step.mode() == MacroStep.Wait.Mode.CONDITION) {
                    val chatFloor = waitChatSequenceFloors.getOrPut(step) { chatSequence }
                    val result = condition(step.condition(), minecraft, chatFloor, cursor.frame.variables, true)
                    if (result == ConditionResult.UNKNOWN) {
                        waitIndefinitely(minecraft, "Wait condition data unavailable")
                        return
                    }
                    if (result == ConditionResult.FALSE) {
                        if (step.timeoutMillis() > 0) {
                            val started = waitStartNanos.getOrPut(step) { now }
                            if (now - started >= step.timeoutMillis() * 1_000_000L) {
                                waitStartNanos.remove(step)
                                waitChatSequenceFloors.remove(step)
                                if (step.continueOnTimeout()) {
                                    log(macro, "WAIT timed out after ${step.timeoutMillis()} ms; continuing")
                                    cursor.frame.index++
                                    clearBlocked()
                                    continue
                                }
                                if (recoverFromError(minecraft, "Wait block #${cursor.frame.index + 1} timed out", now)) return
                                message(minecraft, "Macro '" + macro.name() + "' stopped: a Wait block (#${cursor.frame.index + 1}) timed out after " +
                                    "${step.timeoutMillis()} ms.")
                                abort("wait timed out")
                                return
                            }
                        }
                        waitIndefinitely(minecraft, "Wait condition")
                        return
                    }
                }
                if (step is MacroStep.WorldSwitch && dryRun) {
                    message(minecraft, "[dry run] would switch world to ${step.target().label()}")
                    cursor.frame.index++
                    clearBlocked()
                    continue
                }
                if (step is MacroStep.WorldSwitch && worldSwitchFrame == null) {
                    if (!delayReady(step, now)) return
                    when (MacroFlowRules.worldSwitchStart(ModConfig.hypixelModApi(), HypixelModApi.currentIsland(), step.target())) {
                        MacroFlowRules.WorldSwitchStart.DETECTION_OFF -> {
                            message(minecraft, "Macro '" + macro.name() + "' stopped: World Switch needs island detection (Hypixel Mod API) turned on.")
                            abort("world switch needs island detection")
                            return
                        }
                        MacroFlowRules.WorldSwitchStart.COMPLETE -> {
                            // A command or chat line sent a moment ago may have started a transfer that has not landed yet.
                            if (now - lastSendNanos < WORLD_SWITCH_GRACE_NANOS) {
                                nextActionNanos = now + 100_000_000L
                                return
                            }
                            log(macro, "WORLD_SWITCH already on target=${step.target().label()}")
                            cursor.frame.index++
                            clearBlocked()
                            return
                        }
                        MacroFlowRules.WorldSwitchStart.WAIT -> Unit
                    }
                    worldSwitchFrame = cursor.frame
                    worldSwitchTarget = step.target()
                }
                if (step !is MacroStep.WorldSwitch && step !is MacroStep.RepeatUntil &&
                    !(step is MacroStep.Repeat && step.mode() == MacroStep.Repeat.Mode.UNTIL) &&
                    !(skipsZeroDelay(step)) && !delayReady(step, now)) return
                if (step is MacroStep.IfElse) {
                    val result = condition(step.condition(), minecraft, chatStartSequence, cursor.frame.variables)
                    if (result == ConditionResult.UNKNOWN) {
                        stopForUnknownCondition(minecraft, "If / else")
                        return
                    }
                    cursor.frame.index++
                    val selected = if (result == ConditionResult.TRUE) step.thenSteps()
                        else if (step.elseEnabled()) step.elseSteps() else java.util.List.of<MacroStep>()
                    log(macro, "BRANCH if result=$result selected=" +
                        (if (result == ConditionResult.TRUE) "then" else if (step.elseEnabled()) "else" else "none"))
                    if (selected.isNotEmpty()) frames.push(Frame(selected, 0, 1, false, null, cursor.frame))
                    continue
                }
                if (step is MacroStep.RandomSplit) {
                    cursor.frame.index++
                    pickRandomSplit(step, cursor.frame, minecraft)
                    continue
                }
                if (step is MacroStep.Switch) {
                    val current = if (step.targetsGlobal()) MacrosModule.INSTANCE.globalVariables().value(step.globalVariableId())
                        else cursor.frame.variables[step.name()]
                    var selected: MacroStep.SwitchCase? = null
                    var selectedIndex = -1
                    for (caseIndex in step.cases().indices) {
                        val branch = step.cases()[caseIndex]
                        if (!switchCaseMatches(current, expandVariables(branch.value(), cursor.frame.variables))) continue
                        selected = branch
                        selectedIndex = caseIndex
                        break
                    }
                    val child = selected?.steps() ?: step.defaultSteps()
                    log(macro, "SWITCH matchedCase=$selectedIndex default=${selectedIndex < 0}")
                    cursor.frame.index++
                    if (child.isNotEmpty()) frames.push(Frame(child, 0, 1, false, null, cursor.frame))
                    continue
                }
                if (step is MacroStep.Repeat) {
                    if (step.mode() == MacroStep.Repeat.Mode.UNTIL) {
                        if (!enterRepeatUntil(step, step.condition(), step.steps(), cursor, minecraft, now)) return
                        continue
                    }
                    cursor.frame.index++
                    if (step.steps().isNotEmpty()) frames.push(Frame(step.steps(), 0,
                        if (step.mode() == MacroStep.Repeat.Mode.FOREVER) -1 else step.count(), true, null, cursor.frame))
                    continue
                }
                if (step is MacroStep.RepeatUntil) {
                    if (!enterRepeatUntil(step, step.condition(), step.steps(), cursor, minecraft, now)) return
                    continue
                }
                if (step is MacroStep.FunctionCall) {
                    if (!callFunction(step, cursor.frame, minecraft)) return
                    continue
                }
                if (step is MacroStep.MacroCall) {
                    if (step.condition() != null) {
                        val result = condition(step.condition(), minecraft, chatStartSequence, cursor.frame.variables)
                        if (result == ConditionResult.UNKNOWN) {
                            stopForUnknownCondition(minecraft, "Call Macro")
                            return
                        }
                        if (result == ConditionResult.FALSE) {
                            cursor.frame.index++
                            clearBlocked()
                            log(macro, "SKIP call to macro ${step.macroId()} (condition false)")
                            continue
                        }
                    }
                    if (!callMacro(step, cursor.frame, minecraft)) return
                    continue
                }
                if (step is MacroStep.WaitUntil) {
                    cursor.frame.index++
                    waitChatSequenceFloors.remove(step)
                    clearBlocked()
                    return
                }
                if (step is MacroStep.Wait && step.mode() == MacroStep.Wait.Mode.CONDITION) {
                    cursor.frame.index++
                    waitChatSequenceFloors.remove(step)
                    waitStartNanos.remove(step)
                    clearBlocked()
                    return
                }
                if (step is MacroStep.WorldSwitch) {
                    // The island can reach the target without a new level object (NONE -> target after the
                    // Mod API handshake); without this the step would wait forever.
                    if (ModConfig.hypixelModApi() && HypixelModApi.currentIsland() == worldSwitchTarget) {
                        log(macro, "WORLD_SWITCH reached target=${worldSwitchTarget!!.label()} without a level change")
                        finishWorldSwitch()
                        return
                    }
                    waitIndefinitely(minecraft, "world switch to ${worldSwitchTarget!!.label()}")
                    return
                }

                if (dryRun && stepMode) {
                    if (!stepRelease) {
                        if (stepAnnounced !== step) {
                            stepAnnounced = step
                            message(minecraft, "[dry run] next block: ${step.type()} · press Step Dry Run in the Macros settings")
                        }
                        return
                    }
                    stepRelease = false
                    stepAnnounced = null
                }
                if (step is MacroStep.Chat && now - lastMacroChatNanos < CHAT_MIN_GAP_NANOS) {
                    nextActionNanos = lastMacroChatNanos + CHAT_MIN_GAP_NANOS
                    return
                }
                log(macro, "STEP type=${step.type()}")
                if (!execute(step, minecraft, now, cursor.frame.variables)) {
                    if (step is MacroStep.InventoryClick && step.target() == MacroStep.InventoryClick.Target.ITEM &&
                        finishRepeatUntilWhenItemIsMissing(minecraft)
                    ) continue
                    if (step is MacroStep.Key) {
                        if (recoverFromError(minecraft, "could not apply key '" + keyDisplayName(step.key()) + "'", now)) return
                        message(minecraft, "Macro '" + macro.name() + "' stopped: could not apply key '" + keyDisplayName(step.key()) + "'.")
                        abort("could not apply key " + keyDisplayName(step.key()))
                        return
                    }
                    blocked(minecraft, "step ${step.type()} (block #${cursor.frame.index + 1} of its stack)")
                    return
                }
                cursor.frame.index++
                clearBlocked()
                if (step is MacroStep.Wait && step.mode() != MacroStep.Wait.Mode.CONDITION) {
                    activeWaitStep = step
                    activeWaitScriptId = cursor.frame.eventScriptId
                }
                if (dryRun && (step is MacroStep.UpdateVariable || step is MacroStep.ReadValue)) {
                    message(minecraft, "[dry run] variables: " + cursor.frame.variables.entries.joinToString(", ") { it.key + "=" + formatVariableValue(it.value) })
                }
                if (step is MacroStep.StopRun) {
                    finishRun(this, "stopped by Stop Run block", true)
                    return
                }
                return
            }
            if (!structuralYieldLogged) {
                log(macro, "YIELD after=$MAX_STRUCTURAL_STEPS structural steps; continuing next tick")
                structuralYieldLogged = true
            }
            nextActionNanos = System.nanoTime()
        }

        private fun nextCursor(minecraft: Minecraft): Cursor? {
            while (frames.isNotEmpty()) {
                val frame = frames.peek()
                if (frame.index < frame.steps.size) return Cursor(frame, frame.steps[frame.index])
                if (frame.repeatUntil != null) {
                    val result = condition(untilCondition(frame.repeatUntil), minecraft, untilFloor(frame), frame.variables, true)
                    if (result == ConditionResult.UNKNOWN) {
                        stopForUnknownCondition(minecraft, "Repeat Until")
                        return null
                    }
                    val decision = MacroFlowRules.repeatUntil(result == ConditionResult.TRUE, frame.steps.isNotEmpty())
                    if (decision == MacroFlowRules.UntilDecision.EXIT) {
                        popFrame(true)
                        clearBlocked()
                        continue
                    }
                    if (decision == MacroFlowRules.UntilDecision.EMPTY_BODY) {
                        abort("Repeat Until has no steps")
                        return null
                    }
                    frame.index = 0
                    continue
                }
                if (frame.repeatFrame && (frame.repeatsRemaining < 0 || frame.repeatsRemaining > 1)) {
                    if (frame.repeatsRemaining > 1) frame.repeatsRemaining--
                    frame.index = 0
                    continue
                }
                popFrame(true)
            }
            return null
        }

        /** A missing Click Item is the normal final iteration when the Repeat Until stop condition is item-missing. */
        private fun finishRepeatUntilWhenItemIsMissing(minecraft: Minecraft): Boolean {
            for (frame in frames) {
                if (frame.repeatUntil == null) continue
                val result = condition(untilCondition(frame.repeatUntil), minecraft, untilFloor(frame), frame.variables, true)
                if (result == ConditionResult.UNKNOWN) {
                    stopForUnknownCondition(minecraft, "Repeat Until")
                    return true
                }
                if (!MacroFlowRules.missingItemEndsUntil(true, result == ConditionResult.TRUE)) return false
                while (frames.peek() !== frame) popFrame(false)
                popFrame(false)
                pendingDelayStep = null
                clearBlocked()
                nextActionNanos = System.nanoTime()
                return true
            }
            return false
        }

        private fun untilCondition(step: MacroStep?): MacroCondition? = when (step) {
            is MacroStep.Repeat -> step.condition()
            is MacroStep.RepeatUntil -> step.condition()
            else -> MacroCondition.Always(false)
        }

        private fun untilFloor(frame: Frame): Long = frame.repeatUntil?.let { waitChatSequenceFloors[it] } ?: chatStartSequence

        private fun popFrame(completed: Boolean) {
            val popped = frames.pop()
            // Leaving a Repeat Until body in any way ends that loop; its next entry starts a fresh chat floor.
            popped.repeatUntil?.let { waitChatSequenceFloors.remove(it) }
            val caller = popped.returnCaller ?: return
            caller.pendingCall = null
            if (completed && popped.eventScriptId != null) finishedScripts[popped.eventScriptId!!] = System.nanoTime()
        }

        private fun execute(step: MacroStep, minecraft: Minecraft, now: Long, variables: MutableMap<String, Any?>): Boolean {
            if (dryRun && !isDrySafe(step)) {
                message(minecraft, "[dry run] would run: ${step.type()}")
                return true
            }
            if (step is MacroStep.Command) {
                val player = minecraft.player ?: return false
                if (JavaStringSemantics.isBlank(step.command())) {
                    log(macro, "SKIP step=command reason=empty")
                    return true
                }
                val value = expandVariables(JavaStringSemantics.stripOrNull(step.command())!!, variables)
                val command = if (value.startsWith("/")) value.substring(1) else value
                if (JavaStringSemantics.isBlank(command)) {
                    log(macro, "SKIP step=command reason=empty_after_variables")
                    return true
                }
                player.connection.sendCommand(command)
                lastSendNanos = now
                log(macro, "COMMAND submitted length=${command.length}")
                return true
            }
            if (step is MacroStep.TypeText) return executeTypeText(step, minecraft, variables)
            if (step is MacroStep.Chat) {
                val player = minecraft.player ?: return false
                if (JavaStringSemantics.isBlank(step.message())) {
                    log(macro, "SKIP step=chat reason=empty")
                    return true
                }
                var missing: String? = null
                val value = expandVariables(step.message(), variables) { if (missing == null) missing = it }
                if (missing != null) {
                    // A mistyped ${name} is never sent to the server as literal text.
                    log(macro, "SKIP step=chat reason=unresolved_variable name=$missing")
                    if (notices.add("unresolved-$missing")) message(minecraft, "A Send message block was skipped: variable '$missing' has no value.")
                    return true
                }
                if (JavaStringSemantics.isBlank(value)) {
                    log(macro, "SKIP step=chat reason=empty_after_variables")
                    return true
                }
                val commandText = JavaStringSemantics.stripLeadingOrNull(value)!!
                if (commandText.startsWith("/")) {
                    val command = commandText.substring(1)
                    if (JavaStringSemantics.isBlank(command)) return false
                    player.connection.sendCommand(command)
                    log(macro, "COMMAND submitted length=${command.length}")
                } else {
                    player.connection.sendChat(value)
                    rememberSentChat(value)
                    log(macro, "CHAT submitted length=${value.length}")
                }
                lastMacroChatNanos = now
                lastSendNanos = now
                return true
            }
            if (step is MacroStep.Title) {
                MacroTitleOverlay.show(step, expandVariables(step.text(), variables))
                return true
            }
            if (step is MacroStep.Sound) {
                val soundId = expandVariables(step.soundId(), variables)
                if (ModuleSounds.outcome(soundId) != ModuleSounds.PLAYED) {
                    // A cosmetic block must not kill the macro: say so once and carry on.
                    log(macro, "SOUND rejected idLength=${soundId.length}")
                    if (notices.add("bad-sound")) message(minecraft, "A Play sound block was skipped: the sound ID is invalid or unavailable.")
                    return true
                }
                log(macro, "SOUND submitted id=${soundId.trim()}")
                return true
            }
            if (step is MacroStep.Log) {
                message(minecraft, expandVariables(step.text(), variables))
                return true
            }
            if (step is MacroStep.ReadValue) return executeReadValue(step, minecraft, variables)
            if (step is MacroStep.LookAtMob) return executeLookAtMob(step, minecraft, now, variables)
            if (step is MacroStep.Etherwarp) return startEtherwarp(step, minecraft, now)
            if (step is MacroStep.LookAtBlock) return executeLookAtBlock(step, minecraft, now)
            if (step is MacroStep.HotbarItem) return executeHotbarItem(step, minecraft, variables)
            if (step is MacroStep.RunControl) return executeRunControl(step, minecraft)
            if (step is MacroStep.Wait) {
                if (step.mode() == MacroStep.Wait.Mode.CONDITION) return true
                nextActionNanos = now + delay(step.minMillis(), step.maxMillis()) * 1_000_000L
                return true
            }
            if (step is MacroStep.Comment || step is MacroStep.StopRun) return true
            if (step is MacroStep.Scroll) return executeScroll(step, minecraft)
            if (step is MacroStep.Key) return when (step.inputMode()) {
                MacroStep.Key.InputMode.KEYBOARD -> pressKey(step, minecraft, now)
                MacroStep.Key.InputMode.MOUSE -> pressMouse(step.mouseButton(), step.hold(),
                    delay(step.holdMinMillis(), step.holdMaxMillis()), minecraft, now)
                MacroStep.Key.InputMode.HOTBAR -> selectHotbarSlot(step.hotbarSlot(), minecraft)
            }
            if (step is MacroStep.SelectHotbarSlot) return selectHotbarSlot(step.slot(), minecraft)
            if (step is MacroStep.MouseButton) return pressMouse(step, minecraft, now)
            if (step is MacroStep.BlockPlayerInput) {
                beginTimedInputBlock(now + step.durationMillis() * 1_000_000L)
                return true
            }
            if (step is MacroStep.SetView) {
                viewYaw = step.yaw()
                viewPitch = step.pitch()
                viewUntilNanos = now + step.maxMillis() * 1_000_000L
                viewOwner = this
                viewLook.lookAlong(viewYaw, viewPitch, false)
                log(macro, "SET_VIEW yaw=$viewYaw pitch=$viewPitch maxMs=${step.maxMillis()}")
                return true
            }
            if (step is MacroStep.StartBlockPlayerInput) {
                beginIndefiniteInputBlock()
                return true
            }
            if (step is MacroStep.StopBlockPlayerInput) {
                releaseInputBlock()
                return true
            }
            if (step is MacroStep.UpdateVariable) {
                val globals = MacrosModule.INSTANCE.globalVariables()
                if (step.operation() == MacroStep.UpdateVariable.Operation.RANDOM) {
                    if (step.targetsGlobal() && globals.definition(step.globalVariableId()) == null) return false
                    val random = randomBetween(step.amount(), step.amountMax())
                    if (step.targetsGlobal()) return globals.setValue(step.globalVariableId(), random)
                    variables[step.name()] = random
                    return true
                }
                if (step.operation() == MacroStep.UpdateVariable.Operation.SET) {
                    val value = resolveValue(step.value(), variables, globals, minecraft)
                    // DATA-3: a deleted global makes the step fail (5 s retry, then a visible stop) instead of doing nothing.
                    if (step.targetsGlobal()) return globals.setValue(step.globalVariableId(), value)
                    variables[step.name()] = value
                    return true
                }
                if (step.targetsGlobal() && globals.definition(step.globalVariableId()) == null) return false
                val current = if (step.targetsGlobal()) globals.value(step.globalVariableId()) else variables[step.name()]
                val number = when {
                    current is Number -> current.toDouble()
                    current == null || JavaStringSemantics.isBlank(current.toString()) -> 0.0
                    else -> MacroFlowRules.parsePlainNumber(current.toString()) ?: return false
                }
                val amount = step.amount()
                val updated = when (step.operation()) {
                    MacroStep.UpdateVariable.Operation.ADD -> number + amount
                    MacroStep.UpdateVariable.Operation.SUBTRACT -> number - amount
                    MacroStep.UpdateVariable.Operation.MULTIPLY -> number * amount
                    MacroStep.UpdateVariable.Operation.DIVIDE -> if (amount == 0.0) return false else number / amount
                    MacroStep.UpdateVariable.Operation.MODULO -> if (amount == 0.0) return false else number % amount
                    else -> return false
                }
                if (step.targetsGlobal()) return globals.setValue(step.globalVariableId(), updated)
                variables[step.name()] = updated
                return true
            }
            if (step is MacroStep.InventoryClick) {
                val screen = minecraft.gui.screen() as? AbstractContainerScreen<*> ?: return false
                val slot = if (step.target() == MacroStep.InventoryClick.Target.SLOT) {
                    findSlot(screen, step.slotId())
                } else {
                    findItem(minecraft, expandVariables(step.name(), variables), step.contains(), step.scope(), step.occurrence())
                }
                if (slot == null) return false
                if (step.action() != MacroStep.InventoryClick.Action.CLICK) return containerAction(screen, slot, step)
                val first = dispatchClick(screen, slot, step.button(), step.shift(), false)
                return if (first && step.doubleClick()) dispatchClick(screen, slot, step.button(), step.shift(), true) else first
            }
            if (step is MacroStep.CloseScreen) {
                if (minecraft.gui.screen() == null) return true
                val old = minecraft.gui.screen()!!
                if (!old.keyPressed(KeyEvent(InputConstants.KEY_ESCAPE, 0, 0))) minecraft.gui.setScreen(null)
                return true
            }
            return false
        }

        /** Structural blocks with no pre-delay set cost no tick: they only choose what runs next. */
        private fun skipsZeroDelay(step: MacroStep): Boolean = step.delayMax() == 0 &&
            (step is MacroStep.IfElse || step is MacroStep.Switch || step is MacroStep.RandomSplit ||
                step is MacroStep.Repeat || step is MacroStep.FunctionCall || step is MacroStep.MacroCall)

        /** Break, Continue and Return unwind the frame stack; false means the run has ended. */
        private fun jump(step: MacroStep, from: Frame): Boolean {
            from.index++
            clearBlocked()
            pendingDelayStep = null
            if (step is MacroStep.Return) {
                var boundary: Frame? = null
                for (frame in frames) if (frame.returnCaller != null) { boundary = frame; break }
                if (boundary == null) {
                    finishRun(this, "stopped by Return block", true)
                    return false
                }
                while (frames.peek() !== boundary) popFrame(false)
                popFrame(true)
                return true
            }
            var loop: Frame? = null
            for (frame in frames) {
                if (frame.repeatFrame || frame.repeatUntil != null) { loop = frame; break }
                if (frame.returnCaller != null) break
            }
            if (loop == null) {
                log(macro, "SKIP step=${step.type()} reason=not_inside_repeat")
                return true
            }
            while (frames.peek() !== loop) popFrame(false)
            if (step is MacroStep.Break) popFrame(false) else loop.index = loop.steps.size
            return true
        }

        private fun pickRandomSplit(step: MacroStep.RandomSplit, frame: Frame, minecraft: Minecraft) {
            val branches = step.branches()
            fun eligible(branch: MacroStep.RandomBranch): Boolean {
                val gate = branch.condition() ?: return true
                return condition(gate, minecraft, chatStartSequence, frame.variables) == ConditionResult.TRUE
            }
            if (step.mode() == MacroStep.RandomSplit.Mode.TRY_ON_ERROR) {
                val body = branches.getOrNull(0)?.steps() ?: return
                if (body.isEmpty()) return
                val bodyFrame = Frame(body, 0, 1, false, null, frame)
                bodyFrame.errorSteps = branches.getOrNull(1)?.steps()
                bodyFrame.errorVariable = step.storeIndex()
                frames.push(bodyFrame)
                return
            }
            if (step.mode() == MacroStep.RandomSplit.Mode.PARALLEL) {
                val started = ArrayList<Run>()
                for (branch in branches) {
                    if (!eligible(branch) || branch.steps().isEmpty()) continue
                    if (activeRuns.size >= MAX_ACTIVE_RUNS) {
                        message(minecraft, "Macro runner is at its 64-stack safety limit; a parallel branch was skipped.")
                        break
                    }
                    val lane = MacroScript(MacroScript.Trigger.ON_CALL)
                    lane.steps().addAll(branch.steps())
                    val child = Run(macro, lane)
                    child.parentRun = this
                    child.dryRun = dryRun
                    child.seedVariables(frame.variables)
                    activeRuns.add(child)
                    started.add(child)
                }
                log(macro, "PARALLEL started=${started.size} wait=${step.waitForAll()}")
                if (step.waitForAll()) forkChildren.addAll(started)
                return
            }
            if (step.mode() == MacroStep.RandomSplit.Mode.SHUFFLE_ALL) {
                val order = branches.filter { eligible(it) && it.steps().isNotEmpty() }.toMutableList()
                for (i in order.size - 1 downTo 1) java.util.Collections.swap(order, i, RANDOM.nextInt(i + 1))
                log(macro, "RANDOM_SPLIT shuffle parts=${order.size}")
                for (branch in order.asReversed()) frames.push(Frame(branch.steps(), 0, 1, false, null, frame))
                return
            }
            val weights = DoubleArray(branches.size)
            var total = 0.0
            for (i in branches.indices) {
                val branch = branches[i]
                if (!eligible(branch)) continue
                val fromVariable = if (branch.weightVariable().isEmpty()) null else frame.variables[branch.weightVariable()]
                val weight = when (fromVariable) {
                    null -> branch.weight()
                    is Number -> fromVariable.toDouble()
                    else -> MacroFlowRules.parsePlainNumber(fromVariable.toString()) ?: branch.weight()
                }
                weights[i] = maxOf(0.0, weight)
                total += weights[i]
            }
            if (total <= 0.0) {
                log(macro, "RANDOM_SPLIT pick none (no eligible branch with weight)")
                return
            }
            var roll = RANDOM.nextDouble() * total
            var picked = -1
            for (i in weights.indices) {
                if (weights[i] <= 0.0) continue
                picked = i
                roll -= weights[i]
                if (roll < 0.0) break
            }
            log(macro, "RANDOM_SPLIT pick branch=${picked + 1} of ${branches.size}")
            if (step.storeIndex().isNotEmpty()) frame.variables[step.storeIndex()] = (picked + 1).toDouble()
            val steps = branches[picked].steps()
            if (steps.isNotEmpty()) frames.push(Frame(steps, 0, 1, false, null, frame))
        }

        /** Blocks a dry run may really perform: they only touch variables, the clock or your own screen. */
        private fun isDrySafe(step: MacroStep): Boolean = step is MacroStep.UpdateVariable || step is MacroStep.ReadValue ||
            step is MacroStep.Log || step is MacroStep.Wait || step is MacroStep.Title || step is MacroStep.Sound ||
            step is MacroStep.Comment || step is MacroStep.StopRun

        /**
         * A failing block inside a Try / on error body ends that body and runs its error stack instead of stopping the
         * macro. False when no body is open, so the caller stops the run as before.
         */
        private fun recoverFromError(minecraft: Minecraft, reason: String, now: Long): Boolean {
            var target: Frame? = null
            for (frame in frames) if (frame.errorSteps != null) { target = frame; break }
            if (target == null) return false
            val handler = target.errorSteps ?: return false
            val variable = target.errorVariable
            releaseAllInputs()
            while (frames.peek() !== target) popFrame(false)
            popFrame(false)
            val parent = frames.peek() ?: return false
            if (variable.isNotEmpty()) parent.variables[variable] = reason
            log(macro, "TRY recovered from error: $reason")
            if (handler.isNotEmpty()) frames.push(Frame(handler, 0, 1, false, null, parent))
            pendingDelayStep = null
            clearBlocked()
            nextActionNanos = now
            return true
        }

        private fun executeTypeText(step: MacroStep.TypeText, minecraft: Minecraft, variables: MutableMap<String, Any?>): Boolean {
            val screen = minecraft.gui.screen() ?: return false
            if (step.clearFirst()) {
                screen.keyPressed(KeyEvent(GLFW.GLFW_KEY_A, 0, InputConstants.MOD_CONTROL))
                for (i in 0 until 40) screen.keyPressed(KeyEvent(InputConstants.KEY_BACKSPACE, 0, 0))
            }
            val text = expandVariables(step.text(), variables)
            text.codePoints().forEach { screen.charTyped(net.minecraft.client.input.CharacterEvent(it)) }
            if (step.pressEnter()) screen.keyPressed(KeyEvent(InputConstants.KEY_RETURN, 0, 0))
            log(macro, "TYPE_TEXT length=${text.length}")
            return true
        }

        /** Drop and hotbar-swap go straight to the container, like the vanilla Q and number keys do on a hovered slot. */
        private fun containerAction(screen: AbstractContainerScreen<*>, slot: Slot, step: MacroStep.InventoryClick): Boolean {
            val access = screen as AbstractContainerScreenAccess
            when (step.action()) {
                MacroStep.InventoryClick.Action.DROP_ONE ->
                    access.`geileraddons$invokeSlotClicked`(slot, slot.index, 0, net.minecraft.world.inventory.ContainerInput.THROW)
                MacroStep.InventoryClick.Action.DROP_STACK ->
                    access.`geileraddons$invokeSlotClicked`(slot, slot.index, 1, net.minecraft.world.inventory.ContainerInput.THROW)
                MacroStep.InventoryClick.Action.SWAP_HOTBAR ->
                    access.`geileraddons$invokeSlotClicked`(slot, slot.index, step.hotbarSlot() - 1, net.minecraft.world.inventory.ContainerInput.SWAP)
                MacroStep.InventoryClick.Action.CLICK -> return false
            }
            return true
        }

        private fun randomBetween(first: Double, second: Double): Double {
            val low = minOf(first, second)
            val high = maxOf(first, second)
            if (low == Math.floor(low) && high == Math.floor(high)) {
                return low + RANDOM.nextLong((high - low).toLong() + 1L)
            }
            return low + RANDOM.nextDouble() * (high - low)
        }

        private fun executeReadValue(step: MacroStep.ReadValue, minecraft: Minecraft, variables: MutableMap<String, Any?>): Boolean {
            val player = minecraft.player ?: return false
            val globals = MacrosModule.INSTANCE.globalVariables()
            if (step.targetsGlobal() && globals.definition(step.globalVariableId()) == null) return false
            fun slotStack(): ItemStack? = findSlot(minecraft.gui.screen(), step.slotId())?.item
            val value: Any? = when (step.source()) {
                MacroStep.ReadValue.Source.LAST_CHAT_LINE -> lastChat
                MacroStep.ReadValue.Source.LAST_CHAT_NUMBER -> MacroFlowRules.parseFirstNumber(lastChat) ?: 0.0
                MacroStep.ReadValue.Source.HELD_ITEM_NAME -> player.mainHandItem.let { if (it.isEmpty) "" else SkyblockItems.realName(it) }
                MacroStep.ReadValue.Source.HELD_ITEM_COUNT -> player.mainHandItem.count.toDouble()
                // A slot that is not there yet (a menu still loading) retries for 5 seconds instead of reading nothing.
                MacroStep.ReadValue.Source.SLOT_ITEM_NAME -> (slotStack() ?: return false).let { if (it.isEmpty) "" else SkyblockItems.realName(it) }
                MacroStep.ReadValue.Source.SLOT_ITEM_COUNT -> (slotStack() ?: return false).count.toDouble()
                MacroStep.ReadValue.Source.SLOT_LORE_NUMBER ->
                    MacroFlowRules.parseFirstNumber((slotStack() ?: return false).let { SkyblockItems.loreLines(it).joinToString("\n") }) ?: 0.0
                MacroStep.ReadValue.Source.SIDEBAR_TEXT -> ScoreboardSnapshotCapture.sidebarText(minecraft.level?.scoreboard, true)
                MacroStep.ReadValue.Source.SIDEBAR_LINE -> sidebarLine(minecraft, step.slotId())
                MacroStep.ReadValue.Source.SIDEBAR_LINE_NUMBER -> MacroFlowRules.parseFirstNumber(sidebarLine(minecraft, step.slotId())) ?: 0.0
                MacroStep.ReadValue.Source.PLAYER_X -> player.x
                MacroStep.ReadValue.Source.PLAYER_Y -> player.y
                MacroStep.ReadValue.Source.PLAYER_Z -> player.z
                MacroStep.ReadValue.Source.PLAYER_HEALTH -> player.health.toDouble()
                MacroStep.ReadValue.Source.PLAYER_YAW -> net.minecraft.util.Mth.wrapDegrees(player.yRot).toDouble()
                MacroStep.ReadValue.Source.PLAYER_PITCH -> player.xRot.toDouble()
                MacroStep.ReadValue.Source.CHAT_CAPTURE -> chatCapture(step, minecraft)
                MacroStep.ReadValue.Source.UNIX_SECONDS -> (System.currentTimeMillis() / 1000L).toDouble()
                MacroStep.ReadValue.Source.RUN_SECONDS -> (System.nanoTime() - startedNanos) / 1_000_000_000.0
            }
            if (step.targetsGlobal()) return globals.setValue(step.globalVariableId(), value)
            variables[step.name()] = value
            return true
        }

        /** Group [MacroStep.ReadValue.slotId] of the pattern's first match in the newest chat line; blank when there is none. */
        private fun chatCapture(step: MacroStep.ReadValue, minecraft: Minecraft): String {
            val regex = try {
                java.util.regex.Pattern.compile(step.pattern(), java.util.regex.Pattern.CASE_INSENSITIVE)
            } catch (_: java.util.regex.PatternSyntaxException) {
                if (notices.add("bad-regex")) message(minecraft, "A Read into variable block has an invalid pattern and read nothing.")
                return ""
            }
            val matcher = regex.matcher(lastChat)
            if (!matcher.find()) return ""
            return if (step.slotId() <= matcher.groupCount()) matcher.group(step.slotId()) ?: "" else ""
        }

        /** Line [number] (1-based, the title is line 0) of the sidebar as plain text, or "" when there is none. */
        private fun sidebarLine(minecraft: Minecraft, number: Int): String {
            val rows = ScoreboardSnapshotCapture.sidebarRows(minecraft.level?.scoreboard)
            return if (number < 0 || number >= rows.size) "" else ChatText.plain(rows[number])
        }

        private fun executeLookAtMob(step: MacroStep.LookAtMob, minecraft: Minecraft, now: Long,
            variables: MutableMap<String, Any?>): Boolean {
            val level = minecraft.level ?: return false
            val player = minecraft.player ?: return false
            val target = nearestMob(step, level, player)
            if (target == null) {
                // WAIT_THEN_STOP rides the normal 5 second retry; SKIP just moves on.
                if (step.onMissing() == MacroStep.LookAtMob.OnMissing.WAIT_THEN_STOP) return false
                log(macro, "LOOK_AT_MOB none found; skipped")
                return true
            }
            if (step.storeName().isNotEmpty()) variables[step.storeName()] = MobIds.label(target)
            viewEntity = target
            viewUntilNanos = now + step.maxMillis() * 1_000_000L
            viewOwner = this
            viewLook.lookAtEntity(target, 0.5, 0.0, 0.0, false)
            log(macro, "LOOK_AT_MOB type=${BuiltInRegistries.ENTITY_TYPE.getKey(target.type)} maxMs=${step.maxMillis()}")
            return true
        }

        private fun nearestMob(step: MacroStep.LookAtMob, level: net.minecraft.client.multiplayer.ClientLevel,
            player: net.minecraft.client.player.LocalPlayer): Entity? {
            val name = MobNames.normalize(step.mobName())
            val wantedType = step.entityType().trim().let { if (it.isEmpty()) null else Identifier.tryParse(MobIds.normalize(it)) }
            val rangeSquared = step.range() * step.range()
            var best: Entity? = null
            var bestDistance = rangeSquared
            for (entity in ClientEntitySnapshot.nearby(level, player, step.range())) {
                if (entity === player || !MobNames.isCreature(entity)) continue
                if (wantedType != null && BuiltInRegistries.ENTITY_TYPE.getKey(entity.type) != wantedType) continue
                if (name.isNotEmpty() && !MobNames.matches(level, entity, name)) continue
                val distance = player.distanceToSqr(entity)
                if (distance <= bestDistance) {
                    bestDistance = distance
                    best = entity
                }
            }
            return best
        }

        private fun startEtherwarp(step: MacroStep.Etherwarp, minecraft: Minecraft, now: Long): Boolean {
            val player = minecraft.player ?: return false
            if (minecraft.gui.screen() != null) {
                if (notices.add("etherwarp-screen")) message(minecraft, "Etherwarp runs only in the world; close the current screen first.")
                return true
            }
            val key = parseKey(minecraft.options.keyShift.saveString())
            if (key == InputConstants.UNKNOWN) return false
            val target = Vec3(step.x() + 0.5, step.y() + 0.5, step.z() + 0.5)
            etherwarpTarget = target
            etherwarpSneakKey = key
            etherwarpSneakTicks = teleportEngine.startingSneakTicks(player)
            etherwarpDeadlineNanos = now + step.maxMillis() * 1_000_000L
            etherwarpStage = 1
            viewOwner = this
            acquireHeldKey(this, key)
            log(macro, "ETHERWARP start x=${step.x()} y=${step.y()} z=${step.z()} maxMs=${step.maxMillis()}")
            return true
        }

        private fun tickEtherwarp(minecraft: Minecraft, now: Long) {
            val player = minecraft.player
            val target = etherwarpTarget
            if (player == null || target == null) {
                cancelEtherwarp()
                return
            }
            if (now > etherwarpDeadlineNanos) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: Etherwarp did not land in time (hold an Etherwarp item).")
                cancelEtherwarp()
                abort("etherwarp timed out")
                return
            }
            if (etherwarpStage == 1) {
                etherwarpSneakTicks++
                viewLook.lookAtWarpPoint(target)
                if (!teleportEngine.crouchReady(etherwarpSneakTicks, player)) return
                if (viewLook.residualDegrees(player) > VIEW_AIMED_DEGREES) return
                teleportEngine.fire(minecraft, player, player.eyePosition.distanceTo(target),
                    Vec3(Math.floor(target.x) + 0.5, Math.floor(target.y) + 1.0, Math.floor(target.z) + 0.5), true)
                etherwarpStage = 2
                return
            }
            when (teleportEngine.awaitLanding(minecraft, player, ETHERWARP_BASE_REACH)) {
                TeleportEngine.Landing.FLYING -> Unit
                TeleportEngine.Landing.LANDED -> {
                    log(macro, "ETHERWARP landed")
                    cancelEtherwarp()
                    nextActionNanos = now
                }
                TeleportEngine.Landing.TIMED_OUT -> {
                    message(minecraft, "Macro '" + macro.name() + "' stopped: Etherwarp click did not move the player (hold an Etherwarp item).")
                    cancelEtherwarp()
                    abort("etherwarp did not land")
                }
            }
        }

        private fun cancelEtherwarp() {
            if (etherwarpStage == 0) return
            etherwarpStage = 0
            etherwarpTarget = null
            etherwarpSneakKey?.let { MacroRunner.releaseHeldKey(this, it) }
            etherwarpSneakKey = null
            if (viewOwner === this) {
                viewLook.release()
                viewOwner = null
            }
        }

        private fun executeLookAtBlock(step: MacroStep.LookAtBlock, minecraft: Minecraft, now: Long): Boolean {
            val player = minecraft.player ?: return false
            val point = Vec3(step.x() + 0.5, step.y() + 0.5, step.z() + 0.5)
            viewPoint = point
            viewEntity = null
            viewUntilNanos = now + step.maxMillis() * 1_000_000L
            viewOwner = this
            viewLook.lookAtWarpPoint(point)
            log(macro, "LOOK_AT_BLOCK x=${step.x()} y=${step.y()} z=${step.z()} maxMs=${step.maxMillis()} from=${player.blockPosition().toShortString()}")
            return true
        }

        private fun executeHotbarItem(step: MacroStep.HotbarItem, minecraft: Minecraft, variables: MutableMap<String, Any?>): Boolean {
            val player = minecraft.player ?: return false
            if (!MacroRuntimeRules.canSelectHotbar(minecraft.gui.screen() is AbstractContainerScreen<*>)) {
                if (notices.add("hotbar-screen")) message(minecraft, "Hotbar selection skipped while an inventory or container is open.")
                return true
            }
            val wanted = ChatText.stripForMatch(expandVariables(step.name(), variables)).lowercase(Locale.ROOT).trim()
            if (wanted.isEmpty()) return true
            for (slot in 0 until 9) {
                val stack = player.inventory.getItem(slot)
                if (stack.isEmpty) continue
                if (ChatText.stripForMatch(SkyblockItems.realName(stack)).lowercase(Locale.ROOT).contains(wanted)) {
                    player.inventory.setSelectedSlot(slot)
                    return true
                }
            }
            // A required item retries for 5 seconds (it may still be loading) and then stops the run.
            if (step.required()) return false
            log(macro, "HOTBAR_ITEM none matched; skipped")
            return true
        }

        private fun executeRunControl(step: MacroStep.RunControl, minecraft: Minecraft): Boolean {
            when (step.action()) {
                MacroStep.RunControl.Action.START_MACRO -> {
                    val target = MacrosModule.INSTANCE.macro(step.macroId())
                    if (target == null || !target.enabled() || !target.allowsIsland(HypixelModApi.currentIsland())) {
                        message(minecraft, "Macro '" + macro.name() + "' stopped: the macro to start is missing, disabled or not allowed here.")
                        abort("start macro target unavailable")
                        return false
                    }
                    var script: MacroScript? = null
                    for (candidate in target.scripts()) if (candidate.trigger() == MacroScript.Trigger.ON_CALL && candidate.steps().isNotEmpty()) {
                        script = candidate
                        break
                    }
                    MacroRunner.start(target, script ?: target.primaryKeyScript())
                }
                MacroStep.RunControl.Action.STOP_MACRO -> {
                    val id = step.macroId()
                    for (run in java.util.List.copyOf(activeRuns)) {
                        if (run !== this && run.macro.id() == id) finishRun(run, "stopped by '" + macro.name() + "'", false)
                    }
                    if (macro.id() == id) {
                        abort("stopped itself")
                        return false
                    }
                }
                MacroStep.RunControl.Action.STOP_ALL_MACROS -> {
                    for (run in java.util.List.copyOf(activeRuns)) if (run !== this) finishRun(run, "stopped by '" + macro.name() + "'", false)
                    abort("stop all macros")
                    return false
                }
                MacroStep.RunControl.Action.ENABLE_MODULE, MacroStep.RunControl.Action.DISABLE_MODULE,
                MacroStep.RunControl.Action.TOGGLE_MODULE -> {
                    val module = ModuleManager.modules().firstOrNull { it.name().equals(step.moduleName(), ignoreCase = true) }
                    if (module == null || module === MacrosModule.INSTANCE) {
                        if (notices.add("module-" + step.moduleName())) message(minecraft, "A module block was skipped: no switchable module named '" + step.moduleName() + "'.")
                        return true
                    }
                    module.setEnabled(when (step.action()) {
                        MacroStep.RunControl.Action.ENABLE_MODULE -> true
                        MacroStep.RunControl.Action.DISABLE_MODULE -> false
                        else -> !module.isEnabled()
                    })
                }
            }
            return true
        }

        private fun pressKey(step: MacroStep.Key, minecraft: Minecraft, now: Long): Boolean {
            val key = parseKey(step.key())
            if (key == InputConstants.UNKNOWN) return false
            val event = KeyEvent(key.value, 0, modifierMask(key))
            val screen = minecraft.gui.screen()
            if (screen != null) {
                if (step.hold()) {
                    val delivered = screen.keyPressed(event)
                    if (!delivered && modifierMask(key) == 0) return false
                    beginHeldKey(screen, key, delivered, now, step)
                } else {
                    if (!screen.keyPressed(event)) return false
                    (screen as GuiEventListener).keyReleased(event)
                }
            } else if (step.hold()) {
                beginHeldKey(null, key, false, now, step)
            } else {
                clickSyntheticKey(key)
            }
            return true
        }

        private fun selectHotbarSlot(slot: Int, minecraft: Minecraft): Boolean {
            val player = minecraft.player ?: return false
            if (!MacroRuntimeRules.canSelectHotbar(minecraft.gui.screen() is AbstractContainerScreen<*>)) {
                if (notices.add("hotbar-screen")) message(minecraft, "Hotbar selection skipped while an inventory or container is open.")
                return true
            }
            player.inventory.setSelectedSlot(maxOf(1, minOf(9, slot)) - 1)
            return true
        }

        private fun executeScroll(scroll: MacroStep.Scroll, minecraft: Minecraft): Boolean {
            val amount = if (scroll.direction() == MacroStep.Scroll.Direction.UP) scroll.amount().toDouble() else -scroll.amount().toDouble()
            val screen = minecraft.gui.screen()
            if (screen != null) {
                screen.mouseScrolled(minecraft.mouseHandler.getScaledXPos(minecraft.window),
                    minecraft.mouseHandler.getScaledYPos(minecraft.window), 0.0, amount)
                return true
            }
            val player = minecraft.player ?: return false
            val direction = Math.signum(amount).toInt()
            val selected = player.inventory.selectedSlot
            player.inventory.setSelectedSlot(Math.floorMod(selected - direction * scroll.amount(), 9))
            return true
        }

        private fun beginHeldKey(screen: Screen?, key: InputConstants.Key, delivered: Boolean,
            now: Long, step: MacroStep.Key) {
            val holdMillis = delay(step.holdMinMillis(), step.holdMaxMillis())
            heldKeyInput = key
            heldKeyScreen = screen
            heldKeyDeliveredToScreen = delivered
            if (screen == null) acquireHeldKey(this, key)
            heldKeyState.begin(key.value, now + holdMillis * 1_000_000L)
        }

        private fun pressMouse(step: MacroStep.MouseButton, minecraft: Minecraft, now: Long): Boolean =
            pressMouse(step.button(), step.hold(), step.holdMillis(), minecraft, now)

        private fun pressMouse(button: MacroStep.MouseButton.Button, hold: Boolean, holdMillis: Int,
            minecraft: Minecraft, now: Long): Boolean {
            if (minecraft.player == null || minecraft.gui.screen() != null) {
                if (notices.add("mouse-screen")) message(minecraft, "Mouse macro blocks run only in the world; close the current screen first.")
                return true
            }
            val mouseButton = when (button) {
                MacroStep.MouseButton.Button.LEFT -> 0
                MacroStep.MouseButton.Button.RIGHT -> 1
                MacroStep.MouseButton.Button.MIDDLE -> 2
                MacroStep.MouseButton.Button.BUTTON_4 -> 3
                MacroStep.MouseButton.Button.BUTTON_5 -> 4
                MacroStep.MouseButton.Button.BUTTON_6 -> 5
                MacroStep.MouseButton.Button.BUTTON_7 -> 6
                MacroStep.MouseButton.Button.BUTTON_8 -> 7
            }
            val key = InputConstants.Type.MOUSE.getOrCreate(mouseButton)
            if (hold) {
                heldMouseInput = key
                heldMouseUntilNanos = now + maxOf(1, holdMillis) * 1_000_000L
                acquireHeldKey(this, key)
            } else clickSyntheticKey(key)
            return true
        }

        private fun keyDisplayName(value: String?): String {
            val key = parseKey(value)
            return if (key == InputConstants.UNKNOWN) java.lang.String.valueOf(value) else key.displayName.string
        }

        private fun modifierMask(key: InputConstants.Key): Int = when (key.value) {
            InputConstants.KEY_LSHIFT, InputConstants.KEY_RSHIFT -> InputConstants.MOD_SHIFT
            InputConstants.KEY_LCONTROL, InputConstants.KEY_RCONTROL -> InputConstants.MOD_CONTROL
            InputConstants.KEY_LALT, InputConstants.KEY_RALT -> InputConstants.MOD_ALT
            InputConstants.KEY_LSUPER, InputConstants.KEY_RSUPER -> InputConstants.MOD_SUPER
            else -> 0
        }

        private fun dispatchClick(screen: AbstractContainerScreen<*>, slot: Slot, button: Int, shift: Boolean, doubleClick: Boolean): Boolean {
            val access = screen as AbstractContainerScreenAccess
            val left = access.`geileraddons$getLeftPos`()
            val top = access.`geileraddons$getTopPos`()
            val modifiers = if (shift) InputConstants.MOD_SHIFT else 0
            val event = MouseButtonEvent(left.toDouble() + slot.x + 8.0, top.toDouble() + slot.y + 8.0, MouseButtonInfo(button, modifiers))
            val accepted = screen.mouseClicked(event, doubleClick)
            screen.mouseReleased(event)
            return accepted
        }

        private fun blocked(minecraft: Minecraft, reason: String): Boolean {
            val now = System.nanoTime()
            if (reason != blockedReason) {
                blockedReason = reason
                blockedSinceNanos = now
                log(macro, "RETRY start timeoutMs=${FAILURE_TIMEOUT_NANOS / 1_000_000L} reason=$reason")
            }
            if (now - blockedSinceNanos < FAILURE_TIMEOUT_NANOS) return false
            if (recoverFromError(minecraft, reason, now)) return true
            message(minecraft, "Macro '" + macro.name() + "' stopped after 5 seconds: $reason.")
            abort(reason)
            return true
        }

        private fun waitIndefinitely(minecraft: Minecraft, reason: String) {
            val now = System.nanoTime()
            if (reason != blockedReason) {
                blockedReason = reason
                blockedSinceNanos = now
                log(macro, "WAIT indefinite reason=$reason")
            }
            if (MacroRuntimeRules.inputBlockWaitExpired(indefiniteInputBlock, blockedSinceNanos, now)) {
                message(minecraft, "Macro '" + macro.name() + "' stopped: waited 60 seconds with player input blocked ($reason).")
                abort("input block held during wait: $reason")
            }
        }

        /**
         * One visit to a Repeat Until: exits when the condition holds, else pushes one pass of [body]. Like Wait Until,
         * only chat that arrives after the loop is entered counts. False means the run stops ticking here (unknown
         * condition, empty body, delay not ready).
         */
        private fun enterRepeatUntil(step: MacroStep, until: MacroCondition, body: List<MacroStep>, cursor: Cursor,
            minecraft: Minecraft, now: Long): Boolean {
            val chatFloor = waitChatSequenceFloors.getOrPut(step) { chatSequence }
            val result = condition(until, minecraft, chatFloor, cursor.frame.variables, true)
            if (result == ConditionResult.UNKNOWN) {
                stopForUnknownCondition(minecraft, "Repeat Until")
                return false
            }
            val decision = MacroFlowRules.repeatUntil(result == ConditionResult.TRUE, body.isNotEmpty())
            if (decision == MacroFlowRules.UntilDecision.EXIT) {
                waitChatSequenceFloors.remove(step)
                cursor.frame.index++
                clearBlocked()
                return true
            }
            if (decision == MacroFlowRules.UntilDecision.EMPTY_BODY) {
                abort("Repeat Until has no steps")
                return false
            }
            if (!delayReady(step, now)) return false
            cursor.frame.index++
            frames.push(Frame(body, 0, 1, false, step, cursor.frame))
            return true
        }

        private fun clearBlocked() {
            val reason = blockedReason
            val waitedNanos = if (blockedSinceNanos == 0L) 0L else maxOf(0L, System.nanoTime() - blockedSinceNanos)
            blockedReason = null
            blockedSinceNanos = 0
            if (reason != null) log(macro, "RESUME waitedMs=${waitedNanos / 1_000_000L} reason=$reason")
        }

        private fun beginTimedInputBlock(untilNanos: Long) {
            if (inputBlockOwners.isEmpty()) clearPhysicalGameInputs()
            inputBlockOwners.add(this)
            indefiniteInputBlock = false
            inputBlockUntilNanos = maxOf(System.nanoTime() + 1_000_000L, untilNanos)
            nextActionNanos = inputBlockUntilNanos
        }

        private fun beginIndefiniteInputBlock() {
            if (inputBlockOwners.isEmpty()) clearPhysicalGameInputs()
            inputBlockOwners.add(this)
            indefiniteInputBlock = true
            inputBlockUntilNanos = 0
        }

        private fun releaseInputBlock() {
            inputBlockOwners.remove(this)
            inputBlockUntilNanos = 0
            indefiniteInputBlock = false
        }

        private fun delayReady(step: MacroStep, now: Long): Boolean {
            if (pendingDelayStep !== step) {
                pendingDelayStep = step
                nextActionNanos = now + delay(step.delayMin(), step.delayMax()) * 1_000_000L
                return false
            }
            if (now < nextActionNanos) return false
            pendingDelayStep = null
            return true
        }

        private fun releaseHeldKey() {
            if (!heldKeyState.isScheduled()) return
            val key = heldKeyInput
            val screen = heldKeyScreen
            val delivered = heldKeyDeliveredToScreen
            heldKeyState.clear()
            heldKeyInput = null
            heldKeyScreen = null
            heldKeyDeliveredToScreen = false
            if (key == null) return
            val event = KeyEvent(key.value, 0, modifierMask(key))
            if (screen != null && delivered) (screen as GuiEventListener).keyReleased(event)
            if (screen == null) MacroRunner.releaseHeldKey(this, key)
        }

        private fun releaseHeldMouse() {
            val key = heldMouseInput
            heldMouseInput = null
            heldMouseUntilNanos = 0
            if (key != null) MacroRunner.releaseHeldKey(this, key)
        }

        private fun releaseView() {
            if (viewUntilNanos > 0 && viewOwner === this) {
                viewLook.release()
                viewOwner = null
            }
            viewUntilNanos = 0
            viewEntity = null
            viewPoint = null
        }

        fun releaseAllInputs() {
            cancelEtherwarp()
            releaseHeldKey()
            releaseHeldMouse()
            releaseInputBlock()
            releaseView()
        }

        private fun abort(reason: String) = finishRun(this, reason, false)

        private fun stopForUnknownCondition(minecraft: Minecraft, nodeName: String) {
            val notice = "$nodeName needs current client data; this macro was stopped because the value is missing or stale."
            message(minecraft, "Macro '" + macro.name() + "' stopped: $notice")
            log(macro, "STOPPED: unknown condition in $nodeName")
            abort("unknown condition in $nodeName")
        }

        private fun pauseForUnknownStep(minecraft: Minecraft, step: MacroStep.Unknown, frame: Frame) {
            val type = step.originalType()
            pausedReason = if (step.depthLimited()) "a block exceeds the supported nesting depth"
                else "this build does not recognize block type '$type'"
            pausedAtUnknown = step
            pausedFrame = frame
            releaseAllInputs()
            clearBlocked()
            message(minecraft, "Macro '" + macro.name() + "' paused at a preserved block: $pausedReason. " +
                "Open the editor to inspect its raw data, then remove or replace it before resuming.")
            log(macro, "PAUSED: preserved unknown step $type")
        }
    }

    internal class Frame(
        val steps: List<MacroStep>,
        var index: Int,
        var repeatsRemaining: Int,
        val repeatFrame: Boolean,
        val repeatUntil: MacroStep?,
        val variables: MutableMap<String, Any?>,
        val functionPath: Set<String>,
        val macroPath: Set<Int>,
        val callDepth: Int,
        val eventScriptId: String?,
        val returnCaller: Frame?,
    ) {
        var pendingCall: MacroStep? = null
        /** Set on the body frame of a Try / on error split: the stack to run instead when a block in the body fails. */
        var errorSteps: List<MacroStep>? = null
        var errorVariable: String = ""

        constructor(steps: List<MacroStep>, index: Int, repeatsRemaining: Int, repeatFrame: Boolean) :
            this(steps, index, repeatsRemaining, repeatFrame, null, HashMap(), java.util.Set.of<String>(), java.util.Set.of<Int>(), 0, null, null)

        constructor(steps: List<MacroStep>, index: Int, repeatsRemaining: Int, repeatFrame: Boolean,
            repeatUntil: MacroStep?) :
            this(steps, index, repeatsRemaining, repeatFrame, repeatUntil, HashMap(), java.util.Set.of<String>(), java.util.Set.of<Int>(), 0, null, null)

        constructor(steps: List<MacroStep>, index: Int, repeatsRemaining: Int, repeatFrame: Boolean,
            repeatUntil: MacroStep?, parent: Frame) :
            this(steps, index, repeatsRemaining, repeatFrame, repeatUntil, parent.variables, parent.functionPath,
                parent.macroPath, parent.callDepth, parent.eventScriptId, null)

        init {
            // The primary constructor mirrors the full Java frame state used for nested macro/function calls.
        }
    }

    internal data class Cursor(val frame: Frame, val step: MacroStep)
}

