package geiler.addons.client.crimson

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import geiler.addons.client.profit.DropLists
import geiler.addons.client.utility.ChatNotice

/**
 * The rescue mission: a path to the agent or the Town Board over the island graph, and the hostage course platforms
 * (SkyHanni-REPO `constants/RescueMissionWaypoints`, MIT). Client thread only.
 */
class RescueGuide(private val log: (String) -> Unit) {
    class Point(val x: Double, val y: Double, val z: Double)

    /** The tier letter read from the Rescue menu; kept until the world changes it again. */
    var tier: String? = null
        private set
    var course: ReputationRules.Course? = null
        private set

    /** Walk line from the player to the current target; empty when there is none. */
    var path: List<Point> = emptyList()
        private set
    val targetName: String? get() = target?.name
    private var target: Target? = null
    private var waiting = false

    /** [end] is walked to after the graph path (the course start); null ends at the named node. */
    private class Target(val name: String, val end: Point?)

    fun reset() {
        course = null
        path = emptyList()
        target = null
        waiting = false
    }

    fun readTier(read: String, faction: String, agentPath: Boolean) {
        if (read != tier) log("RESCUE_TIER $read")
        tier = read
        if (!waiting) return
        waiting = false
        ChatNotice.send("Rescue mission tier is known now.")
        if (agentPath) toAgent(faction)
    }

    fun onChat(plain: String, faction: String, agentPath: Boolean, hostagePath: Boolean, variant: String) {
        val line = plain.trim()
        when {
            line.startsWith("[NPC] Rescue Recruiter: You want to help us rescue a hostage") -> {
                log("RESCUE_OFFER tier=$tier")
                if (tier == null) {
                    waiting = true
                    ChatNotice.send("Rescue mission tier not known! Check out the Quest Board first.")
                } else if (agentPath) {
                    toAgent(faction)
                }
            }
            line.startsWith("[NPC] Undercover Agent: Here's what you need to do.") -> {
                path = emptyList()
                target = null
                if (hostagePath) start(faction, variant)
            }
            line.startsWith("The guards captured you and threw you out.") -> course?.let {
                log("RESCUE_CAUGHT")
                it.reset()
                toStart(it)
            }
            line.startsWith("You took too long and the agents found someone else.") ||
                line.startsWith("[NPC] Undercover Agent: It's too dangerous for you?") ||
                line.startsWith("You left the area and failed your rescue mission.") -> {
                log("RESCUE_FAILED")
                course = null
                if (agentPath || hostagePath) toBoard(faction)
            }
        }
    }

    private fun start(faction: String, variant: String) {
        val read = tier
        if (read == null) {
            ChatNotice.send("Rescue mission tier not known! Check out the Quest Board first.")
            toBoard(faction)
            return
        }
        val key = ReputationRules.courseKey(read, faction, variant)
        val table = DropLists.get(WAYPOINTS)?.get(if (faction == "Mage") "mage" else "barb") as? JsonObject
        val rows = key?.let { table?.get(it) as? JsonArray }
        val points = rows?.let { ReputationRules.points(it) }.orEmpty()
        log("RESCUE_START tier=$read faction=$faction points=${points.size} loaded=${table != null}")
        if (points.isEmpty()) {
            ChatNotice.send("No hostage path data for this rescue mission.")
            return
        }
        course = ReputationRules.Course(points).also { toStart(it) }
    }

    private fun toStart(of: ReputationRules.Course) {
        val first = of.points.first()
        target = Target("Course Start", Point(first[0] + 0.5, first[1] + 1.0, first[2] + 0.5))
    }

    private fun toAgent(faction: String) {
        target = Target("Undercover Agent ($faction)", null)
    }

    fun toBoard(faction: String) {
        target = Target("Quest Board ($faction)", null)
    }

    /** Every tick: course progress from the player's feet. */
    fun follow(x: Double, y: Double, z: Double, onGround: Boolean) {
        val running = course ?: return
        val before = running.current
        val done = running.update(x, y, z, onGround)
        if (running.current != before) {
            log("RESCUE_PLATFORM ${running.current + 1}/${running.points.size}")
            if (target?.end != null) {
                target = null
                path = emptyList()
            }
        }
        if (done) {
            log("RESCUE_DONE")
            course = null
        }
    }

    /** Every few ticks: the walk line to the current target, dropped once the player is there. */
    fun replan(x: Double, y: Double, z: Double) {
        val goal = target ?: run {
            path = emptyList()
            return
        }
        val graph = CrimsonGraph.get()
        val node = goal.end?.let { graph?.nearest(it.x, it.y, it.z) } ?: graph?.named(goal.name)?.firstOrNull()
        val end = goal.end ?: node?.let { Point(it.x + 0.5, it.y + 1.0, it.z + 0.5) } ?: return
        if (Math.sqrt((end.x - x) * (end.x - x) + (end.y - y) * (end.y - y) + (end.z - z) * (end.z - z)) < ARRIVED) {
            log("RESCUE_ARRIVED ${goal.name}")
            target = null
            path = emptyList()
            return
        }
        // While in the hostage area the guarded ways in are not walkable.
        val blocked = if (course == null || graph == null) emptySet() else {
            GUARDED.flatMapTo(HashSet()) { graph.within(it[0], it[1], it[2], GUARD_RANGE) }
        }
        val walk = node?.let { CrimsonGraph.route(x, y, z, it, blocked)?.nodes }.orEmpty()
        path = walk.map { Point(it.x + 0.5, it.y + 1.0, it.z + 0.5) } + end
    }

    /** Starts the repo download early, so the course is there when the agent speaks. */
    fun prefetch() {
        DropLists.get(WAYPOINTS)
    }

    private companion object {
        const val WAYPOINTS = "RescueMissionWaypoints"
        const val ARRIVED = 4.0
        const val GUARD_RANGE = 3.0
        val GUARDED = listOf(
            doubleArrayOf(6.9, 105.0, -852.0), doubleArrayOf(-9.2, 114.1, -882.1),
            doubleArrayOf(-30.9, 114.0, -884.1), doubleArrayOf(-37.4, 114.1, -888.5),
        )
    }
}
