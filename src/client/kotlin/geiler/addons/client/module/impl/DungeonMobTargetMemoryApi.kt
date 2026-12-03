package geiler.addons.client.module.impl

import java.util.Objects
import java.util.UUID
import java.util.function.Function

/**
 * Kotlin-owned target memory API consumed by the dungeon ESP module and Java-side checks.
 *
 * The nested immutable value types keep the Java constructors and record-style accessors used by
 * callers while the retention policy lives in [DungeonMobTargetMemoryState].
 */
internal class DungeonMobTargetMemory {
    companion object {
        const val MAX_TARGETS = 512

        @JvmStatic
        fun isPersistent(group: Group?): Boolean = DungeonMobTargetMemoryRules.isPersistent(group)
    }

    enum class Group { STARRED, MINIBOSS, FEL_SKULL, FEL_MOVING }
    enum class Presence { LOADED_ALIVE, LOADED_GONE, UNLOADED }

    data class Bounds(
        private val minXValue: Double,
        private val minYValue: Double,
        private val minZValue: Double,
        private val maxXValue: Double,
        private val maxYValue: Double,
        private val maxZValue: Double,
    ) {
        init {
            if (!java.lang.Double.isFinite(minXValue) || !java.lang.Double.isFinite(minYValue)
                || !java.lang.Double.isFinite(minZValue) || !java.lang.Double.isFinite(maxXValue)
                || !java.lang.Double.isFinite(maxYValue) || !java.lang.Double.isFinite(maxZValue)
                || maxXValue < minXValue || maxYValue < minYValue || maxZValue < minZValue
            ) {
                throw IllegalArgumentException("Invalid dungeon ESP bounds")
            }
        }

        fun minX(): Double = minXValue
        fun minY(): Double = minYValue
        fun minZ(): Double = minZValue
        fun maxX(): Double = maxXValue
        fun maxY(): Double = maxYValue
        fun maxZ(): Double = maxZValue

        fun centerX(): Double = (minXValue + maxXValue) * 0.5
        fun centerY(): Double = (minYValue + maxYValue) * 0.5
        fun centerZ(): Double = (minZValue + maxZValue) * 0.5

        override fun toString(): String =
            "Bounds[minX=$minXValue, minY=$minYValue, minZ=$minZValue, " +
                "maxX=$maxXValue, maxY=$maxYValue, maxZ=$maxZValue]"
    }

    /** Immutable identity and last-seen rendering data; never keeps a live Entity reference. */
    @ConsistentCopyVisibility
    data class Target private constructor(
        private val uuidValue: UUID,
        private val entityIdValue: Int,
        private val groupValue: Group,
        private val typeValue: String,
        private val labelValue: String,
        private val boundsValue: Bounds,
        private val roomKeyValue: String,
        private val seenAtTickValue: Long,
        private val fullShadowAssassinValue: Boolean,
    ) {
        fun uuid(): UUID = uuidValue
        fun entityId(): Int = entityIdValue
        fun group(): Group = groupValue
        fun type(): String = typeValue
        fun label(): String = labelValue
        fun bounds(): Bounds = boundsValue
        fun roomKey(): String = roomKeyValue
        fun seenAtTick(): Long = seenAtTickValue
        fun fullShadowAssassin(): Boolean = fullShadowAssassinValue

        companion object {
            @JvmStatic
            fun of(
                uuid: UUID?,
                entityId: Int,
                group: Group?,
                type: String?,
                label: String?,
                bounds: Bounds?,
                roomKey: String?,
                seenAtTick: Long,
                fullShadowAssassin: Boolean,
            ): Target = Target(
                Objects.requireNonNull(uuid, "uuid")!!,
                entityId,
                Objects.requireNonNull(group, "group")!!,
                type ?: "unknown",
                label ?: "",
                Objects.requireNonNull(bounds, "bounds")!!,
                Objects.requireNonNull(roomKey, "roomKey")!!,
                seenAtTick,
                fullShadowAssassin,
            )

            @JvmStatic
            fun of(
                uuid: UUID?,
                entityId: Int,
                group: Group?,
                type: String?,
                label: String?,
                bounds: Bounds?,
                roomKey: String?,
                seenAtTick: Long,
            ): Target =
                of(uuid, entityId, group, type, label, bounds, roomKey, seenAtTick, false)
        }
    }

    private val state = DungeonMobTargetMemoryState()

    fun update(
        currentlyMatched: Collection<Target?>?,
        gameTick: Long,
        presenceOf: Function<Target, Presence?>?,
        refreshLoaded: Function<Target, Target?>?,
    ): List<Target> = state.update(currentlyMatched, gameTick, presenceOf, refreshLoaded)

    fun clearGroup(group: Group?) = state.clearGroup(group)
    fun removeEntityId(entityId: Int) = state.removeEntityId(entityId)
    fun clearTransientGroups() = state.clearTransientGroups()
    fun clear() = state.clear()
    fun size(): Int = state.size()
}
