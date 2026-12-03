package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGuideSegments
import java.util.ArrayList
import java.util.HashSet
import java.util.Locale
import kotlin.jvm.JvmRecord

private const val MAX_COMPLETED_ROWS = 32

/** The four raw clocks sampled at one instant; a split is the non-negative distance from an earlier mark. */
internal data class Mark(val nanos: Long, val ticks: Long, val pingPackets: Long, val serverTicks: Long) {
    fun split(id: String?, label: String?, now: Mark, complete: Boolean): DungeonSplitTracker.Split =
        DungeonSplitTracker.Split(
            id,
            label,
            maxOf(0L, now.nanos - nanos),
            maxOf(0L, now.ticks - ticks),
            maxOf(0L, now.pingPackets - pingPackets),
            maxOf(0L, now.serverTicks - serverTicks),
            complete,
        )

    companion object {
        val ZERO = Mark(0L, 0L, 0L, 0L)
    }
}

/** Client-observed run splits using the existing floor-specific Guide segment vocabulary. */
class DungeonSplitTracker {
    private var activeFloor: DungeonFloor? = null
    private var trackerRunning = false
    private var trackerComplete = false
    private var currentSegmentId: String? = null
    private var currentStart = Mark.ZERO
    private var runStart = Mark.ZERO
    private var campStart = Mark.ZERO
    private var portalStart = Mark.ZERO
    private var bloodComplete = false
    private var campStarted = false
    private var campComplete = false
    private var portalStarted = false
    private var portalComplete = false
    private val finished = ArrayList<Split>()
    private val newlyFinished = ArrayList<Split>()
    private val cueMarkers = ArrayList<CueMarker>()
    private val observedCueIds = HashSet<String>()
    private val terminalSections = DungeonTerminalSectionTracker()

    @JvmOverloads
    fun observe(
        eventFloor: DungeonFloor?,
        segmentId: String?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long = 0L,
        serverTickCount: Long = 0L,
    ): Boolean {
        if (eventFloor == null || segmentId.isNullOrBlank()) return false
        val now = Mark(nowNanos, clientTick, serverPingPackets, serverTickCount)
        if (segmentId == "ENTRY") {
            begin(eventFloor, nowNanos, clientTick, serverPingPackets, serverTickCount)
            return true
        }
        if (!trackerRunning || activeFloor !== eventFloor || trackerComplete) return false

        val runFloor = activeFloor ?: return false
        val order = splitOrder(runFloor)
        val incomingIndex = indexOf(order, segmentId)
        val currentIndex = indexOf(order, currentSegmentId)
        if (incomingIndex < 0 || currentIndex < 0 || incomingIndex <= currentIndex) return false

        retainFinished(
            currentStart.split(currentSegmentId, intervalLabel(runFloor, currentSegmentId), now, true),
        )
        if (segmentId == "BLOOD_OPEN") {
            retainFinished(
                runStart.split("BLOOD", "Blood", now, true),
            )
            bloodComplete = true
            campStarted = true
            campStart = now
        }
        if (segmentId == "BLOOD_CLEAR" && campStarted && !campComplete) {
            retainFinished(
                campStart.split("CAMP", "Camp", now, true),
            )
            campComplete = true
            portalStarted = true
            portalStart = now
        }
        // Use the floor's first opening boss dialogue as the client-observed entry cue.
        if (portalStarted && !portalComplete && (segmentId == "BOSS_ENTRY" || isBossStage(segmentId))) {
            retainFinished(
                portalStart.split("PORTAL", "Portal", now, true),
            )
            portalComplete = true
        }
        if (segmentId == "COMPLETE") {
            retainFinished(
                runStart.split(segmentId, intervalLabel(runFloor, segmentId), now, true),
            )
            currentSegmentId = null
            trackerComplete = true
            return true
        }
        currentSegmentId = segmentId
        currentStart = now
        return true
    }

    @JvmOverloads
    fun observeChat(
        eventFloor: DungeonFloor?,
        plainMessage: String?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long = 0L,
        serverTickCount: Long = 0L,
    ): Boolean {
        if (eventFloor == null || plainMessage == null) return false
        val event = DungeonGuideSegments.fromChat(eventFloor, plainMessage)
        var changed = event != null && observeEvent(eventFloor, event, nowNanos, clientTick,
            serverPingPackets, serverTickCount)
        if (eventFloor.number() == 7 && trackerRunning && activeFloor === eventFloor &&
            currentSegmentId == "TERMINALS" && terminalSections.active()
        ) {
            changed = appendTerminalClosures(
                terminalSections.observeChat(plainMessage, nowNanos, clientTick, serverPingPackets, serverTickCount),
            ) || changed
        }
        return changed
    }

    @JvmOverloads
    fun observeWatcherName(
        eventFloor: DungeonFloor?,
        observedName: String?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long,
        serverTickCount: Long = 0L,
    ): Boolean {
        if (observedName == null || !observedName.lowercase(Locale.ROOT).contains("the watcher")) return false
        if (!trackerRunning || activeFloor !== eventFloor || trackerComplete || currentSegmentId != "BLOOD_OPEN")
            return false
        return observe(eventFloor, "WATCHER", nowNanos, clientTick, serverPingPackets, serverTickCount)
    }

    @JvmOverloads
    fun observeEvent(
        eventFloor: DungeonFloor?,
        event: DungeonGuideSegments.Event?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long,
        serverTickCount: Long = 0L,
    ): Boolean {
        if (event == null) return false
        if (event.independentCue) return observeCue(eventFloor, event, nowNanos, clientTick)
        var changed = observe(eventFloor, event.segmentId, nowNanos, clientTick, serverPingPackets, serverTickCount)
        if (eventFloor != null && eventFloor.number() == 7) {
            if (event.segmentId == "TERMINALS" && trackerRunning && activeFloor === eventFloor &&
                currentSegmentId == "TERMINALS" && !terminalSections.active()
            ) {
                changed = terminalSections.begin(nowNanos, clientTick, serverPingPackets, serverTickCount) || changed
            } else if (event.segmentId == "GOLDOR") {
                changed = appendTerminalClosures(
                    terminalSections.stopAtCore(nowNanos, clientTick, serverPingPackets, serverTickCount),
                ) || changed
            }
        }
        return changed
    }

    private fun appendTerminalClosures(changed: Boolean): Boolean {
        var result = changed
        for (reading in terminalSections.drainNewlyFinished()) {
            retainFinished(
                Split(
                    reading.id,
                    reading.label,
                    reading.elapsedNanos,
                    reading.elapsedTicks,
                    reading.elapsedPingPackets,
                    reading.elapsedServerTicks,
                    reading.complete,
                ),
            )
            result = true
        }
        return result
    }

    /** Bounds display history while retaining every closure until its PB consumer drains the queue. */
    private fun retainFinished(split: Split) {
        finished.add(split)
        if (finished.size > MAX_COMPLETED_ROWS) finished.removeAt(0)
        newlyFinished.add(split)
    }

    /** Stores a chat cue once per run, but never turns it into a timed phase interval or PB. */
    fun observeCue(
        eventFloor: DungeonFloor?,
        event: DungeonGuideSegments.Event?,
        nowNanos: Long,
        clientTick: Long,
    ): Boolean {
        if (eventFloor == null || event == null || !event.independentCue ||
            !DungeonGuideSegments.isIndependentCue(eventFloor, event.segmentId) ||
            !trackerRunning || activeFloor !== eventFloor || trackerComplete ||
            !observedCueIds.add(event.segmentId)
        ) return false
        val runFloor = activeFloor ?: return false
        cueMarkers.add(
            CueMarker(
                event.segmentId,
                DungeonGuideSegments.label(runFloor, event.segmentId),
                event.source,
                maxOf(0L, nowNanos - runStart.nanos),
                maxOf(0L, clientTick - runStart.ticks),
                cueMarkers.size + 1,
            ),
        )
        return true
    }

    @JvmOverloads
    fun observePhase(
        eventFloor: DungeonFloor?,
        segmentId: String?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long = 0L,
        serverTickCount: Long = 0L,
    ): Boolean {
        if (!DungeonGuideSegments.contains(eventFloor, segmentId)) return false
        return observe(eventFloor, segmentId, nowNanos, clientTick, serverPingPackets, serverTickCount)
    }

    fun tickContext(currentFloor: DungeonFloor?) {
        if (currentFloor == null || activeFloor != null && currentFloor != activeFloor) reset()
    }

    @JvmOverloads
    fun begin(
        runFloor: DungeonFloor?,
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long = 0L,
        serverTickCount: Long = 0L,
    ) {
        reset()
        if (runFloor == null) return
        val now = Mark(nowNanos, clientTick, serverPingPackets, serverTickCount)
        activeFloor = runFloor
        trackerRunning = true
        currentSegmentId = "ENTRY"
        currentStart = now
        runStart = now
    }

    fun reset() {
        activeFloor = null
        trackerRunning = false
        trackerComplete = false
        currentSegmentId = null
        currentStart = Mark.ZERO
        runStart = Mark.ZERO
        campStart = Mark.ZERO
        portalStart = Mark.ZERO
        bloodComplete = false
        campStarted = false
        campComplete = false
        portalStarted = false
        portalComplete = false
        finished.clear()
        newlyFinished.clear()
        cueMarkers.clear()
        observedCueIds.clear()
        terminalSections.reset()
    }

    /** Snapshots preserve recent completions and keep all live phase and aggregate rows separate. */
    @JvmOverloads
    fun snapshot(
        nowNanos: Long,
        clientTick: Long,
        serverPingPackets: Long = 0L,
        serverTickCount: Long = 0L,
    ): List<Split> {
        val rows = ArrayList(finished)
        val now = Mark(nowNanos, clientTick, serverPingPackets, serverTickCount)
        val runFloor = activeFloor
        val currentId = currentSegmentId
        if (trackerRunning && currentId != null) {
            rows.add(
                currentStart.split(currentId, intervalLabel(runFloor, currentId), now, false),
            )
        }
        if (trackerRunning && !trackerComplete && !bloodComplete) {
            rows.add(
                runStart.split("BLOOD", "Blood", now, false),
            )
        }
        if (trackerRunning && !trackerComplete && campStarted && !campComplete) {
            rows.add(
                campStart.split("CAMP", "Camp", now, false),
            )
        }
        if (trackerRunning && !trackerComplete && portalStarted && !portalComplete) {
            rows.add(
                portalStart.split("PORTAL", "Portal", now, false),
            )
        }
        for (reading in terminalSections.snapshot(nowNanos, clientTick, serverPingPackets, serverTickCount)) {
            if (!reading.complete) {
                rows.add(
                    Split(
                        reading.id,
                        reading.label,
                        reading.elapsedNanos,
                        reading.elapsedTicks,
                        reading.elapsedPingPackets,
                        reading.elapsedServerTicks,
                        false,
                    ),
                )
            }
        }
        if (trackerRunning && !trackerComplete) {
            rows.add(
                runStart.split("RUN", "Run", now, false),
            )
        }
        return java.util.List.copyOf(rows)
    }

    /** Returns every closed split since the previous drain, independent of the bounded display window. */
    fun drainNewlyFinished(): List<Split> {
        if (newlyFinished.isEmpty()) return java.util.List.of()
        val result = java.util.List.copyOf(newlyFinished)
        newlyFinished.clear()
        return result
    }

    /** Independent cues are returned in the order the client observed them; they have no inferred interval. */
    fun cueMarkers(): List<CueMarker> = java.util.List.copyOf(cueMarkers)

    fun floor(): DungeonFloor? = activeFloor
    fun currentId(): String? = currentSegmentId
    fun running(): Boolean = trackerRunning
    fun complete(): Boolean = trackerComplete

    @JvmRecord
    data class Split(
        val id: String?,
        val label: String?,
        val elapsedNanos: Long,
        val elapsedTicks: Long,
        val elapsedPingPackets: Long,
        val elapsedServerTicks: Long,
        val complete: Boolean,
    ) {
        constructor(
            id: String?,
            label: String?,
            elapsedNanos: Long,
            elapsedTicks: Long,
            elapsedPingPackets: Long,
            complete: Boolean,
        ) : this(id, label, elapsedNanos, elapsedTicks, elapsedPingPackets, 0L, complete)

        override fun toString() =
            "Split[id=$id, label=$label, elapsedNanos=$elapsedNanos, elapsedTicks=$elapsedTicks, " +
                "elapsedPingPackets=$elapsedPingPackets, elapsedServerTicks=$elapsedServerTicks, complete=$complete]"
    }

    @JvmRecord
    data class CueMarker(
        val id: String?,
        val label: String?,
        val source: String?,
        val elapsedNanos: Long,
        val elapsedTicks: Long,
        val observedOrder: Int,
    ) {
        override fun toString() =
            "CueMarker[id=$id, label=$label, source=$source, elapsedNanos=$elapsedNanos, " +
                "elapsedTicks=$elapsedTicks, observedOrder=$observedOrder]"
    }
}

private fun indexOf(segments: List<DungeonGuideSegments.Segment>, id: String?): Int {
    for (index in segments.indices) if (segments[index].id == id) return index
    return -1
}

private fun isBossStage(id: String?): Boolean = id != null && when (id) {
    "ENTRY", "CLEAR", "BLOOD_OPEN", "BLOOD_CLEAR", "BOSS_ENTRY", "COMPLETE" -> false
    else -> true
}

private fun splitOrder(floor: DungeonFloor): List<DungeonGuideSegments.Segment> {
    val source = DungeonGuideSegments.builtIn(floor)
    val result = ArrayList<DungeonGuideSegments.Segment>(source.size + 1)
    for (segment in source) {
        result.add(segment)
        if (segment.id == "BLOOD_OPEN") result.add(DungeonGuideSegments.Segment("WATCHER", "Watcher"))
    }
    return java.util.List.copyOf(result)
}

private fun intervalLabel(floor: DungeonFloor?, id: String?): String? = when (id) {
    "CLEAR" -> "Blood"
    "BLOOD_OPEN" -> "Watcher Dialog"
    "WATCHER" -> "Watcher"
    "BLOOD_CLEAR" -> "Boss Entry"
    else -> DungeonGuideSegments.label(floor, id)
}
