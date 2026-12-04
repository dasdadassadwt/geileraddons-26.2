package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonWaypointCatalog
import geiler.addons.client.dungeon.secretroutes.SecretRouteCatalog
import geiler.addons.client.dungeon.secretroutes.SecretRouteDataSync
import geiler.addons.client.dungeon.secretroutes.SecretRoutePersonalBestStore
import geiler.addons.client.dungeon.secretroutes.SecretRoutePreferencesStore
import geiler.addons.client.dungeon.secretroutes.SecretRouteRecorder
import geiler.addons.client.dungeon.secretroutes.SecretRouteRenderer
import geiler.addons.client.dungeon.secretroutes.SecretRouteSession
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ClientKeyMappingRegistrar
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.KeyMappingMirror
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState

/**
 * Step-by-step dungeon secret routes (FlameOfWar, 3ppopka, custom local packs, F7/M7 boss predev),
 * etherwarp aim assist, locked-chest lever lookup, personal bests/splits, color profiles, and route recording.
 */
class SecretRoutesModule private constructor(
    spec: ModuleSettingsSpec.Spec,
    private val keys: Keybinds,
    actions: Actions,
) : Module(
    "Secret Routes",
    "Dungeon secret routes, F7/M7 predev paths, etherwarp aim assist, PBs, color profiles, and route recording.",
    Category.F7,
    false,
    *allSettings(spec, keys, actions),
) {
    private class Keybinds {
        val nextSecretMapping: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.secret_routes.next_secret", InputConstants.Type.KEYSYM, InputConstants.KEY_N, KeyMapping.Category.GAMEPLAY),
        )
        val prevSecretMapping: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.secret_routes.prev_secret", InputConstants.Type.KEYSYM, InputConstants.KEY_B, KeyMapping.Category.GAMEPLAY),
        )
        val cycleRouteMapping: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.secret_routes.cycle_route", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.value, KeyMapping.Category.GAMEPLAY),
        )
        val toggleMapping: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.secret_routes.toggle", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.value, KeyMapping.Category.GAMEPLAY),
        )

        val nextSecret = KeyMappingMirror(nextSecretMapping, "Next Secret Key")
        val prevSecret = KeyMappingMirror(prevSecretMapping, "Previous Secret Key")
        val cycleRoute = KeyMappingMirror(cycleRouteMapping, "Cycle Route Key")
        val toggle = KeyMappingMirror(toggleMapping, "Toggle Secret Routes Key")

        fun sync() {
            nextSecret.sync()
            prevSecret.sync()
            cycleRoute.sync()
            toggle.sync()
        }
    }

    private class Actions {
        val previewSound = ModuleAction("Preview Secret Sound", "Plays the configured secret completion sound.") {
            INSTANCE.previewSecretSound()
        }
        val toggleCurrentRoom = ModuleAction("Toggle Current Room", "Enable or disable routes in the current dungeon room.") {
            INSTANCE.commandToggleRoom(null)
        }
        val cycleCurrentRoomPack = ModuleAction("Cycle Current Room Pack", "Cycle this room's pack override (Default / FlameOfWar / 3ppopka / Custom).") {
            INSTANCE.cycleCurrentRoomPack()
        }
        val cycleVariant = ModuleAction("Cycle Route Variant", "Switch to the next route variant in the current room.") {
            INSTANCE.commandCycle()
        }
        val saveProfile = ModuleAction("Save Color Profile", "Save current route colors and widths under Color Profile Name.") {
            INSTANCE.saveColorProfile(INSTANCE.colorProfileName.value())
        }
        val loadProfile = ModuleAction("Load Color Profile", "Load route colors and widths from Color Profile Name.") {
            INSTANCE.loadColorProfile(INSTANCE.colorProfileName.value())
        }
        val resetColors = ModuleAction("Reset Default Colors", "Restore Secret Routes colors and widths to defaults.") {
            INSTANCE.resetDefaultColors()
        }
        val toggleRecording = ModuleAction("Start / Stop Recording", "Start recording a route in the current room, or stop and buffer it.") {
            if (INSTANCE.recorder.recording) INSTANCE.stopRecording() else INSTANCE.startRecording()
        }
        val markBat = ModuleAction("Mark Bat Secret", "Record a bat secret above your current position while recording.") {
            INSTANCE.markBatSecret()
        }
        val markExit = ModuleAction("Mark Exit & Stop", "Record an exit waypoint at your position and stop recording.") {
            INSTANCE.markExitAndStop()
        }
        val exportRoutes = ModuleAction("Export Recorded Routes", "Write buffered recorded routes to config/geileraddons/secretroutes/routes/.") {
            INSTANCE.exportRecordedRoutes(null)
        }
        val reloadCustom = ModuleAction("Reload Custom Route", "Reload the configured Custom Route File for the current room.") {
            INSTANCE.commandReload()
        }
    }

    // General
    private val routePack = spec.choice("routePack")
    private val customRouteFile = spec.text("customRouteFile")
    private val wholeRoute = spec.toggle("wholeRoute")
    private val visibleRouteSteps = spec.slider("visibleRouteSteps")
    private val allSteps = spec.toggle("allSteps")
    private val allSecrets = spec.toggle("allSecrets")
    private val renderComplete = spec.toggle("renderComplete")
    private val trackPersonalBests = spec.toggle("trackPersonalBests")
    private val showSecretSplits = spec.toggle("showSecretSplits")
    private val sendChatMessages = spec.toggle("sendChatMessages")
    private val showHud = spec.toggle("showHud")
    private val hudBackground = spec.toggle("background")
    private val hudOnlyWhenRecording = spec.toggle("hudOnlyWhenRecording")

    // F7 / M7 Boss Predev
    private val pdRoutesEnabled = spec.toggle("pdRoutesEnabled")
    private val pdRouteMode = spec.choice("pdRouteMode")
    private val pdHideAfterPhase2 = spec.toggle("pdHideAfterPhase2")

    // Path & Tracers
    private val lineType = spec.choice("lineType")
    private val lineColor = spec.color("lineColor")
    private val lineWidth = spec.slider("lineWidth")
    private val renderThroughWalls = spec.toggle("renderThroughWalls")
    private val particleType = spec.choice("particleType")
    private val particleDensity = spec.slider("particleDensity")
    private val particleTickInterval = spec.slider("particleTickInterval")
    private val filledBoxAlpha = spec.slider("filledBoxAlpha")
    private val playerWaypointLine = spec.toggle("playerWaypointLine")
    private val playerToSecretLineWidth = spec.slider("playerToSecretLineWidth")
    private val playerToSecretLineColor = spec.color("playerToSecretLineColor")
    private val playerToEtherwarp = spec.toggle("playerToEtherwarp")
    private val playerToEtherwarpLineWidth = spec.slider("playerToEtherwarpLineWidth")
    private val useEtherwarpColorForLine = spec.toggle("useEtherwarpColorForLine")
    private val playerToEtherwarpLineColor = spec.color("playerToEtherwarpLineColor")

    // Etherwarp Assist
    private val autoSkipEtherwarps = spec.toggle("autoSkipEtherwarps")
    private val etherwarpDetectionDistance = spec.slider("etherwarpDetectionDistance")
    private val etherwarpAimSound = spec.toggle("etherwarpAimSound")
    private val etherwarpAimSoundType = spec.choice("etherwarpAimSoundType")
    private val etherwarpAimSoundVolume = spec.slider("etherwarpAimSoundVolume")
    private val etherwarpAimSoundPitch = spec.slider("etherwarpAimSoundPitch")
    private val etherwarpAimSoundRearmDelay = spec.slider("etherwarpAimSoundRearmDelay")

    // Secret Sound
    private val customSecretSound = spec.toggle("customSecretSound")
    private val customSecretSoundType = spec.choice("customSecretSoundType")
    private val customSecretSoundId = spec.text("customSecretSoundId")
    private val customSecretSoundVolume = spec.slider("customSecretSoundVolume")
    private val customSecretSoundPitch = spec.slider("customSecretSoundPitch")

    // Waypoint Visuals
    private val renderEtherwarps = spec.toggle("renderEtherwarps")
    private val etherwarpFullBlock = spec.toggle("etherwarpFullBlock")
    private val etherwarpBoxLineWidth = spec.slider("etherwarpBoxLineWidth")
    private val etherwarpColor = spec.color("etherwarpColor")
    private val secondStepEtherwarpColor = spec.color("secondStepEtherwarpColor")

    private val renderMines = spec.toggle("renderMines")
    private val mineFullBlock = spec.toggle("mineFullBlock")
    private val mineBoxLineWidth = spec.slider("mineBoxLineWidth")
    private val mineColor = spec.color("mineColor")
    private val secondStepMineColor = spec.color("secondStepMineColor")

    private val renderInteracts = spec.toggle("renderInteracts")
    private val interactsFullBlock = spec.toggle("interactsFullBlock")
    private val leverBoxLineWidth = spec.slider("leverBoxLineWidth")
    private val interactsColor = spec.color("interactsColor")
    private val secondStepInteractsColor = spec.color("secondStepInteractsColor")

    private val renderSuperboom = spec.toggle("renderSuperboom")
    private val superboomsFullBlock = spec.toggle("superboomsFullBlock")
    private val superboomBoxLineWidth = spec.slider("superboomBoxLineWidth")
    private val superboomsColor = spec.color("superboomsColor")
    private val secondStepSuperboomsColor = spec.color("secondStepSuperboomsColor")

    private val renderBonzoStaff = spec.toggle("renderBonzoStaff")
    private val bonzoStaffFullBlock = spec.toggle("bonzoStaffFullBlock")
    private val bonzoStaffBoxLineWidth = spec.slider("bonzoStaffBoxLineWidth")
    private val bonzoStaffColor = spec.color("bonzoStaffColor")
    private val secondStepBonzoStaffColor = spec.color("secondStepBonzoStaffColor")

    private val renderEnderpearls = spec.toggle("renderEnderpearls")
    private val enderpearlFullBlock = spec.toggle("enderpearlFullBlock")
    private val enderpearlBoxLineWidth = spec.slider("enderpearlBoxLineWidth")
    private val enderpearlsColor = spec.color("enderpearlsColor")
    private val secondStepEnderpearlsColor = spec.color("secondStepEnderpearlsColor")
    private val pearlLineWidth = spec.slider("pearlLineWidth")
    private val pearlLineColor = spec.color("pearlLineColor")

    private val renderSecretInteract = spec.toggle("renderSecretInteract")
    private val secretsInteractFullBlock = spec.toggle("secretsInteractFullBlock")
    private val interactBoxLineWidth = spec.slider("interactBoxLineWidth")
    private val secretsInteractColor = spec.color("secretsInteractColor")
    private val secondStepSecretsInteractColor = spec.color("secondStepSecretsInteractColor")

    private val renderSecretsItem = spec.toggle("renderSecretsItem")
    private val secretsItemFullBlock = spec.toggle("secretsItemFullBlock")
    private val itemBoxLineWidth = spec.slider("itemBoxLineWidth")
    private val secretsItemColor = spec.color("secretsItemColor")
    private val secondStepSecretsItemColor = spec.color("secondStepSecretsItemColor")

    private val renderSecretBat = spec.toggle("renderSecretBat")
    private val secretsBatFullBlock = spec.toggle("secretsBatFullBlock")
    private val batBoxLineWidth = spec.slider("batBoxLineWidth")
    private val secretsBatColor = spec.color("secretsBatColor")
    private val secondStepSecretsBatColor = spec.color("secondStepSecretsBatColor")

    // World Labels
    private val startTextToggle = spec.toggle("startTextToggle")
    private val startTextColor = spec.color("startTextColor")
    private val startTextSize = spec.slider("startTextSize")
    private val exitTextToggle = spec.toggle("exitTextToggle")
    private val exitTextColor = spec.color("exitTextColor")
    private val exitTextSize = spec.slider("exitTextSize")
    private val etherwarpsTextToggle = spec.toggle("etherwarpsTextToggle")
    private val etherwarpNumberingToggle = spec.toggle("etherwarpNumberingToggle")
    private val etherwarpsTextColor = spec.color("etherwarpsTextColor")
    private val etherwarpsTextSize = spec.slider("etherwarpsTextSize")
    private val minesTextToggle = spec.toggle("minesTextToggle")
    private val minesNumberingToggle = spec.toggle("minesNumberingToggle")
    private val minesTextColor = spec.color("minesTextColor")
    private val minesTextSize = spec.slider("minesTextSize")
    private val interactsTextToggle = spec.toggle("interactsTextToggle")
    private val interactsNumberingToggle = spec.toggle("interactsNumberingToggle")
    private val interactsTextColor = spec.color("interactsTextColor")
    private val interactsTextSize = spec.slider("interactsTextSize")
    private val superboomsTextToggle = spec.toggle("superboomsTextToggle")
    private val superboomsNumberingToggle = spec.toggle("superboomsNumberingToggle")
    private val superboomsTextColor = spec.color("superboomsTextColor")
    private val superboomsTextSize = spec.slider("superboomsTextSize")
    private val bonzoStaffTextToggle = spec.toggle("bonzoStaffTextToggle")
    private val bonzoStaffNumberingToggle = spec.toggle("bonzoStaffNumberingToggle")
    private val bonzoStaffTextColor = spec.color("bonzoStaffTextColor")
    private val bonzoStaffTextSize = spec.slider("bonzoStaffTextSize")
    private val enderpearlTextToggle = spec.toggle("enderpearlTextToggle")
    private val enderpearlNumberingToggle = spec.toggle("enderpearlNumberingToggle")
    private val enderpearlTextColor = spec.color("enderpearlTextColor")
    private val enderpearlTextSize = spec.slider("enderpearlTextSize")
    private val interactSecretTextToggle = spec.toggle("interactSecretTextToggle")
    private val interactSecretTextColor = spec.color("interactSecretTextColor")
    private val interactSecretTextSize = spec.slider("interactSecretTextSize")
    private val itemSecretTextToggle = spec.toggle("itemSecretTextToggle")
    private val itemSecretTextColor = spec.color("itemSecretTextColor")
    private val itemSecretTextSize = spec.slider("itemSecretTextSize")
    private val batSecretTextToggle = spec.toggle("batSecretTextToggle")
    private val batSecretTextColor = spec.color("batSecretTextColor")
    private val batSecretTextSize = spec.slider("batSecretTextSize")

    // Profile & Recording controls
    private val colorProfileName = spec.text("colorProfileName")
    private val recordingVariantNumber = spec.slider("recordingVariantNumber")
    private val recordingExportFile = spec.text("recordingExportFile")

    val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 384)
    val session = SecretRouteSession(diagnostics::event, ::chat)
    val recorder = SecretRouteRecorder(::chat, diagnostics::event)
    private val renderer = SecretRouteRenderer()

    /** Movable HUD panel registered in Move UI (`HudManager`). */
    val hudPanel = TextLinesPanel(
        panelId = "secret_routes",
        title = "Secret Routes",
        owner = this,
        wanted = {
            showHud.value() && (recorder.recording || (!hudOnlyWhenRecording.value() && DungeonContextTracker.inDungeon()))
        },
        content = ::buildHudLines,
        sample = listOf(
            HudLine("Secret Routes · Altar-6", 0xFF55FFFF.toInt()),
            HudLine("FlameOfWar · Altar-6 (1/2)", GuiTheme.TEXT_PRIMARY),
            HudLine("Step 2/6 · Interact", 0xFF55FF55.toInt()),
            HudLine("PB: 12.450s", 0xFFFFAA00.toInt()),
        ),
        islands = setOf(Island.CATACOMBS),
        background = { hudBackground.value() },
    )

    private val profileSettings: List<Setting> = listOf(
        lineType, lineColor, lineWidth, renderThroughWalls, filledBoxAlpha,
        playerWaypointLine, playerToSecretLineWidth, playerToSecretLineColor,
        playerToEtherwarp, playerToEtherwarpLineWidth, useEtherwarpColorForLine, playerToEtherwarpLineColor,
        renderEtherwarps, etherwarpFullBlock, etherwarpBoxLineWidth, etherwarpColor, secondStepEtherwarpColor,
        renderMines, mineFullBlock, mineBoxLineWidth, mineColor, secondStepMineColor,
        renderInteracts, interactsFullBlock, leverBoxLineWidth, interactsColor, secondStepInteractsColor,
        renderSuperboom, superboomsFullBlock, superboomBoxLineWidth, superboomsColor, secondStepSuperboomsColor,
        renderBonzoStaff, bonzoStaffFullBlock, bonzoStaffBoxLineWidth, bonzoStaffColor, secondStepBonzoStaffColor,
        renderEnderpearls, enderpearlFullBlock, enderpearlBoxLineWidth, enderpearlsColor, secondStepEnderpearlsColor,
        pearlLineWidth, pearlLineColor,
        renderSecretInteract, secretsInteractFullBlock, interactBoxLineWidth, secretsInteractColor, secondStepSecretsInteractColor,
        renderSecretsItem, secretsItemFullBlock, itemBoxLineWidth, secretsItemColor, secondStepSecretsItemColor,
        renderSecretBat, secretsBatFullBlock, batBoxLineWidth, secretsBatColor, secondStepSecretsBatColor,
        startTextColor, exitTextColor, etherwarpsTextColor, minesTextColor, interactsTextColor,
        superboomsTextColor, bonzoStaffTextColor, enderpearlTextColor,
        interactSecretTextColor, itemSecretTextColor, batSecretTextColor,
    )

    init {
        val groups = ArrayList(spec.groups)
        groups.add(
            SettingGroup.folded(
                "Keybinds",
                keys.nextSecret.setting,
                keys.prevSecret.setting,
                keys.cycleRoute.setting,
                keys.toggle.setting,
            ),
        )
        groups.add(
            SettingGroup.folded(
                "Room & Profiles",
                actions.previewSound,
                actions.toggleCurrentRoom,
                actions.cycleCurrentRoomPack,
                actions.cycleVariant,
                colorProfileName,
                actions.saveProfile,
                actions.loadProfile,
                actions.resetColors,
            ),
        )
        groups.add(
            SettingGroup.folded(
                "Route Recording",
                recordingVariantNumber,
                recordingExportFile,
                actions.toggleRecording,
                actions.markBat,
                actions.markExit,
                actions.exportRoutes,
                actions.reloadCustom,
            ),
        )
        group(*groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && DungeonContextTracker.inDungeon()

    override fun inactiveReason(): String? =
        if (isEnabled() && !DungeonContextTracker.inDungeon()) "Waiting for a dungeon" else null

    override fun onEnable() {
        diagnostics.enable("pack=${routePack.value()} predev=${pdRoutesEnabled.value()} line=${lineType.value()} pb=${trackPersonalBests.value()} background=${hudBackground.value()}")
    }

    override fun onDisable() {
        session.reset()
        renderer.clear()
        if (recorder.recording) recorder.cancel()
        diagnostics.disable()
    }

    override fun onDisconnect() {
        session.reset()
        renderer.clear()
        if (recorder.recording) recorder.cancel()
    }

    fun tick(client: Minecraft) {
        keys.sync()
        while (keys.toggleMapping.consumeClick()) {
            toggle()
            if (sendChatMessages.value()) {
                chat(if (isEnabled()) "§a[Secret Routes] Enabled." else "§c[Secret Routes] Disabled.")
            }
        }
        if (!isEnabled()) return

        diagnostics.advance()
        val cfg = currentConfig()
        session.tick(client, cfg)
        recorder.tick(client, session.activeRoom())

        if (session.isPlayerInCurrentRoom()) {
            while (keys.nextSecretMapping.consumeClick()) session.nextSecretManual()
            while (keys.prevSecretMapping.consumeClick()) session.previousSecretManual()
            while (keys.cycleRouteMapping.consumeClick()) {
                if (session.cycleVariant(1)) {
                    if (sendChatMessages.value()) chat("§a[Secret Routes] ${session.variantStatus()}")
                } else if (sendChatMessages.value()) {
                    chat("§e[Secret Routes] No alternative route variants for this room.")
                }
            }
        } else {
            while (keys.nextSecretMapping.consumeClick()) {}
            while (keys.prevSecretMapping.consumeClick()) {}
            while (keys.cycleRouteMapping.consumeClick()) {}
        }

        if (session.shouldRender(cfg)) {
            renderer.tickParticles(client, session, currentRenderStyle())
        }

        diagnostics.statusOnChangeBy(
            minGapTicks = 20L,
            signature = {
                val r = session.activeRoom()
                val sync = SecretRouteDataSync.lastOutcome()
                "inDungeon=${DungeonContextTracker.inDungeon()} floor=${DungeonContextTracker.currentFloor()?.displayName() ?: "none"} " +
                    "room=${r?.srmName ?: "none"} rot=${r?.orientation?.rotation ?: -1} variant=${session.variantStatus()} " +
                    "step=${session.currentStepIndex}/${session.currentSteps().size} allFound=${session.allSecretsFound} " +
                    "rec=${recorder.recording} lever=${session.lockedLeverWorldPos != null} sync=${sync.state.name}"
            },
            state = {
                val r = session.activeRoom()
                val sync = SecretRouteDataSync.lastOutcome()
                "inDungeon=${DungeonContextTracker.inDungeon()} floor=${DungeonContextTracker.currentFloor()?.displayName() ?: "none"} " +
                    "room=${r?.srmName ?: "none"} rot=${r?.orientation?.rotation ?: -1} variant=${session.variantStatus()} " +
                    "step=${session.currentStepIndex}/${session.currentSteps().size} allFound=${session.allSecretsFound} " +
                    "rec=${recorder.recording} sync=${sync.state.name}(r=${sync.localVersion?.routesVersion ?: "-"},w=${sync.localVersion?.waypointsVersion ?: "-"}) " +
                    "boxes=${renderer.lastBoxesDrawn} lines=${renderer.lastLinesDrawn} labels=${renderer.lastLabelsDrawn}"
            },
        )
    }

    fun renderWorld(context: LevelRenderContext) {
        if (!isEnabled()) return
        val cfg = currentConfig()
        if (!session.shouldRender(cfg)) {
            renderer.clear()
            return
        }
        renderer.renderWorld(context, session, currentRenderStyle())
    }

    fun renderLabels(graphics: GuiGraphicsExtractor) {
        if (!isEnabled()) return
        if (!session.shouldRender(currentConfig())) return
        renderer.renderLabels(graphics)
    }

    fun onChatMessage(plainTrimmed: String, overlay: Boolean) {
        if (!isEnabled()) return
        session.onChatMessage(plainTrimmed, overlay, currentConfig())
    }

    fun onBlockInteract(level: ClientLevel, hand: InteractionHand, pos: BlockPos) {
        if (!isEnabled() || hand != InteractionHand.MAIN_HAND) return
        val state = level.getBlockState(pos)
        session.onBlockInteract(pos, state, currentConfig())
        recorder.onBlockInteract(pos, state, session.activeRoom())
    }

    fun onBlockBreak(level: Level, player: Player, pos: BlockPos, state: BlockState) {
        if (!isEnabled()) return
        val local = Minecraft.getInstance().player ?: return
        if (player.uuid != local.uuid) return
        session.onBlockBroken(pos)
        recorder.onBlockBreak(pos, local, session.activeRoom())
    }

    fun onServerBlockUpdate(pos: BlockPos, oldState: BlockState?, newState: BlockState) {
        if (!isEnabled()) return
        if (newState.isAir && oldState != null && !oldState.isAir) {
            session.onBlockBroken(pos)
            val player = Minecraft.getInstance().player
            if (player != null && recorder.recording) recorder.onBlockBreak(pos, player, session.activeRoom())
        } else if (newState.`is`(Blocks.TNT) && recorder.recording) {
            recorder.onTntPlaced(pos, session.activeRoom())
        }
    }

    fun onTakeItemPacket(packet: ClientboundTakeItemEntityPacket) {
        if (!isEnabled()) return
        val client = Minecraft.getInstance()
        session.onTakeItemPacket(packet, client, currentConfig())
        val level = client.level ?: return
        val player = client.player ?: return
        val entity = level.getEntity(packet.itemId) as? net.minecraft.world.entity.item.ItemEntity ?: return
        val collector = level.getEntity(packet.playerId) ?: return
        if (collector.uuid == player.uuid && SecretRouteSession.isDungeonSecretItem(entity.item.hoverName.string)) {
            recorder.onItemSecretPickup(player.blockPosition(), session.activeRoom())
        }
    }

    fun onSoundPacket(soundId: String, x: Double, y: Double, z: Double) {
        if (!isEnabled()) return
        session.onSoundPacket(soundId, x, y, z, currentConfig())
        val player = Minecraft.getInstance().player
        if (player != null) recorder.onSound(soundId, player)
    }

    fun onDataSyncFinished(outcome: SecretRouteDataSync.SyncOutcome, announceChat: Boolean = false) {
        val client = Minecraft.getInstance()
        client.execute {
            diagnostics.event(
                "SYNC state=${outcome.state.name} routes=${outcome.routesUpdated} waypoints=${outcome.waypointsUpdated} " +
                    "rVer=${outcome.localVersion?.routesVersion ?: "-"} wVer=${outcome.localVersion?.waypointsVersion ?: "-"} " +
                    "detail=${outcome.detail}",
            )
            if (outcome.routesUpdated && isEnabled()) {
                session.reloadCurrentRoom(client, currentConfig(), notifyMissing = false)
            }
            if (announceChat) {
                when (outcome.state) {
                    SecretRouteDataSync.SyncState.UP_TO_DATE ->
                        chat("§a[Secret Routes] Routes (v${outcome.localVersion?.routesVersion ?: "?"}) & waypoints (v${outcome.localVersion?.waypointsVersion ?: "?"}) are up to date.")
                    SecretRouteDataSync.SyncState.UPDATED ->
                        chat("§a[Secret Routes] Synced from GitHub: §f${outcome.detail} §7(routes v${outcome.localVersion?.routesVersion ?: "?"}, waypoints v${outcome.localVersion?.waypointsVersion ?: "?"}).")
                    else ->
                        chat("§c[Secret Routes] GitHub sync failed (${outcome.detail}). Keeping local files in config/geileraddons/secretroutes/.")
                }
            }
        }
    }

    // ---- Command & Action Handlers ----

    fun printStatus() {
        val sync = SecretRouteDataSync.lastOutcome()
        val verInfo = "v${sync.localVersion?.routesVersion ?: "-"}/wp:${sync.localVersion?.waypointsVersion ?: "-"}"
        val room = session.activeRoom()
        if (room == null) {
            chat("§b[Secret Routes] Pack: §f${routePack.displayValue()} §7($verInfo) | Not in a detected dungeon room. Use §f/ga routes pack|list|load|sync|reload|room|pb|profile|record")
            return
        }
        val pb = SecretRoutePersonalBestStore.get(room.srmName)
        val pbStr = if (pb >= 0L) SecretRoutePersonalBestStore.formatDuration(pb) else "none"
        chat("§b[Secret Routes] Room: §f${room.srmName} §7(${room.odinName}) | Route: §a${session.variantStatus()} §7| Step §f${session.currentStepIndex + 1}/${session.currentSteps().size} §7| PB: §e$pbStr")
    }

    fun commandNext() {
        if (session.nextSecretManual()) chat("§a[Secret Routes] Step ${session.currentStepIndex + 1}/${session.currentSteps().size}")
        else chat("§e[Secret Routes] Already on the last step (or no active route).")
    }

    fun commandPrev() {
        if (session.previousSecretManual()) chat("§a[Secret Routes] Step ${session.currentStepIndex + 1}/${session.currentSteps().size}")
        else chat("§e[Secret Routes] Already on the first step.")
    }

    fun commandCycle() {
        if (session.cycleVariant(1)) chat("§a[Secret Routes] ${session.variantStatus()}")
        else chat("§e[Secret Routes] No alternative route variants for this room.")
    }

    fun commandReload() {
        SecretRouteCatalog.reloadFromDisk()
        DungeonWaypointCatalog.reloadFromDisk()
        val loaded = session.reloadCurrentRoom(Minecraft.getInstance(), currentConfig(), notifyMissing = true)
        if (loaded) chat("§a[Secret Routes] Reloaded routes from disk: ${session.variantStatus()}")
        else chat("§a[Secret Routes] Reloaded route and waypoint files from §f${SecretRouteCatalog.dataDir()}§a.")
    }

    fun commandSync() {
        val started = SecretRouteDataSync.syncAsync { outcome -> onDataSyncFinished(outcome, announceChat = true) }
        if (started) chat("§b[Secret Routes] Checking GitHub for route and waypoint updates...")
        else chat("§e[Secret Routes] A GitHub sync is already in progress.")
    }

    fun commandSetPack(packName: String) {
        val parsed = SecretRouteCatalog.RoutePack.parse(packName)
        routePack.setValue(parsed.id)
        session.reloadCurrentRoom(Minecraft.getInstance(), currentConfig(), notifyMissing = false)
        chat("§a[Secret Routes] Global route pack set to §f${parsed.label}§a.")
    }

    fun commandListRoutes() {
        val custom = SecretRouteCatalog.listCustomRouteFiles()
        val sync = SecretRouteDataSync.lastOutcome()
        chat("§b[Secret Routes] Config packs (${SecretRouteCatalog.dataDir()}): §fFlameOfWar (fow), 3ppopka §7[routes v${sync.localVersion?.routesVersion ?: "-"}, waypoints v${sync.localVersion?.waypointsVersion ?: "-"}]")
        if (custom.isEmpty()) chat("§7Custom route files (${SecretRouteCatalog.customRoutesDir()}): none")
        else chat("§bCustom files: §f${custom.joinToString(", ")}")
    }

    fun commandLoadCustomFile(fileName: String) {
        val safe = SecretRouteCatalog.safeRouteFile(fileName)
        if (safe == null) {
            chat("§c[Secret Routes] Invalid route filename: $fileName")
            return
        }
        customRouteFile.setValue(safe.fileName.toString())
        routePack.setValue(SecretRouteCatalog.RoutePack.CUSTOM.id)
        val ok = session.reloadCurrentRoom(Minecraft.getInstance(), currentConfig(), notifyMissing = true)
        if (ok) chat("§a[Secret Routes] Loaded custom file §f${safe.fileName}§a (${session.variantStatus()}).")
        else chat("§e[Secret Routes] Set custom route file to §f${safe.fileName}§e.")
    }

    fun commandRoomInfo() {
        val room = session.activeRoom()
        if (room == null) {
            chat("§e[Secret Routes] Not currently in a detected dungeon room.")
            return
        }
        val orient = room.orientation
        val corner = if (orient != null) "(${orient.markerX}, ${orient.markerY}, ${orient.markerZ}) rot=${orient.rotation}" else "absolute (boss)"
        chat("§b[Secret Routes] Room: §f${room.srmName} §7(Odin: ${room.odinName}, shape=${room.shape}) | Corner: §f$corner")
    }

    fun commandToggleRoom(roomArg: String?) {
        val target = resolveRoomArg(roomArg) ?: run {
            chat("§c[Secret Routes] Specify a room name or stand in a detected dungeon room.")
            return
        }
        val enabled = SecretRoutePreferencesStore.toggleRoom(target)
        chat(if (enabled) "§a[Secret Routes] Enabled routes for §f$target§a." else "§c[Secret Routes] Disabled routes for §f$target§c.")
    }

    fun commandSetRoomPack(packArg: String, roomArg: String?) {
        val target = resolveRoomArg(roomArg) ?: run {
            chat("§c[Secret Routes] Specify a room name or stand in a detected dungeon room.")
            return
        }
        val override = SecretRouteCatalog.RoomPackOverride.parse(packArg)
        SecretRoutePreferencesStore.setPackOverride(target, override)
        session.reloadCurrentRoom(Minecraft.getInstance(), currentConfig(), notifyMissing = false)
        chat("§a[Secret Routes] Pack for §f$target§a set to §f${override.label}§a.")
    }

    fun cycleCurrentRoomPack() {
        val target = session.activeRoom()?.srmName ?: run {
            chat("§c[Secret Routes] Stand in a detected dungeon room first.")
            return
        }
        val next = SecretRoutePreferencesStore.cyclePackOverride(target)
        session.reloadCurrentRoom(Minecraft.getInstance(), currentConfig(), notifyMissing = false)
        chat("§a[Secret Routes] Pack for §f$target§a: §f${next.label}§a.")
    }

    fun commandShowPb(roomArg: String?) {
        val target = resolveRoomArg(roomArg)
        if (target == null) {
            val all = SecretRoutePersonalBestStore.all()
            chat("§b[Secret Routes] Stored room PBs: §f${all.size}§b. Use §f/ga routes pb <room>§b or stand in a room.")
            return
        }
        val pb = SecretRoutePersonalBestStore.get(target)
        if (pb < 0L) chat("§e[Secret Routes] No personal best recorded for §f$target§e.")
        else chat("§a[Secret Routes] PB for §f$target§a: §e${SecretRoutePersonalBestStore.formatDuration(pb)}")
    }

    fun commandClearPb(roomArg: String?) {
        val target = resolveRoomArg(roomArg) ?: run {
            chat("§c[Secret Routes] Specify a room name or stand in a detected dungeon room.")
            return
        }
        if (SecretRoutePersonalBestStore.remove(target)) chat("§a[Secret Routes] Cleared PB for §f$target§a.")
        else chat("§e[Secret Routes] No PB existed for §f$target§e.")
    }

    fun previewSecretSound() {
        session.playSecretChime(currentConfig(), bypass = true)
    }

    fun commandListProfiles() {
        val list = SecretRoutePreferencesStore.listColorProfiles()
        if (list.isEmpty()) chat("§7[Secret Routes] No saved color profiles yet.")
        else chat("§b[Secret Routes] Color profiles: §f${list.joinToString(", ")}")
    }

    fun saveColorProfile(name: String?) {
        val values = LinkedHashMap<String, Any>()
        for (setting in profileSettings) {
            when (setting) {
                is ColorSetting -> values[setting.name()] = intArrayOf(setting.red(), setting.green(), setting.blue(), setting.alpha())
                is NumberSetting -> values[setting.name()] = setting.value()
                is BooleanSetting -> values[setting.name()] = setting.value()
                is ChoiceSetting -> values[setting.name()] = setting.value()
                else -> Unit
            }
        }
        if (SecretRoutePreferencesStore.saveColorProfile(name, values)) {
            chat("§a[Secret Routes] Saved color profile §f$name§a.")
        } else {
            chat("§c[Secret Routes] Invalid color profile name: $name")
        }
    }

    fun loadColorProfile(name: String?) {
        val data = SecretRoutePreferencesStore.loadColorProfile(name) ?: run {
            chat("§c[Secret Routes] Color profile not found or invalid: $name")
            return
        }
        for (setting in profileSettings) {
            when (setting) {
                is ColorSetting -> data.colors[setting.name()]?.let { c -> setting.set(c[0], c[1], c[2], c[3]) }
                is NumberSetting -> data.numbers[setting.name()]?.let { v -> setting.setValue(v) }
                is BooleanSetting -> data.toggles[setting.name()]?.let { v -> setting.setValue(v) }
                is ChoiceSetting -> data.choices[setting.name()]?.let { v -> setting.setValue(v) }
                else -> Unit
            }
        }
        chat("§a[Secret Routes] Loaded color profile §f$name§a.")
    }

    fun resetDefaultColors() {
        val fresh = ModuleSettingsSpec.of("Secret Routes")
        val byName = fresh.settings.associateBy { it.name() }
        for (setting in profileSettings) {
            val defaultSetting = byName[setting.name()] ?: continue
            when {
                setting is ColorSetting && defaultSetting is ColorSetting ->
                    setting.set(defaultSetting.red(), defaultSetting.green(), defaultSetting.blue(), defaultSetting.alpha())
                setting is NumberSetting && defaultSetting is NumberSetting -> setting.setValue(defaultSetting.value())
                setting is BooleanSetting && defaultSetting is BooleanSetting -> setting.setValue(defaultSetting.value())
                setting is ChoiceSetting && defaultSetting is ChoiceSetting -> setting.setValue(defaultSetting.value())
            }
        }
        chat("§a[Secret Routes] Restored default colors and widths.")
    }

    fun startRecording() {
        recorder.start(session.activeRoom())
    }

    fun stopRecording() {
        if (!recorder.stop(recordingVariantNumber.intValue())) {
            chat("§e[Secret Routes] Recording is not active.")
        }
    }

    fun cancelRecording() {
        if (!recorder.cancel()) chat("§e[Secret Routes] Recording is not active.")
    }

    fun markBatSecret() {
        val player = Minecraft.getInstance().player ?: return
        if (!recorder.markBat(player, session.activeRoom())) {
            chat("§c[Secret Routes] Start recording in a detected room first.")
        }
    }

    fun markExitAndStop() {
        val player = Minecraft.getInstance().player ?: return
        if (!recorder.markExitAndStop(player, session.activeRoom(), recordingVariantNumber.intValue())) {
            chat("§c[Secret Routes] Start recording in a detected room first.")
        }
    }

    fun exportRecordedRoutes(fileNameArg: String?) {
        val fileName = fileNameArg?.takeIf { it.isNotBlank() } ?: recordingExportFile.value()
        val written = recorder.exportFile(fileName)
        if (written != null) chat("§a[Secret Routes] Exported recorded routes to §f${written.fileName}§a.")
        else chat("§c[Secret Routes] Invalid export filename: $fileName")
    }

    fun importRecordedRoutes(fileName: String) {
        if (recorder.importFile(fileName)) chat("§a[Secret Routes] Imported routes from §f$fileName§a into recorder.")
        else chat("§c[Secret Routes] Could not import route file: $fileName")
    }

    private fun resolveRoomArg(roomArg: String?): String? =
        if (!roomArg.isNullOrBlank()) SecretRouteCatalog.srmRoomName(roomArg) else session.activeRoom()?.srmName

    private fun buildHudLines(): List<HudLine> {
        val lines = ArrayList<HudLine>(5)
        if (recorder.recording) {
            lines.add(HudLine("REC · ${recorder.recordedRoomName ?: "Room"} (${recorder.currentStepCount()} steps)", 0xFFFF5555.toInt()))
            lines.add(HudLine(recorder.statusMessage, 0xFFFFFF55.toInt()))
        }
        val room = session.activeRoom()
        if (room != null) {
            val pack = session.effectivePackFor(room.srmName, currentConfig())
            lines.add(HudLine("Secret Routes · ${room.srmName}", 0xFF55FFFF.toInt()))
            val steps = session.currentSteps()
            if (steps.isNotEmpty()) {
                lines.add(HudLine("${pack.label} · ${session.variantStatus()}", GuiTheme.TEXT_PRIMARY))
                val step = session.currentStep()
                val stepText = if (session.allSecretsFound && !room.isBossPredev) "All secrets found"
                else if (step != null) "Step ${session.currentStepIndex + 1}/${steps.size} · ${step.secretType?.jsonName ?: "path"}"
                else "Route complete"
                lines.add(HudLine(stepText, if (session.allSecretsFound) 0xFF55FF55.toInt() else 0xFFFFFFFF.toInt()))
            } else {
                lines.add(HudLine("${pack.label} · No route", 0xFFAAAAAA.toInt()))
            }
            if (!room.isBossPredev && trackPersonalBests.value()) {
                val pb = SecretRoutePersonalBestStore.get(room.srmName)
                val pbText = if (pb >= 0L) SecretRoutePersonalBestStore.formatDuration(pb) else "--"
                val cur = session.attemptElapsedMillis()
                val curText = if (cur >= 0L) " (${SecretRoutePersonalBestStore.formatDuration(cur)})" else ""
                lines.add(HudLine("PB: $pbText$curText", 0xFFFFAA00.toInt()))
            }
            if (session.lockedLeverWorldPos != null) {
                lines.add(HudLine("Locked chest lever highlighted!", 0xFFFF5555.toInt()))
            }
        }
        return lines
    }

    private fun currentConfig(): SecretRouteSession.Config {
        val secretSoundChoice = customSecretSoundType.value()
        val resolvedSecretSound = if (secretSoundChoice == "CUSTOM") customSecretSoundId.value() else secretSoundChoice
        return SecretRouteSession.Config(
            routePack = SecretRouteCatalog.RoutePack.parse(routePack.value()),
            customRouteFile = customRouteFile.value(),
            pdRoutesEnabled = pdRoutesEnabled.value(),
            pdRouteMode = SecretRouteCatalog.BossRouteMode.parse(pdRouteMode.value()),
            pdHideAfterPhase2 = pdHideAfterPhase2.value(),
            renderComplete = renderComplete.value(),
            wholeRoute = wholeRoute.value(),
            allSecrets = allSecrets.value(),
            trackPersonalBests = trackPersonalBests.value(),
            showSecretSplits = showSecretSplits.value(),
            sendChatMessages = sendChatMessages.value(),
            autoSkipEtherwarps = autoSkipEtherwarps.value(),
            etherwarpReach = etherwarpDetectionDistance.value(),
            playerToEtherwarp = playerToEtherwarp.value(),
            etherwarpAimSound = etherwarpAimSound.value(),
            etherwarpAimSoundId = etherwarpAimSoundType.value(),
            etherwarpAimSoundVolume = etherwarpAimSoundVolume.value(),
            etherwarpAimSoundPitch = etherwarpAimSoundPitch.value(),
            etherwarpAimRearmMs = etherwarpAimSoundRearmDelay.intValue(),
            customSecretSound = customSecretSound.value(),
            customSecretSoundId = resolvedSecretSound,
            customSecretSoundVolume = customSecretSoundVolume.value(),
            customSecretSoundPitch = customSecretSoundPitch.value(),
        )
    }

    private fun currentRenderStyle(): SecretRouteRenderer.RenderStyle = SecretRouteRenderer.RenderStyle(
        wholeRoute = wholeRoute.value(),
        visibleSteps = visibleRouteSteps.intValue(),
        allSteps = allSteps.value(),
        allSecrets = allSecrets.value(),
        lineType = lineType.value(),
        lineColorArgb = lineColor.argb(),
        lineWidth = lineWidth.value(),
        throughWalls = renderThroughWalls.value(),
        particleType = particleType.value(),
        particleDensity = particleDensity.value().toDouble(),
        particleTickInterval = particleTickInterval.intValue(),
        filledBoxAlpha = filledBoxAlpha.value(),
        playerToSecret = playerWaypointLine.value(),
        playerToSecretArgb = playerToSecretLineColor.argb(),
        playerToSecretWidth = playerToSecretLineWidth.value(),
        playerToEtherwarp = playerToEtherwarp.value(),
        useEtherwarpColorForTracer = useEtherwarpColorForLine.value(),
        playerToEtherwarpArgb = playerToEtherwarpLineColor.argb(),
        playerToEtherwarpWidth = playerToEtherwarpLineWidth.value(),
        etherwarps = SecretRouteRenderer.CategoryStyle(
            renderEtherwarps.value(), etherwarpFullBlock.value(), etherwarpBoxLineWidth.value(),
            etherwarpColor.argb(), secondStepEtherwarpColor.argb(),
            etherwarpsTextToggle.value(), etherwarpNumberingToggle.value(), etherwarpsTextColor.argb(), etherwarpsTextSize.value(),
        ),
        mines = SecretRouteRenderer.CategoryStyle(
            renderMines.value(), mineFullBlock.value(), mineBoxLineWidth.value(),
            mineColor.argb(), secondStepMineColor.argb(),
            minesTextToggle.value(), minesNumberingToggle.value(), minesTextColor.argb(), minesTextSize.value(),
        ),
        levers = SecretRouteRenderer.CategoryStyle(
            renderInteracts.value(), interactsFullBlock.value(), leverBoxLineWidth.value(),
            interactsColor.argb(), secondStepInteractsColor.argb(),
            interactsTextToggle.value(), interactsNumberingToggle.value(), interactsTextColor.argb(), interactsTextSize.value(),
        ),
        superbooms = SecretRouteRenderer.CategoryStyle(
            renderSuperboom.value(), superboomsFullBlock.value(), superboomBoxLineWidth.value(),
            superboomsColor.argb(), secondStepSuperboomsColor.argb(),
            superboomsTextToggle.value(), superboomsNumberingToggle.value(), superboomsTextColor.argb(), superboomsTextSize.value(),
        ),
        bonzoStaffs = SecretRouteRenderer.CategoryStyle(
            renderBonzoStaff.value(), bonzoStaffFullBlock.value(), bonzoStaffBoxLineWidth.value(),
            bonzoStaffColor.argb(), secondStepBonzoStaffColor.argb(),
            bonzoStaffTextToggle.value(), bonzoStaffNumberingToggle.value(), bonzoStaffTextColor.argb(), bonzoStaffTextSize.value(),
        ),
        pearls = SecretRouteRenderer.CategoryStyle(
            renderEnderpearls.value(), enderpearlFullBlock.value(), enderpearlBoxLineWidth.value(),
            enderpearlsColor.argb(), secondStepEnderpearlsColor.argb(),
            enderpearlTextToggle.value(), enderpearlNumberingToggle.value(), enderpearlTextColor.argb(), enderpearlTextSize.value(),
        ),
        pearlLineArgb = pearlLineColor.argb(),
        pearlLineWidth = pearlLineWidth.value(),
        secretInteract = SecretRouteRenderer.CategoryStyle(
            renderSecretInteract.value(), secretsInteractFullBlock.value(), interactBoxLineWidth.value(),
            secretsInteractColor.argb(), secondStepSecretsInteractColor.argb(),
            interactSecretTextToggle.value(), false, interactSecretTextColor.argb(), interactSecretTextSize.value(),
        ),
        secretItem = SecretRouteRenderer.CategoryStyle(
            renderSecretsItem.value(), secretsItemFullBlock.value(), itemBoxLineWidth.value(),
            secretsItemColor.argb(), secondStepSecretsItemColor.argb(),
            itemSecretTextToggle.value(), false, itemSecretTextColor.argb(), itemSecretTextSize.value(),
        ),
        secretBat = SecretRouteRenderer.CategoryStyle(
            renderSecretBat.value(), secretsBatFullBlock.value(), batBoxLineWidth.value(),
            secretsBatColor.argb(), secondStepSecretsBatColor.argb(),
            batSecretTextToggle.value(), false, batSecretTextColor.argb(), batSecretTextSize.value(),
        ),
        startTextEnabled = startTextToggle.value(),
        startTextArgb = startTextColor.argb(),
        startTextScale = startTextSize.value(),
        exitTextEnabled = exitTextToggle.value(),
        exitTextArgb = exitTextColor.argb(),
        exitTextScale = exitTextSize.value(),
    )

    private fun chat(message: String) {
        val client = Minecraft.getInstance() ?: return
        client.execute {
            client.gui?.hud?.chat?.addClientSystemMessage(Component.literal(message))
        }
    }

    companion object {
        @JvmField
        val INSTANCE = SecretRoutesModule(ModuleSettingsSpec.of("Secret Routes"), Keybinds(), Actions())

        private fun allSettings(spec: ModuleSettingsSpec.Spec, keys: Keybinds, actions: Actions): Array<Setting> =
            (
                spec.settings + listOf(
                    keys.nextSecret.setting,
                    keys.prevSecret.setting,
                    keys.cycleRoute.setting,
                    keys.toggle.setting,
                    actions.previewSound,
                    actions.toggleCurrentRoom,
                    actions.cycleCurrentRoomPack,
                    actions.cycleVariant,
                    actions.saveProfile,
                    actions.loadProfile,
                    actions.resetColors,
                    actions.toggleRecording,
                    actions.markBat,
                    actions.markExit,
                    actions.exportRoutes,
                    actions.reloadCustom,
                )
            ).toTypedArray()
    }
}
