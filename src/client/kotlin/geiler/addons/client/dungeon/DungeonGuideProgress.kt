package geiler.addons.client.dungeon

import java.util.ArrayList
import java.util.Collections
import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSuppressWildcards

/** Java-compatible facade and immutable route views for the Dungeon Guide progress engine. */
@JvmSuppressWildcards
class DungeonGuideProgress {
    private val engine = DungeonGuideProgressEngine()

    fun setFloor(floor: DungeonFloor?, nowNanos: Long) {
        engine.setFloor(floor, nowNanos)
    }

    fun setPhase(phase: String?, nowNanos: Long): Boolean = engine.setPhase(phase, nowNanos)

    fun setPhase(phase: String?, nowNanos: Long, route: RouteSnapshot?): Boolean =
        engine.setPhase(phase, nowNanos, route)

    fun setRoute(routeName: String?, nowNanos: Long): Boolean = engine.setRoute(routeName, nowNanos)

    fun phase(): String = engine.phase()

    fun floor(): DungeonFloor? = engine.floor()

    fun index(): Int = engine.index()

    fun elapsedNanos(nowNanos: Long): Long = engine.elapsedNanos(nowNanos)

    fun group(nodes: List<DungeonGuideNode>?): List<DungeonGuideNode> = engine.group(nodes)

    fun snapshot(nodes: List<DungeonGuideNode>?, guideRevision: Long): RouteSnapshot =
        engine.snapshot(nodes, guideRevision)

    fun snapshot(nodes: List<DungeonGuideNode>?, guideRevision: Long, nowNanos: Long): RouteSnapshot =
        engine.snapshot(nodes, guideRevision, nowNanos)

    fun cachedGroup(): List<DungeonGuideNode> = engine.cachedGroup()

    fun remaining(nodes: List<DungeonGuideNode>?): Int = engine.remaining(nodes)

    fun next(nodes: List<DungeonGuideNode>?, nowNanos: Long) {
        engine.next(nodes, nowNanos)
    }

    fun advance(nodes: List<DungeonGuideNode>?, nowNanos: Long): DungeonGuideNode? =
        engine.advance(nodes, nowNanos)

    fun advance(snapshot: RouteSnapshot?, nowNanos: Long): RouteStep? = engine.advance(snapshot, nowNanos)

    fun advanceTo(snapshot: RouteSnapshot?, targetIndex: Int, nowNanos: Long): Boolean =
        engine.advanceTo(snapshot, targetIndex, nowNanos)

    fun advanceManually(nodes: List<DungeonGuideNode>?, nowNanos: Long): DungeonGuideNode? =
        engine.advanceManually(nodes, nowNanos)

    fun advanceManually(snapshot: RouteSnapshot?, nowNanos: Long): RouteStep? =
        engine.advanceManually(snapshot, nowNanos)

    fun previous(nowNanos: Long) {
        engine.previous(nowNanos)
    }

    fun observeConfiguredEvent(
        message: String?,
        nodes: List<DungeonGuideNode>?,
        nowNanos: Long,
    ): Boolean = engine.observeConfiguredEvent(message, nodes, nowNanos)

    fun observeConfiguredTrigger(
        message: String?,
        nodes: List<DungeonGuideNode>?,
        nowNanos: Long,
    ): DungeonGuideNode? = engine.observeConfiguredTrigger(message, nodes, nowNanos)

    companion object {
        @JvmStatic
        fun furthestSkipAheadIndexInRange(snapshot: RouteSnapshot?, x: Double, y: Double, z: Double): Int =
            DungeonGuideProgressEngine.furthestSkipAheadIndexInRange(snapshot, x, y, z)

        @JvmStatic
        fun triggerReady(node: DungeonGuideNode?, elapsedNanos: Long, distanceSquared: Double): Boolean =
            DungeonGuideProgressEngine.triggerReady(node, elapsedNanos, distanceSquared)

        @JvmStatic
        fun triggerReady(
            node: DungeonGuideNode?,
            elapsedNanos: Long,
            distanceSquared: Double,
            exactChatMessage: String?,
            detectedPhase: String?,
        ): Boolean = DungeonGuideProgressEngine.triggerReady(
            node,
            elapsedNanos,
            distanceSquared,
            exactChatMessage,
            detectedPhase,
        )

        @JvmStatic
        fun triggerReady(
            node: RouteStep?,
            elapsedNanos: Long,
            distanceSquared: Double,
            exactChatMessage: String?,
            detectedPhase: String?,
        ): Boolean = DungeonGuideProgressEngine.triggerReady(
            node,
            elapsedNanos,
            distanceSquared,
            exactChatMessage,
            detectedPhase,
        )
    }

    /** Immutable published view of one ordered route revision. Identity rejects stale views. */
    @JvmSuppressWildcards
    class RouteSnapshot private constructor(
        floor: DungeonFloor?,
        phase: String?,
        routeName: String?,
        stepIndex: Int,
        guideRevision: Long,
        rebuildReason: String?,
        buildNanos: Long,
        steps: List<RouteStep>?,
        skipAheadIndices: List<Int>?,
    ) {
        private val floorValue = floor
        private val phaseValue = phase
        private val routeNameValue = routeName
        private val stepIndexValue = stepIndex
        private val guideRevisionValue = guideRevision
        private val rebuildReasonValue = rebuildReason
        private val buildNanosValue = buildNanos
        private val stepsValue = immutableList(steps)
        private val skipAheadIndicesValue = immutableList(skipAheadIndices)

        fun floor(): DungeonFloor? = floorValue
        fun phase(): String? = phaseValue
        fun routeName(): String? = routeNameValue
        fun stepIndex(): Int = stepIndexValue
        fun guideRevision(): Long = guideRevisionValue
        fun rebuildReason(): String? = rebuildReasonValue
        fun buildNanos(): Long = buildNanosValue
        fun steps(): List<RouteStep> = stepsValue
        fun skipAheadIndices(): List<Int> = skipAheadIndicesValue

        fun current(): RouteStep? =
            if (stepIndexValue < 0 || stepIndexValue >= stepsValue.size) null else stepsValue[stepIndexValue]

        fun nodeCount(): Int = stepsValue.size

        fun remaining(): Int = maxOf(0, stepsValue.size - stepIndexValue)

        fun complete(): Boolean = stepsValue.isNotEmpty() && stepIndexValue >= stepsValue.size

        companion object {
            @JvmStatic
            fun create(
                floor: DungeonFloor?,
                phase: String?,
                routeName: String?,
                stepIndex: Int,
                guideRevision: Long,
                rebuildReason: String?,
                buildNanos: Long,
                steps: List<RouteStep>?,
                skipAheadIndices: List<Int>?,
            ): RouteSnapshot = RouteSnapshot(
                floor,
                phase,
                routeName,
                stepIndex,
                guideRevision,
                rebuildReason,
                buildNanos,
                steps,
                skipAheadIndices,
            )

            private fun <T> immutableList(values: List<T>?): List<T> =
                Collections.unmodifiableList(ArrayList<T>(values))
        }
    }

    /** Value view of one route step; [of] normalizes the condition set, event text and chat match. */
    @ConsistentCopyVisibility
    data class RouteStep private constructor(
        private val idValue: String?,
        private val phaseValue: String?,
        private val labelValue: String?,
        private val xValue: Int,
        private val yValue: Int,
        private val zValue: Int,
        private val visibilityDistanceValue: Int,
        private val sizeValue: Float,
        private val rotationValue: Float,
        private val colorValue: Int,
        private val fillColorValue: Int,
        private val labelColorValue: Int,
        private val labelScaleValue: Float,
        private val shapeValue: DungeonGuideNode.Shape?,
        private val ringCountValue: Int,
        private val ringHeightValue: Float,
        private val ringRadiusValue: Float,
        private val ringSpeedValue: Float,
        private val ringWidthValue: Float,
        private val ringFillValue: Boolean,
        private val conditionsValue: Set<DungeonGuideNode.Condition>,
        private val conditionRuleValue: DungeonGuideNode.ConditionRule?,
        private val triggerRadiusValue: Float,
        private val triggerSecondsValue: Float,
        private val eventTextValue: String,
        private val macroIdValue: Int,
        private val skipAheadValue: Boolean,
        private val chatMatchValue: DungeonGuideNode.ChatMatch,
    ) {
        fun id(): String? = idValue
        fun phase(): String? = phaseValue
        fun label(): String? = labelValue
        fun x(): Int = xValue
        fun y(): Int = yValue
        fun z(): Int = zValue
        fun visibilityDistance(): Int = visibilityDistanceValue
        fun size(): Float = sizeValue
        fun rotation(): Float = rotationValue
        fun color(): Int = colorValue
        fun fillColor(): Int = fillColorValue
        fun labelColor(): Int = labelColorValue
        fun labelScale(): Float = labelScaleValue
        fun shape(): DungeonGuideNode.Shape? = shapeValue
        fun ringCount(): Int = ringCountValue
        fun ringHeight(): Float = ringHeightValue
        fun ringRadius(): Float = ringRadiusValue
        fun ringSpeed(): Float = ringSpeedValue
        fun ringWidth(): Float = ringWidthValue
        fun ringFill(): Boolean = ringFillValue
        fun conditions(): Set<DungeonGuideNode.Condition> = conditionsValue
        fun conditionRule(): DungeonGuideNode.ConditionRule? = conditionRuleValue
        fun triggerRadius(): Float = triggerRadiusValue
        fun triggerSeconds(): Float = triggerSecondsValue
        fun eventText(): String = eventTextValue
        fun macroId(): Int = macroIdValue
        fun skipAhead(): Boolean = skipAheadValue
        fun chatMatch(): DungeonGuideNode.ChatMatch = chatMatchValue

        companion object {
            @JvmStatic
            fun of(
                id: String?,
                phase: String?,
                label: String?,
                x: Int,
                y: Int,
                z: Int,
                visibilityDistance: Int,
                size: Float,
                rotation: Float,
                color: Int,
                fillColor: Int,
                labelColor: Int,
                labelScale: Float,
                shape: DungeonGuideNode.Shape?,
                ringCount: Int,
                ringHeight: Float,
                ringRadius: Float,
                ringSpeed: Float,
                ringWidth: Float,
                ringFill: Boolean,
                conditions: Set<DungeonGuideNode.Condition>?,
                conditionRule: DungeonGuideNode.ConditionRule?,
                triggerRadius: Float,
                triggerSeconds: Float,
                eventText: String?,
                macroId: Int,
                skipAhead: Boolean,
                chatMatch: DungeonGuideNode.ChatMatch?,
            ): RouteStep =
                RouteStep(
                    id,
                    phase,
                    label,
                    x,
                    y,
                    z,
                    visibilityDistance,
                    size,
                    rotation,
                    color,
                    fillColor,
                    labelColor,
                    labelScale,
                    shape,
                    ringCount,
                    ringHeight,
                    ringRadius,
                    ringSpeed,
                    ringWidth,
                    ringFill,
                    conditions?.let { java.util.Set.copyOf(it) } ?: emptySet(),
                    conditionRule,
                    triggerRadius,
                    triggerSeconds,
                    eventText ?: "",
                    macroId,
                    skipAhead,
                    chatMatch ?: DungeonGuideNode.ChatMatch.EXACT,
                )
        }
    }
}
