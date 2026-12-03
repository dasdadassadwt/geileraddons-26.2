package geiler.addons.client.module.impl

import com.mojang.blaze3d.ProjectionType
import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.resource.GraphicsResourceAllocator
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import com.mojang.serialization.JsonOps
import geiler.addons.client.dungeon.helpers.SpiritLeapLayout
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.mixin.FabricRenderingContextSupport
import geiler.addons.client.mixin.GameRenderStateSpiritLeapAccessor
import geiler.addons.client.mixin.LevelRenderStateSpiritLeapAccessor
import geiler.addons.client.mixin.LevelExtractorSpiritLeapContextAccessor
import geiler.addons.client.mixin.Matrix4fStackAccess
import geiler.addons.client.mixin.SkyblockerSpiritLeapSupport
import geiler.addons.client.mixin.SodiumWorldRendererSpiritLeapSupport
import geiler.addons.client.render.CameraSpiritLeapAccess
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.fabric.impl.client.rendering.level.LevelExtractionContextImpl
import net.minecraft.client.Camera
import net.minecraft.client.CameraType
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.TextureFilteringMethod
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.GlobalSettingsUniform
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.LevelTargetBundle
import net.minecraft.client.renderer.PostChain
import net.minecraft.client.renderer.PostChainConfig
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.ProjectionMatrixBuffer
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup
import net.minecraft.client.renderer.extract.LevelExtractor
import net.minecraft.client.renderer.fog.FogData
import net.minecraft.client.renderer.fog.FogRenderer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.util.Mth
import net.minecraft.util.StrictJsonParser
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.chunk.status.ChunkStatus
import org.joml.Matrix4f
import org.joml.Matrix4fStack
import org.joml.Vector4f
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.util.HashMap
import java.util.HashSet
import java.util.Locale
import java.util.Optional
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Four cached teammate views rendered sequentially through the active world renderer. */
object SpiritLeapPovRenderer {
    internal val CAMERA_PANEL_PIPELINE: RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("geileraddons", "pipeline/spirit_leap_camera"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("geileraddons", "core/spirit_leap_camera"))
            .withColorTargetState(
                ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_ALL)
            )
            .build(),
    )

    const val FEED_COUNT = 4
    const val VIEW_NEIGHBORHOOD_CHUNK_COUNT = 9
    const val MAX_UPDATES_PER_FEED_PER_SECOND = 4
    const val PROBE_MINECRAFT_VERSION = "26.2"
    const val PROBE_FABRIC_RENDERING_VERSION = FabricRenderingContextSupport.SUPPORTED_VERSION
    const val PROBE_SODIUM_VERSION = SodiumWorldRendererSpiritLeapSupport.SUPPORTED_VERSION
    const val PROBE_NVIDIUM_VERSION = "0.4.4-beta6-26.2"
    internal const val NVIDIUM_CAPABILITIES_VERIFIED_FOR_26_2 = true
    const val FIXED_CAMERA_PROBE_PROPERTY = "geileraddons.spiritLeapPovProbe"
    const val FIXED_CAMERA_PROBE_VALUE = "fixed-camera"
    const val FIXED_CAMERA_TARGET_NAME = "fixed-camera-local"
    const val SODIUM_TERRAIN_RENDER_PASS =
        "net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass"
    internal val UNVERIFIED_RENDER_MODIFIERS = listOf("iris", "canvas", "distanthorizons")
    internal const val MAX_DIAGNOSTIC_VERSION_CHARS = 48
    internal const val MAX_TOTAL_FEED_TARGET_PIXELS = 10_485_760L
    const val MAX_CACHED_FRAME_AGE_NANOS = 2_000_000_000L
    internal const val CHUNK_PROBE_INTERVAL_NANOS = 250_000_000L
    internal const val VIEW_STATS_INTERVAL_NANOS = 2_000_000_000L
    internal const val MIN_SELECTION_RETRY_NANOS = 500_000_000L
    internal const val DEFERRED_TARGET_CLEANUP_RETRY_NANOS = 1_000_000_000L
    internal const val PIXEL_SAMPLE_INTERVAL_NANOS = 1_000_000_000L
    internal const val PIXEL_SAMPLE_SIZE = 16
    /** A requested screen sample that was never blitted (the panel skipped it) is dropped after this long. */
    internal const val PIXEL_SAMPLE_TIMEOUT_NANOS = 2_000_000_000L
    internal const val PIXEL_SAMPLE_BYTES = PIXEL_SAMPLE_SIZE * PIXEL_SAMPLE_SIZE * 4
    internal val TRANSPARENCY_CHAIN = Identifier.withDefaultNamespace("transparency")
    internal val TRANSPARENCY_CONFIG = Identifier.withDefaultNamespace("post_effect/transparency.json")
    internal val RENDER_STATE: RenderStateAccess = object : RenderStateAccess {
        override fun outputColorTextureOverride(): Any? = RenderSystem.outputColorTextureOverride
        override fun outputDepthTextureOverride(): Any? = RenderSystem.outputDepthTextureOverride
        override fun globalSettingsUniform(): Any? = RenderSystem.getGlobalSettingsUniform()
        override fun shaderFog(): Any? = RenderSystem.getShaderFog()
        override fun projectionMatrixBuffer(): Any? = RenderSystem.getProjectionMatrixBuffer()
        override fun projectionType(): Any? = RenderSystem.getProjectionType()

        override fun outputTextureOverrides(color: Any?, depth: Any?) {
            RenderSystem.outputColorTextureOverride = color as GpuTextureView?
            RenderSystem.outputDepthTextureOverride = depth as GpuTextureView?
        }

        override fun globalSettingsUniform(uniform: Any?) {
            RenderSystem.setGlobalSettingsUniform(Optional.ofNullable(uniform as GpuBuffer?).orElse(null))
        }

        override fun shaderFog(fog: Any?) {
            RenderSystem.setShaderFog(Optional.ofNullable(fog as GpuBufferSlice?).orElse(null))
        }

        override fun projection(buffer: Any?, type: Any?) {
            RenderSystem.setProjectionMatrix(
                Optional.ofNullable(buffer as GpuBufferSlice?).orElse(null), type as ProjectionType,
            )
        }

        override fun modelViewMatrix(): Matrix4f = RenderSystem.getModelViewMatrixCopy()

        override fun modelViewStackDepth(): Int =
            (RenderSystem.getModelViewStack() as Matrix4fStackAccess).`geileraddons$getStackDepth`()

        override fun modelViewStack(depth: Int, matrix: Matrix4f) {
            val stack = RenderSystem.getModelViewStack()
            val access = stack as Matrix4fStackAccess
            access.`geileraddons$setStackDepth`(depth)
            stack.set(matrix)
        }
    }

    internal val modelViewSnapshot = Matrix4f()
    internal var renderer: LevelRenderer? = null
    internal var fogRenderer: FogRenderer? = null
    internal val feeds: Array<FeedState> = Array(FEED_COUNT) { FeedState(it) }
    internal var scratchTarget: RenderTarget? = null
    internal var povTranslucentTarget: RenderTarget? = null
    internal var activeRenderTarget: RenderTarget? = null
    internal var renderingFeed: FeedState? = null
    internal var activePovPass = false
    internal var clientTickSequence = 0L
    internal var attachedLevel: ClientLevel? = null
    internal var transparencyChain: PostChain? = null
    internal var transparencyProjection: Projection? = null
    internal var transparencyProjectionBuffer: ProjectionMatrixBuffer? = null
    internal var povProjection: Projection? = null
    internal var povProjectionBuffer: ProjectionMatrixBuffer? = null
    internal var povGlobalSettingsUniform: GlobalSettingsUniform? = null
    internal val feedScheduler = FeedScheduler()
    internal val renderAttempt = SpiritLeapPovRenderAttempt<GpuBufferSlice>()
    internal val pendingRenderStateRestore = PendingRenderStateRestore()
    internal val renderStateRecoveryState = RenderStateRecoveryState()
    internal val pendingResourceReload = PendingResourceReload<ResourceManager>()
    internal val lifecycleGeneration = AtomicLong()
    internal val closeRequestGeneration = AtomicLong()
    internal var povToggleStateObserved = false
    internal var previousModuleEnabled = false
    internal var previousPovsEnabled = false
    internal var lifecycleResetPending = false
    internal var rendererCleanupFailed = false
    internal var rendererProfile: RendererProfile? = null
    internal var sodiumAdapterVerificationAttempted = false
    internal val sodiumTerrainPassAccessor = SodiumTerrainPassAccessor()
    internal var sodiumMainTargetRouteChecks = 0L
    internal var sodiumTranslucentTargetRouteChecks = 0L
    internal var sodiumMainTargetRoutesVerified = 0L
    internal var sodiumTranslucentTargetRoutesVerified = 0L
    internal var sodiumTargetRouteStatus = "not-checked"
    internal var pixelSampleCopyPending = false
    internal var pendingPixelSample: PendingPixelSample? = null
    internal val povSessionState = PovSessionState()
    internal val guiFramePublication = GuiFramePublication()
    internal var pendingPublicationTarget: RenderTarget? = null
    internal var probeFailureReason = "none"
    internal var probeFailureStage = "none"
    internal var probeFailureTopSite = "none"
    internal var probeFailureDiagnosticRecorded = false
    internal var feedTargetCleanupPending = false
    internal var clearCachedFramesOnCleanup = false
    internal var rendererCleanupPending = false
    internal var feedTargetCleanupDiagnosticReported = false
    internal var feedTargetCleanupReason = "none"
    internal var lastDeferredTargetCleanupTryNanos = 0L
    @Volatile internal var lastPendingStateRestoreTryNanos = 0L
    internal var pendingRenderStateRestoreContext: RenderStateRestoreContext? = null
    internal var loadedPlayerLookupLevel: ClientLevel? = null
    internal var loadedPlayerLookupTick = Long.MIN_VALUE
    internal var loadedPlayersByName: Map<String, Player> = java.util.Map.of<String, Player>()
    internal var loadedPlayerLookupBuilds = 0L
    internal var loadedPlayerLookupSize = 0
    internal var warmupQuadrant = -1
    internal var lastViewStatsNanos = 0L
    internal var status = "idle(reason=menu-closed)"

    @JvmStatic
    fun isFixedCameraProbeRequested(value: String?): Boolean = FIXED_CAMERA_PROBE_VALUE == value

    @JvmStatic
    fun fixedCameraProbeEnabled(): Boolean = try {
        isFixedCameraProbeRequested(System.getProperty(FIXED_CAMERA_PROBE_PROPERTY))
    } catch (_: SecurityException) {
        false
    }

    @JvmStatic
    fun shouldRenderFixedCameraProbeQuadrant(probeEnabled: Boolean, quadrant: Int): Boolean =
        !probeEnabled || quadrant == 0

    @JvmStatic
    fun shouldDisplayFixedCameraProbeFrame(
        probeEnabled: Boolean,
        feedIsProbe: Boolean,
        quadrant: Int,
        cachedTargetName: String?,
    ): Boolean = probeEnabled && feedIsProbe && quadrant == 0 && FIXED_CAMERA_TARGET_NAME == cachedTargetName

    @JvmStatic
    fun fixedCameraProbeDiagnosticState(requested: Boolean, q0ProbeAssigned: Boolean): String {
        if (!requested) return "off"
        return if (q0ProbeAssigned) "fixed-camera-q0-yaw90-feed-assigned" else "fixed-camera-q0-yaw90-requested"
    }

    @JvmStatic
    fun diagnosticMaxFeeds(fixedCameraProbeRequested: Boolean, compatibleMaxFeeds: Int): Int {
        val compatibleFeedLimit = maxOf(0, minOf(FEED_COUNT, compatibleMaxFeeds))
        return if (fixedCameraProbeRequested) minOf(1, compatibleFeedLimit) else compatibleFeedLimit
    }

    /** Advances each owned camera once per client tick, independently of the staggered render cadence. */
    fun tickCameras(client: Minecraft?) {
        if (client == null || !client.isSameThread) return
        clientTickSequence = if (clientTickSequence == Long.MAX_VALUE) 0L else clientTickSequence + 1L
        val active = isActive(client) && client.level != null
        for (feed in feeds) {
            val player = feed.player
            if (!active || feed.targetName == null || player == null || !player.isAlive || player.level() !== client.level) {
                resetFeedCamera(feed)
                continue
            }
            prepareFeedCamera(feed, client.level, player)
            feed.cameraHistory.advance(clientTickSequence) { feed.camera.tick() }
        }
    }

    fun ownsRenderer(candidate: LevelRenderer?): Boolean = activePovPass && renderer != null && renderer === candidate

    fun targetFor(candidate: LevelRenderer?): RenderTarget? {
        if (!ownsRenderer(candidate)) return null
        val mainTarget = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val routedTarget = activeRenderTarget ?: mainTarget
        val feed = renderingFeed
        if (feed != null) {
            val route = renderTargetRouteState(routedTarget, scratchTarget, mainTarget)
            feed.lastLevelTargetRoute = route
            feed.levelTargetRouteObserved = true
            feed.levelTargetRouteMismatch = feed.levelTargetRouteMismatch || route != "private-scratch"
            if (shouldAbortPrivateTargetRoute(true, routedTarget, scratchTarget, mainTarget)) {
                feed.stage = "target-routing"
                feed.reason = route
                throw IllegalStateException("private-level-target-route-$route")
            }
        }
        return activeRenderTarget
    }

    fun clearTargetFor(candidate: LevelRenderer?, mainTarget: RenderTarget): RenderTarget {
        val privateRenderer = ownsRenderer(candidate)
        val privateTarget = if (privateRenderer) activeRenderTarget else null
        val routedTarget = if (shouldRoutePrivateClearTarget(privateRenderer, privateTarget != null)) privateTarget else mainTarget
        val feed = if (privateRenderer) renderingFeed else null
        if (feed != null) {
            val route = renderTargetRouteState(routedTarget, scratchTarget, mainTarget)
            feed.lastFrameGraphClearRoute = route
            feed.frameGraphClearRouteObserved = true
            feed.frameGraphClearRouteMismatch = feed.frameGraphClearRouteMismatch || route != "private-scratch"
            if (shouldAbortPrivateTargetRoute(true, routedTarget, scratchTarget, mainTarget)) {
                feed.stage = "target-routing"
                feed.reason = route
                throw IllegalStateException("private-frame-clear-route-$route")
            }
        }
        return routedTarget!!
    }

    fun isPrivateRenderTargetActive(): Boolean = activePovPass && activeRenderTarget != null

    fun noteSodiumTerrainTargetRoute(translucentPass: Boolean, routedTarget: RenderTarget?) {
        if (!activePovPass || activeRenderTarget == null) return
        val privateTarget = sodiumTerrainTarget(translucentPass)
        val mainTarget = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val verified = isPrivateTargetRoute(routedTarget, privateTarget, mainTarget)
        val activeFeed = activeFeed()
        if (translucentPass) {
            sodiumTranslucentTargetRouteChecks = incrementSaturated(sodiumTranslucentTargetRouteChecks)
            if (verified) sodiumTranslucentTargetRoutesVerified = incrementSaturated(sodiumTranslucentTargetRoutesVerified)
            if (activeFeed != null) {
                activeFeed.sodiumTranslucentTargetRouteObserved = true
                activeFeed.sodiumTranslucentTargetRouteVerified = verified
            }
        } else {
            sodiumMainTargetRouteChecks = incrementSaturated(sodiumMainTargetRouteChecks)
            if (verified) sodiumMainTargetRoutesVerified = incrementSaturated(sodiumMainTargetRoutesVerified)
            if (activeFeed != null) {
                activeFeed.sodiumMainTargetRouteObserved = true
                activeFeed.sodiumMainTargetRouteVerified = verified
            }
        }
    }

    fun routeLayerGroupOutput(group: ChunkSectionLayerGroup, originalTarget: RenderTarget): RenderTarget {
        if (!activePovPass || activeRenderTarget == null) return originalTarget
        val translucent = group === ChunkSectionLayerGroup.TRANSLUCENT
        val selection = layerGroupTargetSelection(
            true, translucent, Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency(),
        )
        val privateTarget = if (selection == SodiumTerrainTargetSelection.PRIVATE_TRANSLUCENT) povTranslucentTarget else activeRenderTarget
        val mainTarget = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val feed = activeFeed()
        val verified = isPrivateTargetRoute(privateTarget, privateTarget, mainTarget)
        if (feed != null) {
            if (translucent) {
                feed.layerGroupTranslucentObserved = true
                feed.layerGroupTranslucentVerified = verified
            } else {
                feed.layerGroupOpaqueObserved = true
                feed.layerGroupOpaqueVerified = verified
            }
        }
        if (!verified) {
            if (feed != null) {
                feed.stage = "terrain-routing"
                feed.reason = if (translucent) "private-translucent-target-unavailable" else "private-layer-target-unavailable"
            }
            throw IllegalStateException(
                if (translucent) "private-translucent-target-unavailable" else "private-layer-target-unavailable",
            )
        }
        return privateTarget!!
    }

    fun noteVanillaTerrainBatch(group: ChunkSectionLayerGroup) {
        val feed = activeFeed()
        if (feed != null) feed.vanillaTerrainBatches = incrementSaturated(feed.vanillaTerrainBatches)
    }

    fun noteSodiumLayerCompleted(visibleSections: Int) {
        val feed = activeFeed() ?: return
        feed.sodiumLayerCalls = incrementSaturated(feed.sodiumLayerCalls)
        feed.visibleTerrainSections = maxOf(feed.visibleTerrainSections, maxOf(0, visibleSections))
    }

    fun noteNvidiumTerrainPassCompleted(translucent: Boolean) {
        val feed = activeFeed() ?: return
        if (translucent) feed.nvidiumTranslucentPasses = incrementSaturated(feed.nvidiumTranslucentPasses)
        else feed.nvidiumWorldPasses = incrementSaturated(feed.nvidiumWorldPasses)
    }

    fun sodiumTerrainTarget(translucentPass: Boolean): RenderTarget? {
        if (!activePovPass || activeRenderTarget == null) return null
        val selection = sodiumTerrainTargetSelection(
            true, translucentPass, Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency(),
        )
        if (selection == SodiumTerrainTargetSelection.PRIVATE_TRANSLUCENT) return povTranslucentTarget
        return if (selection == SodiumTerrainTargetSelection.FEED) activeRenderTarget else null
    }

    /** Uses only the accessor validated by exact-version Sodium preflight while a private render is active. */
    fun isSodiumTranslucentPass(terrainPass: Any?): Boolean {
        if (!activePovPass || activeRenderTarget == null) throw IllegalStateException("sodium-private-render-not-active")
        return sodiumTerrainPassAccessor.isTranslucent(terrainPass)
    }

    fun isSodiumTranslucentBranch(terrainPass: Any?, shaderTransparency: Boolean): Boolean {
        if (!activePovPass || activeRenderTarget == null) throw IllegalStateException("sodium-private-render-not-active")
        return shaderTransparency && isSodiumTranslucentPass(terrainPass)
    }

    /** Eases a POV camera's yaw or pitch; any other camera gets [angle] back. */
    fun smoothViewAngle(camera: Camera, angle: Float, pitch: Boolean, targetId: Int): Float {
        val feed = feeds.firstOrNull { it.camera === camera } ?: return angle
        val smoother = if (pitch) feed.pitchSmoother else feed.yawSmoother
        return smoother.next(angle, System.nanoTime(), SpiritLeapMenuModule.povSmoothingPercent(), targetId)
    }

    fun isPovCamera(candidate: Camera?): Boolean {
        if (candidate == null) return false
        for (feed in feeds) if (feed.camera === candidate && feed.cameraHistory.isBound()) return true
        return false
    }

    @JvmStatic fun shouldApplyFreeLook(povCamera: Boolean): Boolean = !povCamera

    @JvmStatic
    fun cameraTypeFor(povCamera: Boolean, configured: CameraType): CameraType =
        if (povCamera) CameraType.FIRST_PERSON else configured

    @JvmStatic
    fun isToggleActivation(wasEnabled: Boolean, wasPovsEnabled: Boolean, enabled: Boolean, povsEnabled: Boolean): Boolean =
        enabled && povsEnabled && (!wasEnabled || !wasPovsEnabled)

    @JvmStatic
    fun shouldPublishCompletedFrame(privateRenderSucceeded: Boolean, stateRestoreSucceeded: Boolean, failureLatched: Boolean): Boolean =
        privateRenderSucceeded && stateRestoreSucceeded && !failureLatched

    @JvmRecord
    data class PixelSampleRegion(val x: Int, val y: Int, val width: Int, val height: Int) {
        override fun toString() = "PixelSampleRegion[x=$x, y=$y, width=$width, height=$height]"
    }

    @JvmRecord
    data class PixelSampleSummary(val pixels: Int, val nonBlackPixels: Int, val distinctColors: Int) {
        override fun toString() =
            "PixelSampleSummary[pixels=$pixels, nonBlackPixels=$nonBlackPixels, distinctColors=$distinctColors]"
    }

    internal class PendingPixelSample(
        val feed: FeedState,
        val frameSerial: Long,
        val lifecycleGeneration: Long,
        var awaitingScreenSample: Boolean = false,
    )

    class GuiFramePublication {
        private var pendingQuadrant = -1

        fun queue(quadrant: Int): Boolean {
            if (quadrant < 0 || quadrant >= SpiritLeapPovRenderer.FEED_COUNT || pendingQuadrant >= 0) return false
            pendingQuadrant = quadrant
            return true
        }

        fun takeAfterGuiRender(): Int {
            val quadrant = pendingQuadrant
            pendingQuadrant = -1
            return quadrant
        }

        fun discard(): Int {
            val quadrant = pendingQuadrant
            pendingQuadrant = -1
            return quadrant
        }

        fun pending(): Boolean = pendingQuadrant >= 0
        fun pendingQuadrant(): Int = pendingQuadrant
    }

    @JvmStatic
    fun hasObservedWrongSodiumRoute(
        opaqueObserved: Boolean,
        opaqueVerified: Boolean,
        translucentObserved: Boolean,
        translucentVerified: Boolean,
    ): Boolean = opaqueObserved && !opaqueVerified || translucentObserved && !translucentVerified

    @JvmStatic
    fun isFeedEligible(targetName: String?, targetQuadrant: Int, cards: List<SpiritLeapRoster.Card>?): Boolean =
        findEligibleCard(targetName, targetQuadrant, cards) != null

    @JvmStatic
    fun shouldDisplayCachedFrameIdentity(
        cachedTargetName: String?,
        feedQuadrant: Int,
        cards: List<SpiritLeapRoster.Card>?,
        identityInvalidated: Boolean,
        hasObservedCardMapping: Boolean,
        lastObservedCardTargetName: String?,
    ): Boolean {
        if (cachedTargetName.isNullOrBlank() || identityInvalidated) return false
        val expectedTargetName = if (cards.isNullOrEmpty()) {
            if (!hasObservedCardMapping) return false
            lastObservedCardTargetName
        } else {
            findEligibleCardForQuadrant(feedQuadrant, cards)?.member()?.name()
        }
        return expectedTargetName != null && cachedTargetName.equals(expectedTargetName, ignoreCase = true)
    }

    @JvmStatic
    fun shouldReleaseForInactiveMenu(menuActive: Boolean, resourcesAllocated: Boolean): Boolean =
        !menuActive && resourcesAllocated

    @JvmStatic
    fun isCachedFrameFresh(hasFrame: Boolean, lastSuccessfulFrameNanos: Long, nowNanos: Long): Boolean {
        if (!hasFrame) return false
        val ageNanos = nowNanos - lastSuccessfulFrameNanos
        return ageNanos >= 0L && ageNanos < MAX_CACHED_FRAME_AGE_NANOS
    }

    @JvmStatic
    fun cachedFrameAgeMillis(hasFrame: Boolean, lastSuccessfulFrameNanos: Long, nowNanos: Long): Long {
        if (!hasFrame) return -1L
        return maxOf(0L, nowNanos - lastSuccessfulFrameNanos) / 1_000_000L
    }

    @JvmStatic
    fun shouldDisplayQuadrant(
        povsEnabled: Boolean,
        frameAvailable: Boolean,
        lastSuccessfulFrameNanos: Long,
        nowNanos: Long,
        hasTarget: Boolean,
        feedQuadrant: Int,
        requestedQuadrant: Int,
    ): Boolean = povsEnabled && isCachedFrameFresh(frameAvailable, lastSuccessfulFrameNanos, nowNanos) &&
        hasTarget && feedQuadrant == requestedQuadrant && requestedQuadrant in 0 until FEED_COUNT

    @JvmStatic
    fun shouldRenderFeed(hasTarget: Boolean, chunkNeighborhoodLoaded: Boolean, rendererCleanupFailed: Boolean): Boolean =
        hasTarget && chunkNeighborhoodLoaded && !rendererCleanupFailed

    @JvmStatic
    fun shouldUpdateFeed(nowNanos: Long, lastUpdateNanos: Long, hasUpdated: Boolean): Boolean =
        shouldUpdateFeed(nowNanos, lastUpdateNanos, hasUpdated, MAX_UPDATES_PER_FEED_PER_SECOND)

    @JvmStatic
    fun updateIntervalNanos(fps: Int): Long = 1_000_000_000L / maxOf(1, minOf(30, fps))

    @JvmStatic
    fun minimumRenderGapNanos(fps: Int): Long = updateIntervalNanos(fps) / FEED_COUNT

    @JvmStatic
    fun shouldUpdateFeed(nowNanos: Long, lastUpdateNanos: Long, hasUpdated: Boolean, fps: Int): Boolean =
        !hasUpdated || nowNanos - lastUpdateNanos >= updateIntervalNanos(fps)

    class PendingRenderStateRestore {
        private var snapshot: RenderStateSnapshot? = null

        fun retain(snapshot: RenderStateSnapshot) { this.snapshot = snapshot }
        fun clear() { snapshot = null }
        fun pending(): Boolean = snapshot != null

        fun retry(access: RenderStateAccess): Boolean {
            val current = snapshot ?: return true
            return try {
                SpiritLeapPovRenderer.restoreRenderState(access, current)
                snapshot = null
                true
            } catch (_: RuntimeException) {
                false
            } catch (_: Error) {
                false
            }
        }
    }

    @JvmStatic
    fun shouldDeferResourceReload(stateRestorePending: Boolean, privateRenderActive: Boolean, cleanupPending: Boolean): Boolean =
        stateRestorePending || privateRenderActive || cleanupPending

    class PendingResourceReload<T> {
        private var latestResources: T? = null

        fun retain(resources: T?) {
            if (resources != null) latestResources = resources
        }

        fun pending(): Boolean = latestResources != null

        fun takeIfReady(stateRestorePending: Boolean, privateRenderActive: Boolean, cleanupPending: Boolean): T? {
            if (SpiritLeapPovRenderer.shouldDeferResourceReload(stateRestorePending, privateRenderActive, cleanupPending)) return null
            val resources = latestResources
            latestResources = null
            return resources
        }

        fun clear() { latestResources = null }
    }

    @JvmStatic
    fun retainFailedRenderStateRestore(pending: PendingRenderStateRestore?, snapshot: RenderStateSnapshot?) {
        if (pending != null && snapshot != null) pending.retain(snapshot)
    }

    @JvmStatic
    fun retryPendingRenderStateRestoreBeforeClose(pending: PendingRenderStateRestore?, access: RenderStateAccess): Boolean =
        pending == null || pending.retry(access)

    @JvmStatic
    fun releaseTargetsAfterStateRestore(access: RenderStateAccess, snapshot: RenderStateSnapshot, releaseTargets: Runnable): Boolean {
        try {
            restoreRenderState(access, snapshot)
        } catch (_: RuntimeException) {
            return false
        } catch (_: Error) {
            return false
        }
        releaseTargets.run()
        return true
    }

    @JvmStatic
    fun shouldAttemptDeferredTargetCleanup(cleanupPending: Boolean, laterMainPassCompleted: Boolean): Boolean =
        cleanupPending && laterMainPassCompleted

    @JvmStatic
    fun shouldRetryDeferredCleanup(nowNanos: Long, lastTryNanos: Long): Boolean =
        lastTryNanos == 0L || nowNanos - lastTryNanos >= DEFERRED_TARGET_CLEANUP_RETRY_NANOS

    @JvmStatic
    fun isSameRenderStateRestoreContext(
        savedLevel: Any?, savedMainTarget: Any?, savedWindowWidth: Int, savedWindowHeight: Int,
        currentLevel: Any?, currentMainTarget: Any?, currentWindowWidth: Int, currentWindowHeight: Int,
    ): Boolean = savedMainTarget != null && savedLevel === currentLevel && savedMainTarget === currentMainTarget &&
        savedWindowWidth == currentWindowWidth && savedWindowHeight == currentWindowHeight

    @JvmStatic
    fun firstUnverifiedRenderModifier(loadedModIds: Set<String>?): String? {
        if (loadedModIds == null) return null
        for (modId in UNVERIFIED_RENDER_MODIFIERS) if (loadedModIds.contains(modId)) return modId
        return null
    }

    @JvmStatic
    fun unverifiedRenderModifierReason(modId: String?): String? =
        if (modId != null && UNVERIFIED_RENDER_MODIFIERS.contains(modId)) "unverified-render-modifier-$modId" else null

    @JvmStatic
    fun shouldRoutePrivateClearTarget(secondaryRenderer: Boolean, privateTargetAvailable: Boolean): Boolean =
        secondaryRenderer && privateTargetAvailable

    @JvmStatic
    fun sodiumTerrainTargetSelection(
        privateRenderActive: Boolean, translucentPass: Boolean, shaderTransparency: Boolean,
    ): SodiumTerrainTargetSelection {
        if (!privateRenderActive) return SodiumTerrainTargetSelection.ORIGINAL
        return if (translucentPass && shaderTransparency) SodiumTerrainTargetSelection.PRIVATE_TRANSLUCENT
        else SodiumTerrainTargetSelection.FEED
    }

    @JvmStatic
    fun layerGroupTargetSelection(
        privateRenderActive: Boolean, translucentGroup: Boolean, shaderTransparency: Boolean,
    ): SodiumTerrainTargetSelection = sodiumTerrainTargetSelection(privateRenderActive, translucentGroup, shaderTransparency)

    @JvmStatic
    fun pixelSampleRegion(textureWidth: Int, textureHeight: Int, centerX: Int, centerY: Int, sampleSize: Int): PixelSampleRegion? {
        if (sampleSize <= 0 || textureWidth < sampleSize || textureHeight < sampleSize) return null
        val x = maxOf(0, minOf(textureWidth - sampleSize, centerX - sampleSize / 2))
        val y = maxOf(0, minOf(textureHeight - sampleSize, centerY - sampleSize / 2))
        return PixelSampleRegion(x, y, sampleSize, sampleSize)
    }

    @JvmStatic
    fun screenPixelSampleRegion(
        quadrant: Int, guiWidth: Int, guiHeight: Int, textureWidth: Int, textureHeight: Int, sampleSize: Int,
    ): PixelSampleRegion? = screenPixelSampleRegion(quadrant, guiWidth, guiHeight, textureWidth, textureHeight, sampleSize, 8.5F)

    @JvmStatic
    fun screenPixelSampleRegion(
        quadrant: Int, guiWidth: Int, guiHeight: Int, textureWidth: Int, textureHeight: Int,
        sampleSize: Int, cardDistance: Float,
    ): PixelSampleRegion? {
        if (guiWidth <= 0 || guiHeight <= 0 || textureWidth <= 0 || textureHeight <= 0 || sampleSize <= 0) return null
        val margin = maxOf(1, kotlin.math.ceil(sampleSize / 2.0 * maxOf(guiWidth / textureWidth.toDouble(), guiHeight / textureHeight.toDouble())).toInt())
        val point = SpiritLeapCameraHud.samplePoint(quadrant, guiWidth, guiHeight, cardDistance, margin) ?: return null
        val x = (point.x.toLong() * textureWidth / guiWidth).toInt()
        val y = textureHeight - (point.y.toLong() * textureHeight / guiHeight).toInt()
        return pixelSampleRegion(textureWidth, textureHeight, x, y, sampleSize)
    }

    @JvmStatic
    fun unobscuredPixelSampleRegion(
        quadrant: Int, guiWidth: Int, guiHeight: Int, textureWidth: Int, textureHeight: Int,
        sampleSize: Int, cardDistance: Float,
    ): PixelSampleRegion? {
        if (quadrant !in 0 until FEED_COUNT || guiWidth <= 0 || guiHeight <= 0 || textureWidth <= 0 || textureHeight <= 0 || sampleSize <= 0) return null
        val margin = maxOf(1, kotlin.math.ceil(sampleSize / 2.0 * guiWidth / textureWidth.toDouble()).toInt())
        val point = SpiritLeapCameraHud.samplePoint(quadrant, guiWidth, guiHeight, cardDistance, margin)
        val panel = SpiritLeapCameraHud.quadrantBounds(quadrant, guiWidth, guiHeight)
        if (point == null || panel == null || panel.width() <= 0 || panel.height() <= 0) return null
        val localX = point.x - panel.x()
        val localY = point.y - panel.y()
        val textureCenterX = (localX.toLong() * textureWidth / panel.width()).toInt()
        val textureCenterY = textureHeight - (localY.toLong() * textureHeight / panel.height()).toInt()
        return pixelSampleRegion(textureWidth, textureHeight, textureCenterX, textureCenterY, sampleSize)
    }

    @JvmStatic
    fun summarizePixelBytes(source: ByteBuffer?, expectedPixels: Int): PixelSampleSummary? {
        if (source == null || expectedPixels <= 0 || source.remaining() < expectedPixels * 4) return null
        val pixels = source.duplicate()
        val colors: MutableSet<Int> = HashSet()
        var nonBlackPixels = 0
        for (index in 0 until expectedPixels) {
            val red = pixels.get().toInt() and 0xff
            val green = pixels.get().toInt() and 0xff
            val blue = pixels.get().toInt() and 0xff
            val alpha = pixels.get().toInt() and 0xff
            if ((red or green or blue) > 8) nonBlackPixels++
            colors.add(red shl 24 or (green shl 16) or (blue shl 8) or alpha)
        }
        return PixelSampleSummary(expectedPixels, nonBlackPixels, colors.size)
    }

    @JvmStatic
    fun shouldAwaitScreenPixelSample(screenSample: Boolean, result: String?): Boolean =
        !screenSample && result != null && result.startsWith("frame=")

    @JvmStatic
    fun shouldSamplePixel(lastSampleNanos: Long, nowNanos: Long): Boolean =
        lastSampleNanos == 0L || nowNanos - lastSampleNanos >= PIXEL_SAMPLE_INTERVAL_NANOS

    @JvmStatic
    fun shouldUsePrivateTransparencyChain(privateRenderer: Boolean, shaderTransparency: Boolean): Boolean =
        privateRenderer && shaderTransparency

    @JvmStatic
    fun sodiumPreflightReadyForAttempt(withinPixelBudget: Boolean, privateTargetReady: Boolean): Boolean =
        withinPixelBudget && privateTargetReady

    @JvmStatic
    fun attemptCleanupAndClearAfterSuccess(priorFailure: RuntimeException?, cleanup: Runnable, clearHandle: Runnable): RuntimeException? {
        try {
            cleanup.run()
            clearHandle.run()
        } catch (failure: RuntimeException) {
            if (priorFailure == null) return failure
            SpiritLeapPovRenderAttempt.combineFailure(priorFailure, failure)
        }
        return priorFailure
    }

    @JvmStatic
    fun isPrivateTargetRoute(routedTarget: Any?, privateTarget: Any?, mainTarget: Any?): Boolean =
        routedTarget != null && privateTarget != null && routedTarget === privateTarget && routedTarget !== mainTarget

    @JvmStatic
    fun renderTargetRouteState(routedTarget: Any?, privateTarget: Any?, mainTarget: Any?): String {
        if (routedTarget == null) return "none"
        if (privateTarget != null && routedTarget === privateTarget && routedTarget !== mainTarget) return "private-scratch"
        if (routedTarget === mainTarget) return "main-target"
        return "unexpected-target"
    }

    @JvmStatic
    fun shouldAbortPrivateTargetRoute(privateFeedActive: Boolean, routedTarget: Any?, privateTarget: Any?, mainTarget: Any?): Boolean =
        privateFeedActive && !isPrivateTargetRoute(routedTarget, privateTarget, mainTarget)

    @JvmStatic
    fun privateRenderTargetRouteFailure(
        levelObserved: Boolean, levelMismatch: Boolean, frameClearObserved: Boolean, frameClearMismatch: Boolean,
    ): String? {
        if (!levelObserved) return "level-target-not-observed"
        if (levelMismatch) return "level-target-mismatch"
        if (!frameClearObserved) return "frame-clear-not-observed"
        if (frameClearMismatch) return "frame-clear-mismatch"
        return null
    }

    @JvmStatic
    fun isFeedTargetAllocationWithinBudget(targetWidth: Int, targetHeight: Int, feedCount: Int): Boolean =
        isFeedTargetAllocationWithinBudget(targetWidth, targetHeight, feedCount, 1)

    @JvmStatic
    fun isFeedTargetAllocationWithinBudget(targetWidth: Int, targetHeight: Int, feedCount: Int, sharedTargetCount: Int): Boolean {
        if (targetWidth <= 0 || targetHeight <= 0 || feedCount <= 0 || feedCount > FEED_COUNT || sharedTargetCount <= 0) return false
        val pixelsPerFeed = targetWidth.toLong() * targetHeight
        return pixelsPerFeed <= MAX_TOTAL_FEED_TARGET_PIXELS / (feedCount + sharedTargetCount.toLong())
    }

    enum class SodiumTerrainTargetSelection { ORIGINAL, FEED, PRIVATE_TRANSLUCENT }

    interface RenderStateAccess {
        fun outputColorTextureOverride(): Any?
        fun outputDepthTextureOverride(): Any?
        fun globalSettingsUniform(): Any?
        fun shaderFog(): Any?
        fun projectionMatrixBuffer(): Any?
        fun projectionType(): Any?
        fun outputTextureOverrides(color: Any?, depth: Any?)
        fun globalSettingsUniform(uniform: Any?)
        fun shaderFog(fog: Any?)
        fun projection(buffer: Any?, type: Any?)
        fun modelViewMatrix(): Matrix4f
        fun modelViewStackDepth(): Int
        fun modelViewStack(depth: Int, matrix: Matrix4f)
    }

    data class RenderStateSnapshot(
        val outputColorTextureOverride: Any?,
        val outputDepthTextureOverride: Any?,
        val globalSettingsUniform: Any?,
        val shaderFog: Any?,
        val projectionMatrixBuffer: Any?,
        val projectionType: Any?,
        val modelViewMatrix: Matrix4f,
        val modelViewStackDepth: Int,
    ) {
        fun outputColorTextureOverride(): Any? = outputColorTextureOverride
        fun outputDepthTextureOverride(): Any? = outputDepthTextureOverride
        fun globalSettingsUniform(): Any? = globalSettingsUniform
        fun shaderFog(): Any? = shaderFog
        fun projectionMatrixBuffer(): Any? = projectionMatrixBuffer
        fun projectionType(): Any? = projectionType
        fun modelViewMatrix(): Matrix4f = modelViewMatrix
        fun modelViewStackDepth(): Int = modelViewStackDepth
    }

    internal data class RenderStateRestoreContext(
        val level: ClientLevel?,
        val mainTarget: RenderTarget?,
        val windowWidth: Int,
        val windowHeight: Int,
    )

    @JvmStatic
    fun captureRenderState(access: RenderStateAccess): RenderStateSnapshot = RenderStateSnapshot(
        access.outputColorTextureOverride(), access.outputDepthTextureOverride(), access.globalSettingsUniform(),
        access.shaderFog(), access.projectionMatrixBuffer(), access.projectionType(),
        Matrix4f(access.modelViewMatrix()), access.modelViewStackDepth(),
    )

    @JvmStatic
    fun restoreRenderState(access: RenderStateAccess, snapshot: RenderStateSnapshot) {
        var failure: Throwable? = null
        try { access.outputTextureOverrides(snapshot.outputColorTextureOverride(), snapshot.outputDepthTextureOverride()) }
        catch (restoreFailure: RuntimeException) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        catch (restoreFailure: Error) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        try { access.globalSettingsUniform(snapshot.globalSettingsUniform()) }
        catch (restoreFailure: RuntimeException) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        catch (restoreFailure: Error) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        try { access.shaderFog(snapshot.shaderFog()) }
        catch (restoreFailure: RuntimeException) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        catch (restoreFailure: Error) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        try { access.projection(snapshot.projectionMatrixBuffer(), snapshot.projectionType()) }
        catch (restoreFailure: RuntimeException) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        catch (restoreFailure: Error) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        try { access.modelViewStack(snapshot.modelViewStackDepth(), snapshot.modelViewMatrix()) }
        catch (restoreFailure: RuntimeException) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        catch (restoreFailure: Error) { failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure) }
        if (failure is Error) throw failure
        if (failure is RuntimeException) throw failure
        if (access.outputColorTextureOverride() !== snapshot.outputColorTextureOverride() ||
            access.outputDepthTextureOverride() !== snapshot.outputDepthTextureOverride() ||
            access.globalSettingsUniform() !== snapshot.globalSettingsUniform() ||
            access.shaderFog() !== snapshot.shaderFog() ||
            access.projectionMatrixBuffer() !== snapshot.projectionMatrixBuffer() ||
            access.projectionType() !== snapshot.projectionType() ||
            access.modelViewStackDepth() != snapshot.modelViewStackDepth() ||
            !access.modelViewMatrix().equals(snapshot.modelViewMatrix())
        ) {
            throw IllegalStateException("render-state-restore-verification-failed")
        }
    }

    @JvmStatic
    fun classifyRendererCompatibility(
        minecraftVersion: String?, fabricLoaderVersion: String?, fabricApiVersion: String?, backendName: String?,
        sodiumVersion: String?, nvidiumVersion: String?, sodiumTargetAdapterVerified: Boolean,
    ): CompatibilityDecision = classifyRendererCompatibility(
        minecraftVersion, fabricLoaderVersion, fabricApiVersion, backendName, sodiumVersion, nvidiumVersion,
        null, sodiumTargetAdapterVerified,
    )

    @JvmStatic
    fun classifyRendererCompatibility(
        minecraftVersion: String?, fabricLoaderVersion: String?, fabricApiVersion: String?, backendName: String?,
        sodiumVersion: String?, nvidiumVersion: String?, unverifiedRenderModifier: String?,
        sodiumTargetAdapterVerified: Boolean,
    ): CompatibilityDecision {
        val modifierFailure = unverifiedRenderModifierReason(unverifiedRenderModifier)
        if (modifierFailure != null) return CompatibilityDecision(0, "closed", modifierFailure)
        val hasSodium = !sodiumVersion.isNullOrBlank()
        val hasNvidium = !nvidiumVersion.isNullOrBlank()
        if (PROBE_MINECRAFT_VERSION != minecraftVersion) return CompatibilityDecision(0, "closed", "minecraft-version-unverified")
        if (!hasInstalledCapabilityVersion(fabricLoaderVersion)) return CompatibilityDecision(0, "closed", "fabric-loader-unavailable")
        if (!hasInstalledCapabilityVersion(fabricApiVersion)) return CompatibilityDecision(0, "closed", "fabric-api-unavailable")
        if (!isSupportedGpuBackend(backendName)) return CompatibilityDecision(0, "closed", "gpu-backend-unverified")
        if (hasNvidium && !"OpenGL".equals(backendName, ignoreCase = true)) {
            return CompatibilityDecision(0, "closed", "nvidium-backend-unverified")
        }
        if (!hasSodium && hasNvidium) return CompatibilityDecision(0, "closed", "nvidium-without-sodium")
        if (hasSodium && !SodiumWorldRendererSpiritLeapSupport.supportsVersion(sodiumVersion)) {
            return CompatibilityDecision(0, "closed", "sodium-version-unverified")
        }
        if (hasNvidium && PROBE_SODIUM_VERSION != sodiumVersion) {
            return CompatibilityDecision(0, "closed", "sodium-version-unverified")
        }
        if (hasNvidium && (!NVIDIUM_CAPABILITIES_VERIFIED_FOR_26_2 || PROBE_NVIDIUM_VERSION != nvidiumVersion)) {
            return CompatibilityDecision(0, "closed", "nvidium-version-unverified")
        }
        if (hasSodium && !sodiumTargetAdapterVerified) return CompatibilityDecision(0, "closed", "sodium-target-adapter-unverified")
        // Sodium replaces the terrain renderer, and its adapter was only built around the shared main renderer.
        if (hasSodium) return CompatibilityDecision(0, "closed", "sodium-private-renderer-unverified")
        return CompatibilityDecision(FEED_COUNT, "four-feed-automatic", "vanilla-gpu-backend-capabilities")
    }

    @JvmStatic
    fun eligibleFeedQuadrants(decision: CompatibilityDecision?, cards: List<SpiritLeapRoster.Card>?, fixedCameraProbe: Boolean): BooleanArray {
        val enabled = BooleanArray(FEED_COUNT)
        if (decision == null || decision.maxFeeds <= 0) return enabled
        if (fixedCameraProbe) {
            enabled[0] = true
            return enabled
        }
        val limit = minOf(FEED_COUNT, decision.maxFeeds)
        var selected = 0
        for (quadrant in 0 until FEED_COUNT) {
            if (selected >= limit) break
            if (findEligibleCardForQuadrant(quadrant, cards) == null) continue
            enabled[quadrant] = true
            selected++
        }
        return enabled
    }

    @JvmStatic
    fun selectedFeedQuadrants(activeFeedCount: Int, feeds: Array<FeedState>?): BooleanArray {
        val selected = BooleanArray(FEED_COUNT)
        if (feeds == null) return selected
        val limit = maxOf(0, minOf(FEED_COUNT, activeFeedCount))
        var selectedCount = 0
        for (quadrant in 0 until FEED_COUNT) {
            if (quadrant >= feeds.size || selectedCount >= limit) break
            val feed = feeds[quadrant] ?: continue
            if (feed.targetName.isNullOrBlank()) continue
            selected[quadrant] = true
            selectedCount++
        }
        return selected
    }

    @JvmStatic
    fun diagnosticVersion(version: String?): String {
        if (version.isNullOrBlank()) return "absent"
        return SpiritLeapMenuModule.boundedDiagnosticText(version, MAX_DIAGNOSTIC_VERSION_CHARS)
    }

    @JvmStatic
    fun formatRendererProfile(
        minecraftVersion: String?, fabricLoaderVersion: String?, fabricApiVersion: String?, backendName: String?,
        sodiumVersion: String?, nvidiumVersion: String?, sodiumTargetAdapterVerified: Boolean,
        decision: CompatibilityDecision,
    ): String = formatRendererProfile(
        minecraftVersion, fabricLoaderVersion, fabricApiVersion, backendName, sodiumVersion, nvidiumVersion,
        null, null, sodiumTargetAdapterVerified, decision,
    )

    @JvmStatic
    fun formatRendererProfile(
        minecraftVersion: String?, fabricLoaderVersion: String?, fabricApiVersion: String?, backendName: String?,
        sodiumVersion: String?, nvidiumVersion: String?, unverifiedRenderModifier: String?,
        unverifiedRenderModifierVersion: String?, sodiumTargetAdapterVerified: Boolean, decision: CompatibilityDecision,
    ): String = "minecraft=${diagnosticVersion(minecraftVersion)}" +
        " fabricloader=${diagnosticVersion(fabricLoaderVersion)}" +
        " fabricApi=${diagnosticVersion(fabricApiVersion)}" +
        " backend=${diagnosticVersion(backendName)}" +
        " modVersions[sodium=${diagnosticVersion(sodiumVersion)},nvidium=${diagnosticVersion(nvidiumVersion)}]" +
        " unverifiedRenderModifier=${if (unverifiedRenderModifier == null) "none" else diagnosticVersion(unverifiedRenderModifier) + "@" + diagnosticVersion(unverifiedRenderModifierVersion)}" +
        " sodiumTargetAdapter=${if (sodiumVersion == null) "not-needed" else if (sodiumTargetAdapterVerified) "verified" else "unverified"}" +
        " gate=${decision.mode}(${decision.reason})" +
        " maxFeeds=${decision.maxFeeds}" +
        " renderer=private-per-feed" +
        " resourceRisk=private-renderer-cost-unmeasured"

    @JvmStatic
    fun gateFabricExtractionContext(decision: CompatibilityDecision, renderingVersion: String?, accessorApplied: Boolean): CompatibilityDecision {
        if (!FabricRenderingContextSupport.supportsVersion(renderingVersion)) {
            return CompatibilityDecision(0, "closed", "fabric-rendering-context-version-unverified")
        }
        if (!accessorApplied) return CompatibilityDecision(0, "closed", "fabric-rendering-context-accessor-unavailable")
        return decision
    }

    @JvmStatic
    fun gateSkyblockerCompatibility(
        decision: CompatibilityDecision, skyblockerLoaded: Boolean, skyblockerVersion: String?, hookApplied: Boolean,
    ): CompatibilityDecision {
        if (!skyblockerLoaded) return decision
        if (!SkyblockerSpiritLeapSupport.supportsVersion(skyblockerVersion)) {
            return CompatibilityDecision(0, "closed", "skyblocker-callback-version-unverified")
        }
        if (!hookApplied) return CompatibilityDecision(0, "closed", "skyblocker-private-render-hook-unavailable")
        return decision
    }

    @JvmStatic
    fun shouldApplyFabricContextAccessor(mixinClassName: String?, renderingVersion: String?): Boolean =
        FabricRenderingContextSupport.shouldApplyAccessor(mixinClassName, renderingVersion)

    @JvmStatic
    fun prepareFabricExtractionContext(
        context: LevelExtractionContextImpl, gameRenderer: GameRenderer, renderer: LevelRenderer,
        levelState: LevelRenderState, level: ClientLevel, deltaTracker: DeltaTracker, camera: Camera,
    ) {
        context.prepare(gameRenderer, renderer, levelState, level, deltaTracker, camera)
    }

    @JvmStatic
    fun formatRendererProfileWithExtractionContext(baseProfile: String, renderingVersion: String?, accessorStatus: String?): String =
        "$baseProfile fabricRenderingV1=${diagnosticVersion(renderingVersion)} extractionContextAccessor=${diagnosticVersion(accessorStatus)}"

    @JvmRecord
    data class CompatibilityDecision(val maxFeeds: Int, val mode: String?, val reason: String?) {
        override fun toString() = "CompatibilityDecision[maxFeeds=$maxFeeds, mode=$mode, reason=$reason]"
    }

    internal data class RendererProfile(
        val minecraftVersion: String?, val fabricLoaderVersion: String?, val fabricApiVersion: String?,
        val backendName: String?, val sodiumVersion: String?, val nvidiumVersion: String?,
        val unverifiedRenderModifier: String?, val unverifiedRenderModifierVersion: String?,
        val sodiumTargetAdapterVerified: Boolean, val fabricRenderingVersion: String?,
        val extractionContextAccessorStatus: String?, val decision: CompatibilityDecision,
    ) {
        fun diagnostic(): String {
            val baseProfile = SpiritLeapPovRenderer.formatRendererProfile(
                minecraftVersion, fabricLoaderVersion, fabricApiVersion, backendName, sodiumVersion, nvidiumVersion,
                unverifiedRenderModifier, unverifiedRenderModifierVersion, sodiumTargetAdapterVerified, decision,
            )
            return SpiritLeapPovRenderer.formatRendererProfileWithExtractionContext(baseProfile, fabricRenderingVersion,
                extractionContextAccessorStatus) + " skyblockerHook=" +
                SpiritLeapPovRenderer.diagnosticVersion(SkyblockerSpiritLeapSupport.diagnosticStatus()) +
                " sodiumWorldRendererHook=" +
                SpiritLeapPovRenderer.diagnosticVersion(SodiumWorldRendererSpiritLeapSupport.diagnosticStatus())
        }
    }

    @JvmStatic fun shouldUseMainCrosshair(secondaryRenderer: Boolean): Boolean = !secondaryRenderer

    @JvmStatic
    fun cameraFor(secondaryRenderer: Boolean, povCamera: Camera, mainCamera: Camera): Camera =
        if (secondaryRenderer) povCamera else mainCamera

    @JvmStatic
    fun shouldProbeChunks(
        nowNanos: Long, lastProbeNanos: Long, hasProbe: Boolean, chunkX: Int, chunkZ: Int, lastChunkX: Int, lastChunkZ: Int,
    ): Boolean = !hasProbe || chunkX != lastChunkX || chunkZ != lastChunkZ || nowNanos - lastProbeNanos >= CHUNK_PROBE_INTERVAL_NANOS

    class FeedScheduler {
        private var nextQuadrant = 0
        private var hasCompletedRenderAttempt = false
        private var lastRenderCompletionNanos = 0L

        fun canStartRender(nowNanos: Long): Boolean =
            canStartRender(nowNanos, SpiritLeapPovRenderer.MAX_UPDATES_PER_FEED_PER_SECOND)

        fun canStartRender(nowNanos: Long, fps: Int): Boolean =
            !hasCompletedRenderAttempt || nowNanos - lastRenderCompletionNanos >=
                SpiritLeapPovRenderer.minimumRenderGapNanos(fps)

        fun renderAttemptCompleted(nowNanos: Long) {
            hasCompletedRenderAttempt = true
            lastRenderCompletionNanos = nowNanos
        }

        fun nextQuadrant(): Int {
            val scheduled = nextQuadrant
            nextQuadrant = (nextQuadrant + 1) % SpiritLeapPovRenderer.FEED_COUNT
            return scheduled
        }

        fun nextQuadrantIndex(): Int = nextQuadrant

        fun nextDueQuadrant(activeFeedCount: Int, feeds: Array<FeedState>?, nowNanos: Long): Int =
            nextDueQuadrant(activeFeedCount, feeds, nowNanos, SpiritLeapPovRenderer.MAX_UPDATES_PER_FEED_PER_SECOND)

        fun nextDueQuadrant(activeFeedCount: Int, feeds: Array<FeedState>?, nowNanos: Long, fps: Int): Int {
            val enabledQuadrants = SpiritLeapPovRenderer.selectedFeedQuadrants(activeFeedCount, feeds)
            for (checked in 0 until SpiritLeapPovRenderer.FEED_COUNT) {
                val quadrant = nextQuadrant()
                if (!enabledQuadrants[quadrant]) continue
                val feed = feeds?.getOrNull(quadrant)
                if (feed != null && feed.targetName != null && feed.chunkNeighborhoodLoaded &&
                    SpiritLeapPovRenderer.shouldUpdateFeed(nowNanos, feed.lastUpdateNanos, feed.hasUpdated, fps)
                ) return quadrant
            }
            return -1
        }

        fun reset() {
            nextQuadrant = 0
            hasCompletedRenderAttempt = false
            lastRenderCompletionNanos = 0L
        }
    }

    class PovSessionState {
        private var failed = false
        private var warmupPromoted = false

        fun failureLatched(): Boolean = failed
        fun warmupPromoted(): Boolean = warmupPromoted
        fun latchFailure() { failed = true }

        fun publishAfterGuiPass(privateRenderSucceeded: Boolean, stateRestoreSucceeded: Boolean, guiPassCompleted: Boolean): Boolean {
            if (!guiPassCompleted || !SpiritLeapPovRenderer.shouldPublishCompletedFrame(
                    privateRenderSucceeded, stateRestoreSucceeded, failed)) return false
            warmupPromoted = true
            return true
        }

        fun menuClosed() { warmupPromoted = false }
        fun resourceReloadSucceeded() { resetAtLifecycleBoundary() }

        fun resetAtLifecycleBoundary() {
            failed = false
            warmupPromoted = false
        }
    }

    class RenderStateRecoveryState {
        private var awaitingCompletedFrameBaseline = false

        fun awaitingCompletedFrameBaseline(): Boolean = awaitingCompletedFrameBaseline
        fun obsoleteSnapshotDiscarded() { awaitingCompletedFrameBaseline = true }

        fun acceptCompletedFrameBaseline(completedClientFrame: Boolean, baselineVerified: Boolean): Boolean {
            if (!awaitingCompletedFrameBaseline) return true
            if (!completedClientFrame || !baselineVerified) return false
            awaitingCompletedFrameBaseline = false
            return true
        }
    }

    @JvmStatic
    fun firstEligibleLoadedQuadrant(cards: List<SpiritLeapRoster.Card>?, loadedNames: Set<String>?): Int {
        if (cards == null || loadedNames.isNullOrEmpty()) return -1
        for (quadrant in 0 until FEED_COUNT) {
            val card = findEligibleCardForQuadrant(quadrant, cards)
            if (card != null && loadedNames.contains(normalizedPlayerName(card.member().name()))) return quadrant
        }
        return -1
    }

    @JvmStatic
    fun firstReadyQuadrant(activeFeedCount: Int, feeds: Array<FeedState>?): Int {
        val enabledQuadrants = selectedFeedQuadrants(activeFeedCount, feeds)
        for (quadrant in 0 until FEED_COUNT) {
            if (!enabledQuadrants[quadrant]) continue
            val feed = feeds?.getOrNull(quadrant)
            if (feed != null && feed.targetName != null && feed.chunkNeighborhoodLoaded) return quadrant
        }
        return -1
    }

    fun draw(graphics: GuiGraphicsExtractor, screenWidth: Int, screenHeight: Int, cards: List<SpiritLeapRoster.Card>) {
        SpiritLeapCameraHud.INSTANCE.draw(graphics, screenWidth, screenHeight, cards)
    }

    @JvmStatic
    fun panelDrawBounds(quadrant: Int, screenWidth: Int, screenHeight: Int): SpiritLeapLayout.Bounds? =
        SpiritLeapCameraHud.quadrantBounds(quadrant, screenWidth, screenHeight)

    @JvmRecord
    data class PanelBlit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val u0: Float, val u1: Float, val v0: Float, val v1: Float) {
        override fun toString() =
            "PanelBlit[x0=$x0, y0=$y0, x1=$x1, y1=$y1, u0=$u0, u1=$u1, v0=$v0, v1=$v1]"
    }

    @JvmStatic fun cameraPanelPipeline(): RenderPipeline = CAMERA_PANEL_PIPELINE

    @JvmStatic
    fun panelBlit(quadrant: Int, screenWidth: Int, screenHeight: Int): PanelBlit? {
        val bounds = panelDrawBounds(quadrant, screenWidth, screenHeight) ?: return null
        return PanelBlit(bounds.x(), bounds.y(), bounds.x() + bounds.width(), bounds.y() + bounds.height(), 0.0F, 1.0F, 1.0F, 0.0F)
    }

    @JvmStatic
    fun panelOpacityAlpha(transparencyPercent: Int): Int {
        val bounded = Mth.clamp(transparencyPercent, 0, 100)
        return Math.round((100 - bounded) * 255.0F / 100.0F)
    }

    fun draw(graphics: GuiGraphicsExtractor, screenWidth: Int, screenHeight: Int) {
        val client = Minecraft.getInstance()
        val screen = client.gui.screen()
        val cards = if (screen is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>) {
            DungeonAssistModule.INSTANCE.leapCards(screen)
        } else emptyList()
        SpiritLeapCameraHud.INSTANCE.draw(graphics, screenWidth, screenHeight, cards)
    }

    @JvmStatic
    fun isSodiumAdapterPreflightEligible(
        minecraftVersion: String?,
        fabricLoaderVersion: String?,
        fabricApiVersion: String?,
        backendName: String?,
        sodiumVersion: String?,
        nvidiumVersion: String?,
    ): Boolean = isSodiumAdapterPreflightEligible(
        minecraftVersion, fabricLoaderVersion, fabricApiVersion, backendName, sodiumVersion, nvidiumVersion, null,
    )

    @JvmStatic
    fun isSodiumAdapterPreflightEligible(
        minecraftVersion: String?,
        fabricLoaderVersion: String?,
        fabricApiVersion: String?,
        backendName: String?,
        sodiumVersion: String?,
        nvidiumVersion: String?,
        unverifiedRenderModifier: String?,
    ): Boolean =
        PROBE_MINECRAFT_VERSION == minecraftVersion &&
            unverifiedRenderModifierReason(unverifiedRenderModifier) == null &&
            hasInstalledCapabilityVersion(fabricLoaderVersion) &&
            hasInstalledCapabilityVersion(fabricApiVersion) &&
            isSupportedGpuBackend(backendName) &&
            SodiumWorldRendererSpiritLeapSupport.supportsVersion(sodiumVersion) &&
            (nvidiumVersion.isNullOrBlank() || PROBE_SODIUM_VERSION == sodiumVersion) &&
            (nvidiumVersion.isNullOrBlank() || "OpenGL".equals(backendName, ignoreCase = true)) &&
            (nvidiumVersion.isNullOrBlank() ||
                NVIDIUM_CAPABILITIES_VERIFIED_FOR_26_2 && PROBE_NVIDIUM_VERSION == nvidiumVersion)

    @JvmStatic
    fun boundedDurationMicros(elapsedNanos: Long): Long =
        minOf(999_999_999L, maxOf(0L, elapsedNanos) / 1_000L)

    @JvmStatic
    fun isCompleteLoadedViewNeighborhood(loadedChunkCount: Int): Boolean =
        loadedChunkCount == VIEW_NEIGHBORHOOD_CHUNK_COUNT

    internal class RenderAttemptOperations : SpiritLeapPovRenderAttempt.Operations<GpuBufferSlice> {
        private var feed: FeedState? = null
        private var client: Minecraft? = null
        private var allocator: GraphicsResourceAllocator? = null
        private var deltaTracker: DeltaTracker? = null
        private var renderSky = false
        private var camera: Camera? = null
        private var cameraState: CameraRenderState? = null
        private var fogData: FogData? = null
        private var partialTick = 0.0f

        fun configure(feed: FeedState, client: Minecraft, allocator: GraphicsResourceAllocator,
            deltaTracker: DeltaTracker, renderSky: Boolean) {
            this.feed = feed
            this.client = client
            this.allocator = allocator
            this.deltaTracker = deltaTracker
            this.renderSky = renderSky
        }

        override fun stage(stage: String) {
            val currentFeed = feed ?: return
            currentFeed.stage = stage
            currentFeed.reason = when (stage) {
                SpiritLeapPovRenderAttempt.CAMERA_STAGE -> "updating-camera"
                SpiritLeapPovRenderAttempt.FOG_SETUP_STAGE -> "setting-up-fog"
                SpiritLeapPovRenderAttempt.FOG_BUFFER_STAGE -> "updating-fog-buffer"
                SpiritLeapPovRenderAttempt.EXTRACTION_STAGE -> "extracting-level"
                SpiritLeapPovRenderAttempt.CONTEXT_PREPARATION_STAGE -> "preparing-fabric-context"
                SpiritLeapPovRenderAttempt.RENDER_STAGE -> "rendering"
                SpiritLeapPovRenderAttempt.FOG_CLEANUP_STAGE -> "ending-fog-buffer"
                else -> "rendering"
            }
        }

        override fun updateCamera() {
            val currentFeed = feed ?: error("render-attempt-feed-unavailable")
            val currentClient = client ?: error("render-attempt-client-unavailable")
            val currentDeltaTracker = deltaTracker ?: error("render-attempt-delta-tracker-unavailable")
            scratchTarget ?: error("scratch-target-unavailable")
            val level = currentClient.level ?: error("active-level-unavailable")
            val player = currentFeed.player ?: error("pov-player-unavailable")
            prepareFeedCamera(currentFeed, level, player)
            camera = currentFeed.camera
            currentFeed.camera.update(currentDeltaTracker)
            partialTick = currentDeltaTracker.getGameTimeDeltaPartialTick(false)
            cameraState = currentFeed.levelRenderState.cameraRenderState
                ?: error("camera-render-state-unavailable")
        }

        override fun extractCamera() {
            val currentCamera = camera ?: error("pov-camera-unavailable")
            val currentCameraState = cameraState ?: error("camera-render-state-unavailable")
            currentCamera.extractRenderState(currentCameraState, partialTick)
            currentCameraState.fogType = currentCamera.getFluidInCamera()
        }

        override fun setupFog() {
            val currentClient = client ?: error("render-attempt-client-unavailable")
            val currentCamera = camera ?: error("pov-camera-unavailable")
            val currentDeltaTracker = deltaTracker ?: error("render-attempt-delta-tracker-unavailable")
            val currentCameraState = cameraState ?: error("camera-render-state-unavailable")
            val level = currentClient.level ?: error("active-level-unavailable")
            val currentFogRenderer = fogRenderer ?: error("fog-renderer-unavailable")
            val value = currentFogRenderer.setupFog(currentCamera,
                currentClient.options.getEffectiveRenderDistance(), currentDeltaTracker, 0.0f, level)
            fogData = value
            currentCameraState.fogData = value
        }

        override fun updateFogBuffer() {
            (fogRenderer ?: error("fog-renderer-unavailable")).updateBuffer(
                fogData ?: error("fog-data-unavailable"))
        }

        override fun readFogBuffer(): GpuBufferSlice =
            (fogRenderer ?: error("fog-renderer-unavailable")).getBuffer(FogRenderer.FogMode.WORLD)

        override fun updateRenderer() {
            val currentCamera = camera ?: error("pov-camera-unavailable")
            val currentCameraState = cameraState ?: error("camera-render-state-unavailable")
            val target = scratchTarget ?: error("scratch-target-unavailable")
            val currentFeed = feed ?: error("render-attempt-feed-unavailable")
            val client = Minecraft.getInstance()
            transparencyProjection?.setupPerspective(0.05f, currentCameraState.depthFar,
                currentCamera.getFov(), target.width.toFloat(), target.height.toFloat())
            if (client.gameRenderer.gameRenderState().useShaderTransparency() && transparencyChain == null) {
                throw IllegalStateException("transparency-chain-unavailable")
            }
            if (currentFeed.levelRenderer !== renderer || currentFeed.levelExtractor == null) {
                throw IllegalStateException("private-level-extractor-unavailable")
            }
        }

        override fun prepareExtractionContext() {
            val currentFeed = feed ?: error("render-attempt-feed-unavailable")
            val currentClient = client ?: error("render-attempt-client-unavailable")
            val currentDeltaTracker = deltaTracker ?: error("render-attempt-delta-tracker-unavailable")
            val currentCamera = camera ?: error("pov-camera-unavailable")
            currentFeed.contextPreparationCount = incrementSaturated(currentFeed.contextPreparationCount)
            currentFeed.contextPreparationStatus = "preparing"
            currentFeed.levelExtractionStatus = "pending"
            try {
                if (!FabricRenderingContextSupport.isAccessorAvailable()) {
                    throw IllegalStateException("fabric-rendering-context-accessor-unavailable")
                }
                val activeRenderer = renderer ?: error("active-level-renderer-unavailable")
                val levelExtractor = currentFeed.levelExtractor ?: error("private-level-extractor-unavailable")
                val context = (levelExtractor as LevelExtractorSpiritLeapContextAccessor)
                    .`geileraddons$getExtractionContext`()
                    ?: throw IllegalStateException("fabric-rendering-context-unavailable")
                val level = currentClient.level ?: error("active-level-unavailable")
                prepareFabricExtractionContext(context, currentClient.gameRenderer, activeRenderer,
                    currentFeed.levelRenderState, level, currentDeltaTracker, currentCamera)
                currentFeed.contextPreparationSuccessCount =
                    incrementSaturated(currentFeed.contextPreparationSuccessCount)
                currentFeed.contextPreparationStatus = "prepared"
            } catch (failure: RuntimeException) {
                currentFeed.contextPreparationStatus = "failed"
                currentFeed.levelExtractionStatus = "not-reached"
                throw failure
            } catch (failure: Error) {
                currentFeed.contextPreparationStatus = "failed"
                currentFeed.levelExtractionStatus = "not-reached"
                throw failure
            }
        }

        override fun extractLevel() {
            val currentFeed = feed ?: error("render-attempt-feed-unavailable")
            val currentDeltaTracker = deltaTracker ?: error("render-attempt-delta-tracker-unavailable")
            val currentCamera = camera ?: error("pov-camera-unavailable")
            try {
                (currentFeed.levelExtractor ?: error("private-level-extractor-unavailable"))
                    .extract(currentDeltaTracker, currentCamera, partialTick)
                currentFeed.privateRenderer?.let { SpiritLeapPrivateRenderers.seed(it) }
                // The client's hit result belongs to the local camera, never this teammate view.
                currentFeed.levelRenderState.blockOutlineRenderState = null
                currentFeed.levelExtractionSuccessCount = incrementSaturated(currentFeed.levelExtractionSuccessCount)
                currentFeed.levelExtractionStatus = "success"
            } catch (failure: RuntimeException) {
                currentFeed.levelExtractionStatus = "failed"
                throw failure
            } catch (failure: Error) {
                currentFeed.levelExtractionStatus = "failed"
                throw failure
            }
        }

        override fun render(fogBuffer: GpuBufferSlice) {
            val currentFeed = feed ?: error("render-attempt-feed-unavailable")
            currentFeed.sodiumMainTargetRouteObserved = false
            currentFeed.sodiumMainTargetRouteVerified = false
            currentFeed.sodiumTranslucentTargetRouteObserved = false
            currentFeed.sodiumTranslucentTargetRouteVerified = false
            val privateRenderStarted = System.nanoTime()
            try {
                val target = scratchTarget ?: error("scratch-target-unavailable")
                val currentAllocator = allocator ?: error("render-attempt-allocator-unavailable")
                val currentDeltaTracker = deltaTracker ?: error("render-attempt-delta-tracker-unavailable")
                val currentCameraState = cameraState ?: error("camera-render-state-unavailable")
                val currentFogData = fogData ?: error("fog-data-unavailable")
                renderIsolated(target, currentAllocator, currentDeltaTracker, currentCameraState,
                    fogBuffer, Vector4f(currentFogData.color), renderSky)
            } finally {
                currentFeed.privateRenderDurationMicros = elapsedMicros(privateRenderStarted)
            }
        }

        override fun endFogFrame() {
            (fogRenderer ?: error("fog-renderer-unavailable")).endFrame()
        }

        fun clear() {
            feed = null
            client = null
            allocator = null
            deltaTracker = null
            camera = null
            cameraState = null
            fogData = null
            partialTick = 0.0f
            renderSky = false
        }
    }

    internal val renderAttemptOperations = RenderAttemptOperations()

    @JvmStatic
    fun restoreOutputTextureOverrides(colorTexture: GpuTextureView?, depthTexture: GpuTextureView?) {
        RenderSystem.outputColorTextureOverride = colorTexture
        RenderSystem.outputDepthTextureOverride = depthTexture
    }

    @JvmStatic
    fun restoreModelViewStack(stack: Matrix4fStack, access: Matrix4fStackAccess, depth: Int, matrix: Matrix4f) {
        access.`geileraddons$setStackDepth`(depth)
        stack.set(matrix)
    }

    interface MutableStateRef<T> {
        fun get(): T?
        fun set(value: T?)
    }

    @JvmStatic
    fun <T> withTemporaryState(gameStateRef: MutableStateRef<T>, rendererStateRef: MutableStateRef<T>,
        temporaryState: T, action: Runnable) {
        val originalGameState = gameStateRef.get()
        val originalRendererState = rendererStateRef.get()
        var failure: Throwable? = null
        try {
            gameStateRef.set(temporaryState)
            rendererStateRef.set(temporaryState)
            action.run()
        } catch (primaryFailure: RuntimeException) {
            failure = primaryFailure
        } catch (primaryFailure: Error) {
            failure = primaryFailure
        }
        try {
            rendererStateRef.set(originalRendererState)
        } catch (restoreFailure: RuntimeException) {
            failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure)
        } catch (restoreFailure: Error) {
            failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure)
        }
        try {
            gameStateRef.set(originalGameState)
        } catch (restoreFailure: RuntimeException) {
            failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure)
        } catch (restoreFailure: Error) {
            failure = SpiritLeapPovRenderAttempt.combineFailure(failure, restoreFailure)
        }
        if (failure is Error) throw failure
        if (failure is RuntimeException) throw failure
    }

    fun transparencyChainFor(candidate: LevelRenderer?, mainChain: PostChain?): PostChain? {
        val privateRenderer = ownsRenderer(candidate)
        return if (shouldUsePrivateTransparencyChain(privateRenderer,
                privateRenderer && Minecraft.getInstance().gameRenderer.gameRenderState().useShaderTransparency())) {
            transparencyChain
        } else mainChain
    }

    /** Any private POV renderer, also while it is being built or closed outside a render pass. */
    fun isSecondary(candidate: LevelRenderer?): Boolean = SpiritLeapPrivateRenderers.isPrivate(candidate)

    fun cameraFor(candidate: LevelRenderer?, mainCamera: Camera): Camera {
        if (!isSecondary(candidate)) return mainCamera
        val selectedFeed = renderingFeed ?: activeFeed()
        return if (selectedFeed != null && selectedFeed.cameraHistory.isBound()) selectedFeed.camera else mainCamera
    }

    @JvmStatic
    fun boundedFailureType(type: String?): String {
        val bounded = SpiritLeapMenuModule.boundedDiagnosticText(type, 32)
        return if (bounded.isEmpty()) "Unknown" else bounded
    }

    class FeedState(quadrant: Int) {
        @JvmField val quadrant: Int = quadrant
        @JvmField val camera = Camera()
        @JvmField val levelRenderState = LevelRenderState()
        @JvmField var levelRenderer: LevelRenderer? = null
        @JvmField var levelExtractor: LevelExtractor? = null
        var privateRenderer: SpiritLeapPrivateRenderers.Entry? = null
        val yawSmoother = PovAngleSmoother()
        val pitchSmoother = PovAngleSmoother()
        @JvmField val cameraHistory = FeedCameraHistory()
        @JvmField var frameTarget: RenderTarget? = null
        @JvmField var targetName: String? = null
        @JvmField var cachedFrameTargetName: String? = null
        @JvmField var cachedFrameTargetId: UUID? = null
        @JvmField var cachedFrameIdentityInvalidated = false
        @JvmField var fixedCameraProbe = false
        @JvmField var lastObservedCardTargetName: String? = null
        @JvmField var hasObservedCardMapping = false
        @JvmField var lastGuiDrawState = "not-queued"
        @JvmField var member: SpiritLeapRoster.Member? = null
        @JvmField var player: Player? = null
        @JvmField var lastUpdateNanos = 0L
        @JvmField var lastPixelSampleNanos = 0L
        @JvmField var lastSuccessfulFrameNanos = 0L
        @JvmField var hasUpdated = false
        @JvmField var lastSelectionTryNanos = 0L
        @JvmField var lastChunkProbeNanos = 0L
        @JvmField var lastChunkX = 0
        @JvmField var lastChunkZ = 0
        @JvmField var hasChunkProbe = false
        @JvmField var chunkNeighborhoodLoaded = false
        @JvmField var loadedViewChunkCount = 0
        @JvmField var lastLevelTargetRoute = "not-observed"
        @JvmField var lastFrameGraphClearRoute = "not-observed"
        @JvmField var levelTargetRouteObserved = false
        @JvmField var levelTargetRouteMismatch = false
        @JvmField var frameGraphClearRouteObserved = false
        @JvmField var frameGraphClearRouteMismatch = false
        @JvmField var layerGroupOpaqueObserved = false
        @JvmField var layerGroupOpaqueVerified = false
        @JvmField var layerGroupTranslucentObserved = false
        @JvmField var layerGroupTranslucentVerified = false
        @JvmField var frameAvailable = false
        @JvmField var sodiumMainTargetRouteObserved = false
        @JvmField var sodiumMainTargetRouteVerified = false
        @JvmField var sodiumTranslucentTargetRouteObserved = false
        @JvmField var sodiumTranslucentTargetRouteVerified = false
        @JvmField var vanillaTerrainBatches = 0L
        @JvmField var sodiumLayerCalls = 0L
        @JvmField var nvidiumWorldPasses = 0L
        @JvmField var nvidiumTranslucentPasses = 0L
        @JvmField var visibleTerrainSections = 0
        @JvmField var globalSettingsUniformState = "not-applied"
        @JvmField var projectionState = "not-applied"
        @JvmField var sourcePixelSample = "not-sampled"
        @JvmField var screenPixelSample = "not-sampled"
        @JvmField var successfulFrameCount = 0L
        @JvmField var guiBlitsQueued = 0L
        @JvmField var lastGuiBlitFrameCount = 0L
        @JvmField var publicationStatus = "idle"
        @JvmField var stage = "idle"
        @JvmField var reason = "menu-closed"
        @JvmField var selectionDurationMicros = 0L
        @JvmField var chunkCheckDurationMicros = 0L
        @JvmField var renderStateSnapshotDurationMicros = 0L
        @JvmField var renderStateRestoreDurationMicros = 0L
        @JvmField var rendererInitDurationMicros = 0L
        @JvmField var targetAllocationDurationMicros = 0L
        @JvmField var attemptDurationMicros = 0L
        @JvmField var privateRenderDurationMicros = 0L
        @JvmField var contextPreparationCount = 0L
        @JvmField var contextPreparationSuccessCount = 0L
        @JvmField var levelExtractionSuccessCount = 0L
        @JvmField var contextPreparationStatus = "not-attempted"
        @JvmField var levelExtractionStatus = "not-attempted"
        @JvmField var status = "idle(reason=menu-closed)"

        fun frameAgeMillis(nowNanos: Long): Long =
            SpiritLeapPovRenderer.cachedFrameAgeMillis(frameAvailable, lastSuccessfulFrameNanos, nowNanos)

        fun recordGuiBlit() {
            if (guiBlitsQueued < Long.MAX_VALUE) guiBlitsQueued++
            lastGuiBlitFrameCount = successfulFrameCount
        }

        fun observeCardMapping(cards: List<SpiritLeapRoster.Card>?) {
            if (cards.isNullOrEmpty()) return
            val card = SpiritLeapPovRenderer.findEligibleCardForQuadrant(quadrant, cards)
            lastObservedCardTargetName = card?.member()?.name()
            hasObservedCardMapping = true
            if (frameAvailable && cachedFrameTargetName != null &&
                !sameCardTarget(cachedFrameTargetName, lastObservedCardTargetName)) {
                cachedFrameIdentityInvalidated = true
            }
        }

        fun matchesObservedCardTarget(target: String?): Boolean =
            hasObservedCardMapping && sameCardTarget(target, lastObservedCardTargetName)

        fun clearObservedCardMapping() {
            lastObservedCardTargetName = null
            hasObservedCardMapping = false
        }

        private fun sameCardTarget(first: String?, second: String?): Boolean =
            first != null && second != null && first.equals(second, ignoreCase = true)

        fun resetForClosedMenu() {
            targetName = null
            member = null
            player = null
            fixedCameraProbe = false
            lastUpdateNanos = 0L
            lastPixelSampleNanos = 0L
            lastSuccessfulFrameNanos = 0L
            hasUpdated = false
            lastSelectionTryNanos = 0L
            lastChunkProbeNanos = 0L
            lastChunkX = 0
            lastChunkZ = 0
            hasChunkProbe = false
            chunkNeighborhoodLoaded = false
            loadedViewChunkCount = 0
            lastLevelTargetRoute = "not-observed"
            lastFrameGraphClearRoute = "not-observed"
            levelTargetRouteObserved = false
            levelTargetRouteMismatch = false
            frameGraphClearRouteObserved = false
            frameGraphClearRouteMismatch = false
            layerGroupOpaqueObserved = false
            layerGroupOpaqueVerified = false
            layerGroupTranslucentObserved = false
            layerGroupTranslucentVerified = false
            frameAvailable = false
            cachedFrameTargetName = null
            cachedFrameTargetId = null
            cachedFrameIdentityInvalidated = false
            clearObservedCardMapping()
            lastGuiDrawState = "hidden"
            sodiumMainTargetRouteObserved = false
            sodiumMainTargetRouteVerified = false
            sodiumTranslucentTargetRouteObserved = false
            sodiumTranslucentTargetRouteVerified = false
            vanillaTerrainBatches = 0L
            sodiumLayerCalls = 0L
            nvidiumWorldPasses = 0L
            nvidiumTranslucentPasses = 0L
            visibleTerrainSections = 0
            globalSettingsUniformState = "not-applied"
            projectionState = "not-applied"
            sourcePixelSample = "not-sampled"
            screenPixelSample = "not-sampled"
            successfulFrameCount = 0L
            guiBlitsQueued = 0L
            lastGuiBlitFrameCount = 0L
            publicationStatus = "idle"
            stage = "idle"
            reason = "menu-closed"
            selectionDurationMicros = 0L
            chunkCheckDurationMicros = 0L
            renderStateSnapshotDurationMicros = 0L
            renderStateRestoreDurationMicros = 0L
            rendererInitDurationMicros = 0L
            targetAllocationDurationMicros = 0L
            attemptDurationMicros = 0L
            privateRenderDurationMicros = 0L
            contextPreparationCount = 0L
            contextPreparationSuccessCount = 0L
            levelExtractionSuccessCount = 0L
            contextPreparationStatus = "not-attempted"
            levelExtractionStatus = "not-attempted"
            status = "idle(reason=menu-closed)"
        }

        fun resetForLifecycleBoundary() {
            frameAvailable = false
            fixedCameraProbe = false
            lastPixelSampleNanos = 0L
            lastSuccessfulFrameNanos = 0L
            cachedFrameTargetName = null
            cachedFrameTargetId = null
            cachedFrameIdentityInvalidated = false
            clearObservedCardMapping()
            lastGuiDrawState = "hidden"
            sodiumMainTargetRouteObserved = false
            sodiumMainTargetRouteVerified = false
            sodiumTranslucentTargetRouteObserved = false
            sodiumTranslucentTargetRouteVerified = false
            lastSelectionTryNanos = 0L
            lastChunkProbeNanos = 0L
            hasChunkProbe = false
            chunkNeighborhoodLoaded = false
            loadedViewChunkCount = 0
            lastLevelTargetRoute = "not-observed"
            lastFrameGraphClearRoute = "not-observed"
            levelTargetRouteObserved = false
            levelTargetRouteMismatch = false
            frameGraphClearRouteObserved = false
            frameGraphClearRouteMismatch = false
            layerGroupOpaqueObserved = false
            layerGroupOpaqueVerified = false
            layerGroupTranslucentObserved = false
            layerGroupTranslucentVerified = false
            vanillaTerrainBatches = 0L
            sodiumLayerCalls = 0L
            nvidiumWorldPasses = 0L
            nvidiumTranslucentPasses = 0L
            visibleTerrainSections = 0
            globalSettingsUniformState = "not-applied"
            sourcePixelSample = "not-sampled"
            screenPixelSample = "not-sampled"
            contextPreparationCount = 0L
            contextPreparationSuccessCount = 0L
            levelExtractionSuccessCount = 0L
            contextPreparationStatus = "not-attempted"
            levelExtractionStatus = "not-attempted"
            reason = "lifecycle-reset"
            status = "waiting(reason=lifecycle-reset)"
        }
    }

    /** Identity-bound interpolation history; its tick gate is shared by runtime and lifecycle checks. */
    class FeedCameraHistory {
        private var level: Any? = null
        private var player: Any? = null
        private var lastTick = Long.MIN_VALUE
        private var advancedTickCount = 0L

        fun bind(nextLevel: Any?, nextPlayer: Any?, resetAndPrime: Runnable): Boolean {
            if (nextLevel == null || nextPlayer == null) {
                clear()
                return false
            }
            if (level === nextLevel && player === nextPlayer) return false
            clear()
            resetAndPrime.run()
            level = nextLevel
            player = nextPlayer
            return true
        }

        fun advance(tick: Long, cameraTick: Runnable): Boolean {
            if (!isBound() || tick == lastTick) return false
            cameraTick.run()
            lastTick = tick
            if (advancedTickCount < Long.MAX_VALUE) advancedTickCount++
            return true
        }

        fun isBound(): Boolean = level != null && player != null

        fun isBoundTo(expectedLevel: Any?, expectedPlayer: Any?): Boolean =
            expectedLevel != null && expectedPlayer != null && level === expectedLevel && player === expectedPlayer

        fun advancedTicks(): Long = advancedTickCount

        fun clear() {
            level = null
            player = null
            lastTick = Long.MIN_VALUE
            advancedTickCount = 0L
        }

        fun clear(resetCamera: Runnable) {
            val wasBound = isBound()
            clear()
            if (wasBound) resetCamera.run()
        }
    }

    /** Public Sodium member lookup is deferred until the exact-version capability preflight. */
    class SodiumTerrainPassAccessor {
        private var passClass: Class<*>? = null
        private var translucentMethod: Method? = null

        fun initialize(candidateClass: Class<*>?, candidateMethod: Method?) {
            clear()
            if (candidateClass == null || candidateMethod == null ||
                candidateMethod.returnType != java.lang.Boolean.TYPE ||
                candidateMethod.name != "isTranslucent" || candidateMethod.parameterCount != 0) {
                throw IllegalArgumentException("invalid-sodium-translucency-accessor")
            }
            passClass = candidateClass
            translucentMethod = candidateMethod
        }

        @Throws(ReflectiveOperationException::class)
        fun prepareOpaqueProbe(candidateClass: Class<*>?, syntheticOpaquePass: Any?) {
            clear()
            if (candidateClass == null || syntheticOpaquePass == null || !candidateClass.isInstance(syntheticOpaquePass)) {
                throw IllegalArgumentException("invalid-sodium-opaque-probe")
            }
            val accessor = candidateClass.getMethod("isTranslucent")
            if (accessor.returnType != java.lang.Boolean.TYPE) throw NoSuchMethodException("isTranslucent-boolean")
            initialize(candidateClass, accessor)
            if (isTranslucent(syntheticOpaquePass)) {
                clear()
                throw IllegalStateException("synthetic-opaque-pass-reported-translucent")
            }
        }

        @Throws(ReflectiveOperationException::class)
        fun verifyOpaqueProbeRoute(candidateClass: Class<*>?, syntheticOpaquePass: Any?,
            expectedPrivateTarget: Any?, mainTarget: Any?): Boolean {
            prepareOpaqueProbe(candidateClass, syntheticOpaquePass)
            val activeClass = candidateClass ?: throw IllegalArgumentException("invalid-sodium-opaque-probe")
            val getTarget = activeClass.getMethod("getTarget")
            val route = getTarget.invoke(syntheticOpaquePass)
            return SpiritLeapPovRenderer.isPrivateTargetRoute(route, expectedPrivateTarget, mainTarget)
        }

        fun isTranslucent(terrainPass: Any?): Boolean {
            val activeClass = passClass
            val accessor = translucentMethod
            if (activeClass == null || accessor == null || terrainPass == null || !activeClass.isInstance(terrainPass)) {
                throw IllegalStateException("sodium-translucency-accessor-unavailable")
            }
            try {
                val value = accessor.invoke(terrainPass)
                if (value is Boolean) return value
            } catch (failure: ReflectiveOperationException) {
                throw IllegalStateException("sodium-translucency-accessor-failed", failure)
            } catch (failure: RuntimeException) {
                throw IllegalStateException("sodium-translucency-accessor-failed", failure)
            }
            throw IllegalStateException("sodium-translucency-accessor-invalid-result")
        }

        fun isTranslucentBranch(terrainPass: Any?, shaderTransparency: Boolean): Boolean =
            shaderTransparency && isTranslucent(terrainPass)

        fun clear() {
            passClass = null
            translucentMethod = null
        }
    }

    /** Called before the main camera extraction; no work is done outside the active menu. */
    fun beforeMainCameraExtraction(allocator: GraphicsResourceAllocator, deltaTracker: DeltaTracker, renderSky: Boolean) {
        if (!RenderSystem.isOnRenderThread()) return
        observeToggleState()
        // A failed restore keeps the original safe snapshot and blocks another render or cleanup attempt.
        if (!retryPendingRenderStateRestore()) {
            feedTargetCleanupReason = "original-state-restore-pending"
            clearLoadedPlayerLookup()
            return
        }
        if (renderStateRecoveryState.awaitingCompletedFrameBaseline()) {
            feedTargetCleanupReason = "waiting-for-completed-frame-state-baseline"
            clearLoadedPlayerLookup()
            return
        }
        val client = Minecraft.getInstance()
        val active = isActive(client)
        // The solo probe never gets a screen sample, so a finished source sample must not block the next one.
        if (soloProbe(client) && pendingPixelSample?.awaitingScreenSample == true) pendingPixelSample = null
        if (guiFramePublication.pending()) {
            // The solo probe has no leap menu to show the frame in.
            if (active && !soloProbe(client)) return
            discardPendingGuiPublication("discarded-menu-closed")
        }
        val screen = client.gui.screen()
        val cards: List<SpiritLeapRoster.Card> = if (active && client.level != null && client.player != null &&
            screen is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>
        ) DungeonAssistModule.INSTANCE.leapCards(screen) else emptyList()
        if (active && client.level != null) refreshLoadedPlayerLookup(client.level!!) else clearLoadedPlayerLookup()
        if ((feedTargetCleanupPending || rendererCleanupPending) && shouldAttemptDeferredTargetCleanup(true, true)) {
            tryDeferredFeedTargetCleanup()
            if (pendingRenderStateRestore.pending() || feedTargetCleanupPending || rendererCleanupPending) return
        }
        // Resource reload only touches shared renderer state after state restoration and cleanup.
        replayPendingResourceReload()
        if (pendingRenderStateRestore.pending() || feedTargetCleanupPending || rendererCleanupPending) return
        applyPendingLifecycleReset()
        if (active && povSessionState.failureLatched()) {
            markProbeFailureFeeds()
            return
        }
        var now = System.nanoTime()
        val profile = if (active) rendererProfile(deltaTracker, cards) else null
        if (pendingRenderStateRestore.pending() || feedTargetCleanupPending || rendererCleanupPending) return
        val decision = profile?.decision
        var unsupported = if (decision != null && decision.maxFeeds == 0) decision.reason else null
        val enabledQuadrants = eligibleFeedQuadrants(decision, cards, fixedCameraProbeEnabled())
        if (decision != null && decision.maxFeeds > 0) {
            val targetWidth = maxOf(1, client.window.width / 2)
            val targetHeight = maxOf(1, client.window.height / 2)
            if (!isFeedTargetAllocationWithinBudget(targetWidth, targetHeight, decision.maxFeeds, sharedTargetCount())) {
                unsupported = "feed-target-pixel-budget-exceeded"
                releaseIfAllocated()
                if (pendingRenderStateRestore.pending() || feedTargetCleanupPending || rendererCleanupPending) return
            }
        }
        for (feed in feeds) {
            if (decision != null && decision.maxFeeds > 0 && !enabledQuadrants[feed.quadrant]) {
                clearFeedSelection(feed)
                feed.stage = "gated"
                feed.reason = if (fixedCameraProbeEnabled()) "fixed-camera-probe-q0-only"
                else if (findEligibleCardForQuadrant(feed.quadrant, cards) == null) "no-eligible-card"
                else "feed-limit-${decision.maxFeeds}"
                feed.status = "unavailable(reason=${feed.reason})"
                continue
            }
            prepareFeed(feed, client, active, unsupported, cards, now)
            if (pendingRenderStateRestore.pending() || feedTargetCleanupPending || rendererCleanupPending) return
        }
        if (!active || decision == null || decision.maxFeeds == 0 || client.level == null || client.player == null) return
        if (povSessionState.failureLatched()) {
            markProbeFailureFeeds()
            return
        }
        now = System.nanoTime()
        val updateFps = SpiritLeapMenuModule.povUpdatesPerSecond()
        if (!feedScheduler.canStartRender(now, updateFps)) {
            markRenderScheduleWait(decision.maxFeeds, now, updateFps)
            return
        }
        val quadrant: Int
        if (!povSessionState.warmupPromoted()) {
            warmupQuadrant = firstReadyQuadrant(decision.maxFeeds, feeds)
            quadrant = warmupQuadrant
            if (quadrant < 0) {
                val selectedQuadrants = selectedFeedQuadrants(decision.maxFeeds, feeds)
                for (feedIndex in 0 until FEED_COUNT) {
                    if (!selectedQuadrants[feedIndex]) continue
                    val feed = feeds[feedIndex]
                    if (feed.targetName == null) continue
                    feed.stage = "warmup-wait"
                    feed.reason = "waiting-for-first-loaded-view"
                }
                return
            }
        } else {
            warmupQuadrant = -1
            quadrant = feedScheduler.nextDueQuadrant(decision.maxFeeds, feeds, now, updateFps)
        }
        if (quadrant >= 0) {
            renderFeed(feeds[quadrant], allocator, deltaTracker, renderSky, client, now, decision.maxFeeds, updateFps)
            return
        }
        val selectedQuadrants = selectedFeedQuadrants(decision.maxFeeds, feeds)
        for (feedIndex in 0 until FEED_COUNT) {
            if (!selectedQuadrants[feedIndex]) continue
            val feed = feeds[feedIndex]
            if (feed.targetName == null || !feed.chunkNeighborhoodLoaded) continue
            feed.stage = "render-schedule"
            feed.reason = if (feed.hasUpdated && !shouldUpdateFeed(now, feed.lastUpdateNanos, true, updateFps)) {
                "per-feed-fps-cap"
            } else "staggered-wait"
        }
    }

    /** Runs after every client frame so deferred cleanup can progress from title screens too. */
    fun maintainDeferredCleanupAfterFrame() {
        if (!RenderSystem.isOnRenderThread() || activeRenderTarget != null) return
        SpiritLeapPrivateRenderers.endFrame()
        publishPendingFrameAfterGuiPass()
        queuePublishedScreenPixelSample()
        if (!pendingRenderStateRestore.pending() && !feedTargetCleanupPending && !rendererCleanupPending &&
            !lifecycleResetPending && !pendingResourceReload.pending() && !renderStateRecoveryState.awaitingCompletedFrameBaseline()
        ) return
        if (pendingRenderStateRestore.pending() && !retryPendingRenderStateRestore()) return
        if (!establishFreshRenderStateBaselineAfterCompletedFrame()) return
        if (feedTargetCleanupPending || rendererCleanupPending) tryDeferredFeedTargetCleanup()
        applyPendingLifecycleReset()
        replayPendingResourceReload()
    }

    fun onWorldChanged(previousLevel: ClientLevel?, nextLevel: ClientLevel?) {
        if (previousLevel === nextLevel) return
        if (!RenderSystem.isOnRenderThread()) {
            val generation = lifecycleGeneration.incrementAndGet()
            closeRequestGeneration.incrementAndGet()
            executeOnMinecraftRenderThread {
                if (lifecycleGeneration.get() != generation) return@executeOnMinecraftRenderThread
                onWorldChangedOnRenderThread()
            }
            return
        }
        onWorldChangedOnRenderThread()
    }
}

/** Java callers retain their historical singleton field; Kotlin callers can keep the same spelling. */
val SpiritLeapPovRenderer.INSTANCE: SpiritLeapPovRenderer
    get() = this
