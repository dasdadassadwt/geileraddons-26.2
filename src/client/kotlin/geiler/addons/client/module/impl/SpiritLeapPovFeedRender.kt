package geiler.addons.client.module.impl

import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.resource.GraphicsResourceAllocator
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.GpuTexture
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.mixin.GameRenderStateSpiritLeapAccessor
import geiler.addons.client.mixin.LevelRenderStateSpiritLeapAccessor
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.MutableStateRef
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.PendingPixelSample
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.PixelSampleRegion
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RenderStateSnapshot
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.CameraType
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.state.level.LevelRenderState

internal fun SpiritLeapPovRenderer.requestSourcePixelSample(feed: FeedState, target: RenderTarget?, frameSerial: Long, nowNanos: Long) {
    if (pixelSampleCopyPending || pendingPixelSample != null || !shouldSamplePixel(feed.lastPixelSampleNanos, nowNanos)) return
    feed.lastPixelSampleNanos = nowNanos
    val client = Minecraft.getInstance()
    val guiWidth = client.window.guiScaledWidth
    val guiHeight = client.window.guiScaledHeight
    val region = if (target == null) null else unobscuredPixelSampleRegion(
        feed.quadrant, guiWidth, guiHeight, target.width, target.height, PIXEL_SAMPLE_SIZE,
        SpiritLeapMenuModule.cardDistance.value(),
    )
    if (region == null) {
        feed.sourcePixelSample = "unavailable(no-exposed-sample-region)"
        return
    }
    val sample = PendingPixelSample(feed, frameSerial, lifecycleGeneration.get())
    pendingPixelSample = sample
    feed.sourcePixelSample = "pending(frame=$frameSerial)"
    pixelSampleCopyPending = true
    queuePixelSampleCopy(target, sample, false, region)
}

internal fun SpiritLeapPovRenderer.queuePublishedScreenPixelSample() {
    val sample = pendingPixelSample ?: return
    if (!sample.awaitingScreenSample || pixelSampleCopyPending) return
    val client = Minecraft.getInstance()
    if (sample.lifecycleGeneration != lifecycleGeneration.get() || !isActive(client)) {
        pendingPixelSample = null
        return
    }
    val feed = sample.feed
    if (feed.successfulFrameCount < sample.frameSerial || feed.lastGuiBlitFrameCount < sample.frameSerial) {
        if (System.nanoTime() - feed.lastPixelSampleNanos > PIXEL_SAMPLE_TIMEOUT_NANOS) {
            feed.screenPixelSample = "skipped(frame-not-blitted=${sample.frameSerial})"
            pendingPixelSample = null
        }
        return
    }
    if (feed.lastGuiBlitFrameCount != sample.frameSerial) {
        feed.screenPixelSample = "skipped(frame-outpaced=${sample.frameSerial})"
        pendingPixelSample = null
        return
    }
    val mainTarget = client.gameRenderer.mainRenderTarget()
    if (mainTarget == null) {
        feed.screenPixelSample = "unavailable(main-target)"
        pendingPixelSample = null
        return
    }
    val guiWidth = client.window.guiScaledWidth
    val guiHeight = client.window.guiScaledHeight
    val region = screenPixelSampleRegion(
        feed.quadrant, guiWidth, guiHeight, mainTarget.width, mainTarget.height, PIXEL_SAMPLE_SIZE,
        SpiritLeapMenuModule.cardDistance.value(),
    )
    if (region == null) {
        feed.screenPixelSample = "unavailable(size)"
        pendingPixelSample = null
        return
    }
    feed.screenPixelSample = "pending(frame=${sample.frameSerial})"
    pixelSampleCopyPending = true
    queuePixelSampleCopy(mainTarget, sample, true, region)
}

internal fun SpiritLeapPovRenderer.queuePixelSampleCopy(target: RenderTarget?, sample: PendingPixelSample, screenSample: Boolean): Boolean {
    val sampleCenterX = target?.width?.div(4) ?: 0
    val sampleCenterY = target?.height?.div(4) ?: 0
    val region = if (target == null) null else pixelSampleRegion(
        target.width, target.height, sampleCenterX, sampleCenterY, PIXEL_SAMPLE_SIZE,
    )
    return queuePixelSampleCopy(target, sample, screenSample, region)
}

internal fun SpiritLeapPovRenderer.queuePixelSampleCopy(
    target: RenderTarget?, sample: PendingPixelSample, screenSample: Boolean, region: PixelSampleRegion?,
): Boolean {
    val feed = sample.feed
    val texture = target?.getColorTexture()
    if (texture == null || texture.isClosed() || texture.usage() and GpuTexture.USAGE_COPY_SRC == 0 ||
        region == null || region.width != PIXEL_SAMPLE_SIZE || region.height != PIXEL_SAMPLE_SIZE
    ) {
        setPixelSampleState(feed, screenSample, "unavailable(copy-source)")
        pixelSampleCopyPending = false
        if (pendingPixelSample === sample) pendingPixelSample = null
        return false
    }
    var readback: GpuBuffer? = null
    var stateSnapshot: RenderStateSnapshot? = null
    var queued = false
    var submitFailure: Throwable? = null
    try {
        val readbackBuffer = RenderSystem.getDevice().createBuffer(
            { "Spirit Leap POV pixel sample" }, GpuBuffer.USAGE_COPY_DST or GpuBuffer.USAGE_MAP_READ,
            PIXEL_SAMPLE_BYTES.toLong(),
        )
        readback = readbackBuffer
        stateSnapshot = captureRenderState(RENDER_STATE)
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(
            texture, readbackBuffer, 0L, { completePixelSample(readbackBuffer, sample, screenSample) }, 0,
            region.x, region.y, region.width, region.height,
        )
        queued = true
    } catch (failure: RuntimeException) {
        submitFailure = failure
    } catch (failure: Error) {
        submitFailure = failure
    } finally {
        val snapshot = stateSnapshot
        if (snapshot != null) {
            try {
                restoreRenderState(RENDER_STATE, snapshot)
            } catch (restoreFailure: RuntimeException) {
                retainPendingRenderStateRestore(snapshot)
                deferFullResourceCleanup("pixel-sample-state-restore-failed")
                if (submitFailure == null) submitFailure = restoreFailure
                else SpiritLeapPovRenderAttempt.combineFailure(submitFailure, restoreFailure)
            } catch (restoreFailure: Error) {
                retainPendingRenderStateRestore(snapshot)
                deferFullResourceCleanup("pixel-sample-state-restore-failed")
                if (submitFailure == null) submitFailure = restoreFailure
                else SpiritLeapPovRenderAttempt.combineFailure(submitFailure, restoreFailure)
            }
        }
        if (!queued && readback != null) {
            try {
                readback.close()
            } catch (closeFailure: RuntimeException) {
                if (submitFailure == null) submitFailure = closeFailure
                else SpiritLeapPovRenderAttempt.combineFailure(submitFailure, closeFailure)
            } catch (closeFailure: Error) {
                if (submitFailure == null) submitFailure = closeFailure
                else SpiritLeapPovRenderAttempt.combineFailure(submitFailure, closeFailure)
            }
        }
    }
    val failure = submitFailure
    if (failure != null) {
        setPixelSampleState(feed, screenSample, "failed(${boundedFailureType(failure.javaClass.simpleName)})")
        pixelSampleCopyPending = false
        if (pendingPixelSample === sample) pendingPixelSample = null
        if (failure is Error) throw failure
        return false
    }
    return queued
}

internal fun SpiritLeapPovRenderer.completePixelSample(buffer: GpuBuffer, sample: PendingPixelSample, screenSample: Boolean) {
    val complete = Runnable {
        var result: String
        try {
            buffer.slice().map(true, false).use { mapped ->
                val summary = summarizePixelBytes(mapped.data(), PIXEL_SAMPLE_SIZE * PIXEL_SAMPLE_SIZE)
                result = if (summary == null) "failed(short-read)" else
                    "frame=${sample.frameSerial}/pixels=${summary.pixels}/nonBlack=${summary.nonBlackPixels}/colors=${summary.distinctColors}"
            }
        } catch (failure: RuntimeException) {
            result = "failed(${boundedFailureType(failure.javaClass.simpleName)})"
        } catch (failure: Error) {
            result = "failed(${boundedFailureType(failure.javaClass.simpleName)})"
        } finally {
            try { buffer.close() } catch (_: RuntimeException) { } catch (_: Error) { }
            pixelSampleCopyPending = false
        }
        if (pendingPixelSample !== sample) return@Runnable
        if (sample.lifecycleGeneration != lifecycleGeneration.get()) {
            pendingPixelSample = null
            return@Runnable
        }
        setPixelSampleState(sample.feed, screenSample, result)
        if (shouldAwaitScreenPixelSample(screenSample, result)) sample.awaitingScreenSample = true
        else pendingPixelSample = null
    }
    if (RenderSystem.isOnRenderThread()) complete.run() else Minecraft.getInstance().execute(complete)
}

internal fun SpiritLeapPovRenderer.setPixelSampleState(feed: FeedState, screenSample: Boolean, state: String) {
    if (screenSample) feed.screenPixelSample = state else feed.sourcePixelSample = state
}

internal fun SpiritLeapPovRenderer.prepareFeed(
    feed: FeedState, client: Minecraft, active: Boolean, unsupported: String?,
    cards: List<SpiritLeapRoster.Card>, now: Long,
) {
    val probeEnabled = fixedCameraProbeEnabled()
    if (!probeEnabled) feed.fixedCameraProbe = false
    if (!active) {
        if (shouldReleaseForInactiveMenu(false, hasAllocatedResources())) closeNow()
        resetFeedCamera(feed)
        feed.fixedCameraProbe = false
        povSessionState.menuClosed()
        warmupQuadrant = -1
        feed.frameAvailable = false
        feed.lastSuccessfulFrameNanos = 0L
        clearCachedFrameIdentity(feed)
        feed.stage = "idle"
        feed.reason = "menu-closed"
        feed.status = if (SpiritLeapMenuModule.INSTANCE.isEnabled() && SpiritLeapMenuModule.povsEnabled()) {
            "idle(reason=menu-closed)"
        } else "disabled"
        return
    }
    if (unsupported != null) {
        releaseRendererIfAllocated()
        resetFeedCamera(feed)
        feed.fixedCameraProbe = false
        feed.stage = "compatibility-gate"
        feed.reason = unsupported
        feed.status = "unavailable(reason=$unsupported)"
        return
    }
    val level = client.level
    if (level == null || client.player == null) {
        releaseIfAllocated()
        resetFeedCamera(feed)
        feed.fixedCameraProbe = false
        feed.frameAvailable = false
        feed.lastSuccessfulFrameNanos = 0L
        clearCachedFrameIdentity(feed)
        feed.stage = "world-check"
        feed.reason = "world-not-ready"
        feed.status = "unavailable(reason=world-not-ready)"
        return
    }
    if (attachedLevel != null && attachedLevel !== level) {
        closeNow()
        for (resetFeed in feeds) resetFeed.lastSelectionTryNanos = 0L
    }
    if (rendererCleanupFailed) {
        feed.stage = "cleanup"
        feed.reason = "renderer-cleanup-failed"
        feed.status = "unavailable(reason=renderer-cleanup-failed)"
        return
    }
    if (probeEnabled) {
        prepareFixedCameraProbeFeed(feed, client, now)
        return
    }
    val selectionStarted = System.nanoTime()
    feed.stage = "teammate-selection"
    feed.reason = "checking"
    if (!selectLoadedFeed(feed, level, now, cards)) {
        feed.selectionDurationMicros = elapsedMicros(selectionStarted)
        return
    }
    feed.selectionDurationMicros = elapsedMicros(selectionStarted)
    feed.stage = "loaded-chunk-check"
    feed.reason = "checking-near-field"
    val chunkCheckStarted = System.nanoTime()
    if (!hasLoadedViewNeighborhood(feed, level, now)) {
        feed.chunkCheckDurationMicros = elapsedMicros(chunkCheckStarted)
        feed.reason = "target-chunks-not-loaded"
        feed.status = "unavailable(reason=target-chunks-not-loaded)"
        return
    }
    feed.chunkCheckDurationMicros = elapsedMicros(chunkCheckStarted)
    feed.reason = "near-field-loaded"
    if (feed.status == "unavailable(reason=target-chunks-not-loaded)") feed.status = "waiting(reason=target-chunks-ready)"
    if (!feed.frameAvailable && feed.status.startsWith("idle(")) feed.status = "waiting(reason=first-frame)"
}

internal fun SpiritLeapPovRenderer.prepareFixedCameraProbeFeed(feed: FeedState, client: Minecraft, now: Long) {
    feed.stage = "fixed-camera-probe"
    if (!shouldRenderFixedCameraProbeQuadrant(true, feed.quadrant)) {
        clearFeedSelection(feed)
        clearCachedFrameForProbe(feed, "fixed-camera-probe-hidden")
        feed.stage = "fixed-camera-probe"
        feed.reason = "single-feed-q0-only"
        feed.status = "gated(reason=fixed-camera-probe-q0-only)"
        feed.lastGuiDrawState = "fixed-probe-hidden"
        return
    }
    val selectionStarted = System.nanoTime()
    val targetChanged = FIXED_CAMERA_TARGET_NAME != feed.targetName || feed.player !== client.player
    if (targetChanged) {
        clearFeedSelection(feed)
        clearCachedFrameForProbe(feed, "fixed-camera-probe-target-changed")
        feed.targetName = FIXED_CAMERA_TARGET_NAME
        feed.member = null
        feed.player = client.player
        feed.hasUpdated = false
        feed.lastUpdateNanos = 0L
        feed.status = "waiting(reason=first-fixed-camera-frame)"
    }
    feed.fixedCameraProbe = true
    feed.selectionDurationMicros = elapsedMicros(selectionStarted)
    feed.reason = "local-player-offset-view"
    val chunkCheckStarted = System.nanoTime()
    val level = client.level ?: return
    if (!hasLoadedViewNeighborhood(feed, level, now)) {
        feed.chunkCheckDurationMicros = elapsedMicros(chunkCheckStarted)
        feed.reason = "local-view-chunks-not-loaded"
        feed.status = "unavailable(reason=probe-chunks-not-loaded)"
        return
    }
    feed.chunkCheckDurationMicros = elapsedMicros(chunkCheckStarted)
    feed.reason = "loaded-local-view"
    if (!feed.frameAvailable && feed.status.startsWith("idle(")) feed.status = "waiting(reason=first-fixed-camera-frame)"
}

internal fun SpiritLeapPovRenderer.clearCachedFrameForProbe(feed: FeedState, publicationStatus: String) {
    feed.frameAvailable = false
    feed.lastSuccessfulFrameNanos = 0L
    feed.cachedFrameTargetName = null
    feed.cachedFrameTargetId = null
    feed.cachedFrameIdentityInvalidated = false
    feed.lastGuiDrawState = "hidden"
    feed.publicationStatus = publicationStatus
}

internal fun SpiritLeapPovRenderer.renderFeed(
    feed: FeedState, allocator: GraphicsResourceAllocator, deltaTracker: DeltaTracker, renderSky: Boolean,
    client: Minecraft, now: Long, activeFeedCount: Int, updateFps: Int,
) {
    if (!shouldRenderFeed(feed.targetName != null, feed.chunkNeighborhoodLoaded, rendererCleanupFailed)) return
    if (povSessionState.failureLatched()) return
    if (!shouldUpdateFeed(now, feed.lastUpdateNanos, feed.hasUpdated, updateFps)) {
        feed.stage = "render-schedule"
        feed.reason = "per-feed-fps-cap"
        return
    }
    feed.lastUpdateNanos = now
    feed.hasUpdated = true
    feed.lastLevelTargetRoute = "not-observed"
    feed.lastFrameGraphClearRoute = "not-observed"
    feed.levelTargetRouteObserved = false
    feed.levelTargetRouteMismatch = false
    feed.frameGraphClearRouteObserved = false
    feed.frameGraphClearRouteMismatch = false
    feed.layerGroupOpaqueObserved = false
    feed.layerGroupOpaqueVerified = false
    feed.layerGroupTranslucentObserved = false
    feed.layerGroupTranslucentVerified = false
    feed.vanillaTerrainBatches = 0L
    feed.sodiumLayerCalls = 0L
    feed.nvidiumWorldPasses = 0L
    feed.nvidiumTranslucentPasses = 0L
    feed.visibleTerrainSections = 0
    feed.globalSettingsUniformState = "not-applied"
    feed.rendererInitDurationMicros = 0L
    feed.targetAllocationDurationMicros = 0L
    feed.privateRenderDurationMicros = 0L
    feed.renderStateSnapshotDurationMicros = 0L
    feed.renderStateRestoreDurationMicros = 0L
    val attemptStarted = System.nanoTime()
    var stateSnapshot: RenderStateSnapshot? = null
    var attemptFailure: Throwable? = null
    var attemptFailureStage = "none"
    var stateRestorationSucceeded = false
    var privateRenderSucceeded = false
    var targetUnavailable = false
    val previousRenderingFeed = renderingFeed
    renderingFeed = feed
    try {
        feed.stage = "render-state-snapshot"
        feed.reason = "saving-render-state"
        val stateStarted = System.nanoTime()
        try {
            stateSnapshot = captureRenderState(RENDER_STATE)
        } finally {
            feed.renderStateSnapshotDurationMicros = elapsedMicros(stateStarted)
        }
        feed.stage = SpiritLeapPovRenderAttempt.CAMERA_STAGE
        feed.reason = "priming-camera"
        prepareFeedCamera(feed, client.level, feed.player)
        feed.camera.update(deltaTracker)
        feed.stage = "private-renderer-initialization"
        feed.reason = "initializing"
        val rendererInitStarted = System.nanoTime()
        try {
            ensureRenderer(client, feed, deltaTracker)
        } finally {
            feed.rendererInitDurationMicros = elapsedMicros(rendererInitStarted)
        }
        feed.stage = "target-allocation"
        feed.reason = "allocating"
        val targetAllocationStarted = System.nanoTime()
        try {
            if (!ensureTarget(feed, client, activeFeedCount)) {
                targetUnavailable = true
                return
            }
        } finally {
            feed.targetAllocationDurationMicros = elapsedMicros(targetAllocationStarted)
        }
        feed.reason = "ready"
        renderAttemptOperations.configure(feed, client, allocator, deltaTracker, renderSky)
        val gameRenderState = client.gameRenderer.gameRenderState()
        val activeRenderer = renderer!!
        val previousCameraType = gameRenderState.optionsRenderState.cameraType
        val previousBobView = gameRenderState.optionsRenderState.bobView
        val previousPovPass = activePovPass
        val previousActiveTarget = activeRenderTarget
        val gameLevelState = object : MutableStateRef<LevelRenderState> {
            override fun get(): LevelRenderState? =
                (gameRenderState as GameRenderStateSpiritLeapAccessor).`geileraddons$getLevelRenderState`()
            override fun set(state: LevelRenderState?) {
                (gameRenderState as GameRenderStateSpiritLeapAccessor).`geileraddons$setLevelRenderState`(state)
            }
        }
        val rendererLevelState = object : MutableStateRef<LevelRenderState> {
            override fun get(): LevelRenderState? =
                (activeRenderer as LevelRenderStateSpiritLeapAccessor).`geileraddons$getLevelRenderState`()
            override fun set(state: LevelRenderState?) {
                (activeRenderer as LevelRenderStateSpiritLeapAccessor).`geileraddons$setLevelRenderState`(state)
            }
        }
        var scopedPassFailure: Throwable? = null
        try {
            withTemporaryState(gameLevelState, rendererLevelState, feed.levelRenderState) {
                activePovPass = true
                activeRenderTarget = scratchTarget
                gameRenderState.optionsRenderState.cameraType = CameraType.FIRST_PERSON
                // View bob made stationary teammate POVs shake; the feed never wants it (Q-13).
                gameRenderState.optionsRenderState.bobView = false
                try {
                    renderAttempt.execute(renderAttemptOperations)
                } finally {
                    gameRenderState.optionsRenderState.bobView = previousBobView
                    gameRenderState.optionsRenderState.cameraType = previousCameraType
                    activeRenderTarget = previousActiveTarget
                    activePovPass = previousPovPass
                }
            }
        } catch (failure: RuntimeException) {
            scopedPassFailure = failure
        } catch (failure: Error) {
            scopedPassFailure = failure
        } finally {
            renderAttemptOperations.clear()
        }
        if (scopedPassFailure is Error) throw scopedPassFailure
        if (scopedPassFailure is RuntimeException) throw scopedPassFailure
        attemptFailure = renderAttempt.failure()
        val routeFailure = privateRenderTargetRouteFailure(
            feed.levelTargetRouteObserved, feed.levelTargetRouteMismatch,
            feed.frameGraphClearRouteObserved, feed.frameGraphClearRouteMismatch,
        )
        var routeRejectedAttempt = false
        if (routeFailure != null && attemptFailure == null) {
            attemptFailure = IllegalStateException("private-render-target-route-$routeFailure")
            routeRejectedAttempt = true
        }
        if (attemptFailure != null) {
            val observedRouteMismatch = feed.levelTargetRouteMismatch || feed.frameGraphClearRouteMismatch
            if (routeRejectedAttempt || observedRouteMismatch) {
                attemptFailureStage = "target-routing"
                feed.reason = routeFailure!!
            } else {
                attemptFailureStage = renderAttempt.failureStage()
            }
            feed.stage = attemptFailureStage
        } else {
            privateRenderSucceeded = true
        }
        if (attemptFailure == null) {
            if (FabricLoader.getInstance().isModLoaded("sodium")) {
                if (hasObservedWrongSodiumRoute(
                        feed.sodiumMainTargetRouteObserved, feed.sodiumMainTargetRouteVerified,
                        feed.sodiumTranslucentTargetRouteObserved, feed.sodiumTranslucentTargetRouteVerified,
                    )
                ) throw IllegalStateException("observed-private-terrain-route-mismatch")
                val observed = feed.sodiumMainTargetRouteObserved || feed.sodiumTranslucentTargetRouteObserved
                sodiumTargetRouteStatus = if (observed) "private-route-observed" else "routes-not-observed-after-capability-preflight"
            }
            feed.stage = "render-result"
            feed.reason = "awaiting-state-restore"
        }
    } catch (failure: RuntimeException) {
        attemptFailure = failure
        attemptFailureStage = feed.stage
    } catch (failure: Error) {
        attemptFailure = failure
        attemptFailureStage = feed.stage
    } finally {
        if (attemptFailure != null) povSessionState.latchFailure()
        val snapshot = stateSnapshot
        if (snapshot != null) {
            if (attemptFailure == null && !targetUnavailable) {
                feed.stage = "state-restoration"
                feed.reason = "restoring-render-state"
            }
            val restoreStarted = System.nanoTime()
            try {
                restoreRenderState(RENDER_STATE, snapshot)
                stateRestorationSucceeded = true
                if (attemptFailure == null && !targetUnavailable) {
                    feed.stage = "render-result"
                    feed.reason = "awaiting-state-restore"
                }
            } catch (restoreFailure: RuntimeException) {
                if (attemptFailure == null) attemptFailureStage = "state-restoration"
                attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, restoreFailure)
                povSessionState.latchFailure()
                try {
                    restoreRenderState(RENDER_STATE, snapshot)
                    stateRestorationSucceeded = true
                } catch (finalRestoreFailure: RuntimeException) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, finalRestoreFailure)
                } catch (finalRestoreFailure: Error) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, finalRestoreFailure)
                }
            } catch (restoreFailure: Error) {
                if (attemptFailure == null) attemptFailureStage = "state-restoration"
                attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, restoreFailure)
                povSessionState.latchFailure()
                try {
                    restoreRenderState(RENDER_STATE, snapshot)
                    stateRestorationSucceeded = true
                } catch (finalRestoreFailure: RuntimeException) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, finalRestoreFailure)
                } catch (finalRestoreFailure: Error) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, finalRestoreFailure)
                }
            } finally {
                feed.renderStateRestoreDurationMicros = elapsedMicros(restoreStarted)
            }
        }
        if (attemptFailure != null) {
            if (stateRestorationSucceeded) {
                try {
                    closeNow(false)
                } catch (cleanupFailure: RuntimeException) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, cleanupFailure)
                    failClosedOnCleanupFailure(cleanupFailure)
                    deferFullResourceCleanup("render-cleanup-failed-${boundedFailureType(cleanupFailure.javaClass.simpleName)}")
                } catch (cleanupFailure: Error) {
                    attemptFailure = SpiritLeapPovRenderAttempt.combineFailure(attemptFailure, cleanupFailure)
                    failClosedOnCleanupFailure(IllegalStateException("renderer-cleanup-failed"))
                    deferFullResourceCleanup("render-cleanup-failed-${boundedFailureType(cleanupFailure.javaClass.simpleName)}")
                }
            } else {
                retainPendingRenderStateRestore(stateSnapshot)
                deferFullResourceCleanup(if (stateSnapshot == null) "render-state-snapshot-unavailable" else "render-state-restore-failed")
            }
        }
        if (attemptFailure != null) {
            latchProbeFailureSafely(feed, client.level?.gameTime ?: 0L, attemptFailure!!, attemptFailure!!, attemptFailureStage)
        }
        feed.attemptDurationMicros = elapsedMicros(attemptStarted)
        feedScheduler.renderAttemptCompleted(System.nanoTime())
        renderingFeed = previousRenderingFeed
    }
    if (attemptFailure == null && now - lastViewStatsNanos >= VIEW_STATS_INTERVAL_NANOS) {
        lastViewStatsNanos = now
        SpiritLeapMenuModule.recordEvent(client.level?.gameTime ?: 0L,
            "POV_VIEW_STATS quadrant=${feed.quadrant} frames=${feed.successfulFrameCount} " +
                "sourcePixels=${feed.sourcePixelSample} ${SpiritLeapPrivateRenderers.stats()}")
    }
    val failure = attemptFailure
    if (failure == null && shouldPublishCompletedFrame(privateRenderSucceeded, stateRestorationSucceeded, povSessionState.failureLatched())) {
        requestSourcePixelSample(feed, scratchTarget, incrementSaturated(feed.successfulFrameCount), System.nanoTime())
        if (guiFramePublication.queue(feed.quadrant)) {
            pendingPublicationTarget = scratchTarget
            feed.stage = "gui-publication"
            feed.reason = "awaiting-gui-pass"
            feed.status = "ready(publication=awaiting-gui-pass)"
            feed.publicationStatus = "awaiting-gui-pass"
        } else {
            feed.stage = "gui-publication"
            feed.reason = "another-gui-publication-pending"
            feed.publicationStatus = "discarded-pending-publication"
        }
    }
    if (failure is Error) throw failure
}
