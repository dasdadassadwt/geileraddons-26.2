package geiler.addons.client.macros.tiki

import geiler.addons.client.config.TikiCoords
import geiler.addons.client.location.TorrhusPresence
import geiler.addons.client.macros.input.TeleportDetect
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.tiki.TikiStacks
import geiler.addons.client.tiki.TikiTargetRules
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Passive auto-recorder for Torrhus Canyon Tiki routes AND skull/combat calibration telemetry.
 *
 * While recording, the player simply hunts Tikis normally:
 * - Every Etherwarp (AOTV + sneak + right-click + server position jump) becomes an [TikiTransitGraph.EdgeKind.ETHERWARP] edge.
 * - Rapid standing AOTV Instant Transmissions within [CHAIN_WINDOW_MS] (or while airborne) group into a single
 *   curved [TikiTransitGraph.EdgeKind.AOTV_CHAIN] edge with intermediate 3D waypoints, look angles and inter-click timing.
 * - Ground walks between anchors become [TikiTransitGraph.EdgeKind.WALK] edges.
 * - Clicking a Tiki skull or waking a Tiki binds the current node as a [TikiTransitGraph.NodeKind.TIKI_SPOT] anchor.
 * - Every skull click and server skull block-update is paired to measure Hypixel's actual skull update latency and
 *   rotation-cooldown drop rate, alongside wake -> spawn -> hit -> black-hole -> capture timings.
 */
object TikiRouteRecorder {
    private const val CHAIN_WINDOW_MS = 850L
    private const val MAX_PAIR_EDGES = 256
    private const val CLICK_MATCH_WINDOW_MS = 650L
    private const val TELEPORT_MIN_BLOCKS = 2.0
    private const val ETHERWARP_MIN_BLOCKS = 2.5
    private const val WALK_EDGE_MIN_BLOCKS = 3.0
    private const val SKULL_UPDATE_TIMEOUT_MS = 500L
    private const val AWAKENED_TEXT = "Looks like you woke the Tiki up!"

    private val diagnostics = ModuleDiagnostics(Category.HUNTING_MACRO, { "Tiki Recorder" })

    @Volatile
    private var recording = false

    @Volatile
    private var paused = false
    private var activeGraph: TikiTransitGraph? = null
    private var lastAnchor: TikiTransitGraph.Node? = null
    private var lastAnchorAtMs = 0L

    // Recent AOTV right-click context used to classify incoming ClientboundPlayerPositionPacket jumps.
    private var lastTeleportClickMs = 0L
    private var lastTeleportClickSneak = false
    private var lastTeleportClickYaw = 0f
    private var lastTeleportClickPitch = 0f
    private var lastTeleportClickFrom: Vec3? = null

    // Active mid-air / rapid Instant Transmission curved chain accumulator.
    private var chainOriginNode: TikiTransitGraph.Node? = null
    private var chainStartedMs = 0L
    private var chainLastHopMs = 0L
    private val chainSamples = ArrayList<TikiTransitGraph.CurveSample>()

    // Walk breadcrumbs between anchors.
    private var lastWalkPos: Vec3? = null
    private val walkBreadcrumbs = ArrayList<TikiTransitGraph.CurveSample>()

    // Pre-move snapshot for ClientPacketListenerMixin before/after pair.
    private var moveBeforePos: Vec3? = null

    // Calibration telemetry: skull click delay + cooldown drops + combat timing.
    private data class PendingSkullClick(
        val timeMs: Long,
        val pos: BlockPos,
        val rightClick: Boolean,
        val rotBefore: Int,
        val sneaking: Boolean,
        val held: String,
    )

    private val pendingSkullClicks = ArrayDeque<PendingSkullClick>()
    private val skullDelaysMs = ArrayList<Long>()
    private var skullClicksTotal = 0
    private var skullClicksEaten = 0
    private val aotvGapsMs = ArrayList<Long>()
    private val spawnDelaysMs = ArrayList<Long>()

    private var awakenedAtMs = 0L
    private var awakenedCoord: BlockPos? = null
    private var spawnedEntitySeenAtMs = 0L
    private var firstHitAtMs = 0L
    private var blackHoleClickAtMs = 0L
    private var secondHitAtMs = 0L
    private var sessionNodesAdded = 0
    private var sessionEdgesAdded = 0

    // Edge ids touched since the current training pair began (bounded; used by TikiPairRoutes).
    private val pairEdgeIds = ArrayList<Int>()

    @JvmStatic
    fun isRecording(): Boolean = recording

    @JvmStatic
    fun activeRouteName(): String? = activeGraph?.name

    fun setPaused(pause: Boolean) {
        if (!recording) return
        paused = pause
        if (pause) {
            chainOriginNode = null
            chainSamples.clear()
            walkBreadcrumbs.clear()
            pendingSkullClicks.clear()
            moveBeforePos = null
        } else {
            val p = Minecraft.getInstance().player
            lastWalkPos = p?.position()
            lastAnchorAtMs = Util.getMillis()
        }
    }

    fun snapshotGraphJson(): String? = activeGraph?.toJson()

    /** Drops the stale anchor so the next anchor never records a walk from it. */
    fun forgetAnchor() {
        lastAnchor = null
    }

    /** Starts collecting the edge ids of one training pair. */
    fun beginPairCapture() = pairEdgeIds.clear()

    /** Returns the edge ids recorded since [beginPairCapture] and clears them. */
    fun takePairEdges(): List<Int> {
        val out = ArrayList(pairEdgeIds)
        pairEdgeIds.clear()
        return out
    }

    private fun notePairEdge(id: Int) {
        if (pairEdgeIds.size < MAX_PAIR_EDGES) pairEdgeIds.add(id)
    }

    /** Anchors on the fixed Torrhus spawn (never adds a walk edge: the player warped in). */
    fun anchorAtSpawn(playerPos: Vec3) {
        if (!recording || paused) return
        val graph = activeGraph ?: return
        val now = Util.getMillis()
        if (chainSamples.isNotEmpty()) flushActiveChain(playerPos, now)
        val node = TikiPairRoutesLogic.ensureSpawnNode(graph)
        lastAnchor = node
        lastAnchorAtMs = now
        walkBreadcrumbs.clear()
        lastWalkPos = playerPos
    }

    /** Guided-trainer progress goes into the recorder log, which is open for the whole training session. */
    fun logTraining(message: String) = diagnostics.event(message)

    fun restoreGraphJson(json: String, anchorPos: Vec3?, originTiki: BlockPos?): Boolean {
        val graph = activeGraph ?: return false
        val parsed = TikiTransitGraph.fromJson(json) ?: return false
        graph.replaceWith(parsed)
        TikiRouteStore.save(graph)
        chainOriginNode = null
        chainSamples.clear()
        walkBreadcrumbs.clear()
        pendingSkullClicks.clear()
        pairEdgeIds.clear()
        moveBeforePos = null
        val now = Util.getMillis()
        lastAnchor = when {
            originTiki != null -> graph.nodeForTiki(originTiki.x, originTiki.y, originTiki.z)
            anchorPos != null -> graph.nearestNode(anchorPos.x, anchorPos.y, anchorPos.z, 6.0)
            else -> null
        } ?: anchorPos?.let {
            graph.addOrMergeNode(
                it.x, it.y, it.z,
                if (originTiki != null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.SPAWN,
                originTiki?.let { c -> intArrayOf(c.x, c.y, c.z) },
            )
        }
        lastAnchorAtMs = now
        lastWalkPos = anchorPos
        diagnostics.event("train_pair_rollback nodes=${graph.nodes().size} edges=${graph.edges().size}")
        return true
    }

    fun anchorAtTrainingTiki(playerPos: Vec3, coord: BlockPos) {
        if (!recording || paused) return
        anchorAtTiki(playerPos, coord, Util.getMillis())
    }

    fun start(routeName: String): String {
        val clean = TikiRouteStore.clean(routeName) ?: return "Invalid route name '$routeName'."
        val graph = TikiRouteStore.getOrCreate(clean) ?: return "Could not open route '$clean'."
        TikiRouteStore.snapshotForUndo(graph)
        activeGraph = graph
        recording = true
        paused = false
        resetRuntimeState()

        val client = Minecraft.getInstance()
        val player = client.player
        if (player != null) {
            val nearTiki = nearestTikiCoord(player.position(), 6.0)
            val kind = if (nearTiki != null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.SPAWN
            val tikiArr = nearTiki?.let { intArrayOf(it.x, it.y, it.z) }
            val startNode = graph.addOrMergeNode(player.x, player.y, player.z, kind, tikiArr)
            lastAnchor = startNode
            lastAnchorAtMs = Util.getMillis()
            lastWalkPos = player.position()
        }
        diagnostics.enable("route=$clean existingNodes=${graph.nodes().size} existingEdges=${graph.edges().size}")
        return "Recording Tiki route '$clean' (existing: ${graph.nodes().size} nodes, ${graph.edges().size} edges). Just play Tikis normally; /ga tiki record stop when done."
    }

    fun stop(): String {
        if (!recording) return "Tiki recorder is not running."
        val client = Minecraft.getInstance()
        val player = client.player
        val now = Util.getMillis()
        if (player != null) flushActiveChain(player.position(), now)
        expireSkullClicks(now + SKULL_UPDATE_TIMEOUT_MS + 1L)

        val graph = activeGraph
        recording = false
        paused = false
        if (graph != null) TikiRouteStore.save(graph)

        val summary = buildCalibrationSummary(graph)
        diagnostics.event("STOP $summary")
        diagnostics.disable()
        resetRuntimeState()
        return summary
    }

    fun status(): String {
        if (!recording) return "Recorder idle."
        val g = activeGraph
        return "Recording '${g?.name ?: "?"}': nodes=${g?.nodes()?.size ?: 0} edges=${g?.edges()?.size ?: 0} " +
            "chainHops=${chainSamples.size} skullSamples=${skullDelaysMs.size} eaten=$skullClicksEaten"
    }

    /** Called every client tick while enabled/connected. */
    fun tick() {
        if (!recording || paused) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val now = Util.getMillis()
        diagnostics.advance()

        expireSkullClicks(now)

        // Close an AOTV chain once the player settles on the ground past CHAIN_WINDOW_MS.
        if (chainSamples.isNotEmpty() && player.onGround() && now - chainLastHopMs > CHAIN_WINDOW_MS) {
            flushActiveChain(player.position(), now)
        }

        // Record coarse walk breadcrumbs between anchors when walking on the ground.
        if (chainSamples.isEmpty() && player.onGround()) {
            val prev = lastWalkPos
            val cur = player.position()
            if (prev == null || prev.distanceTo(cur) >= 4.0) {
                if (walkBreadcrumbs.size < 48) {
                    walkBreadcrumbs.add(TikiTransitGraph.CurveSample(cur.x, cur.y, cur.z, TikiTransitGraph.normalizeYaw(player.yRot), player.xRot, 0L))
                }
                lastWalkPos = cur
            }
        }

        // Track Tiki entity spawn latency right after "Looks like you woke the Tiki up!".
        if (awakenedAtMs > 0L && spawnedEntitySeenAtMs == 0L) {
            if (now - awakenedAtMs > 4_000L) {
                awakenedAtMs = 0L
                awakenedCoord = null
            } else {
                val coord = awakenedCoord
                val box = if (coord != null) {
                    net.minecraft.world.phys.AABB(coord).inflate(10.0)
                } else {
                    player.boundingBox.inflate(10.0)
                }
                val found = level.getEntities(player, box) { e ->
                    e is LivingEntity && e.isAlive &&
                        geiler.addons.client.macros.killer.MobNames.rawNames(level, e).any { TikiTargetRules.isTikiName(it) }
                }.firstOrNull()
                if (found != null) {
                    spawnedEntitySeenAtMs = now
                    val delta = now - awakenedAtMs
                    spawnDelaysMs.add(delta)
                    diagnostics.event("tiki_spawn delayMs=$delta name='${geiler.addons.client.macros.killer.MobNames.nameOf(level, found)}'")
                }
            }
        }

        diagnostics.status { suppressed ->
            "recording=true route='${activeGraph?.name ?: ""}' nodes=${activeGraph?.nodes()?.size ?: 0} " +
                "edges=${activeGraph?.edges()?.size ?: 0} skullSamples=${skullDelaysMs.size} suppressed=$suppressed"
        }
    }

    /** Hooked from MinecraftMixin.startAttack / startUseItem HEAD. */
    @JvmStatic
    fun onClick(rightClick: Boolean) {
        if (!recording || paused) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val now = Util.getMillis()
        val held = player.mainHandItem
        val heldName = SkyblockItems.realName(held)
        val heldId = SkyblockItems.skyBlockId(held)

        // 1. Detect AOTV / Etherwarp right-clicks so the upcoming server position packet can be classified accurately.
        if (rightClick) {
            val tp = TeleportDetect.find(player)
            if (tp != null && tp.slot == player.inventory.selectedSlot) {
                lastTeleportClickMs = now
                lastTeleportClickSneak = player.isShiftKeyDown
                lastTeleportClickYaw = player.yRot
                lastTeleportClickPitch = player.xRot
                lastTeleportClickFrom = player.position()
            }
            if (TikiTargetRules.isBlackHoleItem(heldName, heldId) && awakenedAtMs > 0L && blackHoleClickAtMs == 0L) {
                blackHoleClickAtMs = now
                val sinceHit1 = if (firstHitAtMs > 0L) now - firstHitAtMs else -1L
                diagnostics.event("combat_bh_click sinceHit1Ms=$sinceHit1 sinceWakeMs=${now - awakenedAtMs} pitch=${fmt(player.xRot.toDouble())}")
            }
        }

        // 2. Detect left-clicks on a woken Tiki entity for combat timing telemetry.
        val hit = client.hitResult
        if (!rightClick && hit is EntityHitResult && awakenedAtMs > 0L) {
            val e = hit.entity
            if (geiler.addons.client.macros.killer.MobNames.rawNames(level, e).any { TikiTargetRules.isTikiName(it) }) {
                val hp = geiler.addons.client.macros.killer.MobNames.healthFraction(level, e)
                if (firstHitAtMs == 0L) {
                    firstHitAtMs = now
                    diagnostics.event("combat_hit1 sinceSpawnMs=${if (spawnedEntitySeenAtMs > 0L) now - spawnedEntitySeenAtMs else -1L} hp=${fmt(hp)}")
                } else if (blackHoleClickAtMs > 0L && secondHitAtMs == 0L) {
                    secondHitAtMs = now
                    diagnostics.event("combat_hit2 sinceBhMs=${now - blackHoleClickAtMs} hp=${fmt(hp)}")
                }
            }
        }

        // 3. Detect clicks on Tiki skulls: binds current anchor to that Tiki coordinate & records skull latency telemetry.
        if (hit is BlockHitResult) {
            val pos = hit.blockPos
            val state = level.getBlockState(pos)
            if (state.block is AbstractSkullBlock) {
                val rot = if (state.hasProperty(SkullBlock.ROTATION)) state.getValue(SkullBlock.ROTATION) else -1
                skullClicksTotal++
                pendingSkullClicks.addLast(
                    PendingSkullClick(now, pos.immutable(), rightClick, rot, player.isShiftKeyDown, heldName.ifBlank { "empty" }),
                )
                diagnostics.event(
                    "skull_click kind=${if (rightClick) "R" else "L"} pos=${pos.x},${pos.y},${pos.z} rot=$rot " +
                        "sneak=${player.isShiftKeyDown} held='${heldName.ifBlank { "empty" }}'",
                )
                val tikiCoord = nearestTikiCoord(Vec3.atCenterOf(pos), 4.0)
                if (tikiCoord != null) {
                    anchorAtTiki(player.position(), tikiCoord, now)
                }
            }
        }
    }

    /** Hooked from BlockChangeBus.onServerBlockChange. */
    @JvmStatic
    fun onBlockChange(pos: BlockPos, oldState: BlockState?, newState: BlockState) {
        if (!recording || paused || pendingSkullClicks.isEmpty()) return
        val now = Util.getMillis()
        val oldIsSkull = oldState != null && oldState.block is AbstractSkullBlock
        val newIsSkull = newState.block is AbstractSkullBlock
        if (!oldIsSkull && !newIsSkull) return
        val newRot = if (newIsSkull && newState.hasProperty(SkullBlock.ROTATION)) newState.getValue(SkullBlock.ROTATION) else -1
        val oldRot = if (oldIsSkull && oldState.hasProperty(SkullBlock.ROTATION)) oldState.getValue(SkullBlock.ROTATION) else -1

        // Match the oldest pending click on the same X/Z Tiki column (clicking one skull also rotates its companion!).
        val iterator = pendingSkullClicks.iterator()
        while (iterator.hasNext()) {
            val click = iterator.next()
            if (click.pos.x == pos.x && click.pos.z == pos.z && kotlin.math.abs(click.pos.y - pos.y) <= 2) {
                val delay = now - click.timeMs
                if (delay in 1L..SKULL_UPDATE_TIMEOUT_MS) {
                    skullDelaysMs.add(delay)
                    diagnostics.event(
                        "skull_update pos=${pos.x},${pos.y},${pos.z} rot=$oldRot->$newRot delayMs=$delay " +
                            "clickKind=${if (click.rightClick) "R" else "L"} sneak=${click.sneaking}",
                    )
                    iterator.remove()
                    break
                }
            }
        }
    }

    /** Hooked from ClientPacketListenerMixin.handleMovePlayer BEFORE vanilla applies the move. */
    @JvmStatic
    fun beforeServerMove() {
        if (!recording || paused) return
        moveBeforePos = Minecraft.getInstance().player?.position()
    }

    /** Hooked from ClientPacketListenerMixin.handleMovePlayer AFTER vanilla applies the move. */
    @JvmStatic
    fun afterServerMove() {
        if (!recording || paused) {
            moveBeforePos = null
            return
        }
        val before = moveBeforePos ?: return
        moveBeforePos = null
        val player = Minecraft.getInstance().player ?: return
        val after = player.position()
        val dist = before.distanceTo(after)
        val now = Util.getMillis()
        if (dist < TELEPORT_MIN_BLOCKS || now - lastTeleportClickMs > CLICK_MATCH_WINDOW_MS) return

        val graph = activeGraph ?: return
        if (lastTeleportClickSneak && dist >= ETHERWARP_MIN_BLOCKS) {
            // Close any pending AOTV chain first, then record an explicit ETHERWARP edge.
            if (chainSamples.isNotEmpty()) flushActiveChain(before, now)
            val fromNode = ensureDepartureNode(graph, before, now)
            val nearTiki = nearestTikiCoord(after, 5.0)
            val toKind = if (nearTiki != null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.JUNCTION
            val toNode = graph.addOrMergeNode(after.x, after.y, after.z, toKind, nearTiki?.let { intArrayOf(it.x, it.y, it.z) })
            val floorX = floor(after.x).toInt()
            val floorY = floor(after.y - 0.1).toInt()
            val floorZ = floor(after.z).toInt()
            val edge = graph.addOrUpdateEdge(
                fromId = fromNode.id,
                toId = toNode.id,
                kind = TikiTransitGraph.EdgeKind.ETHERWARP,
                costSeconds = 0.6,
                targetFloorX = floorX,
                targetFloorY = floorY,
                targetFloorZ = floorZ,
                aimX = floorX + 0.5,
                aimY = floorY + 1.0,
                aimZ = floorZ + 0.5,
            )
            if (edge != null) {
                sessionEdgesAdded++
                notePairEdge(edge.id)
            }
            lastAnchor = toNode
            lastAnchorAtMs = now
            walkBreadcrumbs.clear()
            lastWalkPos = after
            diagnostics.event("rec_etherwarp from=${fromNode.id} to=${toNode.id} dist=${fmt(dist)} floor=$floorX,$floorY,$floorZ")
        } else {
            // Standing Instant Transmission: start or extend an AOTV_CHAIN curved spam arc!
            if (chainSamples.isEmpty()) {
                chainOriginNode = ensureDepartureNode(graph, before, now)
                chainStartedMs = now
                chainLastHopMs = now
                chainSamples.add(
                    TikiTransitGraph.CurveSample(after.x, after.y, after.z, TikiTransitGraph.normalizeYaw(lastTeleportClickYaw), lastTeleportClickPitch, 150L),
                )
            } else {
                val gap = (now - chainLastHopMs).coerceIn(40L, 1500L)
                aotvGapsMs.add(gap)
                chainLastHopMs = now
                if (chainSamples.size < 48) {
                    chainSamples.add(
                        TikiTransitGraph.CurveSample(after.x, after.y, after.z, TikiTransitGraph.normalizeYaw(lastTeleportClickYaw), lastTeleportClickPitch, gap),
                    )
                }
            }
            diagnostics.event(
                "rec_aotv_hop hops=${chainSamples.size} dist=${fmt(dist)} yaw=${fmt(TikiTransitGraph.normalizeYaw(lastTeleportClickYaw).toDouble())} " +
                    "pitch=${fmt(lastTeleportClickPitch.toDouble())} at=${fmt(after.x)},${fmt(after.y)},${fmt(after.z)}",
            )
        }
    }

    /** Hooked from GeilerAddonsClient chat listener. */
    @JvmStatic
    fun onChatMessage(raw: String?) {
        if (!recording || raw.isNullOrBlank()) return
        val plain = ChatText.plain(raw)
        val now = Util.getMillis()
        val player = Minecraft.getInstance().player
        if (plain.contains(AWAKENED_TEXT) && player != null) {
            val coord = nearestTikiCoord(player.position(), 8.0)
            awakenedAtMs = now
            awakenedCoord = coord
            spawnedEntitySeenAtMs = 0L
            firstHitAtMs = 0L
            blackHoleClickAtMs = 0L
            secondHitAtMs = 0L
            if (coord != null) anchorAtTiki(player.position(), coord, now)
            diagnostics.event("tiki_awakened coord=${coord?.let { "${it.x},${it.y},${it.z}" } ?: "unknown"}")
        } else if (TikiTargetRules.isCaptureChat(plain) && awakenedAtMs > 0L) {
            diagnostics.event(
                "tiki_captured totalMs=${now - awakenedAtMs} sinceHit2Ms=${if (secondHitAtMs > 0L) now - secondHitAtMs else -1L} " +
                    "sinceBhMs=${if (blackHoleClickAtMs > 0L) now - blackHoleClickAtMs else -1L}",
            )
            awakenedAtMs = 0L
            awakenedCoord = null
        }
    }

    private fun anchorAtTiki(playerPos: Vec3, coord: BlockPos, now: Long) {
        val graph = activeGraph ?: return
        if (chainSamples.isNotEmpty()) flushActiveChain(playerPos, now)
        val beforeCount = graph.nodes().size
        val node = graph.addOrMergeNode(
            playerPos.x, playerPos.y, playerPos.z,
            TikiTransitGraph.NodeKind.TIKI_SPOT,
            intArrayOf(coord.x, coord.y, coord.z),
        )
        if (graph.nodes().size > beforeCount) sessionNodesAdded++
        val prev = lastAnchor
        if (prev != null && prev.id != node.id) {
            val dist = prev.distanceTo(node.x, node.y, node.z)
            val secs = ((now - lastAnchorAtMs) / 1000.0).coerceIn(0.4, 30.0)
            if (dist >= WALK_EDGE_MIN_BLOCKS && TikiTransitGraph.isWalkEdgePlausible(prev, node) &&
                TikiPairRoutesLogic.isWalkSpeedPlausible(dist, secs)
            ) {
                val edge = graph.addOrUpdateEdge(
                    fromId = prev.id,
                    toId = node.id,
                    kind = TikiTransitGraph.EdgeKind.WALK,
                    costSeconds = secs,
                    curve = walkBreadcrumbs.toList(),
                )
                if (edge != null) {
                    sessionEdgesAdded++
                    notePairEdge(edge.id)
                }
                diagnostics.event("rec_walk from=${prev.id} to=${node.id} dist=${fmt(dist)} secs=${fmt(secs)}")
            }
        }
        lastAnchor = node
        lastAnchorAtMs = now
        walkBreadcrumbs.clear()
        lastWalkPos = playerPos
    }

    private fun ensureDepartureNode(graph: TikiTransitGraph, pos: Vec3, now: Long): TikiTransitGraph.Node {
        val prev = lastAnchor
        if (prev != null && prev.distanceTo(pos.x, pos.y, pos.z) <= 4.0) return prev
        val client = Minecraft.getInstance()
        val level = client.level
        val floor = if (level != null) TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(pos.x, pos.y, pos.z)) else null
        val grounded = floor != null && kotlin.math.abs(pos.y - (floor.y + 1.0)) <= 1.8
        val nodeY = if (grounded) floor.y + 1.0 else pos.y
        val nearTiki = nearestTikiCoord(pos, 5.0)
        val kind = if (nearTiki != null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.JUNCTION
        val beforeCount = graph.nodes().size
        val depart = graph.addOrMergeNode(pos.x, nodeY, pos.z, kind, nearTiki?.let { intArrayOf(it.x, it.y, it.z) })
        if (graph.nodes().size > beforeCount) sessionNodesAdded++
        val departSecs = ((now - lastAnchorAtMs) / 1000.0).coerceIn(0.4, 30.0)
        if (grounded && prev != null && prev.id != depart.id &&
            prev.distanceTo(depart.x, depart.y, depart.z) >= WALK_EDGE_MIN_BLOCKS &&
            TikiTransitGraph.isWalkEdgePlausible(prev, depart) &&
            TikiPairRoutesLogic.isWalkSpeedPlausible(prev.distanceTo(depart.x, depart.y, depart.z), departSecs)
        ) {
            val secs = departSecs
            val edge = graph.addOrUpdateEdge(
                fromId = prev.id,
                toId = depart.id,
                kind = TikiTransitGraph.EdgeKind.WALK,
                costSeconds = secs,
                curve = walkBreadcrumbs.toList(),
            )
            if (edge != null) {
                sessionEdgesAdded++
                notePairEdge(edge.id)
            }
        }
        walkBreadcrumbs.clear()
        lastWalkPos = pos
        return depart
    }

    private fun flushActiveChain(landPos: Vec3, now: Long) {
        val graph = activeGraph ?: return
        val origin = chainOriginNode ?: return
        if (chainSamples.isEmpty()) return
        val level = Minecraft.getInstance().level
        val floor = if (level != null) TikiLivePlanner.findSolidFloorAt(level, BlockPos.containing(landPos.x, landPos.y, landPos.z)) else null
        val grounded = floor != null && kotlin.math.abs(landPos.y - (floor.y + 1.0)) <= 2.2
        val nearTiki = if (grounded) nearestTikiCoord(landPos, 5.0) else null
        val toKind = if (nearTiki != null) TikiTransitGraph.NodeKind.TIKI_SPOT else TikiTransitGraph.NodeKind.JUNCTION
        val beforeCount = graph.nodes().size
        val dest = graph.addOrMergeNode(landPos.x, landPos.y, landPos.z, toKind, nearTiki?.let { intArrayOf(it.x, it.y, it.z) })
        if (graph.nodes().size > beforeCount) sessionNodesAdded++
        val durationSec = ((chainLastHopMs - chainStartedMs).coerceAtLeast(150L) / 1000.0) + 0.25
        val edge = graph.addOrUpdateEdge(
            fromId = origin.id,
            toId = dest.id,
            kind = TikiTransitGraph.EdgeKind.AOTV_CHAIN,
            costSeconds = durationSec,
            curve = chainSamples.toList(),
            corridorRadius = 2.5,
        )
        if (edge != null) {
            sessionEdgesAdded++
            notePairEdge(edge.id)
        }
        diagnostics.event("rec_aotv_chain from=${origin.id} to=${dest.id} hops=${chainSamples.size} secs=${fmt(durationSec)}")
        lastAnchor = dest
        lastAnchorAtMs = now
        chainOriginNode = null
        chainSamples.clear()
        walkBreadcrumbs.clear()
        lastWalkPos = landPos
    }

    private fun expireSkullClicks(now: Long) {
        while (pendingSkullClicks.isNotEmpty() && now - pendingSkullClicks.first().timeMs > SKULL_UPDATE_TIMEOUT_MS) {
            val stale = pendingSkullClicks.removeFirst()
            skullClicksEaten++
            diagnostics.event("skull_click_eaten kind=${if (stale.rightClick) "R" else "L"} pos=${stale.pos.x},${stale.pos.y},${stale.pos.z} rot=${stale.rotBefore}")
        }
    }

    private fun nearestTikiCoord(pos: Vec3, maxDist: Double): BlockPos? {
        val maxSq = maxDist * maxDist
        var best: BlockPos? = null
        var bestSq = maxSq
        for (coord in TikiCoords.all()) {
            val d = pos.distanceToSqr(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5)
            if (d <= bestSq) {
                bestSq = d
                best = coord
            }
        }
        return best
    }

    private fun buildCalibrationSummary(graph: TikiTransitGraph?): String {
        val skullStat = if (skullDelaysMs.isEmpty()) {
            "none"
        } else {
            val sorted = skullDelaysMs.sorted()
            val med = sorted[sorted.size / 2]
            val p90 = sorted[((sorted.size - 1) * 0.9).toInt()]
            "median=${med}ms p90=${p90}ms (n=${sorted.size}, eaten=$skullClicksEaten/$skullClicksTotal)"
        }
        val aotvStat = if (aotvGapsMs.isEmpty()) {
            "none"
        } else {
            val sorted = aotvGapsMs.sorted()
            "median=${sorted[sorted.size / 2]}ms (n=${sorted.size})"
        }
        val spawnStat = if (spawnDelaysMs.isEmpty()) "none" else "${spawnDelaysMs.average().toInt()}ms (n=${spawnDelaysMs.size})"
        return "Saved route '${graph?.name ?: "?"}': ${graph?.nodes()?.size ?: 0} nodes (+$sessionNodesAdded), " +
            "${graph?.edges()?.size ?: 0} edges (+$sessionEdgesAdded). Calibration: skull=$skullStat, aotvGap=$aotvStat, spawn=$spawnStat."
    }

    private fun resetRuntimeState() {
        lastAnchor = null
        lastAnchorAtMs = 0L
        lastTeleportClickMs = 0L
        lastTeleportClickFrom = null
        chainOriginNode = null
        chainStartedMs = 0L
        chainLastHopMs = 0L
        chainSamples.clear()
        walkBreadcrumbs.clear()
        lastWalkPos = null
        moveBeforePos = null
        pendingSkullClicks.clear()
        pairEdgeIds.clear()
        skullDelaysMs.clear()
        skullClicksTotal = 0
        skullClicksEaten = 0
        aotvGapsMs.clear()
        spawnDelaysMs.clear()
        awakenedAtMs = 0L
        awakenedCoord = null
        spawnedEntitySeenAtMs = 0L
        firstHitAtMs = 0L
        blackHoleClickAtMs = 0L
        secondHitAtMs = 0L
        sessionNodesAdded = 0
        sessionEdgesAdded = 0
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    /** Convenience notice when recording is toggled outside Torrhus. */
    fun warnIfOutsideTorrhus() {
        if (!TorrhusPresence.isPresent()) {
            PlayerAlerts.chat("§6[Tiki Recorder] §eNote: not currently on Torrhus Canyon; recording will capture once you warp there.")
        }
    }
}
