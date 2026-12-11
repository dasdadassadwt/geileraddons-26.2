package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.rotation.SmoothRotation
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.InstantTransmission
import geiler.addons.client.macros.area.GateArea
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Minecraft-free rules for bending a recorded AOTV chain around a new obstacle (a tree broken while recording and
 * regrown since), for joining a recorded route part-way, for the explore chain, and for per-call planner deadlines.
 * Offline checks run these directly; [TikiRouteRepair] is the thin probe adapter.
 */
object TikiRouteRepairLogic {
    /** A hop that travelled this much less than planned counts as blocked. */
    const val BLOCK_SLACK = 1.5

    /** A repaired hop must land this close to its (shifted) planned landing. */
    const val LANDING_TOLERANCE = 1.5

    /** The repaired chain may differ from the recorded hop count by this much. */
    const val MAX_HOP_DELTA = 1

    /** At most this many hops are shifted per chain. */
    const val MAX_REPAIRS_PER_CHAIN = 3

    /** Lateral shift ([lateral], + = right of travel) and upward shift ([up]) applied to one sample. */
    data class Offset(val lateral: Double, val up: Double)

    /** Order tried: small to large, one side then the other, up between the lateral steps. */
    val OFFSETS: List<Offset> = listOf(
        Offset(2.0, 0.0), Offset(-2.0, 0.0), Offset(0.0, 2.0),
        Offset(4.0, 0.0), Offset(-4.0, 0.0), Offset(0.0, 4.0),
        Offset(6.0, 0.0), Offset(-6.0, 0.0),
    )

    @JvmStatic
    fun candidateOffsets(): List<Offset> = OFFSETS

    @JvmStatic
    fun isBlocked(travelled: Double, planned: Double): Boolean = travelled < planned - BLOCK_SLACK

    @JvmStatic
    fun acceptsLanding(distToPlannedLanding: Double): Boolean = distToPlannedLanding <= LANDING_TOLERANCE

    @JvmStatic
    fun hopCountOk(original: Int, repaired: Int): Boolean = abs(repaired - original) <= MAX_HOP_DELTA

    /** The sample shifted by [offset] perpendicular (horizontal) to the travel direction ([dirX], [dirZ]) and up. */
    @JvmStatic
    fun shifted(sx: Double, sy: Double, sz: Double, dirX: Double, dirZ: Double, offset: Offset): DoubleArray {
        val len = hypot(dirX, dirZ)
        val rx = if (len < 1.0E-6) 1.0 else -dirZ / len
        val rz = if (len < 1.0E-6) 0.0 else dirX / len
        return doubleArrayOf(sx + rx * offset.lateral, sy + offset.up, sz + rz * offset.lateral)
    }

    /** One traced hop: where the body launched from, where it landed, and the look that fired it. */
    class Hop(
        @JvmField val lx: Double, @JvmField val ly: Double, @JvmField val lz: Double,
        @JvmField val nx: Double, @JvmField val ny: Double, @JvmField val nz: Double,
        @JvmField val yaw: Float, @JvmField val pitch: Float,
    )

    /** [trace] launches from [cur] (dropping first when airborne) toward the aim point; null = no hop possible. */
    fun interface HopTracer {
        fun trace(curX: Double, curY: Double, curZ: Double, airborne: Boolean, aimX: Double, aimY: Double, aimZ: Double): Hop?
    }

    class Repair(val hop: Int, val offset: Offset)

    /**
     * [samples] null = the chain could not be repaired; [failedHop] is then the hop that stayed blocked and [failNote]
     * says how (planned vs travelled metres and where the trace stopped). [trustedHop] 0 = the first hop was kept as
     * recorded although the live trace called it blocked.
     */
    class Outcome(
        val samples: List<TikiTransitGraph.CurveSample>?,
        val repairs: List<Repair>,
        val failedHop: Int,
        val failNote: String = "",
        val trustedHop: Int = -1,
    )

    /** Trust distance: a start this close to the recorded launch point is the same spot the recording flew from. */
    const val TRUST_LAUNCH_DISTANCE = 1.0

    /**
     * A recorded chain is trusted over the live trace for its first hop when the player stands at its recorded launch
     * spot and the route has worked in game and never failed: the recording is the server's own answer for that line.
     */
    @JvmStatic
    fun trustsRecordedLaunch(distToLaunch: Double, successCount: Int, failCount: Int): Boolean =
        distToLaunch <= TRUST_LAUNCH_DISTANCE && successCount > 0 && failCount == 0

    private fun failNote(hop: Hop?, aimX: Double, aimY: Double, aimZ: Double, reach: Double): String {
        if (hop == null) return "no_hop"
        val planned = min(sqrt(sq(aimX - hop.lx) + sq(aimY - hop.ly) + sq(aimZ - hop.lz)), reach)
        val travelled = sqrt(sq(hop.nx - hop.lx) + sq(hop.ny - hop.ly) + sq(hop.nz - hop.lz))
        return String.format(
            java.util.Locale.ROOT, "planned=%.1f travelled=%.1f at=%.1f,%.1f,%.1f", planned, travelled, hop.nx, hop.ny, hop.nz,
        )
    }

    private fun hopClear(hop: Hop?, aimX: Double, aimY: Double, aimZ: Double, reach: Double): Boolean {
        if (hop == null) return false
        val planned = min(sqrt(sq(aimX - hop.lx) + sq(aimY - hop.ly) + sq(aimZ - hop.lz)), reach)
        val travelled = sqrt(sq(hop.nx - hop.lx) + sq(hop.ny - hop.ly) + sq(hop.nz - hop.lz))
        return !isBlocked(travelled, planned)
    }

    private fun sq(v: Double) = v * v

    private fun dist(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double) =
        sqrt(sq(ax - bx) + sq(ay - by) + sq(az - bz))

    /**
     * Walks [samples] from the start; for each blocked hop tries [OFFSETS] on that sample. A candidate is taken when its
     * hop is clear, lands within [LANDING_TOLERANCE] of the shifted point, and the next recorded hop still traces clear
     * from there (the last hop instead stays within 6.5 blocks of its recorded end). Hop count never changes.
     * An unblocked chain is returned untouched. With [trustFirstHop] a blocked hop 0 is kept as recorded (see
     * [trustsRecordedLaunch]); later hops are still traced from its recorded landing.
     */
    @JvmStatic
    @JvmOverloads
    fun repairChain(
        startX: Double, startY: Double, startZ: Double,
        startAirborne: Boolean,
        samples: List<TikiTransitGraph.CurveSample>,
        reach: Double,
        tracer: HopTracer,
        trustFirstHop: Boolean = false,
    ): Outcome {
        val out = ArrayList(samples)
        val repairs = ArrayList<Repair>(2)
        var cx = startX
        var cy = startY
        var cz = startZ
        var airborne = startAirborne
        var i = 0
        var reaim = false
        var trusted = -1
        while (i < out.size) {
            val s = out[i]
            val hop = tracer.trace(cx, cy, cz, airborne, s.x, s.y, s.z)
            if (hopClear(hop, s.x, s.y, s.z, reach)) {
                if (reaim && hop != null) out[i] = s.copy(yaw = hop.yaw, pitch = hop.pitch)
                cx = hop!!.nx; cy = hop.ny; cz = hop.nz
                airborne = true
                i++
                continue
            }
            if (i == 0 && trustFirstHop) {
                trusted = 0
                cx = s.x; cy = s.y; cz = s.z
                airborne = true
                i++
                continue
            }
            if (repairs.size >= MAX_REPAIRS_PER_CHAIN) return Outcome(null, repairs, i, failNote(hop, s.x, s.y, s.z, reach))
            val dirX = s.x - cx
            val dirZ = s.z - cz
            var fixed = false
            for (off in OFFSETS) {
                val p = shifted(s.x, s.y, s.z, dirX, dirZ, off)
                val h = tracer.trace(cx, cy, cz, airborne, p[0], p[1], p[2])
                if (!hopClear(h, p[0], p[1], p[2], reach) || h == null) continue
                if (!acceptsLanding(dist(h.nx, h.ny, h.nz, p[0], p[1], p[2]))) continue
                val next = out.getOrNull(i + 1)
                if (next != null) {
                    val nh = tracer.trace(h.nx, h.ny, h.nz, true, next.x, next.y, next.z)
                    if (!hopClear(nh, next.x, next.y, next.z, reach)) continue
                } else if (dist(h.nx, h.ny, h.nz, s.x, s.y, s.z) > 6.5) {
                    continue
                }
                out[i] = TikiTransitGraph.CurveSample(h.nx, h.ny, h.nz, h.yaw, h.pitch, s.deltaMs)
                cx = h.nx; cy = h.ny; cz = h.nz
                airborne = true
                repairs.add(Repair(i, off))
                reaim = true
                fixed = true
                break
            }
            if (!fixed) return Outcome(null, repairs, i, failNote(hop, s.x, s.y, s.z, reach))
            i++
        }
        if (!hopCountOk(samples.size, out.size)) return Outcome(null, repairs, out.size, "hop_count")
        return Outcome(if (repairs.isEmpty()) samples else out, repairs, -1, "", trusted)
    }

    /**
     * Index of the first node (0 = the entry itself, k = the end of the k-th edge) the player can reach, or null.
     * The caller drops the first k edges. Only the first [maxNodes] are tried.
     */
    @JvmStatic
    @JvmOverloads
    fun joinRouteAtNode(nodeCount: Int, maxNodes: Int = 6, reachable: (Int) -> Boolean): Int? {
        for (k in 0 until min(nodeCount, maxNodes)) if (reachable(k)) return k
        return null
    }

    // ------------------------------------------------------------------ Explore chain rules

    /** How many hops a flight of [distance] blocks may use at [reach] per hop: reach-based, 3..12. */
    @JvmStatic
    fun exploreHopCap(distance: Double, reach: Double): Int =
        ceil(distance / (reach.coerceAtLeast(6.0) * 0.85)).toInt().coerceIn(3, 12)

    /** Aim points (x, y, z) for the next explore hop from [cur], best first: straight, steeper, then bent either side. */
    @JvmStatic
    fun exploreAimCandidates(
        curX: Double, curY: Double, curZ: Double,
        goalX: Double, goalZ: Double,
        skyY: Double, reach: Double,
    ): List<DoubleArray> {
        val len = max(6.0, reach * 0.9)
        val gx = goalX - curX
        val gz = goalZ - curZ
        val flat = hypot(gx, gz)
        val ux = if (flat < 1.0E-6) 1.0 else gx / flat
        val uz = if (flat < 1.0E-6) 0.0 else gz / flat
        val climbNeed = skyY - curY
        val dyBase = when {
            climbNeed > 2.0 -> min(climbNeed, len * 0.55)
            climbNeed < -6.0 -> -min(-climbNeed, len * 0.3)
            else -> 0.0
        }
        val specs = listOf(
            doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, 0.2), doubleArrayOf(0.0, 0.35),
            doubleArrayOf(20.0, 0.0), doubleArrayOf(-20.0, 0.0),
            doubleArrayOf(20.0, 0.25), doubleArrayOf(-20.0, 0.25),
            doubleArrayOf(40.0, 0.2), doubleArrayOf(-40.0, 0.2),
        )
        val out = ArrayList<DoubleArray>(specs.size)
        for (sp in specs) {
            val dy = (dyBase + len * sp[1]).coerceAtMost(len * 0.8)
            // Never overshoot the goal column: the hop stops at it.
            val h = min(sqrt(max(0.0, len * len - dy * dy)), max(flat, 2.0))
            val rad = Math.toRadians(sp[0])
            val rx = ux * cos(rad) - uz * sin(rad)
            val rz = ux * sin(rad) + uz * cos(rad)
            out.add(doubleArrayOf(curX + rx * h, curY + dy, curZ + rz * h))
        }
        return out
    }

    /** One scouting goal: [index] -1 = island centre column, else the ring waypoint; [unseen] spots it faces. */
    data class ExploreGoal(val index: Int, val unseen: Int)

    /**
     * Scouting goals as one continuous circle: ring waypoints in increasing angle around the centre, starting at the
     * first one ahead of the player's own bearing, skipping waypoints closer than 16 blocks. The centre column comes
     * first only when the player is more than 24 blocks outside the ring. [ExploreGoal.unseen] counts the unseen spots
     * within 35 degrees of each goal's direction, for the log.
     */
    @JvmStatic
    fun orbitGoalsAhead(
        fromX: Double, fromZ: Double,
        centerX: Double, centerZ: Double,
        ringX: DoubleArray, ringZ: DoubleArray,
        unseenX: DoubleArray, unseenZ: DoubleArray,
    ): List<ExploreGoal> {
        fun bearing(x: Double, z: Double) = Math.atan2(z - fromZ, x - fromX)
        fun facing(tx: Double, tz: Double): Int {
            if (hypot(tx - fromX, tz - fromZ) < 1.0) return 0
            val b = bearing(tx, tz)
            var n = 0
            for (k in unseenX.indices) {
                var d = abs(bearing(unseenX[k], unseenZ[k]) - b)
                if (d > Math.PI) d = 2 * Math.PI - d
                if (d <= Math.toRadians(35.0)) n++
            }
            return n
        }
        val twoPi = 2 * Math.PI
        val playerAngle = Math.atan2(fromZ - centerZ, fromX - centerX)
        val keyed = ArrayList<Pair<Double, Int>>(ringX.size)
        var radius = 0.0
        for (i in ringX.indices) {
            radius += hypot(ringX[i] - centerX, ringZ[i] - centerZ)
            if (hypot(ringX[i] - fromX, ringZ[i] - fromZ) < 16.0) continue
            val ahead = ((Math.atan2(ringZ[i] - centerZ, ringX[i] - centerX) - playerAngle) % twoPi + twoPi) % twoPi
            keyed.add(ahead to i)
        }
        if (ringX.isNotEmpty()) radius /= ringX.size
        keyed.sortBy { it.first }
        val ring = keyed.map { ExploreGoal(it.second, facing(ringX[it.second], ringZ[it.second])) }
        val outside = hypot(fromX - centerX, fromZ - centerZ) > radius + 24.0
        return if (outside) listOf(ExploreGoal(-1, facing(centerX, centerZ))) + ring else ring
    }

    // ------------------------------------------------------------------ Planner deadlines

    const val NO_DEADLINE = Long.MAX_VALUE

    /** A deadline [ms] milliseconds after [nowNanos] ([System.nanoTime] clock). */
    @JvmStatic
    @JvmOverloads
    fun deadlineAfterMs(ms: Long, nowNanos: Long = System.nanoTime()): Long = nowNanos + ms * 1_000_000L

    @JvmStatic
    @JvmOverloads
    fun expired(deadlineNanos: Long, nowNanos: Long = System.nanoTime()): Boolean =
        deadlineNanos != NO_DEADLINE && nowNanos >= deadlineNanos

    /** The smaller of an inner search's own cap and the milliseconds left before [deadlineNanos]. */
    @JvmStatic
    @JvmOverloads
    fun capMs(capMs: Long, deadlineNanos: Long, nowNanos: Long = System.nanoTime()): Long =
        if (deadlineNanos == NO_DEADLINE) capMs else min(capMs, max(0L, (deadlineNanos - nowNanos) / 1_000_000L))
}

/** Thin adapter: traces recorded AOTV chains on the live (hybrid LOD) probe and bends blocked hops. */
object TikiRouteRepair {
    class Result(val edges: List<TikiTransitGraph.Edge>, val repairs: List<String>, val failedHop: Int, val failNote: String = "")

    /**
     * Re-traces every AOTV_CHAIN edge of [edges] against current terrain. Returns the (possibly bent) edges, or a
     * result with [Result.failedHop] >= 0 and the edge/hop that stayed blocked. Saved graph data is never touched.
     */
    fun repairEdges(
        level: ClientLevel,
        player: LocalPlayer,
        region: GateArea,
        graph: TikiTransitGraph,
        startPos: Vec3?,
        edges: List<TikiTransitGraph.Edge>,
        reach: Double,
    ): Result {
        val probe = TikiLodTerrain.hybridProbe(level)
        val hopDrop = TikiLivePlannerLogic.simulateGravityDrop(0.0, 2)
        val halfWidth = player.bbWidth * 0.5
        val tracer = TikiRouteRepairLogic.HopTracer { cx, cy, cz, airborne, ax, ay, az ->
            val lx = cx
            var ly = cy
            val lz = cz
            if (airborne) {
                ly = cy - hopDrop
                if (solidBetween(probe, cx, cy, cz, ly)) return@HopTracer null
            }
            val eyeY = ly + InstantTransmission.EYE_HEIGHT
            val dx = ax - lx
            val dy = ay + InstantTransmission.EYE_HEIGHT - eyeY
            val dz = az - lz
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < 1.0E-6) return@HopTracer null
            val t = InstantTransmission.trace(probe, lx, ly, lz, dx / len, dy / len, dz / len, reach, 0.1)
            if (!t.moved || t.distance < 4.5) return@HopTracer null
            if (region.crossesShut(Vec3(lx, ly, lz), Vec3(t.x, t.y, t.z), halfWidth, 1.8)) return@HopTracer null
            val angles = SmoothRotation.lookAt(Vec3(lx, eyeY, lz), Vec3(ax, ay + InstantTransmission.EYE_HEIGHT, az))
            TikiRouteRepairLogic.Hop(lx, ly, lz, t.x, t.y, t.z, angles.yaw, angles.pitch)
        }
        val out = ArrayList<TikiTransitGraph.Edge>(edges.size)
        val notes = ArrayList<String>(2)
        for ((idx, e) in edges.withIndex()) {
            if (e.kind != TikiTransitGraph.EdgeKind.AOTV_CHAIN || e.curve.isEmpty()) {
                out.add(e)
                continue
            }
            val from = graph.node(e.fromId)
            val sx = if (idx == 0 && startPos != null) startPos.x else from?.x
            val sy = if (idx == 0 && startPos != null) startPos.y else from?.y
            val sz = if (idx == 0 && startPos != null) startPos.z else from?.z
            if (sx == null || sy == null || sz == null) {
                out.add(e)
                continue
            }
            // Only the player's own launch is trusted; later edges start at a recorded node and keep the tree repair.
            val launchDist = if (idx == 0 && startPos != null) from?.distanceTo(sx, sy, sz) ?: Double.MAX_VALUE else Double.MAX_VALUE
            val trust = TikiRouteRepairLogic.trustsRecordedLaunch(launchDist, e.successCount, e.failCount)
            val outcome = TikiRouteRepairLogic.repairChain(sx, sy, sz, false, e.curve, reach, tracer, trust)
            val fixed = outcome.samples ?: return Result(
                edges, notes, idx * 1000 + outcome.failedHop, "edge=${e.id} hop=${outcome.failedHop} ${outcome.failNote}",
            )
            if (outcome.trustedHop >= 0) notes.add("edge=${e.id} hop=${outcome.trustedHop} trust_recorded")
            for (r in outcome.repairs) notes.add("edge=${e.id} hop=${r.hop} offset=${r.offset.lateral},${r.offset.up}")
            out.add(if (outcome.repairs.isEmpty()) e else e.copy(curve = fixed))
        }
        return Result(out, notes, -1)
    }

    private fun solidBetween(probe: EtherwarpMath.Probe, x: Double, topY: Double, z: Double, botY: Double): Boolean {
        val bx = kotlin.math.floor(x).toInt()
        val bz = kotlin.math.floor(z).toInt()
        val y0 = kotlin.math.floor(min(topY, botY)).toInt()
        val y1 = kotlin.math.floor(max(topY, botY) + 1.8).toInt()
        for (y in y0..y1) if (probe.flags(bx, y, bz) and EtherwarpMath.OBSTRUCTS != 0) return true
        return false
    }
}
