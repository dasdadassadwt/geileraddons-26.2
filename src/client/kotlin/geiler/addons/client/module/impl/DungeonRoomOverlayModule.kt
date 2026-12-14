package geiler.addons.client.module.impl

import geiler.addons.client.location.Island
import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import geiler.addons.client.access.PlayerTabOverlayAccess
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.dungeon.*
import geiler.addons.client.dungeon.helpers.*
import geiler.addons.client.dungeon.score.DungeonScoreState
import geiler.addons.client.hud.HudElement
import geiler.addons.client.module.*
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.presentation.PlayerTabNameSource
import geiler.addons.client.utility.ClientThread
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.resources.Identifier
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import java.util.ArrayList
import java.util.HashMap
import java.util.LinkedHashMap
import java.util.Locale
import java.util.Objects
import java.util.Optional
import java.util.Set
import kotlin.math.roundToInt

/** Configurable 6x6 dungeon map based only on map pixels and loaded client observations. */
class DungeonRoomOverlayModule private constructor(internal val settings: Settings) : Module(
    "Dungeon Map",
    "Shows the Catacombs room map, room names and secrets, doors, predictions, and party markers.",
    Category.F7,
    false,
    *settings.all(),
), HudElement, ModulePreview {
    internal val styleSettings: List<Setting> = settings.all().toList()
    internal val rasterText = DungeonRoomMapRasterText()
    internal val rasterTextTextures = LinkedHashMap<String, RasterTextTexture>(16, 0.75f, true)
    internal val mapRenderCache = DungeonRoomOverlayRenderCache()
    internal val previewRenderCache = DungeonRoomOverlayRenderCache()
    internal var rasterTextureBytes = 0L
    @Volatile internal var snapshot: DungeonRoomOverlayGeometry.Snapshot =
        DungeonRoomOverlayGeometry.Snapshot.unavailable("waiting for calibrated dungeon map")
    @Volatile internal var playerSkinTextures: Map<String, Identifier> = emptyMap<String, Identifier>()
    internal val roomCoreScanner = DungeonMapCoreScanner.SHARED
    internal val roomLifecycle = DungeonRoomLifecycle()
    internal val secretProgress = DungeonRoomSecretProgress()
    internal val playerMarkerRetention = DungeonRoomPlayerMarkerRetention()
    internal var lastMapGrid: DungeonMapGrid.ScanResult? = null
    @Volatile internal var lastGoodMapSnapshot: DungeonRoomOverlayGeometry.Snapshot? = null
    internal var lastGoodMapTick = -1L
    internal var activeMapTicks = 0L
    internal var playerMarkerTick = 0L
    internal var lastMapBufferDiagnostics = "not-read"
    internal var lastMapScanRejection = "not-scanned"
    internal var mapBufferReads = 0L
    internal var secretProgressLevel: Any? = null
    internal var secretProgressFloor = -1
    internal var currentMapRoomId: String? = null
    internal var acceptedActionbarUpdates = 0L
    @Volatile internal var lastEnteredRoomId: String? = null
    internal var tickCounter = DungeonRoomOverlayLifecycleRules.firstRefreshTick()
    /** Placeholder tiles in the last no-pixels snapshot, for diagnostics. */
    internal var lastPlaceholderTiles = 0
    /** Active map ticks before the first valid map grid of this dungeon; -1 until seen. */
    internal var mapPixelsFirstSeenTicks = -1L
    internal var diagnosticTick = 0L
    internal var lastAutomaticDiagnosticTick = Long.MIN_VALUE
    internal var coalescedAutomaticDiagnostics = 0L
    internal var lastAutomaticDiagnostic = ""
    internal var lastRenderSummary = "not-rendered"
    internal var lastPlayerMapDiagnostics = "not-projected"
    internal var cachedRoomLabels: RoomLabelCache? = null
    internal var interpolatedMarkerLevel: Any? = null
    internal var previousLocalWorldX = Double.NaN
    internal var previousLocalWorldZ = Double.NaN
    internal var playerTeleportSnaps = 0L
    internal var lastPlayerPositionSnapped = false
    internal var lastCoreScanNanos = 0L
    internal var maximumCoreScanNanos = 0L
    internal var lastMapProjectionNanos = 0L
    internal var maximumMapProjectionNanos = 0L
    internal var mapProjectionCount = 0L
    internal var lastHudRenderNanos = 0L
    internal var maximumHudRenderNanos = 0L
    internal var hudRenderCount = 0L

    init {
        val copyStyle = ModuleAction(
            "Copy Style to Clipboard",
            "Copy all Dungeon Map settings as bounded Base64 JSON.",
            Runnable { copyStyleToClipboard() },
        )
        val importStyle = ModuleAction(
            "Import Style from Clipboard",
            "Apply validated Dungeon Map JSON or Base64 from the clipboard.",
            Runnable { importStyleFromClipboard() },
        )
        val resetStyle = ModuleAction(
            "Reset All Map Settings",
            "Restore every Dungeon Map setting to its declared default.",
            Runnable { resetMapSettings() },
        )
        group(
            SettingGroup.switched("Overlay", settings.showMap, settings.showExits,
                settings.revealUnopened, settings.showInBoss, settings.rotateMap, settings.showBackground),
            SettingGroup.switched("Map Info", settings.mapInfo, settings.mapInfoIncludeRemaining,
                settings.mapInfoRemaining, settings.mapInfoDeaths, settings.mapInfoHideInBoss,
                settings.mapInfoBackground),
            SettingGroup.switchedFolded("Map Preview", settings.showPreview),
            SettingGroup.folded("Map Style", copyStyle, importStyle, resetStyle),
            SettingGroup.folded("Appearance").containing(
                SettingGroup.folded("Layout", settings.roomText, settings.mapScale, settings.roomTextScale,
                    settings.roomTextAlignment, settings.textShadowMode, settings.useMcFontRenderer,
                    settings.roomSize, settings.roomGap, settings.doorSize, settings.roomIconSize,
                    settings.roomIconAlignment, settings.iconStyle, settings.mapPadding, settings.outlineWidth),
                SettingGroup.folded("Players", settings.showPlayers, settings.showPlayerNames,
                    settings.showPlayerClasses, settings.playerClassNameOnly, settings.playerNamesUseClassColors,
                    settings.playerMarkersUseClassColors, settings.playerNamesOnlyWhileLeap,
                    settings.showPlayerHeads, settings.showOwnPlayerHead, settings.showSelfMarker,
                    settings.playerHeadSize, settings.playerHeadScale, settings.playerMarkerScale,
                    settings.playerNamesScale, settings.playerNameColor),
                SettingGroup.folded("Room Text and Icons", settings.showCheckmarks,
                    settings.hideCheckmarkWithName, settings.showPuzzleName, settings.showRoomSecrets,
                    settings.skipOneSecretRoom, settings.skipCommonRoomNames, settings.skipYellowRoomName,
                    settings.showFairyCheckmark, settings.checkmarkOnlyWhenGreen,
                    settings.checkmarkIfNoSecrets, settings.roomTextColorEnabled),
                SettingGroup.folded("Colors").containing(
                    SettingGroup.folded("Map", settings.showOutline, settings.background,
                        settings.outlineColor, settings.textColor, settings.currentRoomColor),
                    SettingGroup.folded("Rooms", settings.roomColor, settings.puzzleColor,
                        settings.trapColor, settings.minibossColor, settings.entranceColor, settings.fairyColor,
                        settings.bloodRoomColor, settings.unknownRoomColor, settings.rareRoomColor,
                        settings.championRoomColor, settings.pendingRoomColor),
                    SettingGroup.folded("Doors", settings.normalDoorColor, settings.glassDoorColor,
                        settings.startDoorColor, settings.witherDoorColor, settings.bloodDoorColor,
                        settings.fairyDoorColor, settings.unknownDoorColor, settings.normalDoorDynamicColor),
                    SettingGroup.folded("Unopened Rooms", settings.unopenedRoomColor,
                        settings.unopenedTextColor, settings.unopenedDarkenFactor, settings.disablePredictions)),
            ),
        )
    }

    /** Keep the old persisted key so saved layouts and settings survive the display-name change. */
    override fun configName(): String = "Dungeon Room Map"

    override fun onDisable() {
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), false)
        secretProgress.reset()
        currentMapRoomId = null
        resetInterpolatedPosition()
        cachedRoomLabels = null
        clearRasterTextTextures()
    }

    override fun isSettingVisible(setting: Setting): Boolean =
        // Retained as a config key so older profiles can migrate to the richer shadow-mode setting.
        setting !== settings.legacyTextShadow

    /** Called after saved values are applied, preserving older shadow and marker-size preferences. */
    fun restoreLegacySettings(
        toggles: Map<String, Boolean>?,
        numbers: Map<String, Float>?,
        choices: Map<String, String>?,
    ): Boolean {
        val prefix = configName() + "."
        var migrated = false
        val modeKey = prefix + settings.textShadowMode.name() + ""
        val oldShadow = toggles?.get(prefix + settings.legacyTextShadow.name())
        val savedShadowMode = choices?.get(modeKey)
        if ((savedShadowMode == null || savedShadowMode !in settings.textShadowMode.choices()) && oldShadow != null) {
            settings.textShadowMode.setValue(if (oldShadow) "Drop" else "None")
            migrated = true
        }
        migrated = migrateLegacyAlignment(
            choices, prefix + settings.roomTextAlignment.name(), settings.roomTextAlignment,
        ) || migrated
        migrated = migrateLegacyAlignment(
            choices, prefix + settings.roomIconAlignment.name(), settings.roomIconAlignment,
        ) || migrated
        val headScaleKey = prefix + settings.playerHeadScale.name()
        val oldMarkerScale = numbers?.get(prefix + settings.playerMarkerScale.name())
        if (oldMarkerScale != null && numbers?.containsKey(headScaleKey) != true) {
            settings.playerHeadScale.setValue(oldMarkerScale)
            migrated = true
        }
        val oldClassColors = toggles?.get(prefix + settings.playerNamesUseClassColors.name())
        val markerColorsKey = prefix + settings.playerMarkersUseClassColors.name()
        if (toggles?.containsKey(markerColorsKey) != true && oldClassColors != null) {
            settings.playerMarkersUseClassColors.setValue(oldClassColors)
            migrated = true
        }
        return migrated
    }

    /** Latest lifecycle-confirmed room transition, keyed by Odin's physical 6x6 map cells. */
    fun lastEnteredRoomId(): String? = lastEnteredRoomId

    /**
     * Clears run-local secret counts at Mort's start cue. The layout built during the countdown (world scan,
     * snapshot) is kept: it is the same dungeon instance, and wiping it blanked the map right before the start.
     * World, floor and disconnect boundaries still reset everything.
     */
    fun onDungeonChatMessage(message: String?) {
        if (message == null) return
        if (isEnabled() && settings.showMap.value()) DungeonContextTracker.observeMapOverlayCountdown(message)
        if (!DungeonContextTracker.inDungeon() || !DungeonRoomOverlayLifecycleRules.isRunStartCue(message)) return
        secretProgress.reset()
        acceptedActionbarUpdates = 0
        currentMapRoomId = null
        lastEnteredRoomId = null
        // Project the map on the next tick so the freshly given map item shows at once.
        tickCounter = DungeonRoomOverlayLifecycleRules.firstRefreshTick()
        if (isEnabled()) GeilerAddonsLog.write(
            Category.F7, name(), diagnosticTick,
            "RUN_START keptCells=" + (if (snapshot.available()) snapshot.cells().size else 0) +
                " keptCores=" + activeRoomCores().size + " activeTicks=" + activeMapTicks,
        )
    }

    /** Accepts only the client's actionbar secret counter and only for the mapped room under the player. */
    fun onActionbar(content: String?, overlay: Boolean) {
        if (!overlay || !isEnabled() || !DungeonContextTracker.inDungeon()) return
        val client = Minecraft.getInstance()
        val accept = Runnable {
            if (!client.isSameThread || client.level == null || client.player == null || inBossPhase()
                || lastMapGrid == null || lastMapGrid?.available() != true) return@Runnable
            val grid = lastMapGrid ?: return@Runnable
            refreshCurrentMapRoom(client, grid)
            val roomId = currentMapRoomId
            if (roomId == null || !Objects.equals(roomId, resolveCurrentMapRoomId(client, grid, snapshot))) return@Runnable
            val room = roomById(snapshot, roomId)
            if (room == null || room.maxSecrets() <= 0) return@Runnable
            secretProgress.enterRoom(roomId)
            if (secretProgress.recordActionbar(content, roomId, room.maxSecrets())) {
                acceptedActionbarUpdates++
                snapshot = snapshotWithSecretProgress(snapshot)
                lastRenderSummary = renderSummary(snapshot)
            }
        }
        ClientThread.run(accept)
    }

    /** Clears progress and visited-room observations when the network session ends. */
    override fun onDisconnect() {
        val client = Minecraft.getInstance()
        if (!ClientThread.here { onDisconnect() }) return
        secretProgress.reset()
        roomLifecycle.reset()
        roomCoreScanner.resetWorld()
        playerMarkerRetention.clear()
        lastMapGrid = null
        lastGoodMapSnapshot = null
        lastGoodMapTick = -1
        mapPixelsFirstSeenTicks = -1
        activeMapTicks = 0
        mapBufferReads = 0
        lastMapBufferDiagnostics = "not-read"
        lastMapScanRejection = "not-scanned"
        currentMapRoomId = null
        secretProgressLevel = null
        secretProgressFloor = -1
        acceptedActionbarUpdates = 0
        lastEnteredRoomId = null
        playerSkinTextures = emptyMap<String, Identifier>()
        resetInterpolatedPosition()
        DungeonContextTracker.clearMapOverlayStartupState()
        cachedRoomLabels = null
        snapshot = DungeonRoomOverlayGeometry.Snapshot.unavailable("disconnected")
        lastRenderSummary = "disconnected"
        clearRasterTextTextures()
    }

    override fun isActive(): Boolean = isEnabled() && DungeonContextTracker.isMapOverlayContextActive()

    /** Call on the client tick after DungeonContextTracker has refreshed map geometry. */
    fun tick() {
        playerMarkerTick++
        val client = Minecraft.getInstance()
        DungeonPlayerRoster.observeLevel(client.level)
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), isEnabled())
        val disposition = DungeonRoomOverlayLifecycleRules.tickDisposition(
            isEnabled(), DungeonContextTracker.isMapOverlayContextActive(),
            client.player != null && client.level != null,
        )
        if (disposition == DungeonRoomOverlayLifecycleRules.TickDisposition.RESET_SESSION) {
            snapshot = DungeonRoomOverlayGeometry.Snapshot.unavailable("waiting for calibrated dungeon map")
            playerSkinTextures = emptyMap<String, Identifier>()
            roomCoreScanner.reset()
            roomLifecycle.reset()
            secretProgress.reset()
            playerMarkerRetention.clear()
            lastMapGrid = null
            lastGoodMapSnapshot = null
            lastGoodMapTick = -1
            mapPixelsFirstSeenTicks = -1
            activeMapTicks = 0
            lastMapBufferDiagnostics = "not-read"
            lastMapScanRejection = "not-scanned"
            secretProgressLevel = null
            secretProgressFloor = -1
            currentMapRoomId = null
            acceptedActionbarUpdates = 0
            lastEnteredRoomId = null
            tickCounter = DungeonRoomOverlayLifecycleRules.firstRefreshTick()
            lastRenderSummary = "inactive"
            reportAutomaticMapDiagnostics()
            return
        }
        if (disposition == DungeonRoomOverlayLifecycleRules.TickDisposition.PAUSE_DISABLED) {
            // The overlay can be switched off temporarily within a run. Invalidate cached map
            // attribution, but retain room counts and run-scoped scanner/lifecycle observations.
            snapshot = DungeonRoomOverlayGeometry.Snapshot.unavailable("map disabled")
            playerSkinTextures = emptyMap<String, Identifier>()
            lastMapGrid = null
            currentMapRoomId = null
            secretProgress.clearCurrentRoom()
            tickCounter = DungeonRoomOverlayLifecycleRules.firstRefreshTick()
            lastRenderSummary = "disabled"
            reportAutomaticMapDiagnostics()
            return
        }
        val clientPlayer = client.player ?: return
        val clientLevel = client.level ?: return
        if (secretProgressLevel !== clientLevel) {
            secretProgress.reset()
            secretProgressLevel = clientLevel
            secretProgressFloor = -1
            currentMapRoomId = null
            lastMapGrid = null
            lastGoodMapSnapshot = null
            lastGoodMapTick = -1
            mapPixelsFirstSeenTicks = -1
            snapshot = DungeonRoomOverlayGeometry.Snapshot.unavailable("world changed")
            roomLifecycle.reset()
            roomCoreScanner.reset()
            playerMarkerRetention.clear()
            resetInterpolatedPosition()
        }
        var currentFloor = DungeonContextTracker.currentFloor()
        if (currentFloor == null && DungeonContextTracker.isMapOverlayPreloading())
            currentFloor = DungeonContextTracker.mapOverlayPreloadFloor()
        val floorNumber = currentFloor?.number() ?: -1
        if (floorNumber >= 0 && secretProgressFloor >= 0 && floorNumber != secretProgressFloor) {
            secretProgress.reset()
            currentMapRoomId = null
            lastMapGrid = null
            lastGoodMapSnapshot = null
            lastGoodMapTick = -1
            mapPixelsFirstSeenTicks = -1
            activeMapTicks = 0
            snapshot = DungeonRoomOverlayGeometry.Snapshot.unavailable("floor changed")
            roomLifecycle.reset()
            roomCoreScanner.reset()
            playerMarkerRetention.clear()
            acceptedActionbarUpdates = 0
        }
        if (floorNumber >= 0) secretProgressFloor = floorNumber
        val coreScanStarted = System.nanoTime()
        roomCoreScanner.tick(client)
        lastCoreScanNanos = maxOf(0L, System.nanoTime() - coreScanStarted)
        maximumCoreScanNanos = maxOf(maximumCoreScanNanos, lastCoreScanNanos)
        activeMapTicks++
        val periodicMapRefresh = DungeonRoomOverlayLifecycleRules.mapRefreshDue(++tickCounter)
        if (!periodicMapRefresh) {
            refreshCurrentMapRoom(client, lastMapGrid)
            reportAutomaticMapDiagnostics()
            return
        }
        val projectionStarted = System.nanoTime()
        val tab = dungeonTabSnapshot(client)
        val sharedScan = DungeonMapRoomDetector.sharedMapScan(client, 0)
        val colors = sharedScan.colors
        if (colors == null) {
            recordMapBuffer(null, null)
            refreshLifecycleFromRetainedGrid(client)
            snapshot = mapUnavailableSnapshot(client, "saved map color data is temporarily unavailable", tab)
            lastRenderSummary = if (snapshot.available()) renderSummary(snapshot) else "map-unavailable"
            recordMapProjectionTime(projectionStarted)
            reportAutomaticMapDiagnostics()
            return
        }
        val mapGrid = sharedScan.grid ?: DungeonMapGrid.scan(colors)
        recordMapBuffer(colors, mapGrid)
        DungeonContextTracker.observeAuthoritativeMapPixels(mapGrid.available())
        lastPlayerMapDiagnostics = "not-projected"
        if (!mapGrid.available()) {
            refreshLifecycleFromRetainedGrid(client)
            snapshot = mapUnavailableSnapshot(client, mapGrid.reason(), tab)
            lastRenderSummary = if (snapshot.available()) renderSummary(snapshot) else "map-layout-unavailable"
            recordMapProjectionTime(projectionStarted)
            reportAutomaticMapDiagnostics()
            return
        }
        lastMapGrid = mapGrid
        lastPlaceholderTiles = 0
        if (mapPixelsFirstSeenTicks < 0) mapPixelsFirstSeenTicks = activeMapTicks
        val worldCell = DungeonMapGeometry.physicalCellAt(clientPlayer.x, clientPlayer.z)
        val playerCell = if (worldCell == null) null
            else DungeonGridRules.cellAtOrigin(worldCell.baseX, worldCell.baseZ)
        refreshCurrentMapRoom(client, mapGrid, playerCell)
        val roomState = observeRoomLifecycle(client, mapGrid, playerCell)
        if (roomState.enteredRoomId() != null) lastEnteredRoomId = roomState.enteredRoomId()
        val loadedPlayers = ArrayList<DungeonRoomOverlayGeometry.PlayerMarker>()
        val textures = HashMap<String, Identifier>()
        val party = PartyListBackend.snapshot()
        val playerClasses = HashMap<String, String>()
        if (party.inParty()) for (member in party.members()) {
            if (member != null) {
                val name = member.name() ?: continue
                val dungeonClass = member.dungeonClass() ?: continue
                playerClasses[name.lowercase(Locale.ROOT)] = dungeonClass.displayName()
            }
        }
        // Solo or without party data the tab list still names every class (Map Auto Split needs your own).
        for (tab in geiler.addons.client.dungeon.helpers.DungeonPlayerRoster.snapshot()) {
            val name = tab.name() ?: continue
            val dungeonClass = tab.dungeonClass()
            if (tab.dead() || dungeonClass.isNullOrBlank()) continue
            playerClasses.putIfAbsent(name.lowercase(Locale.ROOT), dungeonClass)
        }
        for (player in clientLevel.players()) {
            val cell = DungeonGridRules.cellAt(
                kotlin.math.floor(player.x).toInt(), kotlin.math.floor(player.z).toInt(),
            )
            if (cell == null) continue
            val name = player.gameProfile.name
            loadedPlayers.add(
                DungeonRoomOverlayGeometry.PlayerMarker.of(
                    cell.componentX, cell.componentZ, name, player === clientPlayer,
                    (player.x - cell.baseX) / DungeonGridRules.CELL_STRIDE,
                    (player.z - cell.baseZ) / DungeonGridRules.CELL_STRIDE,
                    playerClasses.getOrDefault(name.lowercase(Locale.ROOT), ""), player.yRot,
                ),
            )
            try {
                val skin = player.skin
                if (skin?.body()?.texturePath() != null)
                    textures[name.lowercase(Locale.ROOT)] = skin.body().texturePath()
            } catch (_: RuntimeException) {
                // An already-observed player remains map-visible while a skin asset is unavailable.
            }
        }
        val localPlayerName = clientPlayer.gameProfile.name
        val localMarker = DungeonPlayerMap.projectLoadedPosition(
            localPlayerName, true, playerClasses.getOrDefault(localPlayerName.lowercase(Locale.ROOT), ""),
            clientPlayer.x, clientPlayer.z, clientPlayer.yRot,
        )
        if (localMarker != null && localMarker.x() >= 0 && localMarker.x() < DungeonRoomOverlayLayout.GRID_CELLS &&
            localMarker.z() >= 0 && localMarker.z() < DungeonRoomOverlayLayout.GRID_CELLS) {
            loadedPlayers.removeIf { marker ->
                marker != null && (marker.localPlayer() ||
                    marker.name() != null && marker.name().equals(localPlayerName, ignoreCase = true))
            }
            loadedPlayers.add(localMarker)
            try {
                val skin = clientPlayer.skin
                if (skin?.body()?.texturePath() != null)
                    textures[localPlayerName.lowercase(Locale.ROOT)] = skin.body().texturePath()
            } catch (_: RuntimeException) {
                // The local marker remains valid while its skin texture is loading.
            }
        }
        for (tabPlayer in tab.roster) {
            try {
                val info = clientPlayer.connection?.getPlayerInfo(tabPlayer.name())
                if (info?.skin?.body()?.texturePath() != null)
                    textures[tabPlayer.name().lowercase(Locale.ROOT)] = info.skin.body().texturePath()
            } catch (_: RuntimeException) {
                // Keep skin data when present; do not assign map decorations without identity evidence.
            }
        }
        val playerProjection = DungeonPlayerMap.projectWithDiagnostics(
            mapGrid.layout(), tab.roster, DungeonMapRoomDetector.savedMapDecorations(client),
            loadedPlayers, localPlayerName,
        )
        val retainedPlayers = playerMarkerRetention.merge(playerProjection.players(), tab.roster, playerMarkerTick)
        lastPlayerMapDiagnostics = playerProjection.diagnostics() + ",retention={" + retainedPlayers.diagnostics() + "}"
        val observedPlayers = retainedPlayers.players()
        playerSkinTextures = java.util.Map.copyOf(textures)
        val predictionsEnabled = !settings.disablePredictions.value()
        val projected = DungeonMapProjection.project(
            mapGrid, activeRoomCores(), playerCell, observedPlayers, floorNumber,
            tab.puzzleCount, predictionsEnabled, observedMapDoors(), roomState.walkedIntoTiles(),
        )
        val retainedProjection = DungeonRoomOverlaySnapshotRetention.merge(projected, lastGoodMapSnapshot)
            ?: projected
        snapshot = snapshotWithSecretProgress(retainedProjection)
        lastGoodMapSnapshot = snapshot
        lastGoodMapTick = activeMapTicks
        refreshCurrentMapRoom(client, mapGrid, playerCell)
        lastRenderSummary = renderSummary(snapshot)
        recordMapProjectionTime(projectionStarted)
        reportAutomaticMapDiagnostics()
    }

    internal data class DungeonTabSnapshot(
        val lines: List<String>,
        val roster: List<DungeonPlayerMap.TabPlayer>,
        val puzzleCount: Int,
    )

    override fun hudIslands(): kotlin.collections.Set<Island> = setOf(Island.CATACOMBS)

    override fun id(): String = "dungeon_room_map"
    override fun displayName(): String = "Dungeon Map"
    override fun previewGroupName(): String = "Map Preview"
    override fun previewEnabled(): Boolean = settings.showPreview.value()
    override fun width(font: Font?): Int =
        DungeonRoomOverlayLayout.scaledDimension(layout(font!!).width, settings.mapScale.value())
    override fun height(font: Font?): Int =
        DungeonRoomOverlayLayout.scaledDimension(layout(font!!).height + mapInfoHeight(), settings.mapScale.value())

    internal class MapInfoDraw(
        val info: DungeonMapInfoLogic.Info,
        val options: DungeonMapInfoLogic.Options,
        val width: Int,
        val fit: Float,
        val lines: List<DungeonMapInfoLogic.Line>,
    )

    internal var mapInfoDraw: MapInfoDraw? = null
    override fun previewWidth(font: Font?): Int = width(font)
    override fun previewHeight(font: Font?): Int = height(font)
    override fun previewMode(): String = if (snapshot.available()) "live" else "sample"
    override fun visible(): Boolean = isActive() && settings.showMap.value() && !hudMapHiddenInLeapMenu() &&
        DungeonContextTracker.shouldShowMapOverlay(
            settings.showInBoss.value(), DungeonContextTracker.isMobEspPhase(),
            DungeonContextTracker.isMapOverlayStartupContext(),
        )
    override fun inactiveReason(): String? {
        if (isEnabled() && !isActive()) return "Waiting for a dungeon"
        if (isActive() && settings.showMap.value() && !settings.showInBoss.value() &&
            !DungeonContextTracker.isMobEspPhase()) return "Hidden during boss phase"
        return null
    }

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        if (!visible()) return
        val started = System.nanoTime()
        try {
            val layout = layout(font)
            val state = snapshotWithInterpolatedPlayers(snapshot)
            val scale = settings.mapScale.value()
            val pose = graphics.pose()
            pose.pushMatrix()
            pose.translate(
                x + maxOf(0f, (width(font) - layout.width * scale) / 2.0f),
                y + maxOf(0f, (height(font) - (layout.height + mapInfoHeight()) * scale) / 2.0f),
            )
            pose.scale(scale, scale)
            drawMapContents(graphics, font, state, layout, false)
            drawMapInfo(graphics, font, state, layout, false)
            pose.popMatrix()
        } finally {
            lastHudRenderNanos = maxOf(0L, System.nanoTime() - started)
            maximumHudRenderNanos = maxOf(maximumHudRenderNanos, lastHudRenderNanos)
            hudRenderCount++
        }
    }

    /**
     * Spirit Leap menu map placement `[x, y, width, height, scale]`: centered over the cards, its bottom edge just
     * above [cardsTop], shrunk to fit. Null without a live map or room for it.
     */
    fun leapMapBounds(font: Font, screenWidth: Int, cardsTop: Int, requestedScale: Float): FloatArray? {
        if (!isActive() || !snapshot.available()) return null
        val layout = layout(font)
        val scale = SpiritLeapMapLogic.scale(requestedScale, layout.height.toFloat())
        if (scale <= 0f) return null
        val width = layout.width * scale
        val height = layout.height * scale
        return floatArrayOf((screenWidth - width) / 2f, SpiritLeapMapLogic.top(height, cardsTop), width, height, scale)
    }

    /** Draws the live map for the Spirit Leap menu, never rotated so click positions match the markers. */
    fun drawLeapMap(graphics: GuiGraphicsExtractor, font: Font, screenWidth: Int, cardsTop: Int, requestedScale: Float): Boolean {
        val bounds = leapMapBounds(font, screenWidth, cardsTop, requestedScale) ?: return false
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(bounds[0], bounds[1])
        pose.scale(bounds[4], bounds[4])
        drawMapContents(graphics, font, snapshotWithInterpolatedPlayers(snapshot), layout(font), false, false)
        pose.popMatrix()
        return true
    }

    /** Teammate markers (not the local player) in screen space for the map drawn by [drawLeapMap]. */
    fun leapMapMarkers(font: Font, screenWidth: Int, cardsTop: Int, requestedScale: Float): List<SpiritLeapMapLogic.Marker> {
        val bounds = leapMapBounds(font, screenWidth, cardsTop, requestedScale) ?: return emptyList()
        val layout = layout(font)
        val stride = layout.cellSize + layout.cellGap
        return snapshotWithInterpolatedPlayers(snapshot).players().filter { !it.localPlayer() }.map { player ->
            val position = SpiritLeapMapLogic.markerPosition(
                bounds[0], bounds[1], bounds[4], layout.contentInset, layout.gridTop, stride,
                player.x(), player.z(), player.offsetX(), player.offsetZ(),
            )
            SpiritLeapMapLogic.Marker(player.name(), position[0], position[1])
        }
    }

    override fun drawPreview(
        graphics: GuiGraphicsExtractor,
        font: Font,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): Boolean {
        if (width < 80 || height < 48) return false
        val layout = layout(font)
        val scale = minOf(width / layout.width.toFloat(), height / layout.height.toFloat())
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(scale, scale)
        drawMapContents(graphics, font, DungeonRoomOverlayPreview.sampleSnapshot(), layout, true)
        pose.popMatrix()
        return true
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        val current = if (snapshot.available()) snapshot else DungeonRoomOverlayPreview.sampleSnapshot()
        val layout = layout(font)
        val scale = settings.mapScale.value()
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x + maxOf(0f, (width(font) - layout.width * scale) / 2.0f),
            y + maxOf(0f, (height(font) - (layout.height + mapInfoHeight()) * scale) / 2.0f))
        pose.scale(scale, scale)
        drawMapContents(graphics, font, current, layout, true)
        drawMapInfo(graphics, font, current, layout, true)
        pose.popMatrix()
    }

    override fun previewLines(font: Font, width: Int): List<Component> =
        listOf(Component.literal("Dungeon map preview"))

    override fun previewHeight(width: Int, availableHeight: Int): Int =
        DungeonRoomOverlayLayout.settingsPreviewHeight(width, availableHeight)

    internal data class RasterTextTexture(
        val id: Identifier,
        val texture: DynamicTexture,
        val decodedBytes: Long,
    )

    internal data class RoomLabel(
        val cell: DungeonRoomOverlayGeometry.Cell,
        val room: DungeonRoomOverlayGeometry.Room?,
        val footprint: List<DungeonRoomOverlayGeometry.Cell>,
        val minX: Int,
        val minZ: Int,
        val checkmark: String,
        val lines: List<String>,
        val unknownPlaceholder: Boolean,
    )

    internal data class RoomLabelCache(
        val data: DungeonRoomOverlayRenderCache.Data,
        val font: Font,
        val cellSize: Int,
        val cellGap: Int,
        val textScale: Float,
        val options: LabelOptions,
        val labels: List<RoomLabel>,
    ) {
        fun matches(
            otherData: DungeonRoomOverlayRenderCache.Data,
            otherFont: Font,
            otherCellSize: Int,
            otherCellGap: Int,
            otherTextScale: Float,
            otherOptions: LabelOptions,
        ): Boolean =
            data === otherData && font === otherFont && cellSize == otherCellSize && cellGap == otherCellGap &&
                java.lang.Float.compare(textScale, otherTextScale) == 0 && options == otherOptions
    }

    internal data class LabelOptions(
        val roomText: String,
        val showCheckmarks: Boolean,
        val hideCheckmarkWithName: Boolean,
        val showPuzzleName: Boolean,
        val showRoomSecrets: Boolean,
        val skipOneSecretRoom: Boolean,
        val skipCommonRoomNames: Boolean,
        val skipYellowRoomName: Boolean,
        val showFairyCheckmark: Boolean,
        val checkmarkOnlyWhenGreen: Boolean,
        val checkmarkIfNoSecrets: Boolean,
        val roomTextAlignment: String,
        val bossPhase: Boolean,
    )

    companion object {
        internal val MAX_RASTER_TEXT_TEXTURES = DungeonRoomMapRasterText.MAX_CACHE_ENTRIES
        internal const val MAX_RASTER_TEXTURE_BYTES = 8L * 1024 * 1024
        internal const val MAX_ONE_RASTER_TEXTURE_BYTES = 1024L * 1024
        internal const val PLAYER_MARKER_ONLY_REASON =
            "verified continuous local-player position; room identity pending"
        internal const val VERIFIED_LOADED_CORE_REASON = "verified-loaded-catalog-core-scan"
        internal val ICON_CROSS = Identifier.fromNamespaceAndPath("geileraddons", "map/cross.png")
        internal val ICON_GREEN = Identifier.fromNamespaceAndPath("geileraddons", "map/green_check.png")
        internal val ICON_WHITE = Identifier.fromNamespaceAndPath("geileraddons", "map/white_check.png")
        internal val ICON_QUESTION = Identifier.fromNamespaceAndPath("geileraddons", "map/question.png")
        internal val MAP_DECORATION_FRAME = Identifier.fromNamespaceAndPath(
            "minecraft", "textures/map/decorations/frame.png",
        )

        @JvmField
        val INSTANCE = DungeonRoomOverlayModule(Settings())

        /** Returns the same client-view placement used for Leap-held player labels. */
        @JvmStatic
        fun leapHeldNamePlacement(
            centerX: Float,
            topY: Float,
            textWidth: Float,
            textHeight: Float,
            requestedScale: Float,
            viewportWidth: Int,
            viewportHeight: Int,
        ): FloatArray {
            val safeWidth = maxOf(1.0f, if (textWidth.isFinite()) textWidth else 1.0f)
            val safeHeight = maxOf(1.0f, if (textHeight.isFinite()) textHeight else 1.0f)
            var scale = if (requestedScale.isFinite() && requestedScale > 0.0f) requestedScale else 1.0f
            val width = maxOf(1, viewportWidth).toFloat()
            val height = maxOf(1, viewportHeight).toFloat()
            // Keep a one-pixel gutter for glyph overhang and text shadow at each viewport edge.
            val insetX = if (width > 2.0f) 1.0f else 0.0f
            val insetY = if (height > 2.0f) 1.0f else 0.0f
            val availableWidth = maxOf(1.0f, width - insetX * 2.0f)
            val availableHeight = maxOf(1.0f, height - insetY * 2.0f)
            scale = minOf(scale, minOf(availableWidth / safeWidth, availableHeight / safeHeight))
            if (!scale.isFinite() || scale <= 0.0f) return floatArrayOf(0.0f, 0.0f, 0.0f)
            val scaledWidth = safeWidth * scale
            val scaledHeight = safeHeight * scale
            var x = if (centerX.isFinite()) centerX - scaledWidth / 2.0f else 0.0f
            var y = if (topY.isFinite()) topY else 0.0f
            x = maxOf(insetX, minOf(maxOf(insetX, width - insetX - scaledWidth), x))
            y = maxOf(insetY, minOf(maxOf(insetY, height - insetY - scaledHeight), y))
            return floatArrayOf(x, y, scale)
        }

        /** Room labels can overhang by at most half a configured gap on each side. */
        @JvmStatic
        fun roomLabelMaximumWidth(minX: Int, maxX: Int, cellSize: Int, cellGap: Int, textScale: Float): Int {
            val cellsWide = maxOf(1, maxX - minX + 1)
            val roomWidth = cellsWide * maxOf(1, cellSize) + maxOf(0, cellsWide - 1) * maxOf(0, cellGap)
            return maxOf(1, kotlin.math.round(
                (roomWidth + maxOf(0, cellGap)) / maxOf(0.1f, textScale),
            ).toInt())
        }

        /** Uses the palette configured in Spirit Leap Menu so every class color in the mod follows one setting. */
        internal fun classColorArgb(dungeonClass: String?): Int = SpiritLeapMenuModule.classColorArgb(dungeonClass)

        internal fun doorKind(type: DungeonDoorTracker.Type?): DungeonRoomOverlayGeometry.DoorKind =
            when (type) {
                null, DungeonDoorTracker.Type.NORMAL -> DungeonRoomOverlayGeometry.DoorKind.NORMAL
                DungeonDoorTracker.Type.GLASS -> DungeonRoomOverlayGeometry.DoorKind.GLASS
                DungeonDoorTracker.Type.START -> DungeonRoomOverlayGeometry.DoorKind.START
                DungeonDoorTracker.Type.WITHER -> DungeonRoomOverlayGeometry.DoorKind.WITHER
                DungeonDoorTracker.Type.BLOOD -> DungeonRoomOverlayGeometry.DoorKind.BLOOD
            }

        internal fun playerNameComponent(playerName: String?, fallbackColor: Int): Component {
            if (playerName == null) return Component.empty()
            val base = Component.literal(playerName).withStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(fallbackColor and 0x00FFFFFF)),
            )
            return PlayerPresentationModule.replaceRenderedName(playerName, base) ?: base
        }

        internal fun currentIndex(state: DungeonRoomOverlayGeometry.Snapshot): DungeonGridIndex {
            val playerCell = state.playerCell() ?: return DungeonGridIndex(0, 0)
            return DungeonGridIndex(playerCell.componentX, playerCell.componentZ)
        }

        internal data class DungeonGridIndex(val x: Int, val z: Int)

        internal class Settings {
            val showMap = BooleanSetting("Show Map", true)
            val showPreview = BooleanSetting("Show Preview", true)
            val showExits = BooleanSetting("Show Room Exits", true)
            val revealUnopened = BooleanSetting("Reveal Unopened Rooms", "Geiler Karte: Reveal Unopened Rooms", true)
            val showInBoss = BooleanSetting("Show In Boss", false)
            val mapInfo = BooleanSetting("Show Map Info", "Map Info", true)
            val mapInfoIncludeRemaining = BooleanSetting("Include Remaining", false)
            val mapInfoRemaining = ChoiceSetting("Remaining Secrets", "Minimum", "Minimum", "Remaining")
            val mapInfoDeaths = ChoiceSetting("Map Info Deaths", "Deaths", "Deaths", "Unfound")
            val mapInfoHideInBoss = BooleanSetting("Hide Map Info In Boss", true)
            val showPlayers = BooleanSetting("Show Players", true)
            val showPlayerNames = BooleanSetting("Show Player Names", true)
            val showPlayerClasses = BooleanSetting("Show Player Class", false)
            val playerNamesUseClassColors = BooleanSetting("Color Players By Class", false)
            val playerMarkersUseClassColors = BooleanSetting("Color Player Markers By Class", true)
            val playerClassNameOnly = BooleanSetting("Replace Player Name With Class", false)
            val showPlayerHeads = BooleanSetting("Show Player Heads", true)
            val showOwnPlayerHead = BooleanSetting("Show Own Player Head", false)
            val showSelfMarker = BooleanSetting("Use Marker For Self", true)
            val playerNamesOnlyWhileLeap = BooleanSetting("Player Names Only While Holding Leap", true)
            val showOutline = BooleanSetting("Show Outline", true)
            val showBackground = BooleanSetting("Background", true)
            val rotateMap = BooleanSetting("Rotate Map Around Player", false)
            val normalDoorDynamicColor = BooleanSetting("Normal Door Dynamic Color", true)
            val roomText = ChoiceSetting("Room Text", "Both", "Both", "Room Name", "Room Secrets", "Off")
            val roomTextAlignment = ChoiceSetting(
                "Room Text Alignment", "CenterL", "Top Left", "Top Right", "Bottom Left", "Bottom Right",
                "Center", "CenterL",
            )
            val roomIconAlignment = ChoiceSetting(
                "Room Icon Alignment", "Center", "Top Left", "Top Right", "Bottom Left", "Bottom Right",
                "Center", "CenterL",
            )
            val textShadowMode = ChoiceSetting("Text Shadow", "None", "None", "Drop", "Outline")
            val useMcFontRenderer = BooleanSetting("Use MC Font Renderer", true)
            val iconStyle = ChoiceSetting(
                "Icon Style", "IllegalMap",
                mapOf("IllegalMap" to "Item Icon", "NEU" to "Round", "Vanilla New" to "Thin",
                    "Vanilla Old" to "Bold"),
                "IllegalMap", "NEU", "Vanilla New", "Vanilla Old",
            )
            val legacyTextShadow = BooleanSetting("Text Shadow", "Legacy Text Shadow", false)
            val showCheckmarks = BooleanSetting("Show Checkmarks", false)
            val hideCheckmarkWithName = BooleanSetting("Hide Checkmark With Name", false)
            val showPuzzleName = BooleanSetting("Show Puzzle Name", true)
            val showRoomSecrets = BooleanSetting("Show Room Secrets", true)
            val skipOneSecretRoom = BooleanSetting("Skip Secret Count When Exactly One", false)
            val skipCommonRoomNames = BooleanSetting("Skip Common Room Names", false)
            val skipYellowRoomName = BooleanSetting("Skip Yellow Room Name", false)
            val showFairyCheckmark = BooleanSetting("Show Fairy Checkmark", false)
            val checkmarkOnlyWhenGreen = BooleanSetting("Checkmark Only When Green", false)
            val checkmarkIfNoSecrets = BooleanSetting("Checkmark If Secret Count Is Zero", false)
            val roomTextColorEnabled = BooleanSetting("Color Room Text By Checkmark", true)
            val mapScale = NumberSetting("Map Scale", 0.5f, 5.0f, 3.6f)
            val roomTextScale = NumberSetting("Room Text Scale", 0.1f, 2.0f, 0.45f)
            val roomSize = NumberSetting("Room Size", 8.0f, 24.0f, 16.0f, true)
            val roomGap = NumberSetting("Room Gap", 0.0f, 8.0f, 4.0f, true)
            val doorSize = NumberSetting("Door Size", 0.1f, 1.0f, 1.0f)
            val roomIconSize = NumberSetting("Room Icon Size", 0.0f, 2.0f, 1.0f)
            val mapPadding = NumberSetting("Map Padding", 0.0f, 24.0f, 12.0f, true)
            val outlineWidth = NumberSetting("Outline Width", 0.0f, 20.0f, 1.0f, true)
            val playerHeadSize = NumberSetting("Player Head Size", 4.0f, 16.0f, 8.0f, true)
            val playerHeadScale = NumberSetting("Player Head Scale", 0.0f, 10.0f, 1.0f)
            val playerMarkerScale = NumberSetting("Player Marker Scale", 0.0f, 10.0f, 1.0f)
            val playerNamesScale = NumberSetting("Player Names Scale", 0.1f, 10.0f, 0.75f)
            val unopenedDarkenFactor = NumberSetting("Unopened Darken Factor", 0.0f, 1.0f, 0.7f)
            val background = rgba("MapBackground", "Map Background", 242, 242, 242, 73)
            val mapInfoBackground = rgba("MapInfoBackground", "Map Info Background", 85, 85, 85, 0)
            val outlineColor = rgba("MapOutline", "Map Outline", 227, 225, 225, 186)
            val textColor = rgb("TextColor", "Text Color", 100, 100, 100)
            val playerNameColor = rgb("PlayerNameColor", "Player Name Color", 70, 70, 70)
            val currentRoomColor = rgb("CurrentRoom", "Current Room", 255, 255, 85)
            val playerColor = rgb("PlayerMarker", "Player Marker", 68, 214, 255)
            val localPlayerColor = rgb("LocalPlayerMarker", "Local Player Marker", 85, 255, 85)
            val roomColor = rgb("RoomColor", "Normal Room", 107, 58, 17)
            val puzzleColor = rgb("PuzzleColor", "Puzzle Room", 117, 0, 133)
            val trapColor = rgb("TrapColor", "Trap Room", 216, 127, 51)
            val minibossColor = rgb("MinibossColor", "Miniboss Room", 107, 58, 17)
            val entranceColor = rgb("EntranceColor", "Entrance Room", 20, 133, 0)
            val fairyColor = rgb("FairyColor", "Fairy Room", 244, 19, 139)
            val bloodRoomColor = rgb("BloodRoomColor", "Blood Room", 255, 0, 0)
            val unknownRoomColor = rgb("UnknownRoomColor", "Unknown Room", 40, 40, 40)
            val rareRoomColor = rgb("RareRoomColor", "Rare Room", 107, 58, 17)
            val championRoomColor = rgb("ChampionRoomColor", "Yellow Room", 254, 223, 0)
            val pendingRoomColor = rgb("PendingRoomColor", "Pending Room", 55, 65, 90)
            val normalDoorColor = rgb("NormalDoorColor", "Normal Door", 107, 58, 17)
            val glassDoorColor = rgb("GlassDoorColor", "Glass Door", 95, 228, 220)
            val startDoorColor = rgb("StartDoorColor", "Start Door", 100, 224, 133)
            val witherDoorColor = rgb("WitherDoorColor", "Wither Door", 0, 0, 0)
            val bloodDoorColor = rgb("BloodDoorColor", "Blood Door", 255, 85, 85)
            val fairyDoorColor = rgb("FairyDoorColor", "Fairy Door", 244, 19, 139)
            val unknownDoorColor = rgb("UnknownDoorColor", "Unknown Door", 28, 28, 28)
            val unopenedRoomColor = rgb("UnopenedRoomColor", "Unopened Room", 72, 76, 91)
            val unopenedTextColor = rgb("UnopenedTextColor", "Unopened Room Text", 225, 230, 240)
            val disablePredictions = BooleanSetting("Disable Predictions", false)

            fun all(): Array<Setting> = arrayOf(
                showMap, showPreview, showExits, revealUnopened, showInBoss,
                showPlayers, showPlayerNames, showPlayerClasses, playerNamesUseClassColors, playerMarkersUseClassColors,
                playerClassNameOnly, showPlayerHeads, showOwnPlayerHead, showSelfMarker, playerNamesOnlyWhileLeap,
                showOutline, showBackground, rotateMap, normalDoorDynamicColor,
                roomText, roomTextAlignment, roomIconAlignment, textShadowMode, useMcFontRenderer, iconStyle,
                legacyTextShadow, showCheckmarks, hideCheckmarkWithName,
                showPuzzleName, showRoomSecrets, skipOneSecretRoom, skipCommonRoomNames,
                skipYellowRoomName, showFairyCheckmark, checkmarkOnlyWhenGreen, checkmarkIfNoSecrets,
                roomTextColorEnabled, mapScale, roomTextScale, roomSize, roomGap, doorSize, roomIconSize,
                mapPadding, outlineWidth, playerHeadSize, playerHeadScale, playerMarkerScale, playerNamesScale,
                unopenedDarkenFactor, background, outlineColor, textColor,
                playerNameColor, currentRoomColor, playerColor, localPlayerColor, roomColor, puzzleColor,
                trapColor, minibossColor, entranceColor, fairyColor, bloodRoomColor, unknownRoomColor,
                rareRoomColor, championRoomColor, pendingRoomColor, normalDoorColor, glassDoorColor,
                startDoorColor, witherDoorColor, bloodDoorColor, fairyDoorColor, unknownDoorColor,
                unopenedRoomColor, unopenedTextColor, disablePredictions,
                mapInfo, mapInfoIncludeRemaining, mapInfoRemaining, mapInfoDeaths, mapInfoHideInBoss, mapInfoBackground,
            )

            private fun rgb(id: String, name: String, red: Int, green: Int, blue: Int): ColorSetting =
                ColorSetting(id, name, red, green, blue)

            private fun rgba(
                id: String,
                name: String,
                red: Int,
                green: Int,
                blue: Int,
                alpha: Int,
            ): ColorSetting = ColorSetting(id, name, red, green, blue, alpha)
        }
    }

    @JvmName("roomLabel")
    internal fun roomLabel(
        cell: DungeonRoomOverlayGeometry.Cell?,
        room: DungeonRoomOverlayGeometry.Room?,
    ): String {
        if (cell == null) return ""
        if (isYellowRoom(cell, room)) return ""
        var name = visibleRoomName(cell, room)
        if (cell.type() == DungeonMapGeometry.RoomType.FAIRY ||
            cell.type() == DungeonMapGeometry.RoomType.ENTRANCE ||
            cell.type() == DungeonMapGeometry.RoomType.BLOOD) return ""
        val puzzleRoom = isPuzzleRoom(cell, room)
        if (puzzleRoom && settings.roomText.value() == "Room Secrets") return name
        var maxSecrets = room?.maxSecrets() ?: 0
        val foundSecrets = room?.foundSecrets() ?: -1
        val showCount = shouldShowSecretCount(
            cell, room, settings.showRoomSecrets.value(), settings.skipOneSecretRoom.value(), inBossPhase(),
        )
        if (!showCount && settings.roomText.value() == "Room Secrets") return ""
        val unopened = room != null &&
            room.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED && showCount
        if (!showCount) maxSecrets = 0
        if (name.isEmpty() && (room == null || room.name() == "Unknown")) name = "?"
        return DungeonRoomMapLabel.build(name, foundSecrets, maxSecrets, settings.roomText.value(), unopened)
    }
}

