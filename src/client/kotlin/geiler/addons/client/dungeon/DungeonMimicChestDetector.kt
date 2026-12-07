package geiler.addons.client.dungeon

import geiler.addons.client.dungeon.helpers.DungeonMapCoreScanner
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.function.Predicate
import java.util.function.Supplier

/** Strict Mimic candidate detector: known room secret coordinate, trapped chest, and pre-blood Clear. */
class DungeonMimicChestDetector private constructor() {
    /** Bounded per-(level, roomCellKey) chest cache that re-resolves orientation only on room change or every 20 ticks. */
    class RoomCache<P : Any> @JvmOverloads constructor(capacity: Int = MAX_CACHED_ROOMS) {
        private data class Entry<P : Any>(
            val roomCellKey: String,
            val roomName: String,
            val positions: List<P>,
            val lastResolvedTick: Long,
        )

        private val maxEntries = maxOf(1, capacity)
        private var activeLevel: Any? = null
        private var lastRoomCellKey: String? = null
        private var tickCounter = 0L
        private val entries = LinkedHashMap<String, Entry<P>>()

        fun clear() {
            entries.clear()
            activeLevel = null
            lastRoomCellKey = null
            tickCounter = 0L
        }

        fun size(): Int = entries.size

        fun currentLevel(): Any? = activeLevel

        fun resolve(
            level: Any?,
            roomCellKey: String?,
            roomName: String?,
            fullResolver: Supplier<List<P>?>,
            liveChecker: Predicate<P>,
        ): List<P> {
            if (level == null || roomCellKey == null || roomName == null) return emptyList()
            if (activeLevel !== level) {
                clear()
                activeLevel = level
            }
            tickCounter++
            val roomChanged = roomCellKey != lastRoomCellKey
            lastRoomCellKey = roomCellKey
            val cached = entries[roomCellKey]
            val ticksSince = if (cached != null) tickCounter - cached.lastResolvedTick else Long.MAX_VALUE
            if (shouldResolveOrientation(cached != null, roomChanged, cached?.roomName == roomName, ticksSince)) {
                val resolved = fullResolver.get()
                if (resolved == null) {
                    entries.remove(roomCellKey)
                    return emptyList()
                }
                val snapshot = if (resolved.isEmpty()) emptyList() else java.util.List.copyOf(resolved)
                if (!entries.containsKey(roomCellKey) && entries.size >= maxEntries) {
                    val oldest = entries.keys.iterator()
                    if (oldest.hasNext()) {
                        oldest.next()
                        oldest.remove()
                    }
                }
                entries[roomCellKey] = Entry(roomCellKey, roomName, snapshot, tickCounter)
                return snapshot
            }
            val currentCached = cached ?: return emptyList()
            val verified = verifyLivePositions(currentCached.positions, liveChecker)
            if (verified !== currentCached.positions) {
                entries[roomCellKey] = currentCached.copy(positions = verified)
            }
            return verified
        }
    }

    companion object {
        const val ORIENTATION_REFRESH_TICKS = 20L
        const val MAX_CACHED_ROOMS = 64
        private val CACHE = RoomCache<BlockPos>(MAX_CACHED_ROOMS)

        /** Clears cached room chest positions and the active level reference. */
        @JvmStatic
        fun clear() = CACHE.clear()

        /** Whether full room orientation must be re-resolved on this tick. */
        @JvmStatic
        fun shouldResolveOrientation(
            hasCachedRoom: Boolean,
            roomChanged: Boolean,
            sameRoomName: Boolean,
            ticksSinceResolve: Long,
        ): Boolean = !hasCachedRoom || roomChanged || !sameRoomName ||
            ticksSinceResolve < 0L || ticksSinceResolve >= ORIENTATION_REFRESH_TICKS

        private fun <P : Any> verifyLivePositions(positions: List<P>, liveChecker: Predicate<P>): List<P> {
            if (positions.isEmpty()) return emptyList()
            var allLive = true
            for (pos in positions) {
                if (!liveChecker.test(pos)) {
                    allLive = false
                    break
                }
            }
            if (allLive) return positions
            val filtered = ArrayList<P>(positions.size)
            for (pos in positions) {
                if (liveChecker.test(pos)) filtered.add(pos)
            }
            return if (filtered.isEmpty()) emptyList() else java.util.List.copyOf(filtered)
        }

        /** Performs bounded reads only from the current room's already-loaded chunks on the client thread. */
        @JvmStatic
        fun detect(client: Minecraft?, scanner: DungeonMapCoreScanner?): List<BlockPos> {
            if (client == null || !client.isSameThread()) return emptyList()
            val level = client.level
            if (level == null || client.player == null ||
                scanner == null || !DungeonContextTracker.inDungeon() || !DungeonContextTracker.isClearPhase()
            ) {
                CACHE.clear()
                return emptyList()
            }

            val reading = DungeonMapRoomDetector.current()
            val currentCell = reading?.currentCell
            val footprint = DungeonRoomTracker.currentMapFootprint(client)
            if (currentCell == null || footprint == null || footprint.cells().isEmpty()) {
                if (CACHE.currentLevel() !== level) CACHE.clear()
                return emptyList()
            }

            val core = scanner.roomCoreAt(client, currentCell) ?: return emptyList()
            val room = core.data ?: return emptyList()
            if (core.highestBlock <= 0) return emptyList()

            val catalog = DungeonWaypointCatalog.current()
            if (!catalog.available()) return emptyList()
            val roomChests = catalog.find(room.name(), "chest")
            val roomCellKey = footprint.footprintKey()

            return CACHE.resolve(
                level,
                roomCellKey,
                room.name(),
                Supplier {
                    if (roomChests.isEmpty()) return@Supplier emptyList()
                    val cells = ArrayList<DungeonGridRules.Cell>(footprint.cells().size)
                    for (key in footprint.cells()) {
                        val cell = DungeonGridRules.cellAtOrigin(
                            DungeonGridRules.GRID_MIN + key.x * DungeonGridRules.CELL_STRIDE,
                            DungeonGridRules.GRID_MIN + key.z * DungeonGridRules.CELL_STRIDE,
                        ) ?: return@Supplier null
                        cells.add(cell)
                    }
                    val orientation = DungeonRoomOrientationDetector.resolve(
                        client,
                        cells,
                        room.shape(),
                        room.type(),
                        core.highestBlock,
                    ) ?: return@Supplier null

                    val mimics = ArrayList<BlockPos>()
                    for (chest in roomChests) {
                        val point = DungeonRoomOrientationRules.toWorld(
                            orientation,
                            chest.x,
                            chest.y,
                            chest.z,
                        ) ?: return@Supplier null
                        val position = BlockPos(point.x, point.y, point.z)
                        // A malformed or mismatched coordinate must never escape the exact room footprint.
                        if (!footprint.contains(position) || !level.hasChunkAt(position)) return@Supplier null
                        if (level.getBlockState(position).`is`(Blocks.TRAPPED_CHEST)) {
                            mimics.add(position.immutable())
                        }
                    }
                    mimics
                },
                Predicate { pos ->
                    level.hasChunkAt(pos) && level.getBlockState(pos).`is`(Blocks.TRAPPED_CHEST)
                },
            )
        }
    }
}
