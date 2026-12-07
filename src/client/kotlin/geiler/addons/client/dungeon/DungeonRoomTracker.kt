package geiler.addons.client.dungeon

import java.util.ArrayList
import kotlin.jvm.JvmRecord
import kotlin.math.floor
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos

/** Java-facing entrypoints and value types for the Kotlin room footprint tracker. */
object DungeonRoomTracker {
    @JvmRecord
    data class TrackerState(val world: Any?, val footprint: MapRoomFootprint?) {
        companion object {
            @JvmStatic
            fun empty() = TrackerState(null, null)
        }
    }

    @JvmRecord
    data class CellKey(val x: Int, val z: Int) {
        override fun toString(): String = "CellKey[x=$x, z=$z]"
    }

    /**
     * The key is derived only from the normalized occupied grid cells; it carries no room identity.
     * Kotlin records cannot normalize canonical constructor inputs, so this value class preserves the
     * former record's constructor, accessors, defensive copy, and value behavior without record metadata.
     */
    /** Footprint of one room; [of] normalizes the cells and derives the key (the supplied key is ignored). */
    @ConsistentCopyVisibility
    data class MapRoomFootprint private constructor(
        private val normalizedFootprintKey: String,
        private val normalizedCells: List<CellKey>,
    ) {
        fun footprintKey(): String = normalizedFootprintKey

        fun cells(): List<CellKey> = normalizedCells

        fun contains(position: BlockPos?): Boolean = position != null &&
            DungeonRoomTracker.containsPhysicalCell(normalizedCells, position.x.toDouble(), position.z.toDouble())

        fun contains(worldX: Double, worldZ: Double): Boolean =
            DungeonRoomTracker.containsPhysicalCell(normalizedCells, worldX, worldZ)

        internal fun containsCell(cell: CellKey?): Boolean = cell != null && normalizedCells.contains(cell)

        companion object {
            @JvmStatic
            fun of(@Suppress("UNUSED_PARAMETER") footprintKey: String?, cells: List<CellKey?>?): MapRoomFootprint {
                val normalized = DungeonRoomTracker.normalizeCells(cells)
                return MapRoomFootprint(DungeonRoomTracker.footprintKey(normalized), normalized)
            }
        }
    }

    @Volatile
    private var state = DungeonRoomTracker.TrackerState.empty()

    @JvmStatic
    fun tick(client: Minecraft?, dungeonMobEspEnabled: Boolean) {
        val hasWorld = client?.level != null
        val hasPlayer = client?.player != null
        val active = shouldTrack(DungeonContextTracker.inDungeon(), dungeonMobEspEnabled, hasWorld, hasPlayer)
        if (!active) {
            clear()
            return
        }

        val level: ClientLevel = requireNotNull(client?.level)
        val player = requireNotNull(client?.player)
        val playerCell = playerCell(client)
        val retained = state.footprint
        val playerInOrAtRetained = retained != null && (
            retained.contains(player.x, player.z) || isOnAdjacentDoorway(retained, player.x, player.z)
        )
        val observed = currentMapFootprint(client)
        state = observe(state, true, level, playerCell, playerInOrAtRetained, observed)
    }

    @JvmStatic
    fun shouldTrack(catacombsActive: Boolean, moduleEnabled: Boolean, hasWorld: Boolean, hasPlayer: Boolean) =
        catacombsActive && moduleEnabled && hasWorld && hasPlayer

    /** Builds an observation from calibrated map geometry and its corresponding physical grid cells. */
    @JvmStatic
    fun currentMapFootprint(client: Minecraft?): DungeonRoomTracker.MapRoomFootprint? {
        if (client?.level == null || client.player == null || !DungeonContextTracker.inDungeon()) return null
        val map = DungeonMapRoomDetector.current() ?: return null
        val geometry = map.geometry
        if (!map.hasCurrentCell() || !map.calibrated() || geometry == null
            || geometry.roomType() == DungeonMapGeometry.RoomType.UNKNOWN) return null

        val mapCell = map.currentCell ?: return null
        val physicalCell = playerCell(client) ?: return null
        if (mapCell.componentX != physicalCell.x || mapCell.componentZ != physicalCell.z) return null

        val offsets = geometry.connectedCells()
        if (offsets.isNullOrEmpty()) return null
        val distinctOffsetCount = offsets.stream().distinct().count()
        val cells = ArrayList<DungeonRoomTracker.CellKey>(offsets.size)
        for (offset in offsets) {
            val cell = DungeonRoomTracker.CellKey(mapCell.componentX + offset.x, mapCell.componentZ + offset.z)
            if (insideGrid(cell) && cell !in cells) cells.add(cell)
        }
        cells.sortWith(compareBy<DungeonRoomTracker.CellKey> { it.x }.thenBy { it.z })
        // A partial map shape at the edge of the six-by-six dungeon grid is not a confirmed footprint.
        if (cells.size.toLong() != distinctOffsetCount || cells.isEmpty() || physicalCell !in cells) return null
        return DungeonRoomTracker.MapRoomFootprint.of(null, java.util.List.copyOf(cells))
    }

    @JvmStatic
    fun currentFootprint(): DungeonRoomTracker.MapRoomFootprint? = state.footprint

    @JvmStatic
    fun confirmedPhysicalRoomCells(): List<DungeonRoomTracker.CellKey> =
        currentFootprint()?.cells() ?: emptyList()

    @JvmStatic
    fun diagnostics(): String {
        val current = state
        val footprint = current.footprint
        return "tracking=${current.world != null}, footprint=" +
            (if (footprint == null) "unconfirmed" else "${footprint.cells().size} physical cell(s)")
    }

    @JvmStatic
    fun clear() {
        state = DungeonRoomTracker.TrackerState.empty()
    }

    @JvmStatic
    @JvmName("observe")
    internal fun observe(
        previous: DungeonRoomTracker.TrackerState?,
        active: Boolean,
        world: Any?,
        playerCell: DungeonRoomTracker.CellKey?,
        observed: DungeonRoomTracker.MapRoomFootprint?,
    ): DungeonRoomTracker.TrackerState =
        observe(previous, active, world, playerCell, false, observed)

    /**
     * Seam- and doorway-aware state update: retains the full multi-cell room footprint while the
     * player walks across internal room seams or stands in an adjacent doorway seam, and expands
     * cleanly if a strictly larger superset shape for the same room arrives from the map.
     */
    @JvmStatic
    @JvmName("observe")
    internal fun observe(
        previous: DungeonRoomTracker.TrackerState?,
        active: Boolean,
        world: Any?,
        playerCell: DungeonRoomTracker.CellKey?,
        playerInOrAtRetainedRoom: Boolean,
        observed: DungeonRoomTracker.MapRoomFootprint?,
    ): DungeonRoomTracker.TrackerState {
        if (!active || world == null) return DungeonRoomTracker.TrackerState.empty()
        val validObservation = if (confirmsPlayerCell(observed, playerCell)) observed else null
        if (previous == null || previous.world !== world) {
            return DungeonRoomTracker.TrackerState(world, validObservation)
        }

        val retained = previous.footprint
        if (retained == null) return DungeonRoomTracker.TrackerState(world, validObservation)
        val insideRetainedCell = playerCell != null && retained.containsCell(playerCell)
        val stayingInRoom = insideRetainedCell || (playerCell == null && playerInOrAtRetainedRoom)
        if (!stayingInRoom) {
            // The player has stepped into a cell outside the retained room. Adopt the new room if known.
            return DungeonRoomTracker.TrackerState(world, validObservation)
        }
        if (validObservation != null && isStrictSuperset(validObservation, retained)) {
            // A partial 1-cell read finished expanding into the full multi-cell room shape.
            return DungeonRoomTracker.TrackerState(world, validObservation)
        }
        if (validObservation == null || !sameCells(retained, validObservation)) {
            // Keep the confirmed shape during transient map loss or seam/doorway crossings.
            return DungeonRoomTracker.TrackerState(world, retained)
        }
        return DungeonRoomTracker.TrackerState(world, validObservation)
    }

    @JvmStatic
    fun normalizeCells(cells: List<DungeonRoomTracker.CellKey?>?): List<DungeonRoomTracker.CellKey> {
        val normalized = (cells ?: emptyList()).filterNotNull().filter(::insideGrid)
            .distinct().sortedWith(compareBy<DungeonRoomTracker.CellKey> { it.x }.thenBy { it.z })
        return java.util.List.copyOf(normalized)
    }

    @JvmStatic
    fun footprintKey(cells: List<DungeonRoomTracker.CellKey>): String =
        if (cells.isEmpty()) "" else "cells:" + cells.joinToString(";") { "${it.x},${it.z}" }

    @JvmStatic
    fun containsPhysicalCell(cells: List<DungeonRoomTracker.CellKey>?, worldX: Double, worldZ: Double): Boolean {
        if (cells.isNullOrEmpty() || !worldX.isFinite() || !worldZ.isFinite()
            || worldX < Int.MIN_VALUE || worldX > Int.MAX_VALUE
            || worldZ < Int.MIN_VALUE || worldZ > Int.MAX_VALUE) return false
        return DungeonGridRules.containsRoomBlock(
            { cx, cz -> CellKey(cx, cz) in cells },
            floor(worldX).toInt(),
            floor(worldZ).toInt(),
        )
    }

    /** True when the player stands on a 1-block doorway seam immediately bordering [footprint]. */
    @JvmStatic
    fun isOnAdjacentDoorway(footprint: MapRoomFootprint?, position: BlockPos?): Boolean =
        footprint != null && position != null && isOnAdjacentDoorway(footprint, position.x.toDouble(), position.z.toDouble())

    @JvmStatic
    fun isOnAdjacentDoorway(footprint: MapRoomFootprint?, worldX: Double, worldZ: Double): Boolean {
        if (footprint == null || footprint.cells().isEmpty() || !worldX.isFinite() || !worldZ.isFinite()
            || worldX < Int.MIN_VALUE || worldX > Int.MAX_VALUE
            || worldZ < Int.MIN_VALUE || worldZ > Int.MAX_VALUE) return false
        val cells = footprint.cells()
        return DungeonGridRules.isOnRoomDoorwaySeam(
            { cx, cz -> CellKey(cx, cz) in cells },
            floor(worldX).toInt(),
            floor(worldZ).toInt(),
        )
    }

    private fun isStrictSuperset(
        candidate: MapRoomFootprint,
        retained: MapRoomFootprint,
    ): Boolean = candidate.cells().size > retained.cells().size && candidate.cells().containsAll(retained.cells())

    private fun confirmsPlayerCell(
        footprint: DungeonRoomTracker.MapRoomFootprint?,
        playerCell: DungeonRoomTracker.CellKey?,
    ) = footprint != null && playerCell != null && footprint.containsCell(playerCell)

    private fun sameCells(
        first: DungeonRoomTracker.MapRoomFootprint?,
        second: DungeonRoomTracker.MapRoomFootprint?,
    ) = first != null && second != null && first.cells() == second.cells()

    private fun playerCell(client: Minecraft?): DungeonRoomTracker.CellKey? {
        val player = client?.player ?: return null
        val position = player.blockPosition()
        val cell = DungeonGridRules.cellAt(position.x, position.z) ?: return null
        return DungeonRoomTracker.CellKey(cell.componentX, cell.componentZ)
    }

    private fun insideGrid(cell: DungeonRoomTracker.CellKey?): Boolean =
        cell != null && cell.x in 0 until 6 && cell.z in 0 until 6
}
