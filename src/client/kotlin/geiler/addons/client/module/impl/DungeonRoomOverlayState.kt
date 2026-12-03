package geiler.addons.client.module.impl

import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.dungeon.*
import geiler.addons.client.dungeon.helpers.*
import geiler.addons.client.module.*
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.PLAYER_MARKER_ONLY_REASON
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.VERIFIED_LOADED_CORE_REASON
import geiler.addons.client.utility.ClientThread
import java.util.Objects
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

internal fun DungeonRoomOverlayModule.copyStyleToClipboard() {
    val encoded = DungeonRoomMapStyleCodec.encodeBase64(styleSettings)
    if (encoded == null) {
        mapStyleMessage("Could not export map settings: the style exceeds the 32 KiB limit.")
        return
    }
    val client = Minecraft.getInstance()
    try {
        client.keyboardHandler.setClipboard(encoded)
        mapStyleMessage("Copied Dungeon Map style as Base64 JSON.")
    } catch (_: RuntimeException) {
        mapStyleMessage("Could not access the clipboard.")
    }
}

internal fun DungeonRoomOverlayModule.importStyleFromClipboard() {
    val client = Minecraft.getInstance()
    val clipboard = try {
        client.keyboardHandler.getClipboard()
    } catch (_: RuntimeException) {
        mapStyleMessage("Could not access the clipboard.")
        return
    }
    val result = DungeonRoomMapStyleCodec.decodeClipboard(clipboard)
    if (!result.success) {
        mapStyleMessage(result.error ?: "Unknown map style error.")
        return
    }
    if (!DungeonRoomMapStyleCodec.appliesTo(styleSettings, result.decoded)) {
        mapStyleMessage("Map style contains incompatible or out-of-range settings.")
        return
    }
    DungeonRoomMapStyleCodec.apply(styleSettings, result.decoded)
    ModConfig.markDirty()
    mapStyleMessage("Imported Dungeon Map style.")
}

internal fun DungeonRoomOverlayModule.resetMapSettings() {
    if (!DungeonRoomMapStyleCodec.reset(styleSettings)) {
        mapStyleMessage("Could not reset Dungeon Map settings.")
        return
    }
    ModConfig.markDirty()
    mapStyleMessage("Restored Dungeon Map defaults.")
}

internal fun DungeonRoomOverlayModule.mapStyleMessage(message: String) {
    val client = Minecraft.getInstance()
    if (client.gui != null) client.gui.hud.chat.addClientSystemMessage(
        Component.literal("[GeilerAddons] Dungeon Map: " + message),
    )
}

internal fun DungeonRoomOverlayModule.resetInterpolatedPosition() {
    interpolatedMarkerLevel = null
    previousLocalWorldX = Double.NaN
    previousLocalWorldZ = Double.NaN
    lastPlayerPositionSnapped = false
}

internal fun DungeonRoomOverlayModule.clearRasterTextTextures() {
    val client = Minecraft.getInstance()
    if (!ClientThread.here { clearRasterTextTextures() }) return
    val textures = client.textureManager
    for (texture in rasterTextTextures.values) textures.release(texture.id)
    rasterTextTextures.clear()
    rasterTextureBytes = 0L
}

internal fun DungeonRoomOverlayModule.resetRunProgress() {
    secretProgress.reset()
    roomLifecycle.reset()
    roomCoreScanner.reset()
    playerMarkerRetention.clear()
    lastGoodMapSnapshot = null
    lastGoodMapTick = -1
    currentMapRoomId = null
    acceptedActionbarUpdates = 0
    lastEnteredRoomId = null
}

internal fun DungeonRoomOverlayModule.refreshCurrentMapRoom(client: Minecraft?, mapGrid: DungeonMapGrid.ScanResult?) {
    var playerCell: DungeonGridRules.Cell? = null
    val player = client?.player
    if (player != null) {
        val worldCell = DungeonMapGeometry.physicalCellAt(player.x, player.z)
        if (worldCell != null) playerCell = DungeonGridRules.cellAtOrigin(worldCell.baseX, worldCell.baseZ)
    }
    refreshCurrentMapRoom(client, mapGrid, playerCell)
}

internal fun DungeonRoomOverlayModule.refreshCurrentMapRoom(
    client: Minecraft?,
    mapGrid: DungeonMapGrid.ScanResult?,
    playerCell: DungeonGridRules.Cell?,
) {
    val roomId = resolveCurrentMapRoomId(client, mapGrid, snapshot, playerCell)
    if (Objects.equals(currentMapRoomId, roomId)) return
    currentMapRoomId = roomId
    if (roomId == null) secretProgress.clearCurrentRoom() else secretProgress.enterRoom(roomId)
}

internal fun DungeonRoomOverlayModule.resolveCurrentMapRoomId(
    client: Minecraft?,
    mapGrid: DungeonMapGrid.ScanResult?,
    state: DungeonRoomOverlayGeometry.Snapshot?,
): String? {
    var playerCell: DungeonGridRules.Cell? = null
    val player = client?.player
    if (player != null) {
        val worldCell = DungeonMapGeometry.physicalCellAt(player.x, player.z)
        if (worldCell != null) playerCell = DungeonGridRules.cellAtOrigin(worldCell.baseX, worldCell.baseZ)
    }
    return resolveCurrentMapRoomId(client, mapGrid, state, playerCell)
}

internal fun DungeonRoomOverlayModule.resolveCurrentMapRoomId(
    client: Minecraft?,
    mapGrid: DungeonMapGrid.ScanResult?,
    state: DungeonRoomOverlayGeometry.Snapshot?,
    playerCell: DungeonGridRules.Cell?,
): String? {
    val activeClient = client ?: return null
    if (activeClient.player == null || activeClient.level == null || !isActive() || inBossPhase()
        || mapGrid == null || !mapGrid.available() || playerCell == null) return null
    val playerTile = playerCell.componentX + playerCell.componentZ * 6
    val mappedRooms = mapGrid.rooms().filter { room -> room != null && room.segments().contains(playerTile) }
    if (mappedRooms.size == 1) {
        val mapRoomId = DungeonMapProjection.roomIdForSegments(mappedRooms.first().segments())
        if (roomById(state, mapRoomId) != null) return mapRoomId
        val tileRooms = state?.rooms()?.filter { room ->
            room != null && room.footprint().any { cell -> cell.x() + cell.z() * 6 == playerTile }
        } ?: emptyList()
        return if (tileRooms.size == 1) tileRooms.first().id() else null
    }
    if (mappedRooms.isNotEmpty()) return null
    if (state == null || !state.available()) return null
    val matches = state.rooms().filter { room ->
        room != null && room.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED &&
            room.footprint().any { cell -> cell.x() + cell.z() * 6 == playerTile }
    }
    return if (matches.size == 1) matches.first().id() else null
}

internal fun DungeonRoomOverlayModule.snapshotWithSecretProgress(
    source: DungeonRoomOverlayGeometry.Snapshot,
): DungeonRoomOverlayGeometry.Snapshot {
    if (!source.available()) return source
    val rooms = source.rooms().map { room ->
        if (room.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED) {
            room.withFoundSecrets(0)
        } else if (room.maxSecrets() <= 0) {
            room
        } else {
            secretProgress.observeMapCheckmark(room.id(), room.maxSecrets(), room.checkmark())
            room.withFoundSecrets(secretProgress.foundSecrets(room.id()))
        }
    }
    return DungeonRoomOverlayGeometry.Snapshot.of(
        source.available(), source.cells(), rooms, source.playerCell(), source.players(),
        source.reason(), source.predictions(),
    )
}

internal fun DungeonRoomOverlayModule.roomById(state: DungeonRoomOverlayGeometry.Snapshot?, roomId: String?): DungeonRoomOverlayGeometry.Room? {
    if (state == null || !state.available() || roomId == null) return null
    return state.rooms().firstOrNull { room -> room != null && roomId == room.id() }
}

internal fun DungeonRoomOverlayModule.renderSummary(state: DungeonRoomOverlayGeometry.Snapshot?): String {
    if (!hasRenderableMapPresentation(state)) {
        return "presentation=waiting-for-verified-data, visibilityMode=" + visibilityMode() +
            ", currentRoomSelected=false, currentRoomCells=0, currentRoomRenderedCells=0, playerMapCell=unavailable" +
            ", renderedPlayers=0, playerProjection={" + lastPlayerMapDiagnostics + "}"
    }
    val current = state ?: return "presentation=waiting-for-verified-data"
    val plan = mapRenderCache.resolve(current, settings.revealUnopened.value()).plan()
    val visibleRooms = plan.visibleCells().mapNotNull { it.roomId() }
        .filterNot(::isPartialCoreRoomId).distinct().size
    val renderedPartialCoreCells = plan.visibleCells().count { isPartialCoreRoomId(it.roomId()) }
    val unopened = plan.visibleCells().count {
        it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED
    }
    val observedMapCells = lastMapGrid?.takeIf { it.available() }?.rooms()?.sumOf { it.segments().size } ?: 0
    val verifiedUnopenedCandidates = current.cells().count {
        it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED
    }
    val currentId = currentMapRoomId(current)
    val currentRoomCells = if (currentId == null) 0 else current.cells().count {
        currentId == it.roomId() && it.visibility() != DungeonRoomOverlayGeometry.RoomVisibility.UNKNOWN
    }
    val currentRoomRenderedCells = if (currentId == null) 0 else plan.visibleCells().count { currentId == it.roomId() }
    val visibleRoomIds = plan.visibleCells().mapNotNull { it.roomId() }.toSet()
    val labels = current.rooms().count { visibleRoomIds.contains(it.id()) && (!"Unknown".equals(it.name()) || it.maxSecrets() > 0) }
    val renderedDoorHints = if (settings.showExits.value() && !settings.revealUnopened.value())
        plan.unopenedDoorHints().size else 0
    return "presentation=" + mapPresentation(current) + ", visibilityMode=" + visibilityMode() +
        ", currentRoomSelected=" + (currentId != null) + ", currentRoomCells=" + currentRoomCells +
        ", currentRoomRenderedCells=" + currentRoomRenderedCells + ", mapObservedCells=" + observedMapCells +
        ", verifiedUnopenedCandidates=" + verifiedUnopenedCandidates +
        ", renderedCells=" + plan.visibleCells().size + ", renderedRooms=" + visibleRooms +
        ", renderedPartialCoreCells=" + renderedPartialCoreCells +
        ", labels=" + labels + ", renderedUnopenedTiles=" + unopened +
        ", predictions=" + current.predictions().size + ", exitMarkers=" + plan.exits().size +
        ", renderedDoorMarkers=" + renderedDoorMarkerCount(plan) +
        ", doorHints={candidates=" + plan.doorHintCandidates() +
        ",accepted=" + plan.unopenedDoorHints().size + ",rendered=" + renderedDoorHints +
        ",visibleTargetRejected=" + plan.doorHintsAlreadyVisible() +
        ",outsideGridRejected=" + plan.doorHintsOutsideGrid() +
        ",revealSuppressed=" + plan.doorHintsSuppressedByReveal() + "}" +
        ", players=" + current.players().size +
        ", renderedPlayers=" + (if (settings.showPlayers.value()) current.players().size else 0) +
        ", playerMapCell=" + playerMapCellSummary(current) +
        ", playerProjection={" + lastPlayerMapDiagnostics + "}"
}

internal fun DungeonRoomOverlayModule.renderedDoorMarkerCount(plan: DungeonRoomOverlayGeometry.RenderPlan?): Int {
    if (plan == null || !settings.showExits.value()) return 0
    val visibleTiles = plan.visibleCells().map { it.x() + it.z() * DungeonRoomOverlayLayout.GRID_CELLS }.toSet()
    val renderedEdges = HashSet<String>()
    for (exit in plan.exits()) {
        if (exit == null) continue
        val cell = exit.cell() ?: continue
        val direction = exit.direction() ?: continue
        val adjacent = neighbor(cell, direction)
        val adjacentIndex = adjacent.x() + adjacent.z() * DungeonRoomOverlayLayout.GRID_CELLS
        val neighborKnown = adjacent.x() >= 0 && adjacent.z() >= 0 &&
            adjacent.x() < DungeonRoomOverlayLayout.GRID_CELLS &&
            adjacent.z() < DungeonRoomOverlayLayout.GRID_CELLS && visibleTiles.contains(adjacentIndex)
        if (direction != DungeonRoomOverlayGeometry.Direction.EAST &&
            direction != DungeonRoomOverlayGeometry.Direction.SOUTH && neighborKnown) continue
        val tile = cell.x() + cell.z() * DungeonRoomOverlayLayout.GRID_CELLS
        if (neighborKnown) renderedEdges.add("edge:" + minOf(tile, adjacentIndex) + ":" + maxOf(tile, adjacentIndex))
        else renderedEdges.add("edge:" + tile + ":" + direction.name)
    }
    return renderedEdges.size
}

internal fun DungeonRoomOverlayModule.hasAuthoritativeMapLayout(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    state != null && state.available() && lastMapGrid?.available() == true

internal fun DungeonRoomOverlayModule.isVerifiedLoadedCoreSnapshot(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    state != null && state.available() && state.reason()?.startsWith(VERIFIED_LOADED_CORE_REASON) == true

internal fun DungeonRoomOverlayModule.isPlayerMarkerOnlySnapshot(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    state != null && state.available() && state.cells().isEmpty() && state.rooms().isEmpty() &&
        state.playerCell() == null && PLAYER_MARKER_ONLY_REASON == state.reason() && hasLocalPlayerMarker(state)

internal fun DungeonRoomOverlayModule.hasRenderableMapPresentation(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    hasRenderableMapLayout(state) || isPlayerMarkerOnlySnapshot(state)

internal fun DungeonRoomOverlayModule.mapPresentation(state: DungeonRoomOverlayGeometry.Snapshot?): String {
    if (hasAuthoritativeMapLayout(state))
        return if (lastMapScanRejection == "none") "authoritative-map" else "retained-map-after-invalid-read"
    if (isVerifiedLoadedCoreSnapshot(state)) return "verified-loaded-core-scan"
    if (isPlayerMarkerOnlySnapshot(state)) return "verified-player-marker"
    return if (visible()) "waiting-for-verified-data" else "unavailable"
}

internal fun DungeonRoomOverlayModule.playerMapCellSummary(state: DungeonRoomOverlayGeometry.Snapshot?): String {
    if (state == null) return "unavailable"
    val cell = state.playerCell()
    if (cell != null) return cell.componentX.toString() + "," + cell.componentZ
    return state.players().firstOrNull { it.localPlayer() }?.let { it.x().toString() + "," + it.z() }
        ?: "unavailable"
}

internal fun DungeonRoomOverlayModule.visibilityMode(): String = if (settings.revealUnopened.value())
    "map-pixels-plus-exact-loaded-room-cores" else "odin-viewable-plus-current-and-confirmed-doors"

internal fun DungeonRoomOverlayModule.currentMapRoomId(state: DungeonRoomOverlayGeometry.Snapshot?): String? {
    if (state == null) return null
    val playerCell = state.playerCell() ?: return null
    return state.cells().firstOrNull { cell ->
        cell.x() == playerCell.componentX && cell.z() == playerCell.componentZ &&
            cell.visibility() != DungeonRoomOverlayGeometry.RoomVisibility.UNKNOWN &&
            !cell.roomId().isNullOrBlank()
    }?.roomId()
}

internal fun DungeonRoomOverlayModule.activeRoomCores(): Map<Int, DungeonMapCoreScanner.RoomCore> = roomCoreScanner.snapshot()

internal fun DungeonRoomOverlayModule.activeRoomCoreAt(client: Minecraft, cell: DungeonGridRules.Cell?): DungeonMapCoreScanner.RoomCore? =
    if (cell == null) null else roomCoreScanner.roomCoreAt(client, cell)

internal fun DungeonRoomOverlayModule.hasLocalPlayerMarker(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    state != null && state.players().any { it.localPlayer() }

internal fun DungeonRoomOverlayModule.hasRenderableMapLayout(state: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
    DungeonRoomOverlayLifecycleRules.hasRenderableMapLayout(
        state != null && state.available(), hasAuthoritativeMapLayout(state), isVerifiedLoadedCoreSnapshot(state),
    )

internal fun DungeonRoomOverlayModule.reportAutomaticMapDiagnostics() {
    if (!isEnabled()) return
    diagnosticTick++
    // A status line is written at most every 20 ticks (heartbeat 100): build the ~10 room scans and strings only
    // when one can be written, not on every tick (S25-09).
    if (lastAutomaticDiagnosticTick != Long.MIN_VALUE && diagnosticTick - lastAutomaticDiagnosticTick < 20) return
    val current = snapshot
    val scannedCores = activeRoomCores()
    val coreDiagnostics = roomCoreScanner.diagnostics()
    val plan = mapRenderCache.resolve(current, settings.revealUnopened.value()).plan()
    val catalogCoreMatches = scannedCores.values.count { it != null && it.data != null }
    val unresolvedScannedCores = scannedCores.size - catalogCoreMatches
    val loadedCoreFallback = isVerifiedLoadedCoreSnapshot(current)
    val completeMultiTileRooms = if (loadedCoreFallback) current.rooms().count {
        it != null && it.footprintKnown() && it.footprint().size > 1
    } else 0
    val unresolvedCoreCells = if (loadedCoreFallback) maxOf(
        0, DungeonRoomOverlayLayout.GRID_CELLS * DungeonRoomOverlayLayout.GRID_CELLS - current.cells().size,
    ) else 0
    val roomCount = current.rooms().count { it != null && !isPartialCoreRoom(it) }
    val verifiedRooms = current.rooms().count {
        it != null && !isPartialCoreRoom(it) &&
            it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED
    }
    val catalogRooms = current.rooms().count { it != null && !"Unknown".equals(it.name(), ignoreCase = true) }
    val pixelTypedRooms = current.rooms().count {
        it != null && "Unknown".equals(it.name(), ignoreCase = true) &&
            it.type() != DungeonMapGeometry.RoomType.UNKNOWN
    }
    val unknownRooms = current.rooms().count {
        it != null && !isPartialCoreRoom(it) && it.footprint().isNotEmpty() &&
            it.type() == DungeonMapGeometry.RoomType.UNKNOWN
    }
    val partialCoreCells = current.rooms().count(::isPartialCoreRoom)
    val floor = DungeonContextTracker.currentFloor()?.displayName()
        ?: DungeonContextTracker.mapOverlayPreloadFloor()?.displayName() ?: "unknown"
    val mapPixelDoorEdges = lastMapGrid?.takeIf { it.available() }?.doors()?.size ?: 0
    val worldTrackerDoorEdges = DungeonDoorTracker.doors().size
    val authoritativeMap = hasAuthoritativeMapLayout(current)
    val playerMarkerOnly = isPlayerMarkerOnlySnapshot(current)
    val renderablePresentation = hasRenderableMapPresentation(current)
    val renderedPartialCoreCells = if (renderablePresentation)
        plan.visibleCells().count { isPartialCoreRoomId(it.roomId()) } else 0
    val retainedAge = if (lastGoodMapTick < 0) -1 else maxOf(0, activeMapTicks - lastGoodMapTick)
    val retainedCells = lastGoodMapSnapshot?.cells()?.size ?: 0
    val retainedRooms = lastGoodMapSnapshot?.rooms()?.size ?: 0
    val status = "enabled=true, dungeon=" + DungeonContextTracker.inDungeon() + ", floor=" + floor +
        ", detector=Odin" + ", mapContext=" + DungeonContextTracker.mapOverlayContextSource() +
        ", preload={" + DungeonContextTracker.mapOverlayPreloadDiagnostics() + "}" +
        ", pixels={" + DungeonContextTracker.mapOverlayPixelDiagnostics() + "}" +
        ", mapAvailable=" + (current != null && current.available()) +
        ", mapPresentation=" + mapPresentation(current) +
        ", playerMapCell=" + (if (renderablePresentation) playerMapCellSummary(current) else "unavailable") +
        ", mapSnapshot=" + when {
            authoritativeMap -> "authoritative"
            loadedCoreFallback -> "verified-loaded-core-scan"
            playerMarkerOnly -> "verified-player-marker"
            current.available() -> "available"
            else -> "unavailable"
        } +
        ", mapBuffer={" + lastMapBufferDiagnostics + "}" +
        ", mapBufferReads=" + mapBufferReads +
        ", mapReadRejection=" + lastMapScanRejection +
        ", retainedSnapshot[ageTicks=" + retainedAge + ",cells=" + retainedCells +
        ",rooms=" + retainedRooms + ",fallbackActive=" + (retainedAge > 0) + "]" +
        ", mapData=" + DungeonMapRoomDetector.current().status +
        ", coreScanCoverage[tiles=" + scannedCores.size + "/" +
        (DungeonRoomOverlayLayout.GRID_CELLS * DungeonRoomOverlayLayout.GRID_CELLS) +
        ",catalogMatches=" + catalogCoreMatches + ",unresolvedScanned=" + unresolvedScannedCores +
        ",completeMultiTileRooms=" + completeMultiTileRooms + ",unresolvedCells=" + unresolvedCoreCells +
        "," + coreDiagnostics + "]" +
        ", mapReconciliation=" + when {
            authoritativeMap -> "saved-map-pixels"
            current.available() -> "loaded-core-fallback"
            else -> "not-ready"
        } +
        ", cells=" + (if (renderablePresentation) plan.visibleCells().size else 0) +
        ", rooms=" + (if (renderablePresentation) roomCount else 0) +
        ", partialCoreCells=" + (if (renderablePresentation) partialCoreCells else 0) +
        ", renderedPartialCoreCells=" + renderedPartialCoreCells +
        ", verifiedUnopenedRooms=" + (if (renderablePresentation) verifiedRooms else 0) +
        ", roomAuthority[catalog=" + catalogRooms + ",mapPixel=" + pixelTypedRooms + ",unknown=" + unknownRooms + "]" +
        ", predictions=" + (if (authoritativeMap) current.predictions().size else 0) +
        ", exitMarkers=" + (if (renderablePresentation) plan.exits().size else 0) +
        ", renderedDoorMarkers=" + (if (renderablePresentation) renderedDoorMarkerCount(plan) else 0) +
        ", doorEvidence[mapPixelEdges=" + mapPixelDoorEdges + ",worldTrackerEdges=" + worldTrackerDoorEdges + "]" +
        ", players=" + (if (renderablePresentation) current.players().size else 0) +
        ", renderedPlayers=" + (if (renderablePresentation && settings.showPlayers.value()) current.players().size else 0) +
        ", playerProjection={" + lastPlayerMapDiagnostics + "}" +
        ", mapSource=" + (current?.reason() ?: "unavailable") +
        ", coreScan={" + coreDiagnostics + "}" +
        ", trackedRooms=" + secretProgress.trackedRoomCount() +
        ", currentRoom=" + (if (currentMapRoomId == null) "none" else "mapped") +
        ", actionbarUpdates=" + acceptedActionbarUpdates +
        ", revealUnopened=" + settings.revealUnopened.value() +
        ", showCheckmarks=" + settings.showCheckmarks.value() +
        ", disablePredictions=" + settings.disablePredictions.value() +
        ", coreScanNanos=" + lastCoreScanNanos + "/" + maximumCoreScanNanos +
        ", mapProjectionNanos=" + lastMapProjectionNanos + "/" + maximumMapProjectionNanos +
        ", mapProjectionCount=" + mapProjectionCount +
        ", hudRenderNanos=" + lastHudRenderNanos + "/" + maximumHudRenderNanos +
        ", hudRenderCount=" + hudRenderCount +
        ", playerTeleportSnaps=" + playerTeleportSnaps + ", playerSnapped=" + lastPlayerPositionSnapped +
        ", mapInfo={" + mapInfoDiagnostics() + "}" +
        ", render=" + lastRenderSummary
    val elapsed = diagnosticTick - lastAutomaticDiagnosticTick
    val changed = status != lastAutomaticDiagnostic
    if (lastAutomaticDiagnosticTick == Long.MIN_VALUE || changed && elapsed >= 20 || !changed && elapsed >= 100) {
        GeilerAddonsLog.write(
            Category.F7, name(), diagnosticTick,
            "STATUS " + status + ", coalescedChanges=" + coalescedAutomaticDiagnostics,
        )
        lastAutomaticDiagnosticTick = diagnosticTick
        lastAutomaticDiagnostic = status
        coalescedAutomaticDiagnostics = 0
    } else if (changed) {
        coalescedAutomaticDiagnostics++
    }
}

internal fun DungeonRoomOverlayModule.migrateLegacyAlignment(choices: Map<String, String>?, key: String, target: ChoiceSetting): Boolean {
    val legacy = choices?.get(key) ?: return false
    if (legacy == "Right") {
        target.setValue("Top Right")
        return true
    }
    if (legacy == "Left") {
        target.setValue("Top Left")
        return true
    }
    return false
}
