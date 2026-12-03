package geiler.addons.client.module.impl

import com.mojang.blaze3d.resource.GraphicsResourceAllocator
import com.mojang.blaze3d.systems.RenderSystem
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import java.util.Locale
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft

internal fun SpiritLeapPovRenderer.feedDiagnosticState(feed: FeedState): String {
    val now = System.nanoTime()
    val frameAgeMillis = feed.frameAgeMillis(now)
    val client = Minecraft.getInstance()
    val cameraBinding = if (feed.player == null || client.level == null) "no-target"
    else if (feed.cameraHistory.isBoundTo(client.level, feed.player)) "matched"
    else if (feed.cameraHistory.isBound()) "mismatch" else "unbound"
    val visibleFrame = isCachedFrameFresh(feed.frameAvailable, feed.lastSuccessfulFrameNanos, now) && feed.frameTarget != null
    val frameState = if (visibleFrame) "cached" else if (feed.frameAvailable) "expired" else "hidden"
    val sodiumLoaded = FabricLoader.getInstance().isModLoaded("sodium")
    val opaqueRoute = if (sodiumLoaded) routeDiagnostic(feed.sodiumMainTargetRouteObserved, feed.sodiumMainTargetRouteVerified) else "not-required"
    val translucentRoute = if (sodiumLoaded) routeDiagnostic(feed.sodiumTranslucentTargetRouteObserved, feed.sodiumTranslucentTargetRouteVerified) else "not-required"
    val targetSize = feed.frameTarget?.let { "${it.width}x${it.height}" } ?: "none"
    return "stage=${feed.stage},reason=${feed.reason}" +
        ",fabricContext[preparations=${feed.contextPreparationCount},prepared=${feed.contextPreparationSuccessCount},last=${feed.contextPreparationStatus}]" +
        ",levelExtraction[successes=${feed.levelExtractionSuccessCount},last=${feed.levelExtractionStatus}]" +
        ",timingUs[select=${feed.selectionDurationMicros},chunks=${feed.chunkCheckDurationMicros},stateSnapshot=${feed.renderStateSnapshotDurationMicros},stateRestore=${feed.renderStateRestoreDurationMicros},renderer=${feed.rendererInitDurationMicros},target=${feed.targetAllocationDurationMicros},attempt=${feed.attemptDurationMicros},render=${feed.privateRenderDurationMicros}]" +
        ",terrainRoutes[opaque=$opaqueRoute,translucent=$translucentRoute]" +
        ",layerGroupRoutes[opaque=${routeDiagnostic(feed.layerGroupOpaqueObserved, feed.layerGroupOpaqueVerified)},translucent=${routeDiagnostic(feed.layerGroupTranslucentObserved, feed.layerGroupTranslucentVerified)}]" +
        ",terrain[batches=${feed.vanillaTerrainBatches},sodiumLayers=${feed.sodiumLayerCalls},nvidium=${feed.nvidiumWorldPasses}/${feed.nvidiumTranslucentPasses},visibleSections=${feed.visibleTerrainSections}]" +
        ",globals=${feed.globalSettingsUniformState},projection=${feed.projectionState}" +
        ",pixelSample[source=${feed.sourcePixelSample},screen=${feed.screenPixelSample}]" +
        ",camera[${cameraDiagnosticState(feed, cameraBinding)},ticks=${feed.cameraHistory.advancedTicks()}]" +
        ",targetRoute[level=${feed.lastLevelTargetRoute},frameClear=${feed.lastFrameGraphClearRoute},levelObserved=${feed.levelTargetRouteObserved},clearObserved=${feed.frameGraphClearRouteObserved},verified=${privateRenderTargetRouteFailure(feed.levelTargetRouteObserved, feed.levelTargetRouteMismatch, feed.frameGraphClearRouteObserved, feed.frameGraphClearRouteMismatch) == null}]" +
        ",state=${feed.status}(target=${if (feed.targetName == null) "none" else "loaded"},targetSize=$targetSize,chunks=${feed.loadedViewChunkCount}/$VIEW_NEIGHBORHOOD_CHUNK_COUNT,frame=$frameState,frames=${feed.successfulFrameCount},ageMs=$frameAgeMillis)" +
        ",publication=${feed.publicationStatus}" +
        ",cacheIdentity=${if (feed.cachedFrameTargetName == null) "unbound" else if (feed.cachedFrameIdentityInvalidated) "invalidated" else "bound"}" +
        ",cardMapping=${if (!feed.hasObservedCardMapping) "unobserved" else if (feed.lastObservedCardTargetName == null) "absent" else "present"}" +
        ",guiDraw[state=${feed.lastGuiDrawState},queuedBlits=${feed.guiBlitsQueued},lastFrame=${feed.lastGuiBlitFrameCount}]"
}

internal fun SpiritLeapPovRenderer.cameraDiagnosticState(feed: FeedState, cameraBinding: String): String {
    val player = feed.player ?: return "target=$cameraBinding,subject=none,entity=none"
    val position = feed.camera.position()
    if (position == null) return "target=$cameraBinding,subject=uninitialized,entity=unknown"
    val cameraEntityMatches = feed.camera.entity() === player
    val subject = if (feed.fixedCameraProbe) "local-player-probe" else "teammate"
    val entity = if (cameraEntityMatches) "target-match" else "target-mismatch"
    return "target=$cameraBinding,subject=$subject,entity=$entity,id=${player.uuid}" +
        String.format(Locale.ROOT, ",offset=[%.2f,%.2f,%.2f],yaw=%.1f,pitch=%.1f,fov=%.1f",
            position.x - player.x, position.y - player.y, position.z - player.z,
            feed.camera.yRot(), feed.camera.xRot(), feed.camera.getFov())
}

internal fun SpiritLeapPovRenderer.routeDiagnostic(observed: Boolean, verified: Boolean): String =
    if (!observed) "not-observed" else if (verified) "verified" else "mismatch"

/** Publishes the private target only after the deferred GUI blits have been consumed. */
internal fun SpiritLeapPovRenderer.publishPendingFrameAfterGuiPass() {
    if (!RenderSystem.isOnRenderThread()) return
    val quadrant = guiFramePublication.takeAfterGuiRender()
    if (quadrant < 0) return
    val completedTarget = pendingPublicationTarget
    pendingPublicationTarget = null
    val feed = feeds[quadrant]
    val client = Minecraft.getInstance()
    if (!isActive(client)) {
        clearPublishedFrameState("cleared-menu-close")
        povSessionState.menuClosed()
        warmupQuadrant = -1
        feed.publicationStatus = "discarded-menu-closed"
        return
    }
    if (completedTarget == null || completedTarget !== scratchTarget || activeRenderTarget != null ||
        pendingRenderStateRestore.pending() || renderStateRecoveryState.awaitingCompletedFrameBaseline() ||
        !povSessionState.publishAfterGuiPass(true, true, true)
    ) {
        feed.stage = "gui-publication"
        feed.reason = "discarded-incomplete-gui-publication"
        feed.publicationStatus = "discarded-incomplete"
        return
    }
    val previousFrameTarget = feed.frameTarget
    feed.frameTarget = completedTarget
    scratchTarget = previousFrameTarget
    feed.frameAvailable = true
    feed.lastSuccessfulFrameNanos = System.nanoTime()
    feed.cachedFrameTargetName = feed.targetName
    feed.cachedFrameTargetId = feed.player?.uuid
    feed.cachedFrameIdentityInvalidated = !feed.fixedCameraProbe && !feed.matchesObservedCardTarget(feed.targetName)
    feed.lastGuiDrawState = "awaiting-draw"
    feed.stage = "gui-publication"
    feed.reason = "published-after-gui-pass"
    feed.status = "ready"
    feed.publicationStatus = "published-after-gui-pass"
    if (feed.successfulFrameCount < Long.MAX_VALUE) feed.successfulFrameCount++
}

internal fun SpiritLeapPovRenderer.discardPendingGuiPublication(reason: String) {
    val quadrant = guiFramePublication.discard()
    pendingPublicationTarget = null
    if (quadrant < 0) return
    val feed = feeds[quadrant]
    feed.stage = "gui-publication"
    feed.reason = reason
    feed.publicationStatus = reason
}

internal fun SpiritLeapPovRenderer.markRenderScheduleWait(activeFeedCount: Int, nowNanos: Long, updateFps: Int) {
    val selectedQuadrants = selectedFeedQuadrants(activeFeedCount, feeds)
    for (feedIndex in 0 until FEED_COUNT) {
        if (!selectedQuadrants[feedIndex]) continue
        val feed = feeds[feedIndex]
        if (feed.targetName == null || !feed.chunkNeighborhoodLoaded) continue
        feed.stage = "render-schedule"
        feed.reason = if (feed.hasUpdated && !shouldUpdateFeed(nowNanos, feed.lastUpdateNanos, true, updateFps)) {
            "per-feed-fps-cap"
        } else "global-render-gap"
    }
}

