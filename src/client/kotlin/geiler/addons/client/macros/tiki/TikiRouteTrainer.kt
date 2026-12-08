package geiler.addons.client.macros.tiki

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.config.TikiCoords
import geiler.addons.client.module.ClientKeyMappingRegistrar
import geiler.addons.client.module.impl.TikiHelperModule
import geiler.addons.client.tiki.TikiLobbyState
import geiler.addons.client.tiki.TikiStacks
import geiler.addons.client.tiki.TikiTargetRules
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.util.Util
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.Random
import kotlin.math.sqrt

/** Pure selection helper for [TikiRouteTrainer], free of Minecraft types so offline checks run it directly. */
object TikiRouteTrainerLogic {
    data class PickedTarget(
        val coord: IntArray,
        val isLive: Boolean,
    )

    private fun isSame(a: IntArray, b: IntArray?): Boolean =
        b != null && b.size == 3 && a.size == 3 && a[0] == b[0] && a[1] == b[1] && a[2] == b[2]

    /**
     * Picks the next available LIVE Tiki first (closest, with slight tie-break toward transitions not yet linked in [graph])
     * so guided route training actively earns shards on real Tikis instead of visiting empty pedestals.
     * Falls back to scouting [allCoords] only when zero live Tikis are loaded.
     */
    @JvmStatic
    fun pickNextAvailableTarget(
        liveCoords: List<IntArray>,
        allCoords: List<IntArray>,
        currentCoord: IntArray?,
        playerX: Double,
        playerY: Double,
        playerZ: Double,
        graph: TikiTransitGraph?,
        seed: Long,
    ): PickedTarget? = pickNextAvailableTarget(
        loadedLiveCoords = liveCoords,
        rememberedLiveCoords = emptyList(),
        unseenCoords = emptyList(),
        allCoords = allCoords,
        currentCoord = currentCoord,
        playerX = playerX,
        playerY = playerY,
        playerZ = playerZ,
        graph = graph,
        seed = seed,
    )

    /**
     * Tiered live-first training selector: loaded LIVE -> remembered LIVE -> UNSEEN -> fallback [allCoords],
     * skipping known empty pedestals until respawns reset them.
     */
    @JvmStatic
    fun pickNextAvailableTarget(
        loadedLiveCoords: List<IntArray>,
        rememberedLiveCoords: List<IntArray>,
        unseenCoords: List<IntArray>,
        allCoords: List<IntArray>,
        currentCoord: IntArray?,
        playerX: Double,
        playerY: Double,
        playerZ: Double,
        graph: TikiTransitGraph?,
        seed: Long,
    ): PickedTarget? {
        val linkedTargets = if (currentCoord != null && currentCoord.size == 3 && graph != null) {
            graph.nodeForTiki(currentCoord[0], currentCoord[1], currentCoord[2])?.let { curNode ->
                graph.outgoingEdges(curNode.id).map { it.toId }.toHashSet()
            } ?: emptySet()
        } else {
            emptySet()
        }

        fun pickClosest(pool: List<IntArray>, isLive: Boolean): PickedTarget? {
            val filtered = pool.filter { it.size == 3 && !isSame(it, currentCoord) }
            if (filtered.isEmpty()) return null
            val picked = filtered.minByOrNull { c ->
                val dx = (c[0] + 0.5) - playerX
                val dy = (c[1] + 1.5) - playerY
                val dz = (c[2] + 0.5) - playerZ
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                val dest = graph?.nodeForTiki(c[0], c[1], c[2])
                val unlinkedBonus = if (dest == null || dest.id !in linkedTargets) -8.0 else 0.0
                dist + unlinkedBonus
            }!!
            return PickedTarget(picked, isLive = isLive)
        }

        pickClosest(loadedLiveCoords, isLive = true)?.let { return it }
        pickClosest(rememberedLiveCoords, isLive = true)?.let { return it }
        pickClosest(unseenCoords, isLive = false)?.let { return it }
        return pickNextTarget(allCoords, currentCoord, graph, seed)?.let { PickedTarget(it, isLive = false) }
    }

    /**
     * Prevents mid-flight target flip-flops:
     * - While tracking a LIVE target, stay locked until confirmed empty for >= 10 ticks (~0.5s, immune to chunk flicker).
     * - While scouting an unseen pedestal, only pivot to a newly loaded LIVE target when still > 18m out and >= 1.5s settled.
     */
    @JvmStatic
    fun shouldPivotTarget(
        activeTargetIsLive: Boolean,
        missingTicks: Int,
        distToTarget: Double,
        msSinceTargetPicked: Long,
        hasLoadedLive: Boolean,
    ): Boolean {
        if (activeTargetIsLive) return missingTicks >= 10
        return hasLoadedLive && distToTarget > 18.0 && msSinceTargetPicked >= 1_500L
    }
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

    /** Closest Tiki to the fixed spawn that has no trained spawn route yet. */
    @JvmStatic
    fun pickNextSpawnTarget(allCoords: List<IntArray>, completedSpawn: Set<String>): IntArray? =
        allCoords
            .filter { it.size == 3 && TikiPairRoutesLogic.spawnKey(it) !in completedSpawn }
            .minByOrNull { TorrhusSpawn.distanceTo(it[0] + 0.5, it[1] + 1.5, it[2] + 0.5) }

    /** Canonical directed pair identifier `"fx,fy,fz->tx,ty,tz"`. */
    @JvmStatic
    fun pairKey(from: IntArray, to: IntArray): String =
        "${from[0]},${from[1]},${from[2]}->${to[0]},${to[1]},${to[2]}"

    /** Total directed edges between every ordered pair of distinct Tiki spots (`N * (N - 1)`). */
    @JvmStatic
    fun totalDirectedPairs(coordCount: Int): Int =
        if (coordCount <= 1) 0 else coordCount * (coordCount - 1)

    /**
     * Picks the next `(origin, dest)` directed pair for `train all` using Warnsdorff-chained traversal so the
     * player smoothly chains `A -> B -> C -> ...` through every single pair (`N*(N-1)`) with minimal deadheading.
     */
    @JvmStatic
    fun pickNextAllPairsTarget(
        allCoords: List<IntArray>,
        currentCoord: IntArray?,
        completedPairs: Set<String>,
    ): Pair<IntArray, IntArray>? {
        val unique = ArrayList<IntArray>(allCoords.size)
        val seen = HashSet<String>(allCoords.size * 2)
        for (c in allCoords) {
            if (c.size != 3) continue
            val k = "${c[0]},${c[1]},${c[2]}"
            if (seen.add(k)) unique.add(c)
        }
        if (unique.size < 2) return null

        fun remOutCount(origin: IntArray): Int {
            var count = 0
            for (dest in unique) {
                if (!isSame(origin, dest) && pairKey(origin, dest) !in completedPairs) count++
            }
            return count
        }

        fun dist3(a: IntArray, b: IntArray): Double {
            val dx = (a[0] - b[0]).toDouble()
            val dy = (a[1] - b[1]).toDouble()
            val dz = (a[2] - b[2]).toDouble()
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        if (currentCoord != null && currentCoord.size == 3) {
            val outgoingDests = unique.filter { !isSame(it, currentCoord) && pairKey(currentCoord, it) !in completedPairs }
            if (outgoingDests.isNotEmpty()) {
                val bestDest = outgoingDests.minWithOrNull(
                    compareByDescending<IntArray> { remOutCount(it) }.thenBy { dist3(currentCoord, it) },
                )!!
                return currentCoord to bestDest
            }
        }

        var bestOrigin: IntArray? = null
        var bestDest: IntArray? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (origin in unique) {
            val outRem = remOutCount(origin)
            if (outRem == 0) continue
            val dest = unique
                .filter { !isSame(origin, it) && pairKey(origin, it) !in completedPairs }
                .minByOrNull { dist3(origin, it) } ?: continue
            val repos = if (currentCoord != null && currentCoord.size == 3) dist3(currentCoord, origin) else 0.0
            val score = repos - outRem * 12.0 + dist3(origin, dest) * 0.25
            if (score < bestScore) {
                bestScore = score
                bestOrigin = origin
                bestDest = dest
            }
        }
        return if (bestOrigin != null && bestDest != null) bestOrigin to bestDest else null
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
    private var trainAllMode = false
    private var repositioningToOrigin = false
    private var currentOrigin: BlockPos? = null
    private var activeTarget: BlockPos? = null
    private var activeTargetIsLive = false
    private var arrivedAtLiveTarget = false
    private var pairsCompleted = 0
    private var arrivedCooldownMs = 0L
    private var targetPickedMs = 0L
    private var missingTicks = 0
    private var scanTick = 0
    private val lobby = TikiLobbyState()
    private var lastLevel: ClientLevel? = null

    private val completedPairs = LinkedHashSet<String>()
    private val completedSpawn = LinkedHashSet<String>()
    private var spawnMode = false
    private var fixMode = false
    private val fixRemaining = LinkedHashSet<String>()
    private val fixReasons = HashMap<String, TikiPairFixLogic.Reason>()
    private var fixTotal = 0
    private var pairCheckpointJson: String? = null
    private var lastPairOrigin: BlockPos? = null
    private var lastPairTarget: BlockPos? = null
    private var lastPairKey: String? = null
    private var lastPairCheckpointJson: String? = null
    private var lastPairCompletedMs = 0L

    private val restartPairKey: KeyMapping = ClientKeyMappingRegistrar.register(
        KeyMapping(
            "key.geileraddons.tiki_train_restart",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_R,
            KeyMapping.Category.GAMEPLAY,
        ),
    )

    @JvmStatic
    fun init() {
        // Ensures restartPairKey registers during MacroRuntime.init().
    }

    @JvmStatic
    fun isTraining(): Boolean = training

    @JvmStatic
    fun isTrainAll(): Boolean = training && trainAllMode

    @JvmStatic
    fun activeTarget(): BlockPos? = if (!training) null else if (repositioningToOrigin) currentOrigin else activeTarget

    fun start(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        if (TikiCoords.size() < 2) return "Need at least 2 saved Tiki coordinates to run guided training."
        if (TikiMacro.isRunning()) TikiMacro.stop("route trainer started")
        routeName = clean
        if (!TikiRouteRecorder.isRecording() || TikiRouteRecorder.activeRouteName() != clean) {
            TikiRouteRecorder.start(clean)
        }
        TikiRouteRecorder.setPaused(false)
        val client = Minecraft.getInstance()
        val now = Util.getMillis()
        training = true
        trainAllMode = false
        spawnMode = false
        repositioningToOrigin = false
        completedPairs.clear()
        completedSpawn.clear()
        clearUndoBuffer()
        currentOrigin = null
        activeTarget = null
        activeTargetIsLive = false
        arrivedAtLiveTarget = false
        pairsCompleted = 0
        arrivedCooldownMs = 0L
        targetPickedMs = now
        missingTicks = 0
        scanTick = 0
        lastLevel = client.level
        resetLobbyState()
        client.level?.let { scanLobby(it, now) }
        val first = pickNext(null) ?: return "Could not select a training Tiki target."
        activeTarget = first.first
        activeTargetIsLive = first.second
        targetPickedMs = now
        pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
        announceTarget(first.first, isFirst = true, isLive = first.second)
        return "Guided training started on '$clean'. Travel to the highlighted beacon (prioritizing live Tikis) using your natural travel! (/ga tiki train skip | restart | stop)"
    }

    /** Starts systematic all-pairs training across every ordered Tiki pair (`N*(N-1)`) with checkpoint/restart support. */
    fun startAll(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        val allCoords = validCoords()
        if (allCoords.size < 2) return "Need at least 2 saved Tiki coordinates to run train all."
        if (TikiMacro.isRunning()) TikiMacro.stop("route trainer all started")
        routeName = clean
        if (!TikiRouteRecorder.isRecording() || TikiRouteRecorder.activeRouteName() != clean) {
            TikiRouteRecorder.start(clean)
        }
        val client = Minecraft.getInstance()
        val now = Util.getMillis()
        training = true
        trainAllMode = true
        spawnMode = false
        clearUndoBuffer()
        loadProgress(clean, allCoords)
        val totalPairs = TikiRouteTrainerLogic.totalDirectedPairs(allCoords.size)
        val curOrigin = client.player?.let { p ->
            nearestCoordAt(Vec3(p.x, p.y, p.z), ARRIVAL_RADIUS)?.let { intArrayOf(it.x, it.y, it.z) }
        }
        val next = TikiRouteTrainerLogic.pickNextAllPairsTarget(allCoords, curOrigin, completedPairs)
        if (next == null) {
            training = false
            trainAllMode = false
            TikiRouteRecorder.stop()
            return "All $totalPairs directed pairs on '$clean' are already completed! Use /ga tiki train all reset to start fresh."
        }
        val originPos = BlockPos(next.first[0], next.first[1], next.first[2])
        val targetPos = BlockPos(next.second[0], next.second[1], next.second[2])
        currentOrigin = originPos
        activeTarget = targetPos
        activeTargetIsLive = false
        arrivedAtLiveTarget = false
        pairsCompleted = completedPairs.size
        arrivedCooldownMs = 0L
        targetPickedMs = now
        missingTicks = 0
        scanTick = 0
        lastLevel = client.level

        val player = client.player
        val atOrigin = player != null && player.position().distanceTo(Vec3(originPos.x + 0.5, originPos.y + 1.5, originPos.z + 0.5)) <= ARRIVAL_RADIUS
        if (atOrigin && player != null) {
            repositioningToOrigin = false
            TikiRouteRecorder.setPaused(false)
            anchorAtOrigin(player.position(), originPos)
            pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
            announceAllPair(originPos, targetPos, progressDone(), totalPairs)
        } else {
            repositioningToOrigin = true
            TikiRouteRecorder.setPaused(true)
            pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
            announceReposition(originPos, targetPos, progressDone(), totalPairs)
        }
        TikiRouteRecorder.logTraining("train_all_start done=${completedPairs.size} total=$totalPairs atOrigin=$atOrigin")
        return "Train-All started on '$clean' (${completedPairs.size}/$totalPairs directed pairs done). Press '${restartPairKey.translatedKeyMessage.string}' or /ga tiki train restart anytime to redo the current pair."
    }

    /**
     * Guided re-train of only the pairs [TikiPairFix.scan] flags as broken. Same flow as train all: go to the origin,
     * fly to the target, save. A pair leaves the completed set and the pair store only when it becomes the active one.
     */
    fun startFix(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        val graph = TikiRouteStore.get(clean) ?: return "Route '$clean' not found."
        val allCoords = validCoords()
        if (allCoords.size < 2) return "Need at least 2 saved Tiki coordinates to run train fix."
        val valid = TikiPairRoutesLogic.validPairKeys(allCoords)
        val flagged = TikiPairFix.scan(clean, graph).filter { it.key in valid }
        if (flagged.isEmpty()) return "No broken pairs on '$clean'."
        if (TikiMacro.isRunning()) TikiMacro.stop("route trainer fix started")
        routeName = clean
        if (!TikiRouteRecorder.isRecording() || TikiRouteRecorder.activeRouteName() != clean) {
            TikiRouteRecorder.start(clean)
        }
        val client = Minecraft.getInstance()
        val now = Util.getMillis()
        training = true
        trainAllMode = true
        fixMode = true
        clearUndoBuffer()
        loadProgress(clean, allCoords)
        fixRemaining.clear()
        fixReasons.clear()
        for (f in flagged) {
            fixRemaining.add(f.key)
            fixReasons[f.key] = f.reason
        }
        fixTotal = fixRemaining.size
        TikiRouteRecorder.logTraining("train_fix_start flagged=$fixTotal reasons=${TikiPairFix.reasonCounts(flagged)}")
        val curOrigin = client.player?.let { p ->
            nearestCoordAt(Vec3(p.x, p.y, p.z), ARRIVAL_RADIUS)?.let { intArrayOf(it.x, it.y, it.z) }
        }
        val next = pickNextFixPair(curOrigin)!!
        spawnMode = next.third
        currentOrigin = next.first
        activeTarget = next.second
        activeTargetIsLive = false
        arrivedAtLiveTarget = false
        pairsCompleted = 0
        arrivedCooldownMs = 0L
        targetPickedMs = now
        missingTicks = 0
        scanTick = 0
        lastLevel = client.level
        removeForRetrain(fixKey(next.first, next.second, next.third))
        enterPair(next.first, next.second, client.player)
        return "Train-Fix started on '$clean': $fixTotal broken pairs (${TikiPairFix.reasonCounts(flagged)}). Fly each one the way you want it. (/ga tiki train fix status | stop)"
    }

    fun statusFix(name: String): String {
        if (training && fixMode) {
            return "Train-Fix: ${fixTotal - fixRemaining.size}/$fixTotal re-trained, ${fixRemaining.size} left."
        }
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        val graph = TikiRouteStore.get(clean) ?: return "Route '$clean' not found."
        val flagged = TikiPairFix.scan(clean, graph)
        return "Train-Fix '$clean': ${flagged.size} broken pairs (${TikiPairFix.reasonCounts(flagged).ifEmpty { "none" }})."
    }

    /** Read-only list of the broken pairs: one line per pair with its reason code. */
    fun listFix(name: String): List<String> {
        val clean = TikiRouteStore.clean(name) ?: return listOf("Invalid route name '$name'.")
        val graph = TikiRouteStore.get(clean) ?: return listOf("Route '$clean' not found.")
        val flagged = TikiPairFix.scan(clean, graph)
        if (flagged.isEmpty()) return listOf("No broken pairs on '$clean'.")
        val lines = ArrayList<String>()
        lines.add("${flagged.size} broken pairs on '$clean' (${TikiPairFix.reasonCounts(flagged)}):")
        for (f in flagged.take(40)) lines.add("${f.reason.name.lowercase(Locale.ROOT)}  ${f.key}")
        if (flagged.size > 40) lines.add("... and ${flagged.size - 40} more.")
        return lines
    }

    private fun fixKey(origin: BlockPos, target: BlockPos, isSpawn: Boolean): String {
        val to = intArrayOf(target.x, target.y, target.z)
        return if (isSpawn) TikiPairRoutesLogic.spawnKey(to) else TikiRouteTrainerLogic.pairKey(intArrayOf(origin.x, origin.y, origin.z), to)
    }

    /** Next pair to re-train: chained Tiki pairs first, then spawn routes. Triple of origin, target, isSpawn. */
    private fun pickNextFixPair(currentCoord: IntArray?): Triple<BlockPos, BlockPos, Boolean>? {
        val coords = validCoords()
        if (fixRemaining.any { !TikiPairRoutesLogic.isSpawnKey(it) }) {
            val doneForPick = HashSet(TikiPairRoutesLogic.validPairKeys(coords))
            doneForPick.removeAll(fixRemaining)
            TikiRouteTrainerLogic.pickNextAllPairsTarget(coords, currentCoord, doneForPick)?.let {
                return Triple(BlockPos(it.first[0], it.first[1], it.first[2]), BlockPos(it.second[0], it.second[1], it.second[2]), false)
            }
        }
        val spawnDone = HashSet<String>()
        for (c in coords) spawnDone.add(TikiPairRoutesLogic.spawnKey(c))
        spawnDone.removeAll(fixRemaining)
        return TikiRouteTrainerLogic.pickNextSpawnTarget(coords, spawnDone)?.let {
            Triple(spawnOrigin(), BlockPos(it[0], it[1], it[2]), true)
        }
    }

    /** The old route of [key] goes away right before the pair is flown again; graph edges stay. */
    private fun removeForRetrain(key: String) {
        completedPairs.remove(key)
        completedSpawn.remove(key)
        TikiPairRoutes.remove(routeName, key)
        saveProgress(routeName)
        TikiRouteRecorder.logTraining("train_fix_pair key=$key reason=${fixReasons[key]?.name?.lowercase(Locale.ROOT) ?: "unknown"}")
    }

    private fun advanceFix(doneKey: String, targetArr: IntArray, now: Long) {
        fixRemaining.remove(doneKey)
        val spawnJustDone = spawnMode
        val next = pickNextFixPair(if (spawnJustDone) null else targetArr)
        if (next == null) {
            TikiRouteRecorder.logTraining("train_fix_done total=$fixTotal")
            PlayerAlerts.chat("§6[Tiki Train-Fix] §aRe-trained all $fixTotal pairs. " + stop())
            return
        }
        spawnMode = next.third
        currentOrigin = next.first
        activeTarget = next.second
        targetPickedMs = now
        removeForRetrain(fixKey(next.first, next.second, next.third))
        pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
        val done = fixTotal - fixRemaining.size
        if (!next.third && !spawnJustDone && next.first == BlockPos(targetArr[0], targetArr[1], targetArr[2])) {
            repositioningToOrigin = false
            TikiRouteRecorder.beginPairCapture()
            PlayerAlerts.alert("§bFix $done/$fixTotal saved!", true)
            announceAllPair(next.first, next.second, done, fixTotal)
        } else {
            repositioningToOrigin = true
            TikiRouteRecorder.setPaused(true)
            PlayerAlerts.alert(if (next.third) "§eSaved! /warp torrhus for the next one" else "§eSaved! Go to next start Tiki", true)
            announceReposition(next.first, next.second, done, fixTotal)
        }
    }

    /** Starts spawn training: one trained route from the fixed Torrhus spawn to every Tiki. */
    fun startSpawn(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        val allCoords = validCoords()
        if (allCoords.isEmpty()) return "Need at least 1 saved Tiki coordinate to run train spawn."
        if (TikiMacro.isRunning()) TikiMacro.stop("route trainer spawn started")
        routeName = clean
        if (!TikiRouteRecorder.isRecording() || TikiRouteRecorder.activeRouteName() != clean) {
            TikiRouteRecorder.start(clean)
        }
        val client = Minecraft.getInstance()
        val now = Util.getMillis()
        TikiRouteStore.get(clean)?.let { g ->
            TikiPairRoutesLogic.ensureSpawnNode(g)
        }
        training = true
        trainAllMode = true
        spawnMode = true
        clearUndoBuffer()
        loadProgress(clean, allCoords)
        val next = TikiRouteTrainerLogic.pickNextSpawnTarget(allCoords, completedSpawn)
        if (next == null) {
            training = false
            trainAllMode = false
            spawnMode = false
            TikiRouteRecorder.stop()
            return "All ${allCoords.size} spawn routes on '$clean' are already trained."
        }
        currentOrigin = spawnOrigin()
        activeTarget = BlockPos(next[0], next[1], next[2])
        activeTargetIsLive = false
        arrivedAtLiveTarget = false
        pairsCompleted = completedSpawn.size
        arrivedCooldownMs = 0L
        targetPickedMs = now
        missingTicks = 0
        scanTick = 0
        lastLevel = client.level
        val atOrigin = enterPair(currentOrigin!!, activeTarget!!, client.player)
        TikiRouteRecorder.logTraining("train_spawn_start done=${completedSpawn.size} total=${allCoords.size} atOrigin=$atOrigin")
        return "Spawn training started on '$clean' (${completedSpawn.size}/${allCoords.size} spawn routes done). /warp torrhus and stand on the spawn, then travel to each beacon. Press '${restartPairKey.translatedKeyMessage.string}' or /ga tiki train restart to redo the current one."
    }

    /** Rewinds the current (or just-finished within 2.5s) training pair and guides back to its origin cleanly. */
    fun restartCurrentPair(): String {
        if (!training) return "Tiki route trainer is not running."
        val client = Minecraft.getInstance()
        val player = client.player
        val now = Util.getMillis()

        if (trainAllMode && now - lastPairCompletedMs <= 2_500L && lastPairKey != null &&
            lastPairCheckpointJson != null && lastPairOrigin != null && lastPairTarget != null
        ) {
            lastPairKey?.let { k ->
                completedPairs.remove(k)
                completedSpawn.remove(k)
                TikiPairRoutes.remove(routeName, k)
                if (fixMode) {
                    val a = currentOrigin
                    val t = activeTarget
                    if (a != null && t != null) (if (spawnMode) completedSpawn else completedPairs).add(fixKey(a, t, spawnMode))
                    fixRemaining.add(k)
                    spawnMode = TikiPairRoutesLogic.isSpawnKey(k)
                }
            }
            saveProgress(routeName)
            currentOrigin = lastPairOrigin
            activeTarget = lastPairTarget
            pairCheckpointJson = lastPairCheckpointJson
            pairsCompleted = progressDone()
            clearUndoBuffer()
        }

        val origin = currentOrigin
        val target = activeTarget
        val ckpt = pairCheckpointJson
        TikiRouteRecorder.logTraining("train_restart all=$trainAllMode from=${origin?.toShortString()} to=${target?.toShortString()}")
        if (ckpt != null) {
            restoreCheckpoint(ckpt, origin)
        }
        arrivedAtLiveTarget = false
        missingTicks = 0
        targetPickedMs = now
        if (trainAllMode && origin != null && target != null) {
            val totalPairs = progressTotal()
            val atOrigin = player != null && isAtOrigin(player.position(), origin, true)
            if (atOrigin && player != null) {
                repositioningToOrigin = false
                TikiRouteRecorder.setPaused(false)
                anchorAtOrigin(player.position(), origin)
                pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
                announceAllPair(origin, target, progressDone(), totalPairs)
            } else {
                repositioningToOrigin = true
                TikiRouteRecorder.setPaused(true)
                announceReposition(origin, target, progressDone(), totalPairs)
            }
            return "Restarted pair ${origin.x},${origin.y},${origin.z} -> ${target.x},${target.y},${target.z} (${progressDone()}/$totalPairs done)."
        }
        PlayerAlerts.chat("§6[Tiki Train] §eReset current segment checkpoint; head to §f${target?.x ?: 0}, ${target?.y ?: 0}, ${target?.z ?: 0}§e.")
        return "Restarted current training segment."
    }

    fun statusAll(): String {
        val clean = TikiRouteStore.clean(routeName) ?: routeName
        val total = TikiRouteTrainerLogic.totalDirectedPairs(validCoords().size)
        val pairs = if (training && trainAllMode) completedPairs else loadCompletedPairs(clean, validCoords()).filterNot { TikiPairRoutesLogic.isSpawnKey(it) }
        val activeStr = if (training && trainAllMode && currentOrigin != null && activeTarget != null) {
            " | active ${currentOrigin!!.x},${currentOrigin!!.y},${currentOrigin!!.z} -> ${activeTarget!!.x},${activeTarget!!.y},${activeTarget!!.z}" +
                if (repositioningToOrigin) " (returning to start)" else ""
        } else {
            ""
        }
        return "Train-All '$clean': ${pairs.size}/$total directed pairs completed$activeStr. ${spawnSummary(clean)}"
    }

    private fun spawnSummary(clean: String): String {
        val coords = validCoords()
        val done = if (training && spawnMode) completedSpawn.size else loadCompletedPairs(clean, coords).count { TikiPairRoutesLogic.isSpawnKey(it) }
        return "Spawn routes: $done/${coords.size}."
    }

    fun statusSpawn(): String {
        val clean = TikiRouteStore.clean(routeName) ?: routeName
        val active = if (training && spawnMode) {
            activeTarget?.let { " | active spawn -> ${it.x},${it.y},${it.z}" + if (repositioningToOrigin) " (returning to spawn)" else "" } ?: ""
        } else {
            ""
        }
        return "Train-Spawn '$clean': ${spawnSummary(clean)}$active Trained routes saved: ${TikiPairRoutes.count(clean)}."
    }

    fun resetAll(name: String): String {
        val clean = TikiRouteStore.clean(name) ?: return "Invalid route name '$name'."
        if (training && trainAllMode) stop()
        completedPairs.clear()
        completedSpawn.clear()
        saveProgress(clean)
        return "Cleared Train-All progress on '$clean' (recorded route graph kept; use /ga tiki route clear to wipe edges)."
    }

    fun skip(): String {
        if (!training) return "Tiki route trainer is not running. Start with /ga tiki train start."
        if (fixMode) return "Skip is not available during train fix. Use /ga tiki train stop."
        if (trainAllMode && spawnMode) {
            val all = validCoords()
            val tempDone = HashSet(completedSpawn)
            activeTarget?.let { tempDone.add(TikiPairRoutesLogic.spawnKey(intArrayOf(it.x, it.y, it.z))) }
            val next = TikiRouteTrainerLogic.pickNextSpawnTarget(all, tempDone) ?: return "No other remaining spawn routes."
            pairCheckpointJson?.let { restoreCheckpoint(it, currentOrigin) }
            currentOrigin = spawnOrigin()
            activeTarget = BlockPos(next[0], next[1], next[2])
            targetPickedMs = Util.getMillis()
            enterPair(currentOrigin!!, activeTarget!!, Minecraft.getInstance().player)
            return "Skipped to spawn -> ${next[0]},${next[1]},${next[2]}."
        }
        if (trainAllMode) {
            val all = validCoords()
            val prevOrigin = currentOrigin
            val prevTarget = activeTarget
            val tempDone = HashSet(completedPairs)
            if (prevOrigin != null && prevTarget != null) {
                tempDone.add(TikiRouteTrainerLogic.pairKey(intArrayOf(prevOrigin.x, prevOrigin.y, prevOrigin.z), intArrayOf(prevTarget.x, prevTarget.y, prevTarget.z)))
            }
            val next = TikiRouteTrainerLogic.pickNextAllPairsTarget(all, prevOrigin?.let { intArrayOf(it.x, it.y, it.z) }, tempDone)
                ?: return "No other remaining uncompleted pairs."
            val nextOrigin = BlockPos(next.first[0], next.first[1], next.first[2])
            val nextTarget = BlockPos(next.second[0], next.second[1], next.second[2])
            pairCheckpointJson?.let { restoreCheckpoint(it, prevOrigin) }
            currentOrigin = nextOrigin
            activeTarget = nextTarget
            targetPickedMs = Util.getMillis()
            val player = Minecraft.getInstance().player
            val totalPairs = progressTotal()
            val atOrigin = player != null && player.position().distanceTo(Vec3(nextOrigin.x + 0.5, nextOrigin.y + 1.5, nextOrigin.z + 0.5)) <= ARRIVAL_RADIUS
            repositioningToOrigin = !atOrigin
            TikiRouteRecorder.setPaused(!atOrigin)
            if (atOrigin && player != null) {
                anchorAtOrigin(player.position(), nextOrigin)
                pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
                announceAllPair(nextOrigin, nextTarget, progressDone(), totalPairs)
            } else {
                announceReposition(nextOrigin, nextTarget, progressDone(), totalPairs)
            }
            return "Skipped to pair ${nextOrigin.x},${nextOrigin.y},${nextOrigin.z} -> ${nextTarget.x},${nextTarget.y},${nextTarget.z}."
        }
        val next = pickNext(activeTarget) ?: return "No other Tiki coordinates available."
        activeTarget = next.first
        activeTargetIsLive = next.second
        arrivedAtLiveTarget = false
        missingTicks = 0
        targetPickedMs = Util.getMillis()
        announceTarget(next.first, isFirst = currentOrigin == null, isLive = next.second)
        return "Skipped to new target (${next.first.x}, ${next.first.y}, ${next.first.z})."
    }

    fun stop(): String {
        if (!training) return "Tiki route trainer is not running."
        training = false
        val wasAll = trainAllMode
        val doneAll = completedPairs.size
        if (fixMode) {
            // A pair stopped mid-flight keeps counting as trained: its route is derived from the graph on demand.
            val a = currentOrigin
            val t = activeTarget
            if (a != null && t != null) {
                val k = fixKey(a, t, spawnMode)
                if (k in fixRemaining) (if (spawnMode) completedSpawn else completedPairs).add(k)
            }
            saveProgress(routeName)
        }
        fixMode = false
        fixRemaining.clear()
        trainAllMode = false
        spawnMode = false
        repositioningToOrigin = false
        val completed = pairsCompleted
        currentOrigin = null
        activeTarget = null
        activeTargetIsLive = false
        arrivedAtLiveTarget = false
        missingTicks = 0
        lastLevel = null
        clearUndoBuffer()
        TikiRouteRecorder.setPaused(false)
        val recSummary = if (TikiRouteRecorder.isRecording()) TikiRouteRecorder.stop() else "Route saved."
        return if (wasAll) {
            "Stopped Train-All ($doneAll pairs recorded total). $recSummary"
        } else {
            "Stopped training after $completed transitions. $recSummary"
        }
    }

    fun tick() {
        // Drain even while idle so an old press cannot restart the first pair of the next session.
        while (restartPairKey.consumeClick()) {
            if (training) restartCurrentPair()
        }
        if (!training) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val now = Util.getMillis()
        if (level !== lastLevel) {
            lastLevel = level
            if (trainAllMode) {
                repositioningToOrigin = true
                TikiRouteRecorder.setPaused(true)
                return
            }
            resetLobbyState()
            scanLobby(level, now)
            val next = pickNext(currentOrigin)
            activeTarget = next?.first
            activeTargetIsLive = next?.second ?: false
            arrivedAtLiveTarget = false
            missingTicks = 0
            targetPickedMs = now
            if (next != null) announceTarget(next.first, isFirst = currentOrigin == null, isLive = next.second)
            return
        }
        if (now < arrivedCooldownMs) return

        if (trainAllMode) {
            tickTrainAll(player.position(), player.onGround(), now)
            return
        }

        val target = activeTarget ?: return
        if (++scanTick % 4 == 0) scanLobby(level, now)

        val targetVec = Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5)
        val distToTarget = player.position().distanceTo(targetVec)
        val withinArrival = distToTarget <= ARRIVAL_RADIUS

        if (activeTargetIsLive) {
            val loadedAndSolid = level.isLoaded(target) && !level.getBlockState(target).isAir
            val confirmedMissing = loadedAndSolid && !isSpotLive(level, target)
            missingTicks = if (confirmedMissing) missingTicks + 1 else 0
            if (withinArrival) arrivedAtLiveTarget = true
            if (arrivedAtLiveTarget && missingTicks >= 2) {
                lobby.markWoken(target.x, target.y, target.z, now)
                if (currentOrigin != null) pairsCompleted++
                currentOrigin = target
                arrivedCooldownMs = now + 900L
                arrivedAtLiveTarget = false
                missingTicks = 0
                val next = pickNext(target)
                activeTarget = next?.first
                activeTargetIsLive = next?.second ?: false
                targetPickedMs = now
                if (next != null) {
                    PlayerAlerts.alert("§bNext Live Tiki! ($pairsCompleted trained)", true)
                    announceTarget(next.first, isFirst = false, isLive = next.second)
                } else {
                    PlayerAlerts.chat("§6[Tiki Train] §aFinished! " + stop())
                }
            } else if (!arrivedAtLiveTarget &&
                TikiRouteTrainerLogic.shouldPivotTarget(true, missingTicks, distToTarget, now - targetPickedMs, false)
            ) {
                lobby.observe(target.x, target.y, target.z, false, now)
                missingTicks = 0
                val next = pickNext(currentOrigin)
                if (next != null) {
                    activeTarget = next.first
                    activeTargetIsLive = next.second
                    targetPickedMs = now
                    announceTarget(next.first, isFirst = currentOrigin == null, isLive = next.second)
                }
            }
            return
        }

        if (withinArrival) {
            if (level.isLoaded(target) && !level.getBlockState(target).isAir) {
                lobby.observe(target.x, target.y, target.z, isSpotLive(level, target), now)
            }
            if (currentOrigin != null) pairsCompleted++
            currentOrigin = target
            arrivedCooldownMs = now + 900L
            arrivedAtLiveTarget = false
            missingTicks = 0
            val next = pickNext(target)
            activeTarget = next?.first
            activeTargetIsLive = next?.second ?: false
            targetPickedMs = now
            if (next != null) {
                PlayerAlerts.alert("§bNext Tiki! ($pairsCompleted trained)", true)
                announceTarget(next.first, isFirst = false, isLive = next.second)
            } else {
                PlayerAlerts.chat("§6[Tiki Train] §aFinished! " + stop())
            }
            return
        }

        // Only pivot an active SCOUT target when still > 18m away, >= 1.5s after picking, and a real loaded LIVE Tiki appears.
        if (scanTick % 5 == 0) {
            val hasLoadedLive = scanLoadedLiveCoords(level).any { c ->
                currentOrigin == null || c[0] != currentOrigin!!.x || c[1] != currentOrigin!!.y || c[2] != currentOrigin!!.z
            }
            if (TikiRouteTrainerLogic.shouldPivotTarget(false, 0, distToTarget, now - targetPickedMs, hasLoadedLive)) {
                val livePick = pickNext(currentOrigin)
                if (livePick != null && livePick.second) {
                    activeTarget = livePick.first
                    activeTargetIsLive = true
                    arrivedAtLiveTarget = false
                    missingTicks = 0
                    targetPickedMs = now
                    announceTarget(livePick.first, isFirst = currentOrigin == null, isLive = true)
                }
            }
        }
    }

    fun renderOverlay(client: Minecraft) {
        if (!training) return
        val target = (if (repositioningToOrigin) currentOrigin else activeTarget) ?: return
        val player = client.player ?: return
        if (client.level == null) return

        val beaconColor = when {
            repositioningToOrigin -> COLOR_BEACON_ORIGIN
            activeTargetIsLive || trainAllMode -> COLOR_BEACON_LIVE
            else -> COLOR_BEACON
        }
        val box = AABB(target.x.toDouble(), target.y.toDouble(), target.z.toDouble(), target.x + 1.0, target.y + 3.5, target.z + 1.0)
        Gizmos.cuboid(box, GizmoStyle.stroke(beaconColor, 3.0f)).setAlwaysOnTop()
        val base = Vec3(target.x + 0.5, target.y + 0.5, target.z + 0.5)
        val top = Vec3(target.x + 0.5, target.y + 70.0, target.z + 0.5)
        Gizmos.line(base, top, beaconColor, 3.0f).setAlwaysOnTop()
        if (!TikiHelperModule.INSTANCE.isDrawingTrainingTracer()) {
            Gizmos.line(player.position().add(0.0, 1.0, 0.0), base.add(0.0, 1.5, 0.0), COLOR_TRACER, 1.5f).setAlwaysOnTop()
        }
    }

    private fun tickTrainAll(playerPos: Vec3, onGround: Boolean, now: Long) {
        val all = validCoords()
        val totalPairs = progressTotal()
        val origin = currentOrigin ?: return
        val target = activeTarget ?: return
        if (repositioningToOrigin) {
            if (isAtOrigin(playerPos, origin, onGround)) {
                repositioningToOrigin = false
                TikiRouteRecorder.setPaused(false)
                anchorAtOrigin(playerPos, origin)
                pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
                targetPickedMs = now
                PlayerAlerts.alert(if (spawnMode) "§aAnchored at spawn! Go to target" else "§aAnchored at Start! Go to target", true)
                announceAllPair(origin, target, progressDone(), totalPairs)
            }
            return
        }

        val distTarget = playerPos.distanceTo(Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5))
        if (distTarget <= ARRIVAL_RADIUS && (onGround || distTarget <= 3.0)) {
            val originArr = intArrayOf(origin.x, origin.y, origin.z)
            val targetArr = intArrayOf(target.x, target.y, target.z)
            val key = if (spawnMode) TikiPairRoutesLogic.spawnKey(targetArr) else TikiRouteTrainerLogic.pairKey(originArr, targetArr)
            lastPairOrigin = origin
            lastPairTarget = target
            lastPairKey = key
            lastPairCheckpointJson = pairCheckpointJson
            lastPairCompletedMs = now

            TikiRouteRecorder.anchorAtTrainingTiki(playerPos, target)
            TikiRouteStore.get(routeName)?.let { TikiRouteStore.save(it) }
            val capture = capturePairRoute(key, origin, target)
            (if (spawnMode) completedSpawn else completedPairs).add(key)
            saveProgress(routeName)
            pairsCompleted = progressDone()
            arrivedCooldownMs = now + 700L
            TikiRouteRecorder.logTraining("train_pair_saved done=$pairsCompleted total=$totalPairs pair=$key ms=${now - targetPickedMs} route=$capture")
            TikiPairMeta.record(routeName, key, now - targetPickedMs)
            if (fixMode) {
                advanceFix(key, targetArr, now)
                return
            }

            if (spawnMode) {
                val nextTarget = TikiRouteTrainerLogic.pickNextSpawnTarget(all, completedSpawn)
                if (nextTarget == null) {
                    PlayerAlerts.chat("§6[Tiki Train-Spawn] §aTrained all $totalPairs/$totalPairs spawn routes! " + stop())
                    return
                }
                val nextPos = BlockPos(nextTarget[0], nextTarget[1], nextTarget[2])
                currentOrigin = spawnOrigin()
                activeTarget = nextPos
                targetPickedMs = now
                pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
                repositioningToOrigin = true
                TikiRouteRecorder.setPaused(true)
                PlayerAlerts.alert("§eSaved! /warp torrhus for the next one", true)
                announceReposition(currentOrigin!!, nextPos, completedSpawn.size, totalPairs)
                return
            }

            val next = TikiRouteTrainerLogic.pickNextAllPairsTarget(all, targetArr, completedPairs)
            if (next == null) {
                PlayerAlerts.chat("§6[Tiki Train-All] §aCompleted all $totalPairs/$totalPairs pairs! " + stop())
                return
            }
            val nextOrigin = BlockPos(next.first[0], next.first[1], next.first[2])
            val nextTarget = BlockPos(next.second[0], next.second[1], next.second[2])
            currentOrigin = nextOrigin
            activeTarget = nextTarget
            targetPickedMs = now
            pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
            if (nextOrigin == target) {
                repositioningToOrigin = false
                TikiRouteRecorder.beginPairCapture()
                PlayerAlerts.alert("§bPair ${completedPairs.size}/$totalPairs saved!", true)
                announceAllPair(nextOrigin, nextTarget, progressDone(), totalPairs)
            } else {
                repositioningToOrigin = true
                TikiRouteRecorder.setPaused(true)
                PlayerAlerts.alert("§eSaved! Go to next start Tiki", true)
                announceReposition(nextOrigin, nextTarget, progressDone(), totalPairs)
            }
        }
    }

    private fun validCoords(): List<IntArray> = TikiCoords.all()
        .filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
        .map { intArrayOf(it.x, it.y, it.z) }

    private fun nearestCoordAt(pos: Vec3, maxDist: Double): BlockPos? {
        val maxSq = maxDist * maxDist
        var best: BlockPos? = null
        var bestSq = maxSq
        for (c in TikiCoords.all()) {
            if (TikiTargetRules.isSkippedTikiCoord(c.x, c.y, c.z)) continue
            val d = pos.distanceToSqr(c.x + 0.5, c.y + 1.5, c.z + 0.5)
            if (d <= bestSq) {
                bestSq = d
                best = c
            }
        }
        return best
    }

    private fun clearUndoBuffer() {
        lastPairOrigin = null
        lastPairTarget = null
        lastPairKey = null
        lastPairCheckpointJson = null
        lastPairCompletedMs = 0L
    }

    private fun trainAllProgressFile(name: String): Path = TikiPairRoutes.trainAllFile(name)

    private fun spawnOrigin(): BlockPos = BlockPos(Math.floor(TorrhusSpawn.X).toInt(), Math.floor(TorrhusSpawn.Y).toInt(), Math.floor(TorrhusSpawn.Z).toInt())

    private fun progressDone(): Int = if (fixMode) fixTotal - fixRemaining.size else if (spawnMode) completedSpawn.size else completedPairs.size

    private fun progressTotal(): Int =
        if (fixMode) fixTotal else if (spawnMode) validCoords().size else TikiRouteTrainerLogic.totalDirectedPairs(validCoords().size)

    /** True when [pos] stands on the pair's origin: the spawn pad in spawn mode, else within arrival range of the Tiki. */
    private fun isAtOrigin(pos: Vec3, origin: BlockPos, onGround: Boolean): Boolean {
        if (spawnMode) return TorrhusSpawn.distanceTo(pos.x, pos.y, pos.z) <= TorrhusSpawn.RADIUS && onGround
        val d = pos.distanceTo(Vec3(origin.x + 0.5, origin.y + 1.5, origin.z + 0.5))
        return d <= ARRIVAL_RADIUS && (onGround || d <= 3.0)
    }

    /** Anchors the recorder on the pair origin and starts collecting that pair's edges. */
    private fun anchorAtOrigin(pos: Vec3, origin: BlockPos) {
        TikiRouteRecorder.forgetAnchor()
        if (spawnMode) TikiRouteRecorder.anchorAtSpawn(pos) else TikiRouteRecorder.anchorAtTrainingTiki(pos, origin)
        TikiRouteRecorder.beginPairCapture()
    }

    private fun restoreCheckpoint(json: String, origin: BlockPos?) {
        if (spawnMode) {
            TikiRouteRecorder.restoreGraphJson(json, Vec3(TorrhusSpawn.X, TorrhusSpawn.Y, TorrhusSpawn.Z), null)
        } else {
            TikiRouteRecorder.restoreGraphJson(json, Minecraft.getInstance().player?.position(), origin)
        }
    }

    /** Enters a pair: anchors when the player is already on the origin, else pauses and asks to go there. */
    private fun enterPair(origin: BlockPos, target: BlockPos, player: net.minecraft.world.entity.player.Player?): Boolean {
        val atOrigin = player != null && isAtOrigin(player.position(), origin, true)
        if (atOrigin && player != null) {
            repositioningToOrigin = false
            TikiRouteRecorder.setPaused(false)
            anchorAtOrigin(player.position(), origin)
            pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
            announceAllPair(origin, target, progressDone(), progressTotal())
        } else {
            repositioningToOrigin = true
            TikiRouteRecorder.setPaused(true)
            pairCheckpointJson = TikiRouteRecorder.snapshotGraphJson()
            announceReposition(origin, target, progressDone(), progressTotal())
        }
        return atOrigin
    }

    /** Saves the just-trained pair's route (exact edges when they chain, else derived). Returns chain/derived/none. */
    private fun capturePairRoute(key: String, origin: BlockPos, target: BlockPos): String {
        val ids = TikiRouteRecorder.takePairEdges()
        val graph = TikiRouteStore.get(routeName)
        val to = graph?.nodeForTiki(target.x, target.y, target.z)
        val from = if (spawnMode) graph?.let { TikiPairRoutesLogic.findSpawnNode(it) } else graph?.nodeForTiki(origin.x, origin.y, origin.z)
        val how = if (graph == null || to == null || from == null) "none" else TikiPairRoutes.capture(routeName, graph, key, from.id, to.id, ids)
        TikiRouteRecorder.logTraining("pair_capture key=$key how=$how captured=${ids.size} saved=${TikiPairRoutes.count(routeName)}")
        return how
    }

    private fun loadProgress(name: String, coords: List<IntArray>) {
        completedPairs.clear()
        completedSpawn.clear()
        for (k in loadCompletedPairs(name, coords)) {
            if (TikiPairRoutesLogic.isSpawnKey(k)) completedSpawn.add(k) else completedPairs.add(k)
        }
    }

    private fun saveProgress(name: String) {
        val all = LinkedHashSet<String>(completedPairs)
        all.addAll(completedSpawn)
        saveCompletedPairs(name, all)
    }

    private fun loadCompletedPairs(name: String, coords: List<IntArray>): Set<String> {
        val validSet = TikiPairRoutesLogic.validPairKeys(coords)
        val file = trainAllProgressFile(name)
        if (!Files.isRegularFile(file)) return emptySet()
        return try {
            val arr = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).asJsonArray
            val out = LinkedHashSet<String>()
            for (el in arr) {
                if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                    val s = el.asString
                    if (s in validSet) out.add(s)
                }
            }
            out
        } catch (_: RuntimeException) {
            emptySet()
        } catch (_: IOException) {
            emptySet()
        }
    }

    private fun saveCompletedPairs(name: String, pairs: Set<String>) {
        try {
            val arr = JsonArray()
            for (p in pairs) arr.add(p)
            AtomicFiles.writeBytes(trainAllProgressFile(name), arr.toString().toByteArray(StandardCharsets.UTF_8))
        } catch (_: IOException) {
            // Best-effort persistence.
        }
        TikiPairRoutes.noteCompletedChanged(name)
    }

    private fun announceAllPair(origin: BlockPos, target: BlockPos, done: Int, total: Int) {
        val player = Minecraft.getInstance().player
        val distText = if (player != null) {
            val d = player.position().distanceTo(Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5))
            String.format(Locale.ROOT, " (%.0f m)", d)
        } else ""
        val keyLabel = restartPairKey.translatedKeyMessage.string
        PlayerAlerts.chat(
            "§6[Train-All ${done}/$total] §aFrom §f${origin.x},${origin.y},${origin.z} §b-> §f${target.x},${target.y},${target.z}$distText " +
                "§7[Press §e$keyLabel §7to restart]",
        )
    }

    private fun announceReposition(origin: BlockPos, nextTarget: BlockPos, done: Int, total: Int) {
        if (spawnMode) {
            PlayerAlerts.chat(
                "§6[Train-Spawn ${done}/$total] §ePaused recording — /warp torrhus and stand on the spawn " +
                    "§7(then -> ${nextTarget.x},${nextTarget.y},${nextTarget.z})",
            )
            return
        }
        PlayerAlerts.chat(
            "§6[Train-All ${done}/$total] §ePaused recording — head to start Tiki §f${origin.x},${origin.y},${origin.z} " +
                "§7(then -> ${nextTarget.x},${nextTarget.y},${nextTarget.z})",
        )
    }

    private fun isSpotLive(level: ClientLevel, coord: BlockPos): Boolean {
        val base = coord.above()
        for (i in 0 until TikiStacks.STACK_HEIGHT) {
            if (TikiStacks.isSkull(level, base.above(i))) return true
        }
        return false
    }

    private fun resetLobbyState() {
        val coords = TikiCoords.all()
            .filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
            .map { intArrayOf(it.x, it.y, it.z) }
        lobby.reset(coords)
    }

    private fun scanLobby(level: ClientLevel, now: Long) {
        val coords = TikiCoords.all().filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
        lobby.syncCoords(coords.map { intArrayOf(it.x, it.y, it.z) })
        lobby.expire(now, 120_000L)
        for (coord in coords) {
            if (!level.isLoaded(coord)) continue
            val live = isSpotLive(level, coord)
            if (!live && level.getBlockState(coord).isAir) continue
            lobby.observe(coord.x, coord.y, coord.z, live, now)
        }
    }

    private fun scanLoadedLiveCoords(level: ClientLevel?): List<IntArray> {
        if (level == null) return emptyList()
        return TikiCoords.all()
            .filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
            .filter { level.isLoaded(it) && isSpotLive(level, it) }
            .map { intArrayOf(it.x, it.y, it.z) }
    }

    private fun pickNext(exclude: BlockPos?): Pair<BlockPos, Boolean>? {
        val client = Minecraft.getInstance()
        val player = client.player
        val level = client.level
        val loadedLive = scanLoadedLiveCoords(level)
        val rememberedLive = lobby.liveSpots()
        val unseen = lobby.unseenSpots()
        val all = TikiCoords.all()
            .filterNot { TikiTargetRules.isSkippedTikiCoord(it.x, it.y, it.z) }
            .map { intArrayOf(it.x, it.y, it.z) }
        val graph = TikiRouteStore.get(routeName)
        val cur = exclude?.let { intArrayOf(it.x, it.y, it.z) }
        val px = player?.x ?: 0.0
        val py = player?.y ?: 135.0
        val pz = player?.z ?: 0.0
        val picked = TikiRouteTrainerLogic.pickNextAvailableTarget(
            loadedLive, rememberedLive, unseen, all, cur, px, py, pz, graph, System.nanoTime(),
        ) ?: return null
        return BlockPos(picked.coord[0], picked.coord[1], picked.coord[2]) to picked.isLive
    }

    private fun announceTarget(target: BlockPos, isFirst: Boolean, isLive: Boolean) {
        val player = Minecraft.getInstance().player
        val distText = if (player != null) {
            val d = player.position().distanceTo(Vec3(target.x + 0.5, target.y + 1.5, target.z + 0.5))
            String.format(Locale.ROOT, " (%.0f m)", d)
        } else ""
        val kindTag = if (isLive) "§a[LIVE]" else "§b[SCOUT]"
        val verb = if (isFirst) "Go to starting Tiki" else "Now travel to Tiki"
        PlayerAlerts.chat("§6[Tiki Train] $kindTag §b$verb §f${target.x}, ${target.y}, ${target.z}$distText §7[trained: $pairsCompleted]")
    }

    private const val ARRIVAL_RADIUS = 5.5
    private const val COLOR_BEACON = 0xFF22D3EE.toInt()
    private const val COLOR_BEACON_ORIGIN = 0xFFFACC15.toInt()
    private const val COLOR_BEACON_LIVE = 0xFF4ADE80.toInt()
    private const val COLOR_TRACER = 0xAAFFD24A.toInt()
}
