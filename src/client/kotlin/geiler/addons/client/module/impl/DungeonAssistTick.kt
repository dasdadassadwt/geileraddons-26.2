package geiler.addons.client.module.impl

import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonGuideSegments
import geiler.addons.client.dungeon.f7.F7Support
import geiler.addons.client.dungeon.score.DungeonScoreState
import geiler.addons.client.dungeon.score.ScoreTitleTracker
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.INSTANCE
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.diagnosticScanCompleteness
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.diagnosticToken
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.invincibilityEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.lividEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.playLocalSound
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.puzzleRuntimeActive
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.runSplitsEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.scorerEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.splitTimingActive
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.terminalStatsEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.terminalTitlesEnabled
import net.minecraft.client.Minecraft

/** Drops the cached board facing and, with it, the old level it was found in. */
internal fun DungeonAssistModule.clearTicTacToeFacing() {
    cachedTicTacToeFacingLevel = null
    cachedTicTacToeFacingRoom = null
    cachedTicTacToeFacing = null
}

internal fun DungeonAssistModule.recordPuzzleDiagnostics(clientTick: Long) {
    val module = DungeonPuzzleSolversModule.INSTANCE
    val enabled = module.isEnabled()
    GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, module.name(), enabled)
    if (!enabled) {
        lastPuzzleDiagnosticTick = Long.MIN_VALUE
        lastPuzzleDiagnosticStatus = null
        setPuzzleScanState(Minecraft.getInstance(), "inactive", "Puzzle Solvers module is disabled.")
        return
    }
    val client = Minecraft.getInstance()
    if (!client.isSameThread) return
    val floor = DungeonContextTracker.currentFloor()
    val room = puzzleObserver.currentPuzzleRoomDisplayName(client)
    val selected = if (puzzleLines.isEmpty()) "none" else puzzleLines.first()
    val guidanceLineCount = maxOf(0, puzzleLines.size - 1)
    val guidance = diagnosticGuidance()
    val timer = puzzleObserver.quizTimerSnapshot()
    val timerBucket = if (timer.remainingTicks() <= 0) 0 else (timer.remainingTicks() + 99) / 100
    val status = "enabled=true dungeon=${DungeonContextTracker.inDungeon()} " +
        "clear=${DungeonContextTracker.isClearPhase()} preBoss=${DungeonContextTracker.isMobEspPhase()} " +
        "floor=${floor?.displayName() ?: "unknown"} " +
        "room=${diagnosticToken(room, 64)} " +
        "enabledSolvers=${module.enabledSolverIds().stream().sorted().toList().joinToString(",")} " +
        "selected=${diagnosticToken(selected, 32)} " +
        "scanStatus=${diagnosticToken(lastPuzzleScanStatus, 16)} " +
        "scanComplete=${diagnosticScanCompleteness(lastPuzzleScanStatus)} " +
        "scanReason=${diagnosticToken(lastPuzzleScanReason, 120)} " +
        "guidanceLines=$guidanceLineCount guidance=$guidance " +
        "guidanceOmitted=${maxOf(0, guidanceLineCount - 3)} " +
        "quizTimer=${if (timer.stage() > 0 && timer.remainingTicks() > 0) "running" else "idle"} " +
        "quizStage=${timer.stage()} quizSecondsBucket=$timerBucket " +
        "quizState=${puzzleObserver.quizDiagnosticSummary()} " +
        "waterBoardState=${puzzleObserver.waterBoardDiagnosticSummary()} " +
        "ticTacToeState=${puzzleObserver.ticTacToeDiagnosticSummary()} " +
        "boulderState=${puzzleObserver.boulderDiagnosticSummary()} " +
        "icePathState=${puzzleObserver.icePathDiagnosticSummary()} " +
        "tpMazeState=${puzzleObserver.tpMazeDiagnosticSummary(client)} " +
        "render=${diagnosticToken(lastPuzzleDiagnosticRender, 160)} " +
        "waterHud=${diagnosticToken(lastWaterBoardHudRender, 64)} " +
        "event=${diagnosticToken(lastPuzzleDiagnosticEvent, 120)}"
    val changed = status != lastPuzzleDiagnosticStatus
    val elapsed = if (lastPuzzleDiagnosticTick == Long.MIN_VALUE) Long.MAX_VALUE
        else maxOf(0L, clientTick - lastPuzzleDiagnosticTick)
    if (changed && elapsed < 20) {
        coalescedPuzzleDiagnosticChanges++
        return
    }
    if (changed || elapsed >= 100) {
        GeilerAddonsLog.write(
            Category.F7,
            module.name(),
            clientTick,
            "STATUS $status coalescedChanges=$coalescedPuzzleDiagnosticChanges",
        )
        lastPuzzleDiagnosticStatus = status
        lastPuzzleDiagnosticTick = clientTick
        coalescedPuzzleDiagnosticChanges = 0
    }
}

internal fun DungeonAssistModule.diagnosticGuidance(): String {
    if (puzzleLines.size <= 1) return "none"
    return puzzleLines.stream().skip(1).limit(3)
        .map { line -> diagnosticToken(line, 96) }
        .collect(java.util.stream.Collectors.joining(" / "))
}

internal fun DungeonAssistModule.setPuzzleScanState(client: Minecraft?, status: String, reason: String) {
    if (client == null || !client.isSameThread) return
    lastPuzzleScanStatus = status
    lastPuzzleScanReason = reason
}

internal fun DungeonAssistModule.notePuzzleDiagnosticEvent(event: String) {
    lastPuzzleDiagnosticEvent = diagnosticToken(event, 120)
}

internal fun DungeonAssistModule.tickInternal(clientTick: Long, nowNanos: Long) {
    lastClientTick = maxOf(0L, clientTick)
    DungeonScoreState.core.paulOverride = when (scorePaulBonus.value()) {
        "YES" -> true
        "NO" -> false
        else -> null
    }
    DungeonScoreState.tick(Minecraft.getInstance())
    val inDungeon = DungeonContextTracker.inDungeon()
    val floor = DungeonContextTracker.currentFloor()
    val client = Minecraft.getInstance()
    splitEntryBuffer.discardIfStale(inDungeon, floor, client.level, client.connection, nowNanos)
    if (splitTimingActive()) {
        val wasRunning = splitTracker.running()
        if (floor != null) splitTracker.tickContext(floor)
        else if (!inDungeon) splitTracker.tickContext(null)
        if (wasRunning && !splitTracker.running() && runSplitsEnabled()) {
            DungeonRunSplitsModule.INSTANCE.recordReset(if (floor == null) "left_dungeon" else "floor_changed")
        }
    } else {
        splitEntryBuffer.clear()
        splitTracker.reset()
    }
    if (invincibilityEnabled()) maskTimers.tick(inDungeon)
    else {
        maskTimers.tick(false)
        pendingProcAlert = null
    }
    if (lividEnabled()) lividTracker.tick(inDungeon && floor != null && floor.number() == 5)
    else lividTracker.tick(false)
    if (!terminalStatsEnabled() && !terminalTitlesEnabled()) terminals.reset()
    if (!inDungeon) {
        if (wasInDungeon) reset()
        wasInDungeon = false
        setPuzzleScanState(client, "inactive", "Dungeon context is inactive.")
        clearPuzzleGuidance()
        return
    }
    wasInDungeon = true
    if (splitTimingActive()) {
        val pendingEntry = splitEntryBuffer.consumeIfReady(
            true,
            floor,
            client.level,
            client.connection,
            nowNanos,
        )
        if (pendingEntry != null) {
            val priorState = splitStartPriorState()
            if (splitTracker.observe(
                    pendingEntry.floor, "ENTRY", pendingEntry.capturedAtNanos, pendingEntry.clientTick,
                    pendingEntry.serverPingPackets, pendingEntry.serverTickCount,
                ) && runSplitsEnabled()
            ) {
                DungeonRunSplitsModule.INSTANCE.recordEntryStart(
                    clientTick, pendingEntry.floor, "buffered", priorState,
                )
            }
            DungeonHelperModule.INSTANCE.observePhaseOutput(
                pendingEntry.floor, DungeonGuideSegments.Event("ENTRY", "Run countdown chat"),
            )
        }
    }
    if (puzzleRuntimeActive()) updatePuzzleGuidance(clientTick, nowNanos)
    else {
        setPuzzleScanState(client, "inactive", "Puzzle runtime gate is inactive.")
        clearPuzzleGuidance()
    }
    if (!scorerEnabled() || !scoreAlertsEnabled.value()) DungeonScorerModule.INSTANCE.clearAlert()
    if (scorerEnabled()) {
        val core = DungeonScoreState.core
        DungeonScorerModule.INSTANCE.traceInputs(
            { core.summary() },
            { "SCORE_INPUTS tick=$clientTick ${core.summary()} paulLookup=${DungeonScoreState.paulStatus()}" },
        )
    }
}

/** A new live score arrived (client thread): fires the 270 and 300 titles and chat lines, once per run each. */
internal fun DungeonAssistModule.onScoreChanged(score: Int) {
    if (!scorerEnabled() || !DungeonContextTracker.inDungeon()) return
    for (threshold in scoreTitles.update(score)) {
        if (scoreAlertsEnabled.value()) {
            val template = scoreAlertText.value().trim()
            val notice = (if (template.isEmpty()) "Score {score}" else template)
                .replace("{score}", threshold.toString())
            DungeonScorerModule.INSTANCE.showAlert(notice, lastClientTick + scoreAlertDurationTicks.intValue())
            val configuredSoundId = scoreAlertSoundId.value()
            val soundResult = if (scoreAlertSound.value()) playLocalSound(configuredSoundId, 1.0f) else "disabled"
            DungeonScorerModule.INSTANCE.recordSoundOutcome(lastClientTick, soundResult, configuredSoundId)
        }
        val chatEnabled = if (threshold == ScoreTitleTracker.FIRST) scoreChat270.value() else scoreChat300.value()
        if (chatEnabled) {
            val core = DungeonScoreState.core
            F7Support.message(
                "§b$score §ascore reached in §6${core.elapsedTime} §8|| §e${core.floor?.displayName() ?: "?"}§8.",
            )
            DungeonScorerModule.INSTANCE.recordChat(threshold, score)
        }
    }
}

internal fun DungeonAssistModule.releaseLivid(reason: String) {
    if (lividTracker.released() && lividTracker.matchedEntityId() < 0) return
    lividTracker.releaseTarget()
    lividMissingTicks = 0
    publishedLividTarget = null
    lastLividDiagnosticEvent = "release=$reason"
    GeilerAddonsLog.write(
        Category.F7, DungeonLividSolverModule.INSTANCE.name(), lastClientTick, "RELEASE reason=$reason",
    )
}
