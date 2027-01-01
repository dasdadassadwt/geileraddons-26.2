package geiler.addons.client.dungeon

import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry.Room
import java.util.ArrayDeque
import java.util.Locale

/**
 * The no-duplicates job split on the map, the same for every player because it uses only the map:
 * Mage, Archer and Healer rush blood together; Mage takes the first room outside blood and then stays in blood.
 * Berserk and Tank clear from the entrance; Archer and Healer leap to the free parts of the map. Work is estimated in
 * seconds (secrets, mobs, puzzle time) and the four clearers get about the same, counting the blood rush for Archer
 * and Healer. Each class's rooms stay in one area; Berserk and Tank share the rooms where their areas meet.
 */
object DungeonAutoSplit {
    /** The four classes that clear rooms (Mage rushes blood). */
    @JvmField
    val CLEARERS = listOf(DungeonClass.BERSERK, DungeonClass.TANK, DungeonClass.ARCHER, DungeonClass.HEALER)

    private class Node(val key: String, val room: Room, val unseen: Boolean = false)

    /** Seconds Archer and Healer spend rushing blood with Mage before they start clearing. */
    const val RUSH_SECONDS = 15

    /** Seconds per room cell (mobs) and per secret. Tuned by the user in tools/auto-split-tuner.html (2026-11-28). */
    const val CELL_SECONDS = 3
    const val SECRET_SECONDS = 2

    /** Per-class pacing in seconds per secret and seconds per room cell (mob clear). */
    data class ClassSpeed(val secretSeconds: Double = SECRET_SECONDS.toDouble(), val clearSeconds: Double = CELL_SECONDS.toDouble())

    /** Configured speeds per clearer class; missing classes fall back to the default pacing. */
    data class ClassSpeeds(val byClass: Map<DungeonClass, ClassSpeed> = emptyMap()) {
        fun of(c: DungeonClass): ClassSpeed = byClass[c] ?: DEFAULT_SPEED

        companion object {
            @JvmField
            val DEFAULT_SPEED = ClassSpeed(SECRET_SECONDS.toDouble(), CELL_SECONDS.toDouble())

            @JvmField
            val DEFAULT = ClassSpeeds(emptyMap())
        }
    }

    /** Puzzle solve times (below) are scaled by this. */
    private const val PUZZLE_SCALE = 0.6

    /** Seconds one extra group of rooms (reached through another class's room) costs in the balance. */
    private const val GAP_PENALTY = 21.0

    /** Seconds a class costs when its rooms are not one cluster (more than one room between two groups). */
    private const val NOT_NEAR_PENALTY = 1000.0

    /** Seconds per grid cell a class's rooms spread across the map (keeps each class in one area). */
    private const val SPREAD_PENALTY = 10.0

    /** Puzzle name part (lower case) to its usual solve time in seconds. */
    private val PUZZLE_SECONDS = listOf(
        "ice fill" to 20, "ice path" to 15, "teleport" to 10, "creeper" to 15, "tic tac" to 10, "water" to 25,
        "boulder" to 20, "weirdos" to 5, "blaze" to 20, "quiz" to 30, "bomb" to 20,
    )

    /** Work in a room in seconds using the default pacing: its secrets, its mobs (per cell), and a puzzle, trap or miniboss. */
    @JvmStatic
    fun weight(room: Room): Int = Math.round(weightFor(room, ClassSpeeds.DEFAULT_SPEED)).toInt()

    /** Work in a room in seconds for a class with [speed]. */
    @JvmStatic
    fun weightFor(room: Room, speed: ClassSpeed): Double {
        val cells = room.footprint().size.coerceAtLeast(1)
        val secrets = when {
            room.maxSecrets() > 0 -> room.maxSecrets()
            // Not identified yet: a typical count, so unknown rooms are not free.
            room.name() == "Unknown" && room.type() in UNNAMED_SECRET_TYPES -> 2 * cells
            else -> 0
        }
        val name = room.name().lowercase(Locale.ROOT)
        val extra = when (room.type()) {
            DungeonMapGeometry.RoomType.PUZZLE ->
                Math.round((PUZZLE_SECONDS.firstOrNull { it.first in name }?.second ?: 15) * PUZZLE_SCALE).toInt()
            DungeonMapGeometry.RoomType.TRAP -> 5
            DungeonMapGeometry.RoomType.MINIBOSS, DungeonMapGeometry.RoomType.CHAMPION -> 3
            else -> 0
        }
        return secrets * speed.secretSeconds.coerceAtLeast(0.1) + cells * speed.clearSeconds.coerceAtLeast(0.1) + extra
    }

    /** True when a room is already cleared on the map (green check, or white check on a 0-secret / miniboss / blood room). */
    @JvmStatic
    fun isRoomCleared(room: Room): Boolean {
        val mark = room.checkmark() ?: return false
        if (mark.equals("GREEN", ignoreCase = true)) return true
        if (mark.equals("WHITE", ignoreCase = true)) {
            return room.maxSecrets() <= 0 ||
                room.type() == DungeonMapGeometry.RoomType.MINIBOSS ||
                room.type() == DungeonMapGeometry.RoomType.BLOOD ||
                room.type() == DungeonMapGeometry.RoomType.PUZZLE ||
                room.type() == DungeonMapGeometry.RoomType.TRAP
        }
        return false
    }

    private val UNNAMED_SECRET_TYPES = setOf(
        DungeonMapGeometry.RoomType.ROOM, DungeonMapGeometry.RoomType.RARE, DungeonMapGeometry.RoomType.UNKNOWN,
    )

    /**
     * Seconds of work per class for a [split] of [rooms]: a room shared by several classes is split evenly between
     * them, and Archer and Healer add the blood rush.
     */
    @JvmStatic
    @JvmOverloads
    fun loads(
        split: Map<String, Set<DungeonClass>>,
        rooms: List<Room>,
        speeds: ClassSpeeds = ClassSpeeds.DEFAULT,
    ): Map<DungeonClass, Double> {
        val out = java.util.EnumMap<DungeonClass, Double>(DungeonClass::class.java)
        for (c in CLEARERS) out[c] = 0.0
        out[DungeonClass.ARCHER] = RUSH_SECONDS.toDouble()
        out[DungeonClass.HEALER] = RUSH_SECONDS.toDouble()
        for (room in rooms) {
            val owners = split[key(room)] ?: continue
            for (c in owners) if (c in CLEARERS) out.merge(c, weightFor(room, speeds.of(c)) / owners.size, Double::plus)
        }
        return out
    }

    /**
     * Room key to the classes that do it; empty until the entrance is on the map. [pinned] maps a cell ("x,z") to the
     * owners an earlier split gave it; those rooms keep them, so opening more of the map only adds rooms around the
     * split instead of redrawing it. [gridWidth] and [gridHeight] (0 when unknown) give the dungeon size: every grid
     * cell no known room covers is a room nobody has seen yet ("unseen:x,z"); those count as typical rooms, and before
     * blood is found the unseen cell farthest from the entrance is taken as blood. Without a grid size the known room
     * farthest from the entrance stands in for blood. [speeds] lets each clearer class specify its seconds per secret
     * and per room cell so faster classes take more work.
     */
    @JvmStatic
    @JvmOverloads
    fun split(
        rooms: List<Room>,
        pinned: Map<String, Set<DungeonClass>> = emptyMap(),
        gridWidth: Int = 0,
        gridHeight: Int = 0,
        speeds: ClassSpeeds = ClassSpeeds.DEFAULT,
    ): Map<String, Set<DungeonClass>> {
        val known = rooms.map { Node(key(it), it) }.distinctBy { it.key }
        val nodes = (known + unseenNodes(known, gridWidth, gridHeight)).sortedBy { it.key }
        val byKey = nodes.associateBy { it.key }
        val entrance = nodes.firstOrNull { it.room.type() == DungeonMapGeometry.RoomType.ENTRANCE } ?: return emptyMap()
        val adj = adjacency(nodes)
        val fromEntrance = distances(entrance.key, adj)
        val blood = nodes.firstOrNull { it.room.type() == DungeonMapGeometry.RoomType.BLOOD } ?: run {
            // Blood is far from the entrance: an unseen cell when the grid is known, else the farthest known room.
            val unseen = nodes.filter { it.unseen && it.key in fromEntrance }
            (unseen.ifEmpty { nodes.filter { it.key != entrance.key && it.key in fromEntrance } })
                .maxWithOrNull(compareBy<Node> { fromEntrance.getValue(it.key) }.thenByDescending { it.key })
        } ?: return emptyMap()
        fun pinOf(key: String): Set<DungeonClass>? =
            byKey[key]?.room?.footprint()?.firstNotNullOfOrNull { pinned["${it.x()},${it.z()}"] }

        val out = LinkedHashMap<String, Set<DungeonClass>>()
        out[blood.key] = setOf(DungeonClass.MAGE)
        val nearBlood = adj[blood.key].orEmpty().filter { it != entrance.key }
        val mageRoom = nearBlood.firstOrNull { pinOf(it) == setOf(DungeonClass.MAGE) }
            ?: nearBlood.minWithOrNull(compareBy<String> { fromEntrance[it] ?: Int.MAX_VALUE }.thenBy { it })
        if (mageRoom != null) out[mageRoom] = setOf(DungeonClass.MAGE)
        // Rooms everyone walks through once blood is rushed.
        val shared = setOfNotNull(entrance.key, blood.key, mageRoom)
        // Rooms a door reaches from the entrance; the rest is nobody's job yet.
        val rest = nodes.map { it.key }.filter { it !in shared && it in fromEntrance }

        val weights = nodes.associate { it.key to weight(it.room) }
        val weightsByClass = CLEARERS.associateWith { c ->
            val s = speeds.of(c)
            nodes.associate { it.key to weightFor(it.room, s) }
        }
        val owner = HashMap<String, DungeonClass>()
        val locked = HashSet<String>()
        // Rooms Berserk and Tank share where their areas meet (each counts half); [owner] keeps one of them.
        val stacked = HashSet<String>()
        fun walksIn(c: DungeonClass) = c == DungeonClass.BERSERK || c == DungeonClass.TANK
        fun load(c: DungeonClass): Double {
            val cw = weightsByClass.getValue(c)
            var sum = if (walksIn(c)) 0.0 else RUSH_SECONDS.toDouble()
            for ((k, o) in owner) {
                val w = cw.getValue(k)
                if (k in stacked) {
                    if (walksIn(c)) sum += w / 2
                } else if (o == c) {
                    sum += w
                }
            }
            return sum
        }
        fun partner(c: DungeonClass) = when (c) {
            DungeonClass.BERSERK -> DungeonClass.TANK
            DungeonClass.TANK -> DungeonClass.BERSERK
            else -> c
        }
        fun roomsOf(c: DungeonClass): Set<String> =
            owner.filter { (k, o) -> o == c || k in stacked && walksIn(c) }.keys

        for (k in rest) {
            val pin = pinOf(k) ?: continue
            val c = if (DungeonClass.BERSERK in pin && DungeonClass.TANK in pin) {
                stacked.add(k)
                DungeonClass.TANK
            } else {
                pin.singleOrNull()?.takeIf { it in CLEARERS } ?: continue
            }
            owner[k] = c
            locked.add(k)
        }

        // Starts: Berserk and Tank walk in from the entrance. Archer and Healer leap, so they start in the free part of
        // the map: Archer at the room farthest from the entrance, Healer at the room farthest from the entrance and Archer.
        fun pinnedStart(c: DungeonClass) = owner.entries.filter { it.value == c }.map { it.key }.minOrNull()
        val archerStart = pinnedStart(DungeonClass.ARCHER)
            ?: rest.filter { it !in owner }.maxWithOrNull(compareBy<String> { fromEntrance.getValue(it) }.thenBy { it })
        val fromArcher = archerStart?.let { distances(it, adj) }.orEmpty()
        val healerStart = pinnedStart(DungeonClass.HEALER)
            ?: rest.filter { it !in owner && it != archerStart }.maxWithOrNull(compareBy<String> {
                minOf(fromEntrance.getValue(it), fromArcher[it] ?: Int.MAX_VALUE)
            }.thenBy { it })
        val anchors = mapOf(
            DungeonClass.BERSERK to listOf(entrance.key), DungeonClass.TANK to listOf(entrance.key),
            DungeonClass.ARCHER to listOfNotNull(archerStart), DungeonClass.HEALER to listOfNotNull(healerStart),
        )
        val dist = mapOf(
            DungeonClass.BERSERK to fromEntrance, DungeonClass.TANK to fromEntrance,
            DungeonClass.ARCHER to fromArcher, DungeonClass.HEALER to healerStart?.let { distances(it, adj) }.orEmpty(),
        )

        // Pieces of [c]: groups of its rooms joined by doors between them or through its start.
        fun pieces(c: DungeonClass): Int {
            val own = roomsOf(c)
            val start = anchors.getValue(c)
            val seen = HashSet<String>()
            var count = 0
            for (r in own.sorted()) {
                if (r in seen) continue
                count++
                val queue = ArrayDeque(listOf(r))
                seen.add(r)
                while (queue.isNotEmpty()) {
                    for (next in adj[queue.poll()].orEmpty()) {
                        if ((next in own || next in start) && seen.add(next)) queue.add(next)
                    }
                }
            }
            return count
        }
        // Rooms of [c] outside its main cluster (the one with its start, else the largest). A cluster joins rooms next
        // door to or one room away from each other (easy to walk to, not necessarily touching).
        fun far(c: DungeonClass): Int {
            val own = roomsOf(c)
            if (own.isEmpty()) return 0
            // Shared rooms (entrance, blood, Mage room) join clusters: everyone walks through them.
            val cluster = own + anchors.getValue(c) + shared
            var best = 0
            val done = HashSet<String>()
            for (seed in anchors.getValue(c).filter { it in cluster } + own.sorted()) {
                if (seed in done) continue
                val seen = hashSetOf(seed)
                val queue = ArrayDeque(seen)
                while (queue.isNotEmpty()) {
                    for (n in adj[queue.poll()].orEmpty()) {
                        if (n in cluster && seen.add(n)) queue.add(n)
                        for (m in adj[n].orEmpty()) if (m in cluster && seen.add(m)) queue.add(m)
                    }
                }
                done.addAll(seen)
                val size = seen.count { it in own }
                // The start's cluster is the main one when it holds rooms.
                if (seed in anchors.getValue(c) && size > 0) return own.size - size
                best = maxOf(best, size)
            }
            return own.size - best
        }
        // Near: the rooms of [c] (with its start) form one cluster.
        fun near(c: DungeonClass): Boolean = far(c) == 0
        val cellsOf = nodes.associate { n -> n.key to n.room.footprint().map { it.x() to it.z() } }
        // How far the rooms of [c] spread on the grid (largest walking distance in cells between two of them).
        fun spread(c: DungeonClass): Int {
            val cells = roomsOf(c).flatMap { cellsOf.getValue(it) }
            if (cells.isEmpty()) return 0
            val sum = cells.map { it.first + it.second }
            val diff = cells.map { it.first - it.second }
            return maxOf(sum.max() - sum.min(), diff.max() - diff.min())
        }
        // A class takes a room next to its rooms, its start, or a room everyone walks through; Berserk and Tank also
        // next to each other's rooms (they walk in together).
        fun touches(c: DungeonClass, key: String): Boolean {
            if (key in anchors.getValue(c)) return true
            return adj[key].orEmpty().any {
                owner[it] == c || it in shared || it in anchors.getValue(c) || walksIn(c) && owner[it] == partner(c)
            }
        }

        // 1. Grow: the class with the least work so far takes the nearest open room next to its rooms or its start.
        val open = rest.filter { it !in owner }.toSortedSet()
        while (open.isNotEmpty()) {
            val pick = CLEARERS.sortedWith(compareBy<DungeonClass> { load(it) }.thenBy { it.ordinal })
                .firstNotNullOfOrNull { c ->
                    open.filter { touches(c, it) }
                        .sortedWith(compareBy<String> { dist.getValue(c)[it] ?: Int.MAX_VALUE }.thenBy { it })
                        .firstOrNull { k ->
                            // Only a room that keeps the class's rooms one cluster.
                            owner[k] = c
                            val ok = near(c)
                            owner.remove(k)
                            ok
                        }
                        ?.let { c to it }
                } ?: break
            owner[pick.second] = pick.first
            open.remove(pick.second)
        }
        // Rooms no class could take while staying one cluster go to the least busy class next to them.
        while (open.isNotEmpty()) {
            val pick = CLEARERS.sortedWith(compareBy<DungeonClass> { load(it) }.thenBy { it.ordinal })
                .firstNotNullOfOrNull { c -> open.firstOrNull { touches(c, it) }?.let { c to it } } ?: break
            owner[pick.second] = pick.first
            open.remove(pick.second)
        }

        // 2. Balance: move a room (alone, or with the rooms only it joins to its class) to another class while that
        // lowers the gap between the busiest and least busy class. A class whose rooms are not one cluster (see
        // [near]) costs NOT_NEAR_PENALTY; extra groups and a wide spread count as seconds.
        fun score(): Double {
            val l = CLEARERS.map { load(it) }
            val extra = CLEARERS.sumOf { (pieces(it) - 1).coerceAtLeast(0) }
            val mean = l.average()
            // The gap plus every class's distance from the average, so a move that helps any class counts.
            return l.max() - l.min() + l.sumOf { kotlin.math.abs(it - mean) } + GAP_PENALTY * extra + SPREAD_PENALTY * CLEARERS.sumOf { spread(it) } +
                NOT_NEAR_PENALTY * CLEARERS.sumOf { far(it) } + 0.01 * l.max()
        }
        fun balance() {
            for (round in 0 until MAX_REBALANCE_MOVES * 2) {
                var best: Pair<Set<String>, DungeonClass>? = null
                var bestScore = score() - 1e-6
                for (k in owner.keys.sorted()) {
                    if (k in locked || k in stacked) continue
                    val from = owner.getValue(k)
                    // The rooms of [from] cut off from its start (through its own rooms) once k goes.
                    owner.remove(k)
                    val seen = HashSet<String>()
                    val queue = ArrayDeque(anchors.getValue(from))
                    while (queue.isNotEmpty()) {
                        for (next in adj[queue.poll()].orEmpty()) if (owner[next] == from && seen.add(next)) queue.add(next)
                    }
                    val behind = owner.filterValues { it == from }.keys - seen - anchors.getValue(from) - locked - stacked
                    owner[k] = from
                    for (to in CLEARERS) {
                        if (to == from || !touches(to, k)) continue
                        for (chunk in listOf(setOf(k), behind + k).distinct()) {
                            val old = chunk.associateWith { owner.getValue(it) }
                            for (r in chunk) owner[r] = to
                            val s = score()
                            owner.putAll(old)
                            if (s < bestScore) {
                                bestScore = s
                                best = chunk to to
                            }
                        }
                    }
                }
                val move = best ?: break
                for (r in move.first) owner[r] = move.second
            }
        }
        balance()

        // 3. Berserk and Tank share the rooms where their areas meet: the heaviest Berserk room and Tank room with a
        // door between them. Then balance again around them.
        if (stacked.isEmpty()) {
            val pair = owner.filterValues { it == DungeonClass.BERSERK }.keys.filter { it !in locked }
                .flatMap { b -> adj[b].orEmpty().filter { owner[it] == DungeonClass.TANK && it !in locked }.map { b to it } }
                .maxWithOrNull(compareBy<Pair<String, String>> { weights.getValue(it.first) + weights.getValue(it.second) }
                    .thenBy { it.first + "|" + it.second })
            if (pair != null) {
                stacked.add(pair.first)
                stacked.add(pair.second)
                balance()
            }
        }
        for (k in rest) owner[k]?.let { out[k] = if (k in stacked) setOf(DungeonClass.BERSERK, DungeonClass.TANK) else setOf(it) }
        return out
    }

    private const val MAX_REBALANCE_MOVES = 64

    /** One 1x1 stand-in room per grid cell no known room covers; doors link it to unseen neighbours only. */
    private fun unseenNodes(known: List<Node>, width: Int, height: Int): List<Node> {
        if (width <= 0 || height <= 0) return emptyList()
        val covered = HashSet<Pair<Int, Int>>()
        for (n in known) for (c in n.room.footprint()) covered.add(c.x() to c.z())
        fun free(x: Int, z: Int) = x in 0 until width && z in 0 until height && (x to z) !in covered
        val out = ArrayList<Node>()
        for (z in 0 until height) for (x in 0 until width) {
            if (!free(x, z)) continue
            val id = "unseen:$x,$z"
            val cell = DungeonRoomOverlayGeometry.Cell.of(x, z, DungeonMapGeometry.RoomType.UNKNOWN, id,
                DungeonRoomOverlayGeometry.RoomVisibility.UNKNOWN)
            val exits = DungeonRoomOverlayGeometry.Direction.entries.filter { free(x + it.dx(), z + it.dz()) }
                .map { DungeonRoomOverlayGeometry.ObservedExit.of(cell, it) }
            out.add(Node(id, Room.of(id, null, DungeonMapGeometry.RoomType.UNKNOWN, listOf(cell), exits, false, true,
                DungeonRoomOverlayGeometry.RoomVisibility.UNKNOWN), unseen = true))
        }
        return out
    }

    @JvmStatic
    fun key(room: Room): String = room.id()?.takeIf { it.isNotBlank() }
        ?: room.footprint().minWithOrNull(compareBy({ it.z() }, { it.x() }))?.let { "cell:${it.x()},${it.z()}" } ?: "room:${room.name()}"

    /**
     * Map doors give the edges, whether or not a room's exit list is complete (the live map never marks it complete),
     * so rooms that only share a wall are not linked. Only a map with no door evidence at all links touching rooms.
     * Unseen stand-in cells link to each other and to known rooms whose doors point at them.
     */
    private fun adjacency(nodes: List<Node>): Map<String, Set<String>> {
        val byCell = HashMap<Pair<Int, Int>, String>()
        for (n in nodes) for (c in n.room.footprint()) byCell[c.x() to c.z()] = n.key
        val adj = HashMap<String, MutableSet<String>>()
        fun link(x: String, y: String) {
            if (x == y) return
            adj.getOrPut(x) { sortedSetOf() }.add(y)
            adj.getOrPut(y) { sortedSetOf() }.add(x)
        }
        val doorsKnown = nodes.any { !it.unseen && it.room.exits().isNotEmpty() }
        for (n in nodes) {
            if (doorsKnown || n.unseen) {
                for (exit in n.room.exits()) {
                    val cell = exit.cell() ?: continue
                    val d = exit.direction() ?: continue
                    byCell[cell.x() + d.dx() to cell.z() + d.dz()]?.let { link(n.key, it) }
                }
            } else {
                for (c in n.room.footprint()) for (d in DungeonRoomOverlayGeometry.Direction.entries) {
                    byCell[c.x() + d.dx() to c.z() + d.dz()]?.let { link(n.key, it) }
                }
            }
        }
        return adj
    }

    private fun distances(start: String, adj: Map<String, Set<String>>): Map<String, Int> {
        val dist = HashMap<String, Int>()
        val queue = ArrayDeque<String>()
        dist[start] = 0
        queue.add(start)
        while (queue.isNotEmpty()) {
            val at = queue.poll()
            for (next in adj[at].orEmpty()) if (next !in dist) {
                dist[next] = dist.getValue(at) + 1
                queue.add(next)
            }
        }
        return dist
    }
}
