package geiler.addons.client.dungeon.helpers

import java.util.ArrayList
import java.util.Collections
import java.util.LinkedHashMap

/** Kotlin state owner for source-resolved, room-scoped Three Weirdos chest markers. */
class DungeonWeirdosMarkerCache {
    private val wrongMarkers = LinkedHashMap<Position, DungeonWeirdosMarkerCache.Marker>()
    private var correctMarker: DungeonWeirdosMarkerCache.Marker? = null
    private var roomIdentity: String? = null
    private var levelIdentity: Any? = null

    fun beginRoom(roomIdentity: String?, levelIdentity: Any?) {
        if (roomIdentity.isNullOrBlank() || levelIdentity == null) {
            clear()
            return
        }
        if (roomIdentity != this.roomIdentity || levelIdentity !== this.levelIdentity) {
            wrongMarkers.clear()
            correctMarker = null
            this.roomIdentity = roomIdentity
            this.levelIdentity = levelIdentity
        }
    }

    fun put(
        roomIdentity: String?,
        levelIdentity: Any?,
        speaker: String?,
        x: Int,
        y: Int,
        z: Int,
        correctChest: Boolean,
    ) {
        beginRoom(roomIdentity, levelIdentity)
        if (this.roomIdentity == null || speaker.isNullOrBlank()) return
        val marker = DungeonWeirdosMarkerCache.Marker.of(speaker.trim { it <= ' ' }, x, y, z, correctChest)
        if (correctChest) correctMarker = marker else wrongMarkers.putIfAbsent(Position(x, y, z), marker)
    }

    fun snapshot(roomIdentity: String?, levelIdentity: Any?): List<DungeonWeirdosMarkerCache.Marker> {
        if (roomIdentity == null || levelIdentity == null || roomIdentity != this.roomIdentity
            || levelIdentity !== this.levelIdentity
        ) return emptyList()
        val snapshot = ArrayList(wrongMarkers.values)
        correctMarker?.let(snapshot::add)
        return Collections.unmodifiableList(snapshot)
    }

    fun clear() {
        wrongMarkers.clear()
        correctMarker = null
        roomIdentity = null
        levelIdentity = null
    }

    private data class Position(val x: Int, val y: Int, val z: Int)

    @ConsistentCopyVisibility
    data class Marker private constructor(
        private val speakerValue: String,
        private val xValue: Int,
        private val yValue: Int,
        private val zValue: Int,
        private val correctChestValue: Boolean,
    ) {
        fun speaker(): String = speakerValue
        fun x(): Int = xValue
        fun y(): Int = yValue
        fun z(): Int = zValue
        fun correctChest(): Boolean = correctChestValue

        companion object {
            @JvmStatic
            fun of(
                speaker: String?,
                x: Int,
                y: Int,
                z: Int,
                correctChest: Boolean,
            ): Marker = Marker(
                speaker ?: "",
                x,
                y,
                z,
                correctChest,
            )
        }
    }
}
