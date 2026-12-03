package geiler.addons.client.dungeon.helpers

import java.util.List as JavaList
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/** Java-facing catalog values and static entrypoints for the Kotlin endpoint catalog loader. */
class DungeonCreeperBeamsCatalog private constructor() {
    companion object {
        private val BUNDLED: CatalogResult = DungeonCreeperBeamsCatalogLogic.bundled()

        @JvmStatic
        fun bundled(): CatalogResult = BUNDLED

        /** Package-level parser retained as a Java-callable fixture seam. */
        @JvmStatic
        fun parse(json: String?): CatalogResult = DungeonCreeperBeamsCatalogLogic.parse(json)
    }

    @JvmRecord
    data class Point(val x: Int, val y: Int, val z: Int) {
        override fun toString(): String = "Point[x=$x, y=$y, z=$z]"
    }

    @JvmRecord
    data class Pair(val first: Point?, val second: Point?) {
        override fun toString(): String = "Pair[first=$first, second=$second]"
    }

    /** A value class because its former compact record constructor snapshots and normalizes components. */
    @ConsistentCopyVisibility
    data class CatalogResult private constructor(
        private val availableValue: Boolean,
        private val pairsValue: List<Pair>,
        private val reasonValue: String,
    ) {
        fun available(): Boolean = availableValue
        fun pairs(): List<Pair> = pairsValue
        fun reason(): String = reasonValue

        companion object {
            @JvmStatic
            fun of(
                available: Boolean,
                pairs: List<Pair?>?,
                reason: String?,
            ): CatalogResult = CatalogResult(
                available,
                JavaList.copyOf((pairs ?: JavaList.of()).map { it!! }),
                reason ?: "",
            )
        }
    }
}
