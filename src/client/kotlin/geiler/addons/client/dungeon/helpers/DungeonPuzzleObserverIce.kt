package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.ROOM_SCAN_PERIOD_TICKS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Guidance
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.IceFillStrategy
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Room
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.ScanStatus
import java.util.ArrayList
import java.util.Arrays
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.EntityTypes

internal fun DungeonPuzzleObserver.observeIceFill(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
    forceScan: Boolean,
    requestedStrategy: DungeonPuzzleObserver.IceFillStrategy?,
): DungeonPuzzleObserver.Guidance? {
    if (room.roomName != "Ice Fill") return null
    val activeClient = client ?: return null
    val strategy = requestedStrategy ?: DungeonPuzzleObserver.IceFillStrategy.EASY
    if (iceLevelIdentity != null && (iceLevelIdentity !== activeClient.level || roomIdentity(room) != iceRoomIdentity)) clearIceRoute()
    if (iceScanComplete && iceRouteStrategy != strategy) clearIceRoute()
    if (iceScanComplete) return iceGuidance()
    if (!forceScan && lastIceScanTick != Long.MIN_VALUE && clientTick - lastIceScanTick < ROOM_SCAN_PERIOD_TICKS) return null
    lastIceScanTick = clientTick
    val catalog = DungeonIceFillCatalog.bundled()
    if (!catalog.available()) return manual("Ice Fill", "The licensed route catalog is unavailable.", "No route was generated.")
    val identity = DungeonRoomIdentity.currentPuzzleRoom(activeClient)
    val transform = sourceRoomTransform(activeClient, identity)
    if (transform == null || !transform.resolved())
        return manual("Ice Fill", "The room orientation is not resolved yet.", "The full catalog route will be shown when the room scan is available.")
    val clay = clayBlock(transform)
    val route = ArrayList<IceFillRenderGeometry.Point>()
    for (floor in catalog.identifiers().indices) {
        val patterns = catalog.identifiers()[floor]
        for (pattern in patterns.indices) {
            val identifiers = patterns[pattern]
            if (identifiers.size < 2) continue
            val first = identifiers.first()
            val second = identifiers[1]
            val firstWorld = sourceRealPosition(BlockPos(first.x(), first.y(), first.z()), clay, transform.rotation())
            val secondWorld = sourceRealPosition(BlockPos(second.x(), second.y(), second.z()), clay, transform.rotation())
            val firstState = loadedState(activeClient, firstWorld)
            val secondState = loadedState(activeClient, secondWorld)
            if (firstState == null || secondState == null) {
                iceScanComplete = false
                return manual("Ice Fill", "A catalog identifier block is in an unloaded chunk.", "The scan will retry without requesting chunks.")
            }
            if (!firstState.isAir || secondState.isAir) continue
            for (point in catalog.route(strategy == DungeonPuzzleObserver.IceFillStrategy.HARD, floor, pattern)) {
                val world = sourceRealPosition(BlockPos(point.x(), point.y(), point.z()), clay, transform.rotation())
                route.add(IceFillRenderGeometry.Point(world.x + 0.5, world.y + 0.1, world.z + 0.5))
            }
            break
        }
    }
    iceWorldRoute = java.util.List.copyOf(route)
    iceRouteStrategy = strategy
    iceLevelIdentity = activeClient.level
    iceRoomIdentity = roomIdentity(room)
    iceScanComplete = true
    return iceGuidance()
}

internal fun DungeonPuzzleObserver.observeIcePath(client: Minecraft?, clientTick: Long, room: Room?): DungeonPuzzleObserver.Guidance {
    if (client == null || room == null || !client.isSameThread || client.level == null || room.roomName != "Ice Path") {
        clearIcePathRoute("room-or-client-unavailable")
        return DungeonPuzzleObserver.Guidance.of(
            "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "The exact Ice Path room is not available on the client thread.",
        )
    }
    val level = client.level ?: run {
        clearIcePathRoute("room-or-client-unavailable")
        return DungeonPuzzleObserver.Guidance.of(
            "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "The exact Ice Path room is not available on the client thread.",
        )
    }
    val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
    val transform = sourceRoomTransform(client, identity)
    if (transform == null || !transform.resolved()) {
        clearIcePathRoute("orientation-unresolved")
        return DungeonPuzzleObserver.Guidance.of(
            "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "The Ice Path room orientation is not resolved.",
        )
    }
    val clay = clayBlock(transform)
    val blocks = Array(DungeonIcePathSolver.BOARD_SIZE) { BooleanArray(DungeonIcePathSolver.BOARD_SIZE) }
    var loaded = 0
    var wallCount = 0
    for (row in 0 until DungeonIcePathSolver.BOARD_SIZE) {
        for (column in 0 until DungeonIcePathSolver.BOARD_SIZE) {
            val relative = BlockPos(23 - column, 67, 24 - row)
            val world = sourceRealPosition(relative, clay, transform.rotation())
            val state = loadedState(client, world)
            if (state == null) {
                clearIcePathRoute("board-incomplete")
                icePathScanDiagnostic = "state=partial;loaded=$loaded/289;reason=unloaded-block"
                return DungeonPuzzleObserver.Guidance.of(
                    "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
                    "A board block is in an unloaded chunk; the scan will retry without requesting chunks.",
                )
            }
            loaded++
            blocks[row][column] = !state.isAir
            if (blocks[row][column]) wallCount++
        }
    }
    val silverfish = ArrayList<DungeonIcePathSolver.Cell>(1)
    for (entity in level.entitiesForRendering()) {
        if (entity.isRemoved || !entity.isAlive || entity.type !== EntityTypes.SILVERFISH) continue
        val position = entity.blockPosition()
        if (kotlin.math.abs(position.y - 66) > 8) continue
        val relative = DungeonRoomRotationLogic.rotateToNorth(transform.rotation(), position.x - clay.x, position.z - clay.z)
        val row = 24 - relative[1]
        val column = 23 - relative[0]
        if (row in 0 until DungeonIcePathSolver.BOARD_SIZE && column in 0 until DungeonIcePathSolver.BOARD_SIZE)
            silverfish.add(DungeonIcePathSolver.Cell(row, column))
    }
    if (silverfish.size != 1) {
        clearIcePathRoute(if (silverfish.isEmpty()) "silverfish-missing" else "silverfish-ambiguous")
        icePathScanDiagnostic = "state=partial;loaded=$loaded/289;fish=${minOf(2, silverfish.size)};reason=" +
            if (silverfish.isEmpty()) "silverfish-missing" else "silverfish-ambiguous"
        return DungeonPuzzleObserver.Guidance.of(
            "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "A unique silverfish position on the loaded Ice Path board is required.",
        )
    }
    val currentIdentity = roomIdentity(room)
    val start = silverfish.first()
    val changed = icePathBoard == null || !Arrays.deepEquals(icePathBoard, blocks) || start != icePathSilverfish ||
        icePathLevelIdentity !== client.level || currentIdentity != icePathRoomIdentity
    if (changed) {
        icePathRoute = DungeonIcePathSolver.solve(blocks, start)
        icePathWorldRoute = icePathWorldPoints(icePathRoute, clay, transform.rotation())
        icePathBoard = blocks
        icePathSilverfish = start
        icePathLevelIdentity = client.level
        icePathRoomIdentity = currentIdentity
    }
    val boardSignature = Arrays.deepHashCode(blocks)
    val state = when {
        icePathRoute.isEmpty() -> "unreachable"
        icePathRoute.size == 1 -> "at-exit"
        else -> "solved"
    }
    icePathScanDiagnostic = "state=$state;loaded=$loaded/289;walls=$wallCount;fish=1;start=${start.row},${start.column};" +
        "routeStops=${icePathRoute.size};board=${Integer.toUnsignedString(boardSignature)};refresh=${if (changed) "changed" else "stable"}"
    return DungeonPuzzleObserver.Guidance.of(
        "Ice Path", emptyList(), DungeonPuzzleObserver.ScanStatus.COMPLETE,
        if (icePathRoute.isEmpty()) "The observed board has no route to the exit lane." else "A route is available; the line is rendered in the world.",
    )
}

internal fun DungeonPuzzleObserver.icePathWorldPoints(
    route: List<DungeonIcePathSolver.Cell>?,
    clay: BlockPos,
    rotation: DungeonRoomRotation.Rotation,
): List<DungeonIcePathSolver.Point> {
    if (route.isNullOrEmpty()) return emptyList()
    val points = ArrayList<DungeonIcePathSolver.Point>(route.size)
    for (cell in route) {
        val relative = BlockPos(23 - cell.column, 67, 24 - cell.row)
        val world = sourceRealPosition(relative, clay, rotation)
        points.add(DungeonIcePathSolver.Point(world.x + 0.5, world.y + 0.5, world.z + 0.5))
    }
    return java.util.List.copyOf(points)
}

internal fun DungeonPuzzleObserver.iceGuidance(): DungeonPuzzleObserver.Guidance {
    if (iceWorldRoute.isEmpty())
        return DungeonPuzzleObserver.Guidance.of("Ice Fill", listOf("No catalog pattern matched the identifier blocks."))
    val strategy = if (iceRouteStrategy == DungeonPuzzleObserver.IceFillStrategy.HARD) "Optimized" else "Default"
    return DungeonPuzzleObserver.Guidance.of("Ice Fill", listOf("$strategy route · ${iceWorldRoute.size} points"))
}

internal fun DungeonPuzzleObserver.observeTpMaze(client: Minecraft?, clientTick: Long, room: Room, forceScan: Boolean): DungeonPuzzleObserver.Guidance {
    if (client == null || client.level == null) return DungeonPuzzleObserver.Guidance.of("TP Maze", emptyList())
    if (forceScan || tpMazeCatalogDetection == null || !tpMazeCatalogDetection!!.known() || portalLevelIdentity !== client.level) {
        portalLevelIdentity = client.level
        val catalog = DungeonTpMazeCatalog.bundled()
        val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
        val transform = sourceRoomTransform(client, identity)
        val rotation = if (transform == null || !transform.resolved()) null else roomGridRotation(transform.rotation())
        tpMazeTransformDiagnostic = tpMazeTransformStatus(client, room, identity, transform)
        if (catalog == null || !catalog.available()) {
            tpMazeCatalogDetection = DungeonTpMazeRules.Detection.of(-1, emptyList(), DungeonTpMazeRules.UnknownReason.CATALOG_UNAVAILABLE)
            tpMazeCatalogDiagnostic = "unavailable:" + boundedDiagnostic(catalog?.reason() ?: "catalog-result-missing", 72)
        } else if (rotation == null) {
            tpMazeCatalogDetection = DungeonTpMazeRules.Detection.of(-1, emptyList(), DungeonTpMazeRules.UnknownReason.INCOMPLETE_SCAN)
            tpMazeCatalogDiagnostic = "available:pads=${catalog.pads().size}"
        } else {
            tpMazeCatalogDetection = DungeonTpMazeRules.Detection.of(
                rotation, DungeonTpMazeRules.pads(room.cell.baseX, room.cell.baseZ, catalog, rotation), null,
            )
            tpMazeCatalogDiagnostic = "available:pads=${catalog.pads().size}"
        }
        portalScanComplete = tpMazeCatalogDetection!!.known()
    }
    val detection = tpMazeCatalogDetection
    if (detection == null || !detection.known()) {
        val displayReason = if (detection?.unknownReason() == DungeonTpMazeRules.UnknownReason.CATALOG_UNAVAILABLE)
            "The portal catalog is unavailable." else "The room orientation is not resolved yet."
        val diagnostic = "TP Maze unresolved; ${tpMazeScanDiagnostic()}"
        return DungeonPuzzleObserver.Guidance.of(
            "TP Maze", listOf(displayReason, "No portal target is shown until the room orientation is known."),
            DungeonPuzzleObserver.ScanStatus.INCOMPLETE, diagnostic,
        )
    }
    val currentId = tpMazeCurrentPadId
    if (currentId == null) return DungeonPuzzleObserver.Guidance.of(
        "TP Maze", listOf("${detection.pads().size} portal pads mapped for this room.",
            "Enter a portal to identify the current group and show the next candidate."),
        DungeonPuzzleObserver.ScanStatus.COMPLETE, "TP Maze mapped; ${tpMazeScanDiagnostic()}",
    )
    val suggestedPadId = tpMazeSuggestedPadId
    val suggested = if (suggestedPadId == null) null else detection.pads().firstOrNull { it.id == suggestedPadId }
    val lines = ArrayList<String>()
    lines.add("Portal $currentId · ${tpMazeVisitedPadIds.size} pads visited.")
    if (suggested == null) {
        lines.add("No unvisited portal candidate remains in this group.")
    } else {
        val position = suggested.position
        if (position == null) {
            lines.add("The selected portal has no resolved position.")
        } else {
            lines.add("Next portal: ${suggested.id} · ${position.x + 0.5}, ${position.y + 0.5}, ${position.z + 0.5}.")
            lines.add("Follow the tracer manually.")
        }
    }
    return DungeonPuzzleObserver.Guidance.of(
        "TP Maze", lines, DungeonPuzzleObserver.ScanStatus.COMPLETE, "TP Maze guidance; ${tpMazeScanDiagnostic()}",
    )
}

internal fun DungeonPuzzleObserver.tpMazeTransformStatus(
    client: Minecraft,
    room: Room,
    identity: DungeonRoomIdentity.Snapshot?,
    transform: DungeonRoomRotation.Result?,
): String {
    if (identity == null) return "identity=missing"
    if (identity.geometry() == null) return "map-geometry=missing"
    if (identity.roomData() == null) {
        val core = visualRoomCoreScanner.roomCoreAt(client, room.cell)
        return if (core == null) "room-core=unloaded" else "room-core=unmapped:${core.hash}"
    }
    if (transform == null) return "transform=unavailable"
    if (!transform.resolved()) return "rotation=unresolved:" + boundedDiagnostic(transform.reason(), 76)
    return "rotation=${transform.rotation().name}"
}

internal fun DungeonPuzzleObserver.tpMazeScanDiagnostic(): String {
    val detection = tpMazeCatalogDetection
    val padCount = detection?.pads()?.size ?: 0
    val name = when {
        detection == null -> "unscanned"
        detection.known() -> "ready"
        else -> detection.unknownReason().toString()
    }
    return boundedDiagnostic(
        "identity=$tpMazeIdentityDiagnostic; transform=$tpMazeTransformDiagnostic; catalog=$tpMazeCatalogDiagnostic; " +
            "detection=$name; pads=$padCount; current=${valueOrDash(tpMazeCurrentPadId)}; visited=${tpMazeVisitedPadIds.size}; " +
            "candidates=${tpMazeViewCandidateIds.size}; next=${valueOrDash(tpMazeSuggestedPadId)}; correction=$tpMazeCorrectionDiagnostic", 260,
    )
}

internal fun DungeonPuzzleObserver.roomGridRotation(rotation: DungeonRoomRotation.Rotation?): Int? = when (rotation) {
    DungeonRoomRotation.Rotation.SOUTH -> 0
    DungeonRoomRotation.Rotation.WEST -> 3
    DungeonRoomRotation.Rotation.NORTH -> 2
    DungeonRoomRotation.Rotation.EAST -> 1
    null -> null
}
