package geiler.addons.client.module.impl

import com.mojang.blaze3d.systems.RenderSystem
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RenderStateSnapshot
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.LevelRenderer

internal fun SpiritLeapPovRenderer.close() {
    val request = closeRequestGeneration.incrementAndGet()
    val generation = lifecycleGeneration.get()
    val closeOnRenderThread = Runnable {
        if (closeRequestGeneration.get() != request || lifecycleGeneration.get() != generation) return@Runnable
        if (activeRenderTarget != null) {
            clearCachedFramesOnCleanup = true
            clearPublishedFrameState("cleared-menu-close")
            deferFullResourceCleanup("menu-closed-during-private-render")
        } else closeNow()
    }
    if (RenderSystem.isOnRenderThread()) closeOnRenderThread.run()
    else executeOnMinecraftRenderThread(closeOnRenderThread)
}

internal fun SpiritLeapPovRenderer.releaseIfAllocated() {
    if (hasAllocatedResources()) closeNow()
}

internal fun SpiritLeapPovRenderer.releaseRendererIfAllocated() {
    if (hasPrivateRendererResources()) closeNow(false)
}

internal fun SpiritLeapPovRenderer.latchProbeFailure(feed: FeedState, gameTick: Long, failure: Throwable) =
    latchProbeFailure(feed, gameTick, failure, feed.stage)

internal fun SpiritLeapPovRenderer.latchProbeFailure(feed: FeedState, gameTick: Long, failure: Throwable, failureStage: String) {
    povSessionState.latchFailure()
    val recordDiagnostic = !probeFailureDiagnosticRecorded
    if (recordDiagnostic) {
        probeFailureDiagnosticRecorded = true
        probeFailureReason = boundedFailureType(SpiritLeapPovRenderAttempt.failureType(failure))
        probeFailureStage = SpiritLeapMenuModule.boundedDiagnosticText(failureStage, 32)
    }
    // Set the fail-closed feed state before any stack formatting or log I/O can fail.
    markProbeFailureFeeds()
    if (!recordDiagnostic) return
    probeFailureTopSite = SpiritLeapPovRenderAttempt.failureTopSite(failure)
    SpiritLeapMenuModule.recordEvent(gameTick, "POV_PROBE_LATCHED quadrant=" + feed.quadrant +
        " type=" + probeFailureReason + " stage=" + probeFailureStage + " top=" + probeFailureTopSite + " " +
        SpiritLeapPovRenderAttempt.failureSummary(failureStage, failure))
}

internal fun SpiritLeapPovRenderer.latchProbeFailureSafely(feed: FeedState, gameTick: Long, failure: Throwable,
    primary: Throwable, failureStage: String) {
    try {
        latchProbeFailure(feed, gameTick, failure, failureStage)
    } catch (diagnosticFailure: RuntimeException) {
        SpiritLeapPovRenderAttempt.combineFailure(primary, diagnosticFailure)
    } catch (diagnosticFailure: Error) {
        SpiritLeapPovRenderAttempt.combineFailure(primary, diagnosticFailure)
    }
}

internal fun SpiritLeapPovRenderer.deferFeedTargetCleanup(reason: String) {
    val hasTargets = scratchTarget != null || povTranslucentTarget != null ||
        clearCachedFramesOnCleanup && hasPublishedFrameTargets()
    if (!hasTargets) return
    feedTargetCleanupPending = true
    feedTargetCleanupReason = boundedFailureType(reason)
    if (!feedTargetCleanupDiagnosticReported) {
        feedTargetCleanupDiagnosticReported = true
        try {
            val client = Minecraft.getInstance()
            val gameTick = client.level?.gameTime ?: 0L
            SpiritLeapMenuModule.recordEvent(gameTick,
                "POV_TARGET_CLEANUP_DEFERRED reason=" + feedTargetCleanupReason)
        } catch (_: RuntimeException) {
            // Keep cleanup diagnostics from turning a fail-closed render path into another failure.
        }
    }
}

internal fun SpiritLeapPovRenderer.deferFullResourceCleanup(reason: String) {
    // Also retain one retry when state restoration failed after resources were already detached.
    rendererCleanupPending = true
    deferFeedTargetCleanup(reason)
}

internal fun SpiritLeapPovRenderer.tryDeferredFeedTargetCleanup() {
    if (pendingRenderStateRestore.pending()) return
    val now = System.nanoTime()
    if (lastDeferredTargetCleanupTryNanos != 0L &&
        now - lastDeferredTargetCleanupTryNanos < DEFERRED_TARGET_CLEANUP_RETRY_NANOS) return
    lastDeferredTargetCleanupTryNanos = now
    var mainPassState: RenderStateSnapshot? = null
    try {
        // This callback runs after a later complete main LevelRenderer pass, so the old POV target
        // is no longer part of the active main render. Restore and verify before releasing anything.
        mainPassState = captureRenderState(RENDER_STATE)
        restoreRenderState(RENDER_STATE, mainPassState!!)
    } catch (failure: RuntimeException) {
        mainPassState?.let { retainPendingRenderStateRestore(it) }
        feedTargetCleanupReason = "later-main-state-restore-failed-" + boundedFailureType(failure.javaClass.simpleName)
        return
    } catch (failure: Error) {
        mainPassState?.let { retainPendingRenderStateRestore(it) }
        feedTargetCleanupReason = "later-main-state-restore-failed-" + boundedFailureType(failure.javaClass.simpleName)
        return
    }
    var rendererReleaseFailed = false
    if (rendererCleanupPending) {
        try {
            releaseRendererResources()
            rendererCleanupPending = false
        } catch (failure: RuntimeException) {
            rendererReleaseFailed = true
            failClosedOnCleanupFailure(failure)
        }
        try {
            restoreRenderState(RENDER_STATE, mainPassState!!)
        } catch (failure: RuntimeException) {
            retainPendingRenderStateRestore(mainPassState)
            deferFullResourceCleanup("post-renderer-release-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
            return
        } catch (failure: Error) {
            retainPendingRenderStateRestore(mainPassState)
            deferFullResourceCleanup("post-renderer-release-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
            return
        }
    }
    if (rendererReleaseFailed) return
    if (feedTargetCleanupPending) destroyTargetsAfterRestore(clearCachedFramesOnCleanup)
    if (!feedTargetCleanupPending && !rendererCleanupPending) {
        feedTargetCleanupDiagnosticReported = false
        feedTargetCleanupReason = "none"
        lastDeferredTargetCleanupTryNanos = 0L
    }
}

internal fun SpiritLeapPovRenderer.destroyFeedTargetsAfterRestore(): Boolean = destroyTargetsAfterRestore(true)

internal fun SpiritLeapPovRenderer.destroyScratchTargetAfterRestore(): Boolean = destroyTargetsAfterRestore(false)

internal fun SpiritLeapPovRenderer.destroyTargetsAfterRestore(includePublishedFrames: Boolean): Boolean {
    if (pendingRenderStateRestore.pending()) return false
    var stateSnapshot: RenderStateSnapshot? = null
    try {
        stateSnapshot = captureRenderState(RENDER_STATE)
        restoreRenderState(RENDER_STATE, stateSnapshot!!)
    } catch (failure: RuntimeException) {
        stateSnapshot?.let { retainPendingRenderStateRestore(it) }
        deferFullResourceCleanup("target-state-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
        return false
    } catch (failure: Error) {
        stateSnapshot?.let { retainPendingRenderStateRestore(it) }
        deferFullResourceCleanup("target-state-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
        return false
    }
    var cleanupFailure: RuntimeException? = null
    val workingTarget = scratchTarget
    if (workingTarget != null) {
        try {
            workingTarget.destroyBuffers()
            scratchTarget = null
        } catch (failure: RuntimeException) {
            cleanupFailure = attemptCleanup(cleanupFailure) { throw failure }
        }
    }
    val translucentTarget = povTranslucentTarget
    if (translucentTarget != null) {
        try {
            translucentTarget.destroyBuffers()
            povTranslucentTarget = null
        } catch (failure: RuntimeException) {
            cleanupFailure = attemptCleanup(cleanupFailure) { throw failure }
        }
    }
    if (includePublishedFrames) {
        for (feed in feeds) {
            val frameTarget = feed.frameTarget ?: continue
            try {
                frameTarget.destroyBuffers()
                feed.frameTarget = null
                feed.frameAvailable = false
                feed.lastSuccessfulFrameNanos = 0L
                clearCachedFrameIdentity(feed)
            } catch (failure: RuntimeException) {
                cleanupFailure = attemptCleanup(cleanupFailure) { throw failure }
            }
        }
    }
    if (cleanupFailure != null) {
        deferFeedTargetCleanup("target-destroy-failed-" + boundedFailureType(cleanupFailure!!.javaClass.simpleName))
        failClosedOnCleanupFailure(cleanupFailure!!)
        return false
    }
    try {
        restoreRenderState(RENDER_STATE, stateSnapshot!!)
    } catch (failure: RuntimeException) {
        retainPendingRenderStateRestore(stateSnapshot)
        deferFullResourceCleanup("target-post-release-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
        return false
    } catch (failure: Error) {
        retainPendingRenderStateRestore(stateSnapshot)
        deferFullResourceCleanup("target-post-release-restore-failed-" + boundedFailureType(failure.javaClass.simpleName))
        return false
    }
    feedTargetCleanupPending = false
    if (includePublishedFrames) clearCachedFramesOnCleanup = false
    return true
}

internal fun SpiritLeapPovRenderer.hasFeedTargets(): Boolean = scratchTarget != null || povTranslucentTarget != null || hasPublishedFrameTargets()

internal fun SpiritLeapPovRenderer.hasPublishedFrameTargets(): Boolean = feeds.any { it.frameTarget != null }

internal fun SpiritLeapPovRenderer.clearPublishedFrameState(publicationStatus: String) {
    discardPendingGuiPublication(publicationStatus)
    pendingPixelSample = null
    for (feed in feeds) {
        feed.frameAvailable = false
        feed.lastSuccessfulFrameNanos = 0L
        clearCachedFrameIdentity(feed)
        feed.clearObservedCardMapping()
        feed.publicationStatus = publicationStatus
        feed.sourcePixelSample = "hidden"
        feed.screenPixelSample = "hidden"
    }
}

internal fun SpiritLeapPovRenderer.clearCachedFrameIdentity(feed: FeedState) {
    feed.cachedFrameTargetName = null
    feed.cachedFrameTargetId = null
    feed.cachedFrameIdentityInvalidated = false
    feed.lastGuiDrawState = "hidden"
}

internal fun SpiritLeapPovRenderer.markProbeFailureFeeds() {
    val reason = "probe-failure-latched-" + probeFailureReason
    for (feed in feeds) {
        feed.stage = "probe-failure-latched"
        feed.reason = reason
        feed.status = "unavailable(reason=" + reason + ")"
    }
}

internal fun SpiritLeapPovRenderer.closeNow() = closeNow(true)

internal fun SpiritLeapPovRenderer.closeNow(clearFeed: Boolean) {
    if (!RenderSystem.isOnRenderThread()) {
        close()
        return
    }
    if (clearFeed) {
        SpiritLeapCameraHud.INSTANCE.clear()
        clearCachedFramesOnCleanup = true
        clearPublishedFrameState("cleared-menu-close")
    }
    if (activeRenderTarget != null) {
        deferFullResourceCleanup("cleanup-requested-during-private-render")
        return
    }
    if (!retryPendingRenderStateRestore()) {
        deferFullResourceCleanup("waiting-for-original-state-restore")
        return
    }
    if (renderStateRecoveryState.awaitingCompletedFrameBaseline()) {
        deferFullResourceCleanup("waiting-for-completed-frame-state-baseline")
        return
    }
    var stateSnapshot: RenderStateSnapshot? = null
    try {
        stateSnapshot = captureRenderState(RENDER_STATE)
        restoreRenderState(RENDER_STATE, stateSnapshot!!)
    } catch (stateFailure: RuntimeException) {
        stateSnapshot?.let { retainPendingRenderStateRestore(it) }
        deferFullResourceCleanup("pre-release-state-restore-failed-" + boundedFailureType(stateFailure.javaClass.simpleName))
        return
    } catch (stateFailure: Error) {
        stateSnapshot?.let { retainPendingRenderStateRestore(it) }
        deferFullResourceCleanup("pre-release-state-restore-failed-" + boundedFailureType(stateFailure.javaClass.simpleName))
        return
    }
    var cleanupFailure: RuntimeException? = null
    try {
        if (!releaseTargetsAfterStateRestore(RENDER_STATE, stateSnapshot!!, Runnable { releaseRendererResources() })) {
            retainPendingRenderStateRestore(stateSnapshot)
            deferFullResourceCleanup("pre-release-state-restore-failed")
            return
        }
    } catch (failure: RuntimeException) {
        cleanupFailure = failure
    }
    try {
        restoreRenderState(RENDER_STATE, stateSnapshot!!)
        rendererCleanupPending = false
    } catch (stateFailure: RuntimeException) {
        retainPendingRenderStateRestore(stateSnapshot)
        deferFullResourceCleanup("post-release-state-restore-failed-" + boundedFailureType(stateFailure.javaClass.simpleName))
        if (cleanupFailure != null) SpiritLeapPovRenderAttempt.combineFailure(cleanupFailure, stateFailure)
        else cleanupFailure = stateFailure
    } catch (stateFailure: Error) {
        retainPendingRenderStateRestore(stateSnapshot)
        deferFullResourceCleanup("post-release-state-restore-failed-" + boundedFailureType(stateFailure.javaClass.simpleName))
        if (cleanupFailure != null) SpiritLeapPovRenderAttempt.combineFailure(cleanupFailure, stateFailure)
        else cleanupFailure = IllegalStateException("post-release-state-restore-failed", stateFailure)
    }
    if (cleanupFailure != null) {
        deferFullResourceCleanup("renderer-release-failed-" + boundedFailureType(cleanupFailure!!.javaClass.simpleName))
        failClosedOnCleanupFailure(cleanupFailure!!)
    }
    if (rendererCleanupPending) return
    // The active world renderer is Minecraft-owned; only discard the queued reload reference
    // after all independently owned POV resources have been released.
    if (renderer == null) pendingResourceReload.clear()
    if (clearFeed) {
        val targetsReleased = destroyFeedTargetsAfterRestore()
        for (feed in feeds) {
            resetFeedCamera(feed)
            feed.resetForClosedMenu()
        }
        povSessionState.menuClosed()
        warmupQuadrant = -1
        feedScheduler.reset()
        status = if (targetsReleased) "idle(reason=resources-released)" else "idle(reason=resource-cleanup-deferred)"
    }
    cleanupFailure?.let { failClosedOnCleanupFailure(it) }
}

internal fun SpiritLeapPovRenderer.releaseRendererResources() {
    if (activePovPass || activeRenderTarget != null) throw IllegalStateException("pov-render-still-active")
    activeRenderTarget = null
    var cleanupFailure: RuntimeException? = null
    renderer = null
    attachedLevel = null
    val oldFogRenderer = fogRenderer
    if (oldFogRenderer != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure, Runnable { oldFogRenderer.close() }) {
            if (fogRenderer === oldFogRenderer) fogRenderer = null
        }
    }
    val oldTransparencyChain = transparencyChain
    if (oldTransparencyChain != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure, Runnable { oldTransparencyChain.close() }) {
            if (transparencyChain === oldTransparencyChain) transparencyChain = null
        }
    }
    val oldTransparencyProjectionBuffer = transparencyProjectionBuffer
    if (oldTransparencyProjectionBuffer != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure,
            Runnable { oldTransparencyProjectionBuffer.close() }) {
            if (transparencyProjectionBuffer === oldTransparencyProjectionBuffer) transparencyProjectionBuffer = null
        }
    }
    val oldPovGlobalSettingsUniform = povGlobalSettingsUniform
    if (oldPovGlobalSettingsUniform != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure,
            Runnable { oldPovGlobalSettingsUniform.close() }) {
            if (povGlobalSettingsUniform === oldPovGlobalSettingsUniform) povGlobalSettingsUniform = null
        }
    }
    if (transparencyChain == null && transparencyProjectionBuffer == null) transparencyProjection = null
    val oldPovProjectionBuffer = povProjectionBuffer
    if (oldPovProjectionBuffer != null) {
        cleanupFailure = attemptCleanupAndClearAfterSuccess(cleanupFailure,
            Runnable { oldPovProjectionBuffer.close() }) {
            if (povProjectionBuffer === oldPovProjectionBuffer) {
                povProjectionBuffer = null
                povProjection = null
            }
        }
    }
    for (feed in feeds) {
        cleanupFailure = attemptCleanup(cleanupFailure) { closeFeedRenderer(feed) }
        cleanupFailure = attemptCleanup(cleanupFailure) {
            feed.cameraHistory.clear {
                feed.camera.setLevel(null)
                clearCameraEntity(feed.camera)
                feed.camera.reset()
            }
        }
        cleanupFailure = attemptCleanup(cleanupFailure) { feed.levelRenderState.reset() }
    }
    cleanupFailure?.let {
        failClosedOnCleanupFailure(it)
        throw it
    }
}

internal fun SpiritLeapPovRenderer.failClosedOnCleanupFailure(failure: RuntimeException) {
    val firstFailure = !rendererCleanupFailed
    rendererCleanupFailed = true
    for (feed in feeds) {
        feed.stage = "cleanup"
        feed.reason = "renderer-cleanup-failed"
        feed.status = "unavailable(reason=renderer-cleanup-failed)"
    }
    if (firstFailure) {
        try {
            val client = Minecraft.getInstance()
            val gameTick = client.level?.gameTime ?: 0L
            SpiritLeapMenuModule.recordEvent(gameTick,
                "POV_RENDERER_CLEANUP_FAILED type=" + boundedFailureType(failure.javaClass.simpleName))
        } catch (_: RuntimeException) {
            // Keep best-effort diagnostics from turning renderer cleanup into a main-render failure.
        }
    }
}

internal fun SpiritLeapPovRenderer.attemptCleanup(priorFailure: RuntimeException?, cleanup: Runnable): RuntimeException? {
    return try {
        cleanup.run()
        priorFailure
    } catch (failure: RuntimeException) {
        if (priorFailure == null) failure else {
            SpiritLeapPovRenderAttempt.combineFailure(priorFailure, failure)
            priorFailure
        }
    }
}
