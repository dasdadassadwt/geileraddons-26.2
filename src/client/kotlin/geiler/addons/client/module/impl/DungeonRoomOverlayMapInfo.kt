package geiler.addons.client.module.impl

import geiler.addons.client.access.PlayerTabOverlayAccess
import geiler.addons.client.dungeon.*
import geiler.addons.client.dungeon.helpers.*
import geiler.addons.client.dungeon.score.DungeonScoreState
import geiler.addons.client.module.*
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.PLAYER_MARKER_ONLY_REASON
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.VERIFIED_LOADED_CORE_REASON
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.doorKind
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.DungeonTabSnapshot
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.MapInfoDraw
import geiler.addons.client.presentation.PlayerTabNameSource
import geiler.addons.client.utility.ClientChunks
import java.util.ArrayList
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks

internal fun DungeonRoomOverlayModule.recordMapProjectionTime(startedNanos: Long) {
    lastMapProjectionNanos = maxOf(0L, System.nanoTime() - startedNanos)
    maximumMapProjectionNanos = maxOf(maximumMapProjectionNanos, lastMapProjectionNanos)
    mapProjectionCount++
}

internal fun DungeonRoomOverlayModule.mapUnavailableSnapshot(
    client: Minecraft?,
    mapReason: String?,
    tab: DungeonTabSnapshot?,
): DungeonRoomOverlayGeometry.Snapshot {
    if (client?.player == null || client.level == null || !DungeonContextTracker.isMapOverlayContextActive())
        return DungeonRoomOverlayGeometry.Snapshot.unavailable(
            mapReason ?: "map data is unavailable outside a confirmed map context",
        )
    val playerCell = currentPlayerCell(client)
    val currentPlayers = localPlayerMarkers(client)
    val roster = tab?.roster ?: emptyList()
    val retainedPlayers = playerMarkerRetention.merge(currentPlayers, roster, playerMarkerTick)
    lastPlayerMapDiagnostics = localPlayerProjectionDiagnostics(currentPlayers.isNotEmpty()) +
        ",retention={" + retainedPlayers.diagnostics() + "}"
    // Tracker edges attach only to exact core-backed rooms and rendering requires a visible endpoint.
    val world = DungeonWorldRoomProjection.project(
        activeRoomCores().mapKeys { it.key as Int? },
        playerCell,
        retainedPlayers.players(),
        observedMapDoors(),
    )
    val retained = if (lastGoodMapSnapshot == null) world
        else DungeonRoomOverlaySnapshotRetention.merge(lastGoodMapSnapshot, world) ?: world
    // Until Hypixel sends map pixels, mark the rest of the floor's footprint so the whole layout shows early.
    val placeholders = if (lastGoodMapSnapshot != null) emptyList() else DungeonFloorGrid.placeholderCells(
        (DungeonContextTracker.currentFloor() ?: DungeonContextTracker.mapOverlayPreloadFloor())?.number(),
        if (retained.available()) retained.cells() else emptyList(),
    )
    lastPlaceholderTiles = placeholders.size
    if (!retained.available() && placeholders.isEmpty())
        return playerMarkerOnlySnapshot(client, mapReason, retainedPlayers.players())
    val retainedCells = if (retained.available()) retained.cells() else emptyList()
    val retainedRooms = if (retained.available()) retained.rooms() else emptyList()
    val retainedPredictions = if (retained.available()) retained.predictions() else emptyList()
    val retainedEvidence = "world={" + world.reason() + "};lastGood={" +
        (lastGoodMapSnapshot?.reason() ?: "none") + "}"
    val reason = VERIFIED_LOADED_CORE_REASON + ";retained=" + (lastGoodMapSnapshot != null) +
        ";placeholders=" + placeholders.size +
        ";evidence={" + retainedEvidence + "};mapRead=" + (mapReason ?: "invalid")
    return snapshotWithSecretProgress(
        DungeonRoomOverlayGeometry.Snapshot.of(
            true, retainedCells + placeholders, retainedRooms, playerCell,
            retainedPlayers.players(), reason, retainedPredictions,
        ),
    )
}

internal fun DungeonRoomOverlayModule.refreshLifecycleFromRetainedGrid(client: Minecraft?) {
    val activeClient = client ?: return
    val playerCell = currentPlayerCell(activeClient)
    val grid = lastMapGrid
    val level = activeClient.level
    if (grid != null && grid.available()) {
        refreshCurrentMapRoom(activeClient, grid, playerCell)
        val state = observeRoomLifecycle(activeClient, grid, playerCell)
        if (state.enteredRoomId() != null) lastEnteredRoomId = state.enteredRoomId()
    } else if (level != null) {
        val tile = if (playerCell == null) -1 else playerCell.componentX + playerCell.componentZ * 6
        roomLifecycle.observe(level, DungeonContextTracker.inDungeon(), inBossPhase(),
            null, false, tile, emptyList())
    }
}

internal fun DungeonRoomOverlayModule.currentPlayerCell(client: Minecraft?): DungeonGridRules.Cell? {
    val player = client?.player ?: return null
    val worldCell = DungeonMapGeometry.physicalCellAt(player.x, player.z)
    return if (worldCell == null) null
        else DungeonGridRules.cellAtOrigin(worldCell.baseX, worldCell.baseZ)
}

internal fun DungeonRoomOverlayModule.localPlayerMarkers(client: Minecraft?): List<DungeonRoomOverlayGeometry.PlayerMarker> {
    val player = client?.player ?: return emptyList()
    val marker = DungeonPlayerMap.projectLoadedPosition(
        player.gameProfile.name, true, "", player.x, player.z, player.yRot,
    )
    return if (marker != null && marker.x() >= 0 && marker.x() < DungeonRoomOverlayLayout.GRID_CELLS &&
        marker.z() >= 0 && marker.z() < DungeonRoomOverlayLayout.GRID_CELLS) listOf(marker) else emptyList()
}

internal fun DungeonRoomOverlayModule.recordMapBuffer(colors: ByteArray?, result: DungeonMapGrid.ScanResult?) {
    mapBufferReads++
    if (colors == null) {
        lastMapScanRejection = "saved-map-data-unavailable"
        lastMapBufferDiagnostics = "bytes=0,pixel0=na,complete=false,scan=rejected,rejection=" +
            lastMapScanRejection
        return
    }
    val complete = colors.size >= DungeonMapGeometry.MAP_SIZE * DungeonMapGeometry.MAP_SIZE
    val firstPixel = if (colors.isEmpty()) -1 else colors[0].toInt() and 0xFF
    val rejection = when {
        result == null -> "scan-not-run"
        result.available() -> "none"
        else -> result.reason()
    }
    lastMapScanRejection = rejection
    lastMapBufferDiagnostics = "bytes=" + colors.size + ",pixel0=" +
        (if (firstPixel < 0) "na" else firstPixel) + ",complete=" + complete +
        ",scan=" + (if (result?.available() == true) "accepted" else "rejected") +
        ",rejection=" + rejection
}

internal fun DungeonRoomOverlayModule.playerMarkerOnlySnapshot(
    client: Minecraft?,
    mapReason: String?,
    players: List<DungeonRoomOverlayGeometry.PlayerMarker>?,
): DungeonRoomOverlayGeometry.Snapshot {
    val unavailable = DungeonRoomOverlayGeometry.Snapshot.unavailable(mapReason ?: "waiting for verified room identity")
    if (client?.player == null || client.level == null || !DungeonContextTracker.isMapOverlayContextActive())
        return unavailable
    val safePlayers = players?.toList() ?: emptyList()
    if (safePlayers.isEmpty()) return unavailable
    return DungeonRoomOverlayGeometry.Snapshot.of(true, emptyList(), emptyList(), null, safePlayers, PLAYER_MARKER_ONLY_REASON)
}

internal fun DungeonRoomOverlayModule.localPlayerProjectionDiagnostics(projected: Boolean): String =
    "roster=0,loadedEntities=1,decorations=0,loadedMatches=0,unresolvedRoster=0,local=" +
        projected + ",localSource=client.player,decorationIdentity=unassigned"

internal fun DungeonRoomOverlayModule.observeRoomLifecycle(
    client: Minecraft,
    mapGrid: DungeonMapGrid.ScanResult?,
    playerCell: DungeonGridRules.Cell?,
): DungeonRoomLifecycle.Snapshot {
    val inDungeon = DungeonContextTracker.inDungeon()
    val inBoss = inBossPhase()
    val playerTile = if (playerCell == null) -1 else playerCell.componentX + playerCell.componentZ * 6
    val level = client.level
    if (!inDungeon || inBoss || level == null || mapGrid == null || !mapGrid.available() || playerCell == null)
        return roomLifecycle.observe(level, inDungeon, inBoss, null, false, playerTile, emptyList())
    val mapRoom = mapGrid.rooms().firstOrNull { it != null && it.segments().contains(playerTile) }
        ?: return roomLifecycle.observe(level, true, false, null, false, playerTile, emptyList())
    val roomCore = activeRoomCoreAt(client, playerCell)
    val roomData = roomCore?.data
    if (roomData == null || roomData.shape() != mapRoom.shape())
        return roomLifecycle.observe(level, true, false, null, false, playerTile, emptyList())
    val rotation = DungeonRoomRotation.resolve(roomData, mapRoom.segments(), roomCore.highestBlock) { probe ->
        val position = BlockPos(probe.x(), probe.y(), probe.z())
        if (!ClientChunks.isLoaded(level, position)) DungeonRoomRotation.ProbeState.UNAVAILABLE
        else if (level.getBlockState(position).block == Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE))
            DungeonRoomRotation.ProbeState.BLUE_TERRACOTTA
        else DungeonRoomRotation.ProbeState.OTHER
    }
    val player = client.player ?: return roomLifecycle.observe(
        level, true, false, null, false, playerTile, emptyList(),
    )
    val heightReady = DungeonRoomRotation.passesHeightGate(
        player.blockPosition().y, roomCore.highestBlock, client.singleplayerServer != null,
    )
    val roomReady = rotation.resolved() && heightReady
    val roomId = if (roomReady) DungeonRoomLifecycle.roomId(mapRoom.segments()) else null
    return roomLifecycle.observe(level, true, false, roomId, roomReady,
        playerTile, if (roomReady) mapRoom.segments() else emptyList())
}

internal fun DungeonRoomOverlayModule.inBossPhase(): Boolean =
    DungeonContextTracker.inDungeon() && !DungeonContextTracker.isMobEspPhase()

internal fun DungeonRoomOverlayModule.observedMapDoors(): List<DungeonRoomOverlayGeometry.ObservedDoor> =
    DungeonDoorTracker.doors().map { door ->
        DungeonRoomOverlayGeometry.ObservedDoor.of(door.firstCell(), door.secondCell(), doorKind(door.type()))
    }

internal fun DungeonRoomOverlayModule.dungeonTabSnapshot(client: Minecraft?): DungeonTabSnapshot {
    val player = client?.player ?: return DungeonTabSnapshot(emptyList(), emptyList(), -1)
    val gui = client.gui ?: return DungeonTabSnapshot(emptyList(), emptyList(), -1)
    if (player.connection == null) return DungeonTabSnapshot(emptyList(), emptyList(), -1)
    val overlay = gui.hud.tabList ?: return DungeonTabSnapshot(emptyList(), emptyList(), -1)
    var ordered: List<PlayerInfo> = emptyList()
    try {
        val candidate = (overlay as PlayerTabOverlayAccess).`geileraddons$getPlayerInfos`()
        if (!candidate.isNullOrEmpty()) ordered = candidate
    } catch (_: RuntimeException) {
        // Loaded entities remain the safe fallback when vanilla tab ordering is unavailable.
    } catch (_: LinkageError) {
        // Keep a loaded player fallback if the optional tab accessor is unavailable.
    }
    if (ordered.isEmpty()) {
        val fallback = ArrayList(player.connection.listedOnlinePlayers)
        if (fallback.isNotEmpty()) ordered = fallback.toList()
    }
    val lines = ordered.map { PlayerTabNameSource.rawLine(it) }
    return DungeonTabSnapshot(
        lines, DungeonPlayerRoster.currentDungeonRows(lines, DungeonPlayerRoster.snapshot()),
        DungeonMapGrid.puzzleCountFromTabLines(lines),
    )
}

/** The panel is part of the map box except in the boss phase when it is set to hide there. */
internal fun DungeonRoomOverlayModule.mapInfoShown(): Boolean =
    settings.mapInfo.value() && !(settings.mapInfoHideInBoss.value() && DungeonScoreState.core.inBoss)

internal fun DungeonRoomOverlayModule.mapInfoHeight(): Int = if (mapInfoShown()) DungeonMapInfoLogic.PANEL_HEIGHT else 0

internal fun DungeonRoomOverlayModule.mapInfoOptions() = DungeonMapInfoLogic.Options(
    includeRemaining = settings.mapInfoIncludeRemaining.value(),
    remainingIsAll = settings.mapInfoRemaining.value() == "Remaining",
    showUnfound = settings.mapInfoDeaths.value() == "Unfound",
)

/** Bounded evidence of what the Map Info panel is fed: counts and flags only, no names. */
internal fun DungeonRoomOverlayModule.mapInfoDiagnostics(): String {
    if (!settings.mapInfo.value()) return "off"
    val info = DungeonMapInfoLogic.info(DungeonScoreState.core, 0)
    return "shown=" + mapInfoShown() + ",found=" + info.secretsFound + ",percent=" + info.secretsPercent +
        ",total=" + info.totalSecrets + ",needed=" + info.neededSecrets + ",deaths=" + info.deaths +
        ",crypts=" + info.crypts + ",mimic=" + info.mimic + ",prince=" + info.prince + ",bats=" + info.batKillers +
        ",paul=" + info.paul + ",floor=" + info.floorNumber + ",score=" + (info.score ?: "none") +
        ",boss=" + DungeonScoreState.core.inBoss
}

/** Secrets of the rooms already opened on the map: the "known" part of the Unfound count. */
internal fun DungeonRoomOverlayModule.knownSecrets(state: DungeonRoomOverlayGeometry.Snapshot): Int =
    state.rooms().filter { it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED }
        .sumOf { it.maxSecrets() }

/** Draws the Map Info panel under the map, in the map's own scaled space, as wide as the map. */
internal fun DungeonRoomOverlayModule.drawMapInfo(
    graphics: GuiGraphicsExtractor,
    font: Font,
    state: DungeonRoomOverlayGeometry.Snapshot,
    layout: DungeonRoomOverlayLayout.Layout,
    preview: Boolean,
) {
    if (!mapInfoShown()) return
    val info = if (preview) DungeonMapInfoLogic.sampleInfo()
    else DungeonMapInfoLogic.info(DungeonScoreState.core, knownSecrets(state))
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(0f, layout.height.toFloat())
    if (settings.showBackground.value()) graphics.fill(0, 0, layout.width, DungeonMapInfoLogic.PANEL_HEIGHT, settings.mapInfoBackground.argb())
    val options = mapInfoOptions()
    // The strings and their layout only change with the info, the options or the map width (L-99).
    val cached = mapInfoDraw
    val draw = if (cached != null && cached.info == info && cached.options == options && cached.width == layout.width) cached else {
        val fit = DungeonMapInfoLogic.fitScale(layout.width, info, options) { font.width(it) }
        MapInfoDraw(info, options, layout.width, fit,
            DungeonMapInfoLogic.layout((layout.width / fit).toInt(), info, options) { font.width(it) }).also { mapInfoDraw = it }
    }
    // A narrow map shrinks the text so the secrets and score (and the second row) never overlap.
    pose.translate(0f, (DungeonMapInfoLogic.PANEL_HEIGHT * (1f - draw.fit)) / 2f)
    pose.scale(draw.fit, draw.fit)
    for (line in draw.lines) graphics.text(font, Component.literal(line.text), line.x, line.y, 0xFFFFFFFF.toInt())
    pose.popMatrix()
}
