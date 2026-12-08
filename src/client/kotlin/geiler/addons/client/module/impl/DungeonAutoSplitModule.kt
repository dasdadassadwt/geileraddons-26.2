package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonAutoSplit
import geiler.addons.client.dungeon.DungeonClass
import geiler.addons.client.dungeon.DungeonMapGeometry
import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry
import geiler.addons.client.dungeon.DungeonRoomOverlayLayout
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.SettingGroup
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * Dungeon Map auto split for no-duplicate runs: dims the rooms another class does, so the map shows your job. The
 * split comes from the map alone ([DungeonAutoSplit]), so every player sees the same one; players of the same class
 * see the same rooms. Needs Dungeon Map enabled.
 */
class DungeonAutoSplitModule private constructor(
    private val dim: NumberSetting,
    private val sharedBorders: BooleanSetting,
    private val hideOthers: BooleanSetting,
    private val classBorders: BooleanSetting,
) : Module(
    "Map Auto Split",
    "Dungeon Map shows only your class's rooms (even work by secrets and puzzle time; Mage camps blood).",
    Category.F7,
    false,
    dim, sharedBorders, hideOthers, classBorders,
) {
    private val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 400)
    private var lastRooms: List<DungeonRoomOverlayGeometry.Room>? = null
    private var lastGrid: Pair<Int, Int>? = null
    private var split: Map<String, Set<DungeonClass>> = emptyMap()
    private var cellKeys: Map<Pair<Int, Int>, String> = emptyMap()
    private var lastClass: DungeonClass? = null
    private var recomputes = 0
    /** Owners per cell ("x,z") kept for the run once blood is on the map, so later rooms do not redraw the split. */
    private var pins: Map<String, Set<DungeonClass>> = emptyMap()
    private var pinRun: Pair<Any?, String?>? = null

    init {
        group(SettingGroup("Display", hideOthers, dim, sharedBorders, classBorders))
    }

    override fun onEnable() {
        lastRooms = null
        lastGrid = null
        pins = emptyMap()
        pinRun = null
        diagnostics.enable("dim=${dim.value()} sharedBorders=${sharedBorders.value()} hideOthers=${hideOthers.value()} " +
            "classBorders=${classBorders.value()}")
    }

    override fun onDisable() {
        lastRooms = null
        lastGrid = null
        split = emptyMap()
        cellKeys = emptyMap()
        pins = emptyMap()
        pinRun = null
        lastClass = null
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status {
            val mine = lastClass?.let { c -> split.count { c in it.value } } ?: 0
            "class=$lastClass rooms=${lastRooms?.size ?: 0} assigned=${split.size} mine=$mine recomputes=$recomputes " +
                "dungeonMap=${DungeonRoomOverlayModule.INSTANCE.isEnabled()} suppressedEvents=$it"
        }
    }

    /** Dungeon Map hook, after rooms and doors and before text: dims other classes' rooms, borders shared ones. */
    fun drawOverlay(
        graphics: GuiGraphicsExtractor, state: DungeonRoomOverlayGeometry.Snapshot, gridX: Int, gridY: Int,
        cellSize: Int, cellGap: Int, visible: (Int, Int) -> Boolean,
    ) {
        if (!isEnabled()) return
        val mine = mineFor(state) ?: return
        update(state.rooms(), mine)
        if (split.isEmpty()) return
        val shade = ((dim.value() / 100f).coerceIn(0f, 1f) * 255).toInt() shl 24
        val step = cellSize + cellGap
        for ((cell, key) in cellKeys) {
            val (x, z) = cell
            if (!visible(x, z)) continue
            val owners = split[key] ?: continue
            val left = gridX + x * step
            val top = gridY + z * step
            // With Class Borders the outlines show the jobs, so rooms keep their colour (puzzle, trap, fairy stay readable).
            if (mine !in owners && !classBorders.value()) {
                if (hideOthers.value()) continue
                // The cell plus the gaps it shares with the same room, so the room darkens as one piece.
                val right = cellKeys[x + 1 to z] == key && visible(x + 1, z)
                val below = cellKeys[x to z + 1] == key && visible(x, z + 1)
                graphics.fill(left, top, left + cellSize + (if (right) cellGap else 0), top + cellSize, shade)
                if (below) graphics.fill(left, top + cellSize, left + cellSize, top + cellSize + cellGap, shade)
                if (right && below && cellKeys[x + 1 to z + 1] == key && visible(x + 1, z + 1)) {
                    graphics.fill(left + cellSize, top + cellSize, left + step, top + step, shade)
                }
            }
        }
        // A shared room gets one outline around the whole room per class (nested), not one box per cell.
        for ((key, owners) in split) {
            if (owners.size < 2 || !(classBorders.value() || sharedBorders.value() && mine in owners)) continue
            val cells = cellKeys.filter { (cell, k) -> k == key && visible(cell.first, cell.second) }.keys
            if (cells.isEmpty()) continue
            for ((i, owner) in owners.sortedBy { it.ordinal }.withIndex()) {
                if (cellSize - 2 * i <= 2) break
                outlineShape(graphics, cells, SpiritLeapMenuModule.classColorArgb(owner.displayName()), i,
                    gridX, gridY, cellSize, cellGap)
            }
        }
        if (classBorders.value()) drawClassBorders(graphics, gridX, gridY, cellSize, cellGap, visible)
    }

    /**
     * One outline per class around the rooms only that class does, in the class colour; rooms several classes share
     * (the Mage room, Tank's stacked room) carry one nested outline per class instead. Same-class neighbours merge into one shape across the gaps.
     */
    private fun drawClassBorders(
        graphics: GuiGraphicsExtractor, gridX: Int, gridY: Int, cellSize: Int, cellGap: Int, visible: (Int, Int) -> Boolean,
    ) {
        for (c in DungeonClass.entries) {
            val cells = cellKeys.filter { (cell, key) -> split[key] == setOf(c) && visible(cell.first, cell.second) }.keys
            if (cells.isNotEmpty()) {
                outlineShape(graphics, cells, SpiritLeapMenuModule.classColorArgb(c.displayName()), 0,
                    gridX, gridY, cellSize, cellGap)
            }
        }
    }

    /**
     * Outline of the shape [cells] make, [inset] px inside its edge; neighbours merge into one shape across the gaps.
     */
    private fun outlineShape(
        graphics: GuiGraphicsExtractor, cells: Set<Pair<Int, Int>>, color: Int, inset: Int,
        gridX: Int, gridY: Int, cellSize: Int, cellGap: Int,
    ) {
        val step = cellSize + cellGap
        // Sub-grid of cells (even index) and gaps (odd index) along each axis.
        fun start(i: Int) = i / 2 * step + if (i % 2 == 0) 0 else cellSize
        fun end(i: Int) = start(i) + if (i % 2 == 0) cellSize else cellGap
        val tiles = DungeonRoomOverlayLayout.GRID_CELLS * 2 - 1
        // A gap tile is inside the shape when every cell it touches is.
        fun inside(i: Int, j: Int): Boolean {
            if (i !in 0 until tiles || j !in 0 until tiles) return false
            val xs = if (i % 2 == 0) i / 2..i / 2 else i / 2..i / 2 + 1
            val zs = if (j % 2 == 0) j / 2..j / 2 else j / 2..j / 2 + 1
            return xs.all { x -> zs.all { z -> (x to z) in cells } }
        }
        for (i in 0 until tiles) for (j in 0 until tiles) {
            if (!inside(i, j)) continue
            val x0 = gridX + start(i)
            val x1 = gridX + end(i)
            val y0 = gridY + start(j)
            val y1 = gridY + end(j)
            val openLeft = !inside(i - 1, j)
            val openRight = !inside(i + 1, j)
            // Horizontal edges reach into an inner corner so the corner pixel is not missing.
            for ((dj, y) in listOf(-1 to y0 + inset, 1 to y1 - 1 - inset)) {
                if (inside(i, j + dj)) continue
                val xs = if (openLeft) x0 + inset else x0 - if (inside(i - 1, j + dj)) 1 + inset else 0
                val xe = if (openRight) x1 - inset else x1 + if (inside(i + 1, j + dj)) 1 + inset else 0
                graphics.fill(xs, y, xe, y + 1, color)
            }
            val ys = y0 + if (!inside(i, j - 1)) inset else 0
            val ye = y1 - if (!inside(i, j + 1)) inset else 0
            if (openLeft) graphics.fill(x0 + inset, ys, x0 + inset + 1, ye, color)
            if (openRight) graphics.fill(x1 - 1 - inset, ys, x1 - inset, ye, color)
        }
    }

    /** Your class for the split, from the map marker or the tab list; null before either knows it. */
    private fun mineFor(state: DungeonRoomOverlayGeometry.Snapshot): DungeonClass? =
        DungeonClass.parse(state.players().firstOrNull { it.localPlayer() }?.dungeonClass()) ?: ownClassFromTab()

    /** Cells of the rooms another class does, when "Hide Other Rooms" is on; the map leaves them out. */
    fun hiddenCells(state: DungeonRoomOverlayGeometry.Snapshot): Set<Pair<Int, Int>> {
        if (!isEnabled() || !hideOthers.value()) return emptySet()
        val mine = mineFor(state) ?: return emptySet()
        update(state.rooms(), mine)
        // Called every HUD frame: rebuild only when the split, its cells or the local class change.
        if (hiddenForCells !== cellKeys || hiddenForSplit !== split || hiddenForClass != mine) {
            hiddenCache = cellKeys.filter { (_, k) -> split[k]?.let { mine !in it } == true }.keys
            hiddenForCells = cellKeys
            hiddenForSplit = split
            hiddenForClass = mine
        }
        return hiddenCache
    }

    private var hiddenForCells: Map<Pair<Int, Int>, String>? = null
    private var hiddenForSplit: Map<String, Set<DungeonClass>>? = null
    private var hiddenForClass: DungeonClass? = null
    private var hiddenCache: Set<Pair<Int, Int>> = emptySet()

    /** Your class from the tab list, for when the map has no marker for you yet. */
    private fun ownClassFromTab(): DungeonClass? {
        val name = net.minecraft.client.Minecraft.getInstance().player?.gameProfile?.name ?: return null
        return geiler.addons.client.dungeon.helpers.DungeonPlayerRoster.snapshot()
            .firstOrNull { it.name().equals(name, ignoreCase = true) && !it.dead() }
            ?.let { DungeonClass.parse(it.dungeonClass()) }
    }

    private fun update(rooms: List<DungeonRoomOverlayGeometry.Room>, mine: DungeonClass) {
        if (mine != lastClass) {
            lastClass = mine
            diagnostics.event("CLASS class=$mine")
        }
        val grid = gridSize(rooms)
        if (rooms == lastRooms && grid == lastGrid) return
        lastRooms = rooms
        lastGrid = grid
        // A new world or entrance is a new run: drop the pins.
        val entrance = rooms.firstOrNull { it.type() == DungeonMapGeometry.RoomType.ENTRANCE }
            ?.footprint()?.firstOrNull()?.let { "${it.x()},${it.z()}" }
        // Identity hash, not the level itself, so an old world is not kept alive.
        val run = System.identityHashCode(net.minecraft.client.Minecraft.getInstance().level) to entrance
        if (run != pinRun) {
            if (pins.isNotEmpty()) diagnostics.event("PINS_RESET entrance=$entrance")
            pins = emptyMap()
            pinRun = run
        }
        split = DungeonAutoSplit.split(rooms, pins, grid.first, grid.second)
        val keys = HashMap<Pair<Int, Int>, String>()
        for (room in rooms) {
            val key = DungeonAutoSplit.key(room)
            for (c in room.footprint()) keys[c.x() to c.z()] = key
        }
        cellKeys = keys
        val loads = DungeonAutoSplit.loads(split, rooms)
        val unseen = split.keys.count { it.startsWith("unseen:") }
        val bloodKey = split.entries.firstOrNull { it.value == setOf(DungeonClass.MAGE) }?.key
        val stacked = split.entries.filter { it.value.size == 2 && DungeonClass.TANK in it.value }.joinToString("|") { it.key }
        // Pin only a finished split: real blood known, no unseen cells left, and every clearer has rooms. Until then
        // the split may still change (a partly loaded map once gave Archer and Healer nothing and was kept).
        val everyoneHasRooms = DungeonAutoSplit.CLEARERS
            .all { c -> split.values.any { c in it } }
        if (pins.isEmpty() && rooms.any { it.type() == DungeonMapGeometry.RoomType.BLOOD } && unseen == 0 &&
            everyoneHasRooms
        ) {
            pins = keys.mapNotNull { (cell, key) -> split[key]?.let { "${cell.first},${cell.second}" to it } }.toMap()
        }
        recomputes++
        diagnostics.event("SPLIT rooms=${rooms.size} assigned=${split.size} pinnedCells=${pins.size} " +
            "grid=${grid.first}x${grid.second} unseenCells=$unseen blood=$bloodKey stackedBT=$stacked " +
            DungeonClass.entries.joinToString(" ") { c ->
                "${c.name}=${split.count { c in it.value }}/s${loads[c]?.toInt() ?: 0}"
            })
    }

    /** Grid size for the unseen-room estimate: the shared floor table, widened to the rooms already seen. */
    private fun gridSize(rooms: List<DungeonRoomOverlayGeometry.Room>): Pair<Int, Int> =
        geiler.addons.client.dungeon.helpers.DungeonFloorGrid.size(
            geiler.addons.client.dungeon.DungeonContextTracker.currentFloor()?.number(),
            rooms.flatMap { it.footprint() }.map { it.x() to it.z() },
        )

    companion object {
        @JvmField
        val INSTANCE: DungeonAutoSplitModule = DungeonAutoSplitModule(
            NumberSetting("Dim Other Rooms", 0f, 100f, 60f, true),
            BooleanSetting("Shared Room Borders", true),
            BooleanSetting("Hide Other Rooms", false),
            BooleanSetting("Class Borders", false),
        )
    }
}
