package geiler.addons.client.module.impl

import com.mojang.blaze3d.systems.RenderSystem
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.mixin.FabricRenderingContextSupport
import geiler.addons.client.mixin.SkyblockerSpiritLeapSupport
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.FeedState
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RenderStateSnapshot
import geiler.addons.client.module.impl.SpiritLeapPovRenderer.RendererProfile
import java.lang.reflect.Constructor
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.world.entity.player.Player

/** Mirrors resource reloads without registering a second listener on the shared resource manager. */
internal fun SpiritLeapPovRenderer.onMainResourceReload(resources: ResourceManager) {
    if (RenderSystem.isOnRenderThread()) reloadFeedResources(resources)
    else executeOnMinecraftRenderThread(Runnable { reloadFeedResources(resources) })
}

internal fun SpiritLeapPovRenderer.reloadFeedResources(resources: ResourceManager?) {
    // The active renderer owns its reload lifecycle; only this feature's chain is rebuilt here.
    if (resources == null || !RenderSystem.isOnRenderThread()) return
    if (renderStateRecoveryState.awaitingCompletedFrameBaseline()) {
        pendingResourceReload.retain(resources)
        return
    }
    if (shouldDeferResourceReload(pendingRenderStateRestore.pending(), activeRenderTarget != null,
            feedTargetCleanupPending || rendererCleanupPending)) {
        pendingResourceReload.retain(resources)
        return
    }
    try {
        for (feed in feeds) {
            // A private renderer keeps compiled meshes and models from the old resources.
            closeFeedRenderer(feed)
            feed.stage = "resource-reload"
            feed.reason = "reloaded"
        }
        // disabled: nothing is drawn, so free the chain instead of allocating it; a feed rebuilds it lazily
        if (SpiritLeapMenuModule.INSTANCE.isEnabled()) rebuildTransparencyChain(Minecraft.getInstance()) else closeTransparencyChain()
        status = "idle(reason=resource-reload)"
        resetSessionAfterSuccessfulReload()
    } catch (failure: RuntimeException) {
        val gameTick = Minecraft.getInstance().level?.gameTime ?: 0L
        val failureType = boundedFailureType(failure.javaClass.simpleName)
        for (feed in feeds) {
            feed.stage = "resource-reload"
            feed.reason = "reload-failed-" + failureType
            feed.status = "unavailable(reason=resource-reload-failed,type=" + failureType + ")"
        }
        latchProbeFailure(feeds[0], gameTick, failure)
        deferFullResourceCleanup("resource-reload-failed")
    }
}

internal fun SpiritLeapPovRenderer.replayPendingResourceReload() {
    if (renderStateRecoveryState.awaitingCompletedFrameBaseline()) return
    val resources = pendingResourceReload.takeIfReady(
        pendingRenderStateRestore.pending(),
        activeRenderTarget != null,
        feedTargetCleanupPending || rendererCleanupPending,
    )
    if (resources != null) reloadFeedResources(resources)
}

/**
 * The fixed-camera probe in a development client's singleplayer world: it renders one feed with no leap menu, so the
 * private renderer can be exercised outside a dungeon. Never true in a released client.
 */
internal fun SpiritLeapPovRenderer.soloProbe(client: Minecraft): Boolean = fixedCameraProbeEnabled() &&
    FabricLoader.getInstance().isDevelopmentEnvironment && client.hasSingleplayerServer() && client.level != null &&
    SpiritLeapMenuModule.INSTANCE.isEnabled() && SpiritLeapMenuModule.povsEnabled()

internal fun SpiritLeapPovRenderer.isActive(client: Minecraft): Boolean {
    if (soloProbe(client)) return true
    if (!SpiritLeapMenuModule.INSTANCE.isEnabled() || !SpiritLeapMenuModule.povsEnabled() ||
        client.gui.screen() !is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>) return false
    val screen = client.gui.screen() as net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>
    val validatedSurface = DungeonAssistModule.INSTANCE.shouldRenderSpiritLeapScreen(screen)
    return validatedSurface || SpiritLeapSurfaceOwner.owns(screen)
}

/** A development client reports its launched version as "Fabric"; the solo probe stands in the pinned one. */
internal fun SpiritLeapPovRenderer.launchedMinecraftVersion(client: Minecraft): String =
    if (fixedCameraProbeEnabled() && FabricLoader.getInstance().isDevelopmentEnvironment) PROBE_MINECRAFT_VERSION
    else client.getLaunchedVersion()

internal fun SpiritLeapPovRenderer.rendererProfile(): RendererProfile = rendererProfile(null, emptyList())

internal fun SpiritLeapPovRenderer.rendererProfile(
    preflightDeltaTracker: DeltaTracker?,
    cards: List<SpiritLeapRoster.Card>,
): RendererProfile {
    rendererProfile?.let { return it }
    val client = Minecraft.getInstance()
    val loader = FabricLoader.getInstance()
    val sodiumLoaded = loader.isModLoaded("sodium")
    val nvidiumLoaded = loader.isModLoaded("nvidium")
    val sodiumVersion = if (sodiumLoaded) installedModVersion(loader, "sodium") else null
    val nvidiumVersion = if (nvidiumLoaded) installedModVersion(loader, "nvidium") else null
    val fabricLoaderVersion = installedModVersion(loader, "fabricloader")
    val fabricApiVersion = installedModVersion(loader, "fabric-api")
    val fabricRenderingVersion = FabricRenderingContextSupport.installedVersion()
    val extractionContextAccessorApplied = FabricRenderingContextSupport.isAccessorAvailable()
    val extractionContextAccessorStatus = FabricRenderingContextSupport.diagnosticStatus()
    val unverifiedRenderModifier = firstLoadedUnverifiedRenderModifier(loader)
    val unverifiedRenderModifierVersion = if (unverifiedRenderModifier == null) null
        else installedModVersion(loader, unverifiedRenderModifier)
    val backendName = currentBackendName()
    val rendererReady = RenderSystem.tryGetDevice() != null &&
        client.levelRenderer != null &&
        client.gameRenderer.mainRenderTarget() != null
    val preflightEligible = extractionContextAccessorApplied && sodiumLoaded &&
        isSodiumAdapterPreflightEligible(
            launchedMinecraftVersion(client),
            fabricLoaderVersion,
            fabricApiVersion,
            backendName,
            sodiumVersion,
            nvidiumVersion,
            unverifiedRenderModifier,
        )
    var sodiumTargetAdapterVerified = !sodiumLoaded
    var cacheProfile = unverifiedRenderModifier != null || !sodiumLoaded || !preflightEligible
    if (unverifiedRenderModifier != null) {
        sodiumTargetRouteStatus = "blocked-by-unverified-render-modifier-" + unverifiedRenderModifier
    } else if (sodiumLoaded && !preflightEligible) {
        sodiumTargetRouteStatus = "pinned-capability-version-unavailable"
    } else if (sodiumLoaded && !sodiumAdapterVerificationAttempted) {
        val candidateQuadrant = firstEligibleLoadedQuadrant(cards, loadedPlayersByName.keys.toSet())
        val candidateCard = if (candidateQuadrant < 0) null else findEligibleCardForQuadrant(candidateQuadrant, cards)
        val candidatePlayer = if (candidateCard == null) null else findLoadedPlayer(candidateCard.member().name())
        if (candidateCard == null || candidatePlayer == null || preflightDeltaTracker == null || !rendererReady ||
            client.level == null || povSessionState.failureLatched()) {
            sodiumTargetRouteStatus = "waiting-for-loaded-teammate"
        } else {
            val candidateFeed = feeds[candidateQuadrant]
            candidateFeed.targetName = candidateCard.member().name()
            candidateFeed.member = candidateCard.member()
            candidateFeed.player = candidatePlayer
            sodiumTargetAdapterVerified = verifySodiumTerrainTargetAdapter(
                client,
                candidateFeed,
                candidatePlayer,
                preflightDeltaTracker,
            )
            cacheProfile = sodiumTargetAdapterVerified || povSessionState.failureLatched()
            if (sodiumTargetAdapterVerified) {
                // classifyRendererCompatibility still keeps every feed closed under Sodium: free the targets and
                // the candidate selection the check allocated instead of holding them until the menu closes (M-48)
                try {
                    closeNow(false)
                    destroyScratchTargetAfterRestore()
                } finally {
                    clearFeedSelection(candidateFeed)
                }
            }
        }
    } else if (sodiumLoaded && sodiumAdapterVerificationAttempted &&
        sodiumTargetRouteStatus == "verified-private-route-hook") {
        sodiumTargetAdapterVerified = true
        cacheProfile = true
    }
    var decision = gateFabricExtractionContext(
        classifyRendererCompatibility(
            launchedMinecraftVersion(client),
            fabricLoaderVersion,
            fabricApiVersion,
            backendName,
            sodiumVersion,
            nvidiumVersion,
            unverifiedRenderModifier,
            sodiumTargetAdapterVerified,
        ),
        fabricRenderingVersion,
        extractionContextAccessorApplied,
    )
    decision = gateSkyblockerCompatibility(
        decision,
        loader.isModLoaded(SkyblockerSpiritLeapSupport.MOD_ID),
        SkyblockerSpiritLeapSupport.installedVersion(),
        SkyblockerSpiritLeapSupport.isHookApplied(),
    )
    val profile = RendererProfile(
        launchedMinecraftVersion(client),
        fabricLoaderVersion,
        fabricApiVersion,
        backendName,
        sodiumVersion,
        nvidiumVersion,
        unverifiedRenderModifier,
        unverifiedRenderModifierVersion,
        sodiumTargetAdapterVerified,
        fabricRenderingVersion,
        extractionContextAccessorStatus,
        decision,
    )
    if (rendererReady && cacheProfile) rendererProfile = profile
    return profile
}

internal fun SpiritLeapPovRenderer.currentBackendName(): String {
    return try {
        val device = RenderSystem.tryGetDevice() ?: return "unavailable"
        val deviceInfo = device.getDeviceInfo() ?: return "unavailable"
        val backendName = deviceInfo.backendName()
        if (backendName.isNullOrBlank()) "unavailable" else backendName
    } catch (_: RuntimeException) {
        "unavailable"
    } catch (_: LinkageError) {
        "unavailable"
    }
}

internal fun SpiritLeapPovRenderer.verifySodiumTerrainTargetAdapter(
    client: Minecraft,
    feed: FeedState,
    povPlayer: Player,
    deltaTracker: DeltaTracker,
): Boolean {
    if (!RenderSystem.isOnRenderThread() || client.level == null) return false
    sodiumTerrainPassAccessor.clear()
    val width = maxOf(1, client.window.width / 2)
    val height = maxOf(1, client.window.height / 2)
    val withinPixelBudget = isFeedTargetAllocationWithinBudget(width, height, 1)
    if (!sodiumPreflightReadyForAttempt(withinPixelBudget, true)) {
        sodiumTargetRouteStatus = "target-pixel-budget-exceeded"
        return false
    }
    var stateSnapshot: RenderStateSnapshot? = null
    var restored = false
    var verified = false
    var failureReason = "private-route-preflight-failed"
    val previousRenderingFeed = renderingFeed
    val previousPovPass = activePovPass
    renderingFeed = feed
    try {
        stateSnapshot = captureRenderState(RENDER_STATE)
        ensureRenderer(client, feed, deltaTracker)
        val privateTargetReady = ensureTarget(feed, client, 1) && scratchTarget != null && renderer != null
        if (!sodiumPreflightReadyForAttempt(withinPixelBudget, privateTargetReady)) {
            failureReason = "private-target-unavailable"
        } else {
            sodiumAdapterVerificationAttempted = true
            feed.sodiumMainTargetRouteVerified = false
            feed.sodiumTranslucentTargetRouteVerified = false
            activeRenderTarget = scratchTarget
            activePovPass = true
            var classLoader = Thread.currentThread().contextClassLoader
            if (classLoader == null) classLoader = SpiritLeapPovRenderer::class.java.classLoader
            val terrainPassClass = Class.forName(SODIUM_TERRAIN_RENDER_PASS, true, classLoader)
            var constructor: Constructor<*>? = null
            for (candidate in terrainPassClass.constructors) {
                val parameters = candidate.parameterTypes
                if (parameters.size == 3 &&
                    parameters[0].name == "net.minecraft.client.renderer.chunk.ChunkSectionLayer" &&
                    parameters[1] == Boolean::class.javaPrimitiveType &&
                    parameters[2] == Boolean::class.javaPrimitiveType) {
                    constructor = candidate
                    break
                }
            }
            if (constructor == null) {
                failureReason = "terrain-pass-constructor-unavailable"
            } else {
                val syntheticOpaquePass = constructor!!.newInstance(null, false, false)
                verified = sodiumTerrainPassAccessor.verifyOpaqueProbeRoute(
                    terrainPassClass,
                    syntheticOpaquePass,
                    scratchTarget,
                    client.gameRenderer.mainRenderTarget(),
                )
                failureReason = if (verified) "verified-private-route-hook" else "main-route-target-identity-mismatch"
            }
        }
    } catch (failure: ReflectiveOperationException) {
        failureReason = "preflight-failed-" + boundedFailureType(failure.javaClass.simpleName)
    } catch (failure: RuntimeException) {
        failureReason = "preflight-failed-" + boundedFailureType(failure.javaClass.simpleName)
    } catch (failure: LinkageError) {
        failureReason = "preflight-failed-" + boundedFailureType(failure.javaClass.simpleName)
    } finally {
        activePovPass = previousPovPass
        activeRenderTarget = null
        renderingFeed = previousRenderingFeed
        if (stateSnapshot != null) {
            try {
                restoreRenderState(RENDER_STATE, stateSnapshot!!)
                restored = true
            } catch (restoreFailure: RuntimeException) {
                retainPendingRenderStateRestore(stateSnapshot)
                failureReason = "state-restore-failed-" + boundedFailureType(restoreFailure.javaClass.simpleName)
            } catch (restoreFailure: Error) {
                retainPendingRenderStateRestore(stateSnapshot)
                failureReason = "state-restore-failed-" + boundedFailureType(restoreFailure.javaClass.simpleName)
            }
        }
    }
    if (!restored) {
        sodiumTerrainPassAccessor.clear()
        latchProbeFailure(feed, client.level?.gameTime ?: 0L, IllegalStateException("preflight-state-restore-failed"))
        deferFullResourceCleanup(failureReason)
        return false
    }
    if (!verified) {
        sodiumTerrainPassAccessor.clear()
        latchProbeFailure(feed, client.level?.gameTime ?: 0L, IllegalStateException(failureReason))
        try {
            closeNow(false)
            destroyScratchTargetAfterRestore()
        } catch (cleanupFailure: RuntimeException) {
            failureReason += "-cleanup-" + boundedFailureType(cleanupFailure.javaClass.simpleName)
        } catch (cleanupFailure: Error) {
            failureReason += "-cleanup-" + boundedFailureType(cleanupFailure.javaClass.simpleName)
        }
    }
    sodiumTargetRouteStatus = failureReason
    return verified
}

internal fun SpiritLeapPovRenderer.installedModVersion(loader: FabricLoader, modId: String): String {
    return try {
        loader.getModContainer(modId)
            .map { container -> container.metadata.version.friendlyString }
            .orElse("unknown")
    } catch (_: RuntimeException) {
        "unknown"
    }
}

internal fun SpiritLeapPovRenderer.elapsedMicros(startedNanos: Long): Long =
    boundedDurationMicros(System.nanoTime() - startedNanos)
