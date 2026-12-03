package geiler.addons.client.module.impl

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.ProjectionType
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.resource.GraphicsResourceAllocator
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.serialization.JsonOps
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.TextureFilteringMethod
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.GlobalSettingsUniform
import net.minecraft.client.renderer.LevelTargetBundle
import net.minecraft.client.renderer.PostChain
import net.minecraft.client.renderer.PostChainConfig
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.ProjectionMatrixBuffer
import net.minecraft.client.renderer.fog.FogRenderer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import net.minecraft.util.StrictJsonParser
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.chunk.status.ChunkStatus
import org.joml.Vector4f

internal fun SpiritLeapPovRenderer.selectLoadedFeed(feed: FeedState, level: ClientLevel, now: Long,
    cards: List<SpiritLeapRoster.Card>): Boolean {
    val card = findEligibleCardForQuadrant(feed.quadrant, cards)
    if (card == null) {
        clearFeedSelection(feed)
        feed.reason = "no-eligible-card"
        feed.status = "unavailable(reason=no-eligible-card)"
        return false
    }
    val member = card.member()
    val replacingTarget = feed.targetName != null && !feed.targetName!!.equals(member.name(), ignoreCase = true)
    if (replacingTarget) clearFeedSelection(feed)
    if (feed.targetName != null && feed.targetName!!.equals(member.name(), ignoreCase = true)) {
        val currentPlayer = findLoadedPlayer(member.name())
        if (currentPlayer != null && currentPlayer.isAlive) {
            feed.member = member
            feed.player = currentPlayer
            feed.reason = "selected"
            return true
        }
        invalidateLoadedPlayer(member.name())
        clearFeedSelection(feed)
        feed.lastSelectionTryNanos = now
        feed.reason = "target-not-loaded"
        feed.status = "unavailable(reason=target-not-loaded)"
        return false
    }
    if (!replacingTarget && now - feed.lastSelectionTryNanos < MIN_SELECTION_RETRY_NANOS) {
        feed.reason = "target-selection-backoff"
        feed.status = "unavailable(reason=target-selection-backoff)"
        return false
    }
    feed.lastSelectionTryNanos = now
    val player = findLoadedPlayer(member.name())
    if (player == null || !player.isAlive) {
        feed.reason = "target-not-loaded"
        feed.status = "unavailable(reason=target-not-loaded)"
        return false
    }
    feed.targetName = member.name()
    feed.member = member
    feed.player = player
    feed.reason = "target-changed"
    feed.status = "waiting(reason=target-changed)"
    return true
}

internal fun SpiritLeapPovRenderer.findLoadedPlayer(name: String): Player? = loadedPlayersByName[normalizedPlayerName(name)]

internal fun SpiritLeapPovRenderer.hasLoadedViewNeighborhood(feed: FeedState, level: ClientLevel, nowNanos: Long): Boolean {
    val player = feed.player ?: return false
    val chunkX = Mth.floor(player.x) shr 4
    val chunkZ = Mth.floor(player.z) shr 4
    if (!shouldProbeChunks(nowNanos, feed.lastChunkProbeNanos, feed.hasChunkProbe,
            chunkX, chunkZ, feed.lastChunkX, feed.lastChunkZ)) return feed.chunkNeighborhoodLoaded
    feed.lastChunkProbeNanos = nowNanos
    feed.lastChunkX = chunkX
    feed.lastChunkZ = chunkZ
    feed.hasChunkProbe = true
    feed.loadedViewChunkCount = 0
    for (dz in -1..1) for (dx in -1..1) {
        if (level.chunkSource.getChunk(chunkX + dx, chunkZ + dz, ChunkStatus.FULL, false) != null) {
            feed.loadedViewChunkCount++
        }
    }
    feed.chunkNeighborhoodLoaded = isCompleteLoadedViewNeighborhood(feed.loadedViewChunkCount)
    return feed.chunkNeighborhoodLoaded
}

internal fun SpiritLeapPovRenderer.clearFeedSelection(feed: FeedState) {
    feed.targetName = null
    feed.member = null
    feed.player = null
    feed.fixedCameraProbe = false
    feed.hasChunkProbe = false
    feed.loadedViewChunkCount = 0
    feed.chunkNeighborhoodLoaded = false
    resetFeedCamera(feed)
}

internal fun SpiritLeapPovRenderer.ensureRenderer(client: Minecraft, feed: FeedState, deltaTracker: DeltaTracker) {
    val level = client.level
    val player = feed.player
    val levelRenderer = if (level == null) null else client.levelRenderer
    if (level == null || levelRenderer == null) {
        throw IllegalStateException("active-level-renderer-unavailable")
    }
    prepareFeedCamera(feed, level, player)
    val width = maxOf(1, client.window.width / 2)
    val height = maxOf(1, client.window.height / 2)
    var private = feed.privateRenderer
    if (private != null && (private.level !== level || !SpiritLeapPrivateRenderers.isPrivate(private.renderer))) {
        closeFeedRenderer(feed)
        private = null
    }
    if (private == null) {
        // Never the main renderer: sharing it wiped its chunk meshes until the next world change.
        private = SpiritLeapPrivateRenderers.create(client, level, feed.levelRenderState, width, height)
        feed.privateRenderer = private
        feed.levelRenderer = private.renderer
        feed.levelExtractor = private.extractor
        SpiritLeapMenuModule.recordEvent(level.gameTime,
            "POV_PRIVATE_RENDERER created quadrant=${feed.quadrant} ${SpiritLeapPrivateRenderers.stats()}")
    }
    private.resize(width, height)
    renderer = private.renderer
    attachedLevel = level
    if (fogRenderer == null) fogRenderer = FogRenderer()
    if (povProjection == null) povProjection = Projection()
    if (povProjectionBuffer == null) povProjectionBuffer = ProjectionMatrixBuffer("Spirit Leap POV perspective")
    if (Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency() && transparencyChain == null) {
        rebuildTransparencyChain(client)
    }
}

internal fun SpiritLeapPovRenderer.closeFeedRenderer(feed: FeedState) {
    val private = feed.privateRenderer ?: return
    // The secondary-renderer redirects must still see it while it closes, so it leaves the registry afterwards.
    SpiritLeapPrivateRenderers.close(private)
    feed.privateRenderer = null
    feed.levelExtractor = null
    feed.levelRenderer = null
    if (renderer === private.renderer) renderer = null
}

/** Shared render targets besides the feeds: the scratch target, plus the translucent one with shader transparency. */
internal fun SpiritLeapPovRenderer.sharedTargetCount(): Int =
    if (Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency()) 2 else 1

internal fun SpiritLeapPovRenderer.ensureTarget(feed: FeedState, client: Minecraft, activeFeedCount: Int): Boolean {
    val width = maxOf(1, client.window.width / 2)
    val height = maxOf(1, client.window.height / 2)
    if (!isFeedTargetAllocationWithinBudget(width, height, activeFeedCount, sharedTargetCount())) {
        feed.stage = "target-allocation"
        feed.reason = "feed-target-pixel-budget-exceeded"
        feed.status = "unavailable(reason=feed-target-pixel-budget-exceeded)"
        return false
    }
    if (scratchTarget == null) {
        scratchTarget = TextureTarget("Spirit Leap POV render scratch", width, height, true, GpuFormat.RGBA8_UNORM)
    } else if (scratchTarget!!.width != width || scratchTarget!!.height != height) {
        scratchTarget!!.resize(width, height)
    }
    if (Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency()) {
        if (povTranslucentTarget == null) {
            povTranslucentTarget = TextureTarget("Spirit Leap POV translucent", width, height, true, GpuFormat.RGBA8_UNORM)
        } else if (povTranslucentTarget!!.width != width || povTranslucentTarget!!.height != height) {
            povTranslucentTarget!!.resize(width, height)
        }
    }
    return true
}

internal fun SpiritLeapPovRenderer.renderIsolated(target: RenderTarget, allocator: GraphicsResourceAllocator,
    deltaTracker: DeltaTracker, cameraState: CameraRenderState, fogBuffer: GpuBufferSlice,
    fogColor: Vector4f, renderSky: Boolean) {
    val stack = RenderSystem.getModelViewStack()
    val snapshot = captureRenderState(RENDER_STATE)
    var renderFailure: Throwable? = null
    try {
        try {
            val projection = povProjection ?: throw IllegalStateException("pov-projection-unavailable")
            val projectionBuffer = povProjectionBuffer ?: throw IllegalStateException("pov-projection-unavailable")
            val currentFeed = renderingFeed ?: throw IllegalStateException("rendering-feed-unavailable")
            val povCamera = currentFeed.camera
            projection.setupPerspective(
                0.05f, cameraState.depthFar, povCamera.getFov(), target.width.toFloat(), target.height.toFloat(),
            )
            RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.PERSPECTIVE)
            currentFeed.projectionState = "perspective-bound"
            RenderSystem.setShaderFog(fogBuffer)
            RenderSystem.outputColorTextureOverride = target.colorTextureView
            RenderSystem.outputDepthTextureOverride = target.depthTextureView
            stack.identity()
            bindPovGlobalSettingsUniform(target, deltaTracker, cameraState)
            currentFeed.globalSettingsUniformState = "pov-camera-bound"
            val activeRenderer = renderer ?: throw IllegalStateException("active-level-renderer-unavailable")
            activeRenderer.render(allocator, deltaTracker, false, cameraState,
                cameraState.viewRotationMatrix, fogBuffer, fogColor, renderSky)
        } catch (failure: RuntimeException) {
            renderFailure = failure
        } catch (failure: Error) {
            renderFailure = failure
        }
    } finally {
        try {
            restoreRenderState(RENDER_STATE, snapshot)
            renderingFeed?.projectionState = "perspective/main-restored"
            renderingFeed?.globalSettingsUniformState = "main-camera-restored"
        } catch (restoreFailure: RuntimeException) {
            renderingFeed?.projectionState = "main-restore-failed"
            renderingFeed?.globalSettingsUniformState = "main-camera-restore-failed"
            renderFailure = SpiritLeapPovRenderAttempt.combineFailure(renderFailure, restoreFailure)
        } catch (restoreFailure: Error) {
            renderingFeed?.projectionState = "main-restore-failed"
            renderingFeed?.globalSettingsUniformState = "main-camera-restore-failed"
            renderFailure = SpiritLeapPovRenderAttempt.combineFailure(renderFailure, restoreFailure)
        }
    }
    if (renderFailure is Error) throw renderFailure
    if (renderFailure is RuntimeException) throw renderFailure
}

internal fun SpiritLeapPovRenderer.bindPovGlobalSettingsUniform(target: RenderTarget, deltaTracker: DeltaTracker,
    cameraState: CameraRenderState) {
    val client = Minecraft.getInstance()
    val options = client.gameRenderer.gameRenderState().optionsRenderState
    if (povGlobalSettingsUniform == null) povGlobalSettingsUniform = GlobalSettingsUniform()
    povGlobalSettingsUniform!!.update(target.width, target.height, options.glintStrength,
        client.level?.gameTime ?: 0L, deltaTracker, options.menuBackgroundBlurriness,
        cameraState.pos, options.textureFiltering == TextureFilteringMethod.RGSS)
}

internal fun SpiritLeapPovRenderer.rebuildTransparencyChain(client: Minecraft) {
    closeTransparencyChain()
    if (!Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency()) return
    try {
        val config = client.getResourceManager().getResourceOrThrow(TRANSPARENCY_CONFIG).openAsReader().use { reader ->
            PostChainConfig.CODEC.parse(JsonOps.INSTANCE, StrictJsonParser.parse(reader)).getOrThrow()
        }
        transparencyProjection = Projection()
        transparencyProjectionBuffer = ProjectionMatrixBuffer("Spirit Leap POV transparency")
        transparencyChain = PostChain.load(config, client.textureManager, LevelTargetBundle.SORTING_TARGETS,
            TRANSPARENCY_CHAIN, transparencyProjection!!, transparencyProjectionBuffer!!)
    } catch (failure: Exception) {
        try {
            closeTransparencyChain()
        } catch (cleanupFailure: RuntimeException) {
            SpiritLeapPovRenderAttempt.combineFailure(failure, cleanupFailure)
        }
        status = "unavailable(reason=transparency-chain-build-failed)"
        val failureType = boundedFailureType(failure.javaClass.simpleName)
        for (feed in feeds) {
            feed.stage = "renderer-initialization"
            feed.reason = "transparency-chain-build-failed-$failureType"
            feed.status = "unavailable(reason=transparency-chain-build-failed,type=$failureType)"
        }
        SpiritLeapMenuModule.recordEvent(client.level?.gameTime ?: 0L,
            "POV_TRANSPARENCY_UNAVAILABLE type=$failureType")
        throw IllegalStateException("transparency-chain-build-failed", failure)
    }
}

internal fun SpiritLeapPovRenderer.closeTransparencyChain() {
    val oldChain = transparencyChain
    var cleanupFailure: RuntimeException? = null
    if (oldChain != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure, oldChain::close) {
            if (transparencyChain === oldChain) transparencyChain = null
        }
    }
    val oldProjectionBuffer = transparencyProjectionBuffer
    if (oldProjectionBuffer != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure, oldProjectionBuffer::close) {
            if (transparencyProjectionBuffer === oldProjectionBuffer) transparencyProjectionBuffer = null
        }
    }
    if (transparencyChain == null && transparencyProjectionBuffer == null) transparencyProjection = null
    cleanupFailure?.let {
        failClosedOnCleanupFailure(it)
        throw it
    }
}
