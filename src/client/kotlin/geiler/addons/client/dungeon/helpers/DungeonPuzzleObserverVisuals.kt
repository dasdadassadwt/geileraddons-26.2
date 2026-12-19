package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.WATER_BOARD_INITIAL
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.parseWeirdosClaim
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.CreeperPairVisual
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Guidance
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.QuizOptionVisual
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Room
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.ScanStatus
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WaterBoardProgress
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WaterBoardVisual
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WaterFlowLine
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WeirdoNpcVisual
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WeirdosClaim
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WorldBlock
import geiler.addons.client.utility.ClientChunks
import java.util.ArrayList
import java.util.LinkedHashSet
import java.util.Locale
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.phys.AABB

internal fun DungeonPuzzleObserver.observeTicTacToe(
    client: Minecraft?,
    room: Room,
): DungeonPuzzleObserver.Guidance {
    ticTacToeSuggestion.scanWithoutSuggestion()
    if (client == null || !client.isSameThread || client.player == null || client.level == null)
        return ticTacToeUnavailable("client-unavailable", "Board not confirmed: client world is unavailable.")
    val level = client.level ?:
        return ticTacToeUnavailable("client-unavailable", "Board not confirmed: client world is unavailable.")
    val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
    val transform = sourceRoomTransform(client, identity)
    if (identity == null || transform == null || !transform.resolved())
        return ticTacToeUnavailable("transform-unresolved", "Board not confirmed: room orientation is unresolved.")

    val currentIdentity = roomIdentity(room)
    val clay = clayBlock(transform)
    val clayPosition = DungeonTicTacToeRules.Position(clay.x, clay.y, clay.z)
    val boardPositions = ArrayList<BlockPos>(9)
    for (row in 0 until 3) {
        for (column in 0 until 3) {
            val position = ticTacToeWorldPosition(
                DungeonTicTacToeRules.Cell(row, column), clayPosition, transform.rotation(),
            ) ?: return ticTacToeUnavailable("position-invalid", "Board not confirmed: a board square has no world position.")
            if (!ClientChunks.isLoaded(level, position))
                return ticTacToeUnavailable("cell-unloaded", "Board not confirmed: a board chunk is unavailable.")
            boardPositions.add(position)
        }
    }

    val minX = boardPositions.minOf { it.x }
    val minY = boardPositions.minOf { it.y }
    val minZ = boardPositions.minOf { it.z }
    val maxX = boardPositions.maxOf { it.x }
    val maxY = boardPositions.maxOf { it.y }
    val maxZ = boardPositions.maxOf { it.z }
    val bounds = AABB(minX - 0.2, minY - 0.2, minZ - 0.2, maxX + 1.2, maxY + 1.2, maxZ + 1.2)
    val pieces = ArrayList<DungeonTicTacToeRules.Piece>(9)
    for (frame in level.getEntities(EntityTypeTest.forClass(ItemFrame::class.java), bounds) { entity ->
        !entity.isRemoved && entity.isAlive
    }) {
        val item = frame.item
        if (item.isEmpty) continue
        val roomPosition = DungeonTicTacToeRules.toRoom(
            DungeonTicTacToeRules.Position(frame.blockPosition().x, frame.blockPosition().y, frame.blockPosition().z),
            clayPosition, transform.rotation(),
        ) ?: continue
        pieces.add(DungeonTicTacToeRules.Piece(roomPosition.x, roomPosition.y, roomPosition.z, ticTacToeMapColor(item, client)))
    }

    val analysis = DungeonTicTacToeRules.analyze(pieces)
    ticTacToeRoomIdentity = currentIdentity
    ticTacToeLevelIdentity = level
    if (analysis.status() == DungeonTicTacToeRules.Status.READY) {
        val target = ticTacToeWorldPosition(analysis.suggestedCell(), clayPosition, transform.rotation())
        if (target == null || !ClientChunks.isLoaded(level, target))
            return ticTacToeUnavailable("target-unloaded", "Board not confirmed: the suggested square is unavailable.")
        ticTacToeSuggestion.suggest(DungeonPuzzleObserver.WorldBlock(target.x, target.y, target.z))
        val suggested = cellLabel(analysis.suggestedCell())
        val lines = ArrayList<String>()
        lines.add("Place O at row ${analysis.suggestedCell()!!.row + 1}, column ${analysis.suggestedCell()!!.column + 1}.")
        updateTicTacToeDiagnostic("recognized", "none", analysis, suggested)
        return DungeonPuzzleObserver.Guidance.of(
            "Tic Tac Toe", lines, DungeonPuzzleObserver.ScanStatus.COMPLETE, "Recognized board; O to move.",
        )
    }
    if (analysis.status() == DungeonTicTacToeRules.Status.NOT_O_TURN) {
        updateTicTacToeDiagnostic("recognized", "not-o-turn", analysis, "-")
        return DungeonPuzzleObserver.Guidance.of(
            "Tic Tac Toe", listOf("Waiting for X to move."), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "The board is valid, but it is not O's turn.",
        )
    }
    if (analysis.status() == DungeonTicTacToeRules.Status.FINISHED) {
        ticTacToeSuggestion.clear()
        updateTicTacToeDiagnostic("recognized", "finished", analysis, "-")
        return DungeonPuzzleObserver.Guidance.of(
            "Tic Tac Toe", listOf("Board finished; no move suggested."), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
            "The game is finished.",
        )
    }
    val reason = analysis.rejection().name.lowercase(Locale.ROOT).replace('_', '-')
    updateTicTacToeDiagnostic("rejected", reason, analysis, "-")
    return DungeonPuzzleObserver.Guidance.of(
        "Tic Tac Toe", listOf("Board not confirmed: $reason."), DungeonPuzzleObserver.ScanStatus.INCOMPLETE,
        "Board rejected: $reason.",
    )
}

internal fun DungeonPuzzleObserver.ticTacToeUnavailable(reason: String, guidance: String): DungeonPuzzleObserver.Guidance {
    // Streaming chunks must not blink the marker: keep the held suggestion and its room until a real reset.
    if (reason != "cell-unloaded" && reason != "target-unloaded") {
        ticTacToeSuggestion.clear()
        ticTacToeRoomIdentity = null
        ticTacToeLevelIdentity = null
    }
    ticTacToeDiagnostic = boundedDiagnostic(
        "board=unknown;reason=$reason;pieces=0;X=0;O=0;turn=unknown;suggested=-", 240,
    )
    return DungeonPuzzleObserver.Guidance.of("Tic Tac Toe", listOf(guidance), DungeonPuzzleObserver.ScanStatus.INCOMPLETE, guidance)
}

internal fun DungeonPuzzleObserver.updateTicTacToeDiagnostic(
    board: String,
    reason: String,
    analysis: DungeonTicTacToeRules.Analysis,
    suggested: String,
) {
    ticTacToeDiagnostic = boundedDiagnostic(
        "board=$board;reason=$reason;pieces=${analysis.observedPieces()};X=${analysis.xCount()};O=${analysis.oCount()};" +
            "turn=${analysis.turn().name.lowercase(Locale.ROOT)};suggested=$suggested", 240,
    )
}

internal fun DungeonPuzzleObserver.cellLabel(cell: DungeonTicTacToeRules.Cell?): String =
    if (cell == null) "-" else "${cell.row + 1},${cell.column + 1}"

internal fun DungeonPuzzleObserver.ticTacToeWorldPosition(
    cell: DungeonTicTacToeRules.Cell?,
    clayPosition: DungeonTicTacToeRules.Position,
    rotation: DungeonRoomRotation.Rotation,
): BlockPos? {
    val position = DungeonTicTacToeRules.worldPositionForCell(cell, clayPosition, rotation)
    return if (position == null) null else BlockPos(position.x, position.y, position.z)
}

internal fun DungeonPuzzleObserver.ticTacToeMapColor(item: net.minecraft.world.item.ItemStack?, client: Minecraft): Int {
    if (item == null || !item.`is`(Items.FILLED_MAP)) return -1
    val mapId: MapId? = item.get(DataComponents.MAP_ID)
    if (mapId == null) return -1
    val level = client.level ?: return -1
    val map = MapItem.getSavedData(mapId, level) ?: return -1
    if (map.colors == null || map.colors.size <= 8256) return -1
    return java.lang.Byte.toUnsignedInt(map.colors[8256])
}

internal fun DungeonPuzzleObserver.quizOptionLabel(marker: String?): String = when (marker) {
    "ⓐ" -> "A"
    "ⓑ" -> "B"
    "ⓒ" -> "C"
    else -> "unknown"
}

internal fun DungeonPuzzleObserver.waterBoardStateSummary(): String {
    if (waterBoardFallbackDiagnostic.startsWith("source=signature-fallback;state=rejected;"))
        return boundedDiagnostic("locked=false;$waterBoardFallbackDiagnostic", 180)
    val progress = waterBoardProgress
    if (progress != null) return progress.diagnosticSummary()
    val scan = cachedWaterBoardScan
    if (scan == null) {
        if (waterBoardFallbackDiagnostic.startsWith("source=signature-fallback;"))
            return boundedDiagnostic("locked=false;$waterBoardFallbackDiagnostic", 180)
        return "locked=false;scan=unscanned"
    }
    val detection = scan.detection
    val state = if (detection == null) "unknown" else if (detection.known()) "match-awaiting-route" else "unknown:${detection.unknownReason()}"
    val source = if (scan.signatureFallback) "signature-fallback" else "room-catalog"
    val unknownReason = detection?.unknownReason()
    val rejection = scan.rejectionReason ?: unknownReason?.name?.lowercase(Locale.ROOT)?.replace('_', '-')
    return boundedDiagnostic("source=$source;locked=false;scan=$state" + (if (rejection == null) "" else ";reject=$rejection"), 180)
}

internal fun DungeonPuzzleObserver.waterBoardVisual(client: Minecraft, room: Room): DungeonPuzzleObserver.WaterBoardVisual {
    val progress = waterBoardProgress
    if (progress == null || waterBoardLevelIdentity !== client.level ||
        !progress.identity().startsWith("${room.floor}|${room.signature}|"))
        return DungeonPuzzleObserver.WaterBoardVisual.empty()
    val upcoming = ArrayList<DungeonPuzzleObserver.WorldBlock>(2)
    for (click in progress.pending()) {
        val position = progress.leverPositions()[click.leverId]
            ?: return DungeonPuzzleObserver.WaterBoardVisual.empty()
        upcoming.add(DungeonPuzzleObserver.WorldBlock(position.x, position.y, position.z))
        if (upcoming.size == 2) break
    }
    val flow = if (geiler.addons.client.module.impl.DungeonPuzzleSolversModule.waterPathPreview.value()) waterFlowLines(client, room, progress) else emptyList()
    return DungeonPuzzleObserver.WaterBoardVisual.of(upcoming, progress.scheduleLabels(client.level!!.gameTime), true, flow)
}

/** Levers whose toggle block has left its starting cell, so the lever was already used on this board. */
internal fun DungeonPuzzleObserver.waterBoardActiveLevers(client: Minecraft, room: Room, detection: DungeonWaterBoardRules.Detection): Set<String> {
    val active = LinkedHashSet<String>()
    val pattern = detection.patternId()
    for ((lever, offsets) in WATER_BOARD_INITIAL) {
        val offset = offsets.getOrNull(pattern) ?: continue
        val block = waterBoardLeverBlocks[lever] ?: continue
        val relative = BlockPos(
            DungeonWaterBoardFlow.ENTRANCE_X + offset.x, DungeonWaterBoardFlow.ENTRANCE_Y + offset.y,
            DungeonWaterBoardFlow.BOARD_Z + offset.z,
        )
        val state = loadedState(client, waterBoardPosition(room, detection.rotation(), relative)) ?: continue
        if (!state.`is`(block)) active.add(lever)
    }
    return active
}

internal fun DungeonPuzzleObserver.waterFlowLines(client: Minecraft, room: Room, progress: WaterBoardProgress): List<DungeonPuzzleObserver.WaterFlowLine> {
    val rotation = progress.rotation()
    val prospective = lookedAtWaterLever(client, room, progress)
    fun cell(x: Int, y: Int, z: Int) = loadedState(client, waterBoardPosition(room, rotation, BlockPos(x, y, z)))
    fun open(x: Int, y: Int): Boolean {
        val state = cell(x, y, DungeonWaterBoardFlow.BOARD_Z) ?: return false
        val clear = state.isAir || state.`is`(Blocks.WATER)
        if (prospective == null) return clear
        val behind = cell(x, y, DungeonWaterBoardFlow.BOARD_Z + 1)
        return clear && behind?.`is`(prospective) != true || state.`is`(prospective)
    }
    fun toLine(segment: DungeonWaterBoardFlow.Segment): DungeonPuzzleObserver.WaterFlowLine {
        val from = waterBoardPosition(room, rotation, BlockPos(segment.x1, segment.y1, DungeonWaterBoardFlow.BOARD_Z))
        val to = waterBoardPosition(room, rotation, BlockPos(segment.x2, segment.y2, DungeonWaterBoardFlow.BOARD_Z))
        return DungeonPuzzleObserver.WaterFlowLine(
            DungeonPuzzleObserver.WorldBlock(from.x, from.y, from.z),
            DungeonPuzzleObserver.WorldBlock(to.x, to.y, to.z), prospective != null,
        )
    }
    val segments = DungeonWaterBoardFlow.path { x, y -> open(x, y) }
    waterFlowDiagnostic = "segments=${segments.size};preview=${waterBoardLeverBlocks.entries.firstOrNull { it.value == prospective }?.key ?: "none"}"
    return segments.map(::toLine)
}

/** The toggle block the crosshair is on (on the board or its lever), whose flip the preview shows. */
internal fun DungeonPuzzleObserver.lookedAtWaterLever(client: Minecraft, room: Room, progress: WaterBoardProgress): net.minecraft.world.level.block.Block? {
    val hit = client.hitResult as? net.minecraft.world.phys.BlockHitResult ?: return null
    if (hit.type != net.minecraft.world.phys.HitResult.Type.BLOCK) return null
    val pos = hit.blockPos
    progress.leverPositions().entries.firstOrNull { it.value == pos }?.let { return waterBoardLeverBlocks[it.key] }
    val block = loadedState(client, pos)?.block ?: return null
    if (block !in waterBoardLeverBlocks.values) return null
    val rotation = progress.rotation()
    val a = waterBoardPosition(room, rotation, BlockPos(DungeonWaterBoardFlow.MIN_X, DungeonWaterBoardFlow.MIN_Y, DungeonWaterBoardFlow.BOARD_Z))
    val b = waterBoardPosition(room, rotation, BlockPos(DungeonWaterBoardFlow.MAX_X, DungeonWaterBoardFlow.MAX_Y, DungeonWaterBoardFlow.BOARD_Z + 1))
    val inside = pos.x in minOf(a.x, b.x)..maxOf(a.x, b.x) && pos.y in minOf(a.y, b.y)..maxOf(a.y, b.y) &&
        pos.z in minOf(a.z, b.z)..maxOf(a.z, b.z)
    return if (inside) block else null
}

internal fun DungeonPuzzleObserver.creeperPairVisuals(client: Minecraft, room: Room): List<DungeonPuzzleObserver.CreeperPairVisual> {
    val snapshot = cachedCreeperBeams
    if (snapshot == null || creeperBeamsLevelIdentity !== client.level || creeperBeamsResolvedRotation == null ||
        creeperBeamsRoomIdentity(room) != creeperBeamsRoomIdentity) return emptyList()
    val pairs = creeperBeamsFrozenPairs ?: return emptyList()
    val done = DungeonCreeperBeamsRules.stablePairProgress(pairs, snapshot.detection)
    val result = ArrayList<DungeonPuzzleObserver.CreeperPairVisual>(pairs.size)
    for (index in pairs.indices) {
        val pair = pairs[index]
        result.add(DungeonPuzzleObserver.CreeperPairVisual(worldBlock(pair.first), worldBlock(pair.second), done[index], index))
    }
    return java.util.List.copyOf(result)
}

internal fun DungeonPuzzleObserver.weirdosVisuals(
    client: Minecraft,
    currentRoom: Room,
    room: DungeonRoomIdentity.Snapshot,
): List<DungeonPuzzleObserver.WeirdoNpcVisual> {
    if (room.roomData() == null || room.geometry() == null || room.roomName() != "Three Weirdos") return emptyList()
    val roomName = room.roomName() ?: return emptyList()
    val mapSignature = room.mapSignature() ?: return emptyList()
    val cell = room.cell() ?: return emptyList()
    val geometry = room.geometry() ?: return emptyList()
    val snapshotRoom = Room(room.floor()?.name ?: "unknown", mapSignature, cell, roomName, geometry.shape() ?: "unknown")
    if (roomIdentity(currentRoom) != roomIdentity(snapshotRoom)) return emptyList()
    val result = ArrayList<DungeonPuzzleObserver.WeirdoNpcVisual>()
    for (marker in weirdosMarkers.snapshot(roomIdentity(currentRoom), client.level)) {
        val chest = BlockPos(marker.x(), marker.y(), marker.z())
        if (!ClientChunks.isLoaded(client.level!!, chest)) continue
        result.add(
            DungeonPuzzleObserver.WeirdoNpcVisual.of(
                DungeonPuzzleObserver.WorldBlock(chest.x, chest.y, chest.z), marker.speaker(), marker.correctChest(),
            ),
        )
    }
    return java.util.List.copyOf(result)
}

internal fun DungeonPuzzleObserver.quizVisuals(client: Minecraft, room: Room): List<DungeonPuzzleObserver.QuizOptionVisual> {
    val option = quizTracker.confirmedOption()
    if (room.roomName != "Quiz") {
        quizVisualDiagnostic = "room=not-quiz"
        return emptyList()
    }
    if (quizTracker.question() == null || quizTracker.acceptedAnswers().isEmpty()) {
        quizVisualDiagnostic = "question=unmatched"
        return emptyList()
    }
    if (option == null) {
        quizVisualDiagnostic = "option=unconfirmed"
        return emptyList()
    }
    val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
    if (identity == null) {
        quizVisualDiagnostic = "identity=" + boundedDiagnostic(mapIdentityFailure(client), 64)
        return emptyList()
    }
    val transform = sourceRoomTransform(client, identity)
    if (transform == null || !transform.resolved()) {
        quizVisualDiagnostic = "transform=" + quizTransformDiagnostic(client, identity, transform)
        return emptyList()
    }
    val index = when (option.marker()) {
        "ⓐ" -> 0
        "ⓑ" -> 1
        "ⓒ" -> 2
        else -> -1
    }
    if (index < 0) {
        quizVisualDiagnostic = "option=invalid-marker"
        return emptyList()
    }
    val relative = when (index) {
        0 -> BlockPos(20, 70, 6)
        1 -> BlockPos(15, 70, 9)
        else -> BlockPos(10, 70, 6)
    }
    val clay = clayBlock(transform)
    val world = sourceRealPosition(relative, clay, transform.rotation()).offset(0, -1, 0)
    if (!ClientChunks.isLoaded(client.level!!, world)) {
        quizVisualDiagnostic = "marker=unloaded"
        return emptyList()
    }
    quizVisualDiagnostic = "marker=ready;rotation=${transform.rotation().name}"
    return listOf(
        DungeonPuzzleObserver.QuizOptionVisual.of(
            option.marker().orEmpty(), option.answer().orEmpty(),
            DungeonPuzzleObserver.WorldBlock(world.x, world.y, world.z), true,
        ),
    )
}

internal fun DungeonPuzzleObserver.quizTransformDiagnostic(
    client: Minecraft,
    identity: DungeonRoomIdentity.Snapshot,
    transform: DungeonRoomRotation.Result?,
): String {
    if (identity.roomData() == null) {
        val core = visualRoomCoreScanner.roomCoreAt(client, identity.cell())
        return if (core == null) "room-core-unloaded" else "room-core-unmapped:${core.hash}"
    }
    if (identity.geometry() == null) return "map-geometry-missing"
    if (transform == null) return "unavailable"
    return "unresolved:" + boundedDiagnostic(transform.reason(), 64)
}

internal fun DungeonPuzzleObserver.sourceRoomTransform(
    client: Minecraft,
    room: DungeonRoomIdentity.Snapshot?,
): DungeonRoomRotation.Result? {
    if (room == null || room.roomData() == null || room.geometry() == null) return null
    val core = visualRoomCoreScanner.roomCoreAt(client, room.cell()) ?: return null
    val data = core.data ?: return null
    val tileIndices = room.connectedCells().map { offset ->
        (room.cell().componentZ + offset.z) * 6 + room.cell().componentX + offset.x
    }
    return DungeonRoomRotation.resolve(data, tileIndices, core.highestBlock) { probe ->
        val state = loadedState(client, BlockPos(probe.x(), probe.y(), probe.z()))
        when {
            state == null -> DungeonRoomRotation.ProbeState.UNAVAILABLE
            state.`is`(Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE)) -> DungeonRoomRotation.ProbeState.BLUE_TERRACOTTA
            else -> DungeonRoomRotation.ProbeState.OTHER
        }
    }
}

/** The room's clay marker block, the origin every relative puzzle position is measured from. */
internal fun clayBlock(transform: DungeonRoomRotation.Result): BlockPos =
    BlockPos(transform.clayPosition().x(), transform.clayPosition().y(), transform.clayPosition().z())

internal fun DungeonPuzzleObserver.sourceRealPosition(
    relative: BlockPos,
    clay: BlockPos,
    rotation: DungeonRoomRotation.Rotation,
): BlockPos {
    val world = DungeonRoomRotationLogic.rotateAroundNorth(rotation, relative.x, relative.z)
    return BlockPos(clay.x + world[0], relative.y, clay.z + world[1])
}

internal fun DungeonPuzzleObserver.knownBeamEndpoint(kind: DungeonCreeperBeamsRules.BlockKind): Boolean =
    kind == DungeonCreeperBeamsRules.BlockKind.SEA_LANTERN || kind == DungeonCreeperBeamsRules.BlockKind.PRISMARINE

internal fun DungeonPuzzleObserver.worldBlock(endpoint: DungeonCreeperBeamsRules.Endpoint?): DungeonPuzzleObserver.WorldBlock? =
    if (endpoint == null) null else DungeonPuzzleObserver.WorldBlock(endpoint.x, endpoint.y, endpoint.z)

internal fun DungeonPuzzleObserver.worldPosition(endpoint: DungeonCreeperBeamsRules.Endpoint?): DungeonCreeperBeamsRules.WorldPosition? =
    if (endpoint == null) null else DungeonCreeperBeamsRules.WorldPosition(endpoint.x, endpoint.y, endpoint.z)

internal fun DungeonPuzzleObserver.sourceWeirdosChestPosition(
    npc: ArmorStand,
    clay: BlockPos,
    rotation: DungeonRoomRotation.Rotation,
): BlockPos {
    val worldX = npc.x.toInt() - 1
    val worldZ = npc.z.toInt() - 1
    val relative = DungeonRoomRotationLogic.rotateToNorth(rotation, worldX - clay.x, worldZ - clay.z)
    val world = DungeonRoomRotationLogic.rotateAroundNorth(rotation, relative[0] + 1, relative[1])
    return BlockPos(clay.x + world[0], 69, clay.z + world[1])
}

internal fun DungeonPuzzleObserver.weirdosClaim(statement: String?): WeirdosClaim? {
    val correctChest = parseWeirdosClaim(statement) ?: return null
    return WeirdosClaim(correctChest)
}

internal fun DungeonPuzzleObserver.blockKind(state: net.minecraft.world.level.block.state.BlockState?): DungeonCreeperBeamsRules.BlockKind = when {
    state == null -> DungeonCreeperBeamsRules.BlockKind.OTHER
    state.`is`(Blocks.SEA_LANTERN) -> DungeonCreeperBeamsRules.BlockKind.SEA_LANTERN
    state.`is`(Blocks.PRISMARINE) -> DungeonCreeperBeamsRules.BlockKind.PRISMARINE
    else -> DungeonCreeperBeamsRules.BlockKind.OTHER
}
