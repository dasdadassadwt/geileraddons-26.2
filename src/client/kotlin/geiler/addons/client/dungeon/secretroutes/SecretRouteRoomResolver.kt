package geiler.addons.client.dungeon.secretroutes

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGridRules
import geiler.addons.client.dungeon.DungeonRoomOrientationDetector
import geiler.addons.client.dungeon.DungeonRoomOrientationRules
import geiler.addons.client.dungeon.helpers.DungeonMapCoreScanner
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import java.util.ArrayDeque
import kotlin.math.floor

/**
 * Resolves the player's current dungeon room and orientation (or F7/M7 boss predev bounds)
 * using GeilerAddons' shared [DungeonContextTracker], [DungeonMapCoreScanner], and
 * [DungeonRoomOrientationDetector] without ever requesting unloaded chunks.
 */
class SecretRouteRoomResolver {
    data class ResolvedRoom(
        val odinName: String,
        val srmName: String,
        val shape: String,
        val cells: List<DungeonGridRules.Cell>,
        val orientation: DungeonRoomOrientationRules.Candidate?,
        val isBossPredev: Boolean,
    ) {
        fun containsCell(componentX: Int, componentZ: Int): Boolean =
            cells.any { it.componentX == componentX && it.componentZ == componentZ }

        fun containsBlock(blockX: Int, blockZ: Int): Boolean =
            SecretRouteRoomResolver.containsBlock(cells, blockX, blockZ)

        fun toWorld(relative: SecretRouteCatalog.Vec3i): BlockPos {
            if (isBossPredev || orientation == null) return BlockPos(relative.x, relative.y, relative.z)
            val pos = DungeonRoomOrientationRules.toWorld(orientation, relative.x, relative.y, relative.z)
                ?: return BlockPos(relative.x, relative.y, relative.z)
            return BlockPos(pos.x, pos.y, pos.z)
        }

        fun toWorldDouble(rx: Double, ry: Double, rz: Double): DoubleArray {
            if (isBossPredev || orientation == null) return doubleArrayOf(rx, ry, rz)
            return DungeonRoomOrientationRules.toWorldDouble(orientation, rx, ry, rz)
                ?: doubleArrayOf(rx, ry, rz)
        }

        fun toRelative(worldPos: BlockPos): SecretRouteCatalog.Vec3i {
            if (isBossPredev || orientation == null) return SecretRouteCatalog.Vec3i(worldPos.x, worldPos.y, worldPos.z)
            val pos = DungeonRoomOrientationRules.toRelative(orientation, worldPos.x, worldPos.y, worldPos.z)
                ?: return SecretRouteCatalog.Vec3i(worldPos.x, worldPos.y, worldPos.z)
            return SecretRouteCatalog.Vec3i(pos.x, pos.y, pos.z)
        }

        fun toRelativeDouble(wx: Double, wy: Double, wz: Double): DoubleArray {
            if (isBossPredev || orientation == null) return doubleArrayOf(wx, wy, wz)
            return DungeonRoomOrientationRules.toRelativeDouble(orientation, wx, wy, wz)
                ?: doubleArrayOf(wx, wy, wz)
        }

        fun relativeToActualYaw(yaw: Float): Float =
            if (isBossPredev || orientation == null) yaw else DungeonRoomOrientationRules.relativeToActualYaw(yaw, orientation.rotation)

        fun actualToRelativeYaw(yaw: Float): Float =
            if (isBossPredev || orientation == null) yaw else DungeonRoomOrientationRules.actualToRelativeYaw(yaw, orientation.rotation)
    }

    data class UpdateResult(
        val activeRoom: ResolvedRoom?,
        val playerInRoom: Boolean,
        val enteredNewRoom: Boolean,
        val leftCurrentRoom: Boolean,
    )

    private val coreScanner = DungeonMapCoreScanner.SHARED
    private val passedRooms = ArrayList<ResolvedRoom>()
    private var lastLevel: ClientLevel? = null
    private var currentRoom: ResolvedRoom? = null
    private var playerInCurrentRoom = false
    private var visualGraceDeadlineNanos = -1L
    private var scanCellKey = -1
    private var nextScanAttemptNanos = 0L
    private var predevWindowClosed = false

    fun currentRoom(): ResolvedRoom? = currentRoom
    fun isPlayerInCurrentRoom(): Boolean = playerInCurrentRoom
    fun onChatMessage(plainTrimmed: String) {
        if (!predevWindowClosed && (plainTrimmed == STORM_END_MESSAGE || plainTrimmed == GOLDOR_START_MESSAGE)) {
            predevWindowClosed = true
        }
    }

    fun reset() {
        lastLevel = null
        currentRoom = null
        playerInCurrentRoom = false
        visualGraceDeadlineNanos = -1L
        scanCellKey = -1
        nextScanAttemptNanos = 0L
        predevWindowClosed = false
        passedRooms.clear()
        coreScanner.resetWorld()
    }

    fun shouldShowPredev(pdRoutesEnabled: Boolean, pdHideAfterPhase2: Boolean): Boolean =
        pdRoutesEnabled && (!pdHideAfterPhase2 || !predevWindowClosed)

    fun tick(
        client: Minecraft,
        pdRoutesEnabled: Boolean,
        pdHideAfterPhase2: Boolean,
        nowNanos: Long = System.nanoTime(),
    ): UpdateResult {
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            val hadRoom = currentRoom != null
            reset()
            return UpdateResult(null, false, false, hadRoom)
        }
        if (level !== lastLevel) {
            val hadRoom = currentRoom != null
            reset()
            lastLevel = level
            return UpdateResult(null, false, false, hadRoom)
        }
        if (!DungeonContextTracker.inDungeon()) {
            val hadRoom = currentRoom != null
            clearActiveRoom()
            passedRooms.clear()
            predevWindowClosed = false
            return UpdateResult(null, false, false, hadRoom)
        }

        val playerX = floor(player.x).toInt()
        val playerZ = floor(player.z).toInt()
        val floor = DungeonContextTracker.currentFloor()

        // F7 / M7 Boss Predev region
        if (isF7Floor(floor) && isInBossBounds(playerX, playerZ)) {
            if (shouldShowPredev(pdRoutesEnabled, pdHideAfterPhase2)) {
                val existing = currentRoom
                if (existing == null || !existing.isBossPredev) {
                    val bossRoom = ResolvedRoom(
                        odinName = "F7 Boss",
                        srmName = SecretRouteCatalog.F7_BOSS_ROOM,
                        shape = "boss",
                        cells = emptyList(),
                        orientation = null,
                        isBossPredev = true,
                    )
                    currentRoom = bossRoom
                    playerInCurrentRoom = true
                    clearTransitionState()
                    return UpdateResult(bossRoom, true, true, existing != null)
                }
                playerInCurrentRoom = true
                return UpdateResult(existing, true, false, false)
            } else {
                val hadBoss = currentRoom?.isBossPredev == true
                if (hadBoss) clearActiveRoom()
                playerInCurrentRoom = false
                return UpdateResult(currentRoom, false, false, hadBoss)
            }
        }

        // Left boss predev bounds -> clear boss room
        if (currentRoom?.isBossPredev == true) {
            clearActiveRoom()
            return UpdateResult(null, false, false, true)
        }

        val existing = currentRoom
        if (existing != null && existing.containsBlock(playerX, playerZ)) {
            playerInCurrentRoom = true
            clearTransitionState()
            return UpdateResult(existing, true, false, false)
        }

        val cell = DungeonGridRules.cellAt(playerX, playerZ)
        if (cell == null) {
            for (visited in passedRooms) {
                if (visited.containsBlock(playerX, playerZ)) {
                    currentRoom = visited
                    playerInCurrentRoom = true
                    clearTransitionState()
                    return UpdateResult(visited, true, true, existing != null)
                }
            }
            return handleOutsideRoom(nowNanos)
        }

        // Player stepped out of currentRoom: start 1s visual grace window while scanning the new cell
        var leftNow = false
        if (existing != null && visualGraceDeadlineNanos < 0L) {
            visualGraceDeadlineNanos = nowNanos + ROOM_VISUAL_GRACE_NANOS
            playerInCurrentRoom = false
            leftNow = true
        }

        val cellKey = cell.componentX + cell.componentZ * 6
        if (scanCellKey != cellKey) {
            scanCellKey = cellKey
            nextScanAttemptNanos = 0L
        }

        // Fast path: check already-visited rooms in this dungeon run
        for (visited in passedRooms) {
            if (visited.containsCell(cell.componentX, cell.componentZ)) {
                currentRoom = visited
                playerInCurrentRoom = true
                clearTransitionState()
                return UpdateResult(visited, true, true, false)
            }
        }

        // Non-creating loaded-chunk scan (throttled every 250ms per cell until resolved)
        if (nowNanos >= nextScanAttemptNanos) {
            val scanned = scanRoomAt(client, cell)
            if (scanned != null) {
                if (passedRooms.none { it.odinName == scanned.odinName && it.cells == scanned.cells }) {
                    passedRooms.add(scanned)
                }
                currentRoom = scanned
                playerInCurrentRoom = true
                clearTransitionState()
                return UpdateResult(scanned, true, true, false)
            }
            nextScanAttemptNanos = nowNanos + ROOM_SCAN_RETRY_NANOS
        }

        if (currentRoom != null && visualGraceDeadlineNanos >= 0L && nowNanos >= visualGraceDeadlineNanos) {
            clearActiveRoom()
            return UpdateResult(null, false, false, true)
        }

        return UpdateResult(currentRoom, false, false, leftNow)
    }

    private fun handleOutsideRoom(nowNanos: Long): UpdateResult {
        val existing = currentRoom ?: return UpdateResult(null, false, false, false)
        var leftNow = false
        if (visualGraceDeadlineNanos < 0L) {
            visualGraceDeadlineNanos = nowNanos + ROOM_VISUAL_GRACE_NANOS
            playerInCurrentRoom = false
            leftNow = true
        }
        if (nowNanos >= visualGraceDeadlineNanos) {
            clearActiveRoom()
            return UpdateResult(null, false, false, true)
        }
        return UpdateResult(existing, false, false, leftNow)
    }

    private fun scanRoomAt(client: Minecraft, startCell: DungeonGridRules.Cell): ResolvedRoom? {
        val core = coreScanner.roomCoreAt(client, startCell) ?: return null
        val data = core.data ?: return null
        if (core.highestBlock <= 0) return null
        val cells = collectConnectedCells(client, startCell, data.name())
        val orientation = DungeonRoomOrientationDetector.resolve(
            client, cells, data.shape(), data.type(), core.highestBlock,
        ) ?: return null
        val srmName = SecretRouteCatalog.srmRoomName(data.name()) ?: data.name()
        return ResolvedRoom(data.name(), srmName, data.shape(), cells, orientation, false)
    }

    private fun collectConnectedCells(
        client: Minecraft,
        start: DungeonGridRules.Cell,
        roomName: String,
    ): List<DungeonGridRules.Cell> {
        val result = ArrayList<DungeonGridRules.Cell>(4)
        val visited = HashSet<Int>()
        val queue = ArrayDeque<DungeonGridRules.Cell>()
        queue.add(start)
        visited.add(start.componentX + start.componentZ * 6)
        while (queue.isNotEmpty() && result.size < 4) {
            val cell = queue.removeFirst()
            val core = coreScanner.roomCoreAt(client, cell) ?: continue
            if (core.data?.name() != roomName) continue
            result.add(cell)
            val offsets = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
            for (d in offsets) {
                val nx = cell.componentX + d[0]
                val nz = cell.componentZ + d[1]
                if (nx !in 0..5 || nz !in 0..5) continue
                val key = nx + nz * 6
                if (!visited.add(key)) continue
                val neighbor = DungeonGridRules.cellAtOrigin(
                    DungeonGridRules.GRID_MIN + nx * DungeonGridRules.CELL_STRIDE,
                    DungeonGridRules.GRID_MIN + nz * DungeonGridRules.CELL_STRIDE,
                ) ?: continue
                queue.addLast(neighbor)
            }
        }
        return result
    }

    private fun clearActiveRoom() {
        currentRoom = null
        playerInCurrentRoom = false
        clearTransitionState()
    }

    private fun clearTransitionState() {
        visualGraceDeadlineNanos = -1L
        scanCellKey = -1
        nextScanAttemptNanos = 0L
    }

    companion object {
        const val BOSS_MIN_X = -7
        const val BOSS_MAX_X = 134
        const val BOSS_MIN_Z = -7
        const val BOSS_MAX_Z = 147
        const val ROOM_VISUAL_GRACE_NANOS = 1_000_000_000L
        const val ROOM_SCAN_RETRY_NANOS = 250_000_000L
        const val STORM_END_MESSAGE = "[BOSS] Storm: I should have known that I stood no chance."
        const val GOLDOR_START_MESSAGE = "[BOSS] Goldor: Who dares trespass into my domain?"

        @JvmStatic
        fun isF7Floor(floor: DungeonFloor?): Boolean = floor == DungeonFloor.F7 || floor == DungeonFloor.M7

        /** In the boss phase every route but the boss (F7/M7 predev) one is hidden. */
        @JvmStatic
        fun hiddenInBoss(bossPhase: Boolean, isBossPredev: Boolean): Boolean = bossPhase && !isBossPredev

        @JvmStatic
        fun isInBossBounds(x: Int, z: Int): Boolean =
            x in BOSS_MIN_X..BOSS_MAX_X && z in BOSS_MIN_Z..BOSS_MAX_Z

        /**
         * Returns true when world block `(blockX, blockZ)` lies inside any cell of [cells] OR on an
         * internal 1-block grid seam (`localX == 31` / `localZ == 31`) connecting adjacent cells of
         * the same multi-cell room (including a 2x2 center or L-shape inner corner). Exterior seams
         * and doorways between different rooms return false.
         */
        @JvmStatic
        fun containsBlock(cells: List<DungeonGridRules.Cell>, blockX: Int, blockZ: Int): Boolean {
            if (cells.isEmpty()) return false
            if (blockX < DungeonGridRules.GRID_MIN || blockX > DungeonGridRules.GRID_MAX ||
                blockZ < DungeonGridRules.GRID_MIN || blockZ > DungeonGridRules.GRID_MAX
            ) return false
            val cx = Math.floorDiv(blockX - DungeonGridRules.GRID_MIN, DungeonGridRules.CELL_STRIDE)
            val cz = Math.floorDiv(blockZ - DungeonGridRules.GRID_MIN, DungeonGridRules.CELL_STRIDE)
            if (cx !in 0..5 || cz !in 0..5) return false
            val localX = blockX - (DungeonGridRules.GRID_MIN + cx * DungeonGridRules.CELL_STRIDE)
            val localZ = blockZ - (DungeonGridRules.GRID_MIN + cz * DungeonGridRules.CELL_STRIDE)
            fun has(x: Int, z: Int): Boolean = cells.any { it.componentX == x && it.componentZ == z }
            val onXSeam = localX >= DungeonGridRules.ROOM_SIZE
            val onZSeam = localZ >= DungeonGridRules.ROOM_SIZE
            return when {
                !onXSeam && !onZSeam -> has(cx, cz)
                onXSeam && !onZSeam -> has(cx, cz) && has(cx + 1, cz)
                !onXSeam && onZSeam -> has(cx, cz) && has(cx, cz + 1)
                else -> {
                    var count = 0
                    if (has(cx, cz)) count++
                    if (has(cx + 1, cz)) count++
                    if (has(cx, cz + 1)) count++
                    if (has(cx + 1, cz + 1)) count++
                    count >= 3
                }
            }
        }
    }
}
