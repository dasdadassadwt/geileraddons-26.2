package geiler.addons.client.module.impl

import geiler.addons.client.render.TracerGeometry
import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.BloodDoorTraceRules
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonClass
import geiler.addons.client.dungeon.DungeonDoorBlockOverlayController
import geiler.addons.client.dungeon.DungeonDoorTracker
import geiler.addons.client.dungeon.DungeonGridRules
import geiler.addons.client.dungeon.DungeonKeyRules
import geiler.addons.client.dungeon.helpers.DungeonMapCoreScanner
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.presentation.PlayerTabNameSource
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.JavaStringSemantics
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.util.HashSet
import java.util.Locale
import java.util.Objects
import java.util.regex.Matcher
import java.util.regex.Pattern
import kotlin.jvm.JvmRecord
import kotlin.math.roundToInt

/** Boxes detected dungeon doorways and traces the next known Wither door or Blood entrance. */
class BoxDoorsModule private constructor(settings: Settings) : Module(
    "Box Doors", "Highlight dungeon doorways and trace the next known Wither door.", Category.F7,
    settings.normal, settings.normalFill, settings.normalOutline, settings.normalFillColor,
    settings.normalOutlineColor, settings.normalThroughWalls,
    settings.glass, settings.glassFill, settings.glassOutline, settings.glassFillColor,
    settings.glassOutlineColor, settings.glassThroughWalls,
    settings.start, settings.startFill, settings.startOutline, settings.startFillColor,
    settings.startOutlineColor, settings.startThroughWalls,
    settings.wither, settings.witherFill, settings.witherOutline, settings.witherFillColor,
    settings.witherOutlineColor, settings.witherKeyFillColor, settings.witherKeyOutlineColor,
    settings.witherThroughWalls, settings.blood, settings.bloodFill, settings.bloodOutline,
    settings.bloodFillColor, settings.bloodOutlineColor, settings.bloodKeyFillColor,
    settings.bloodKeyOutlineColor, settings.bloodThroughWalls, settings.visibleWitherDoors,
    settings.tracer, settings.traceBloodDoor, settings.tracerColor, settings.tracerWidth,
    settings.tracerThroughWalls, settings.bloodRushClassFilter, settings.bloodRushTank,
    settings.bloodRushHealer, settings.bloodRushMage, settings.bloodRushBerserk,
    settings.bloodRushArcher, settings.range, settings.debug,
) {
    private val settings = settings
    private var observedWitherKeys = 0
    private var observedBloodKey = false
    private var keyOwnership = DungeonKeyRules.KeyOwnership.NONE
    private var keyStateInDungeon = false
    private var keyStateFloor: String? = null
    private var keyStateLevel: ClientLevel? = null
    private var currentCell = -1
    private var route = BoxDoorsRouteRules.Route(emptyList(), -1, false)
    private var routeTarget: BoxDoorsRouteRules.Target? = null
    private var pendingDoors: List<DungeonDoorTracker.Door> = emptyList()
    private var fairyEntry: DungeonDoorTracker.Door? = null
    private var roomOf = BoxDoorsRouteRules.roomIds(emptyMap())
    private var fairyCells: List<Int> = emptyList()
    private var fairyVisited = false
    private var bloodOpened = false
    private var namedTiles = 0
    private var startRoom = -1
    private var doorStates: Map<DungeonDoorTracker.Door, BloodDoorTraceRules.DoorPresence> = emptyMap()
    private val openedDoors = HashSet<DungeonDoorTracker.DoorIdentity>()
    private var lastAutomaticTraceDiagnostic = ""
    private var lastAutomaticTraceDiagnosticTick = Long.MIN_VALUE
    private var lastAutomaticTraceDiagnosticLevel: ClientLevel? = null
    private var suppressedAutomaticTraceDiagnostics = 0L
    /** Formatted only when an automatic diagnostic is written (every 20+ ticks), not on every rendered frame (S22-12). */
    private var lastRenderTraceOutcome: () -> String = { "not-rendered" }
    private var bloodRushClassDecision = BloodRushClassDecision(null, "not-sampled", "filter-off", true)

    init {
        // Normal, Glass, and Start settings stay in the flat config list for existing profiles,
        // but the visible Box Doors highlights now cover only Wither and Blood doors.
        group(
            SettingGroup("Door Highlights").containing(
                SettingGroup.switched("Wither doors", settings.wither,
                    settings.witherFill, settings.witherFillColor, settings.witherKeyFillColor,
                    settings.witherOutline, settings.witherOutlineColor, settings.witherKeyOutlineColor,
                    settings.witherThroughWalls),
                SettingGroup.switched("Blood doors", settings.blood,
                    settings.bloodFill, settings.bloodFillColor, settings.bloodKeyFillColor,
                    settings.bloodOutline, settings.bloodOutlineColor, settings.bloodKeyOutlineColor,
                    settings.bloodThroughWalls),
            ),
            SettingGroup("Routes & Tracers", settings.tracer, settings.traceBloodDoor,
                settings.visibleWitherDoors, settings.tracerColor, settings.tracerWidth,
                settings.tracerThroughWalls),
            SettingGroup("Blood Rush Classes", settings.bloodRushClassFilter,
                settings.bloodRushTank, settings.bloodRushHealer, settings.bloodRushMage,
                settings.bloodRushBerserk, settings.bloodRushArcher),
            SettingGroup("General", settings.range),
            SettingGroup("Diagnostics", settings.debug),
        )
    }

    override fun isSettingVisible(setting: Setting): Boolean {
        if (setting === settings.witherFillColor) return settings.wither.value() && settings.witherFill.value()
        if (setting === settings.witherOutlineColor) return settings.wither.value() && settings.witherOutline.value()
        if (setting === settings.witherKeyFillColor) return settings.wither.value() && settings.witherFill.value()
        if (setting === settings.witherKeyOutlineColor) return settings.wither.value() && settings.witherOutline.value()
        if (setting === settings.bloodFillColor) return settings.blood.value() && settings.bloodFill.value()
        if (setting === settings.bloodOutlineColor) return settings.blood.value() && settings.bloodOutline.value()
        if (setting === settings.bloodKeyFillColor) return settings.blood.value() && settings.bloodFill.value()
        if (setting === settings.bloodKeyOutlineColor) return settings.blood.value() && settings.bloodOutline.value()
        if (setting === settings.bloodRushTank || setting === settings.bloodRushHealer ||
            setting === settings.bloodRushMage || setting === settings.bloodRushBerserk ||
            setting === settings.bloodRushArcher
        ) return settings.bloodRushClassFilter.value()
        if (setting === settings.tracerColor || setting === settings.tracerWidth ||
            setting === settings.tracerThroughWalls
        ) return settings.tracer.value() || settings.traceBloodDoor.value()
        return true
    }

    override fun isActive(): Boolean = isEnabled() && DungeonContextTracker.inDungeon()

    override fun inactiveReason(): String? =
        if (isEnabled() && !DungeonContextTracker.inDungeon()) "Waiting for a dungeon" else null

    fun tick() = tick(true)

    /** Lets the client bootstrap own the shared door scan when other dungeon consumers need it. */
    fun tick(updateDoorTracker: Boolean) {
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), isEnabled() || settings.debug.value())
        val client = Minecraft.getInstance()
        val inDungeon = DungeonContextTracker.inDungeon()
        val floor = DungeonContextTracker.currentFloor()?.displayName()
        if (!inDungeon || !isEnabled() || client.level == null || client.player == null) {
            resetKeyState()
            lastRenderTraceOutcome = { "not-active" }
        } else if (!keyStateInDungeon || client.level !== keyStateLevel || !Objects.equals(floor, keyStateFloor)) {
            resetKeyState()
            keyStateInDungeon = true
            keyStateFloor = floor
            keyStateLevel = client.level
        }
        if (inDungeon && isEnabled() && client.level != null && client.player != null) {
            val inventoryKeys = scanKeyOwnership(client)
            keyOwnership = DungeonKeyRules.combineOwnership(observedWitherKeys > 0, observedBloodKey,
                inventoryKeys.wither, inventoryKeys.blood)
        }
        if (updateDoorTracker) DungeonDoorTracker.tick(if (isEnabled()) client else null)
        updateRoute(client, inDungeon && isEnabled())
        bloodRushClassDecision = resolveBloodRushClass(client)
        reportAutomaticTraceDiagnostics(client)
    }

    private fun updateRoute(client: Minecraft, enabled: Boolean) {
        val level = client.level
        val player = client.player
        if (!enabled || level == null || player == null) {
            routeTarget = null
            pendingDoors = emptyList()
            return
        }
        // Room names come from the world scan, so Dungeon Map does not have to be on.
        val scanner = DungeonMapCoreScanner.SHARED
        scanner.tick(client)
        val rooms = scanner.snapshot().mapNotNull { (tile, core) -> core.data?.let { tile to it } }.toMap()
        namedTiles = rooms.size
        roomOf = BoxDoorsRouteRules.roomIds(rooms.mapValues { it.value.name })
        fairyCells = rooms.filterValues { it.type == "FAIRY" }.keys.sorted()
        val bloodCell = rooms.entries.firstOrNull { it.value.type == "BLOOD" }?.key ?: -1
        val position = player.blockPosition()
        // Between two tiles there is no cell: keep the last one.
        DungeonGridRules.cellAt(position.x, position.z)?.let { currentCell = it.componentZ * 6 + it.componentX }
        if (currentCell in fairyCells) fairyVisited = true
        val doors = DungeonDoorTracker.doors()
        val (keyDoors, doorways) = doors.partition {
            it.type() == DungeonDoorTracker.Type.WITHER || it.type() == DungeonDoorTracker.Type.BLOOD
        }
        doorStates = keyDoors.associateWith { doorPresence(level, it) }
        for ((door, presence) in doorStates) BoxDoorsRouteRules.updateOpened(openedDoors, door.identity(), presence)
        val entranceCell = rooms.entries.firstOrNull { it.value.type == "ENTRANCE" }?.key ?: -1
        val startDoor = doors.firstOrNull { it.type() == DungeonDoorTracker.Type.START }
        startRoom = when (entranceCell) {
            startDoor?.firstCell() -> startDoor.secondCell()
            startDoor?.secondCell() -> startDoor.firstCell()
            else -> -1
        }
        val fairyCell = fairyCells.firstOrNull() ?: -1
        route = BoxDoorsRouteRules.order(keyDoors, roomOf, fairyCell, bloodCell, startRoom)
        val opened = keyDoors.filterTo(HashSet()) { it.identity() in openedDoors }
        fairyEntry = BoxDoorsRouteRules.fairyEntry(route, doorways, roomOf, fairyCell, startRoom, fairyVisited, opened)
        pendingDoors = if (bloodOpened) emptyList() else BoxDoorsRouteRules.pending(route, opened, fairyEntry)
        routeTarget = if (bloodOpened) null else
            BoxDoorsRouteRules.target(route, roomOf, currentCell, fairyCell, fairyVisited, pendingDoors)
    }

    private fun resolveBloodRushClass(client: Minecraft?): BloodRushClassDecision {
        var playerClass: DungeonClass? = null
        val resolution: String
        if (client?.player?.connection == null) {
            resolution = "player-unavailable"
        } else {
            val player = client.player!!
            val playerInfo = player.connection.getPlayerInfo(player.uuid)
            if (playerInfo == null) {
                resolution = "tab-row-missing"
            } else {
                val tabClass = parseBloodRushClassFromTabLine(PlayerTabNameSource.rawLine(playerInfo))
                playerClass = tabClass.playerClass
                resolution = tabClass.resolution ?: "tab-row-unrecognized"
            }
        }
        val filterEnabled = settings.bloodRushClassFilter.value()
        if (!filterEnabled) return BloodRushClassDecision(playerClass, resolution, "filter-off", true)
        if (playerClass == null) return BloodRushClassDecision(null, resolution, "blocked-class-unresolved", false)
        val selected = when (playerClass) {
            DungeonClass.TANK -> settings.bloodRushTank.value()
            DungeonClass.HEALER -> settings.bloodRushHealer.value()
            DungeonClass.MAGE -> settings.bloodRushMage.value()
            DungeonClass.BERSERK -> settings.bloodRushBerserk.value()
            DungeonClass.ARCHER -> settings.bloodRushArcher.value()
        }
        val allowed = bloodRushClassAllowsVisuals(filterEnabled, playerClass, selected)
        return BloodRushClassDecision(playerClass, resolution,
            if (allowed) "allowed-class-selected" else "blocked-class-unchecked", allowed)
    }

    /** Local-player pickup/open events are a fallback when the inventory item name is hidden. */
    fun onChatMessage(line: String?) {
        if (!DungeonContextTracker.inDungeon() || line == null) return
        val message = JavaStringSemantics.trim(geiler.addons.client.tree.ChatText.plain(line))
        val client = Minecraft.getInstance()
        val localName = client.player?.name?.string ?: ""
        when {
            DungeonKeyRules.isPickupForPlayer(message, localName, DungeonDoorTracker.Type.WITHER) -> observedWitherKeys++
            DungeonKeyRules.isPickupForPlayer(message, localName, DungeonDoorTracker.Type.BLOOD) -> observedBloodKey = true
            DungeonKeyRules.isDoorOpenedByPlayer(message, localName, DungeonDoorTracker.Type.WITHER) ->
                observedWitherKeys = maxOf(0, observedWitherKeys - 1)
            message.equals("The BLOOD DOOR has been opened!", ignoreCase = true) -> {
                observedBloodKey = false
                bloodOpened = true
            }
        }
    }

    private fun resetKeyState() {
        observedWitherKeys = 0
        observedBloodKey = false
        keyOwnership = DungeonKeyRules.KeyOwnership.NONE
        keyStateInDungeon = false
        keyStateFloor = null
        keyStateLevel = null
        currentCell = -1
        route = BoxDoorsRouteRules.Route(emptyList(), -1, false)
        routeTarget = null
        pendingDoors = emptyList()
        fairyEntry = null
        fairyCells = emptyList()
        fairyVisited = false
        bloodOpened = false
        namedTiles = 0
        startRoom = -1
        doorStates = emptyMap()
        openedDoors.clear()
    }

    fun render(context: LevelRenderContext) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        if (client.level == null) return
        bloodRushClassDecision = resolveBloodRushClass(client)
        val classVisualsAllowed = bloodRushClassDecision.allowsVisuals
        val camera = client.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        val range = settings.range.value().roundToInt()
        val hasBloodKey = keyOwnership.blood
        val (bloodDoors, witherDoors) = pendingDoors.partition { it.type() == DungeonDoorTracker.Type.BLOOD }
        var drew = false
        var bloodBoxes = 0
        var witherBoxes = 0
        var classFilteredBoxes = 0
        for (door in witherDoors.take(settings.visibleWitherDoors.value().roundToInt()) + bloodDoors) {
            val blood = door.type() == DungeonDoorTracker.Type.BLOOD
            if (!blood && !settings.wither.value()) continue
            if (blood && !settings.blood.value()) continue
            if (player.distanceToSqr(door.centerX(), door.centerY(), door.centerZ()) > range.toDouble() * range) continue
            val fill = if (blood) settings.bloodFill.value() else settings.witherFill.value()
            val outline = if (blood) settings.bloodOutline.value() else settings.witherOutline.value()
            if (!fill && !outline) continue
            if (!classVisualsAllowed) {
                classFilteredBoxes++
                continue
            }
            // The Fairy entry is already open, so it needs no key.
            val hasWitherKey = keyOwnership.wither || door == fairyEntry
            val fillColor = if (!fill) 0 else if (blood) {
                if (hasBloodKey) settings.bloodKeyFillColor.argb() else settings.bloodFillColor.argb()
            } else if (hasWitherKey) settings.witherKeyFillColor.argb() else settings.witherFillColor.argb()
            val outlineColor = if (!outline) 0 else if (blood) {
                if (hasBloodKey) settings.bloodKeyOutlineColor.argb() else settings.bloodOutlineColor.argb()
            } else if (hasWitherKey) settings.witherKeyOutlineColor.argb() else settings.witherOutlineColor.argb()
            val throughWalls = if (blood) settings.bloodThroughWalls.value() else settings.witherThroughWalls.value()
            EspRenderer.renderBox(pose, buffers, door.x() - camera.x, door.y() - camera.y,
                door.z() - camera.z, door.width().toDouble(), door.height().toDouble(), door.depth().toDouble(),
                fillColor, outlineColor, 1.5f, !throughWalls)
            if (blood) bloodBoxes++ else witherBoxes++
            drew = true
        }
        val target = routeTarget
        val targetDoor = target?.door
        var outcome = "no-target"
        if (target != null) {
            val wanted = if (targetDoor?.type() == DungeonDoorTracker.Type.BLOOD) settings.traceBloodDoor.value()
                else settings.tracer.value()
            val end = if (targetDoor == null) BoxDoorsRouteRules.fairyCenter(fairyCells) else
                Vec3(targetDoor.centerX(), targetDoor.centerY(), targetDoor.centerZ())
            outcome = when {
                !wanted -> "disabled"
                !classVisualsAllowed -> "class-filtered"
                end == null -> "fairy-tiles-unknown"
                else -> {
                    renderTracer(client, pose, buffers, camera, end)
                    drew = true
                    "line-submitted"
                }
            }
        }
        lastRenderTraceOutcome = { "boxes(wither=$witherBoxes,blood=$bloodBoxes,classFiltered=$classFilteredBoxes)" +
            "; tracer=$outcome" }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    private fun reportAutomaticTraceDiagnostics(client: Minecraft?) {
        if (!isEnabled()) return
        val level = client?.level
        val tick = client?.level?.gameTime ?: 0L
        val doors = DungeonDoorTracker.doors()
        val witherDoors = doors.count { it.type() == DungeonDoorTracker.Type.WITHER }
        val bloodDoors = doors.count { it.type() == DungeonDoorTracker.Type.BLOOD }
        val state = "enabled=true, inDungeon=${DungeonContextTracker.inDungeon()}" +
            ", level=${client?.level != null}, doors(wither=$witherDoors,blood=$bloodDoors)" +
            ", bloodRushClass=${bloodRushClassDecision.playerClass?.name?.lowercase(Locale.ROOT) ?: "unknown"}" +
            "/${bloodRushClassDecision.resolution}" +
            ", classFilter(enabled=${settings.bloodRushClassFilter.value()},decision=${bloodRushClassDecision.decision})" +
            ", sharedRecords=${sharedKeyDoorSummary(doors)}" +
            ", highlights(wither=${settings.wither.value()},blood=${settings.blood.value()},range=${settings.range.value().roundToInt()})" +
            ", keys(wither=${keyOwnership.wither},blood=${keyOwnership.blood})" +
            ", route(ordered=${route.ordered},fairyAt=${route.fairyAt},doors=${route.doors.map(::doorId)})" +
            ", rooms(named=$namedTiles,fairy=$fairyCells,fairyVisited=$fairyVisited,start=$startRoom,current=$currentCell)" +
            ", states=${doorStates.map { (door, presence) -> "${door.firstCell()}-${door.secondCell()}:$presence" }}" +
            ", opened=${openedDoors.map { "${it.firstCell}-${it.secondCell}" }},bloodOpened=$bloodOpened" +
            ", fairyEntry=${doorId(fairyEntry)}, pending=${pendingDoors.map(::doorId)}" +
            ", target=${routeTarget?.let { it.door?.let(::doorId) ?: "fairy-room" } ?: "none"}" +
            ", ${lastRenderTraceOutcome()}"
        val levelChanged = level !== lastAutomaticTraceDiagnosticLevel ||
            (lastAutomaticTraceDiagnosticTick != Long.MIN_VALUE && tick < lastAutomaticTraceDiagnosticTick)
        val elapsed = if (lastAutomaticTraceDiagnosticTick == Long.MIN_VALUE || levelChanged) Long.MAX_VALUE
            else tick - lastAutomaticTraceDiagnosticTick
        val changed = state != lastAutomaticTraceDiagnostic
        if (elapsed < 20) {
            if (changed) suppressedAutomaticTraceDiagnostics++
            return
        }
        if (!changed && !levelChanged && elapsed < 100) return
        GeilerAddonsLog.write(Category.F7, name(), tick,
            "AUTO door decisions: $state, suppressedChanges=$suppressedAutomaticTraceDiagnostics")
        lastAutomaticTraceDiagnostic = state
        lastAutomaticTraceDiagnosticTick = tick
        lastAutomaticTraceDiagnosticLevel = level
        suppressedAutomaticTraceDiagnostics = 0
    }

    private class Settings {
        val normal = BooleanSetting("Show Normal Doors", true)
        val normalFill = BooleanSetting("Normal Door Fill", true)
        val normalOutline = BooleanSetting("Normal Door Outline", true)
        val normalFillColor = ColorSetting("Normal Door Fill Color", 69, 217, 255, 42)
        val normalOutlineColor = ColorSetting("Normal Door Outline Color", 69, 217, 255, 255)
        val normalThroughWalls = BooleanSetting("Normal Doors Through Walls", "Draw Through Walls", true)
        val glass = BooleanSetting("Show Glass Doors", true)
        val glassFill = BooleanSetting("Glass Door Fill", true)
        val glassOutline = BooleanSetting("Glass Door Outline", true)
        val glassFillColor = ColorSetting("Glass Door Fill Color", 90, 213, 255, 48)
        val glassOutlineColor = ColorSetting("Glass Door Outline Color", 90, 213, 255, 255)
        val glassThroughWalls = BooleanSetting("Glass Doors Through Walls", "Draw Through Walls", true)
        val start = BooleanSetting("Show Start Door", true)
        val startFill = BooleanSetting("Start Door Fill", true)
        val startOutline = BooleanSetting("Start Door Outline", true)
        val startFillColor = ColorSetting("Start Door Fill Color", 255, 225, 94, 48)
        val startOutlineColor = ColorSetting("Start Door Outline Color", 255, 225, 94, 255)
        val startThroughWalls = BooleanSetting("Start Door Through Walls", "Draw Through Walls", true)
        val wither = BooleanSetting("Show Wither Doors", true)
        val witherFill = BooleanSetting("Wither Door Fill", true)
        val witherOutline = BooleanSetting("Wither Door Outline", true)
        val witherFillColor = ColorSetting("Wither Door Fill Color", 255, 107, 107, 72)
        val witherOutlineColor = ColorSetting("Wither Door Outline Color", 255, 107, 107, 255)
        val witherKeyFillColor = ColorSetting("Wither Door Fill Color · Key", 0, 220, 88, 72)
        val witherKeyOutlineColor = ColorSetting("Wither Door Outline Color · Key", 0, 255, 110, 255)
        val witherThroughWalls = BooleanSetting("Wither Doors Through Walls", "Draw Through Walls", true)
        val blood = BooleanSetting("Show Blood Doors", true)
        val bloodFill = BooleanSetting("Blood Door Fill", true)
        val bloodOutline = BooleanSetting("Blood Door Outline", true)
        val bloodFillColor = ColorSetting("Blood Door Fill Color", 255, 55, 60, 72)
        val bloodOutlineColor = ColorSetting("Blood Door Outline Color", 255, 55, 60, 255)
        val bloodKeyFillColor = ColorSetting("Blood Door Fill Color · Key", 0, 220, 88, 72)
        val bloodKeyOutlineColor = ColorSetting("Blood Door Outline Color · Key", 0, 255, 110, 255)
        val bloodThroughWalls = BooleanSetting("Blood Doors Through Walls", "Draw Through Walls", true)
        val visibleWitherDoors = NumberSetting("Wither Doors Ahead", 1f, 6f, 2f, true)
        val tracer = BooleanSetting("Trace Next Wither Door", true)
        val traceBloodDoor = BooleanSetting("Trace Blood Door", true)
        val bloodRushClassFilter = BooleanSetting("Filter by Blood Rush Class", false)
        val bloodRushTank = BooleanSetting("Tank", true)
        val bloodRushHealer = BooleanSetting("Healer", true)
        val bloodRushMage = BooleanSetting("Mage", true)
        val bloodRushBerserk = BooleanSetting("Berserk", true)
        val bloodRushArcher = BooleanSetting("Archer", true)
        val tracerColor = ColorSetting("Wither Door Tracer Color", 12, 0, 0, 220)
        val tracerWidth = NumberSetting("Wither Door Tracer Width", 0.5f, 5.0f, 3.0441177f)
        val tracerThroughWalls = BooleanSetting("Door Tracers Through Walls", "Draw Through Walls", true)
        val range = NumberSetting("Door Render Range", 16f, 256f, 192f, true)
        val debug = BooleanSetting("Debug Door Tracing", false)
    }

    @JvmRecord
    data class BloodRushTabClassResolution(
        val playerClass: DungeonClass?,
        val resolution: String?,
    ) {
        override fun toString(): String =
            "BloodRushTabClassResolution[playerClass=$playerClass, resolution=$resolution]"
    }

    private data class BloodRushClassDecision(
        val playerClass: DungeonClass?, val resolution: String, val decision: String, val allowsVisuals: Boolean,
    )

    companion object {
        private val BLOOD_RUSH_CLASS_SUFFIX: Pattern = Pattern.compile("\\(([^()]*)\\)\\s*$")
        private val WHITESPACE_RUN: Pattern = Pattern.compile("\\s+")

        @JvmField
        val INSTANCE = BoxDoorsModule(Settings())

        @JvmStatic
        fun parseBloodRushClassFromTabLine(rawLine: String?): BloodRushTabClassResolution {
            if (rawLine == null || JavaStringSemantics.isBlank(rawLine))
                return BloodRushTabClassResolution(null, "tab-row-unrecognized")
            val suffix: Matcher = BLOOD_RUSH_CLASS_SUFFIX.matcher(JavaStringSemantics.strip(rawLine))
            if (!suffix.find()) return BloodRushTabClassResolution(null, "tab-row-unrecognized")
            val classAndLevel = JavaStringSemantics.strip(suffix.group(1))
            if (classAndLevel.isEmpty()) return BloodRushTabClassResolution(null, "tab-class-unrecognized")
            val className = WHITESPACE_RUN.split(classAndLevel, 2)[0]
            if (className.equals("DEAD", ignoreCase = true))
                return BloodRushTabClassResolution(null, "resolved-dead-row")
            val playerClass = DungeonClass.parse(className)
            return BloodRushTabClassResolution(playerClass,
                if (playerClass == null) "tab-class-unrecognized" else "resolved")
        }

        @JvmStatic
        fun bloodRushClassAllowsVisuals(filterEnabled: Boolean, playerClass: DungeonClass?, classSelected: Boolean): Boolean =
            !filterEnabled || (playerClass != null && classSelected)

        private fun renderTracer(
            client: Minecraft, pose: PoseStack, buffers: WorldRenderBuffer.BufferSource, camera: Vec3, target: Vec3,
        ) {
            val settings = INSTANCE.settings
            val endpoints = TracerGeometry.endpoints(camera, client.gameRenderer.mainCamera().forwardVector(),
                target, 0.5)
            EspRenderer.renderLine(pose, buffers,
                endpoints.start.x, endpoints.start.y, endpoints.start.z,
                endpoints.end.x, endpoints.end.y, endpoints.end.z,
                settings.tracerColor.argb(), settings.tracerWidth.value(),
                !settings.tracerThroughWalls.value())
        }

        private fun doorId(door: DungeonDoorTracker.Door?): String = if (door == null) "none" else
            "${door.type()}[${door.firstCell()}-${door.secondCell()}@${door.x()},${door.y()},${door.z()}]"

        private fun doorPresence(
            level: ClientLevel?, target: DungeonDoorTracker.Door?,
        ): BloodDoorTraceRules.DoorPresence {
            if (level == null || target == null) return BloodDoorTraceRules.DoorPresence.UNKNOWN
            if (target.type() == DungeonDoorTracker.Type.BLOOD || target.type() == DungeonDoorTracker.Type.WITHER) {
                return BloodDoorTraceRules.doorPresence(target, target.type(), { ClientChunks.isLoaded(level, it) }) { position ->
                    BoxDoorsHighlightRules.isDoorSourceState(target.type(),
                        DungeonDoorBlockOverlayController.authoritativeState(level, position))
                }
            }
            return BloodDoorTraceRules.DoorPresence.UNKNOWN
        }

        private fun scanKeyOwnership(client: Minecraft?): DungeonKeyRules.KeyOwnership {
            val player = client?.player ?: return DungeonKeyRules.KeyOwnership.NONE
            var wither = false
            var blood = false
            for (slot in 0 until player.inventory.containerSize) {
                val stack = player.inventory.getItem(slot)
                if (stack.isEmpty) continue
                val displayName = geiler.addons.client.utility.SkyblockItems.realName(stack)
                if (!wither) wither = DungeonKeyRules.isMatchingKey(displayName, DungeonDoorTracker.Type.WITHER)
                if (!blood) blood = DungeonKeyRules.isMatchingKey(displayName, DungeonDoorTracker.Type.BLOOD)
                if (wither && blood) break
            }
            if (!wither || !blood) {
                val carried = player.containerMenu.carried
                if (!carried.isEmpty) {
                    val displayName = geiler.addons.client.utility.SkyblockItems.realName(carried)
                    if (!wither) wither = DungeonKeyRules.isMatchingKey(displayName, DungeonDoorTracker.Type.WITHER)
                    if (!blood) blood = DungeonKeyRules.isMatchingKey(displayName, DungeonDoorTracker.Type.BLOOD)
                }
            }
            return DungeonKeyRules.KeyOwnership(wither, blood)
        }

        /** Small stable preview of shared W/B records; full source coordinates are logged by Glass Doors. */
        private fun sharedKeyDoorSummary(doors: List<DungeonDoorTracker.Door>): String {
            val keyDoors = doors.filter {
                it.type() == DungeonDoorTracker.Type.WITHER || it.type() == DungeonDoorTracker.Type.BLOOD
            }.sortedWith(compareBy<DungeonDoorTracker.Door> { it.type()?.name.orEmpty() }
                .thenBy { it.firstCell() }.thenBy { it.secondCell() })
            val preview = keyDoors.take(8).map { door ->
                "${door.type()}:${door.identity()}@${door.x()},${door.y()},${door.z()}" +
                    " sources=${door.sourcePositions().map(BlockPos::toShortString)}"
            }
            return "count=${keyDoors.size},preview=$preview" +
                if (keyDoors.size > preview.size) ",additional=${keyDoors.size - preview.size}" else ""
        }
    }
}
