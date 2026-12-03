package geiler.addons.client.module.impl

import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RenderStateRestoreContext
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RenderStateSnapshot
import geiler.addons.client.render.CameraSpiritLeapAccess
import java.util.Optional
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.player.Player

internal fun SpiritLeapPovRenderer.prepareFeedCamera(feed: FeedState, level: ClientLevel?, player: Player?) {
    if (level == null || player == null) {
        feed.cameraHistory.bind(level, player, Runnable {})
        return
    }
    feed.cameraHistory.bind(level, player) {
        feed.camera.setLevel(null)
        clearCameraEntity(feed.camera)
        feed.camera.reset()
        feed.camera.setLevel(level)
        feed.camera.setEntity(player)
        (feed.camera as CameraSpiritLeapAccess).`geileraddons$primeEyeHeightHistory`(player.eyeHeight)
    }
}

internal fun SpiritLeapPovRenderer.resetFeedCamera(feed: FeedState) {
    feed.cameraHistory.clear {
        feed.camera.setLevel(null)
        clearCameraEntity(feed.camera)
        feed.camera.reset()
    }
}

/** Preserve the Java renderer's explicit null clear despite Camera's non-null Kotlin annotation. */
internal fun SpiritLeapPovRenderer.clearCameraEntity(camera: Camera) {
    camera.setEntity(Optional.empty<net.minecraft.world.entity.Entity>().orElse(null))
}

internal fun SpiritLeapPovRenderer.resetAllFeedCameras() {
    for (feed in feeds) resetFeedCamera(feed)
}

internal fun SpiritLeapPovRenderer.activeFeed(): FeedState? =
    if (activePovPass && activeRenderTarget != null && activeRenderTarget === scratchTarget) renderingFeed else null

internal fun SpiritLeapPovRenderer.firstLoadedUnverifiedRenderModifier(loader: FabricLoader): String? {
    for (modId in UNVERIFIED_RENDER_MODIFIERS) if (loader.isModLoaded(modId)) return modId
    return null
}

internal fun SpiritLeapPovRenderer.incrementSaturated(value: Long): Long = if (value == Long.MAX_VALUE) value else value + 1L

internal fun SpiritLeapPovRenderer.retainPendingRenderStateRestore(snapshot: RenderStateSnapshot?) {
    if (snapshot == null) return
    pendingRenderStateRestore.retain(snapshot)
    try {
        val client = Minecraft.getInstance()
        pendingRenderStateRestoreContext = RenderStateRestoreContext(
            client.level, client.gameRenderer.mainRenderTarget(), client.window.width, client.window.height,
        )
    } catch (_: RuntimeException) {
        pendingRenderStateRestoreContext = null
    }
    lastPendingStateRestoreTryNanos = 0L
}

internal fun SpiritLeapPovRenderer.retryPendingRenderStateRestore(): Boolean {
    if (!pendingRenderStateRestore.pending()) {
        pendingRenderStateRestoreContext = null
        return true
    }
    if (!matchesCurrentRenderStateRestoreContext(pendingRenderStateRestoreContext)) {
        // Captured GPU outputs can be replaced when the level or window changes; wait for a completed frame baseline.
        pendingRenderStateRestore.clear()
        pendingRenderStateRestoreContext = null
        lastPendingStateRestoreTryNanos = 0L
        renderStateRecoveryState.obsoleteSnapshotDiscarded()
        feedTargetCleanupReason = "obsolete-state-snapshot-discarded-after-context-change"
        return false
    }
    val now = System.nanoTime()
    if (!shouldRetryDeferredCleanup(now, lastPendingStateRestoreTryNanos)) return false
    lastPendingStateRestoreTryNanos = now
    if (!pendingRenderStateRestore.retry(RENDER_STATE)) return false
    pendingRenderStateRestoreContext = null
    lastPendingStateRestoreTryNanos = 0L
    return true
}

internal fun SpiritLeapPovRenderer.establishFreshRenderStateBaselineAfterCompletedFrame(): Boolean {
    if (!renderStateRecoveryState.awaitingCompletedFrameBaseline()) return true
    var baseline: RenderStateSnapshot? = null
    try {
        baseline = captureRenderState(RENDER_STATE)
        restoreRenderState(RENDER_STATE, baseline)
        return renderStateRecoveryState.acceptCompletedFrameBaseline(true, true)
    } catch (stateFailure: RuntimeException) {
        if (baseline != null) retainPendingRenderStateRestore(baseline)
        deferFullResourceCleanup("fresh-frame-state-baseline-failed-${boundedFailureType(stateFailure.javaClass.simpleName)}")
        return false
    } catch (stateFailure: Error) {
        if (baseline != null) retainPendingRenderStateRestore(baseline)
        deferFullResourceCleanup("fresh-frame-state-baseline-failed-${boundedFailureType(stateFailure.javaClass.simpleName)}")
        return false
    }
}

internal fun SpiritLeapPovRenderer.matchesCurrentRenderStateRestoreContext(context: RenderStateRestoreContext?): Boolean {
    if (context == null) return false
    return try {
        val client = Minecraft.getInstance()
        isSameRenderStateRestoreContext(
            context.level, context.mainTarget, context.windowWidth, context.windowHeight,
            client.level, client.gameRenderer.mainRenderTarget(), client.window.width, client.window.height,
        )
    } catch (_: RuntimeException) {
        false
    }
}

internal fun SpiritLeapPovRenderer.isSupportedGpuBackend(backendName: String?): Boolean =
    "OpenGL".equals(backendName, ignoreCase = true) || "Vulkan".equals(backendName, ignoreCase = true)

internal fun SpiritLeapPovRenderer.hasInstalledCapabilityVersion(version: String?): Boolean =
    !version.isNullOrBlank() && !"unknown".equals(version, ignoreCase = true)
