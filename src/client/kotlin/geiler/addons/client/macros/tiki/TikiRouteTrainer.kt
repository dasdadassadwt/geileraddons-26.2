package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.util.Util
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.Random

/** Pure selection helper for [TikiRouteTrainer], free of Minecraft types so offline checks run it directly. */
object TikiRouteTrainerLogic {
    /**
     * Picks the next random Tiki coordinate different from [currentCoord], prioritizing spots not yet directly
     * linked by an outgoing edge from [currentCoord] in [graph].
     */
    @JvmStatic
    fun pickNextTarget(
        allCoords: List<IntArray>,
        currentCoord: IntArray?,
        graph: TikiTransitGraph?,
        seed: Long,
    ): IntArray? {
        val candidates = allCoords.filter { c ->
            c.size == 3 && (currentCoord == null || currentCoord.size != 3 ||
                c[0] != currentCoord[0] || c[1] != currentCoord[1] || c[2] != currentCoord[2])
        }
        if (candidates.isEmpty()) return null

        val preferred = if (currentCoord != null && currentCoord.size == 3 && graph != null) {
            val curNode = graph.nodeForTiki(currentCoord[0], currentCoord[1], currentCoord[2])
            if (curNode != null) {
                val linkedTargets = graph.outgoingEdges(curNode.id).map { it.toId }.toHashSet()
                val unlinked = candidates.filter { c ->
                    val dest = graph.nodeForTiki(c[0], c[1], c[2])
                    dest == null || dest.id !in linkedTargets
                }
                if (unlinked.isNotEmpty()) unlinked else candidates
            } else {
                candidates
            }
        } else {
            candidates
        }

        val rnd = Random(seed)
        return preferred[rnd.nextInt(preferred.size)]
    }
}

/**
 * Guided random-node route trainer (`/ga tiki train start|skip|stop`):
 * Repeatedly calls out a random Tiki spot with a tall 3D beacon while [TikiRouteRecorder] passively captures
 * whatever natural Etherwarps and curved Instant Transmission arcs you use to travel between them.
 */
object TikiRouteTrainer {
    @Volatile
    private var training = false
    private var routeName = "torrhus"
    private var currentOrigin: BlockPos? = null
    private var activeTarget: BlockPos? = null
    private var pairsCompleted = 0
    private var arrivedCooldownMs = 0L

    @JvmStatic
    fun isTraining(): Boolean = training

    fun start(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        if (TikiCoords.size() < 2) return "Need at least 2 saved Tiki coordinates to run guided training."
        if (TikiMacro.isRunning()) TikiMacro.stop("route trainer started")
        routeName = clean
        if (!TikiRouteRecorder.isRecording() || TikiRouteRecorder.activeRouteName() != clean) {
            TikiRouteRecorder.start(clean)
        }
        training = true
        currentOrigin = null
        activeTarget = null
        pairsCompleted = 0
        arrivedCooldownMs = 0L
        val first = pickNext(null) ?: return "Could not select a training Tiki target."
        activeTarget = first
        announceTarget(first, isFirst = true)
        return "Guided training started on '$clean'. Travel to the highlighted cyan beacon using your natural Etherwarps/curves! (/ga tiki train skip | stop)"
    }

    fun skip(): String {
        if (!training) return "Tiki route trainer is not running. Start with /ga tiki train start."
        val next = pickNext(activeTarget) ?: return "No other Tiki coordinates available."
        activeTarget = next
        announceTarget(next, isFirst = currentOrigin == null)
        return "Skipped to new target (${next.x}, ${next.y}, ${next.z})."
    }

    fun stop(): String {
        if (!training) return "Tiki route trainer is not running."
        training = false
        val completed = pairsCompleted
        currentOrigin = null
        activeTarget = null
        val recSummary = if (TikiRouteRecorder.isRecording()) TikiRouteRecorder.stop() else "Route saved."
        return "Stopped training after $completed transitions. $recSummary"
    }

    fun tick() {
        if (!training) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val target = activeTarget ?: return
        val now = Util.getMillis()
        if (now < arrivedCooldownMs) return

        val targetVec = Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5)
        if (player.position().distanceTo(targetVec) <= ARRIVAL_RADIUS) {
            if (currentOrigin != null) {
                pairsCompleted++
            }
            currentOrigin = target
            arrivedCooldownMs = now + 900L
            val next = pickNext(target)
            activeTarget = next
            if (next != null) {
                PlayerAlerts.alert("§bNext Tiki! (${pairsCompleted} trained)", true)
                announceTarget(next, isFirst = false)
            } else {
                PlayerAlerts.chat("§6[Tiki Train] §aFinished! " + stop())
            }
        }
    }

    fun renderOverlay(client: Minecraft) {
        if (!training) return
        val target = activeTarget ?: return
        val player = client.player ?: return
        if (client.level == null) return

        val box = AABB(target.x.toDouble(), target.y.toDouble(), target.z.toDouble(), target.x + 1.0, target.y + 3.5, target.z + 1.0)
        Gizmos.cuboid(box, GizmoStyle.stroke(COLOR_BEACON, 3.0f)).setAlwaysOnTop()
        val base = Vec3(target.x + 0.5, target.y + 0.5, target.z + 0.5)
        val top = Vec3(target.x + 0.5, target.y + 70.0, target.z + 0.5)
        Gizmos.line(base, top, COLOR_BEACON, 3.0f).setAlwaysOnTop()
        Gizmos.line(player.position().add(0.0, 1.0, 0.0), base.add(0.0, 1.5, 0.0), COLOR_TRACER, 1.5f).setAlwaysOnTop()
    }

    private fun pickNext(exclude: BlockPos?): BlockPos? {
        val all = TikiCoords.all().map { intArrayOf(it.x, it.y, it.z) }
        val graph = TikiRouteStore.get(routeName)
        val cur = exclude?.let { intArrayOf(it.x, it.y, it.z) }
        val picked = TikiRouteTrainerLogic.pickNextTarget(all, cur, graph, System.nanoTime()) ?: return null
        return BlockPos(picked[0], picked[1], picked[2])
    }

    private fun announceTarget(target: BlockPos, isFirst: Boolean) {
        val player = Minecraft.getInstance().player
        val distText = if (player != null) {
            val d = player.position().distanceTo(Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5))
            String.format(Locale.ROOT, " (%.0f m)", d)
        } else ""
        val verb = if (isFirst) "Go to starting Tiki" else "Now travel to Tiki"
        PlayerAlerts.chat("§6[Tiki Train] §b$verb §f${target.x}, ${target.y}, ${target.z}$distText §7[trained: $pairsCompleted]")
    }

    private const val ARRIVAL_RADIUS = 5.0
    private const val COLOR_BEACON = 0xFF22D3EE.toInt()
    private const val COLOR_TRACER = 0xAAFFD24A.toInt()
}
