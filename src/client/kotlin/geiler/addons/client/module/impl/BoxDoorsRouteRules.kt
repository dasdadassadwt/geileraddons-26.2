package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.BloodDoorTraceRules.DoorPresence
import geiler.addons.client.dungeon.DungeonDoorTracker.Door
import geiler.addons.client.dungeon.DungeonDoorTracker.DoorIdentity
import geiler.addons.client.dungeon.DungeonDoorTracker.Type
import geiler.addons.client.dungeon.DungeonGridRules
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/**
 * Blood rush route from the key doors alone: every Wither door and the Blood door lie on the way from the Entrance to
 * Blood. The Fairy room's entry door opens when the run starts; joining after that leaves one gap in the chain.
 */
object BoxDoorsRouteRules {
    private const val GRID = 6
    private const val CELLS = GRID * GRID

    /** [doors] run from the Entrance side to Blood; [fairyAt] is how many of them come before the Fairy room. */
    data class Route(val doors: List<Door>, val fairyAt: Int, val ordered: Boolean)

    /** A null [door] means the middle of the Fairy room. */
    data class Target(val door: Door?)

    /** Room id per tile: tiles with the same room name are one room, an unnamed tile stands alone. */
    @JvmStatic
    fun roomIds(names: Map<Int, String>): IntArray {
        val first = HashMap<String, Int>()
        return IntArray(CELLS) { cell -> names[cell]?.let { first.getOrPut(it) { cell } } ?: cell }
    }

    /**
     * Orders the key doors room by room: back from the Blood door, or forward from the green door while the Blood door
     * is not loaded yet. [fairyRoom], [bloodRoom] and [startRoom] (behind the green door) are tiles, -1 when unknown.
     */
    @JvmStatic
    fun order(doors: List<Door>, roomOf: IntArray, fairyRoom: Int, bloodRoom: Int, startRoom: Int): Route {
        // Rescans reorder the tracker's list: sort it, so doors the walk cannot link do not swap places.
        val keyDoors = doors.sortedBy { it.firstCell() * CELLS + it.secondCell() }
        val fairy = if (fairyRoom in 0 until CELLS) roomOf[fairyRoom] else -1
        val blood = keyDoors.firstOrNull { it.type() == Type.BLOOD }
        val remaining = keyDoors.filter { it !== blood }.toMutableList()
        val linked = ArrayList<Door>(keyDoors.size)
        if (blood == null) {
            if (startRoom !in 0 until CELLS) return Route(keyDoors, -1, false)
            val fairyAt = walk(linked, remaining, roomOf, roomOf[startRoom], fairy)
            return Route(linked + remaining, fairyAt, linked.isNotEmpty())
        }
        val bloodId = if (bloodRoom in 0 until CELLS) roomOf[bloodRoom] else -1
        val first = roomOf[blood.firstCell()]
        val second = roomOf[blood.secondCell()]
        val beforeBlood = when {
            first == bloodId -> second
            second == bloodId -> first
            remaining.any { touches(it, roomOf, first) } -> first
            else -> second
        }
        linked.add(blood)
        val afterFairy = walk(linked, remaining, roomOf, beforeBlood, fairy)
        // shortcut: doors the walk cannot link stay first; link them when a run shows such a layout.
        val route = remaining + linked.asReversed()
        return Route(route, if (afterFairy < 0) -1 else route.size - afterFairy, true)
    }

    /** Moves linked doors from [remaining] to [linked]; returns how many were linked on reaching Fairy, or -1. */
    private fun walk(
        linked: MutableList<Door>, remaining: MutableList<Door>, roomOf: IntArray, startRoom: Int, fairy: Int,
    ): Int {
        var room = startRoom
        var atFairy = -1
        while (true) {
            if (room == fairy && atFairy < 0) atFairy = linked.size
            if (remaining.isEmpty()) return atFairy
            var from = room
            var next = remaining.firstOrNull { touches(it, roomOf, room) }
            if (next == null) {
                if (fairy < 0 || (atFairy >= 0 && room != fairy)) return atFairy
                if (room != fairy) {
                    atFairy = linked.size
                    from = fairy
                    next = remaining.firstOrNull { touches(it, roomOf, fairy) }
                }
                if (next == null) {
                    // Neither Fairy door is a key door yet: continue with the door of a room next to the Fairy room.
                    next = remaining.firstOrNull { nextTo(it.firstCell(), roomOf, fairy) || nextTo(it.secondCell(), roomOf, fairy) }
                        ?: return atFairy
                    from = roomOf[if (nextTo(next.firstCell(), roomOf, fairy)) next.firstCell() else next.secondCell()]
                }
            }
            remaining.remove(next)
            linked.add(next)
            room = if (roomOf[next.firstCell()] == from) roomOf[next.secondCell()] else roomOf[next.firstCell()]
        }
    }

    /** Keeps the last confirmed state: an unloaded door tells nothing, and one that reads closed again is closed. */
    @JvmStatic
    fun updateOpened(opened: MutableSet<DoorIdentity>, door: DoorIdentity, presence: DoorPresence) {
        when (presence) {
            DoorPresence.OPEN -> opened.add(door)
            DoorPresence.CLOSED -> opened.remove(door)
            DoorPresence.UNKNOWN -> Unit
        }
    }

    /**
     * The doorway into the Fairy room, which the game opens when the run starts: the Wither door seen there before that,
     * else the one of [doorways] that leads in from the room before it. Null when it is unknown, the Fairy room was
     * visited or a later door is open.
     */
    @JvmStatic
    fun fairyEntry(
        route: Route, doorways: List<Door>, roomOf: IntArray, fairyRoom: Int, startRoom: Int, fairyVisited: Boolean,
        opened: Set<Door>,
    ): Door? {
        if (fairyVisited || fairyRoom !in 0 until CELLS || route.fairyAt < 0 ||
            route.doors.drop(route.fairyAt).any { it in opened }
        ) return null
        val fairy = roomOf[fairyRoom]
        val before = route.doors.getOrNull(route.fairyAt - 1)
        if (before != null && touches(before, roomOf, fairy)) return before
        val previousRooms = if (before != null) listOf(roomOf[before.firstCell()], roomOf[before.secondCell()])
            else if (startRoom in 0 until CELLS) listOf(roomOf[startRoom]) else emptyList()
        return doorways.firstOrNull { door ->
            touches(door, roomOf, fairy) && previousRooms.any { it != fairy && touches(door, roomOf, it) }
        }
    }

    /** Doors still to pass in route order: the unopened ones and, until the Fairy room is entered, its open [entry]. */
    @JvmStatic
    fun pending(route: Route, opened: Set<Door>, entry: Door?): List<Door> {
        val (before, after) = route.doors.withIndex().filter { it.value !in opened && it.value != entry }
            .partition { it.index < route.fairyAt }
        return before.map { it.value } + listOfNotNull(entry) + after.map { it.value }
    }

    /**
     * The [pending] door on the current room; otherwise the Fairy room while it is the next step and its entry is
     * unknown, otherwise the next pending door. Null once Blood is open or nothing known is left.
     */
    @JvmStatic
    fun target(
        route: Route, roomOf: IntArray, currentCell: Int, fairyRoom: Int, fairyVisited: Boolean, pending: List<Door>,
    ): Target? {
        if (route.doors.any { it.type() == Type.BLOOD } && pending.none { it.type() == Type.BLOOD }) return null
        if (currentCell in 0 until CELLS) {
            pending.lastOrNull { touches(it, roomOf, roomOf[currentCell]) }?.let { return Target(it) }
        }
        val fairyAhead = fairyRoom in 0 until CELLS && !fairyVisited &&
            (currentCell !in 0 until CELLS || roomOf[currentCell] != roomOf[fairyRoom])
        if (!route.ordered) return if (fairyAhead) Target(null) else null
        val next = pending.firstOrNull() ?: return if (fairyAhead) Target(null) else null
        return if (fairyAhead && route.doors.indexOf(next) == route.fairyAt) Target(null) else Target(next)
    }

    /** Middle of the Fairy room's tiles at door floor height, or null when its tiles are unknown. */
    @JvmStatic
    fun fairyCenter(cells: List<Int>): Vec3? {
        if (cells.isEmpty()) return null
        val half = DungeonGridRules.ROOM_SIZE / 2.0
        return Vec3(
            cells.sumOf { DungeonGridRules.GRID_MIN + it % GRID * DungeonGridRules.CELL_STRIDE + half } / cells.size,
            DungeonGridRules.SCAN_MIN_Y + 1.0,
            cells.sumOf { DungeonGridRules.GRID_MIN + it / GRID * DungeonGridRules.CELL_STRIDE + half } / cells.size,
        )
    }

    private fun touches(door: Door, roomOf: IntArray, room: Int): Boolean =
        roomOf[door.firstCell()] == room || roomOf[door.secondCell()] == room

    private fun nextTo(cell: Int, roomOf: IntArray, room: Int): Boolean = (0 until CELLS).any {
        roomOf[it] == room && abs(it % GRID - cell % GRID) + abs(it / GRID - cell / GRID) == 1
    }
}
