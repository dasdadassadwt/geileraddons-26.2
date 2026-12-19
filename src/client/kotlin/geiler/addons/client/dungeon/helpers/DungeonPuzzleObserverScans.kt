package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGridRules
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.AssistModuleObservation
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.BLAZE_SCAN_PERIOD_TICKS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.ROOM_SCAN_PERIOD_TICKS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.WATER_BOARD_LEVERS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.WATER_BOARD_MARKERS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Companion.WATER_BOARD_SCAN_PERIOD_TICKS
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.CreeperBeamsSnapshot
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Guidance
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.Room
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.ScanStatus
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WaterBoardProgress
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver.WaterBoardScan
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ClientChunks
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Locale
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB

internal fun DungeonPuzzleObserver.observeBlazes(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
    blazeRoomPosition: String?,
): DungeonPuzzleObserver.Guidance? {
    if (lastBlazeScanTick == Long.MIN_VALUE || clientTick - lastBlazeScanTick >= BLAZE_SCAN_PERIOD_TICKS) {
        cachedBlazes = scanBlazes(client, room)
        lastBlazeScanTick = clientTick
    }
    val observations = cachedBlazes
    if (observations.isEmpty()) return null
    val targets = observations.map { DungeonPuzzleLogic.BlazeTarget(it.id, it.health) }
    val position = DungeonBlazeRules.positionForRoomName(room.roomName)
    val ordered = when (position) {
        DungeonBlazeRules.Position.LOWER -> DungeonPuzzleLogic.orderBlazes(targets, true)
        DungeonBlazeRules.Position.HIGHER -> DungeonPuzzleLogic.orderBlazes(targets, false)
        DungeonBlazeRules.Position.UNSET -> emptyList()
    }
    if (ordered.isEmpty()) {
        val reason = DungeonBlazeRules.orderUnavailableMessage(room.roomName, blazeRoomPosition)
        return DungeonPuzzleObserver.Guidance.of(
            "Blaze", listOf("${observations.size} loaded Blaze health labels observed.", reason),
            DungeonPuzzleObserver.ScanStatus.PARTIAL, reason,
        )
    }
    val lines = ordered.map { "${it.stableId} · ${it.health} HP" }
    return DungeonPuzzleObserver.Guidance.of("Blaze", lines)
}

internal fun DungeonPuzzleObserver.observeWeirdos(): DungeonPuzzleObserver.Guidance? {
    if (weirdosStatements.isEmpty()) return null
    val markers = weirdosMarkers.snapshot(roomSignature, weirdosLevelIdentity)
    if (markers.isEmpty()) {
        val reason = "No direct reward-chest claim has been recognized yet."
        return DungeonPuzzleObserver.Guidance.of(
            "Three Weirdos", listOf(reason), DungeonPuzzleObserver.ScanStatus.PARTIAL, reason,
        )
    }
    val lines = markers.map { (if (it.correctChest()) "Correct chest: " else "Not the reward chest: ") + it.speaker() }
    return DungeonPuzzleObserver.Guidance.of("Three Weirdos", lines)
}

internal fun DungeonPuzzleObserver.observeQuiz(client: Minecraft?): DungeonPuzzleObserver.Guidance =
    DungeonPuzzleObserver.Guidance.of("Quiz", emptyList())

internal fun DungeonPuzzleObserver.observeBoulder(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
): DungeonPuzzleObserver.Guidance? {
    if (room.roomName != "Boulder" || client == null) return null
    val level = client.level ?: return null
    val identity = roomIdentity(room)
    if (identity != boulderRoomIdentity || boulderLevelIdentity !== level) {
        boulderRoomIdentity = identity
        boulderLevelIdentity = level
        boulderDetection = null
        boulderScanDiagnostic = "not-scanned"
        boulderProgress.clear()
        lastBoulderScanTick = Long.MIN_VALUE
    }
    if (boulderDetection == null || (!boulderDetection!!.known() &&
            (lastBoulderScanTick == Long.MIN_VALUE || clientTick - lastBoulderScanTick >= ROOM_SCAN_PERIOD_TICKS))) {
        lastBoulderScanTick = clientTick
        val catalog = DungeonBoulderCatalog.bundled()
        val identitySnapshot = DungeonRoomIdentity.currentPuzzleRoom(client)
        val transform = sourceRoomTransform(client, identitySnapshot)
        val rotation = if (transform == null || !transform.resolved()) null else roomGridRotation(transform.rotation())
        val observations = ArrayList<DungeonBoulderRules.ObservedBlock>()
        var complete = catalog.available() && rotation != null
        if (rotation != null) for (position in DungeonBoulderRules.probePositions(room.cell.baseX, room.cell.baseZ, rotation)) {
            val world = BlockPos(position.x(), position.y(), position.z())
            if (!ClientChunks.isLoaded(level, world)) {
                complete = false
                break
            }
            observations.add(
                DungeonBoulderRules.ObservedBlock(
                    DungeonBoulderRules.WorldPosition(position.x(), position.y(), position.z()), level.getBlockState(world).isAir,
                ),
            )
        }
        boulderDetection = if (rotation == null) {
            DungeonBoulderRules.Detection.of(-1, null, emptyList(), DungeonBoulderRules.UnknownReason.AMBIGUOUS_ORIENTATION)
        } else {
            DungeonBoulderRules.detectAtRotation(room.cell.baseX, room.cell.baseZ, catalog, observations, complete, rotation)
        }
        val detection = boulderDetection!!
        val scanCoverage = "y=65:loaded=${observations.size}/42:complete=$complete"
        val observedSignature = if (observations.size == 42) ":signature=" + observations.joinToString("") {
            if (java.lang.Boolean.TRUE == it.isAir()) "0" else "1"
        } else ""
        boulderScanDiagnostic = if (detection.known()) {
            "$scanCoverage:matched:r${detection.rotation()}:signature=${detection.signature()}:targets=${detection.targets().size}"
        } else {
            "$scanCoverage$observedSignature:unknown:${detection.unknownReason()}:rotation=${rotation ?: "unknown"}"
        }
    }
    val detection = boulderDetection
    if (detection == null || !detection.known()) {
        val reason = if (detection == null) "The built-in Boulder signatures are unavailable." else when (detection.unknownReason()) {
            DungeonBoulderRules.UnknownReason.INCOMPLETE_SCAN -> "Some signature blocks are in unloaded chunks."
            DungeonBoulderRules.UnknownReason.CATALOG_UNAVAILABLE -> "The built-in Boulder signatures are unavailable."
            DungeonBoulderRules.UnknownReason.INVALID_OBSERVATION -> "The Boulder signature observations are ambiguous."
            DungeonBoulderRules.UnknownReason.NO_CATALOG_MATCH -> "The loaded block signature matches no catalog board."
            DungeonBoulderRules.UnknownReason.AMBIGUOUS_ORIENTATION -> "More than one room orientation matched the signature."
            null -> "The Boulder signature is unavailable."
        }
        return manual("Boulder", reason, "No target position is shown.")
    }
    boulderProgress.observe("$identity|${detection.signature()}|${detection.rotation()}", detection.targets())
    val progress = boulderProgress.snapshot()
    val lines = ArrayList<String>()
    lines.add("Catalog match · rotation ${detection.rotation()} · ${progress.total()} ordered target steps.")
    lines.add("Locally observed target interactions: ${progress.completed()}/${progress.total()}.")
    if (progress.complete()) {
        lines.add("All catalog targets were interacted with locally; verify the puzzle state in the room.")
    } else {
        val target = progress.current()
        if (target == null) {
            lines.add("The next catalog target has no resolved position.")
        } else {
            val stepNumber = progress.completed() + 1
            val render = target.renderPosition()
            val click = target.clickPosition()
            if (render == null || click == null) {
                lines.add("The next catalog target has no resolved position.")
            } else {
                lines.add("Next target $stepNumber/${progress.total()}: ${render.x()}, ${render.y()}, ${render.z()}.")
                lines.add("Catalog interaction block: ${click.x()}, ${click.y()}, ${click.z()}.")
            }
        }
    }
    lines.add("Progress records only consumed local interactions, not server-confirmed pushes. No inputs are automated.")
    return DungeonPuzzleObserver.Guidance.of("Boulder", lines)
}

internal fun DungeonPuzzleObserver.observeWaterBoard(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
    strategy: String?,
): DungeonPuzzleObserver.Guidance? = observeWaterBoard(client, clientTick, room, strategy, false)

internal fun DungeonPuzzleObserver.observeWaterBoard(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
    strategy: String?,
    signatureFallback: Boolean,
): DungeonPuzzleObserver.Guidance? {
    if (client == null || client.level == null || !client.isSameThread) {
        if (signatureFallback) return null
        return manual("Water Board", "The client world is unavailable on the client thread.", "No route was generated.")
    }
    if (signatureFallback && ((!room.roomName.isNullOrBlank()) || room.shape != "1x1")) {
        rejectWaterBoardFallback(if (!room.roomName.isNullOrBlank()) "room-name-present" else "footprint-not-1x1")
        return null
    }
    val currentRoomIdentity = "${room.floor}|${room.signature}|${room.cell.baseX}|${room.cell.baseZ}" +
        if (signatureFallback) "|signature-fallback" else "|room-catalog"
    val optimized = strategy.equals("OPTIMIZED", ignoreCase = true)
    if (currentRoomIdentity != waterBoardRoomIdentity || waterBoardLevelIdentity !== client.level) {
        waterBoardRoomIdentity = currentRoomIdentity
        waterBoardLevelIdentity = client.level
        lastWaterBoardScanTick = Long.MIN_VALUE
        cachedWaterBoardScan = null
        waterBoardProgress = null
    } else if (waterBoardProgress != null && waterBoardProgress!!.optimized() != optimized) {
        waterBoardProgress = null
        cachedWaterBoardScan = null
        lastWaterBoardScanTick = Long.MIN_VALUE
    }
    if (waterBoardProgress != null) return waterBoardProgress!!.guidance(clientTick)
    if (lastWaterBoardScanTick == Long.MIN_VALUE || clientTick - lastWaterBoardScanTick >= WATER_BOARD_SCAN_PERIOD_TICKS) {
        cachedWaterBoardScan = scanWaterBoard(client, room, signatureFallback)
        lastWaterBoardScanTick = clientTick
    }
    val scan = cachedWaterBoardScan
    if (scan == null || scan.detection?.known() != true) {
        if (scan != null && scan.detection?.unknownReason() != DungeonWaterBoardRules.UnknownReason.UNLOADED_PROBES)
            waterBoardProgress = null
        val reason = if (scan == null) "Waiting for a loaded board signature." else when (scan.detection?.unknownReason()) {
            DungeonWaterBoardRules.UnknownReason.INCOMPLETE_ROTATIONS,
            DungeonWaterBoardRules.UnknownReason.ACTIVE_ORIENTATION_UNAVAILABLE -> "The active room orientation is not resolved."
            DungeonWaterBoardRules.UnknownReason.UNLOADED_PROBES -> "Some active pattern or slot probes are not in loaded chunks."
            DungeonWaterBoardRules.UnknownReason.NO_CONFIRMED_SIGNATURE -> "Loaded blocks do not match a confirmed Water Board signature."
            DungeonWaterBoardRules.UnknownReason.AMBIGUOUS_ROTATION -> "More than one room orientation matched the board probes."
            null -> "The Water Board signature is unavailable."
        }
        return if (signatureFallback) null else manual("Water Board", reason, "The route stays unknown until one loaded signature is confirmed.")
    }
    if (!DungeonWaterBoardCatalog.bundled().available()) {
        cachedWaterBoardScan = WaterBoardScan(scan.detection, scan.leverPositions, scan.signatureFallback, "catalog-unavailable")
        if (signatureFallback) return null
        return manual("Water Board", "The bundled route catalog is unavailable.", "No route was generated.")
    }
    val detection = scan.detection!!
    val route = DungeonWaterBoardCatalog.route(optimized, detection.patternId(), detection.extendedSlots())
    if (route.isEmpty()) {
        cachedWaterBoardScan = WaterBoardScan(scan.detection, scan.leverPositions, scan.signatureFallback, "route-not-found")
        if (signatureFallback) return null
        return manual("Water Board", "No licensed route matches the observed pattern and slot signature.", "No route was generated.")
    }
    val identity = "${room.floor}|${room.signature}|${detection.rotation()}|${detection.patternId()}|${detection.extendedSlots()}" +
        if (signatureFallback) "|signature-fallback" else "|room-catalog"
    val activeLevers = waterBoardActiveLevers(client, room, detection)
    waterBoardProgress = WaterBoardProgress(
        identity, optimized, detection, route, scan.leverPositions, signatureFallback, activeLevers,
    )
    return waterBoardProgress!!.guidance(clientTick)
}

internal fun DungeonPuzzleObserver.scanWaterBoard(client: Minecraft, room: Room, signatureFallback: Boolean): WaterBoardScan {
    if (signatureFallback) {
        val candidates = ArrayList<DungeonWaterBoardRules.Candidate>(4)
        for (rotation in 0 until 4) {
            val patternIds = ArrayList<Int>(1)
            var loaded = true
            for (marker in WATER_BOARD_MARKERS) {
                val position = waterBoardPosition(room, rotation, marker.relativePosition)
                val state = loadedState(client, position)
                if (state == null) loaded = false else if (state.`is`(marker.block)) patternIds.add(marker.patternId)
            }
            val extendedSlots = StringBuilder(3)
            for (slot in 0 until 5) {
                val position = waterBoardPosition(room, rotation, BlockPos(15, 56, 19 - slot))
                val state = loadedState(client, position)
                if (state == null) loaded = false else if (!state.isAir) extendedSlots.append(slot)
            }
            candidates.add(DungeonWaterBoardRules.Candidate.of(rotation, patternIds, extendedSlots.toString(), loaded))
        }
        val detection = DungeonWaterBoardRules.detect(candidates)
        if (!detection.known()) return WaterBoardScan(detection, emptyMap(), true, null)
        val leverPositions = LinkedHashMap<String, BlockPos>()
        for (lever in WATER_BOARD_LEVERS) leverPositions[lever.id] = waterBoardPosition(room, detection.rotation(), lever.relativePosition)
        return WaterBoardScan(detection, java.util.Map.copyOf(leverPositions), true, null)
    }
    val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
    val transform = sourceRoomTransform(client, identity)
    val rotation = if (transform == null || !transform.resolved()) null else roomGridRotation(transform.rotation())
    if (rotation == null) {
        return WaterBoardScan(
            DungeonWaterBoardRules.Detection.of(-1, -1, "", DungeonWaterBoardRules.UnknownReason.ACTIVE_ORIENTATION_UNAVAILABLE),
            emptyMap(), false, null,
        )
    }
    val patternIds = ArrayList<Int>(1)
    var loaded = true
    for (marker in WATER_BOARD_MARKERS) {
        val position = waterBoardPosition(room, rotation, marker.relativePosition)
        val state = loadedState(client, position)
        if (state == null) loaded = false else if (state.`is`(marker.block)) patternIds.add(marker.patternId)
    }
    val extendedSlots = StringBuilder(3)
    for (slot in 0 until 5) {
        val position = waterBoardPosition(room, rotation, BlockPos(15, 56, 19 - slot))
        val state = loadedState(client, position)
        if (state == null) loaded = false else if (!state.isAir) extendedSlots.append(slot)
    }
    val detection = DungeonWaterBoardRules.detect(
        listOf(DungeonWaterBoardRules.Candidate.of(rotation, patternIds, extendedSlots.toString(), loaded)),
    )
    if (!detection.known()) return WaterBoardScan(detection, emptyMap(), false, null)
    val leverPositions = LinkedHashMap<String, BlockPos>()
    for (lever in WATER_BOARD_LEVERS) leverPositions[lever.id] = waterBoardPosition(room, rotation, lever.relativePosition)
    return WaterBoardScan(detection, java.util.Map.copyOf(leverPositions), false, null)
}

internal fun DungeonPuzzleObserver.loadedState(client: Minecraft?, position: BlockPos): net.minecraft.world.level.block.state.BlockState? {
    val level = client?.level ?: return null
    return if (ClientChunks.isLoaded(level, position)) level.getBlockState(position) else null
}

internal fun DungeonPuzzleObserver.waterBoardPosition(room: Room, rotation: Int, relative: BlockPos): BlockPos {
    val world = DungeonGridRules.toWorld(rotation, relative.x, relative.z)
    return BlockPos(room.cell.baseX + world.x, relative.y, room.cell.baseZ + world.z)
}

internal fun DungeonPuzzleObserver.observeCreeperBeams(
    client: Minecraft?,
    clientTick: Long,
    room: Room,
): DungeonPuzzleObserver.Guidance {
    if (client == null || client.level == null || !client.isSameThread)
        return manual("Creeper Beams", "The client world is unavailable on the client thread.", "No endpoint pairing was generated.")
    if (!DungeonCreeperBeamsRules.isCreeperBeamsRoom(room.roomName)) {
        clearCreeperBeamsObservation()
        return manual("Creeper Beams", "The exact current Puzzle room is not Creeper Beams.", "No endpoint pairing was scanned.")
    }
    val currentRoomIdentity = creeperBeamsRoomIdentity(room)
    if (currentRoomIdentity != creeperBeamsRoomIdentity || creeperBeamsLevelIdentity !== client.level) {
        creeperBeamsRoomIdentity = currentRoomIdentity
        creeperBeamsLevelIdentity = client.level
        creeperBeamsResolvedRotation = null
        creeperBeamsFrozenPairs = null
        lastCreeperBeamsScanTick = Long.MIN_VALUE
        cachedCreeperBeams = null
    }
    if (lastCreeperBeamsScanTick == Long.MIN_VALUE || cachedCreeperBeams == null ||
        (cachedCreeperBeams!!.detection.known().not() && clientTick - lastCreeperBeamsScanTick >= ROOM_SCAN_PERIOD_TICKS)) {
        cachedCreeperBeams = scanCreeperBeams(client, room)
        creeperBeamsResolvedRotation = if (cachedCreeperBeams!!.detection.known()) cachedCreeperBeams!!.detection.rotation() else null
        lastCreeperBeamsScanTick = clientTick
    }
    // Pairs freeze only from a scan that saw every endpoint, so a partly loaded first scan cannot hide pairs.
    val scanned = cachedCreeperBeams
    if (creeperBeamsFrozenPairs == null && scanned != null && scanned.detection.known() && scanned.complete)
        creeperBeamsFrozenPairs = scanned.detection.pairs()
    val detection = cachedCreeperBeams?.detection
    if (detection == null || !detection.known()) {
        val unknown = detection?.unknownReason()
        val reason = if (unknown == DungeonCreeperBeamsRules.UnknownReason.CATALOG_UNAVAILABLE)
            "The bundled endpoint catalog could not be loaded." else "The room orientation is not resolved yet."
        return manual("Creeper Beams", reason, "Endpoint pairs stay hidden until room orientation is known.")
    }
    val stable = DungeonCreeperBeamsRules.Detection.of(detection.rotation(), creeperBeamsFrozenPairs ?: detection.pairs(), null)
    return DungeonPuzzleObserver.Guidance.of(
        "Creeper Beams", DungeonCreeperBeamsRules.guidanceLines(stable, room.cell.baseX, room.cell.baseZ),
    )
}

internal fun DungeonPuzzleObserver.scanCreeperBeams(client: Minecraft, room: Room): CreeperBeamsSnapshot {
    val baseX = room.cell.baseX
    val baseZ = room.cell.baseZ
    val catalog = DungeonCreeperBeamsCatalog.bundled()
    val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
    val transform = if (identity == null) null else sourceRoomTransform(client, identity)
    val rotation = if (transform == null || !transform.resolved()) null else roomGridRotation(transform.rotation())
    if (catalog == null || !catalog.available() || rotation == null) {
        val unknown = DungeonCreeperBeamsRules.Detection.of(
            -1, emptyList(), if (catalog == null || !catalog.available()) DungeonCreeperBeamsRules.UnknownReason.CATALOG_UNAVAILABLE
            else DungeonCreeperBeamsRules.UnknownReason.AMBIGUOUS_ORIENTATION,
        )
        return CreeperBeamsSnapshot(unknown, unknown, catalog, emptyList(), null)
    }
    return scanCreeperBeamsAtRotation(client, room, catalog, rotation)
}

internal fun DungeonPuzzleObserver.scanCreeperBeamsAtRotation(
    client: Minecraft,
    room: Room,
    catalog: DungeonCreeperBeamsCatalog.CatalogResult?,
    rotation: Int,
): CreeperBeamsSnapshot {
    val baseX = room.cell.baseX
    val baseZ = room.cell.baseZ
    if (catalog == null || !catalog.available()) {
        val unknown = DungeonCreeperBeamsRules.Detection.of(-1, emptyList(), DungeonCreeperBeamsRules.UnknownReason.CATALOG_UNAVAILABLE)
        return CreeperBeamsSnapshot(unknown, unknown, catalog, emptyList(), null)
    }
    val catalogPairs = DungeonCreeperBeamsRules.catalogPairsForRotation(baseX, baseZ, catalog, rotation)
    val activePairs = ArrayList<DungeonCreeperBeamsRules.Pair>()
    val observations = LinkedHashMap<DungeonCreeperBeamsRules.WorldPosition, DungeonCreeperBeamsRules.BlockKind>()
    var complete = true
    for (pair in catalogPairs) {
        val pairKinds = arrayOf(DungeonCreeperBeamsRules.BlockKind.OTHER, DungeonCreeperBeamsRules.BlockKind.OTHER)
        var pairIndex = 0
        for (endpoint in listOf(pair.first, pair.second)) {
            val position = worldPosition(endpoint)!!
            val blockPos = BlockPos(position.x, position.y, position.z)
            val state = loadedState(client, blockPos)
            val kind = blockKind(state)
            pairKinds[pairIndex++] = kind
            if (state != null) observations[position] = kind else complete = false
        }
        if (pairKinds[0] == DungeonCreeperBeamsRules.BlockKind.SEA_LANTERN && pairKinds[1] == DungeonCreeperBeamsRules.BlockKind.SEA_LANTERN)
            activePairs.add(pair)
    }
    val detection = DungeonCreeperBeamsRules.Detection.of(rotation, activePairs, null)
    val observedBlocks = observations.map { DungeonCreeperBeamsRules.ObservedBlock(it.key, it.value) }
    return CreeperBeamsSnapshot(detection, detection, catalog, observedBlocks, rotation, complete)
}

internal fun DungeonPuzzleObserver.scanBlazes(client: Minecraft?, room: Room): List<AssistModuleObservation> {
    val level = client?.level ?: return emptyList()
    if (!client.isSameThread) return emptyList()
    val observations = ArrayList<AssistModuleObservation>()
    for (entity in level.entitiesForRendering()) {
        if (entity !is ArmorStand || entity.isRemoved || !entity.isAlive || entity.customName == null) continue
        val name = ChatText.plain(entity.customName!!.string)
        val health = DungeonPuzzleLogic.parseBlazeHealth(name) ?: continue
        observations.add(AssistModuleObservation(entity.uuid.toString().substring(0, 8), health))
    }
    return observations.distinct()
}

internal fun DungeonPuzzleObserver.confirmedNpc(client: Minecraft?, speaker: String): ArmorStand? {
    val wanted = normalizeName(speaker)
    val level = client?.level ?: return null
    if (wanted.isBlank()) return null
    for (entity in level.entitiesForRendering()) {
        if (entity is ArmorStand && !entity.isRemoved && entity.isAlive && normalizeName(entityName(entity)) == wanted) return entity
    }
    return null
}

internal fun DungeonPuzzleObserver.entityName(entity: Entity): String {
    val component = entity.customName ?: entity.name
    return ChatText.plain(component.string).trim()
}

internal fun DungeonPuzzleObserver.normalizeName(value: String?): String = ChatText.plain(value ?: "").trim().lowercase(Locale.ROOT)

internal fun DungeonPuzzleObserver.currentRoom(client: Minecraft?): Room? {
    if (client == null || !client.isSameThread) {
        tpMazeIdentityDiagnostic = "thread-unavailable"
        return null
    }
    if (client.player == null || client.level == null) {
        tpMazeIdentityDiagnostic = "world-unavailable"
        return null
    }
    if (!DungeonContextTracker.inDungeon()) {
        tpMazeIdentityDiagnostic = "dungeon-inactive"
        return null
    }
    val room = DungeonRoomIdentity.currentPuzzleRoom(client)
    if (room == null) {
        tpMazeIdentityDiagnostic = mapIdentityFailure(client)
        return null
    }
    tpMazeConfirmedRoom = room
    return Room(room.floor()?.name ?: "unknown", room.mapSignature(), room.cell(), room.roomName(), room.geometry()?.shape() ?: "unknown")
}

internal fun DungeonPuzzleObserver.mapIdentityFailure(client: Minecraft): String {
    val reading = DungeonMapRoomDetector.current() ?: return "map-reading-unavailable"
    if (!reading.hasCurrentCell()) return "map=${reading.status}:" + boundedDiagnostic(reading.fallbackReason, 64)
    val geometry = reading.geometry
    if (geometry == null) return "map-geometry-missing"
    val roomType = geometry.roomType() ?: return "map-room-type-missing"
    if (roomType != geiler.addons.client.dungeon.DungeonMapGeometry.RoomType.PUZZLE)
        return "map-room=${roomType.label()}"
    val mapCell = reading.currentCell
    val playerCell = DungeonGridRules.cellAt(client.player!!.blockPosition().x, client.player!!.blockPosition().z)
    if (mapCell == null || playerCell == null || mapCell.componentX != playerCell.componentX ||
        mapCell.componentZ != playerCell.componentZ) return "map=puzzle;player-cell-mismatch"
    return "map=puzzle;identity-unavailable"
}

internal fun DungeonPuzzleObserver.rejectWaterBoardFallback(reason: String?) {
    clearWaterBoardFallbackState()
    waterBoardFallbackDiagnostic = "source=signature-fallback;state=rejected;reason=" + boundedDiagnostic(reason, 64)
}

internal fun DungeonPuzzleObserver.clearWaterBoardFallbackState() {
    val fallbackScan = cachedWaterBoardScan?.signatureFallback == true
    val fallbackProgress = waterBoardProgress?.signatureFallback() == true
    if (!fallbackScan && !fallbackProgress) return
    lastWaterBoardScanTick = Long.MIN_VALUE
    waterBoardRoomIdentity = null
    waterBoardLevelIdentity = null
    cachedWaterBoardScan = null
    waterBoardProgress = null
}

internal fun DungeonPuzzleObserver.ensureRoom(room: Room) {
    val signature = roomIdentity(room)
    if (signature != roomSignature) resetRoom(signature)
}

internal fun DungeonPuzzleObserver.ensureWeirdosLevel(level: Any?) {
    if (level == null || level === weirdosLevelIdentity) return
    weirdosLevelIdentity = level
    weirdosStatements.clear()
    weirdosMarkers.clear()
}

internal fun DungeonPuzzleObserver.ensurePortalLevel(level: Any?) {
    if (portalLevelIdentity === level) return
    portalLevelIdentity = level
    portalScanComplete = false
    tpMazeCatalogDetection = null
    tpMazeTransformDiagnostic = "not-attempted"
    tpMazeCatalogDiagnostic = "not-attempted"
    tpMazeCorrectionDiagnostic = "none"
    tpMazeVisitedPadIds.clear()
    tpMazeViewCandidateIds.clear()
    tpMazeCurrentPadId = null
    tpMazeSuggestedPadId = null
}

internal fun DungeonPuzzleObserver.tpMazePadAt(positionBounds: AABB?, pads: List<DungeonTpMazeRules.Pad>?): Int? {
    if (positionBounds == null || pads == null) return null
    for (pad in pads) {
        val position = pad?.position ?: continue
        if (positionBounds.intersects(AABB(position.x.toDouble(), position.y.toDouble(), position.z.toDouble(),
                position.x + 1.0, position.y + 1.0, position.z + 1.0))) return pad.id
    }
    return null
}

internal fun DungeonPuzzleObserver.roomIdentity(room: Room): String = DungeonRoomIdentity.mapIdentity(DungeonFloor.parse(room.floor), room.signature, room.cell)

internal fun DungeonPuzzleObserver.creeperBeamsRoomIdentity(room: Room): String = roomIdentity(room)

internal fun DungeonPuzzleObserver.clearCreeperBeamsObservation() {
    lastCreeperBeamsScanTick = Long.MIN_VALUE
    creeperBeamsRoomIdentity = null
    creeperBeamsLevelIdentity = null
    creeperBeamsResolvedRotation = null
    creeperBeamsFrozenPairs = null
    cachedCreeperBeams = null
}

internal fun DungeonPuzzleObserver.clearTicTacToe(reason: String?) {
    ticTacToeRoomIdentity = null
    ticTacToeLevelIdentity = null
    ticTacToeSuggestion.clear()
    ticTacToeDiagnostic = boundedDiagnostic(
        "board=inactive;reason=${reason ?: "unknown"};pieces=0;X=0;O=0;turn=unknown;suggested=-", 240,
    )
}

internal fun DungeonPuzzleObserver.clearIceRoute() {
    iceWorldRoute = emptyList()
    iceRouteStrategy = null
    iceScanComplete = false
    iceLevelIdentity = null
    iceRoomIdentity = null
}

internal fun DungeonPuzzleObserver.clearIcePathRoute(diagnostic: String?) {
    icePathBoard = null
    icePathSilverfish = null
    icePathRoute = emptyList()
    icePathWorldRoute = emptyList()
    icePathLevelIdentity = null
    icePathRoomIdentity = null
    icePathScanDiagnostic = diagnostic ?: "unknown"
}

internal fun DungeonPuzzleObserver.resetRoom(signature: String?) {
    roomSignature = signature
    clearTicTacToe(if (signature == null) "dungeon-reset" else "room-transition")
    if (signature == null) {
        quizTracker.reset()
        quizVisualDiagnostic = "dungeon-reset"
    } else {
        quizVisualDiagnostic = "room-transition;retained"
    }
    lastIceScanTick = Long.MIN_VALUE
    lastBlazeScanTick = Long.MIN_VALUE
    lastBoulderScanTick = Long.MIN_VALUE
    lastWaterBoardScanTick = Long.MIN_VALUE
    lastCreeperBeamsScanTick = Long.MIN_VALUE
    waterBoardFallbackDiagnostic = "not-active"
    waterBoardRoomIdentity = null
    waterBoardLevelIdentity = null
    creeperBeamsRoomIdentity = null
    creeperBeamsLevelIdentity = null
    creeperBeamsResolvedRotation = null
    creeperBeamsFrozenPairs = null
    boulderRoomIdentity = null
    boulderLevelIdentity = null
    boulderDetection = null
    boulderScanDiagnostic = "not-scanned"
    boulderProgress.clear()
    clearIceRoute()
    clearIcePathRoute(if (signature == null) "dungeon-reset" else "room-transition")
    portalScanComplete = false
    portalLevelIdentity = null
    tpMazeCatalogDetection = null
    tpMazeTransformDiagnostic = "not-attempted"
    tpMazeCatalogDiagnostic = "not-attempted"
    tpMazeCorrectionDiagnostic = "none"
    tpMazeVisitedPadIds.clear()
    tpMazeViewCandidateIds.clear()
    tpMazeCurrentPadId = null
    tpMazeSuggestedPadId = null
    cachedBlazes = emptyList()
    cachedWaterBoardScan = null
    waterBoardProgress = null
    cachedCreeperBeams = null
    weirdosStatements.clear()
    weirdosMarkers.clear()
    weirdosLevelIdentity = null
}

internal fun DungeonPuzzleObserver.manual(name: String, reason: String, action: String): DungeonPuzzleObserver.Guidance =
    DungeonPuzzleObserver.Guidance.of(name, listOf(reason, action), DungeonPuzzleObserver.ScanStatus.INCOMPLETE, reason)

internal fun DungeonPuzzleObserver.valueOrDash(value: Int?): String = value?.toString() ?: "-"

internal fun DungeonPuzzleObserver.boundedDiagnostic(value: String?, limit: Int): String {
    if (value.isNullOrBlank()) return "none"
    val clean = StringBuilder(minOf(value.length, limit))
    var index = 0
    while (index < value.length && clean.length < limit) {
        val character = value[index]
        val allowed = character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' ||
            " _.,:;=/-+".contains(character)
        clean.append(if (allowed) character else '?')
        index++
    }
    return clean.toString()
}

internal fun DungeonPuzzleObserver.orFallback(
    guidance: DungeonPuzzleObserver.Guidance?,
    name: String,
    reason: String,
): DungeonPuzzleObserver.Guidance = guidance ?: manual(name, reason, "No click or movement automation is used.")
