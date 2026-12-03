package geiler.addons.client.module.impl

import com.mojang.blaze3d.systems.RenderSystem
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import java.util.HashMap
import java.util.Locale
import java.util.UUID
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.world.entity.player.Player

internal fun SpiritLeapPovRenderer.observeToggleState() {
    val moduleEnabled = SpiritLeapMenuModule.INSTANCE.isEnabled()
    val povsEnabled = SpiritLeapMenuModule.povsEnabled()
    if (!povToggleStateObserved) {
        povToggleStateObserved = true
        previousModuleEnabled = moduleEnabled
        previousPovsEnabled = povsEnabled
        if (moduleEnabled && povsEnabled) beginLifecycleBoundary()
        return
    }
    if (isToggleActivation(previousModuleEnabled, previousPovsEnabled, moduleEnabled, povsEnabled)) {
        beginLifecycleBoundary()
    } else if (previousModuleEnabled && !moduleEnabled || previousPovsEnabled && !povsEnabled) {
        close()
    }
    previousModuleEnabled = moduleEnabled
    previousPovsEnabled = povsEnabled
}

internal fun SpiritLeapPovRenderer.onFeatureEnabled() {
    if (RenderSystem.isOnRenderThread()) {
        beginLifecycleBoundary()
        return
    }
    val generation = lifecycleGeneration.incrementAndGet()
    closeRequestGeneration.incrementAndGet()
    executeOnMinecraftRenderThread {
        if (lifecycleGeneration.get() != generation || !SpiritLeapMenuModule.INSTANCE.isEnabled()) return@executeOnMinecraftRenderThread
        requestLifecycleResetOnRenderThread()
    }
}

internal fun SpiritLeapPovRenderer.onWorldChangedOnRenderThread() {
    lifecycleGeneration.incrementAndGet()
    closeRequestGeneration.incrementAndGet()
    clearLoadedPlayerLookup()
    resetAllFeedCameras()
    lifecycleResetPending = true
    closeNow()
    applyPendingLifecycleReset()
}

internal fun SpiritLeapPovRenderer.beginLifecycleBoundary() {
    if (!RenderSystem.isOnRenderThread()) {
        onFeatureEnabled()
        return
    }
    requestLifecycleResetOnRenderThread()
}

internal fun SpiritLeapPovRenderer.requestLifecycleResetOnRenderThread() {
    lifecycleGeneration.incrementAndGet()
    closeRequestGeneration.incrementAndGet()
    clearLoadedPlayerLookup()
    lifecycleResetPending = true
    if (hasAllocatedResources()) closeNow()
    applyPendingLifecycleReset()
}

internal fun SpiritLeapPovRenderer.executeOnMinecraftRenderThread(action: Runnable) {
    val client: Minecraft? = try {
        Minecraft.getInstance()
    } catch (_: RuntimeException) {
        // Before Minecraft exists there can be no live Leap targets to release.
        if (!hasAllocatedResources()) return
        return
    }
    if (client == null) {
        if (!hasAllocatedResources()) return
        return
    }
    client.execute {
        if (!RenderSystem.isOnRenderThread()) return@execute
        action.run()
    }
}

internal fun SpiritLeapPovRenderer.applyPendingLifecycleReset() {
    if (!lifecycleResetPending || pendingRenderStateRestore.pending() || activeRenderTarget != null ||
        feedTargetCleanupPending || rendererCleanupPending
    ) return
    povSessionState.resetAtLifecycleBoundary()
    probeFailureReason = "none"
    probeFailureStage = "none"
    probeFailureTopSite = "none"
    probeFailureDiagnosticRecorded = false
    rendererCleanupFailed = false
    rendererProfile = null
    sodiumAdapterVerificationAttempted = false
    sodiumTerrainPassAccessor.clear()
    sodiumTargetRouteStatus = "not-checked"
    warmupQuadrant = -1
    feedScheduler.reset()
    resetAllFeedCameras()
    for (feed in feeds) feed.resetForLifecycleBoundary()
    lifecycleResetPending = false
}

internal fun SpiritLeapPovRenderer.resetSessionAfterSuccessfulReload() {
    povSessionState.resourceReloadSucceeded()
    probeFailureReason = "none"
    probeFailureStage = "none"
    probeFailureTopSite = "none"
    probeFailureDiagnosticRecorded = false
    rendererProfile = null
    sodiumAdapterVerificationAttempted = false
    sodiumTerrainPassAccessor.clear()
    resetAllFeedCameras()
    sodiumTargetRouteStatus = "not-checked"
    warmupQuadrant = -1
    feedScheduler.reset()
    for (feed in feeds) {
        feed.stage = "resource-reload"
        feed.reason = "reloaded"
        feed.status = "waiting(reason=resource-reload)"
    }
}

internal fun SpiritLeapPovRenderer.findEligibleCard(
    targetName: String?, targetQuadrant: Int, cards: List<SpiritLeapRoster.Card?>?,
): SpiritLeapRoster.Card? {
    if (targetName.isNullOrBlank() || cards == null) return null
    for (card in cards) {
        if (card == null) continue
        val member = card.member() ?: continue
        if (card.quadrant() != targetQuadrant) continue
        if (!member.empty() && member.online() && !member.dead() && member.name().equals(targetName, ignoreCase = true)) return card
    }
    return null
}

internal fun SpiritLeapPovRenderer.findEligibleCardForQuadrant(
    targetQuadrant: Int, cards: List<SpiritLeapRoster.Card?>?,
): SpiritLeapRoster.Card? {
    if (cards == null) return null
    for (card in cards) {
        if (card == null || card.quadrant() != targetQuadrant) continue
        val member = card.member() ?: continue
        // Head-derived fallback cards use online=false until a live loaded-player check confirms them.
        if (!member.empty() && !member.dead()) return card
    }
    return null
}

internal fun SpiritLeapPovRenderer.normalizedPlayerName(name: String?): String = name?.lowercase(Locale.ROOT) ?: ""

internal fun SpiritLeapPovRenderer.loadedPlayerIds(level: ClientLevel): Map<String, UUID> {
    refreshLoadedPlayerLookup(level)
    if (loadedPlayersByName.isEmpty()) return emptyMap()
    val ids = HashMap<String, UUID>(loadedPlayersByName.size)
    for ((name, player) in loadedPlayersByName) ids[name] = player.uuid
    return java.util.Map.copyOf(ids)
}

internal fun SpiritLeapPovRenderer.refreshLoadedPlayerLookup(level: ClientLevel) {
    val tick = level.gameTime
    if (loadedPlayerLookupLevel === level && loadedPlayerLookupTick == tick) return
    val players: MutableMap<String, Player> = HashMap()
    val levelPlayers: List<Any?> = level.players()
    for (player in levelPlayers) {
        if (player !is AbstractClientPlayer) continue
        val name = player.gameProfile.name
        if (!name.isNullOrBlank()) players.putIfAbsent(normalizedPlayerName(name), player)
    }
    loadedPlayerLookupLevel = level
    loadedPlayerLookupTick = tick
    loadedPlayersByName = java.util.Map.copyOf<String, Player>(players)
    loadedPlayerLookupSize = loadedPlayersByName.size
    loadedPlayerLookupBuilds = incrementSaturated(loadedPlayerLookupBuilds)
}

internal fun SpiritLeapPovRenderer.clearLoadedPlayerLookup() {
    loadedPlayerLookupLevel = null
    loadedPlayerLookupTick = Long.MIN_VALUE
    loadedPlayersByName = java.util.Map.of<String, Player>()
    loadedPlayerLookupSize = 0
}

internal fun SpiritLeapPovRenderer.invalidateLoadedPlayer(name: String?) {
    if (name.isNullOrBlank() || !loadedPlayersByName.containsKey(normalizedPlayerName(name))) return
    val players = HashMap<String, Player>(loadedPlayersByName)
    players.remove(normalizedPlayerName(name))
    loadedPlayersByName = java.util.Map.copyOf<String, Player>(players)
    loadedPlayerLookupSize = loadedPlayersByName.size
}

internal fun SpiritLeapPovRenderer.hasPrivateRendererResources(): Boolean =
    fogRenderer != null || transparencyChain != null || transparencyProjectionBuffer != null ||
        povProjectionBuffer != null || povGlobalSettingsUniform != null

internal fun SpiritLeapPovRenderer.hasAllocatedResources(): Boolean = hasPrivateRendererResources() || hasFeedTargets()

internal fun SpiritLeapPovRenderer.diagnosticState(): String {
    val profile = rendererProfile()
    val client = Minecraft.getInstance()
    val screen = client.gui.screen()
    val surfaceOwner = if (screen is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>) {
        SpiritLeapSurfaceOwner.diagnosticState(screen)
    } else "none"
    var selectedFeeds = 0
    for (feed in feeds) if (feed.targetName != null && feed.player != null) selectedFeeds++
    val probeRequested = fixedCameraProbeEnabled()
    val q0 = feeds[0]
    val q0ProbeAssigned = q0.fixedCameraProbe && q0.player != null && FIXED_CAMERA_TARGET_NAME == q0.targetName
    val diagnosticFeedLimit = diagnosticMaxFeeds(probeRequested, profile.decision.maxFeeds)
    val updateFps = SpiritLeapMenuModule.povUpdatesPerSecond()
    val diagnostic = StringBuilder("quadrants=4,maxFeeds=")
        .append(profile.decision.maxFeeds)
        .append(",selectedFeeds=").append(selectedFeeds)
        .append(",cameraProbe=").append(fixedCameraProbeDiagnosticState(probeRequested, q0ProbeAssigned))
        .append(",surfaceOwner=").append(surfaceOwner)
        .append(",schedule=round-robin,capFpsPerFeed=").append(updateFps)
        .append(",minRenderGapMs=").append(minimumRenderGapNanos(updateFps) / 1_000_000.0)
        .append(",maxRendersPerSecond=").append(diagnosticFeedLimit * updateFps)
        .append(",cacheMaxAgeMs=").append(MAX_CACHED_FRAME_AGE_NANOS / 1_000_000L)
        .append(",renderTargets=per-feed-cache+shared-scratch")
        .append(",panelComposition=opaque-rgb")
        .append(",guiPublication=").append(if (guiFramePublication.pending()) "pending(q${guiFramePublication.pendingQuadrant()})" else "idle")
        .append(",schedulerNext=q").append(feedScheduler.nextQuadrantIndex())
        .append(",warmup=").append(if (povSessionState.warmupPromoted()) "promoted" else "q$warmupQuadrant")
        .append(",playerLookup[builds=").append(loadedPlayerLookupBuilds)
        .append(",tick=").append(loadedPlayerLookupTick)
        .append(",players=").append(loadedPlayerLookupSize).append("]")
        .append(",targetPixelBudget=").append(MAX_TOTAL_FEED_TARGET_PIXELS)
        .append(",sodiumRoutes[mainChecks=").append(sodiumMainTargetRouteChecks)
        .append(",mainVerified=").append(sodiumMainTargetRoutesVerified)
        .append(",translucentChecks=").append(sodiumTranslucentTargetRouteChecks)
        .append(",translucentVerified=").append(sodiumTranslucentTargetRoutesVerified)
        .append(",status=").append(sodiumTargetRouteStatus).append("],renderer=")
        .append(if (rendererCleanupFailed) "cleanup-failed" else "shared")
        .append(",failureLatch=").append(if (povSessionState.failureLatched()) "$probeFailureReason(stage=$probeFailureStage,top=$probeFailureTopSite)" else "clear")
        .append(",targetCleanup=").append(if (feedTargetCleanupPending) "deferred($feedTargetCleanupReason)" else "clear")
        .append(",stateRestore=").append(if (pendingRenderStateRestore.pending()) "deferred" else "clear")
        .append(",resourceReload=").append(if (pendingResourceReload.pending()) "deferred" else "clear")
        .append(",rendererCleanup=").append(if (rendererCleanupPending) "deferred" else "clear")
        .append(" runtime[").append(profile.diagnostic()).append(']')
    for (feed in feeds) diagnostic.append(" q").append(feed.quadrant).append('[').append(feedDiagnosticState(feed)).append(']')
    return diagnostic.toString()
}

/**
 * The parts of [diagnosticState] that change on events and not every tick (no frame ages, timings or blit counters),
 * so a status line is due only when this changes or the heartbeat passes (S30-07).
 */
internal fun SpiritLeapPovRenderer.diagnosticSignature(): String {
    val signature = StringBuilder("failure=").append(povSessionState.failureLatched())
    for (feed in feeds) {
        signature.append(' ').append(feed.status).append('/').append(feed.targetName != null)
            .append('/').append(feed.lastGuiDrawState)
    }
    return signature.toString()
}
