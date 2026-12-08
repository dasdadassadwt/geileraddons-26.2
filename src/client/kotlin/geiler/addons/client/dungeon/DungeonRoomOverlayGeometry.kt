package geiler.addons.client.dungeon

import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import kotlin.jvm.JvmRecord

/** Java-callable map geometry and draw-plan API, implemented in Kotlin. */
class DungeonRoomOverlayGeometry private constructor() {
    companion object {
        @JvmStatic
        fun scan(
            colors: ByteArray?,
            calibration: DungeonMapGeometry.Calibration?,
            anchorRoom: DungeonMapGeometry.RoomGeometry?,
            anchorCell: DungeonGridRules.Cell?,
        ): Snapshot = GeometryCore.scan(colors, calibration, anchorRoom, anchorCell)

        @JvmStatic
        fun scan(
            colors: ByteArray?,
            calibration: DungeonMapGeometry.Calibration?,
            anchorRoom: DungeonMapGeometry.RoomGeometry?,
            anchorCell: DungeonGridRules.Cell?,
            observedDoors: List<ObservedDoor?>?,
        ): Snapshot = GeometryCore.scan(colors, calibration, anchorRoom, anchorCell, observedDoors)

        @JvmStatic
        fun scan(
            colors: ByteArray?,
            calibration: DungeonMapGeometry.Calibration?,
            anchorRoom: DungeonMapGeometry.RoomGeometry?,
            anchorCell: DungeonGridRules.Cell?,
            observedDoors: List<ObservedDoor?>?,
            playerMarkers: List<PlayerMarker?>?,
        ): Snapshot = GeometryCore.scan(colors, calibration, anchorRoom, anchorCell, observedDoors, playerMarkers)

        @JvmStatic
        fun renderPlan(snapshot: Snapshot?): RenderPlan = GeometryCore.renderPlan(snapshot)

        @JvmStatic
        fun renderPlan(snapshot: Snapshot?, revealUnopenedRooms: Boolean): RenderPlan =
            GeometryCore.renderPlan(snapshot, revealUnopenedRooms)

        @JvmStatic
        fun hasVerifiedUnopenedMetadata(snapshot: Snapshot?): Boolean =
            GeometryCore.hasVerifiedUnopenedMetadata(snapshot)

        @JvmStatic
        fun visible(visibility: RoomVisibility?, revealUnopenedRooms: Boolean): Boolean =
            GeometryCore.visible(visibility, revealUnopenedRooms)
    }

    /** Map cell; [of] treats a null visibility as unknown, and the four-argument form as observed. */
    @ConsistentCopyVisibility
    data class Cell private constructor(
        private val xValue: Int,
        private val zValue: Int,
        private val typeValue: DungeonMapGeometry.RoomType?,
        private val roomIdValue: String?,
        private val visibilityValue: RoomVisibility,
    ) {
        fun x(): Int = xValue
        fun z(): Int = zValue
        fun type(): DungeonMapGeometry.RoomType? = typeValue
        fun roomId(): String? = roomIdValue
        fun visibility(): RoomVisibility = visibilityValue

        companion object {
            @JvmStatic
            fun of(
                x: Int, z: Int, type: DungeonMapGeometry.RoomType?, roomId: String?, visibility: RoomVisibility?,
            ): Cell = Cell(x, z, type, roomId, visibility ?: RoomVisibility.UNKNOWN)

            @JvmStatic
            fun of(x: Int, z: Int, type: DungeonMapGeometry.RoomType?, roomId: String?): Cell =
                Cell(x, z, type, roomId, RoomVisibility.OBSERVED)
        }
    }

    /** Detected room; [of] fills defaults and snapshots the lists. */
    @ConsistentCopyVisibility
    data class Room private constructor(
        private val idValue: String?,
        private val nameValue: String,
        private val typeValue: DungeonMapGeometry.RoomType,
        private val footprintValue: List<Cell>,
        private val exitsValue: List<ObservedExit>,
        private val exitsKnownValue: Boolean,
        private val footprintKnownValue: Boolean,
        private val visibilityValue: RoomVisibility,
        private val maxSecretsValue: Int,
        private val foundSecretsValue: Int,
        private val checkmarkValue: String,
    ) {
        fun id(): String? = idValue
        fun name(): String = nameValue
        fun type(): DungeonMapGeometry.RoomType = typeValue
        fun footprint(): List<Cell> = footprintValue
        fun exits(): List<ObservedExit> = exitsValue
        fun exitsKnown(): Boolean = exitsKnownValue
        fun footprintKnown(): Boolean = footprintKnownValue
        fun visibility(): RoomVisibility = visibilityValue
        fun maxSecrets(): Int = maxSecretsValue
        fun foundSecrets(): Int = foundSecretsValue
        fun checkmark(): String = checkmarkValue

        fun withFoundSecrets(found: Int): Room = of(
            idValue, nameValue, typeValue, footprintValue, exitsValue, exitsKnownValue, footprintKnownValue,
            visibilityValue, maxSecretsValue, found, checkmarkValue,
        )

        companion object {
            @JvmStatic
            fun of(
                id: String?,
                name: String?,
                type: DungeonMapGeometry.RoomType?,
                footprint: List<Cell>?,
                exits: List<ObservedExit>?,
                exitsKnown: Boolean,
                footprintKnown: Boolean,
                visibility: RoomVisibility?,
                maxSecrets: Int,
                foundSecrets: Int,
                checkmark: String?,
            ): Room {
                val maxValue = maxSecrets.coerceAtLeast(0)
                return Room(
                    id,
                    if (name == null || JavaStringSemantics.isBlank(name)) "Unknown" else name,
                    type ?: DungeonMapGeometry.RoomType.UNKNOWN,
                    immutableCopy(footprint),
                    immutableCopy(exits),
                    exitsKnown,
                    footprintKnown,
                    visibility ?: RoomVisibility.UNKNOWN,
                    maxValue,
                    if (maxValue <= 0 || foundSecrets < 0) -1 else minOf(maxValue, foundSecrets),
                    checkmark ?: "",
                )
            }

            @JvmStatic
            fun of(
                id: String?, name: String?, type: DungeonMapGeometry.RoomType?, footprint: List<Cell>?,
                exits: List<ObservedExit>?, exitsKnown: Boolean, footprintKnown: Boolean,
                visibility: RoomVisibility?, maxSecrets: Int, checkmark: String?,
            ): Room = of(id, name, type, footprint, exits, exitsKnown, footprintKnown, visibility, maxSecrets, -1, checkmark)

            @JvmStatic
            fun of(
                id: String?, name: String?, type: DungeonMapGeometry.RoomType?, footprint: List<Cell>?,
                exits: List<ObservedExit>?, exitsKnown: Boolean, footprintKnown: Boolean,
            ): Room = of(id, name, type, footprint, exits, exitsKnown, footprintKnown, RoomVisibility.OBSERVED, 0, -1, "")

            @JvmStatic
            fun of(
                id: String?, name: String?, type: DungeonMapGeometry.RoomType?, footprint: List<Cell>?,
                exits: List<ObservedExit>?, exitsKnown: Boolean, footprintKnown: Boolean, visibility: RoomVisibility?,
            ): Room = of(id, name, type, footprint, exits, exitsKnown, footprintKnown, visibility, 0, -1, "")
        }
    }

    @ConsistentCopyVisibility
    data class ObservedDoor private constructor(
        private val firstCellValue: Int,
        private val secondCellValue: Int,
        private val kindValue: DoorKind,
    ) {
        fun firstCell(): Int = firstCellValue
        fun secondCell(): Int = secondCellValue
        fun kind(): DoorKind = kindValue

        companion object {
            @JvmStatic
            fun of(firstCell: Int, secondCell: Int, kind: DoorKind?): ObservedDoor =
                ObservedDoor(firstCell, secondCell, kind ?: DoorKind.NORMAL)

            @JvmStatic
            fun of(firstCell: Int, secondCell: Int): ObservedDoor = ObservedDoor(firstCell, secondCell, DoorKind.NORMAL)
        }
    }

    @ConsistentCopyVisibility
    data class ObservedExit private constructor(
        private val cellValue: Cell?,
        private val directionValue: Direction?,
        private val kindValue: DoorKind,
    ) {
        fun cell(): Cell? = cellValue
        fun direction(): Direction? = directionValue
        fun kind(): DoorKind = kindValue

        companion object {
            @JvmStatic
            fun of(cell: Cell?, direction: Direction?, kind: DoorKind?): ObservedExit =
                ObservedExit(cell, direction, kind ?: DoorKind.NORMAL)

            @JvmStatic
            fun of(cell: Cell?, direction: Direction?): ObservedExit = ObservedExit(cell, direction, DoorKind.NORMAL)
        }
    }

    /** Player marker on the map; [of] strips names, bounds the offsets to the cell and drops non-finite values. */
    @ConsistentCopyVisibility
    data class PlayerMarker private constructor(
        private val xValue: Int,
        private val zValue: Int,
        private val nameValue: String,
        private val localPlayerValue: Boolean,
        private val offsetXValue: Double,
        private val offsetZValue: Double,
        private val dungeonClassValue: String,
        private val yawDegreesValue: Float,
    ) {
        fun x(): Int = xValue
        fun z(): Int = zValue
        fun name(): String = nameValue
        fun localPlayer(): Boolean = localPlayerValue
        fun offsetX(): Double = offsetXValue
        fun offsetZ(): Double = offsetZValue
        fun dungeonClass(): String = dungeonClassValue
        fun yawDegrees(): Float = yawDegreesValue

        companion object {
            @JvmStatic
            fun of(
                x: Int, z: Int, name: String?, localPlayer: Boolean,
                offsetX: Double, offsetZ: Double, dungeonClass: String?, yawDegrees: Float,
            ): PlayerMarker = PlayerMarker(
                x,
                z,
                if (name == null || JavaStringSemantics.isBlank(name)) "Player" else JavaStringSemantics.strip(name),
                localPlayer,
                if (offsetX.isFinite()) offsetX.coerceIn(0.0, 1.0) else 0.5,
                if (offsetZ.isFinite()) offsetZ.coerceIn(0.0, 1.0) else 0.5,
                if (dungeonClass == null) "" else JavaStringSemantics.strip(dungeonClass),
                if (yawDegrees.isFinite()) yawDegrees else 0.0f,
            )

            @JvmStatic
            fun of(x: Int, z: Int, name: String?, localPlayer: Boolean): PlayerMarker =
                of(x, z, name, localPlayer, 0.5, 0.5, "", 0.0f)

            @JvmStatic
            fun of(
                x: Int, z: Int, name: String?, localPlayer: Boolean, offsetX: Double, offsetZ: Double, dungeonClass: String?,
            ): PlayerMarker = of(x, z, name, localPlayer, offsetX, offsetZ, dungeonClass, 0.0f)
        }
    }

    /** Scanned map; [of] snapshots every list. */
    @ConsistentCopyVisibility
    data class Snapshot private constructor(
        private val availableValue: Boolean,
        private val cellsValue: List<Cell>,
        private val roomsValue: List<Room>,
        private val playerCellValue: DungeonGridRules.Cell?,
        private val playersValue: List<PlayerMarker>,
        private val reasonValue: String?,
        private val predictionsValue: List<geiler.addons.client.dungeon.helpers.SpecialColumnPredictor.Prediction>,
    ) {
        fun available(): Boolean = availableValue
        fun cells(): List<Cell> = cellsValue
        fun rooms(): List<Room> = roomsValue
        fun playerCell(): DungeonGridRules.Cell? = playerCellValue
        fun players(): List<PlayerMarker> = playersValue
        fun reason(): String? = reasonValue
        fun predictions(): List<geiler.addons.client.dungeon.helpers.SpecialColumnPredictor.Prediction> = predictionsValue

        companion object {
            @JvmStatic
            fun of(
                available: Boolean, cells: List<Cell>?, rooms: List<Room>?, playerCell: DungeonGridRules.Cell?,
                players: List<PlayerMarker?>?, reason: String?,
                predictions: List<geiler.addons.client.dungeon.helpers.SpecialColumnPredictor.Prediction>?,
            ): Snapshot = Snapshot(
                available, immutableCopy(cells), immutableCopy(rooms), playerCell, immutableCopy(players), reason,
                immutableCopy(predictions),
            )

            @JvmStatic
            fun of(
                available: Boolean, cells: List<Cell>?, rooms: List<Room>?,
                playerCell: DungeonGridRules.Cell?, reason: String?,
            ): Snapshot = of(available, cells, rooms, playerCell, emptyList(), reason, emptyList())

            @JvmStatic
            fun of(
                available: Boolean, cells: List<Cell>?, rooms: List<Room>?,
                playerCell: DungeonGridRules.Cell?, players: List<PlayerMarker?>?, reason: String?,
            ): Snapshot = of(available, cells, rooms, playerCell, players, reason, emptyList())

            @JvmStatic
            fun unavailable(reason: String?): Snapshot =
                of(false, emptyList(), emptyList(), null, emptyList(), reason, emptyList())
        }
    }

    @JvmRecord
    data class CellEdge(val x: Int, val z: Int, val edge: Edge)

    @ConsistentCopyVisibility
    data class ExitMarker private constructor(
        private val cellValue: Cell?,
        private val directionValue: Direction?,
        private val kindValue: DoorKind,
    ) {
        fun cell(): Cell? = cellValue
        fun direction(): Direction? = directionValue
        fun kind(): DoorKind = kindValue

        companion object {
            @JvmStatic
            fun of(cell: Cell?, direction: Direction?, kind: DoorKind?): ExitMarker =
                ExitMarker(cell, direction, kind ?: DoorKind.NORMAL)

            @JvmStatic
            fun of(cell: Cell?, direction: Direction?): ExitMarker = ExitMarker(cell, direction, DoorKind.NORMAL)
        }
    }

    @JvmRecord
    data class DoorHint(val x: Int, val z: Int)

    /** Draw plan; [of] snapshots the lists and bounds the door-hint counters. */
    @ConsistentCopyVisibility
    data class RenderPlan private constructor(
        private val visibleCellsValue: List<Cell>,
        private val footprintEdgesValue: List<CellEdge>,
        private val exitsValue: List<ExitMarker>,
        private val unopenedDoorHintsValue: List<DoorHint>,
        private val doorHintCandidatesValue: Int,
        private val doorHintsAlreadyVisibleValue: Int,
        private val doorHintsOutsideGridValue: Int,
        private val doorHintsSuppressedByRevealValue: Int,
    ) {
        fun visibleCells(): List<Cell> = visibleCellsValue
        fun footprintEdges(): List<CellEdge> = footprintEdgesValue
        fun exits(): List<ExitMarker> = exitsValue
        fun unopenedDoorHints(): List<DoorHint> = unopenedDoorHintsValue
        fun doorHintCandidates(): Int = doorHintCandidatesValue
        fun doorHintsAlreadyVisible(): Int = doorHintsAlreadyVisibleValue
        fun doorHintsOutsideGrid(): Int = doorHintsOutsideGridValue
        fun doorHintsSuppressedByReveal(): Int = doorHintsSuppressedByRevealValue

        companion object {
            @JvmStatic
            fun of(
                visibleCells: List<Cell>?, footprintEdges: List<CellEdge>?, exits: List<ExitMarker>?,
                unopenedDoorHints: List<DoorHint>?, doorHintCandidates: Int, doorHintsAlreadyVisible: Int,
                doorHintsOutsideGrid: Int, doorHintsSuppressedByReveal: Int,
            ): RenderPlan {
                val candidates = doorHintCandidates.coerceIn(0, 144)
                return RenderPlan(
                    immutableCopy(visibleCells),
                    immutableCopy(footprintEdges),
                    immutableCopy(exits),
                    immutableCopy(unopenedDoorHints),
                    candidates,
                    doorHintsAlreadyVisible.coerceIn(0, candidates),
                    doorHintsOutsideGrid.coerceIn(0, candidates),
                    doorHintsSuppressedByReveal.coerceIn(0, candidates),
                )
            }

            @JvmStatic
            fun of(visibleCells: List<Cell>?, footprintEdges: List<CellEdge>?, exits: List<ExitMarker>?): RenderPlan =
                of(visibleCells, footprintEdges, exits, emptyList(), 0, 0, 0, 0)
        }
    }

    enum class Direction(private val dxValue: Int, private val dzValue: Int) {
        NORTH(0, -1), EAST(1, 0), SOUTH(0, 1), WEST(-1, 0);
        fun dx(): Int = dxValue
        fun dz(): Int = dzValue
    }
    enum class Edge { NORTH, EAST, SOUTH, WEST }
    enum class DoorKind { NORMAL, GLASS, START, WITHER, BLOOD, FAIRY, UNKNOWN }
    enum class RoomVisibility { OBSERVED, VERIFIED_UNOPENED, UNKNOWN }
}

private fun <T : Any> immutableCopy(values: List<T?>?): List<T> {
    @Suppress("UNCHECKED_CAST")
    return java.util.List.copyOf(values ?: emptyList<T?>()) as List<T>
}
private object GeometryCore {
    private const val GRID_SIZE = 6

    fun scan(
        colors: ByteArray?,
        calibration: DungeonMapGeometry.Calibration?,
        anchorRoom: DungeonMapGeometry.RoomGeometry?,
        anchorCell: DungeonGridRules.Cell?,
    ): DungeonRoomOverlayGeometry.Snapshot = scan(colors, calibration, anchorRoom, anchorCell, emptyList(), emptyList())

    fun scan(
        colors: ByteArray?,
        calibration: DungeonMapGeometry.Calibration?,
        anchorRoom: DungeonMapGeometry.RoomGeometry?,
        anchorCell: DungeonGridRules.Cell?,
        observedDoors: List<DungeonRoomOverlayGeometry.ObservedDoor?>?,
    ): DungeonRoomOverlayGeometry.Snapshot =
        scan(colors, calibration, anchorRoom, anchorCell, observedDoors, emptyList())

    /** Includes named player markers that were already present in the loaded client level. */
    fun scan(
        colors: ByteArray?,
        calibration: DungeonMapGeometry.Calibration?,
        anchorRoom: DungeonMapGeometry.RoomGeometry?,
        anchorCell: DungeonGridRules.Cell?,
        observedDoors: List<DungeonRoomOverlayGeometry.ObservedDoor?>?,
        playerMarkers: List<DungeonRoomOverlayGeometry.PlayerMarker?>?,
    ): DungeonRoomOverlayGeometry.Snapshot {
        if (!valid(colors) || calibration == null || !calibration.calibrated || anchorRoom == null ||
            !anchorRoom.calibrated() || anchorRoom.currentMapCell() == null || anchorCell == null
        ) return DungeonRoomOverlayGeometry.Snapshot.unavailable("map geometry is not calibrated")

        val mapColors = colors!!
        val stride = calibration.roomPixelSize + 4
        val anchorMapCell = anchorRoom.currentMapCell()
            ?: return DungeonRoomOverlayGeometry.Snapshot.unavailable("anchor map cell is not resolved")
        val rooms = LinkedHashMap<String, DungeonRoomOverlayGeometry.Room>()
        val cells = ArrayList<DungeonRoomOverlayGeometry.Cell>(GRID_SIZE * GRID_SIZE)
        for (z in 0 until GRID_SIZE) {
            for (x in 0 until GRID_SIZE) {
                val dx = x - anchorCell.componentX
                val dz = z - anchorCell.componentZ
                val mapCell = DungeonMapGeometry.MapPoint(anchorMapCell.x + dx * stride, anchorMapCell.z + dz * stride)
                val type = DungeonMapGeometry.RoomType.fromColor(colorAt(mapColors, mapCell.x, mapCell.z))
                if (type == DungeonMapGeometry.RoomType.UNKNOWN) continue

                val footprint = if (type == DungeonMapGeometry.RoomType.ROOM) {
                    footprint(mapColors, mapCell, stride, calibration.roomPixelSize, x, z)
                } else {
                    Footprint(listOf(DungeonRoomOverlayGeometry.Cell.of(x, z, type, null)), true)
                }
                val roomCells = footprint.cells.map { cell ->
                    DungeonRoomOverlayGeometry.Cell.of(cell.x(), cell.z(), type, null, DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED)
                }
                val id = if (footprint.known) key(roomCells) else "ambiguous:$x,$z"
                if (!rooms.containsKey(id)) {
                    rooms[id] = DungeonRoomOverlayGeometry.Room.of(
                        id, "Unknown", type, roomCells, emptyList(), false, footprint.known,
                        DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED,
                    )
                }
                cells.add(DungeonRoomOverlayGeometry.Cell.of(x, z, type, id, DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED))
            }
        }

        val doors = observedDoors ?: emptyList()
        val roomsWithExits = rooms.values.map { room -> withObservedExits(room, doors) }
        return DungeonRoomOverlayGeometry.Snapshot.of(
            true,
            cells,
            roomsWithExits,
            anchorCell,
            playerMarkers ?: emptyList(),
            "Room names and complete exits are not resolved by this overlay",
        )
    }

    fun renderPlan(snapshot: DungeonRoomOverlayGeometry.Snapshot?): DungeonRoomOverlayGeometry.RenderPlan =
        renderPlan(snapshot, false)

    /** Reveal-off follows opened-room visibility; reveal-on adds verified unopened cells. */
    fun renderPlan(
        snapshot: DungeonRoomOverlayGeometry.Snapshot?,
        revealUnopenedRooms: Boolean,
    ): DungeonRoomOverlayGeometry.RenderPlan {
        if (snapshot == null || !snapshot.available()) {
            return DungeonRoomOverlayGeometry.RenderPlan.of(emptyList(), emptyList(), emptyList())
        }
        val currentId = currentRoomId(snapshot)
        val visibleCells = snapshot.cells().filter { cell ->
            currentId != null && currentId == cell.roomId() || visible(cell.visibility(), revealUnopenedRooms) ||
                // Floor-footprint placeholders carry no room data, so they show with Reveal off too.
                geiler.addons.client.dungeon.helpers.DungeonFloorGrid.isPlaceholderId(cell.roomId())
        }
        val visiblePositions = LinkedHashSet<GridPosition>()
        for (cell in visibleCells) visiblePositions.add(position(cell))
        val edges = LinkedHashSet<DungeonRoomOverlayGeometry.CellEdge>()
        val exits = LinkedHashSet<DungeonRoomOverlayGeometry.ExitMarker>()
        for (room in snapshot.rooms()) {
            if (room.footprint().none { visiblePositions.contains(position(it)) }) continue
            if (room.footprint().isEmpty()) continue
            val footprint = LinkedHashSet<GridPosition>()
            for (cell in room.footprint()) footprint.add(GridPosition(cell.x(), cell.z()))
            // Door evidence is rendered from a visible occupied endpoint only.
            for (exit in room.exits()) {
                val exitCell = exit.cell()
                if (exitCell != null && footprint.contains(position(exitCell)) &&
                    visiblePositions.contains(position(exitCell))
                ) exits.add(DungeonRoomOverlayGeometry.ExitMarker.of(exitCell, exit.direction(), exit.kind()))
            }
            // Exact partial-core cells may keep attached doors, but do not imply a full footprint.
            if (!room.footprintKnown() || isPartialCoreRoom(room)) continue
            for (cell in room.footprint()) {
                if (!visiblePositions.contains(position(cell))) continue
                for (direction in DungeonRoomOverlayGeometry.Direction.values()) {
                    val dx = deltaX(direction)
                    val dz = deltaZ(direction)
                    if (!footprint.contains(GridPosition(cell.x() + dx, cell.z() + dz))) {
                        edges.add(DungeonRoomOverlayGeometry.CellEdge(cell.x(), cell.z(), edgeFor(direction)))
                    }
                }
            }
        }
        val hints = projectUnopenedDoorHints(exits.toList(), visiblePositions, revealUnopenedRooms)
        return DungeonRoomOverlayGeometry.RenderPlan.of(
            visibleCells, edges.toList(), exits.toList(), hints.hints, hints.candidates,
            hints.alreadyVisible, hints.outsideGrid, hints.suppressedByReveal,
        )
    }

    fun hasVerifiedUnopenedMetadata(snapshot: DungeonRoomOverlayGeometry.Snapshot?): Boolean =
        snapshot != null && snapshot.available() &&
            (snapshot.cells().any { it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED } ||
                snapshot.rooms().any { it.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED })

    /** Classifies observed cells and optionally verified unopened cells. */
    fun visible(
        visibility: DungeonRoomOverlayGeometry.RoomVisibility?,
        revealUnopenedRooms: Boolean,
    ): Boolean = visibility == DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED ||
        (revealUnopenedRooms && visibility == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED)

    private fun projectUnopenedDoorHints(
        exits: List<DungeonRoomOverlayGeometry.ExitMarker?>,
        visiblePositions: Set<GridPosition>,
        revealUnopenedRooms: Boolean,
    ): DoorHintProjection {
        val hints = LinkedHashSet<DungeonRoomOverlayGeometry.DoorHint>()
        var candidates = 0
        var alreadyVisible = 0
        var outsideGrid = 0
        var suppressedByReveal = 0
        for (exit in exits) {
            if (exit == null) continue
            val cell = exit.cell() ?: continue
            val direction = exit.direction() ?: continue
            candidates++
            if (revealUnopenedRooms) {
                suppressedByReveal++
                continue
            }
            val targetX = cell.x() + deltaX(direction)
            val targetZ = cell.z() + deltaZ(direction)
            if (!insideGrid(targetX, targetZ)) {
                outsideGrid++
                continue
            }
            if (visiblePositions.contains(GridPosition(targetX, targetZ))) {
                alreadyVisible++
                continue
            }
            hints.add(DungeonRoomOverlayGeometry.DoorHint(targetX, targetZ))
        }
        return DoorHintProjection(hints.toList(), candidates, alreadyVisible, outsideGrid, suppressedByReveal)
    }

    private fun isPartialCoreRoom(room: DungeonRoomOverlayGeometry.Room?): Boolean {
        val id = room?.id()
        return id != null && id.startsWith("partial-core:")
    }

    private fun currentRoomId(snapshot: DungeonRoomOverlayGeometry.Snapshot): String? {
        val playerCell = snapshot.playerCell() ?: return null
        return snapshot.cells().firstOrNull { cell ->
            cell.x() == playerCell.componentX && cell.z() == playerCell.componentZ &&
                cell.visibility() != DungeonRoomOverlayGeometry.RoomVisibility.UNKNOWN &&
                !cell.roomId().isNullOrBlank()
        }?.roomId()
    }

    private fun withObservedExits(
        room: DungeonRoomOverlayGeometry.Room,
        doors: List<DungeonRoomOverlayGeometry.ObservedDoor?>,
    ): DungeonRoomOverlayGeometry.Room {
        if (!room.footprintKnown() || room.footprint().isEmpty()) return room
        val footprint = LinkedHashSet<GridPosition>()
        for (cell in room.footprint()) footprint.add(GridPosition(cell.x(), cell.z()))
        val exits = LinkedHashSet<DungeonRoomOverlayGeometry.ObservedExit>()
        for (door in doors) {
            if (door == null) continue
            val first = fromDoorIndex(door.firstCell()) ?: continue
            val second = fromDoorIndex(door.secondCell()) ?: continue
            if (footprint.contains(position(first)) && !footprint.contains(position(second))) {
                addDirection(exits, first, second, door.kind())
            }
            if (footprint.contains(position(second)) && !footprint.contains(position(first))) {
                addDirection(exits, second, first, door.kind())
            }
        }
        return DungeonRoomOverlayGeometry.Room.of(
            room.id(), room.name(), room.type(), room.footprint(), exits.toList(), false, true,
            room.visibility(), room.maxSecrets(), room.foundSecrets(), room.checkmark(),
        )
    }

    private fun fromDoorIndex(index: Int): DungeonRoomOverlayGeometry.Cell? =
        if (index < 0 || index >= GRID_SIZE * GRID_SIZE) null
        else DungeonRoomOverlayGeometry.Cell.of(index % GRID_SIZE, index / GRID_SIZE, null, null)

    private fun addDirection(
        exits: MutableSet<DungeonRoomOverlayGeometry.ObservedExit>,
        from: DungeonRoomOverlayGeometry.Cell,
        to: DungeonRoomOverlayGeometry.Cell,
        kind: DungeonRoomOverlayGeometry.DoorKind?,
    ) {
        val dx = to.x() - from.x()
        val dz = to.z() - from.z()
        if (kotlin.math.abs(dx) + kotlin.math.abs(dz) != 1) return
        val direction = when {
            dx > 0 -> DungeonRoomOverlayGeometry.Direction.EAST
            dx < 0 -> DungeonRoomOverlayGeometry.Direction.WEST
            dz > 0 -> DungeonRoomOverlayGeometry.Direction.SOUTH
            else -> DungeonRoomOverlayGeometry.Direction.NORTH
        }
        exits.add(DungeonRoomOverlayGeometry.ObservedExit.of(from, direction, kind))
    }

    private fun position(cell: DungeonRoomOverlayGeometry.Cell): GridPosition = GridPosition(cell.x(), cell.z())

    private fun footprint(
        colors: ByteArray,
        start: DungeonMapGeometry.MapPoint,
        stride: Int,
        roomPixelSize: Int,
        physicalX: Int,
        physicalZ: Int,
    ): Footprint {
        val offsets = DungeonMapGeometry.connectedRoomOffsets(
            colors, start, stride, roomPixelSize, DungeonMapGeometry.RoomType.ROOM.mapColor().toByte(),
        )
        if (offsets.isEmpty() || !supportedShape(offsets) || offsets.none { it.x == 0 && it.z == 0 }) {
            return Footprint(emptyList(), false)
        }
        val cells = ArrayList<DungeonRoomOverlayGeometry.Cell>(offsets.size)
        for (offset in offsets) {
            val x = physicalX + offset.x
            val z = physicalZ + offset.z
            if (!insideGrid(x, z)) return Footprint(emptyList(), false)
            cells.add(DungeonRoomOverlayGeometry.Cell.of(x, z, DungeonMapGeometry.RoomType.ROOM, null))
        }
        if (cells.map { "${it.x()},${it.z()}" }.toSet().size != cells.size) return Footprint(emptyList(), false)
        return Footprint(java.util.List.copyOf(cells), true)
    }

    private fun supportedShape(offsets: List<DungeonMapGeometry.CellOffset>): Boolean =
        DungeonMapGeometry.shape(offsets) in setOf("1x1", "1x2", "1x3", "1x4", "2x2", "L")

    private fun key(cells: List<DungeonRoomOverlayGeometry.Cell>): String = cells
        .sortedWith(compareBy<DungeonRoomOverlayGeometry.Cell> { it.x() }.thenBy { it.z() })
        .joinToString(";") { "${it.x()},${it.z()}" }
        .ifEmpty { "unknown" }

    private fun edgeFor(direction: DungeonRoomOverlayGeometry.Direction): DungeonRoomOverlayGeometry.Edge = when (direction) {
        DungeonRoomOverlayGeometry.Direction.NORTH -> DungeonRoomOverlayGeometry.Edge.NORTH
        DungeonRoomOverlayGeometry.Direction.EAST -> DungeonRoomOverlayGeometry.Edge.EAST
        DungeonRoomOverlayGeometry.Direction.SOUTH -> DungeonRoomOverlayGeometry.Edge.SOUTH
        DungeonRoomOverlayGeometry.Direction.WEST -> DungeonRoomOverlayGeometry.Edge.WEST
    }

    private fun deltaX(direction: DungeonRoomOverlayGeometry.Direction): Int = when (direction) {
        DungeonRoomOverlayGeometry.Direction.NORTH, DungeonRoomOverlayGeometry.Direction.SOUTH -> 0
        DungeonRoomOverlayGeometry.Direction.EAST -> 1
        DungeonRoomOverlayGeometry.Direction.WEST -> -1
    }

    private fun deltaZ(direction: DungeonRoomOverlayGeometry.Direction): Int = when (direction) {
        DungeonRoomOverlayGeometry.Direction.EAST, DungeonRoomOverlayGeometry.Direction.WEST -> 0
        DungeonRoomOverlayGeometry.Direction.NORTH -> -1
        DungeonRoomOverlayGeometry.Direction.SOUTH -> 1
    }

    private fun valid(colors: ByteArray?): Boolean =
        colors != null && colors.size >= DungeonMapGeometry.MAP_SIZE * DungeonMapGeometry.MAP_SIZE

    private fun colorAt(colors: ByteArray, x: Int, z: Int): Int =
        if (x < 0 || z < 0 || x >= DungeonMapGeometry.MAP_SIZE || z >= DungeonMapGeometry.MAP_SIZE) -1
        else colors[x + (z shl 7)].toInt() and 0xFF

    private fun insideGrid(x: Int, z: Int): Boolean = x >= 0 && z >= 0 && x < GRID_SIZE && z < GRID_SIZE

    private data class Footprint(val cells: List<DungeonRoomOverlayGeometry.Cell>, val known: Boolean)
    private data class GridPosition(val x: Int, val z: Int)
    private data class DoorHintProjection(
        val hints: List<DungeonRoomOverlayGeometry.DoorHint>,
        val candidates: Int,
        val alreadyVisible: Int,
        val outsideGrid: Int,
        val suppressedByReveal: Int,
    )

}


