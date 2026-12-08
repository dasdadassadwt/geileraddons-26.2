package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.dungeon.helpers.DungeonPlayerRoster
import geiler.addons.client.dungeon.helpers.DungeonPuzzleAutoSelectionRules
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver
import geiler.addons.client.dungeon.helpers.DungeonPuzzlePersonalBestStore
import geiler.addons.client.dungeon.helpers.SpiritLeapIncomingPresentation
import geiler.addons.client.dungeon.helpers.SpiritLeapIncomingRules
import geiler.addons.client.dungeon.helpers.SpiritLeapLayout
import geiler.addons.client.dungeon.helpers.SpiritLeapMapLogic
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.dungeon.helpers.SpiritLeapSelection
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.INSTANCE
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.LEAP_CARD_RIGHT_PADDING
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.LEAP_CARD_TEXT_X
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.diagnosticToken
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.dispatchSpiritLeapTarget
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.fitLeapCardText
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.isLoadedLeapMemberDead
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.leapCardName
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.puzzleFeatureActive
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.puzzleRuntimeActive
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.puzzleTimingActive
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.solverEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.spiritLeapEnabled
import geiler.addons.client.module.impl.DungeonAssistModule.Companion.spiritLeapMenuHeads
import geiler.addons.client.party.PartyMember
import java.util.HashMap
import java.util.Locale
import java.util.Optional
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.resources.Identifier

internal fun DungeonAssistModule.leapCardMetadata(): List<SpiritLeapRoster.Member> {
    val byName = HashMap<String, SpiritLeapRoster.Member>()
    for (tabPlayer in DungeonPlayerRoster.snapshot()) {
        if (tabPlayer == null || tabPlayer.name() == null || tabPlayer.name().isBlank()) continue
        byName.putIfAbsent(
            tabPlayer.name().lowercase(Locale.ROOT),
            SpiritLeapRoster.Member(tabPlayer.name(), tabPlayer.dungeonClass(), 0, false, tabPlayer.dead()),
        )
    }
    for (partyMember in leapRoster.observed()) {
        if (partyMember == null || partyMember.empty()) continue
        val key = partyMember.name().lowercase(Locale.ROOT)
        val tabMember = byName[key]
        val className = if (tabMember != null && !tabMember.dungeonClass().isBlank()) {
            tabMember.dungeonClass()
        } else partyMember.dungeonClass()
        byName[key] = SpiritLeapRoster.Member(
            partyMember.name(), className, partyMember.healthPercent(), partyMember.online(),
            partyMember.dead() || tabMember != null && tabMember.dead(),
        )
    }
    val client = Minecraft.getInstance()
    val level = client.level
    if (level != null) {
        for (player in level.players()) {
            val name = player.name.string
            val key = name.lowercase(Locale.ROOT)
            val known = byName[key]
            val health = if (player.maxHealth <= 0.0f) 0 else Math.round(player.health / player.maxHealth * 100.0f)
            byName[key] = SpiritLeapRoster.Member(
                name,
                known?.dungeonClass() ?: "",
                health,
                true,
                isLoadedLeapMemberDead(player.isAlive, player.health),
            )
        }
    }
    return java.util.List.copyOf(byName.values)
}

/** Leap copy is on and the normal HUD dungeon map is not already visible (avoids two maps). */
internal fun DungeonAssistModule.leapMapShown(): Boolean = SpiritLeapMapLogic.showsLeapMap(
    SpiritLeapMenuModule.showMap.value(), DungeonRoomOverlayModule.INSTANCE.visible(),
)

/** Top edge of the card group, including hover growth, so the map sits above it. */
internal fun DungeonAssistModule.leapCardsTop(screenWidth: Int, screenHeight: Int): Int {
    val layout = SpiritLeapLayout.calculate(screenWidth, screenHeight, SpiritLeapMenuModule.cardDistance.value())
    return (layout.topLeft()?.y() ?: 0) - layout.maxHoverGrowth()
}

/** Writes why a leap-titled menu got no cards (once per reason), with the head slots, so a ghost-form leap can be read from a log. */
internal fun DungeonAssistModule.leapSkipped(reason: String, screen: AbstractContainerScreen<*>): Boolean {
    if (reason != leapSkipReasonLast) {
        leapSkipReasonLast = reason
        val player = Minecraft.getInstance().player
        val heads = spiritLeapMenuHeads(screen).filter { it.playerHead }
            .joinToString(",", limit = 12) { "${it.containerSlot}:${it.displayName?.take(20)}" }
        SpiritLeapMenuModule.recordEvent(
            lastClientTick,
            "CARDS_SKIPPED reason=$reason title=\"${screen.title.string.take(32)}\" inDungeon=${DungeonContextTracker.inDungeon()} " +
                "dying=${player?.isDeadOrDying} spectator=${player?.isSpectator} heads=[$heads]",
        )
    }
    return false
}

internal fun DungeonAssistModule.renderSpiritLeapCards(
    graphics: GuiGraphicsExtractor,
    font: Font,
    screenWidth: Int,
    screenHeight: Int,
    mouseX: Int,
    mouseY: Int,
    cards: List<SpiritLeapRoster.Card>,
) {
    val layout = SpiritLeapLayout.calculate(screenWidth, screenHeight, SpiritLeapMenuModule.cardDistance.value())
    val hoveredQuadrant = SpiritLeapSelection.quadrantAt(mouseX.toDouble(), mouseY.toDouble(), screenWidth, screenHeight)
    leapCardHover.advance(hoveredQuadrant, System.nanoTime())
    val skinTextures = cachedLeapSkinTextures
    val radius: Int = SpiritLeapMenuModule.extraRoundness.intValue()
    for (card in cards) {
        val member = card.member()
        if (member.empty()) continue
        val bounds = layout.quadrant(card.quadrant()) ?: continue
        val x = bounds.x()
        val y = bounds.y()
        val classColor = SpiritLeapMenuModule.classColorArgb(member.dungeonClass())
        val background: Int = if (leapClassColors.value()) {
            (classColor and 0x00FFFFFF) or 0xB0000000.toInt()
        } else 0xC025252D.toInt()
        val hoverGrowth: Int = Math.round(leapCardHover.amount(card.quadrant()) * layout.maxHoverGrowth())
        GuiTheme.roundedRect(
            graphics, x - hoverGrowth, y - hoverGrowth, bounds.width() + hoverGrowth * 2,
            bounds.height() + hoverGrowth * 2, radius, background,
        )
        val skin = skinTextures[member.name().lowercase(Locale.ROOT)]
        val faceX = x + 10
        val faceSize = minOf(40, maxOf(1, bounds.height() - 12))
        val faceY = y + (bounds.height() - faceSize) / 2
        if (skin != null) {
            val pose = graphics.pose()
            pose.pushMatrix()
            pose.translate(faceX.toFloat(), faceY.toFloat())
            pose.scale(faceSize / 8.0f, faceSize / 8.0f)
            graphics.blit(RenderPipelines.GUI_TEXTURED, skin, 0, 0, 8f, 8f, 8, 8, 64, 64)
            graphics.blit(RenderPipelines.GUI_TEXTURED, skin, 0, 0, 40f, 8f, 8, 8, 64, 64)
            pose.popMatrix()
        } else {
            graphics.fill(faceX, faceY, faceX + faceSize, faceY + faceSize, classColor)
            val visibleName = leapCardName(
                member.name(), if (leapClassColors.value()) 0xFFFFFFFF.toInt() else classColor,
            ).string
            val initial = if (visibleName.isEmpty()) "?" else {
                visibleName.substring(0, visibleName.offsetByCodePoints(0, 1)).uppercase(Locale.ROOT)
            }
            val initialText = fitLeapCardText(font, Component.literal(initial), faceSize)
            graphics.text(
                font, initialText, faceX + (faceSize - font.width(initialText)) / 2,
                faceY + (faceSize - font.lineHeight) / 2, 0xFFFFFFFF.toInt(),
            )
        }
        val textWidth = maxOf(1, bounds.width() - LEAP_CARD_TEXT_X - LEAP_CARD_RIGHT_PADDING)
        val nameLine = fitLeapCardText(
            font, leapCardName(member.name(), if (leapClassColors.value()) 0xFFFFFFFF.toInt() else classColor),
            textWidth,
        )
        val classLine = fitLeapCardText(
            font, Component.literal(SpiritLeapLayout.displayClassLabel(member.dungeonClass(), member.dead())),
            textWidth,
        )
        val textTop = y + maxOf(2, (bounds.height() - font.lineHeight * 2 - 2) / 2)
        graphics.text(font, nameLine, x + LEAP_CARD_TEXT_X, textTop, 0xFFFFFFFF.toInt())
        graphics.text(
            font, classLine, x + LEAP_CARD_TEXT_X, textTop + font.lineHeight + 2,
            if (member.dead()) 0xFFFF5555.toInt()
            else if (leapClassColors.value()) 0xFFFFFFFF.toInt() else 0xFFB8C5DB.toInt(),
        )
    }
}

internal fun DungeonAssistModule.refreshLeapSkinTexturesIfNeeded() {
    val client = Minecraft.getInstance()
    val level = client.level
    if (level == null) {
        cachedLeapSkinTextures = emptyMap()
        cachedLeapSkinLevel = null
        cachedLeapSkinRefreshTick = lastClientTick
        return
    }
    val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
    if (!SpiritLeapSelection.isLeapMenu(screen.title.string)) return
    if (cachedLeapSkinLevel == level && lastClientTick - cachedLeapSkinRefreshTick < 20L) return
    val textures = HashMap<String, Identifier>()
    val localPlayer = client.player
    if (localPlayer?.connection != null) {
        for (card in leapCards(screen)) {
            val member = card.member()
            if (member == null || member.empty()) continue
            try {
                val info = localPlayer.connection.getPlayerInfo(member.name())
                val texture = info?.skin?.body()?.texturePath()
                if (texture != null) textures.putIfAbsent(member.name().lowercase(Locale.ROOT), texture)
            } catch (_: RuntimeException) {
                // PlayerInfo only supplies the client-cached skin; the card still works without it.
            }
        }
    }
    for (player in level.players()) {
        try {
            val texture = player.skin?.body()?.texturePath()
            if (texture != null) textures[player.name.string.lowercase(Locale.ROOT)] = texture
        } catch (_: RuntimeException) {
            // The card still shows its name and class while a remote skin asset is unavailable.
        }
    }
    cachedLeapSkinTextures = java.util.Map.copyOf(textures)
    cachedLeapSkinLevel = level
    cachedLeapSkinRefreshTick = lastClientTick
}

internal fun DungeonAssistModule.presentIncomingLeap(
    incoming: SpiritLeapIncomingRules.Incoming,
    partyMembers: List<PartyMember>,
    nowNanos: Long,
    clientTick: Long,
) {
    if (!incomingLeapCoalescer.accept(incoming, nowNanos)) return
    val client = Minecraft.getInstance()
    var titleResult = "disabled"
    var title: SpiritLeapIncomingPresentation.Title? = null
    var titleColor = 0xFFFFFFFF.toInt()
    if (incomingLeapTitle.value() && client.gui != null) {
        title = SpiritLeapIncomingPresentation.title(
            incoming, partyMembers, DungeonPlayerRoster.snapshot(), incomingLeapTitleDurationTicks.intValue(),
        ).orElse(null)
        if (title != null) {
            val titlePlayerName = requireNotNull(title.playerName)
            val titleClassName = requireNotNull(title.className)
            titleColor = if (leapClassColors.value()) {
                0xFF000000.toInt() or (SpiritLeapMenuModule.classColorArgb(titleClassName) and 0x00FFFFFF)
            } else 0xFFFFFFFF.toInt()
            val renderedName = PlayerPresentationModule.replaceRenderedName(
                titlePlayerName, Component.literal(titlePlayerName),
            ) ?: Component.literal(titlePlayerName)
            val titleText = Component.empty().withStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(titleColor and 0x00FFFFFF)),
            ).append(Component.literal("Leap arrival: "))
                .append(renderedName).append(Component.literal(" · $titleClassName"))
            TitleAlertStack.show(titleText, stayTicks = title.durationTicks)
            titleResult = "shown"
        } else {
            titleResult = "party-member-unavailable"
        }
    } else if (incomingLeapTitle.value()) {
        titleResult = "gui-unavailable"
    }
    var titleEvent = "INCOMING_TITLE result=$titleResult classColors=${leapClassColors.value()}"
    if (title != null && "shown" == titleResult) {
        titleEvent += " class=${SpiritLeapMenuModule.boundedDiagnosticText(title.className, 32)}" +
            " color=#${String.format(Locale.ROOT, "%08X", titleColor)} ticks=${title.durationTicks}"
    }
    SpiritLeapMenuModule.recordEvent(clientTick, titleEvent)
    if (leapSound.value()) playLeapSound()
}

internal fun DungeonAssistModule.handleSpiritLeapMouseEvent(
    screen: AbstractContainerScreen<*>?,
    mouseX: Double,
    mouseY: Double,
    mouseButton: Int,
    phase: SpiritLeapSelection.MousePhase,
    dispatcher: ExperimentSolverModule.SlotClickDispatcher?,
): Boolean {
    if (!spiritLeapEnabled() || !DungeonContextTracker.inDungeon() || screen == null || dispatcher == null)
        return false
    val client = Minecraft.getInstance()
    if (!client.isSameThread || client.gui.screen() != screen || client.player == null ||
        !shouldRenderSpiritLeapScreen(screen)
    ) return false
    val menuTitle = screen.title.string
    val quadrant = SpiritLeapSelection.quadrantAt(mouseX, mouseY, screen.width, screen.height)
    val cards = leapCards(screen)
    val timing = if (leapOnMouseRelease.value()) SpiritLeapSelection.MouseTiming.RELEASE
        else SpiritLeapSelection.MouseTiming.PRESS
    if (leapMapShown()) {
        val scale = SpiritLeapMenuModule.mapScale.value()
        val cardsTop = leapCardsTop(screen.width, screen.height)
        val bounds = DungeonRoomOverlayModule.INSTANCE.leapMapBounds(client.font, screen.width, cardsTop, scale)
        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()
        if (bounds != null && SpiritLeapMapLogic.contains(bounds[0], bounds[1], bounds[2], bounds[3], mx, my)) {
            // Any button is consumed over the map; the configured phase picks the nearest teammate marker.
            var name: String? = null
            var target: Optional<SpiritLeapSelection.Target> = Optional.empty()
            var dispatched = false
            if (timing.name == phase.name) {
                val markers = DungeonRoomOverlayModule.INSTANCE.leapMapMarkers(client.font, screen.width, cardsTop, scale)
                name = SpiritLeapMapLogic.nearestName(markers, mx, my, Float.MAX_VALUE)
                target = SpiritLeapSelection.targetForPlayerName(
                    true, menuTitle, name, cards, spiritLeapMenuHeads(screen),
                )
                dispatched = dispatchSpiritLeapTarget(screen.menu, target, dispatcher)
            }
            SpiritLeapMenuModule.recordEvent(
                lastClientTick,
                "LEAP_INPUT type=map button=$mouseButton phase=${phase.name.lowercase(Locale.ROOT)} " +
                    "timing=${timing.name.lowercase(Locale.ROOT)} nearest=${diagnosticToken(name, 16)} " +
                    "mapped=${target.isPresent} slot=${target.map { it.containerSlot }.orElse(-1)} dispatched=$dispatched",
            )
            return true
        }
    }
    val action = SpiritLeapSelection.mouseAction(
        mouseButton, true, menuTitle, quadrant, cards, spiritLeapMenuHeads(screen), timing, phase,
    )
    if (!action.consumed) return false
    val selectedTarget = action.target
    val dispatched = dispatchSpiritLeapTarget(screen.menu, selectedTarget, dispatcher)
    SpiritLeapMenuModule.recordEvent(
        lastClientTick,
        "LEAP_INPUT type=mouse quadrant=$quadrant phase=${phase.name.lowercase(Locale.ROOT)} " +
            "timing=${timing.name.lowercase(Locale.ROOT)} consumed=true mapped=${selectedTarget?.isPresent == true} " +
            "slot=${selectedTarget?.map { it.containerSlot }?.orElse(-1) ?: -1} dispatched=$dispatched",
    )
    return true
}

/** Records an observed puzzle click or state update. */

internal fun DungeonAssistModule.setPuzzleLines(name: String, guidance: List<String>?) {
    if (!puzzleFeatureActive() || !DungeonContextTracker.inDungeon()) return
    val bounded = guidance?.stream()?.limit(10)?.toList() ?: emptyList()
    puzzleLines = if (bounded.isEmpty()) emptyList() else java.util.stream.Stream.concat(
        java.util.stream.Stream.of(name), bounded.stream(),
    ).toList()
}

internal fun DungeonAssistModule.ensurePuzzlePersonalBestsLoaded() {
    if (puzzlePersonalBestsLoaded) return
    puzzleTimingTracker.restorePersonalBests(nullablePuzzleBestMap(DungeonPuzzlePersonalBestStore.load()))
    puzzlePersonalBestsLoaded = true
}

internal fun DungeonAssistModule.nullablePuzzleBestMap(values: Map<String, Float>): Map<String?, Float?> =
    values.mapKeys { (name, _) -> name as String? }.mapValues { (_, seconds) -> seconds as Float? }

internal fun DungeonAssistModule.splitStartPriorState(): String {
    if (splitTracker.complete()) return "complete"
    return if (splitTracker.running()) "running" else "idle"
}

internal fun DungeonAssistModule.tpMazeCorrectionRoomActive(client: Minecraft?): Boolean =
    client != null && solverEnabled("TP_MAZE") && puzzleObserver.currentPuzzleRoomMapIdentity(client) != null

internal fun DungeonAssistModule.tpMazeModeActive(): Boolean {
    val client = Minecraft.getInstance()
    return DungeonPuzzleAutoSelectionRules.solverActiveForRoom(
        puzzleObserver.currentPuzzleRoomDisplayName(client), "TP_MAZE", solverEnabled("TP_MAZE"),
    )
}

internal fun DungeonAssistModule.updatePuzzleGuidance(clientTick: Long, nowNanos: Long) {
    val client = Minecraft.getInstance()
    if (!puzzleRuntimeActive()) {
        setPuzzleScanState(client, "inactive", "Puzzle runtime gate is inactive.")
        puzzleObserver.reset()
        puzzleTimingTracker.onLevelLoad()
        lastPuzzleTimingRoomIdentity = null
        lastPuzzleMapRefreshTick = Long.MIN_VALUE
        clearPuzzleGuidance()
        return
    }
    val level = client.level
    if (!client.isSameThread || client.player == null || level == null) {
        setPuzzleScanState(client, "unavailable", "Client world is unavailable on the client thread.")
        puzzleLines = emptyList()
        return
    }
    ensurePuzzlePersonalBestsLoaded()
    if (puzzleTimingLevel != level) {
        puzzleTimingLevel = level
        puzzleTimingTracker.onLevelLoad()
        lastPuzzleTimingRoomIdentity = null
    }
    if (!solverEnabled("CREEPER_BEAMS")) puzzleObserver.clearCreeperBeamEndpointConfirmation()
    // The central context tracker may skip map reads when no other map consumer is enabled.
    // Refresh this bounded local map view at 2 Hz so the observer sees room transitions without
    // making its block/entity scans depend on another module's toggle.
    if (lastPuzzleMapRefreshTick == Long.MIN_VALUE || clientTick - lastPuzzleMapRefreshTick >= 10) {
        // Skip when the context tracker already read the map this tick (a second tick double-counts its clock).
        if (!DungeonContextTracker.mapDetectorTickedThisTick()) DungeonMapRoomDetector.tick(client)
        lastPuzzleMapRefreshTick = clientTick
    }
    val timingRoom = puzzleObserver.currentPuzzleRoomDisplayName(client)
    val timingIdentity = puzzleObserver.currentPuzzleRoomIdentity(client)
    if (timingIdentity != lastPuzzleTimingRoomIdentity) {
        notePuzzleDiagnosticEvent("room-change=${diagnosticToken(timingRoom, 48)}; reset")
        lastPuzzleTimingRoomIdentity = timingIdentity
        if (timingIdentity != null && puzzleTimingActive()) puzzleTimingTracker.onPuzzleRoomEnter(timingRoom, nowNanos)
    }
    puzzleObserver.tickQuizTimer(level.gameTime)
    if (!puzzleFeatureActive()) {
        setPuzzleScanState(client, "inactive", "Puzzle solver and timer gates are inactive.")
        puzzleObserver.resetSolver("QUIZ")
        puzzleObserver.resetSolver("TIC_TAC_TOE")
        clearPuzzleGuidance()
        return
    }
    val solvers = DungeonPuzzleSolversModule.INSTANCE
    val guidance = puzzleObserver.observe(
        client,
        clientTick,
        "AUTO",
        "AUTO",
        if (optimizedSolutions.value()) "OPTIMIZED" else "STANDARD",
        if (DungeonPuzzleSolversModule.useOptimizedIcePatterns.value()) DungeonPuzzleObserver.IceFillStrategy.HARD
            else DungeonPuzzleObserver.IceFillStrategy.EASY,
        true,
        solvers.enabledSolverIds(),
    )
    if (guidance == null) {
        setPuzzleScanState(client, "no-guidance", "No confirmed supported puzzle result was produced for the current room.")
        clearPuzzleGuidance()
    } else {
        setPuzzleScanState(client, guidance.scanStatus().id(), guidance.scanReason())
        setPuzzleLines(guidance.name(), guidance.lines())
    }
}
