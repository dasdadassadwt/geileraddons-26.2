package geiler.addons.client.lod

import geiler.addons.client.farming.GardenProfileStore
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.utility.ModPaths
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft

/**
 * Island LODs (plan: `docs/project/island-lod-plan.md`). Resolves the island's cache, captures every installed chunk
 * into it ([IslandCapture] on the client thread, [IslandWorker] for the rest), writes it to
 * `config/geileraddons/island-lod/`, meshes it by region on the worker and draws the far terrain with
 * [FarTerrainRenderer]. Also logs how far the server sends chunks (spike S3, kept).
 */
class IslandLodModule private constructor() : Module(
    "Island LODs",
    "Draws the far terrain of SkyBlock islands beyond what the server sends, from a cache kept on your PC and " +
        "filled while you play. In development.",
    Category.VISUAL,
    false,
    faceShadingSetting, cornerShadingSetting, fadeInSetting, extendedFogSetting, customFogSetting, fogStartSetting, fogEndSetting,
    lodOnlySetting,
) {
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 200L, 1200)
    private val reach = ChunkReach()
    private var islandMode = ""
    private var ticks = 0
    private var lastReach = ""
    private var islandSwitch = IslandSwitch()
    private val tickLoad = TickLoad()
    private var lastTickNanos = 0L
    private var lastResolution = ""
    private var rendererFailureLogged = false
    private var lastSettings = ""
    private var loggedFogJumps = 0
    private var loggedHandbacks = 0

    // Read on the render thread (renderer) and the worker (mesh options); values only.
    fun fadeIn(): Boolean = fadeInSetting.value()
    fun extendedFog(): Boolean = extendedFogSetting.value()
    fun customFog(): Boolean = customFogSetting.value()
    fun fogStart(): Float = fogStartSetting.value()
    fun fogEnd(): Float = fogEndSetting.value()
    fun lodOnly(): Boolean = lodOnlySetting.value()

    private fun settingsSummary(): String =
        "faceShading=${faceShadingSetting.value()} cornerShading=${cornerShadingSetting.value()}" +
            " fadeIn=${fadeIn()} extendedFog=${extendedFog()} customFog=${customFog()} fog=${fogStart().toInt()}..${fogEnd().toInt()}" +
            " lodOnly=${lodOnly()}"

    override fun onEnable() {
        resetVisit()
        IslandWorker.resetFailure()
        FarTerrainRenderer.clearFailure()
        rendererFailureLogged = false
        lastSettings = settingsSummary()
        FarMesher.options = FarMesher.MeshOptions(faceShadingSetting.value(), cornerShadingSetting.value())
        loggedFogJumps = FarTerrainRenderer.fogJumps
        loggedHandbacks = FarTerrainRenderer.handbacks
        diagnostics.enable("phase=3.2 store=${storeRoot()} $lastSettings")
    }

    override fun onDisable() {
        deactivate("module off")
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        if (reach.distinctChunks() > 0) diagnostics.event("VISIT END ${visitSummary()}")
        resetVisit()
        deactivate("world changed")
    }

    /** Called by the shared client tick registration. */
    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level != null && player != null) {
            val cutoutLeaves = client.options.cutoutLeaves().get()
            val leavesChanged = cutoutLeaves != IslandWorker.cutoutLeaves
            IslandWorker.cutoutLeaves = cutoutLeaves
            val mode = HypixelModApi.currentIsland().mode() ?: if (client.hasSingleplayerServer()) "singleplayer" else "unknown"
            if (mode != islandMode) {
                if (reach.distinctChunks() > 0) diagnostics.event("VISIT END ${visitSummary()}")
                resetVisit()
                islandMode = mode
                diagnostics.event("VISIT START island=$mode server=${HypixelModApi.serverName().ifEmpty { "-" }}")
            }
            if (++ticks % REACH_INTERVAL_TICKS == 0) sampleReach(client, level, player.chunkPosition().x(), player.chunkPosition().z())
            updateIsland(client, mode, player.chunkPosition().x(), player.chunkPosition().z())
            val now = System.nanoTime()
            if (lastTickNanos != 0L) tickLoad.record((now - lastTickNanos) / 1_000_000f)
            lastTickNanos = now
            IslandCapture.tick(level, tickLoad)
            val meshOptionsChanged = applySettings()
            if (IslandCapture.enabled) {
                if (FarTerrainRenderer.takeAtlasChanged() || meshOptionsChanged || leavesChanged) {
                    IslandWorker.remeshAll(client.modelManager.blockStateModelSet, client.modelManager.fluidStateModelSet)
                }
                IslandWorker.meshTick(player.chunkPosition().x(), player.chunkPosition().z())
            }
            if (ticks % WRITE_CHECK_TICKS == 0) IslandWorker.maybeWrite(System.currentTimeMillis())
        } else {
            updateIsland(client, null, 0, 0)
        }
        drainWorkerEvents()
        val jumps = FarTerrainRenderer.fogJumps
        if (jumps != loggedFogJumps) {
            loggedFogJumps = jumps
            diagnostics.event("FOG JUMP farthest=${FarTerrainRenderer.lastFogJump} total=$jumps")
        }
        val handbacks = FarTerrainRenderer.handbacks
        if (handbacks != loggedHandbacks) {
            loggedHandbacks = handbacks
            diagnostics.event("HANDBACK total=$handbacks")
        }
        val renderFailure = FarTerrainRenderer.failure
        if (renderFailure != null && !rendererFailureLogged) {
            rendererFailureLogged = true
            diagnostics.event("RENDER FAILURE $renderFailure")
        }
        diagnostics.status {
            "island=$islandMode cache=${islandSwitch.active ?: "-"} ${renderSummary()} $lastReach ${visitSummary()}" +
                " ${captureSummary()} suppressedEvents=$it"
        }
    }

    /** Resolves the cache key (debounced 200 ms) and starts or stops capture when it changes. */
    private fun updateIsland(client: Minecraft, mode: String?, chunkX: Int, chunkZ: Int) {
        val resolution = if (mode == "singleplayer" && System.getProperty(SINGLEPLAYER_PROPERTY) == "true") {
            IslandKeyRules.Resolution(IslandKey("local", "singleplayer", null), "singleplayer-test")
        } else {
            val title = ScoreboardSnapshotCapture.sidebarText(client.level?.scoreboard).lineSequence().firstOrNull()
            IslandKeyRules.resolve(client.currentServer?.ip, mode, GardenProfileStore.profileId(), IslandIdentityRules.guestHint(title))
        }
        val text = "${resolution.key?.path() ?: "-"} reason=${resolution.reason}"
        if (mode != null && text != lastResolution) {
            lastResolution = text
            diagnostics.event("ISLAND mode=$mode cache=$text")
        }
        if (!islandSwitch.update(resolution.key?.path(), System.currentTimeMillis())) return
        stopCapture("island changed")
        val key = resolution.key ?: return
        val level = client.level ?: return
        IslandCapture.start()
        IslandWorker.open(
            key, storeRoot().resolve(key.path() + ".bin"), client.blockColors,
            client.modelManager.blockStateModelSet, client.modelManager.fluidStateModelSet,
        )
        IslandCapture.enqueueLoaded(level, chunkX, chunkZ, SCAN_RADIUS)
        diagnostics.event("CAPTURE START key=${key.path()} queued=${IslandCapture.queueLength()}")
    }

    /** Logs setting changes; returns true when the shading options changed, so every region is meshed again. */
    private fun applySettings(): Boolean {
        val summary = settingsSummary()
        if (summary == lastSettings) return false
        lastSettings = summary
        diagnostics.event("SETTINGS $summary")
        val options = FarMesher.MeshOptions(faceShadingSetting.value(), cornerShadingSetting.value())
        if (options == FarMesher.options) return false
        FarMesher.options = options
        diagnostics.event("MESH OPTIONS face=${options.faceShade} corner=${options.cornerShade}")
        return true
    }

    private fun deactivate(reason: String) {
        islandSwitch = IslandSwitch()
        stopCapture(reason)
    }

    private fun stopCapture(reason: String) {
        if (!IslandCapture.enabled) return
        diagnostics.event("CAPTURE STOP reason=$reason copied=${IslandCapture.copiedTotal}")
        IslandCapture.stop()
        IslandWorker.close()
    }

    private fun drainWorkerEvents() {
        while (true) diagnostics.event(IslandWorker.events.poll() ?: break)
    }

    private fun captureSummary(): String {
        val s = IslandWorker.stats
        return "capture=${if (IslandCapture.enabled) "on" else "off"} copied=${IslandCapture.copiedTotal}" +
            " captureQueue=${IslandCapture.queueLength()} workerQueue=${IslandWorker.queueLength()}" +
            " captureUs=${IslandCapture.lastTickMicros}/${IslandCapture.maxTickMicros} tickMs=${tickLoad.averageMs().toInt()}" +
            " paused=${tickLoad.busy()} cached=${s.cachedChunks} new=${s.newChunks} verified=${s.verified}" +
            " hidden=${s.hiddenChanges} changed=${s.changed} borders=${s.borderRefreshes} bordersKept=${s.bordersKept}" +
            " volatile=${s.volatileChunks} workUs=${s.processMicrosAvg}/${s.processMicrosMax} lastWrite=${s.lastWriteBytes}" +
            " droppedWorkerEvents=${IslandWorker.droppedEvents.get()} failure=${IslandWorker.failure ?: "-"}"
    }

    private fun storeRoot() = ModPaths.dir().resolve("island-lod")

    private fun sampleReach(client: Minecraft, level: net.minecraft.client.multiplayer.ClientLevel, centerX: Int, centerZ: Int) {
        val source = level.chunkSource
        var loaded = 0
        var farthest = 0
        for (dx in -SCAN_RADIUS..SCAN_RADIUS) for (dz in -SCAN_RADIUS..SCAN_RADIUS) {
            if (!source.hasChunk(centerX + dx, centerZ + dz)) continue
            loaded++
            reach.add(centerX + dx, centerZ + dz)
            val distance = ChunkReach.chebyshev(centerX, centerZ, centerX + dx, centerZ + dz)
            if (distance > farthest) farthest = distance
        }
        val line = "loaded=$loaded farthest=$farthest effectiveRd=${client.options.effectiveRenderDistance}" +
            " clientRd=${client.options.renderDistance().get()} cacheTotal=${source.loadedChunksCount}"
        if (line != lastReach) {
            lastReach = line
            diagnostics.event("REACH island=$islandMode at=$centerX,$centerZ $line ${visitSummary()}")
        }
    }

    private fun renderSummary(): String {
        val s = IslandWorker.stats
        return "fps=${Minecraft.getInstance().fps} passUs=${FarTerrainRenderer.passMicros} chunksWaiting=${FarTerrainRenderer.chunksWaiting}" +
            " chunksHeld=${FarTerrainRenderer.chunksHeld} handbacks=${FarTerrainRenderer.handbacks} fogJumps=${FarTerrainRenderer.fogJumps}" +
            " regionsMeshed=${s.regionsMeshed} dirtyRegions=${s.dirtyRegions} meshUs=${s.meshMicrosAvg}/${s.meshMicrosMax}" +
            " lastMeshQuads=${s.lastMeshQuads} meshFailures=${s.meshFailures} regionsResident=${FarTerrainRenderer.regionsResident}" +
            " regionsDrawn=${FarTerrainRenderer.regionsDrawn} regionsCulled=${FarTerrainRenderer.regionsCulled}" +
            " chunksHidden=${FarTerrainRenderer.chunksHidden} drawCalls=${FarTerrainRenderer.drawCalls}" +
            " quadsDrawn=${FarTerrainRenderer.quadsDrawn} uploads=${FarTerrainRenderer.uploads} vramMB=${FarTerrainRenderer.residentBytes / 1_048_576L}" +
            " farthest=${FarTerrainRenderer.farthest.toInt()} depthFar=${FarTerrainDepth.requested.toInt()}" +
            " gpuMs=${String.format(java.util.Locale.ROOT, "%.2f", FarTerrainRenderer.gpuMillis)}" +
            " renderFailure=${FarTerrainRenderer.failure ?: "-"}"
    }

    private fun visitSummary(): String =
        "islandChunks=${reach.distinctChunks()} islandSize=${reach.widthChunks()}x${reach.depthChunks()}"

    private fun resetVisit() {
        reach.clear()
        islandMode = ""
        ticks = 0
        lastReach = ""
    }

    /** Registers the far terrain passes once; they return at once while the module is off or nothing is cached. */
    fun register() {
        LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register { context -> FarTerrainRenderer.onOpaque(context) }
        LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register { context -> FarTerrainRenderer.onTranslucent(context) }
        ClientLifecycleEvents.CLIENT_STOPPING.register { IslandWorker.closeAndWait(SHUTDOWN_WAIT_MS) }
    }

    companion object {
        private const val REACH_INTERVAL_TICKS = 40
        // A Crimson Isle cache write took up to 3.7 s before buffering; give the last visit time to land on quit.
        private const val SHUTDOWN_WAIT_MS = 5_000L
        private const val WRITE_CHECK_TICKS = 20
        /** Set by the client game test only: caches the singleplayer world so capture can be checked offline. */
        const val SINGLEPLAYER_PROPERTY = "geileraddons.islandLod.singleplayer"
        /** 32 chunks covers every server view distance Hypixel uses and the largest island radius. */
        private const val SCAN_RADIUS = 32

       private val faceShadingSetting = BooleanSetting("Face Shading", true)
        private val cornerShadingSetting = BooleanSetting("Corner Shading", true)
        private val fadeInSetting = BooleanSetting("Fade In", false)
        private val extendedFogSetting = BooleanSetting("Extended Fog", true)
        private val customFogSetting = BooleanSetting("Custom Fog", false)
        private val fogStartSetting = NumberSetting("Fog Start", 0f, 2048f, 256f, true)
        private val fogEndSetting = NumberSetting("Fog End", 16f, 4096f, 1024f, true)
        private val lodOnlySetting = BooleanSetting("Only Render LODs", false)

        @JvmField
        val INSTANCE = IslandLodModule()
    }
}
