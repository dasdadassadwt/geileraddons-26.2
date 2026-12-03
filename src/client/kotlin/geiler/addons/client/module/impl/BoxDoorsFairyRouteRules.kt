package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.BloodDoorTraceRules
import geiler.addons.client.dungeon.DungeonDoorTracker
import geiler.addons.client.dungeon.DungeonMapGeometry
import geiler.addons.client.dungeon.helpers.DungeonMapGrid
import java.util.function.Function
import net.minecraft.world.phys.Vec3

/** Java-callable API and value types for the Kotlin map-derived Box Doors route rules. */
class BoxDoorsFairyRouteRules private constructor() {
    companion object {
        @JvmStatic
        fun mapCellAtMarker(
            map: DungeonMapGrid.ScanResult?,
            marker: DungeonMapGeometry.MapPoint?,
        ): MapCellResolution = BoxDoorsFairyRouteLogic.mapCellAtMarker(map, marker)

        @JvmStatic
        fun select(
            map: DungeonMapGrid.ScanResult?,
            currentMapCell: Int,
            currentWorldCell: Int,
            observedDoors: List<DungeonDoorTracker.Door>?,
        ): Selection = BoxDoorsFairyRouteLogic.select(map, currentMapCell, currentWorldCell, observedDoors)

        @JvmStatic
        fun select(
            map: DungeonMapGrid.ScanResult?,
            currentMapCell: Int,
            currentWorldCell: Int,
            observedDoors: List<DungeonDoorTracker.Door>?,
            presenceOf: Function<DungeonDoorTracker.Door, BloodDoorTraceRules.DoorPresence>?,
        ): Selection = BoxDoorsFairyRouteLogic.select(
            map, currentMapCell, currentWorldCell, observedDoors, presenceOf,
        )

        @JvmStatic
        fun select(
            map: DungeonMapGrid.ScanResult?,
            currentMapCell: Int,
            offsetX: Int,
            offsetZ: Int,
            observedDoors: List<DungeonDoorTracker.Door>?,
        ): Selection = BoxDoorsFairyRouteLogic.select(map, currentMapCell, offsetX, offsetZ, observedDoors)

        @JvmStatic
        fun select(
            map: DungeonMapGrid.ScanResult?,
            currentMapCell: Int,
            offsetX: Int,
            offsetZ: Int,
            observedDoors: List<DungeonDoorTracker.Door>?,
            presenceOf: Function<DungeonDoorTracker.Door, BloodDoorTraceRules.DoorPresence>?,
        ): Selection = BoxDoorsFairyRouteLogic.select(
            map, currentMapCell, offsetX, offsetZ, observedDoors, presenceOf,
        )

        @JvmStatic
        fun chooseTracerTarget(
            route: Selection?,
            orderedWitherDoors: List<DungeonDoorTracker.Door>?,
            bloodDoor: DungeonDoorTracker.Door?,
            presenceOf: Function<DungeonDoorTracker.Door, BloodDoorTraceRules.DoorPresence>?,
        ): TraceChoice = BoxDoorsFairyRouteLogic.chooseTracerTarget(
            route, orderedWitherDoors, bloodDoor, presenceOf,
        )

        @JvmStatic
        fun chooseTracerTarget(
            route: Selection?,
            orderedWitherDoors: List<DungeonDoorTracker.Door>?,
            bloodDoor: DungeonDoorTracker.Door?,
        ): TraceChoice = BoxDoorsFairyRouteLogic.chooseTracerTarget(route, orderedWitherDoors, bloodDoor)

        @JvmStatic
        fun mapToWorldCell(mapCell: Int, offsetX: Int, offsetZ: Int): Int =
            BoxDoorsFairyRouteLogic.mapToWorldCell(mapCell, offsetX, offsetZ)

        @JvmStatic
        fun fairyRoomCenter(worldFootprint: List<Int>?): Vec3? =
            BoxDoorsFairyRouteLogic.fairyRoomCenter(worldFootprint)
    }

    enum class Status {
        MAP_UNAVAILABLE,
        TRANSFORM_UNAVAILABLE,
        CURRENT_CELL_UNAVAILABLE,
        ROUTE_INCOMPLETE,
        ROUTE_AMBIGUOUS,
        CURRENT_ROOM_OFF_ROUTE,
        ROUTE_COMPLETE,
        SELECTED_ENTRY,
        SELECTED_EXIT,
        SELECTED_BLOOD_EXIT,
        SELECTED_ROUTE_STEP,
        OBSERVED_EDGE_MISSING,
        OBSERVED_EDGE_AMBIGUOUS,
        OBSERVED_EDGE_OPEN,
        OBSERVED_EDGE_STATE_UNKNOWN,
    }

    enum class Transition { NONE, ENTER_FAIRY, EXIT_FAIRY, EXIT_FAIRY_TO_BLOOD, FOLLOW_ROUTE }

    enum class TargetSource {
        MAP_ROUTE,
        WAITING_FOR_ROUTE_EDGE,
        ROUTE_HAS_NO_TARGET,
        TRACKER_WITHER_ROUTE,
        TRACKER_BLOOD_DOOR,
        TRACKER_ROUTE_COMPLETE,
    }

    data class TraceChoice(
        private val targetValue: DungeonDoorTracker.Door?,
        private val sourceValue: TargetSource?,
        private val localCandidateCountValue: Int,
        private val rejectionReasonValue: String?,
    ) {
        fun target(): DungeonDoorTracker.Door? = targetValue
        fun source(): TargetSource? = sourceValue
        fun localCandidateCount(): Int = localCandidateCountValue
        fun candidateCount(): Int = localCandidateCountValue
        fun rejectionReason(): String? = rejectionReasonValue

        override fun toString(): String =
            "TraceChoice[target=$targetValue, source=$sourceValue, " +
                "localCandidateCount=$localCandidateCountValue, rejectionReason=$rejectionReasonValue]"
    }

    @ConsistentCopyVisibility
    data class MapCellResolution private constructor(
        private val cellValue: Int,
        private val rejectionReasonValue: String,
    ) {
        fun cell(): Int = cellValue
        fun rejectionReason(): String = rejectionReasonValue
        fun available(): Boolean = BoxDoorsFairyRouteLogic.isValidCell(cellValue)

        companion object {
            @JvmStatic
            fun of(
                cell: Int,
                rejectionReason: String?,
            ): MapCellResolution = MapCellResolution(
                cell,
                rejectionReason ?: "unknown",
            )
        }
    }

    @ConsistentCopyVisibility
    data class Selection private constructor(
        private val statusValue: Status?,
        private val transitionValue: Transition?,
        private val currentMapCellValue: Int,
        private val mapFromCellValue: Int,
        private val mapToCellValue: Int,
        private val fromCellValue: Int,
        private val toCellValue: Int,
        private val mapEdgeTypeValue: DungeonMapGrid.DoorType?,
        private val expectedTypeValue: DungeonDoorTracker.Type?,
        private val targetValue: DungeonDoorTracker.Door?,
        private val offsetXValue: Int,
        private val offsetZValue: Int,
        private val targetRoomFootprintValue: List<Int>,
        private val currentRoomFootprintValue: List<Int>,
        private val routeRoomCountValue: Int,
        private val routeEdgeCountValue: Int,
        private val routeStateValue: String?,
        private val rejectionReasonValue: String?,
    ) {
        fun status(): Status? = statusValue
        fun transition(): Transition? = transitionValue
        fun currentMapCell(): Int = currentMapCellValue
        fun mapFromCell(): Int = mapFromCellValue
        fun mapToCell(): Int = mapToCellValue
        fun fromCell(): Int = fromCellValue
        fun toCell(): Int = toCellValue
        fun mapEdgeType(): DungeonMapGrid.DoorType? = mapEdgeTypeValue
        fun expectedType(): DungeonDoorTracker.Type? = expectedTypeValue
        fun target(): DungeonDoorTracker.Door? = targetValue
        fun offsetX(): Int = offsetXValue
        fun offsetZ(): Int = offsetZValue
        fun targetRoomFootprint(): List<Int> = targetRoomFootprintValue
        fun currentRoomFootprint(): List<Int> = currentRoomFootprintValue
        fun routeRoomCount(): Int = routeRoomCountValue
        fun routeEdgeCount(): Int = routeEdgeCountValue
        fun routeState(): String? = routeStateValue
        fun rejectionReason(): String? = rejectionReasonValue
        fun diagnostic(): String = BoxDoorsFairyRouteLogic.diagnostic(this)

        companion object {
            @JvmStatic
            fun of(
                status: Status?,
                transition: Transition?,
                currentMapCell: Int,
                mapFromCell: Int,
                mapToCell: Int,
                fromCell: Int,
                toCell: Int,
                mapEdgeType: DungeonMapGrid.DoorType?,
                expectedType: DungeonDoorTracker.Type?,
                target: DungeonDoorTracker.Door?,
                offsetX: Int,
                offsetZ: Int,
                targetRoomFootprint: List<Int>?,
                currentRoomFootprint: List<Int>?,
                routeRoomCount: Int,
                routeEdgeCount: Int,
                routeState: String?,
                rejectionReason: String?,
            ): Selection = Selection(
                status,
                transition,
                currentMapCell,
                mapFromCell,
                mapToCell,
                fromCell,
                toCell,
                mapEdgeType,
                expectedType,
                target,
                offsetX,
                offsetZ,
                if (targetRoomFootprint == null) {
            java.util.List.of()
        } else {
            java.util.List.copyOf(targetRoomFootprint)
        },
                if (currentRoomFootprint == null) {
            java.util.List.of()
        } else {
            java.util.List.copyOf(currentRoomFootprint)
        },
                routeRoomCount,
                routeEdgeCount,
                routeState,
                rejectionReason,
            )
        }
    }
}
