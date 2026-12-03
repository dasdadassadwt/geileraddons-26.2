package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonGridRules
import java.util.ArrayList
import java.util.HashMap
import java.util.LinkedHashSet

/** Java-callable boundary for the pure Ice Fill matching rules. */
object DungeonIceFillRules {
    enum class UnknownReason {
        INCOMPLETE_SCAN,
        CATALOG_UNAVAILABLE,
        INVALID_OBSERVATION,
        NO_PATTERN_MATCH,
        AMBIGUOUS_PATTERN_ORIENTATION,
        INVALID_CATALOG,
    }

    data class WorldPosition(private val xValue: Int, private val yValue: Int, private val zValue: Int) {
        fun x(): Int = xValue
        fun y(): Int = yValue
        fun z(): Int = zValue

        override fun toString(): String = odinValueText("WorldPosition", "x" to xValue, "y" to yValue, "z" to zValue)
    }

    data class ObservedBlock(private val positionValue: WorldPosition?, private val isAirValue: Boolean?) {
        fun position(): WorldPosition? = positionValue
        fun isAir(): Boolean? = isAirValue

        override fun toString(): String = odinValueText("ObservedBlock", "position" to positionValue, "isAir" to isAirValue)
    }

    @ConsistentCopyVisibility
    data class Detection private constructor(
        private val floorValue: Int,
        private val patternValue: Int,
        private val rotationValue: Int,
        private val floorYValue: Int,
        private val routeValue: List<WorldPosition>,
        private val unknownReasonValue: UnknownReason?,
    ) {
        fun floor(): Int = floorValue
        fun pattern(): Int = patternValue
        fun rotation(): Int = rotationValue
        fun floorY(): Int = floorYValue
        fun route(): List<WorldPosition> = routeValue
        fun unknownReason(): UnknownReason? = unknownReasonValue

        fun known(): Boolean = unknownReasonValue == null && floorValue >= 0 && patternValue >= 0 &&
            rotationValue >= 0 && routeValue.size >= 2

        companion object {
            @JvmStatic
            fun of(
                floor: Int,
                pattern: Int,
                rotation: Int,
                floorY: Int,
                route: List<WorldPosition>?,
                unknownReason: UnknownReason?,
            ): Detection = Detection(
                floor,
                pattern,
                rotation,
                floorY,
                if (route == null) java.util.List.of() else java.util.List.copyOf(route),
                unknownReason,
            )
        }
    }

    private const val ROTATION_COUNT = 4

    @JvmStatic
    fun probePositions(
        roomBaseX: Int,
        roomBaseZ: Int,
        catalog: DungeonIceFillCatalog.CatalogResult?,
        floor: Int,
    ): List<DungeonIceFillRules.WorldPosition> {
        if (!validFloor(catalog, floor)) return java.util.List.of()
        val positions = LinkedHashSet<DungeonIceFillRules.WorldPosition>()
        for (rotation in 0 until ROTATION_COUNT) {
            for (pair in catalog!!.identifiers()[floor]) {
                for (point in pair) positions.add(worldPosition(roomBaseX, roomBaseZ, rotation, point))
            }
        }
        return java.util.List.copyOf(positions)
    }

    @JvmStatic
    fun detect(
        roomBaseX: Int,
        roomBaseZ: Int,
        catalog: DungeonIceFillCatalog.CatalogResult?,
        floor: Int,
        observations: List<DungeonIceFillRules.ObservedBlock?>?,
        completeLoadedScan: Boolean,
        optimized: Boolean,
    ): DungeonIceFillRules.Detection {
        if (!completeLoadedScan) return unknown(DungeonIceFillRules.UnknownReason.INCOMPLETE_SCAN)
        if (!validFloor(catalog, floor)) return unknown(DungeonIceFillRules.UnknownReason.CATALOG_UNAVAILABLE)
        val isAir = HashMap<DungeonIceFillRules.WorldPosition, Boolean>()
        if (observations != null) {
            for (observation in observations) {
                val position = observation?.position()
                val air = observation?.isAir()
                if (observation == null || position == null || air == null || isAir.putIfAbsent(position, air) != null)
                    return unknown(DungeonIceFillRules.UnknownReason.INVALID_OBSERVATION)
            }
        }
        for (required in probePositions(roomBaseX, roomBaseZ, catalog, floor)) {
            if (!isAir.containsKey(required)) return unknown(DungeonIceFillRules.UnknownReason.INCOMPLETE_SCAN)
        }
        val matches = ArrayList<PatternOrientation>()
        for (rotation in 0 until ROTATION_COUNT) {
            val identifiers = catalog!!.identifiers()[floor]
            for (pattern in identifiers.indices) {
                val pair = identifiers[pattern]
                val firstAir = isAir[worldPosition(roomBaseX, roomBaseZ, rotation, pair.first())]
                val secondAir = isAir[worldPosition(roomBaseX, roomBaseZ, rotation, pair.last())]
                if (firstAir == true && secondAir == false) matches.add(PatternOrientation(rotation, pattern))
            }
        }
        if (matches.isEmpty()) return unknown(DungeonIceFillRules.UnknownReason.NO_PATTERN_MATCH)
        if (matches.size != 1) return unknown(DungeonIceFillRules.UnknownReason.AMBIGUOUS_PATTERN_ORIENTATION)
        val match = matches.first()
        val canonicalRoute = catalog!!.route(optimized, floor, match.pattern)
        if (canonicalRoute.isEmpty()) return unknown(DungeonIceFillRules.UnknownReason.INVALID_CATALOG)
        val route = canonicalRoute.map { point -> worldPosition(roomBaseX, roomBaseZ, match.rotation, point) }
        return DungeonIceFillRules.Detection.of(
            floor,
            match.pattern,
            match.rotation,
            canonicalRoute.first().y(),
            route,
            null,
        )
    }

    @JvmStatic
    fun selectRoute(
        roomBaseX: Int,
        roomBaseZ: Int,
        catalog: DungeonIceFillCatalog.CatalogResult?,
        detected: DungeonIceFillRules.Detection?,
        optimized: Boolean,
    ): DungeonIceFillRules.Detection {
        if (detected == null || !validFloor(catalog, detected.floor()) || !detected.known() ||
            detected.rotation() >= ROTATION_COUNT
        ) return unknown(DungeonIceFillRules.UnknownReason.INVALID_CATALOG)
        val canonicalRoute = catalog!!.route(optimized, detected.floor(), detected.pattern())
        if (canonicalRoute.isEmpty()) return unknown(DungeonIceFillRules.UnknownReason.INVALID_CATALOG)
        val route = canonicalRoute.map { point -> worldPosition(roomBaseX, roomBaseZ, detected.rotation(), point) }
        return DungeonIceFillRules.Detection.of(
            detected.floor(),
            detected.pattern(),
            detected.rotation(),
            canonicalRoute.first().y(),
            route,
            null,
        )
    }

    private fun validFloor(catalog: DungeonIceFillCatalog.CatalogResult?, floor: Int): Boolean =
        catalog != null && catalog.available() && floor >= 0 && floor < catalog.identifiers().size &&
            floor < catalog.easy().size && floor < catalog.hard().size

    private fun worldPosition(
        roomBaseX: Int,
        roomBaseZ: Int,
        rotation: Int,
        point: DungeonIceFillCatalog.Point,
    ): DungeonIceFillRules.WorldPosition {
        val rotated = DungeonGridRules.toWorld(rotation, point.x(), point.z())
        return DungeonIceFillRules.WorldPosition(roomBaseX + rotated.x, point.y(), roomBaseZ + rotated.z)
    }

    private fun unknown(reason: DungeonIceFillRules.UnknownReason): DungeonIceFillRules.Detection =
        DungeonIceFillRules.Detection.of(-1, -1, -1, Int.MIN_VALUE, java.util.List.of(), reason)

    private data class PatternOrientation(val rotation: Int, val pattern: Int)
}
