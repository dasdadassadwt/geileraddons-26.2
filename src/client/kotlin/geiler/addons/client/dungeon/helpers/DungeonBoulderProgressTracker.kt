package geiler.addons.client.dungeon.helpers

import java.util.HashSet

/** Mutable local-click progress for the Java-compatible Boulder tracker. */
class DungeonBoulderProgressTracker {
    private var identity: String? = null
    private var targets: List<DungeonBoulderRules.Target> = java.util.List.of()
    private val observedSteps = HashSet<Int>()

    fun observe(identity: String?, targets: List<DungeonBoulderRules.Target?>?) {
        val nextIdentity = identity ?: ""
        val nextTargets = if (targets == null) java.util.List.of() else java.util.List.copyOf(
            targets.map { it ?: throw NullPointerException() },
        )
        if (nextIdentity == this.identity && nextTargets == this.targets) return
        this.identity = nextIdentity
        this.targets = nextTargets
        observedSteps.clear()
    }

    fun observeClick(position: DungeonBoulderRules.WorldPosition?): Boolean {
        if (position == null || targets.isEmpty()) return false
        for (index in targets.indices) {
            if (observedSteps.contains(index)) continue
            val target = targets[index]
            if (target != null && position == target.clickPosition()) return observedSteps.add(index)
        }
        return false
    }

    fun remainingTargets(showAll: Boolean): List<DungeonBoulderRules.Target> {
        val remaining = ArrayList<DungeonBoulderRules.Target>()
        for (index in targets.indices) {
            if (observedSteps.contains(index)) continue
            val target = targets[index]
            if (target != null) remaining.add(target)
            if (!showAll && remaining.isNotEmpty()) break
        }
        return java.util.List.copyOf(remaining)
    }

    fun snapshot(): DungeonBoulderProgressTracker.Snapshot {
        var current: DungeonBoulderRules.Target? = null
        for (index in targets.indices) {
            if (observedSteps.contains(index)) continue
            current = targets[index]
            if (current != null) break
        }
        return DungeonBoulderProgressTracker.Snapshot.of(observedSteps.size, targets.size, current)
    }

    fun clear() {
        identity = null
        targets = java.util.List.of()
        observedSteps.clear()
    }

    @ConsistentCopyVisibility
    data class Snapshot private constructor(
        private val completedValue: Int,
        private val totalValue: Int,
        private val currentValue: DungeonBoulderRules.Target?,
    ) {
        fun completed(): Int = completedValue
        fun total(): Int = totalValue
        fun current(): DungeonBoulderRules.Target? = currentValue
        fun known(): Boolean = totalValue > 0
        fun complete(): Boolean = known() && completedValue >= totalValue

        companion object {
            @JvmStatic
            fun of(
                completed: Int,
                total: Int,
                current: DungeonBoulderRules.Target?,
            ): Snapshot = Snapshot(
                completed.coerceAtLeast(0),
                total.coerceAtLeast(0),
                current,
            )
        }
    }
}
