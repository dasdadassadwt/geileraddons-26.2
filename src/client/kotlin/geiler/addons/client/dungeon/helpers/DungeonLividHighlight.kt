package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.module.impl.DungeonAssistModule
import geiler.addons.client.module.impl.DungeonLividSolverModule
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.render.WorldTracer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.util.Collections
import java.util.Locale
import java.util.UUID

/**
 * Livid's highlight in F5: learns the marker wool, snapshots the Livid entities each client tick and draws the box,
 * tracer and timer label for the published target. Moved out of the client bootstrap; client thread only.
 */
object DungeonLividHighlight {
    private val LIVID_MARKER_WOOL = BlockPos(5, 108, 43)

    @Volatile
    private var snapshot = LividHighlightSnapshot.empty(null)
    private var watcherLevel: ClientLevel? = null
    private var watcherEntityId = -1
    private var watcherUuid: UUID? = null

    /** Drops the snapshot when the level changed. */
    @JvmStatic
    fun onLevel(level: ClientLevel?) {
        if (snapshot.level !== level || (watcherLevel != null && watcherLevel !== level)) clear(level)
    }

    /** Records why no candidate scan ran this tick and drops the snapshot. */
    @JvmStatic
    fun skip(reason: String, level: ClientLevel?) {
        DungeonAssistModule.INSTANCE.skipLividCandidateScan(reason)
        clear(level)
        if (reason == "outside-dungeon") clearWatcherLatch()
    }

    /** Whether a latched Livid target can bypass the 64-block entity scan this tick. */
    @JvmStatic
    fun shouldUseLatchedTarget(
        hasSelectedTarget: Boolean,
        targetAliveAndMatching: Boolean,
        trackWatcher: Boolean,
        lividRoom: Boolean,
        watcherLatchedAndAlive: Boolean,
    ): Boolean = hasSelectedTarget && targetAliveAndMatching && (!trackWatcher || lividRoom || watcherLatchedAndAlive)

    /** Whether a latched Watcher entity can bypass the 64-block scan outside the Livid boss room. */
    @JvmStatic
    fun shouldUseLatchedWatcher(
        lividRoom: Boolean,
        trackWatcher: Boolean,
        watcherLatchedAndAlive: Boolean,
    ): Boolean = !lividRoom && trackWatcher && watcherLatchedAndAlive

    /** Scans nearby entities for Livid candidates (and Watcher names for run splits when [trackWatcher]). */
    @JvmStatic
    fun observeEntities(level: ClientLevel, player: LocalPlayer, trackWatcher: Boolean) {
        val odin = DungeonAssistModule.INSTANCE
        val closedReason = gateClosedReason(odin, true)
        val lividRoom = closedReason == null
        if (closedReason != null) odin.skipLividCandidateScan(closedReason)
        if (watcherLevel !== level) clearWatcherLatch()
        if (!lividRoom && !trackWatcher) {
            clear(level)
            return
        }
        if (lividRoom) {
            if (level.hasChunkAt(LIVID_MARKER_WOOL)) {
                val markerState = level.getBlockState(LIVID_MARKER_WOOL)
                val markerBlock = BuiltInRegistries.BLOCK.getKey(markerState.block).path
                odin.observeLividMarkerEvidence(markerBlock, lividWoolDye(markerState), "loaded-block", true)
            } else {
                odin.observeLividMarkerEvidence("unloaded", null, "loaded-block", false)
            }
        }

        val latchedWatcher = if (trackWatcher && watcherLevel === level && watcherEntityId >= 0) {
            (level.getEntity(watcherEntityId) as? LivingEntity)?.takeIf {
                !it.isRemoved && it.isAlive && it.uuid == watcherUuid
            }
        } else {
            null
        }
        if (trackWatcher && watcherEntityId >= 0 && latchedWatcher == null) {
            clearWatcherLatch()
        }

        if (lividRoom) {
            val selectedTarget = odin.lividSelectedTarget(false)
            val latchedTarget = selectedTarget?.let { target ->
                (level.getEntity(target.entityId) as? LivingEntity)?.takeIf {
                    !it.isRemoved && it.isAlive && it.health > 0.0f && target.uuid == it.uuid
                }
            }
            if (shouldUseLatchedTarget(
                    selectedTarget != null,
                    latchedTarget != null,
                    trackWatcher,
                    true,
                    latchedWatcher != null,
                ) && latchedTarget != null
            ) {
                if (latchedWatcher != null) {
                    val watcherName = latchedWatcher.customName?.string ?: latchedWatcher.name.string
                    odin.observeWatcherName(watcherName)
                }
                val current = snapshot
                if (current.level !== level || current.entitiesById.size != 1 ||
                    current.entitiesById[latchedTarget.id] !== latchedTarget
                ) {
                    snapshot = LividHighlightSnapshot.latched(level, latchedTarget)
                }
                odin.observeLividTargetPresence(snapshot.entitiesById)
                return
            }
        } else if (shouldUseLatchedWatcher(false, trackWatcher, latchedWatcher != null) && latchedWatcher != null) {
            val watcherName = latchedWatcher.customName?.string ?: latchedWatcher.name.string
            odin.observeWatcherName(watcherName)
            clear(level)
            return
        }

        val entitiesById = if (lividRoom) LinkedHashMap<Int, LivingEntity>() else null
        var scannedLividEntities = 0
        var namedLividCandidates = 0
        var markerMatches = 0
        val candidateSamples = if (lividRoom) ArrayList<String>() else null
        for (entity in level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(64.0))) {
            val displayName = entity.customName?.string ?: entity.name.string
            if (trackWatcher) {
                odin.observeWatcherName(displayName)
                if (!entity.isRemoved && entity.isAlive && isWatcherDisplayName(displayName)) {
                    watcherLevel = level
                    watcherEntityId = entity.id
                    watcherUuid = entity.uuid
                }
            }
            if (lividRoom) {
                scannedLividEntities++
                if (DungeonLividTracker.isLividEntityName(displayName)) {
                    namedLividCandidates++
                    if (candidateSamples != null && candidateSamples.size < 6) {
                        candidateSamples += "$displayName:${entity.id}"
                    }
                    if (odin.observeLividPlayerEntity(entity.uuid, entity.id, displayName)) markerMatches++
                }
                entitiesById?.put(entity.id, entity)
            }
        }
        if (lividRoom && entitiesById != null) {
            odin.observeLividTargetPresence(entitiesById)
            odin.recordLividCandidateScan(
                scannedLividEntities,
                namedLividCandidates,
                markerMatches,
                candidateSamples,
            )
            snapshot = if (entitiesById.isEmpty()) {
                LividHighlightSnapshot.empty(level)
            } else {
                LividHighlightSnapshot.copyOf(level, entitiesById)
            }
        } else {
            clear(level)
        }
    }

    private fun isWatcherDisplayName(displayName: String?): Boolean =
        displayName != null && displayName.lowercase(Locale.ROOT).contains("the watcher")

    /** Learns Livid's marker from the server block update, not from the player's crosshair. */
    @JvmStatic
    fun onMarkerBlockUpdate(position: BlockPos?, state: BlockState?) {
        if (position == null || position != LIVID_MARKER_WOOL) return
        val client = Minecraft.getInstance()
        if (!client.isSameThread) return
        val level = client.level ?: return
        if (gateClosedReason(DungeonAssistModule.INSTANCE, DungeonContextTracker.inDungeon()) != null) return
        val odin = DungeonAssistModule.INSTANCE
        val dye = state?.let(::lividWoolDye)
        val markerBlock = state?.let { BuiltInRegistries.BLOCK.getKey(it.block).path } ?: "unknown"
        odin.observeLividMarkerEvidence(markerBlock, dye, "block-update", true)
    }

    /** Why the Livid gate is closed (a diagnostics reason), or null when Livid's room is being tracked. */
    private fun gateClosedReason(odin: DungeonAssistModule, inDungeon: Boolean): String? {
        val floor = DungeonContextTracker.currentFloor()
        val preBoss = DungeonContextTracker.isMobEspPhase()
        if (DungeonLividSnapshotGate.shouldScan(odin.isLividHighlightEnabled(), inDungeon, floor?.number() ?: -1, preBoss)) return null
        return when {
            !odin.isLividHighlightEnabled() -> "feature-disabled"
            !inDungeon -> "outside-dungeon"
            floor == null -> "floor-unknown"
            floor.number() != 5 -> "outside-f5"
            preBoss -> "pre-boss"
            else -> "gate-closed"
        }
    }

    private fun lividWoolDye(state: BlockState): String? = when {
        state.`is`(Blocks.WOOL.pick(DyeColor.WHITE)) -> "white"
        state.`is`(Blocks.WOOL.pick(DyeColor.MAGENTA)) -> "magenta"
        state.`is`(Blocks.WOOL.pick(DyeColor.YELLOW)) -> "yellow"
        state.`is`(Blocks.WOOL.pick(DyeColor.LIME)) -> "lime"
        state.`is`(Blocks.WOOL.pick(DyeColor.GRAY)) -> "gray"
        state.`is`(Blocks.WOOL.pick(DyeColor.PURPLE)) -> "purple"
        state.`is`(Blocks.WOOL.pick(DyeColor.BLUE)) -> "blue"
        state.`is`(Blocks.WOOL.pick(DyeColor.GREEN)) -> "green"
        state.`is`(Blocks.WOOL.pick(DyeColor.RED)) -> "red"
        else -> null
    }

    @JvmStatic
    fun render(context: LevelRenderContext) {
        val odin = DungeonAssistModule.INSTANCE
        odin.setLividHudLabel(null, null)
        val client = Minecraft.getInstance()
        val closedReason = gateClosedReason(odin, DungeonContextTracker.inDungeon())
        val player = client.player
        val level = client.level
        if (closedReason != null || player == null || level == null) {
            val reason = closedReason ?: if (player == null) "player-unavailable" else "world-unavailable"
            odin.recordLividRenderDiagnostic("skip=$reason")
            clear(level)
            return
        }
        val current = snapshot
        if (current.level !== level) {
            odin.recordLividRenderDiagnostic("skip=snapshot-level-mismatch")
            clear(level)
            return
        }
        val blinded = player.hasEffect(MobEffects.BLINDNESS)
        val target = odin.publishedLividTarget(blinded)
        if (target == null) {
            odin.recordLividRenderDiagnostic("skip=${if (blinded) "blinded" else "no-published-target"}")
            return
        }
        val entity = current.entitiesById[target.entityId]
        if (entity == null) {
            odin.recordLividRenderDiagnostic("skip=target-entity-missing id=${target.entityId}")
            return
        }
        if (entity.isRemoved || !entity.isAlive || target.uuid != entity.uuid) {
            odin.recordLividRenderDiagnostic("skip=target-entity-invalid id=${target.entityId}")
            return
        }
        val camera = client.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        val range = player.boundingBox.inflate(64.0)
        val bounds = entity.boundingBox
        if (!bounds.intersects(range)) {
            odin.recordLividRenderDiagnostic("skip=target-out-of-range id=${target.entityId}")
            return
        }
        val shown = ProjectedLabelRenderer.entityBox(entity)
        val lividModule = DungeonLividSolverModule.INSTANCE
        val useTargetColor = lividModule.useTargetColor()
        val selectedColor = if (useTargetColor) target.colorArgb else lividModule.tracerColorArgb()
        val fillColor = 0x24000000 or (selectedColor and 0x00FFFFFF)
        EspRenderer.renderBox(
            pose,
            buffers,
            shown.minX - camera.x,
            shown.minY - camera.y,
            shown.minZ - camera.z,
            shown.xsize,
            shown.ysize,
            shown.zsize,
            fillColor,
            selectedColor,
            2.5f,
            true,
        )
        val tracerSubmitted = lividModule.showTracer()
        var tracerStartLength = -1.0
        if (tracerSubmitted) {
            // A line from the exact eye point lies on the near plane and gets clipped; start just ahead.
            val endpoints = WorldTracer.endpoints(shown.center)
            tracerStartLength = endpoints.start.length()
            EspRenderer.renderLine(
                pose,
                buffers,
                endpoints.start.x,
                endpoints.start.y,
                endpoints.start.z,
                endpoints.end.x,
                endpoints.end.y,
                endpoints.end.z,
                selectedColor,
                lividModule.tracerWidth(),
                false,
            )
        }
        val timerLabel = odin.lividWorldTimerLabel()
        if (timerLabel != null) {
            val targetCenter = shown.center
            odin.setLividHudLabel(Vec3(targetCenter.x, shown.maxY + 0.25, targetCenter.z), timerLabel)
        }
        GeilerAddonsRenderTypes.endBatches(buffers)
        odin.recordLividRenderDiagnostic(
            "box=submitted tracer=${if (tracerSubmitted) "submitted" else "disabled"}" +
                " timerLabel=${if (timerLabel == null) "hidden" else "submitted"}" +
                " target=${target.entityName}:${target.entityId} colorSource=" +
                "${if (useTargetColor) "target" else "custom"} width=${lividModule.tracerWidth()} " +
                "origin=forward start=${String.format(java.util.Locale.ROOT, "%.2f", tracerStartLength)}",
        )
    }

    @JvmStatic
    fun clear(level: ClientLevel?) {
        snapshot = LividHighlightSnapshot.empty(level)
        if (level == null || watcherLevel !== level) clearWatcherLatch()
    }

    private fun clearWatcherLatch() {
        watcherLevel = null
        watcherEntityId = -1
        watcherUuid = null
    }
}

private class LividHighlightSnapshot private constructor(
    val level: ClientLevel?,
    val entitiesById: Map<Int, LivingEntity>,
) {
    companion object {
        fun copyOf(level: ClientLevel?, entitiesById: Map<Int, LivingEntity>?) =
            LividHighlightSnapshot(level, entitiesById?.let { java.util.Map.copyOf(it) } ?: emptyMap())

        fun empty(level: ClientLevel?) = LividHighlightSnapshot(level, emptyMap())

        fun latched(level: ClientLevel?, entity: LivingEntity) =
            LividHighlightSnapshot(level, Collections.singletonMap(entity.id, entity))
    }
}
