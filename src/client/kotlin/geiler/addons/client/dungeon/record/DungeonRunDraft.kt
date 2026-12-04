package geiler.addons.client.dungeon.record

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGuideNode
import geiler.addons.client.tree.ChatText
import java.util.EnumSet
import kotlin.math.floor
import kotlin.math.sqrt

/** Pure rules of Dungeon Auto Record: what is kept, reading a recording back, the route draft and the walked path. */
object DungeonRunDraft {
    private const val STAND_TICKS = 20
    private const val STAND_RADIUS = 0.1
    private const val TELEPORT_BLOCKS = 6.0
    private const val MERGE_BLOCKS = 2.0
    const val MAX_STEPS_PER_PHASE = 60
    private const val PATH_SPACING = 0.5
    private const val MAX_PATH_POINTS = 4000
    private val FILE = Regex("(.+)\\.(\\d+)\\.jsonl")
    private val CLICK = Regex("button=(left|right)(?: block=(-?\\d+),(-?\\d+),(-?\\d+) id=(\\S+))?.*")
    private val TERMINAL = Regex("(\\w{1,16}) ((?:activated a (?:terminal|device|lever)|completed a device)! \\(\\d+/\\d+\\))")

    data class Tick(val x: Double, val y: Double, val z: Double, val phase: String)
    data class Click(val left: Boolean, val x: Int, val y: Int, val z: Int, val id: String, val phase: String)
    data class Step(val phase: String, val x: Int, val y: Int, val z: Int, val label: String)
    data class Point(val x: Double, val y: Double, val z: Double)

    /** [entries] holds the ticks and block clicks in the order they happened. */
    class Run(val floor: String, val ticks: List<Tick>, val entries: List<Any>)
    class Draft(val nodes: List<DungeonGuideNode>, val skippedPhases: List<String>)

    @JvmStatic
    fun header(floor: String): String = "format=1 floor=$floor"

    @JvmStatic
    fun clickInfo(left: Boolean, x: Int?, y: Int?, z: Int?, id: String?, item: String): String = buildString {
        append("button=").append(if (left) "left" else "right")
        if (x != null && y != null && z != null) append(" block=$x,$y,$z id=${id ?: "unknown"}")
        else if (id != null) append(" entity=$id")
        if (item.isNotEmpty()) append(" item=$item")
    }

    /** The only chat a recording keeps: boss lines and terminal progress, with player names removed. */
    @JvmStatic
    fun keptChat(line: String, ownName: String): String? {
        val plain = ChatText.stripForMatch(line).trim()
        if (plain.startsWith("[BOSS] ")) return if (ownName.isEmpty()) plain else plain.replace(ownName, "self")
        val terminal = TERMINAL.matchEntire(plain) ?: return null
        val who = if (terminal.groupValues[1] == ownName) "self" else "teammate"
        return "$who ${terminal.groupValues[2]}"
    }

    /** The run in [lines], or null without a recording header. Lines that cannot be read are skipped. */
    @JvmStatic
    fun parse(lines: List<String>): Run? {
        var runFloor: String? = null
        var phase = "BOSS_ENTRY"
        val ticks = ArrayList<Tick>()
        val entries = ArrayList<Any>()
        for (line in lines) {
            val json: JsonObject = try {
                JsonParser.parseString(line).asJsonObject
            } catch (_: RuntimeException) {
                continue
            }
            try {
                when (json.get("k")?.asString) {
                    "t" -> Tick(json.get("x").asDouble, json.get("y").asDouble, json.get("z").asDouble, phase)
                        .also { ticks.add(it); entries.add(it) }
                    "e" -> {
                        val info = json.get("info").asString
                        when (json.get("ev").asString) {
                            "meta" -> runFloor = DungeonFloor.parse(info.substringAfter("floor=", "").substringBefore(' '))?.displayName()
                            "phase" -> if (DungeonGuideNode.PHASE_PATTERN.matches(info)) phase = info
                            "click" -> CLICK.matchEntire(info)?.takeIf { it.groupValues[2].isNotEmpty() }?.groupValues?.let {
                                entries.add(Click(it[1] == "left", it[2].toInt(), it[3].toInt(), it[4].toInt(), it[5], phase))
                            }
                        }
                    }
                }
            } catch (_: RuntimeException) {
                continue
            }
        }
        return runFloor?.let { Run(it, ticks, entries) }
    }

    private fun distance(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double): Double =
        sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by) + (az - bz) * (az - bz))

    private fun distance(a: Tick, b: Tick): Double = distance(a.x, a.y, a.z, b.x, b.y, b.z)

    /** Clicked blocks, places stood still at and places teleported from, in order. */
    @JvmStatic
    fun steps(run: Run?): List<Step> {
        if (run == null) return emptyList()
        val steps = ArrayList<Step>()
        val counts = HashMap<String, Int>()
        fun add(step: Step) {
            val last = steps.lastOrNull()
            if (last != null && last.phase == step.phase && distance(
                    last.x.toDouble(), last.y.toDouble(), last.z.toDouble(), step.x.toDouble(), step.y.toDouble(), step.z.toDouble(),
                ) <= MERGE_BLOCKS
            ) return
            val count = counts.getOrDefault(step.phase, 0)
            if (count >= MAX_STEPS_PER_PHASE) return
            counts[step.phase] = count + 1
            steps.add(step)
        }
        /** The block stood on. */
        fun under(tick: Tick, label: String) =
            Step(tick.phase, floor(tick.x).toInt(), floor(tick.y - 0.01).toInt(), floor(tick.z).toInt(), label)
        var previous: Tick? = null
        var anchor: Tick? = null
        var still = 0
        for (entry in run.entries) {
            if (entry is Click) {
                add(Step(entry.phase, entry.x, entry.y, entry.z, "${if (entry.left) "Left" else "Right"} click ${entry.id.replace('_', ' ')}"))
                continue
            }
            val tick = entry as Tick
            val before = previous
            if (before != null && distance(before, tick) > TELEPORT_BLOCKS) add(under(before, "Teleport from here"))
            val from = anchor
            if (from != null && from.phase == tick.phase && distance(from, tick) < STAND_RADIUS) {
                if (++still == STAND_TICKS) add(under(from, "Stand here"))
            } else {
                anchor = tick
                still = 1
            }
            previous = tick
        }
        return steps
    }

    /** Guide steps for every phase not in [filledPhases], so a draft never changes steps the player already has. */
    @JvmStatic
    fun nodes(run: Run, filledPhases: Set<String>): Draft {
        val floor = DungeonFloor.parse(run.floor)
        val skipped = LinkedHashSet<String>()
        val nodes = ArrayList<DungeonGuideNode>()
        for (step in steps(run)) {
            if (step.phase in filledPhases) {
                skipped.add(step.phase)
                continue
            }
            nodes.add(DungeonGuideNode(floor, step.phase, nodes.size, step.x, step.y, step.z).also {
                it.label = step.label
                it.conditions = EnumSet.of(DungeonGuideNode.Condition.ENTER_RADIUS)
                it.triggerRadius = 3.0f
                it.sanitize()
            })
        }
        return Draft(nodes, skipped.toList())
    }

    /** The walked path as unbroken pieces, thinned, broken at teleports. */
    @JvmStatic
    fun path(run: Run): List<List<Point>> {
        val pieces = ArrayList<List<Point>>()
        var piece = ArrayList<Point>()
        var previous: Tick? = null
        var total = 0
        for (tick in run.ticks) {
            if (total >= MAX_PATH_POINTS) break
            val before = previous
            if (before != null && distance(before, tick) > TELEPORT_BLOCKS) {
                if (piece.size > 1) pieces.add(piece)
                piece = ArrayList()
            }
            val last = piece.lastOrNull()
            if (last == null || distance(last.x, last.y, last.z, tick.x, tick.y, tick.z) >= PATH_SPACING) {
                piece.add(Point(tick.x, tick.y, tick.z))
                total++
            }
            previous = tick
        }
        if (piece.size > 1) pieces.add(piece)
        return pieces
    }

    private fun sessions(names: List<String>): Map<String, List<String>> = names
        .mapNotNull { name -> FILE.matchEntire(name)?.let { Triple(it.groupValues[1], it.groupValues[2].toLongOrNull() ?: 0L, name) } }
        .groupBy { it.first }
        .mapValues { (_, files) -> files.sortedBy { it.second }.map { it.third } }

    /** The segment files of the newest run; run names start with their date. */
    @JvmStatic
    fun latestSession(names: List<String>): List<String> = sessions(names).entries.maxByOrNull { it.key }?.value ?: emptyList()

    /** The files of every run older than the newest [keep]. */
    @JvmStatic
    fun sessionsToDelete(names: List<String>, keep: Int): List<String> {
        val bySession = sessions(names)
        return bySession.keys.sorted().dropLast(keep.coerceAtLeast(0)).flatMap { bySession.getValue(it) }
    }
}
