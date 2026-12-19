package geiler.addons.client.module.impl

import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonSplitPersonalBestBook
import geiler.addons.client.dungeon.DungeonSplitTimeMode
import geiler.addons.client.dungeon.helpers.DungeonBlazeOverlay
import geiler.addons.client.dungeon.helpers.DungeonBoulderRules
import geiler.addons.client.dungeon.helpers.DungeonLividTracker
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver
import geiler.addons.client.dungeon.helpers.DungeonPuzzlePersonalBestStore
import geiler.addons.client.dungeon.helpers.DungeonPuzzleTimingTracker
import geiler.addons.client.dungeon.helpers.DungeonPuzzleVisualRenderer
import geiler.addons.client.dungeon.helpers.DungeonSplitTracker
import geiler.addons.client.dungeon.helpers.DungeonTpMazeRenderGeometry
import geiler.addons.client.dungeon.helpers.ServerTickClock
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.dungeon.helpers.SpiritLeapSelection
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.INSTANCE
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.diagnosticToken
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.invincibilityEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.lividEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.lividFloorFiveBoss
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.runSplitsEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.solverEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.spiritLeapMenuHeads
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.terminalStatsEnabled
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.DurationText
import java.util.ArrayList
import java.util.Locale
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.TextColor
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal fun DungeonAssistModule.renderIcePath(context: LevelRenderContext, client: Minecraft): String {
    if (client.gameRenderer == null) return "skipped=renderer-unavailable"
    val path = puzzleObserver.icePathRenderPath(client)
    val points = path.points()
    if (points.size < 2) return "points=${points.size} segments=0"
    val camera = client.gameRenderer.mainCamera().position()
    val pose = context.poseStack()
    val buffers = WorldRenderBuffer.current()
    val color = DungeonPuzzleSolversModule.icePathColor.argb()
    for (index in 0 until points.size - 1) {
        val from = points[index]
        val to = points[index + 1]
        EspRenderer.renderLine(
            pose, buffers,
            from.x - camera.x(), from.y - camera.y(), from.z - camera.z(),
            to.x - camera.x(), to.y - camera.y(), to.z - camera.z(),
            color, 4.5f, true,
        )
    }
    GeilerAddonsRenderTypes.endBatches(buffers)
    return "points=${points.size} segments=${points.size - 1}"
}

internal fun DungeonAssistModule.renderBoulderTarget(context: LevelRenderContext, client: Minecraft): Int {
    if (client.gameRenderer == null) return 0
    val targets = puzzleObserver.boulderTargets(
        client, DungeonPuzzleSolversModule.showAllBoulderClicks.value(),
    )
    if (targets.isEmpty()) return 0
    val camera = client.gameRenderer.mainCamera().position()
    val pose = context.poseStack()
    val buffers = WorldRenderBuffer.current()
    val color = DungeonPuzzleSolversModule.boulderColor.argb()
    val style = DungeonPuzzleVisualRenderer.boxStyle(DungeonPuzzleSolversModule.boulderStyle.value())
    val fillAlpha = (color ushr 24) / 2
    val fill: Int = when (style) {
        DungeonPuzzleVisualRenderer.BoxStyle.OUTLINE -> 0
        DungeonPuzzleVisualRenderer.BoxStyle.FILLED_OUTLINE -> (color and 0x00FFFFFF) or (fillAlpha shl 24)
        else -> color
    }
    val outline: Int = if (style == DungeonPuzzleVisualRenderer.BoxStyle.FILLED) 0 else color
    for (target in targets) {
        if (target == null || target.renderPosition() == null) continue
        val position = target.renderPosition() ?: continue
        EspRenderer.renderBox(
            pose, buffers,
            position.x() - camera.x(), position.y() - camera.y(), position.z() - camera.z(),
            1.0, 1.0, 1.0, fill, outline, 2.5f, false,
        )
    }
    GeilerAddonsRenderTypes.endBatches(buffers)
    return targets.size
}

internal fun DungeonAssistModule.renderTicTacToeTarget(context: LevelRenderContext, client: Minecraft): Int {
    val targets = puzzleObserver.ticTacToeVisualTargets(client)
    val target = targets.currentO() ?: return 0
    val roomIdentity = lastPuzzleTimingRoomIdentity ?: return 0
    // a board not found yet is looked for again: its item frames may load after the room does
    if (cachedTicTacToeFacing == null || cachedTicTacToeFacingLevel !== client.level || roomIdentity != cachedTicTacToeFacingRoom) {
        cachedTicTacToeFacingLevel = client.level
        cachedTicTacToeFacingRoom = roomIdentity
        cachedTicTacToeFacing = findTicTacToeBoardFacing(client, target)
    }
    val facing = cachedTicTacToeFacing ?: return 0
    val camera = client.gameRenderer.mainCamera().position()
    val rendered = if (renderTicTacToePlate(context, camera, facing, target, 0x8055FF55.toInt(), 0xFF55FF55.toInt()))
        1 else 0
    GeilerAddonsRenderTypes.endBatches(WorldRenderBuffer.current())
    return rendered
}

internal fun DungeonAssistModule.renderTicTacToePlate(
    context: LevelRenderContext,
    camera: Vec3,
    facing: Direction,
    target: DungeonPuzzleObserver.WorldBlock?,
    fillColor: Int,
    outlineColor: Int,
): Boolean {
    if (target == null) return false
    val markerSize = 0.82
    val markerDepth = 0.04
    val centerX = target.x() + 0.5 - facing.stepX * 0.49
    val centerY = target.y() + 0.5 - facing.stepY * 0.49
    val centerZ = target.z() + 0.5 - facing.stepZ * 0.49
    val sizeX = if (facing.axis == Direction.Axis.X) markerDepth else markerSize
    val sizeY = if (facing.axis == Direction.Axis.Y) markerDepth else markerSize
    val sizeZ = if (facing.axis == Direction.Axis.Z) markerDepth else markerSize
    EspRenderer.renderBox(
        context.poseStack(), WorldRenderBuffer.current(),
        centerX - sizeX / 2.0 - camera.x(), centerY - sizeY / 2.0 - camera.y(),
        centerZ - sizeZ / 2.0 - camera.z(), sizeX, sizeY, sizeZ,
        fillColor, outlineColor, 2.5f, false,
    )
    return true
}

internal fun DungeonAssistModule.findTicTacToeBoardFacing(
    client: Minecraft,
    target: DungeonPuzzleObserver.WorldBlock,
): Direction? {
    val level = client.level ?: return null
    val targetCellBounds = AABB(
        target.x() - 0.1, target.y() - 0.1, target.z() - 0.1,
        target.x() + 1.1, target.y() + 1.1, target.z() + 1.1,
    )
    for (frame in level.getEntities(
        EntityTypeTest.forClass(ItemFrame::class.java), targetCellBounds,
    ) { entity -> !entity.isRemoved && entity.isAlive }) {
        val facing = frame.direction
        if (facing != null) return facing
    }
    val boardBounds = AABB(
        target.x() - 2.5, target.y() - 2.5, target.z() - 2.5,
        target.x() + 3.5, target.y() + 3.5, target.z() + 3.5,
    )
    val targetCenterX = target.x() + 0.5
    val targetCenterY = target.y() + 0.5
    val targetCenterZ = target.z() + 0.5
    var nearestDistanceSquared = Double.MAX_VALUE
    var nearestFacing: Direction? = null
    for (frame in level.getEntities(
        EntityTypeTest.forClass(ItemFrame::class.java), boardBounds,
    ) { entity -> !entity.isRemoved && entity.isAlive && entity.item.`is`(Items.FILLED_MAP) }) {
        val dx = frame.x - targetCenterX
        val dy = frame.y - targetCenterY
        val dz = frame.z - targetCenterZ
        val distanceSquared = dx * dx + dy * dy + dz * dz
        if (distanceSquared < nearestDistanceSquared) {
            nearestDistanceSquared = distanceSquared
            nearestFacing = frame.direction
        }
    }
    return nearestFacing
}

internal fun DungeonAssistModule.blazeSettings(): DungeonBlazeOverlay.Settings {
    return DungeonBlazeOverlay.Settings.of(
        DungeonPuzzleSolversModule.blazeNextLine.value(), DungeonPuzzleSolversModule.blazeLineCount.intValue(),
        DungeonPuzzleSolversModule.blazeLineWidth.value(),
        DungeonPuzzleVisualRenderer.boxStyle(DungeonPuzzleSolversModule.blazeStyle.value()),
        DungeonPuzzleSolversModule.blazeFirstColor.argb(), DungeonPuzzleSolversModule.blazeSecondColor.argb(),
        DungeonPuzzleSolversModule.blazeThirdColor.argb(), DungeonPuzzleSolversModule.blazeOtherColor.argb(),
        DungeonPuzzleSolversModule.blazeSendComplete.value(),
    )
}

internal fun DungeonAssistModule.puzzleVisualSettings(): DungeonPuzzleVisualRenderer.Settings {
    return DungeonPuzzleVisualRenderer.Settings(
        DungeonPuzzleVisualRenderer.WaterSettings(
            DungeonPuzzleSolversModule.waterBoardTracer.value(),
            DungeonPuzzleSolversModule.waterBoardTracerFirstColor.argb(),
            DungeonPuzzleSolversModule.waterBoardTracerSecondColor.argb(),
        ),
        DungeonPuzzleVisualRenderer.CreeperSettings(
            DungeonPuzzleVisualRenderer.boxStyle(DungeonPuzzleSolversModule.creeperBeamStyle.value()),
            DungeonPuzzleSolversModule.creeperBeamTracer.value(), DungeonPuzzleSolversModule.creeperBeamAlpha.value(),
        ),
        DungeonPuzzleVisualRenderer.WeirdosSettings(
            DungeonPuzzleVisualRenderer.boxStyle(DungeonPuzzleSolversModule.weirdosStyle.value()),
            DungeonPuzzleSolversModule.weirdosCorrectColor.argb(), DungeonPuzzleSolversModule.weirdosWrongColor.argb(),
        ),
        DungeonPuzzleVisualRenderer.QuizSettings(
            DungeonPuzzleSolversModule.quizColor.argb(), DungeonPuzzleSolversModule.quizDepth.value(),
        ),
    )
}

internal fun DungeonAssistModule.renderTpMazeLinks(
    context: LevelRenderContext,
    client: Minecraft,
    cameraPosition: Vec3,
    tracerStart: Vec3,
): String {
    if (client.gameRenderer == null) return "renderer-unavailable"
    val level = client.level ?: return "world-unavailable"
    val padVisuals = puzzleObserver.tpMazePadVisuals(client)
    val segments = puzzleObserver.tpMazeRenderSegments(client, false, tpMazeTracer.value(), tracerStart)
    if (padVisuals.isEmpty() && segments.isEmpty()) return "pads=0 tracer=0"
    val pose = context.poseStack()
    val buffers = WorldRenderBuffer.current()
    var renderedPads = 0
    for (pad in padVisuals) {
        val position = pad.position() ?: continue
        val blockPos = BlockPos(position.x, position.y, position.z)
        if (!ClientChunks.isLoaded(level, blockPos)) continue
        val state = level.getBlockState(blockPos)
        if (!state.`is`(Blocks.END_PORTAL_FRAME)) continue
        val bounds = state.getShape(level, blockPos).bounds()
        val style = DungeonTpMazeRenderGeometry.padStyle(
            pad.visited(), pad.candidate(), pad.remainingCandidates(),
        )
        val color = when (style) {
            DungeonTpMazeRenderGeometry.PadStyle.VISITED -> tpMazeVisitedColor.argb()
            DungeonTpMazeRenderGeometry.PadStyle.SINGLE_CANDIDATE -> tpMazeSingleCandidateColor.argb()
            DungeonTpMazeRenderGeometry.PadStyle.MULTIPLE_CANDIDATES -> tpMazeMultipleCandidateColor.argb()
            else -> 0x80FFFFFF.toInt()
        }
        EspRenderer.renderBox(
            pose, buffers,
            blockPos.x + bounds.minX - cameraPosition.x(),
            blockPos.y + bounds.minY - cameraPosition.y(),
            blockPos.z + bounds.minZ - cameraPosition.z(),
            bounds.xsize, bounds.ysize, bounds.zsize, color, color, 1.5f,
            DungeonTpMazeRenderGeometry.depthTested(style),
        )
        renderedPads++
    }
    for (segment in segments) {
        val from = segment.from ?: continue
        val to = segment.to ?: continue
        EspRenderer.renderLine(
            pose, buffers,
            from.x - cameraPosition.x(), from.y - cameraPosition.y(), from.z - cameraPosition.z(),
            to.x - cameraPosition.x(), to.y - cameraPosition.y(), to.z - cameraPosition.z(),
            tpMazeTracerColor.argb(), 2.5f, DungeonTpMazeRenderGeometry.tracerDepthTested(),
        )
    }
    GeilerAddonsRenderTypes.endBatches(buffers)
    return "pads=$renderedPads/${padVisuals.size} tracerSegments=${segments.size},tracerDepthTested=true"
}

internal fun DungeonAssistModule.blazeVisualGuidanceActive(): Boolean =
    solverEnabled("BLAZE") && DungeonContextTracker.isMobEspPhase() && puzzleLines.isNotEmpty() &&
        "Blaze" == puzzleLines.first()

internal fun DungeonAssistModule.boulderVisualGuidanceActive(): Boolean {
    if (!solverEnabled("BOULDER")) return false
    val activePuzzleName = if (puzzleLines.isEmpty()) null else puzzleLines.first()
    return DungeonBoulderRules.shouldRenderTarget("AUTO", activePuzzleName)
}

internal fun DungeonAssistModule.publishHudSnapshots() {
    val lividModule = DungeonLividSolverModule.INSTANCE
    GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, lividModule.name(), lividModule.isEnabled())
    if (!DungeonContextTracker.inDungeon()) {
        publishedLividTarget = null
        publishLividTitle(lividModule, null)
        DungeonRunSplitsModule.INSTANCE.clearSnapshots()
        DungeonRunSplitsModule.INSTANCE.publishSplitRows(
            null, emptyList(), lastClientTick, false, null, ServerTickClock.count(),
        )
        DungeonLividSolverModule.INSTANCE.clearHudLines()
        DungeonInvincibilityTimerModule.INSTANCE.publishReadings(emptyList())
        DungeonTerminalStatsModule.INSTANCE.clearHudLines()
        val terminalCounts = terminals.counts()
        DungeonTerminalStatsDiagnostics.recordStatus(
            lastClientTick, terminalStatsEnabled(), false, null, terminalBreakdownEnabled.value(),
            terminalSelfOnly.value(), terminalCounts.getOrDefault("terminal", 0),
            terminalCounts.getOrDefault("lever", 0), terminalCounts.getOrDefault("device", 0),
            terminals.perPlayer().size, 0,
        )
        recordLeapStatus()
        recordLividDiagnostics()
        return
    }
    val now = System.nanoTime()
    val floor = DungeonContextTracker.currentFloor()
    var splitRows: List<DungeonSplitTracker.Split> = emptyList()
    if (runSplitsEnabled() && showSplits.value()) {
        splitRows = splitTracker.snapshot(now, lastClientTick, serverPingPacketCount, ServerTickClock.count())
    }
    DungeonRunSplitsModule.INSTANCE.publishSplitRows(
        floor, splitRows, lastClientTick, splitTracker.running(), splitTracker.currentId(), ServerTickClock.count(),
    )

    val lividLines = ArrayList<String>()
    var lividTitleColor = 0xFFFFD24A.toInt()
    val lividClient = Minecraft.getInstance()
    val lividPlayer = lividClient.player
    val lividBlinded = lividPlayer?.hasEffect(MobEffects.BLINDNESS) == true
    val selectedTarget = if (lividEnabled() && livid.value() && floor != null && floor.number() == 5)
        lividSelectedTarget(lividBlinded) else null
    publishedLividTarget = selectedTarget
    publishLividTitle(lividModule, selectedTarget)
    if (lividEnabled() && livid.value() && floor != null && floor.number() == 5) {
        if (lividModule.showTargetTitle() && selectedTarget != null) {
            val colorName = selectedTarget.colorName
            if (colorName != null) {
                lividLines.add(DungeonLividSolverModule.lividLabel(colorName))
                lividTitleColor = if (lividModule.useTargetColor()) selectedTarget.colorArgb
                    else lividModule.tracerColorArgb()
            }
        }
        if (DungeonLividSolverModule.showTimer.value() && lividTracker.timerVisible(lividFloorFiveBoss())) {
            lividLines.add(
                "Livid invulnerability · ${DurationText.ticks(lividTracker.invulnerabilityTicks().toLong())}",
            )
        }
    }
    lividModule.publishHudLines(lividLines, lividTitleColor)

    val invincibilityReadings = if (invincibilityEnabled()) {
        maskTimers.snapshot(showBonzo.value(), showSpirit.value(), showPhoenix.value())
    } else emptyList()
    DungeonInvincibilityTimerModule.INSTANCE.publishReadings(invincibilityReadings)
    DungeonInvincibilityTimerModule.INSTANCE.tick()

    val terminalLines = ArrayList<String>()
    val terminalCounts = terminals.counts()
    if (terminalStatsEnabled() && terminalBreakdownEnabled.value() && terminalCounts.isNotEmpty()) {
        terminalLines.add(
            "Terminals ${terminalCounts.getOrDefault("terminal", 0)} · " +
                "Levers ${terminalCounts.getOrDefault("lever", 0)} · Devices ${terminalCounts.getOrDefault("device", 0)}",
        )
        for (player in terminals.perPlayer()) {
            terminalLines.add(
                "${player.player} · T${player.terminals} L${player.levers} D${player.devices}",
            )
        }
    }
    DungeonTerminalStatsModule.INSTANCE.publishHudLines(terminalLines.stream().limit(18).toList())
    DungeonTerminalStatsDiagnostics.recordStatus(
        lastClientTick, terminalStatsEnabled(), true, floor?.displayName(), terminalBreakdownEnabled.value(),
        terminalSelfOnly.value(), terminalCounts.getOrDefault("terminal", 0),
        terminalCounts.getOrDefault("lever", 0), terminalCounts.getOrDefault("device", 0),
        terminals.perPlayer().size, terminalLines.size,
    )
    recordLeapStatus()
    recordLividDiagnostics()
}

internal fun DungeonAssistModule.publishLividTitle(
    module: DungeonLividSolverModule,
    selectedTarget: DungeonLividTracker.TargetSnapshot?,
) {
    if (!module.isEnabled() || !module.showTargetTitle() || selectedTarget == null) {
        titledLividTargetKey = null
        return
    }
    val colorName = selectedTarget.colorName
    if (colorName == null) {
        titledLividTargetKey = null
        return
    }
    val targetKey = "${selectedTarget.uuid}|${selectedTarget.entityName}|${selectedTarget.colorName}"
    if (targetKey == titledLividTargetKey) return
    val acquiring = titledLividTargetKey == null
    val client = Minecraft.getInstance()
    if (!client.isSameThread || client.gui == null) return
    val titleText = DungeonLividSolverModule.lividLabel(colorName)
    val color = if (module.useTargetColor()) selectedTarget.colorArgb else module.tracerColorArgb()
    val title = Component.literal(titleText).withStyle { style ->
        style.withColor(TextColor.fromRgb(color and 0x00FFFFFF))
    }
    TitleAlertStack.show(title, stayTicks = 20)
    titledLividTargetKey = targetKey
    val transition = if (acquiring) "acquired" else "changed"
    lastLividDiagnosticEvent = "title=$transition target=${diagnosticToken(titleText, 64)} " +
        "color=${selectedTarget.colorName}"
    GeilerAddonsLog.write(
        Category.F7, module.name(), lastClientTick,
        "TITLE submitted event=$transition target=${diagnosticToken(titleText, 64)} " +
            "color=${selectedTarget.colorName} durationTicks=20",
    )
}

internal fun DungeonAssistModule.recordLividDiagnostics() {
    val module = DungeonLividSolverModule.INSTANCE
    if (!module.isEnabled()) {
        lastLividDiagnosticTick = Long.MIN_VALUE
        lastLividDiagnosticStatus = null
        coalescedLividDiagnosticChanges = 0
        return
    }
    val client = Minecraft.getInstance()
    if (!client.isSameThread) return
    val floor = DungeonContextTracker.currentFloor()
    val gate = when {
        !DungeonContextTracker.inDungeon() -> "outside-dungeon"
        floor == null -> "floor-unknown"
        floor.number() != 5 -> "outside-f5"
        DungeonContextTracker.isMobEspPhase() -> "pre-boss"
        else -> "eligible"
    }
    val target = publishedLividTarget
    val selected = if (target == null) "none" else
        "${diagnosticToken(target.entityName, 48)}:${diagnosticToken(target.colorName, 16)}#${target.entityId}"
    val timerTicks = lividTracker.invulnerabilityTicks()
    val timerVisible = DungeonLividSolverModule.showTimer.value() && lividTracker.timerVisible(lividFloorFiveBoss())
    val status = "enabled=true dungeon=${DungeonContextTracker.inDungeon()} " +
        "floor=${floor?.displayName() ?: "unknown"} phase=$gate " +
        "markerState=$lastLividMarkerEvidence markerSource=$lastLividMarkerSource " +
        "markerColor=${diagnosticToken(lividTracker.targetColorName(), 16)} " +
        "candidates={$lastLividCandidateDiagnostic} selected=$selected timerTicks=$timerTicks " +
        "timerSeconds=${String.format(Locale.ROOT, "%.1f", timerTicks / 20.0)} timerVisible=$timerVisible " +
        "titleEnabled=${module.showTargetTitle()} render={$lastLividRenderDiagnostic} " +
        "event={$lastLividDiagnosticEvent}"
    val changed = status != lastLividDiagnosticStatus
    val elapsed = if (lastLividDiagnosticTick == Long.MIN_VALUE) Long.MAX_VALUE
        else maxOf(0L, lastClientTick - lastLividDiagnosticTick)
    if (changed && elapsed < 20) {
        coalescedLividDiagnosticChanges++
        return
    }
    if (changed || elapsed >= 100) {
        GeilerAddonsLog.write(
            Category.F7, module.name(), lastClientTick,
            "STATUS $status coalescedChanges=$coalescedLividDiagnosticChanges",
        )
        lastLividDiagnosticStatus = status
        lastLividDiagnosticTick = lastClientTick
        coalescedLividDiagnosticChanges = 0
    }
}

/** A low-rate, settings-complete snapshot; detailed input events are separately tick-capped. */
internal fun DungeonAssistModule.recordLeapStatus() {
    if (lastClientTick % 20L != 0L || !SpiritLeapMenuModule.INSTANCE.isEnabled()) return
    val client = Minecraft.getInstance()
    val openScreen = client.gui.screen()
    var menuState = "closed"
    if (openScreen is AbstractContainerScreen<*>) {
        menuState = if (SpiritLeapSelection.isLeapMenu(openScreen.title.string)) "leap" else "other_container"
    }
    val width = openScreen?.width ?: 0
    val height = openScreen?.height ?: 0
    var cards = 0
    var menuHeads = 0
    var displayCards = 0
    var cardSource = "none"
    var online = 0
    var dead = 0
    for (card in leapCards()) {
        if (card == null || card.member() == null || card.member().empty()) continue
        cards++
        if (card.member().online()) online++
        if (card.member().dead()) dead++
    }
    if (openScreen is AbstractContainerScreen<*> && SpiritLeapSelection.isLeapMenu(openScreen.title.string)) {
        val localName = client.player?.gameProfile?.name
        val heads = spiritLeapMenuHeads(openScreen)
        menuHeads = SpiritLeapRoster.resolveMenuHeads(heads, emptyList(), localName).size
        if (shouldRenderSpiritLeapScreen(openScreen)) {
            displayCards = leapCards(openScreen).stream().filter { card ->
                card != null && card.member() != null && !card.member().empty()
            }.count().toInt()
            if (displayCards > 0) cardSource = "menu-heads"
        }
    }
    val head = "moduleEnabled=true inDungeon=${DungeonContextTracker.inDungeon()} menu=$menuState " +
        "screen=${width}x$height rosterCards=$cards menuHeads=$menuHeads displayCards=$displayCards " +
        "cardSource=$cardSource online=$online dead=$dead ${SpiritLeapMenuModule.diagnosticSettings()} "
    SpiritLeapMenuModule.recordStatus(
        lastClientTick,
        { head + "pov=" + SpiritLeapPovRenderer.INSTANCE.diagnosticSignature() },
        { head + "pov=" + SpiritLeapPovRenderer.INSTANCE.diagnosticState() },
    )
}

internal fun DungeonAssistModule.showPuzzleCompletion(completion: DungeonPuzzleTimingTracker.Completion?) {
    if (completion == null) return
    ensurePuzzlePersonalBestsLoaded()
    if (completion.personalBest) {
        DungeonPuzzlePersonalBestStore.save(nullablePuzzleBestMap(puzzleTimingTracker.personalBestSnapshot()))
    }
    val client = Minecraft.getInstance()
    if (!client.isSameThread || client.gui == null) return
    val best = if (completion.personalBest) "new PB"
        else "best ${String.format(Locale.ROOT, "%.2fs", completion.previousBestSeconds)}"
    client.gui.hud.chat.addClientSystemMessage(
        Component.literal(
            "[GeilerAddons] ${completion.puzzleName} completed in " +
                "${String.format(Locale.ROOT, "%.2fs", completion.elapsedSeconds)} · $best",
        ),
    )
}

internal fun DungeonAssistModule.showDraftPrompt(prompt: DungeonPuzzleTimingTracker.DraftPrompt?) {
    val client = Minecraft.getInstance()
    if (prompt == null || !client.isSameThread || client.gui == null) return
    val text = requireNotNull(prompt.text)
    val runCommand = requireNotNull(prompt.runCommand)
    val hoverText = requireNotNull(prompt.hoverText)
    val clickable = Component.literal(text).withStyle { style ->
        style.withUnderlined(true)
            .withClickEvent(ClickEvent.RunCommand(runCommand))
            .withHoverEvent(HoverEvent.ShowText(Component.literal(hoverText)))
    }
    client.gui.hud.chat.addClientSystemMessage(clickable)
}

internal fun DungeonAssistModule.selectedCountMode(): DungeonSplitTimeMode = try {
    DungeonSplitTimeMode.valueOf(countSource.value())
} catch (_: IllegalArgumentException) {
    DungeonSplitTimeMode.CLIENT_TICKS
}

internal fun DungeonAssistModule.showLocalRunSummary(floor: DungeonFloor, update: DungeonSplitPersonalBestBook.Update?) {
    val client = Minecraft.getInstance()
    if (client.gui == null || update == null) return
    val countMode = selectedCountMode()
    val showClientTicks = showTickTime.value()
    val showExtraCount = showCountValue.value() &&
        (countMode != DungeonSplitTimeMode.CLIENT_TICKS || !showClientTicks)
    val newBest = showRealTime.value() && update.isPersonalBest(DungeonSplitTimeMode.REAL_TIME) ||
        showClientTicks && update.isPersonalBest(DungeonSplitTimeMode.CLIENT_TICKS) ||
        showExtraCount && update.isPersonalBest(countMode)
    val entry = update.entry
    val summary = StringBuilder(floor.displayName()).append(" complete")
    if (showRealTime.value()) summary.append(" · ").append(
        DungeonSplitTimeMode.REAL_TIME.format(DungeonSplitTimeMode.REAL_TIME.value(entry, false)),
    )
    if (showClientTicks) summary.append(" · ").append(
        DungeonSplitTimeMode.CLIENT_TICKS.format(DungeonSplitTimeMode.CLIENT_TICKS.value(entry, false)),
    )
    if (showExtraCount) summary.append(" · ").append(countMode.format(countMode.value(entry, false)))
    if (showPbPace.value()) {
        val savedEntry = requireNotNull(entry)
        summary.append(" · ").append(
            DungeonSplitTimeMode.formatPbPace(savedEntry.lastRealTimeNanos, savedEntry.bestRealTimeNanos),
        )
    }
    var result = if (newBest) "new PB" else "best"
    if (!newBest && showRealTime.value()) result += " " +
        DungeonSplitTimeMode.REAL_TIME.format(DungeonSplitTimeMode.REAL_TIME.value(entry, true))
    if (!newBest && showClientTicks) result += ", " +
        DungeonSplitTimeMode.CLIENT_TICKS.format(DungeonSplitTimeMode.CLIENT_TICKS.value(entry, true))
    if (!newBest && showExtraCount) result += ", " + countMode.format(countMode.value(entry, true))
    ChatNotice.send("$summary · $result · chat-observed milestones")
}
