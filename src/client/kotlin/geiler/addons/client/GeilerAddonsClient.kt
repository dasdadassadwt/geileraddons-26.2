package geiler.addons.client

import geiler.addons.GeilerAddons
import geiler.addons.client.chat.ChatChannelsLocalStore
import geiler.addons.client.chat.ChatCommandReplyBackend
import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.command.CritterCommands
import geiler.addons.client.command.GeilerAddonsCommand
import geiler.addons.client.macros.MacroRuntime
import geiler.addons.client.macros.module.AreaKillerModule
import geiler.addons.client.macros.module.PathfinderModule
import geiler.addons.client.macros.module.EtherwarpModule
import geiler.addons.client.macros.module.HumanRecorderModule
import geiler.addons.client.macros.module.EtherwarpSimModule
import geiler.addons.client.macros.module.JumpBoostModule
import geiler.addons.client.macros.module.OneTapModule
import geiler.addons.client.macros.module.RotationEngineModule
import geiler.addons.client.macros.module.SpeedSimModule
import geiler.addons.client.macros.sim.SimModules
import geiler.addons.client.macros.sim.SimRuntime
import geiler.addons.client.config.ConfigTransferService
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.config.SpikeWatch
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.dungeon.DungeonClass
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonDoorTracker
import geiler.addons.client.dungeon.DungeonGuideChatDispatch
import geiler.addons.client.dungeon.DungeonGuideStore
import geiler.addons.client.dungeon.DungeonQueueFloorTracker
import geiler.addons.client.dungeon.DungeonRoomTracker
import geiler.addons.client.dungeon.DungeonSplitPersonalBestStore
import geiler.addons.client.dungeon.DungeonStatsService
import geiler.addons.client.dungeon.helpers.DungeonLividHighlight
import geiler.addons.client.dungeon.helpers.DungeonPlayerMap
import geiler.addons.client.dungeon.helpers.DungeonPlayerRoster
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.hud.HudManager
import geiler.addons.client.hud.MacroTitleOverlay
import geiler.addons.client.inventory.PlayerInventoryControls
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.lod.IslandLodModule
import geiler.addons.client.worldpaint.WorldPaintModule
import geiler.addons.client.worldpaint.WorldPaintStore
import geiler.addons.client.location.SafariBiome
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.impl.AutoExperimentsModule
import geiler.addons.client.module.impl.AutoTermsModule
import geiler.addons.client.module.impl.AutoKickModule
import geiler.addons.client.module.impl.BlockEspModule
import geiler.addons.client.module.impl.BoxDoorsModule
import geiler.addons.client.module.impl.ChatChannelsModule
import geiler.addons.client.module.impl.ChatModule
import geiler.addons.client.module.impl.CropFeverTimerModule
import geiler.addons.client.module.impl.CursorTrackerModule
import geiler.addons.client.module.impl.DebugModule
import geiler.addons.client.module.impl.DungeonBloodCampModule
import geiler.addons.client.module.impl.DungeonDoorBlockReplacementModule
import geiler.addons.client.module.impl.DungeonHelperModule
import geiler.addons.client.module.impl.DungeonInvincibilityTimerModule
import geiler.addons.client.module.impl.DungeonKeyPickupModule
import geiler.addons.client.module.impl.DungeonLividSolverModule
import geiler.addons.client.module.impl.DungeonBossEspModule
import geiler.addons.client.module.impl.AliasesModule
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.window.WindowIconController
import geiler.addons.client.module.impl.DungeonClassEspModule
import geiler.addons.client.module.impl.PlayerEspModule
import geiler.addons.client.module.impl.InstanceRequeueModule
import geiler.addons.client.module.impl.TrailModule
import geiler.addons.client.module.impl.ItemRarityBackgroundsModule
import geiler.addons.client.module.impl.NoCursorResetModule
import geiler.addons.client.module.impl.FastSkyblockModule
import geiler.addons.client.module.impl.NoLoadingScreenModule
import geiler.addons.client.module.impl.DungeonMobEspModule
import geiler.addons.client.module.impl.DungeonAssistModule
import geiler.addons.client.module.impl.DungeonPuzzleSolversModule
import geiler.addons.client.module.impl.DungeonRoomAlertModule
import geiler.addons.client.module.impl.DungeonRoomOverlayModule
import geiler.addons.client.module.impl.DungeonRunSplitsModule
import geiler.addons.client.module.impl.DungeonScorerModule
import geiler.addons.client.module.impl.DungeonTerminalStatsModule
import geiler.addons.client.module.impl.DungeonTerminalTitlesModule
import geiler.addons.client.module.impl.EnchantColorsModule
import geiler.addons.client.module.impl.DianaProfitModule
import geiler.addons.client.module.impl.DragonProfitModule
import geiler.addons.client.module.impl.ExperimentProfitModule
import geiler.addons.client.module.impl.FishingProfitModule
import geiler.addons.client.module.impl.GhostProfitModule
import geiler.addons.client.module.impl.MiningProfitModule
import geiler.addons.client.module.impl.BorderlessFullscreenModule
import geiler.addons.client.module.impl.ZoomModule
import geiler.addons.client.module.impl.InventoryHudModule
import geiler.addons.client.module.impl.ExperimentSolverModule
import geiler.addons.client.module.impl.MissingEnchantsModule
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.BossBarPercentModule
import geiler.addons.client.module.impl.HideAllParticlesModule
import geiler.addons.client.module.impl.HideF7BossSoundsModule
import geiler.addons.client.module.impl.SoundHiderModule
import geiler.addons.client.module.impl.BiggerSecretHitboxesModule
import geiler.addons.client.module.impl.HuntingMethodsModule
import geiler.addons.client.module.impl.DungeonAutoSplitModule
import geiler.addons.client.module.impl.BazaarBuyPresetsModule
import geiler.addons.client.module.impl.HideSpamModule
import geiler.addons.client.module.impl.HidePlayersModule
import geiler.addons.client.module.impl.AnimationFixModule
import geiler.addons.client.module.impl.DisconnectFixModule
import geiler.addons.client.module.impl.DontPlaceSkullsModule
import geiler.addons.client.module.impl.DoubleUseFixModule
import geiler.addons.client.module.impl.GyroWandModule
import geiler.addons.client.module.impl.ItemCooldownsModule
import geiler.addons.client.module.impl.LoadoutKeybindsModule
import geiler.addons.client.module.impl.FusionKeybindsModule
import geiler.addons.client.module.impl.PetKeybindsModule
import geiler.addons.client.module.impl.MimicAnnouncerModule
import geiler.addons.client.waypoint.ChatWaypointsModule
import geiler.addons.client.waypoint.WaypointsModule
import geiler.addons.client.dungeon.f7.F7DeviceCallbacks
import geiler.addons.client.module.impl.ArrowAlignModule
import geiler.addons.client.module.impl.ChestRollModule
import geiler.addons.client.module.impl.CroesusModule
import geiler.addons.client.module.impl.GhostVisionModule
import geiler.addons.client.module.impl.BuildHelperModule
import geiler.addons.client.module.impl.CommandKeybindsModule
import geiler.addons.client.module.impl.DangerZoneAlertModule
import geiler.addons.client.module.impl.KuudraInfoModule
import geiler.addons.client.module.impl.KuudraWaypointsModule
import geiler.addons.client.module.impl.PearlWaypointsModule
import geiler.addons.client.module.impl.SupplyHelperModule
import geiler.addons.client.kuudra.KuudraState
import geiler.addons.client.module.impl.InventoryCaptureModule
import geiler.addons.client.module.impl.ComposterDisplayModule
import geiler.addons.client.module.impl.GardenCommandKeybindsModule
import geiler.addons.client.module.impl.GardenKeybindsModule
import geiler.addons.client.module.impl.GreenhouseHelperModule
import geiler.addons.client.module.impl.VisitorShoppingListModule
import geiler.addons.client.module.impl.MouseLockModule
import geiler.addons.client.module.impl.RareCropTitleModule
import geiler.addons.client.module.impl.VisitorMessageHiderModule
import geiler.addons.client.module.impl.GardenPlotsOverlayModule
import geiler.addons.client.module.impl.QuiverDisplayModule
import geiler.addons.client.module.impl.SpeedDisplayModule
import geiler.addons.client.module.impl.BlessingDisplayModule
import geiler.addons.client.module.impl.MelodyMessageModule
import geiler.addons.client.module.impl.SimonSaysModule
import geiler.addons.client.module.impl.TerminalEspModule
import geiler.addons.client.module.impl.TickTimersModule
import geiler.addons.client.module.impl.RelicTimerModule
import geiler.addons.client.module.impl.FireFreezeTimerModule
import geiler.addons.client.module.impl.SpiritBearModule
import geiler.addons.client.module.impl.FishingBaitModule
import geiler.addons.client.module.impl.FishingBobberTimerModule
import geiler.addons.client.module.impl.FishingHookDisplayModule
import geiler.addons.client.module.impl.CorpseFinderModule
import geiler.addons.client.module.impl.AshfangHelperModule
import geiler.addons.client.module.impl.AccountSwitcherModule
import geiler.addons.client.module.impl.VideoPanelModule
import geiler.addons.client.module.impl.ReputationHelperModule
import geiler.addons.client.module.impl.MatriarchHelperModule
import geiler.addons.client.module.impl.GeyserFishingModule
import geiler.addons.client.module.impl.CrystalHollowsHelperModule
import geiler.addons.client.module.impl.GlaciteGuideModule
import geiler.addons.client.module.impl.GoblinHighlighterModule
import geiler.addons.client.module.impl.RareMobHighlighterModule
import geiler.addons.client.module.impl.LegionDisplayModule
import geiler.addons.client.module.impl.LootshareRangeModule
import geiler.addons.client.module.impl.EquipmentInInventoryModule
import geiler.addons.client.module.impl.HeatAndColdModule
import geiler.addons.client.module.impl.MiningEventsModule
import geiler.addons.client.module.impl.MiningSolversModule
import geiler.addons.client.module.impl.HotspotRadarModule
import geiler.addons.client.module.impl.HotfTreeHelperModule
import geiler.addons.client.module.impl.HotmTreeHelperModule
import geiler.addons.client.module.impl.ContestTimerHudModule
import geiler.addons.client.module.impl.CritterAlertsModule
import geiler.addons.client.module.impl.QueenAntAlertModule
import geiler.addons.client.module.impl.BlueJayEspModule
import geiler.addons.client.module.impl.LassoModule
import geiler.addons.client.module.impl.CapsulePredictModule
import geiler.addons.client.module.impl.CapsuleTargets
import geiler.addons.client.module.impl.CritterMarkersModule
import geiler.addons.client.module.impl.CritterPredictModule
import geiler.addons.client.module.impl.CritterSafari
import geiler.addons.client.module.impl.CritterTrackerModule
import geiler.addons.client.module.impl.ForagingHighlightsModule
import geiler.addons.client.module.impl.SweepOverlayModule
import geiler.addons.client.module.impl.TemplePuzzlesModule
import geiler.addons.client.module.impl.TunerSolverModule
import geiler.addons.client.module.impl.MiningCommissionsModule
import geiler.addons.client.module.impl.MetalDetectorModule
import geiler.addons.client.module.impl.MineshaftTimerModule
import geiler.addons.client.module.impl.MiningPowderModule
import geiler.addons.client.module.impl.PowderChestModule
import geiler.addons.client.module.impl.LavaReplacementModule
import geiler.addons.client.module.impl.SeaCreatureAlertModule
import geiler.addons.client.module.impl.SeaCreatureCapModule
import geiler.addons.client.module.impl.WitherDragonsModule
import geiler.addons.client.module.impl.KingRelicModule
import geiler.addons.client.module.impl.DragonStackAimerModule
import geiler.addons.client.module.impl.CompactDamageModule
import geiler.addons.client.module.impl.LeverAimAssistModule
import geiler.addons.client.module.impl.AutoSimonSaysModule
import geiler.addons.client.module.impl.AutoI4Module
import geiler.addons.client.module.impl.AutoMaskModule
import geiler.addons.client.module.impl.RareDropRatModule
import geiler.addons.client.module.impl.AutoCroesusModule
import geiler.addons.client.module.impl.StorageOverlayModule
import geiler.addons.client.module.impl.ItemListModule
import geiler.addons.client.module.impl.TerminalSolverModule
import geiler.addons.client.module.impl.PriceDisplayModule
import geiler.addons.client.module.impl.TerminalSimulatorModule
import geiler.addons.client.module.impl.DeviceSimulatorModule
import geiler.addons.client.module.impl.TerminalTimesModule
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import geiler.addons.client.module.impl.TrappedChestEspModule
import geiler.addons.client.module.impl.NoRenderModule
import geiler.addons.client.module.impl.ArmorTransparencyModule
import geiler.addons.client.module.impl.LegacyTexturesModule
import geiler.addons.client.module.impl.RagnarockModule
import geiler.addons.client.module.impl.SpringBootsModule
import geiler.addons.client.module.impl.TerracottaTimerModule
import geiler.addons.client.module.impl.WardrobeKeybindsModule
import geiler.addons.client.module.impl.SnapTapModule
import geiler.addons.client.module.impl.AutoSprintModule
import geiler.addons.client.module.impl.BlockOverlayModule
import geiler.addons.client.module.impl.FreecamModule
import geiler.addons.client.module.impl.FullbrightModule
import geiler.addons.client.module.impl.CustomMainMenuModule
import geiler.addons.client.module.impl.ScrollableTooltipModule
import geiler.addons.client.module.impl.HideyhoFinderModule
import geiler.addons.client.module.impl.I4HelperModule
import geiler.addons.client.module.impl.InventoryButtonsModule
import geiler.addons.client.module.impl.ItemAnimationsModule
import geiler.addons.client.module.impl.LobbyTargetWatchModule
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.MobHighlightModule
import geiler.addons.client.module.impl.PartyCommandsModule
import geiler.addons.client.module.impl.PartyFinderListingsModule
import geiler.addons.client.module.impl.PartyFinderStatsModule
import geiler.addons.client.module.impl.PestHighlighterModule
import geiler.addons.client.module.impl.PestTrackerModule
import geiler.addons.client.module.impl.PlayerInventoryControlsModule
import geiler.addons.client.module.impl.PlayerNamesModule
import geiler.addons.client.module.impl.PlayerSizeModule
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.cosmetics.CosmeticsRenderLayer
import geiler.addons.client.module.impl.SafariFloorDropsModule
import geiler.addons.client.module.impl.SafariMapModule
import geiler.addons.client.module.impl.ScoreboardModule
import geiler.addons.client.module.impl.SecretClickedModule
import geiler.addons.client.module.impl.SecretCountModule
import geiler.addons.client.module.impl.SecretRoutesModule
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitTrackers
import geiler.addons.client.module.impl.SlayerAlertsModule
import geiler.addons.client.module.impl.SlayerHudModule
import geiler.addons.client.module.impl.TabWidgetModule
import geiler.addons.client.module.impl.SlayerBossHighlightModule
import geiler.addons.client.module.impl.EndermanSlayerModule
import geiler.addons.client.module.impl.BlazeSlayerModule
import geiler.addons.client.module.impl.CarnivalModule
import geiler.addons.client.module.impl.CollectionTrackerModule
import geiler.addons.client.module.impl.SpotifyModule
import geiler.addons.client.module.impl.DojoHelperModule
import geiler.addons.client.module.impl.VampireSlayerModule
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.module.impl.SlotIdsModule
import geiler.addons.client.module.impl.SparklingCritterModule
import geiler.addons.client.module.impl.SpiritLeapMenuModule
import geiler.addons.client.module.impl.SpiritLeapResourceReloadListener
import geiler.addons.client.module.impl.PerformanceHudModule
import geiler.addons.client.module.impl.SystemClockHudModule
import geiler.addons.client.module.impl.ThirdPersonCameraModule
import geiler.addons.client.module.impl.TikiHelperModule
import geiler.addons.client.module.impl.TreeNotifierModule
import geiler.addons.client.module.impl.TreeTrackerModule
import geiler.addons.client.module.impl.UtilityTimerModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.scoreboard.ScoreboardBackend
import geiler.addons.client.scoreboard.ScoreboardHudElement
import geiler.addons.client.tree.ChatText
import geiler.addons.client.update.UpdateChecker
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel

class GeilerAddonsClient : ClientModInitializer {
    private var reportedLogFailure: String? = null
    private var clientTick: Long = 0L
    private var lastClientLevel: net.minecraft.client.multiplayer.ClientLevel? = null
    private val hookFailures = HashMap<String, Int>()

    /** Runs one module's hook so an exception in it cannot skip the other modules' hooks (or crash the client) this tick. */
    private inline fun guarded(source: String, hook: () -> Unit) {
        try {
            hook()
        } catch (error: Exception) {
            reportHookFailure(source, error)
        }
    }

    private fun reportHookFailure(source: String, error: Exception) {
        val count = (hookFailures[source] ?: 0) + 1
        hookFailures[source] = count
        // The first few failures carry the stack; after that one line per thousand keeps a broken module from flooding the log.
        if (count <= 3 || count % 1000 == 0) GeilerAddons.LOGGER.error("{} hook failed (failure #{})", source, count, error)
    }

    override fun onInitializeClient() {
        SpikeWatch.start(Thread.currentThread())
        GeilerAddonsCommand.register()
        AliasesModule.INSTANCE.registerCommands()
        CritterCommands.register()
        geiler.addons.client.command.DianaCommands.register()
        geiler.addons.client.diana.DianaCore.register()
        SpiritLeapResourceReloadListener.register()
        geiler.addons.client.utility.CustomSounds.ensureFolder()
        // Register first so ModConfig can restore the global gate before loading module state.
        registerModules()
        SimRuntime.init()
        MacroRuntime.init()
        HudManager.register(TreeTrackerModule.INSTANCE.hud, 0.01f, 0.10f)
        HudManager.register(LassoModule.INSTANCE, 0.50f, 0.62f)
        HudManager.register(DungeonHelperModule.INSTANCE, 0.50f, 0.03f)
        HudManager.register(DungeonRoomOverlayModule.INSTANCE, 0.77f, 0.55f)
        HudManager.register(DungeonRunSplitsModule.INSTANCE, 0.03f, 0.22f)
        HudManager.register(DungeonLividSolverModule.INSTANCE, 0.03f, 0.44f)
        HudManager.register(DungeonInvincibilityTimerModule.INSTANCE, 0.03f, 0.54f)
        HudManager.register(ItemCooldownsModule.INSTANCE, 0.03f, 0.74f)
        HudManager.register(SpringBootsModule.INSTANCE, 0.45f, 0.62f)
        HudManager.register(DungeonTerminalStatsModule.INSTANCE, 0.03f, 0.64f)
        HudManager.register(BlessingDisplayModule.INSTANCE, 0.03f, 0.58f)
        HudManager.register(CroesusModule.INSTANCE, 0.0f, 0.05f)
        HudManager.setScale(CroesusModule.INSTANCE, 0.75f)
        HudManager.register(SpeedDisplayModule.INSTANCE, 0.01f, 0.08f)
        HudManager.register(QuiverDisplayModule.INSTANCE, 0.01f, 0.11f)
        HudManager.register(ComposterDisplayModule.INSTANCE, 0.01f, 0.2f)
        HudManager.register(ComposterDisplayModule.INSTANCE.outsideHud, 0.8f, 0.02f)
        HudManager.register(geiler.addons.client.module.impl.CropMilestonesModule.INSTANCE, 0.01f, 0.55f)
        HudManager.register(geiler.addons.client.module.impl.PestFinderModule.INSTANCE.hud, 0.7f, 0.3f)
        HudManager.register(geiler.addons.client.module.impl.PestTimerModule.INSTANCE.hud, 0.7f, 0.15f)
        HudManager.register(geiler.addons.client.module.impl.SprayModule.INSTANCE.hud, 0.7f, 0.1f)
        HudManager.register(geiler.addons.client.module.impl.BonusChanceDisplayModule.INSTANCE.hud, 0.01f, 0.85f)
        HudManager.register(geiler.addons.client.module.impl.StereoHarmonyModule.INSTANCE.hud, 0.3f, 0.05f)
        HudManager.register(geiler.addons.client.module.impl.MantidKillDisplayModule.INSTANCE.hud, 0.3f, 0.12f)
        HudManager.register(VisitorShoppingListModule.INSTANCE, 0.01f, 0.3f)
        HudManager.register(GreenhouseHelperModule.INSTANCE, 0.01f, 0.45f)
        HudManager.register(KuudraInfoModule.INSTANCE, 0.45f, 0.08f)
        HudManager.register(AshfangHelperModule.INSTANCE.freezeHud, 0.45f, 0.70f)
        HudManager.register(AshfangHelperModule.INSTANCE.resetHud, 0.45f, 0.74f)
        HudManager.register(VideoPanelModule.INSTANCE, 0.70f, 0.05f)
        HudManager.register(ReputationHelperModule.INSTANCE.panel, 0.01f, 0.35f)
        HudManager.register(BuildHelperModule.INSTANCE, 0.45f, 0.14f)
        HudManager.register(FishingBobberTimerModule.INSTANCE, 0.45f, 0.55f)
        HudManager.register(FishingHookDisplayModule.INSTANCE, 0.45f, 0.40f)
        HudManager.register(FishingBaitModule.INSTANCE, 0.45f, 0.60f)
        HudManager.register(SeaCreatureCapModule.INSTANCE, 0.45f, 0.65f)
        HudManager.register(MiningCommissionsModule.INSTANCE, Category.MINING, 0.02f, 0.30f)
        TabWidgetModule.INSTANCE.panels.forEachIndexed { index, panel ->
            HudManager.register(panel, Category.VISUAL, 0.01f + (index % 6) * 0.15f, 0.35f + (index / 6) * 0.07f)
        }
        HudManager.register(MiningPowderModule.INSTANCE, Category.MINING, 0.02f, 0.45f)
        HudManager.register(InventoryHudModule.INSTANCE, Category.VISUAL, 0.75f, 0.60f)
        HudManager.register(geiler.addons.client.module.impl.ContainerValueModule.INSTANCE.hud, Category.MISCELLANEOUS, 0.01f, 0.30f)
        HudManager.register(PowderChestModule.INSTANCE, Category.MINING, 0.45f, 0.50f)
        HudManager.register(MineshaftTimerModule.INSTANCE, Category.MINING, 0.02f, 0.60f)
        HudManager.register(MiningEventsModule.INSTANCE, Category.MINING, 0.02f, 0.68f)
        HudManager.register(MiningSolversModule.INSTANCE, Category.MINING, 0.02f, 0.76f)
        HudManager.register(CroesusModule.INSTANCE.chestCountHud, 0.03f, 0.52f)
        F7DeviceCallbacks.register()
        HudManager.register(PestTrackerModule.INSTANCE.hud, 0.02f, 0.55f)
        HudManager.register(SlayerHudModule.INSTANCE, 0.5f, 0.12f)
        HudManager.register(CarnivalModule.INSTANCE.remainingFruitHud, 0.78f, 0.05f)
        HudManager.register(CarnivalModule.INSTANCE.solverHud, 0.78f, 0.25f)
        HudManager.register(CarnivalModule.INSTANCE.goalsHud, 0.02f, 0.05f)
        HudManager.register(CarnivalModule.INSTANCE.lampHud, 0.02f, 0.25f)
        HudManager.register(CarnivalModule.INSTANCE.tokenShopHud, 0.02f, 0.4f)
        HudManager.register(geiler.addons.client.module.impl.HuntingProfitTrackerModule.INSTANCE.hud, 0.02f, 0.55f)
        HudManager.register(geiler.addons.client.module.impl.SlayerProfitTrackerModule.INSTANCE.hud, 0.02f, 0.70f)
        HudManager.register(FishingProfitModule.hud, 0.72f, 0.30f)
        HudManager.register(MiningProfitModule.hud, 0.72f, 0.35f)
        HudManager.register(DianaProfitModule.hud, 0.72f, 0.40f)
        HudManager.register(geiler.addons.client.module.impl.DianaBurrowsModule.INSTANCE.hud, 0.72f, 0.60f)
        HudManager.register(geiler.addons.client.module.impl.DianaWarpModule.INSTANCE.hud, 0.45f, 0.62f)
        HudManager.register(geiler.addons.client.module.impl.RareMobSpawnModule.INSTANCE.hud, 0.45f, 0.30f)
        HudManager.register(GhostProfitModule.hud, 0.72f, 0.45f)
        HudManager.register(DragonProfitModule.hud, 0.72f, 0.50f)
        HudManager.register(ExperimentProfitModule.hud, 0.72f, 0.55f)
        HudManager.register(geiler.addons.client.module.impl.DungeonProfitModule.INSTANCE.hud, 0.72f, 0.25f)
        ProfitTrackers.init()
        HudManager.register(geiler.addons.client.module.impl.BazaarModule.INSTANCE.hud, 0.02f, 0.40f)
        HudManager.register(geiler.addons.client.module.impl.ShardFusionModule.INSTANCE.hud, 0.78f, 0.45f)
        HudManager.register(SpotifyModule.INSTANCE, 0.98f, 0.02f)
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents.ENTITY_LOAD.register { entity, _ ->
            DojoHelperModule.INSTANCE.onEntityLoad(entity)
        }
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            DojoHelperModule.INSTANCE.onEntityUnload(entity)
            geiler.addons.client.dungeon.SecretClickedFeedback.onEntityUnload(entity)
        }
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register { _, level, hand, hit ->
            if (level is net.minecraft.client.multiplayer.ClientLevel) {
                geiler.addons.client.dungeon.SecretClickedFeedback.onBlockInteract(level, hit.blockPos)
                SecretRoutesModule.INSTANCE.onBlockInteract(level, hand, hit.blockPos)
            }
            net.minecraft.world.InteractionResult.PASS
        }
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.AFTER.register { level, player, pos, state, _ ->
            if (level.isClientSide) SecretRoutesModule.INSTANCE.onBlockBreak(level, player, pos, state)
            if (level.isClientSide) geiler.addons.client.module.impl.CropMilestonesModule.INSTANCE.onBlockBreak(state)
        }
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register { _, level, _, entity, _ ->
            if (level.isClientSide) {
                DojoHelperModule.INSTANCE.onAttack(entity)
                LootshareRangeModule.INSTANCE.onAttack(entity)
            }
            net.minecraft.world.InteractionResult.PASS
        }
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register { _, level, _, entity, _ ->
            if (level.isClientSide) CarnivalModule.INSTANCE.onEntityUse(entity) else net.minecraft.world.InteractionResult.PASS
        }
        HudManager.register(CropFeverTimerModule.INSTANCE, 0.50f, 0.88f)
        HudManager.register(LegionDisplayModule.INSTANCE, 0.01f, 0.45f)
        HudManager.register(ScoreboardHudElement, Category.VISUAL, 0.98f, 0.30f)
        HudManager.register(SystemClockHudModule.INSTANCE, 0.01f, 0.03f)
        HudManager.register(PerformanceHudModule.INSTANCE, 0.01f, 0.11f)
        HudManager.register(ContestTimerHudModule.INSTANCE, 0.01f, 0.07f)
        HudManager.register(CrystalHollowsHelperModule.INSTANCE, 0.01f, 0.2f)
        HudManager.register(CritterTrackerModule.INSTANCE.progressHud, 0.01f, 0.20f)
        HudManager.register(CritterTrackerModule.INSTANCE.missingHud, 0.01f, 0.52f)
        HudManager.register(CritterTrackerModule.INSTANCE.tradesHud, 0.01f, 0.66f)
        HudManager.register(SafariMapModule.INSTANCE, 0.86f, 0.05f)
        HudManager.register(UtilityTimerModule.INSTANCE, Category.MISCELLANEOUS, 0.50f, 0.82f)
        HudManager.register(SlotIdsModule.INSTANCE, 0.72f, 0.72f)
        HudManager.register(TickTimersModule.INSTANCE.goldorHud, Category.F7, 0.62f, 0.42f)
        HudManager.register(TickTimersModule.INSTANCE.padHud, Category.F7, 0.62f, 0.46f)
        HudManager.register(TickTimersModule.INSTANCE.lightningHud, Category.F7, 0.62f, 0.50f)
        HudManager.register(TickTimersModule.INSTANCE.pyHud, Category.F7, 0.62f, 0.54f)
        HudManager.register(TickTimersModule.INSTANCE.stormTickHud, Category.F7, 0.62f, 0.58f)
        HudManager.register(FireFreezeTimerModule.INSTANCE, Category.F7, 0.62f, 0.62f)
        HudManager.register(SpiritBearModule.INSTANCE, Category.F7, 0.62f, 0.58f)
        HudManager.register(RelicTimerModule.INSTANCE, 0.46f, 0.40f)
        HudManager.register(WitherDragonsModule.INSTANCE.timerHudElement, Category.F7, 0.60f, 0.40f)
        HudManager.register(DragonStackAimerModule.INSTANCE.hudElement, Category.F7, 0.48f, 0.47f)
        HudManager.register(SecretRoutesModule.INSTANCE.hudPanel, Category.F7, 0.02f, 0.34f)
        // Must come after registration: this restores saved settings, HUD positions and gift counts.
        ModConfig.load()
        geiler.addons.client.module.impl.LogsModule.pruneOldSessionsAsync()
        DungeonSplitPersonalBestStore.initialize()
        geiler.addons.client.dungeon.secretroutes.SecretRoutePersonalBestStore.initialize()
        geiler.addons.client.dungeon.secretroutes.SecretRoutePreferencesStore.initialize()
        geiler.addons.client.dungeon.secretroutes.SecretRouteDataSync.initializeAndSyncAsync { outcome ->
            SecretRoutesModule.INSTANCE.onDataSyncFinished(outcome)
        }
        // Feature-local stores load after module config restores their enable/settings state.
        ChatChannelsLocalStore.instance()
        ChatModule.INSTANCE.initializeAfterConfig()
        PlayerInventoryControls.INSTANCE.settings()
        ScoreboardBackend.initialize()
        PlayerNamesModule.INSTANCE.tick()
        PlayerSizeModule.INSTANCE.tick()
        UpdateChecker.start()
        geiler.addons.client.sync.SyncService.start()
        geiler.addons.client.macros.tiki.TikiDefaultRouteSync.startOnce()
        // Subscribe before joining a server; the official API owns channel registration.
        HypixelModApi.init()
        CosmeticsRenderLayer.register()

        ClientSendMessageEvents.ALLOW_CHAT.register { message ->
            (!PartyCommandsModule.INSTANCE.isEnabled() || !PartyCommandsModule.handleLocalChatCommand(message)) &&
                !AliasesModule.INSTANCE.intercept(message, false)
        }
        ItemTooltipCallback.EVENT.register { stack, _, _, lines ->
            PriceDisplayModule.INSTANCE.addToTooltip(stack, lines)
            ChestRollModule.INSTANCE.onTooltip(stack, lines)
            geiler.addons.client.module.impl.PetExpTooltipModule.INSTANCE.onTooltip(stack, lines)
        }
        ClientSendMessageEvents.ALLOW_COMMAND.register { command -> !AliasesModule.INSTANCE.intercept(command, true) }
        ClientSendMessageEvents.COMMAND.register(ChatCommandReplyBackend::onOutgoingCommand)
        ClientReceiveMessageEvents.ALLOW_GAME.register { message, overlay ->
            val content = ChatText.plain(message.string).trim()
            guarded("DungeonContextTracker") { DungeonContextTracker.onChatMessage(content) }
            guarded("DungeonBloodCampModule") { DungeonBloodCampModule.INSTANCE.onChatMessage(content, System.nanoTime(), clientTick) }
            guarded("DungeonRoomOverlayModule") { DungeonRoomOverlayModule.INSTANCE.onDungeonChatMessage(content) }
            guarded("DungeonRoomOverlayModule") { DungeonRoomOverlayModule.INSTANCE.onActionbar(content, overlay) }
            guarded("PartyListBackend") { PartyListBackend.onChatMessage(content) }
            if (!overlay) guarded("GardenProfileStore") { geiler.addons.client.farming.GardenProfileStore.onChat(content) }
            guarded("ChatCommandReplyBackend") { ChatCommandReplyBackend.onIncoming(content, overlay, clientTick) }
            if (!overlay) guarded("PestApi") { geiler.addons.client.farming.PestApi.onChat(content) }
            if (!overlay) guarded("PestSpawnModule") { geiler.addons.client.module.impl.PestSpawnModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("PestFinderModule") { geiler.addons.client.module.impl.PestFinderModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("PestTimerModule") { geiler.addons.client.module.impl.PestTimerModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("SprayModule") { geiler.addons.client.module.impl.SprayModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("MantidKillDisplayModule") { geiler.addons.client.module.impl.MantidKillDisplayModule.INSTANCE.onChatMessage(content) }
            guarded("PartyFinderStatsModule") { PartyFinderStatsModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("ShitterListModule") { geiler.addons.client.module.impl.ShitterListModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("FriendsAutofill") { geiler.addons.client.friends.FriendsAutofill.onChatMessage(message.string) }
            if (!overlay) guarded("CritterSafari") { CritterSafari.onChat(content) }
            guarded("DungeonGuideChatDispatch") {
                DungeonGuideChatDispatch.dispatch(
                    DungeonContextTracker.currentFloor(),
                    DungeonQueueFloorTracker.currentFloor(),
                    content,
                    { eventFloor, event -> DungeonHelperModule.INSTANCE.observePhaseOutput(eventFloor, event) },
                    DungeonHelperModule.INSTANCE::onChatMessage,
                )
            }
            guarded("BoxDoorsModule") { BoxDoorsModule.INSTANCE.onChatMessage(content) }
            guarded("DungeonKeyPickupModule") { DungeonKeyPickupModule.INSTANCE.onChatMessage(content) }
            guarded("SecretRoutesModule") { SecretRoutesModule.INSTANCE.onChatMessage(content, overlay) }
            if (!overlay) guarded("DungeonAutoRecordModule") { geiler.addons.client.module.impl.DungeonAutoRecordModule.INSTANCE.onChatMessage(content) }
            guarded("SecretClickedFeedback") { geiler.addons.client.dungeon.SecretClickedFeedback.onChat(content) }
            if (!overlay) guarded("SecretCountModule") { SecretCountModule.INSTANCE.onChatMessage(content) }
            guarded("PestTrackerModule") { PestTrackerModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("GreenhouseHelperModule") { GreenhouseHelperModule.INSTANCE.onChatMessage(content) }
            // Before ItemGainFeed: the announcer reads the Diana since stats before the tracker restarts them.
            if (!overlay) guarded("DianaDropAnnouncerModule") { geiler.addons.client.module.impl.DianaDropAnnouncerModule.onChat(content) }
            if (!overlay) guarded("ItemGainFeed") { ItemGainFeed.onChat(message) }
            if (!overlay) guarded("CarnivalModule") { CarnivalModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("DojoHelperModule") { DojoHelperModule.INSTANCE.onChatMessage(content) }
            guarded("CropFeverTimerModule") { CropFeverTimerModule.INSTANCE.onChatMessage(content) }
            guarded("WolfSlayerRecorderModule") { geiler.addons.client.module.impl.WolfSlayerRecorderModule.INSTANCE.onChatMessage(content, overlay) }
            guarded("TickTimersModule") { TickTimersModule.INSTANCE.onChatMessage(content) }
            guarded("SimonSaysModule") { SimonSaysModule.INSTANCE.onChatMessage(content) }
            guarded("AutoMaskModule") { AutoMaskModule.INSTANCE.onChatMessage(content) }
            guarded("RareDropRatModule") { RareDropRatModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("RareDropEffectModule") { geiler.addons.client.module.impl.RareDropEffectModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("RareMobHighlighterModule") { RareMobHighlighterModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("BazaarModule") { geiler.addons.client.module.impl.BazaarModule.INSTANCE.onChatMessage(content) }
            guarded("KuudraState") { KuudraState.onChat(content) }
            guarded("SupplyHelperModule") { SupplyHelperModule.INSTANCE.onChatMessage(content) }
            guarded("RareCropTitleModule") { RareCropTitleModule.INSTANCE.onChatMessage(content) }
            guarded("RelicTimerModule") { RelicTimerModule.INSTANCE.onChatMessage(content) }
            guarded("FireFreezeTimerModule") { FireFreezeTimerModule.INSTANCE.onChatMessage(content) }
            guarded("WitherDragonsModule") { WitherDragonsModule.INSTANCE.onChatMessage(content) }
            guarded("DragonStackAimerModule") { DragonStackAimerModule.INSTANCE.onChatMessage(content) }
            guarded("TerminalSolverModule") { TerminalSolverModule.INSTANCE.onChatMessage(content) }
            guarded("StorageOverlayModule") { StorageOverlayModule.INSTANCE.onChatMessage(content) }
            guarded("TerminalEspModule") { TerminalEspModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("CocoonAlertModule") { geiler.addons.client.module.impl.CocoonAlertModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("SeaCreatureAlertModule") { SeaCreatureAlertModule.INSTANCE.onChatMessage(content) }
            guarded("MetalDetectorModule") { MetalDetectorModule.INSTANCE.onMessage(content, overlay) }
            if (!overlay) {
                GoblinHighlighterModule.INSTANCE.onChatMessage(content)
                EquipmentInInventoryModule.INSTANCE.onChatMessage(content)
                CrystalHollowsHelperModule.INSTANCE.onChatMessage(content)
                MiningEventsModule.INSTANCE.onChatMessage(content)
                MiningSolversModule.INSTANCE.onChatMessage(content)
            }
            val odin = DungeonAssistModule.INSTANCE
            guarded("odin") { odin.onChat(content, System.nanoTime(), clientTick) }
            val proc = odin.takeProcAlert()
            if (proc != null) DungeonInvincibilityTimerModule.INSTANCE.onProc(proc)
            if (odin.takeLeapSound()) odin.playLeapSound()
            val partyAnnouncement = odin.takePartyAnnouncement()
            if (!partyAnnouncement.isNullOrBlank() && Minecraft.getInstance().player != null) {
                OutgoingChat.send("/$partyAnnouncement")
            }
            guarded("InstanceRequeueModule") { InstanceRequeueModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("DianaCore") { geiler.addons.client.diana.DianaCore.onChat(content) }
            if (!overlay) guarded("DianaWarpModule") { geiler.addons.client.module.impl.DianaWarpModule.INSTANCE.onChat(content) }
            if (!overlay) guarded("DianaMobs") { geiler.addons.client.diana.DianaMobs.onChat(content) }
            if (!overlay) guarded("DianaMobSharingModule") { geiler.addons.client.module.impl.DianaMobSharingModule.INSTANCE.onChat(content) }
            if (!overlay) guarded("RareMobSpawnModule") { geiler.addons.client.module.impl.RareMobSpawnModule.INSTANCE.onChat(content) }
            if (overlay) {
                ItemCooldownsModule.INSTANCE.onActionBar(content)
                guarded("MacroFailsafeHub") { geiler.addons.client.macros.failsafe.MacroFailsafeHub.onActionBar(content) }
            } else {
                MimicAnnouncerModule.INSTANCE.onChatMessage(content)
                ChatWaypointsModule.INSTANCE.onChatMessage(content)
                CroesusModule.INSTANCE.onChatMessage(content)
                RagnarockModule.INSTANCE.onChatMessage(content)
                ItemCooldownsModule.INSTANCE.onChatMessage(content)
                guarded("MacroFailsafeHub") { geiler.addons.client.macros.failsafe.MacroFailsafeHub.onChatMessage(content) }
            }
            guarded("I4HelperModule") { I4HelperModule.INSTANCE.onChatMessage(content) }
            guarded("TikiHelperModule") { TikiHelperModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("TikiMacro") { geiler.addons.client.macros.tiki.TikiMacro.onChatMessage(content) }
            if (!overlay) guarded("TikiRouteRecorder") { geiler.addons.client.macros.tiki.TikiRouteRecorder.onChatMessage(content) }
            if (!overlay) guarded("AshfangHelperModule") { AshfangHelperModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("DamageIndicatorModule") { geiler.addons.client.module.impl.DamageIndicatorModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("ReputationHelperModule") { ReputationHelperModule.INSTANCE.onChatMessage(content) }
            if (!overlay) guarded("SphinxSolverModule") { geiler.addons.client.module.impl.SphinxSolverModule.INSTANCE.onChatMessage(content) }
            guarded("MacroRunner") { MacroRunner.onChatMessage(content) }
            // Observers receive normalized lines even for overlays; vanilla still owns overlay rendering.
            val suppress = TreeNotifierModule.INSTANCE.onChatMessage(content, message)
            val hideVisitor = VisitorMessageHiderModule.INSTANCE.shouldHide(content)
            val hidePowderChest = PowderChestModule.INSTANCE.shouldHide(content)
            val refusalAnswered = !overlay && OutgoingChat.onChat(content)
            // Hide Spam is not here: it only drops lines from the chat display (ChatComponentHideSpamMixin), so every
            // listener, ours and other mods', still receives them.
            overlay || (!suppress && !hideVisitor && !hidePowderChest && !refusalAnswered &&
                !geiler.addons.client.module.impl.PestSpawnModule.INSTANCE.shouldHide(content))
        }

        ClientTickEvents.END_CLIENT_TICK.register { client ->
            geiler.addons.client.render.EntityGlow.beginTick()
            // Pause live feature mutation during profile transactions so periodic writers cannot race them.
            if (ConfigTransferService.isBusy()) {
                ChatCommandReplyBackend.clear()
                return@register
            }
            clientTick++
            if (client.level !== lastClientLevel) {
                lastClientLevel = client.level
                ModuleManager.dispatchWorldChanged()
            }
            guarded("SpikeWatch") { SpikeWatch.beat(clientTick) }
            guarded("ChatModule") { ChatModule.INSTANCE.tick(clientTick) }
            guarded("ThirdPersonCameraModule") { ThirdPersonCameraModule.INSTANCE.tick(clientTick) }
            guarded("ZoomModule") { ZoomModule.INSTANCE.tick() }
            guarded("BorderlessFullscreenModule") { BorderlessFullscreenModule.INSTANCE.tick() }
            val dungeonMobEspEnabled = DungeonMobEspModule.INSTANCE.isEnabled()
                || DungeonBossEspModule.INSTANCE.isEnabled()
                || DungeonClassEspModule.INSTANCE.isEnabled()
            val puzzleGeometryConsumerEnabled = DungeonPuzzleSolversModule.INSTANCE.hasEnabledSolvers()
            val secretConsumerEnabled = SecretRoutesModule.INSTANCE.isEnabled()
                || SecretClickedModule.INSTANCE.isEnabled()
            val mapGeometryConsumerEnabled = dungeonMobEspEnabled
                || BoxDoorsModule.INSTANCE.isEnabled()
                || DungeonDoorBlockReplacementModule.INSTANCE.isEnabled()
                || DungeonRoomOverlayModule.INSTANCE.isEnabled()
                || DungeonRoomAlertModule.INSTANCE.isEnabled()
                || secretConsumerEnabled
                || DungeonHelperModule.INSTANCE.isEnabled()
                || puzzleGeometryConsumerEnabled
            val mapEntryScanEnabled = dungeonMobEspEnabled
            guarded("DungeonContextTracker") { DungeonContextTracker.tick(client, mapGeometryConsumerEnabled, mapEntryScanEnabled) }
            // Keep dungeon door observations through feature toggles and chunk transitions.
            guarded("DungeonDoorTracker") { DungeonDoorTracker.tick(client) }
            guarded("DungeonDoorBlockReplacementModule") { DungeonDoorBlockReplacementModule.INSTANCE.tick() }
            val logFailure = GeilerAddonsLog.failure()
            if (logFailure == null) reportedLogFailure = null
            if (logFailure != null && logFailure != reportedLogFailure && client.gui != null) {
                reportedLogFailure = logFailure
                ChatNotice.send("Diagnostic logging stopped: $logFailure")
            }
            guarded("PartyListBackend") { PartyListBackend.tick() }
            guarded("PartyCommandsModule") { PartyCommandsModule.INSTANCE.tickDiagnostics() }
            guarded("ChatCommandReplyBackend") { ChatCommandReplyBackend.tick(client, clientTick) }
            guarded("OutgoingChat") { OutgoingChat.tick() }
            guarded("AutoKickModule") { AutoKickModule.INSTANCE.tick() }
            guarded("PartyFinderStatsModule") { PartyFinderStatsModule.INSTANCE.tick() }
            guarded("ShitterListModule") { geiler.addons.client.module.impl.ShitterListModule.INSTANCE.tick() }
            guarded("DungeonRoomTracker") { DungeonRoomTracker.tick(client, mapGeometryConsumerEnabled) }
            guarded("DungeonHelperModule") { DungeonHelperModule.INSTANCE.tick() }
            guarded("BoxDoorsModule") { BoxDoorsModule.INSTANCE.tick(false) }
            guarded("ServerTickClock") { geiler.addons.client.dungeon.helpers.ServerTickClock.onClientTick() }
            guarded("DungeonAssistModule") { DungeonAssistModule.INSTANCE.tick(clientTick, System.nanoTime()) }
            guarded("TickTimersModule") { TickTimersModule.INSTANCE.tick() }
            guarded("RelicTimerModule") { RelicTimerModule.INSTANCE.tick() }
            guarded("FireFreezeTimerModule") { FireFreezeTimerModule.INSTANCE.tick() }
            guarded("SpiritBearModule") { SpiritBearModule.INSTANCE.tick() }
            guarded("WitherDragonsModule") { WitherDragonsModule.INSTANCE.tick() }
            guarded("KingRelicModule") { KingRelicModule.INSTANCE.tick() }
            guarded("DragonStackAimerModule") { DragonStackAimerModule.INSTANCE.tick() }
            guarded("TerminalSolverModule") { TerminalSolverModule.INSTANCE.tick() }
            guarded("AutoTermsModule") { AutoTermsModule.INSTANCE.tick() }
            guarded("CursorTrackerModule") { CursorTrackerModule.INSTANCE.tick() }
            guarded("StorageOverlayModule") { StorageOverlayModule.INSTANCE.tick() }
            guarded("LeverAimAssistModule") { LeverAimAssistModule.INSTANCE.tick() }
            guarded("AutoSimonSaysModule") { AutoSimonSaysModule.INSTANCE.tick() }
            guarded("AutoI4Module") { AutoI4Module.INSTANCE.tick() }
            guarded("AutoMaskModule") { AutoMaskModule.INSTANCE.tick() }
            guarded("RareDropRatModule") { RareDropRatModule.INSTANCE.tick() }
            guarded("RareDropEffectModule") { geiler.addons.client.module.impl.RareDropEffectModule.INSTANCE.tick() }
            guarded("AutoCroesusModule") { AutoCroesusModule.INSTANCE.tick() }
            guarded("PriceDisplayModule") { PriceDisplayModule.INSTANCE.tick() }
            guarded("ItemListModule") { ItemListModule.INSTANCE.tick() }
            guarded("DungeonBloodCampModule") { DungeonBloodCampModule.INSTANCE.tick(client, clientTick, System.nanoTime()) }
            guarded("updateOdinClientObservations") { updateOdinClientObservations(client) }
            guarded("DungeonRoomOverlayModule") { DungeonRoomOverlayModule.INSTANCE.tick() }
            guarded("DungeonRoomAlertModule") { DungeonRoomAlertModule.INSTANCE.tick() }
            guarded("DungeonKeyPickupModule") { DungeonKeyPickupModule.INSTANCE.tick() }
            guarded("SecretCountModule") { SecretCountModule.INSTANCE.tick() }
            guarded("SecretRoutesModule") { SecretRoutesModule.INSTANCE.tick(client) }
            guarded("SecretClickedFeedback") { geiler.addons.client.dungeon.SecretClickedFeedback.tick(client) }
            guarded("SafariBiome") { SafariBiome.tick() }
            guarded("UpdateChecker") { UpdateChecker.tick() }
            guarded("I4HelperModule") { I4HelperModule.INSTANCE.tick() }
            guarded("ExperimentSolverModule") { ExperimentSolverModule.INSTANCE.tick() }
            guarded("AutoExperimentsModule") { AutoExperimentsModule.INSTANCE.tick() }
            guarded("EnchantColorsModule") { EnchantColorsModule.INSTANCE.tick() }
            guarded("MissingEnchantsModule") { MissingEnchantsModule.INSTANCE.tick() }
            guarded("InventoryHudModule") { InventoryHudModule.INSTANCE.tick() }
            guarded("TikiHelperModule") { TikiHelperModule.INSTANCE.tick() }
            guarded("SafariFloorDropsModule") { SafariFloorDropsModule.INSTANCE.tick() }
            guarded("HideyhoFinderModule") { HideyhoFinderModule.INSTANCE.tick() }
            guarded("ForagingHighlightsModule") { ForagingHighlightsModule.INSTANCE.tick() }
            guarded("TemplePuzzlesModule") { TemplePuzzlesModule.INSTANCE.tick() }
            guarded("TunerSolverModule") { TunerSolverModule.INSTANCE.tick() }
            guarded("SweepOverlayModule") { SweepOverlayModule.INSTANCE.tick() }
            guarded("SparklingCritterModule") { SparklingCritterModule.INSTANCE.tick() }
            guarded("CritterSafari") { CritterSafari.tick() }
            guarded("CritterTrackerModule") { CritterTrackerModule.INSTANCE.diagnose() }
            guarded("CritterMarkersModule") { CritterMarkersModule.INSTANCE.tick() }
            guarded("CritterMarkersModule") { CritterMarkersModule.INSTANCE.diagnose() }
            guarded("CritterAlertsModule") { CritterAlertsModule.INSTANCE.diagnose() }
            guarded("CapsuleTargets") { CapsuleTargets.tick() }
            guarded("CapsulePredictModule") { CapsulePredictModule.INSTANCE.diagnose() }
            guarded("CritterPredictModule") { CritterPredictModule.INSTANCE.tick() }
            guarded("SafariMapModule") { SafariMapModule.INSTANCE.diagnose() }
            guarded("QueenAntAlertModule") { QueenAntAlertModule.INSTANCE.tick() }
            guarded("BlueJayEspModule") { BlueJayEspModule.INSTANCE.tick() }
            guarded("LassoModule") { LassoModule.INSTANCE.tick() }
            guarded("PestHighlighterModule") { PestHighlighterModule.INSTANCE.tick() }
            guarded("CarnivalModule") { CarnivalModule.INSTANCE.tick() }
            guarded("CollectionTrackerModule") { CollectionTrackerModule.INSTANCE.tick() }
            guarded("ItemGainFeed") { ItemGainFeed.tick() }
            for (module in ProfitTrackers.all) guarded(module.key) { module.tick() }
            guarded("ProfitPrices") { ProfitTrackers.demandPrices() }
            guarded("SpotifyModule") { SpotifyModule.INSTANCE.tick() }
            guarded("DiscordChatModule") { geiler.addons.client.module.impl.DiscordChatModule.INSTANCE.tick() }
            guarded("ConfigSyncModule") { geiler.addons.client.module.impl.ConfigSyncModule.INSTANCE.tick() }
            guarded("FriendsAutofill") { geiler.addons.client.friends.FriendsAutofill.tick() }
            guarded("CallAutofill") { geiler.addons.client.friends.CallAutofill.tick() }
            guarded("MarketAutofill") { geiler.addons.client.friends.MarketAutofill.tick() }
            guarded("ScreenShortcuts") { geiler.addons.client.gui.ScreenShortcuts.tick() }
            guarded("PetCandyOverlay") { geiler.addons.client.gui.PetCandyOverlay.tick() }
            guarded("SkillLevelOverlay") { geiler.addons.client.gui.SkillLevelOverlay.tick() }
            guarded("DojoHelperModule") { DojoHelperModule.INSTANCE.tick() }
            if (SlayerBossHighlightModule.INSTANCE.isEnabled() || EndermanSlayerModule.INSTANCE.isEnabled() ||
                BlazeSlayerModule.INSTANCE.isEnabled() || VampireSlayerModule.INSTANCE.isEnabled() ||
                geiler.addons.client.module.impl.WolfSlayerRecorderModule.INSTANCE.isEnabled() ||
                geiler.addons.client.module.impl.WolfSlayerModule.INSTANCE.isEnabled() ||
                SlayerAlertsModule.INSTANCE.isEnabled() || SlayerHudModule.INSTANCE.isEnabled() ||
                geiler.addons.client.module.impl.DamageIndicatorModule.INSTANCE.isEnabled()
            ) {
                SlayerBossTracker.tick(
                    if (SlayerBossHighlightModule.INSTANCE.isEnabled()) SlayerBossHighlightModule.INSTANCE.trackerRange() else 48.0,
                )
            }
            guarded("SlayerBossHighlightModule") { SlayerBossHighlightModule.INSTANCE.tick() }
            guarded("EndermanSlayerModule") { EndermanSlayerModule.INSTANCE.tick() }
            guarded("BlazeSlayerModule") { BlazeSlayerModule.INSTANCE.tick() }
            guarded("VampireSlayerModule") { VampireSlayerModule.INSTANCE.tick() }
            guarded("WolfSlayerRecorderModule") { geiler.addons.client.module.impl.WolfSlayerRecorderModule.INSTANCE.tick() }
            guarded("WolfSlayerModule") { geiler.addons.client.module.impl.WolfSlayerModule.INSTANCE.tick() }
            guarded("SlayerAlertsModule") { SlayerAlertsModule.INSTANCE.tick() }
            guarded("SlayerHudModule") { SlayerHudModule.INSTANCE.tick() }
            guarded("CropFeverTimerModule") { CropFeverTimerModule.INSTANCE.tick() }
            guarded("HideAllParticlesModule") { HideAllParticlesModule.INSTANCE.tick() }
            guarded("HidePlayersModule") { HidePlayersModule.INSTANCE.tick() }
            guarded("HideF7BossSoundsModule") { HideF7BossSoundsModule.INSTANCE.tick() }
            guarded("SoundHiderModule") { SoundHiderModule.INSTANCE.tick() }
            guarded("BiggerSecretHitboxesModule") { BiggerSecretHitboxesModule.INSTANCE.tick() }
            guarded("HuntingMethodsModule") { HuntingMethodsModule.INSTANCE.tick() }
            guarded("ShardFusionModule") { geiler.addons.client.module.impl.ShardFusionModule.INSTANCE.tick() }
            guarded("DungeonAutoSplitModule") { DungeonAutoSplitModule.INSTANCE.tick() }
            guarded("BazaarBuyPresetsModule") { BazaarBuyPresetsModule.INSTANCE.tick() }
            guarded("HideSpamModule") { HideSpamModule.INSTANCE.tick() }
            guarded("SphinxSolverModule") { geiler.addons.client.module.impl.SphinxSolverModule.INSTANCE.tick() }
            guarded("ChatStackingModule") { geiler.addons.client.module.impl.ChatStackingModule.INSTANCE.tick() }
            guarded("ScreenshotCopyModule") { geiler.addons.client.module.impl.ScreenshotCopyModule.INSTANCE.tick() }
            guarded("AttributeMenuHelperModule") { geiler.addons.client.module.impl.AttributeMenuHelperModule.INSTANCE.tick() }
            guarded("HuntingBoxValueModule") { geiler.addons.client.module.impl.HuntingBoxValueModule.INSTANCE.tick() }
            guarded("CurrencyValueModule") { geiler.addons.client.module.impl.CurrencyValueModule.INSTANCE.tick() }
            guarded("AccessoryHelperModule") { geiler.addons.client.module.impl.AccessoryHelperModule.INSTANCE.tick() }
            guarded("ContainerValueModule") { geiler.addons.client.module.impl.ContainerValueModule.INSTANCE.tick() }
            guarded("BazaarModule") { geiler.addons.client.module.impl.BazaarModule.INSTANCE.tick() }
            guarded("BazaarVolumeModule") { geiler.addons.client.module.impl.BazaarVolumeModule.INSTANCE.tick() }
            guarded("AutoClickerModule") { geiler.addons.client.module.impl.AutoClickerModule.INSTANCE.tick() }
            guarded("TriggerBotModule") { geiler.addons.client.module.impl.TriggerBotModule.INSTANCE.tick() }
            guarded("BossBarPercentModule") { BossBarPercentModule.INSTANCE.tick() }
            guarded("SnapTapModule") { SnapTapModule.INSTANCE.tick(clientTick) }
            guarded("AutoSprintModule") { AutoSprintModule.INSTANCE.tick() }
            guarded("FullbrightModule") { FullbrightModule.INSTANCE.tick() }
            guarded("CustomMainMenuModule") { CustomMainMenuModule.INSTANCE.tick() }
            guarded("BlockOverlayModule") { BlockOverlayModule.INSTANCE.tick() }
            guarded("ScrollableTooltipModule") { ScrollableTooltipModule.INSTANCE.tick() }
            guarded("FreecamModule") { FreecamModule.INSTANCE.tick() }
            guarded("NoRenderModule") { NoRenderModule.INSTANCE.tick() }
            guarded("ArmorTransparencyModule") { ArmorTransparencyModule.INSTANCE.tick() }
            guarded("IslandLodModule") { IslandLodModule.INSTANCE.tick() }
            guarded("WorldPaintModule") { WorldPaintModule.INSTANCE.tick() }
            guarded("LegacyTexturesModule") { LegacyTexturesModule.INSTANCE.tick() }
            guarded("AnimationFixModule") { AnimationFixModule.INSTANCE.tick() }
            guarded("DoubleUseFixModule") { DoubleUseFixModule.INSTANCE.tick() }
            guarded("DisconnectFixModule") { DisconnectFixModule.INSTANCE.tick() }
            guarded("DontPlaceSkullsModule") { DontPlaceSkullsModule.INSTANCE.tick() }
            guarded("ItemCooldownsModule") { ItemCooldownsModule.INSTANCE.tick() }
            guarded("GyroWandModule") { GyroWandModule.INSTANCE.tick() }
            guarded("MimicAnnouncerModule") { MimicAnnouncerModule.INSTANCE.tick() }
            guarded("WaypointsModule") { WaypointsModule.INSTANCE.tick() }
            guarded("ChatWaypointsModule") { ChatWaypointsModule.INSTANCE.tick() }
            guarded("BlessingDisplayModule") { BlessingDisplayModule.INSTANCE.tick() }
            guarded("TerminalEspModule") { TerminalEspModule.INSTANCE.tick() }
            guarded("MelodyMessageModule") { MelodyMessageModule.INSTANCE.tick() }
            guarded("TrappedChestEspModule") { TrappedChestEspModule.INSTANCE.tick() }
            guarded("ArrowAlignModule") { ArrowAlignModule.INSTANCE.tick() }
            guarded("SimonSaysModule") { SimonSaysModule.INSTANCE.tick() }
            guarded("CroesusModule") { CroesusModule.INSTANCE.tick() }
            guarded("ChestRollModule") { ChestRollModule.INSTANCE.tick() }
            guarded("SpeedDisplayModule") { SpeedDisplayModule.INSTANCE.tick() }
            guarded("QuiverDisplayModule") { QuiverDisplayModule.INSTANCE.tick() }
            guarded("InventoryCaptureModule") { InventoryCaptureModule.INSTANCE.tick() }
            guarded("KuudraState") { KuudraState.tick() }
            guarded("KuudraInfoModule") { KuudraInfoModule.INSTANCE.tick() }
            guarded("PearlWaypointsModule") { PearlWaypointsModule.INSTANCE.tick() }
            guarded("KuudraWaypointsModule") { KuudraWaypointsModule.INSTANCE.tick() }
            guarded("DangerZoneAlertModule") { DangerZoneAlertModule.INSTANCE.tick() }
            guarded("SupplyHelperModule") { SupplyHelperModule.INSTANCE.tick() }
            guarded("BuildHelperModule") { BuildHelperModule.INSTANCE.tick() }
            guarded("CommandKeybindsModule") { CommandKeybindsModule.INSTANCE.tick() }
            guarded("GardenCommandKeybindsModule") { GardenCommandKeybindsModule.INSTANCE.tick() }
            guarded("MouseLockModule") { MouseLockModule.INSTANCE.tick() }
            guarded("RareCropTitleModule") { RareCropTitleModule.INSTANCE.tick() }
            guarded("ComposterDisplayModule") { ComposterDisplayModule.INSTANCE.tick() }
            guarded("CropMilestonesModule") { geiler.addons.client.module.impl.CropMilestonesModule.INSTANCE.tick() }
            guarded("PestApi") { geiler.addons.client.farming.PestApi.tick() }
            guarded("PestSpawnModule") { geiler.addons.client.module.impl.PestSpawnModule.INSTANCE.tick() }
            guarded("PestFinderModule") { geiler.addons.client.module.impl.PestFinderModule.INSTANCE.tick() }
            guarded("PestTimerModule") { geiler.addons.client.module.impl.PestTimerModule.INSTANCE.tick() }
            guarded("SprayModule") { geiler.addons.client.module.impl.SprayModule.INSTANCE.tick() }
            guarded("BonusChanceDisplayModule") { geiler.addons.client.module.impl.BonusChanceDisplayModule.INSTANCE.tick() }
            guarded("PestTrapModule") { geiler.addons.client.module.impl.PestTrapModule.INSTANCE.tick() }
            guarded("StereoHarmonyModule") { geiler.addons.client.module.impl.StereoHarmonyModule.INSTANCE.tick() }
            guarded("MantidKillDisplayModule") { geiler.addons.client.module.impl.MantidKillDisplayModule.INSTANCE.tick() }
            guarded("CompactTabListModule") { geiler.addons.client.module.impl.CompactTabListModule.INSTANCE.tick() }
            guarded("GardenKeybindsModule") { GardenKeybindsModule.INSTANCE.tick() }
            guarded("VisitorShoppingListModule") { VisitorShoppingListModule.INSTANCE.tick() }
            guarded("GreenhouseHelperModule") { GreenhouseHelperModule.INSTANCE.tick() }
            guarded("VisitorMessageHiderModule") { VisitorMessageHiderModule.INSTANCE.tick() }
            guarded("GardenPlotsOverlayModule") { GardenPlotsOverlayModule.INSTANCE.tick() }
            guarded("FishingBobberTimerModule") { FishingBobberTimerModule.INSTANCE.tick() }
            guarded("FishingHookDisplayModule") { FishingHookDisplayModule.INSTANCE.tick() }
            guarded("FishingBaitModule") { FishingBaitModule.INSTANCE.tick() }
            guarded("SeaCreatureAlertModule") { SeaCreatureAlertModule.INSTANCE.tick() }
            guarded("SeaCreatureCapModule") { SeaCreatureCapModule.INSTANCE.tick() }
            guarded("GeyserFishingModule") { GeyserFishingModule.INSTANCE.tick() }
            guarded("AshfangHelperModule") { AshfangHelperModule.INSTANCE.tick() }
            guarded("AccountSwitcherModule") { AccountSwitcherModule.INSTANCE.tick() }
            guarded("SessionLoginModule") { geiler.addons.client.module.impl.SessionLoginModule.INSTANCE.tick() }
            guarded("VideoPanelModule") { VideoPanelModule.INSTANCE.tick() }
            guarded("ReputationHelperModule") { ReputationHelperModule.INSTANCE.tick() }
            guarded("MatriarchHelperModule") { MatriarchHelperModule.INSTANCE.tick() }
            guarded("HotspotRadarModule") { HotspotRadarModule.INSTANCE.tick() }
            guarded("DianaCore") { geiler.addons.client.diana.DianaCore.tick() }
            guarded("DianaBurrowsModule") { geiler.addons.client.module.impl.DianaBurrowsModule.INSTANCE.tick() }
            guarded("DianaWarpModule") { geiler.addons.client.module.impl.DianaWarpModule.INSTANCE.tick() }
            guarded("DianaMobs") { geiler.addons.client.diana.DianaMobs.tick() }
            guarded("DianaMobHighlightModule") { geiler.addons.client.module.impl.DianaMobHighlightModule.INSTANCE.tick() }
            guarded("DianaMobSharingModule") { geiler.addons.client.module.impl.DianaMobSharingModule.INSTANCE.tick() }
            guarded("RareMobSpawnModule") { geiler.addons.client.module.impl.RareMobSpawnModule.INSTANCE.tick() }
            guarded("MiningCommissionsModule") { MiningCommissionsModule.INSTANCE.tick() }
            guarded("TabWidgetModule") { TabWidgetModule.INSTANCE.tick() }
            guarded("MiningPowderModule") { MiningPowderModule.INSTANCE.tick() }
            guarded("HotmTreeHelperModule") { HotmTreeHelperModule.INSTANCE.tick() }
            guarded("HotfTreeHelperModule") { HotfTreeHelperModule.INSTANCE.tick() }
            guarded("PartyFinderListingsModule") { PartyFinderListingsModule.INSTANCE.tick() }
            guarded("PowderChestModule") { PowderChestModule.INSTANCE.tick() }
            guarded("MineshaftTimerModule") { MineshaftTimerModule.INSTANCE.tick() }
            guarded("MetalDetectorModule") { MetalDetectorModule.INSTANCE.tick() }
            guarded("GlaciteGuideModule") { GlaciteGuideModule.INSTANCE.tick() }
            guarded("HeatAndColdModule") { HeatAndColdModule.INSTANCE.tick() }
            guarded("CrystalHollowsHelperModule") { CrystalHollowsHelperModule.INSTANCE.tick() }
            guarded("GoblinHighlighterModule") { GoblinHighlighterModule.INSTANCE.tick() }
            guarded("RareMobHighlighterModule") { RareMobHighlighterModule.INSTANCE.tick() }
            guarded("DamageIndicatorModule") { geiler.addons.client.module.impl.DamageIndicatorModule.INSTANCE.tick() }
            guarded("WormholeFinderModule") { geiler.addons.client.module.impl.WormholeFinderModule.INSTANCE.tick() }
            guarded("HideDamageSplashModule") { geiler.addons.client.module.impl.HideDamageSplashModule.INSTANCE.tick() }
            guarded("CocoonAlertModule") { geiler.addons.client.module.impl.CocoonAlertModule.INSTANCE.tick() }
            guarded("LegionDisplayModule") { LegionDisplayModule.INSTANCE.tick() }
            guarded("LootshareRangeModule") { LootshareRangeModule.INSTANCE.tick() }
            guarded("EquipmentInInventoryModule") { EquipmentInInventoryModule.INSTANCE.tick() }
            guarded("DeviceSimService") { geiler.addons.client.sim.DeviceSimService.tick() }
            guarded("MiningEventsModule") { MiningEventsModule.INSTANCE.tick() }
            guarded("MiningSolversModule") { MiningSolversModule.INSTANCE.tick() }
            guarded("CorpseFinderModule") { CorpseFinderModule.INSTANCE.tick() }
            guarded("LavaReplacementModule") { LavaReplacementModule.INSTANCE.tick() }
            guarded("GhostVisionModule") { GhostVisionModule.INSTANCE.tick() }
            guarded("TerracottaTimerModule") { TerracottaTimerModule.INSTANCE.tick() }
            guarded("WardrobeKeybindsModule") { WardrobeKeybindsModule.INSTANCE.tick() }
            guarded("LoadoutKeybindsModule") { LoadoutKeybindsModule.INSTANCE.tick() }
            guarded("FusionKeybindsModule") { FusionKeybindsModule.INSTANCE.tick() }
            guarded("PetKeybindsModule") { PetKeybindsModule.INSTANCE.tick() }
            guarded("SpringBootsModule") { SpringBootsModule.INSTANCE.tick() }
            guarded("RagnarockModule") { RagnarockModule.INSTANCE.tick() }
            guarded("SimModules") { SimModules.tick() }
            guarded("EtherwarpModule") { EtherwarpModule.INSTANCE.tick() }
            guarded("RotationEngineModule") { RotationEngineModule.INSTANCE.tick() }
            guarded("HumanRecorderModule") { HumanRecorderModule.INSTANCE.tick() }
            guarded("DungeonAutoRecordModule") { geiler.addons.client.module.impl.DungeonAutoRecordModule.INSTANCE.tick() }
            guarded("MacroRuntime") { MacroRuntime.tick() }
            guarded("LobbyTargetWatchModule") { LobbyTargetWatchModule.INSTANCE.tick() }
            guarded("UtilityTimerModule") { UtilityTimerModule.INSTANCE.tick() }
            guarded("PlayerNamesModule") { PlayerNamesModule.INSTANCE.tick() }
            guarded("PlayerSizeModule") { PlayerSizeModule.INSTANCE.tick() }
            guarded("CosmeticsModule") { CosmeticsModule.INSTANCE.tick() }
            guarded("ScoreboardBackend") { ScoreboardBackend.tick(client) }
            guarded("MobHighlightModule") { MobHighlightModule.INSTANCE.tick() }
            guarded("DungeonMobEspModule") { DungeonMobEspModule.INSTANCE.tick() }
            guarded("DungeonBossEspModule") { DungeonBossEspModule.INSTANCE.tick() }
            guarded("DungeonClassEspModule") { DungeonClassEspModule.INSTANCE.tick() }
            guarded("PlayerEspModule") { PlayerEspModule.INSTANCE.tick() }
            guarded("ItemRarityBackgroundsModule") { ItemRarityBackgroundsModule.INSTANCE.tick() }
            guarded("AnyRenameModule") { geiler.addons.client.module.impl.AnyRenameModule.INSTANCE.tick() }
            guarded("NoCursorResetModule") { NoCursorResetModule.INSTANCE.tick() }
            guarded("WindowIconController") { WindowIconController.sync(GeneralModule.INSTANCE.customWindowIcon().value()) }
            guarded("AliasesModule") { AliasesModule.INSTANCE.tick() }
            guarded("InstanceRequeueModule") { InstanceRequeueModule.INSTANCE.tick() }
            guarded("TrailModule") { TrailModule.INSTANCE.tick() }
            guarded("NoLoadingScreenModule") { NoLoadingScreenModule.INSTANCE.tick() }
            guarded("FastSkyblockModule") { FastSkyblockModule.INSTANCE.tick() }
            guarded("BlockEspModule") { BlockEspModule.INSTANCE.tick() }
            guarded("InventoryButtonsModule") { InventoryButtonsModule.INSTANCE.tick() }
            // Release a chat line held while deciding whether it opened a gift block.
            guarded("TreeNotifierModule") { TreeNotifierModule.INSTANCE.tick() }
            guarded("MacrosModule") { MacrosModule.INSTANCE.tick() }
            guarded("DungeonGuideStore") { DungeonGuideStore.tick() }
            guarded("ScoreboardModule") { ScoreboardModule.INSTANCE.tick(client) }
            guarded("PlayerInventoryControlsModule") { PlayerInventoryControlsModule.INSTANCE.tickDiagnostics() }
            guarded("ContestTimerHudModule") { ContestTimerHudModule.INSTANCE.tick() }
            guarded("PerformanceHudModule") { PerformanceHudModule.INSTANCE.tick() }
            guarded("ModuleManager") { ModuleManager.endClientTick() }
            guarded("ModConfig") { ModConfig.flushIfDirty() }
            guarded("SyncService") { geiler.addons.client.sync.SyncService.tick() }
        }

        ClientLifecycleEvents.CLIENT_STOPPING.register { _ ->
            MacroRunner.cancel("client stopping")
            DungeonMobEspModule.INSTANCE.clearDungeonMinibossProfiles()
            DungeonStatsService.close()
            ModConfig.flushNow()
            DungeonGuideStore.flush()
            ScoreboardBackend.flush()
            StorageOverlayModule.INSTANCE.flush()
            CollectionTrackerModule.INSTANCE.persistNow()
            ProfitTrackers.persist()
            geiler.addons.client.party.ShitterListService.persist()
            // Slot bindings and locks are written by a background thread; write them before the game exits.
            PlayerInventoryControls.INSTANCE.flush()
            SpotifyModule.INSTANCE.shutdown()
            WorldPaintStore.saveAll()
            // Drain queued writes from feature-local stores and caches.
            ClientJsonFile.flush()
            // After every store is on disk, so the uploads carry the final state.
            geiler.addons.client.sync.SyncService.uploadOnClose()
            geiler.addons.client.config.ConfigSync.pushOnClose()
            GeilerAddonsLog.close()
        }

        ClientPlayConnectionEvents.DISCONNECT.register { handler, client ->
            client.execute { MacroRunner.cancel("disconnected") }
            ChatCommandReplyBackend.clear()
            StorageOverlayModule.INSTANCE.onDisconnect(handler.registryAccess())
            client.execute { geiler.addons.client.sim.DeviceSimService.stop("disconnected") }
            DungeonLividHighlight.clear(null)
            DungeonMobEspModule.INSTANCE.clearDungeonMinibossProfiles()
            DungeonAssistModule.INSTANCE.resetAfterDisconnect(handler, client)
            SlayerBossTracker.reset()
            ScoreboardBackend.tick(null)
            val finishDisconnect = Runnable {
                lastClientLevel = null
                ModuleManager.dispatchDisconnect()
            }
            ClientThread.run(finishDisconnect)
        }

        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            val scope = WorldRenderBuffer.bind(context.submitNodeCollector())
            try {
                DungeonAssistModule.INSTANCE.render(context)
                DungeonBloodCampModule.INSTANCE.render(context)
                I4HelperModule.INSTANCE.render(context)
                TikiHelperModule.INSTANCE.render(context)
                SafariFloorDropsModule.INSTANCE.render(context)
                HideyhoFinderModule.INSTANCE.render(context)
                ForagingHighlightsModule.INSTANCE.render(context)
                TemplePuzzlesModule.INSTANCE.render(context)
                SweepOverlayModule.INSTANCE.render(context)
                SparklingCritterModule.INSTANCE.render(context)
                QueenAntAlertModule.INSTANCE.render(context)
                BlueJayEspModule.INSTANCE.render(context)
                CritterMarkersModule.INSTANCE.render(context)
                CapsulePredictModule.INSTANCE.render(context)
                CritterPredictModule.INSTANCE.render(context)
                SeaCreatureAlertModule.INSTANCE.render(context)
                GeyserFishingModule.INSTANCE.render(context)
                AshfangHelperModule.INSTANCE.render(context)
                ReputationHelperModule.INSTANCE.render(context)
                MatriarchHelperModule.INSTANCE.render(context)
                HotspotRadarModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.DianaBurrowsModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.DianaMobHighlightModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.DianaMobSharingModule.INSTANCE.render(context)
                PowderChestModule.INSTANCE.render(context)
                CorpseFinderModule.INSTANCE.render(context)
                MetalDetectorModule.INSTANCE.render(context)
                GlaciteGuideModule.INSTANCE.render(context)
                GoblinHighlighterModule.INSTANCE.render(context)
                RareMobHighlighterModule.INSTANCE.render(context)
                LegionDisplayModule.INSTANCE.render(context)
                LootshareRangeModule.INSTANCE.render(context)
                CrystalHollowsHelperModule.INSTANCE.render(context)
                MiningSolversModule.INSTANCE.render(context)
                PestHighlighterModule.INSTANCE.render(context)
                DungeonHelperModule.INSTANCE.render(context)
                BoxDoorsModule.INSTANCE.render(context)
                DungeonKeyPickupModule.INSTANCE.render(context)
                WaypointsModule.INSTANCE.render(context)
                ChatWaypointsModule.INSTANCE.render(context)
                TerminalEspModule.INSTANCE.render(context)
                TrappedChestEspModule.INSTANCE.render(context)
                KuudraInfoModule.INSTANCE.render(context)
                PearlWaypointsModule.INSTANCE.render(context)
                KuudraWaypointsModule.INSTANCE.render(context)
                SupplyHelperModule.INSTANCE.render(context)
                BuildHelperModule.INSTANCE.render(context)
                SimonSaysModule.INSTANCE.render(context)
                GhostVisionModule.INSTANCE.render(context)
                SecretRoutesModule.INSTANCE.renderWorld(context)
                geiler.addons.client.module.impl.DungeonAutoRecordModule.INSTANCE.render(context)
                geiler.addons.client.dungeon.SecretClickedFeedback.render(context)
                geiler.addons.client.module.impl.WormholeFinderModule.INSTANCE.render(context)
                GreenhouseHelperModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.PestFinderModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.SprayModule.INSTANCE.render(context)
                DungeonLividHighlight.render(context)
                MobHighlightModule.INSTANCE.render(context)
                DungeonMobEspModule.INSTANCE.render(context)
                DungeonBossEspModule.INSTANCE.render(context)
                SlayerBossHighlightModule.INSTANCE.render(context)
                EndermanSlayerModule.INSTANCE.render(context)
                BlazeSlayerModule.INSTANCE.render(context)
                VampireSlayerModule.INSTANCE.render(context)
                geiler.addons.client.module.impl.WolfSlayerModule.INSTANCE.render(context)
                DungeonClassEspModule.INSTANCE.render(context)
                PlayerEspModule.INSTANCE.render(context)
                TrailModule.INSTANCE.render(context)
                BlockEspModule.INSTANCE.render(context)
                BlockOverlayModule.INSTANCE.render(context)
                GyroWandModule.INSTANCE.render(context)
                SpringBootsModule.INSTANCE.render(context)
                WitherDragonsModule.INSTANCE.render(context)
                KingRelicModule.INSTANCE.render(context)
                DragonStackAimerModule.INSTANCE.render(context)
                CarnivalModule.INSTANCE.render(context)
                DojoHelperModule.INSTANCE.render(context)
            } finally {
                scope.close()
            }
        }
        HudElementRegistry.addFirst(GeilerAddons.id("projected_label_frame")) { _, _ ->
            ProjectedLabelRenderer.beginFrame()
        }
        // Compact Tab List with Toggle Tab draws while toggled on, not only while the key is held.
        HudElementRegistry.addLast(GeilerAddons.id("compact_tab_list")) { graphics, _ ->
            guarded("CompactTabListModule") { geiler.addons.client.module.impl.CompactTabListModule.INSTANCE.renderToggled(graphics) }
        }
        // Projected solver labels use the HUD because 26.2 has no applicable in-world text stage.
        val hudLabelLayers: List<Pair<String, (GuiGraphicsExtractor) -> Unit>> = listOf(
            "chest_roll_test" to { graphics -> ChestRollModule.INSTANCE.renderHud(graphics) },
            "wither_dragon_labels" to { graphics -> WitherDragonsModule.INSTANCE.renderHud(graphics) },
            "tiki_labels" to { graphics -> TikiHelperModule.INSTANCE.renderHud(graphics) },
            "rare_drop_rat" to { graphics -> RareDropRatModule.INSTANCE.renderHud(graphics) },
            "rare_drop_effect" to { graphics -> geiler.addons.client.module.impl.RareDropEffectModule.INSTANCE.renderHud(graphics) },
            "terracotta_labels" to { graphics -> TerracottaTimerModule.INSTANCE.renderHud(graphics) },
            "blood_camp_labels" to { graphics -> DungeonBloodCampModule.INSTANCE.renderHud(graphics) },
            "livid_timer_labels" to { graphics -> DungeonAssistModule.INSTANCE.renderLividHud(graphics) },
            "water_board_labels" to { graphics -> DungeonAssistModule.INSTANCE.renderHud(graphics) },
            "dungeon_guide_labels" to { graphics -> DungeonHelperModule.INSTANCE.renderHud(graphics) },
            "mob_highlight_labels" to { graphics -> MobHighlightModule.INSTANCE.renderHud(graphics) },
            "rare_mob_labels" to { graphics ->
                RareMobHighlighterModule.INSTANCE.renderHud(graphics)
                LootshareRangeModule.INSTANCE.renderHud(graphics)
                geiler.addons.client.module.impl.DamageIndicatorModule.INSTANCE.renderHud(graphics)
                geiler.addons.client.module.impl.WormholeFinderModule.INSTANCE.renderHud(graphics)
                geiler.addons.client.module.impl.PestFinderModule.INSTANCE.renderHud(graphics)
                geiler.addons.client.module.impl.CocoonAlertModule.INSTANCE.renderHud(graphics)
            },
            "dungeon_mob_esp" to { graphics -> DungeonMobEspModule.INSTANCE.renderHud(graphics) },
            "ashfang_labels" to { graphics -> AshfangHelperModule.INSTANCE.renderHud(graphics) },
            "reputation_labels" to { graphics -> ReputationHelperModule.INSTANCE.renderHud(graphics) },
            "carnival_labels" to { graphics ->
                CarnivalModule.INSTANCE.renderHud(graphics)
                DojoHelperModule.INSTANCE.renderHud(graphics)
            },
            "enderman_slayer_labels" to { graphics ->
                EndermanSlayerModule.INSTANCE.renderHud(graphics)
                geiler.addons.client.module.impl.WolfSlayerModule.INSTANCE.renderHud(graphics)
            },
            "dungeon_class_esp_titles" to { graphics -> DungeonClassEspModule.INSTANCE.renderHud(graphics) },
            "player_esp_labels" to { graphics -> PlayerEspModule.INSTANCE.renderHud(graphics) },
            "block_esp_labels" to { graphics -> BlockEspModule.INSTANCE.renderHud(graphics) },
            "foraging_highlight_labels" to { graphics -> ForagingHighlightsModule.INSTANCE.renderHud(graphics) },
            "temple_puzzle_labels" to { graphics -> TemplePuzzlesModule.INSTANCE.renderHud(graphics) },
            "sparkling_labels" to { graphics -> SparklingCritterModule.INSTANCE.renderHud(graphics) },
            "hunting_target_labels" to { graphics ->
                QueenAntAlertModule.INSTANCE.renderHud(graphics)
                BlueJayEspModule.INSTANCE.renderHud(graphics)
            },
            "critter_marker_labels" to { graphics -> CritterMarkersModule.INSTANCE.renderHud(graphics) },
            "hotspot_radar_labels" to { graphics -> HotspotRadarModule.INSTANCE.renderHud(graphics) },
            "diana_burrow_labels" to { graphics -> geiler.addons.client.module.impl.DianaBurrowsModule.INSTANCE.renderHud(graphics) },
            "diana_mob_labels" to { graphics ->
                geiler.addons.client.diana.DianaMobs.renderFloating(graphics)
                geiler.addons.client.module.impl.DianaMobSharingModule.INSTANCE.renderHud(graphics)
            },
            "powder_chest_labels" to { graphics -> PowderChestModule.INSTANCE.renderHud(graphics) },
            "corpse_finder_labels" to { graphics -> CorpseFinderModule.INSTANCE.renderHud(graphics) },
            "metal_detector_labels" to { graphics -> MetalDetectorModule.INSTANCE.renderHud(graphics) },
            "glacite_guide_labels" to { graphics -> GlaciteGuideModule.INSTANCE.renderHud(graphics) },
            "mining_solver_labels" to { graphics -> MiningSolversModule.INSTANCE.renderHud(graphics) },
            "crystal_hollows_labels" to { graphics -> CrystalHollowsHelperModule.INSTANCE.renderHud(graphics) },
            "heat_and_cold_overlay" to { graphics -> HeatAndColdModule.INSTANCE.renderHud(graphics) },
            "pest_highlighter_labels" to { graphics -> PestHighlighterModule.INSTANCE.renderHud(graphics) },
            "secret_route_labels" to { graphics -> SecretRoutesModule.INSTANCE.renderLabels(graphics) },
            "waypoint_labels" to { graphics ->
                WaypointsModule.INSTANCE.renderHud(graphics)
                ChatWaypointsModule.INSTANCE.renderHud(graphics)
                ArrowAlignModule.INSTANCE.renderHud(graphics)
            },
        )
        for ((layerId, draw) in hudLabelLayers) {
            HudElementRegistry.addLast(GeilerAddons.id(layerId)) { graphics, _ -> draw(graphics) }
        }
        HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR, GeilerAddons.id("hud_elements_behind")) { graphics, _ ->
            HudManager.renderBehindVanilla(graphics)
        }
        HudElementRegistry.addLast(GeilerAddons.id("hud_elements")) { graphics, _ ->
            HudManager.render(graphics)
        }
        HudElementRegistry.addLast(GeilerAddons.id("macro_title")) { graphics, _ ->
            MacroTitleOverlay.render(graphics)
        }
    }

    companion object {
        /** Registers the same module catalog used at client startup; kept separate for offline checks. */
        @JvmStatic
        fun registerModules() {
            registerModule(DebugModule.INSTANCE)
            registerModule(GeneralModule.INSTANCE)
            registerModule(SlotIdsModule.INSTANCE)
            registerModule(CursorTrackerModule.INSTANCE)
            registerModule(InventoryCaptureModule.INSTANCE)
            registerModule(KuudraInfoModule.INSTANCE)
            registerModule(PearlWaypointsModule.INSTANCE)
            registerModule(SupplyHelperModule.INSTANCE)
            registerModule(KuudraWaypointsModule.INSTANCE)
            registerModule(BuildHelperModule.INSTANCE)
            registerModule(DangerZoneAlertModule.INSTANCE)
            registerModule(CommandKeybindsModule.INSTANCE)
            registerModule(MouseLockModule.INSTANCE)
            registerModule(RareCropTitleModule.INSTANCE)
            registerModule(ComposterDisplayModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.CropMilestonesModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.PestSpawnModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.PestFinderModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.PestTimerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.SprayModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.BonusChanceDisplayModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.PestTrapModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.StereoHarmonyModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.MantidKillDisplayModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.CompactTabListModule.INSTANCE)
            registerModule(GardenKeybindsModule.INSTANCE)
            registerModule(GardenCommandKeybindsModule.INSTANCE)
            registerModule(VisitorShoppingListModule.INSTANCE)
            registerModule(GreenhouseHelperModule.INSTANCE)
            registerModule(VisitorMessageHiderModule.INSTANCE)
            registerModule(GardenPlotsOverlayModule.INSTANCE)
            registerModule(I4HelperModule.INSTANCE)
            registerModule(ExperimentSolverModule.INSTANCE)
            registerModule(AutoExperimentsModule.INSTANCE)
            registerModule(EnchantColorsModule.INSTANCE)
            registerModule(MissingEnchantsModule.INSTANCE)
            registerModule(InventoryHudModule.INSTANCE)
            registerModule(AutoKickModule.INSTANCE)
            registerModule(PartyFinderStatsModule.INSTANCE)
            registerModule(PartyFinderListingsModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.CustomPartyFinderModule.INSTANCE)
            registerModule(DungeonHelperModule.INSTANCE)
            registerModule(BoxDoorsModule.INSTANCE)
            registerModule(DungeonDoorBlockReplacementModule.INSTANCE)
            registerModule(DungeonRoomOverlayModule.INSTANCE)
            registerModule(DungeonRoomAlertModule.INSTANCE)
            registerModule(DungeonKeyPickupModule.INSTANCE)
            registerModule(DungeonPuzzleSolversModule.INSTANCE)
            registerModule(DungeonScorerModule.INSTANCE)
            registerModule(DungeonRunSplitsModule.INSTANCE)
            registerModule(DungeonBloodCampModule.INSTANCE)
            registerModule(DungeonLividSolverModule.INSTANCE)
            registerModule(DungeonInvincibilityTimerModule.INSTANCE)
            registerModule(SpiritLeapMenuModule.INSTANCE)
            registerModule(DungeonTerminalStatsModule.INSTANCE)
            registerModule(DungeonTerminalTitlesModule.INSTANCE)
            registerModule(SecretClickedModule.INSTANCE)
            registerModule(SecretCountModule.INSTANCE)
            registerModule(SecretRoutesModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.SecretRouteRecorderModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DungeonAutoRecordModule.INSTANCE)
            registerModule(TikiHelperModule.INSTANCE)
            registerModule(SafariFloorDropsModule.INSTANCE)
            registerModule(HideyhoFinderModule.INSTANCE)
            registerModule(SparklingCritterModule.INSTANCE)
            registerModule(CritterTrackerModule.INSTANCE)
            registerModule(CritterMarkersModule.INSTANCE)
            registerModule(CritterAlertsModule.INSTANCE)
            registerModule(CapsulePredictModule.INSTANCE)
            registerModule(CritterPredictModule.INSTANCE)
            registerModule(SafariMapModule.INSTANCE)
            registerModule(QueenAntAlertModule.INSTANCE)
            registerModule(BlueJayEspModule.INSTANCE)
            registerModule(LassoModule.INSTANCE)
            registerModule(PestHighlighterModule.INSTANCE)
            registerModule(PestTrackerModule.INSTANCE)
            registerModule(SlayerAlertsModule.INSTANCE)
            registerModule(SlayerHudModule.INSTANCE)
            registerModule(SlayerBossHighlightModule.INSTANCE)
            registerModule(EndermanSlayerModule.INSTANCE)
            registerModule(BlazeSlayerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.WolfSlayerModule.INSTANCE)
            registerModule(VampireSlayerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.WolfSlayerRecorderModule.INSTANCE)
            registerModule(CropFeverTimerModule.INSTANCE)
            registerModule(ChatChannelsModule.INSTANCE)
            registerModule(ChatModule.INSTANCE)
            registerModule(PartyCommandsModule.INSTANCE)
            registerModule(HideAllParticlesModule.INSTANCE)
            registerModule(HidePlayersModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.GamblingModule.INSTANCE)
            registerModule(HideF7BossSoundsModule.INSTANCE)
            registerModule(SoundHiderModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ProfileViewerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.FancyAuctionHouseModule.INSTANCE)
            registerModule(BazaarBuyPresetsModule.INSTANCE)
            registerModule(HideSpamModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.SphinxSolverModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ChatStackingModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ScreenshotCopyModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.AttributeMenuHelperModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.HuntingBoxValueModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.CurrencyValueModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.AccessoryHelperModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ContainerValueModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.HuntingProfitTrackerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.HuntingAxeBlockerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.SlayerProfitTrackerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.BazaarModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.BazaarVolumeModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.AutoClickerModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.TriggerBotModule.INSTANCE)
            registerModule(BossBarPercentModule.INSTANCE)
            registerModule(ItemAnimationsModule.INSTANCE)
            registerModule(LobbyTargetWatchModule.INSTANCE)
            registerModule(PlayerInventoryControlsModule.INSTANCE)
            registerModule(PlayerNamesModule.INSTANCE)
            registerModule(PlayerSizeModule.INSTANCE)
            registerModule(CosmeticsModule.INSTANCE)
            registerModule(ScoreboardModule.INSTANCE)
            registerModule(SystemClockHudModule.INSTANCE)
            registerModule(PerformanceHudModule.INSTANCE)
            registerModule(ThirdPersonCameraModule.INSTANCE)
            registerModule(TreeTrackerModule.INSTANCE)
            registerModule(TreeNotifierModule.INSTANCE)
            registerModule(ForagingHighlightsModule.INSTANCE)
            registerModule(TemplePuzzlesModule.INSTANCE)
            registerModule(TunerSolverModule.INSTANCE)
            registerModule(SweepOverlayModule.INSTANCE)
            registerModule(ContestTimerHudModule.INSTANCE)
            registerModule(MacrosModule.INSTANCE)
            registerModule(VisualModule.INSTANCE)
            registerModule(MobHighlightModule.INSTANCE)
            registerModule(DungeonMobEspModule.INSTANCE)
            registerModule(DungeonBossEspModule.INSTANCE)
            registerModule(DungeonClassEspModule.INSTANCE)
            registerModule(PlayerEspModule.INSTANCE)
            registerModule(ItemRarityBackgroundsModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.AnyRenameModule.INSTANCE)
            registerModule(NoCursorResetModule.INSTANCE)
            registerModule(AliasesModule.INSTANCE)
            registerModule(InstanceRequeueModule.INSTANCE)
            registerModule(TrailModule.INSTANCE)
            registerModule(NoLoadingScreenModule.INSTANCE)
            registerModule(FastSkyblockModule.INSTANCE)
            registerModule(BlockEspModule.INSTANCE)
            registerModule(InventoryButtonsModule.INSTANCE)
            registerModule(SnapTapModule.INSTANCE)
            registerModule(AutoSprintModule.INSTANCE)
            registerModule(FullbrightModule.INSTANCE)
            registerModule(CustomMainMenuModule.INSTANCE)
            CustomMainMenuModule.INSTANCE.register()
            registerModule(BlockOverlayModule.INSTANCE)
            registerModule(ScrollableTooltipModule.INSTANCE)
            registerModule(FreecamModule.INSTANCE)
            registerModule(ZoomModule.INSTANCE)
            registerModule(BorderlessFullscreenModule.INSTANCE)
            registerModule(NoRenderModule.INSTANCE)
            registerModule(ArmorTransparencyModule.INSTANCE)
            registerModule(IslandLodModule.INSTANCE)
            IslandLodModule.INSTANCE.register()
            registerModule(WorldPaintModule.INSTANCE)
            registerModule(LegacyTexturesModule.INSTANCE)
            registerModule(AnimationFixModule.INSTANCE)
            registerModule(DoubleUseFixModule.INSTANCE)
            registerModule(DisconnectFixModule.INSTANCE)
            registerModule(DontPlaceSkullsModule.INSTANCE)
            registerModule(ItemCooldownsModule.INSTANCE)
            registerModule(GyroWandModule.INSTANCE)
            registerModule(MimicAnnouncerModule.INSTANCE)
            registerModule(WaypointsModule.INSTANCE)
            registerModule(ChatWaypointsModule.INSTANCE)
            registerModule(BlessingDisplayModule.INSTANCE)
            registerModule(TerminalEspModule.INSTANCE)
            registerModule(MelodyMessageModule.INSTANCE)
            registerModule(TrappedChestEspModule.INSTANCE)
            registerModule(ArrowAlignModule.INSTANCE)
            registerModule(SimonSaysModule.INSTANCE)
            registerModule(CroesusModule.INSTANCE)
            registerModule(ChestRollModule.INSTANCE)
            registerModule(SpeedDisplayModule.INSTANCE)
            registerModule(QuiverDisplayModule.INSTANCE)
            registerModule(GhostVisionModule.INSTANCE)
            registerModule(TerracottaTimerModule.INSTANCE)
            registerModule(WardrobeKeybindsModule.INSTANCE)
            registerModule(LoadoutKeybindsModule.INSTANCE)
            registerModule(FusionKeybindsModule.INSTANCE)
            registerModule(PetKeybindsModule.INSTANCE)
            registerModule(SpringBootsModule.INSTANCE)
            registerModule(RagnarockModule.INSTANCE)
            registerModule(TickTimersModule.INSTANCE)
            registerModule(RelicTimerModule.INSTANCE)
            registerModule(FireFreezeTimerModule.INSTANCE)
            registerModule(SpiritBearModule.INSTANCE)
            registerModule(WitherDragonsModule.INSTANCE)
            registerModule(KingRelicModule.INSTANCE)
            registerModule(DragonStackAimerModule.INSTANCE)
            registerModule(CompactDamageModule.INSTANCE)
            registerModule(StorageOverlayModule.INSTANCE)
            StorageOverlayModule.INSTANCE.registerScreenEvents()
            AccountSwitcherModule.INSTANCE.registerScreenEvents()
            geiler.addons.client.account.SessionButton.register()
            geiler.addons.client.gui.ContainerSkins.add(geiler.addons.client.module.impl.CustomPartyFinderModule.INSTANCE)
            geiler.addons.client.gui.ContainerSkins.add(geiler.addons.client.module.impl.FancyAuctionHouseModule.INSTANCE)
            geiler.addons.client.gui.ContainerSkins.register()
            VisitorShoppingListModule.INSTANCE.registerScreenEvents()
            GardenPlotsOverlayModule.INSTANCE.registerScreenEvents()
            EquipmentInInventoryModule.INSTANCE.registerScreenEvents()
            BazaarBuyPresetsModule.INSTANCE.registerScreenEvents()
            geiler.addons.client.gui.ScreenShortcuts.register()
            registerModule(TerminalSolverModule.INSTANCE)
            registerModule(AutoTermsModule.INSTANCE)
            registerModule(LeverAimAssistModule.INSTANCE)
            registerModule(AutoSimonSaysModule.INSTANCE)
            registerModule(AutoI4Module.INSTANCE)
            registerModule(AutoMaskModule.INSTANCE)
            registerModule(RareDropRatModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.RareDropEffectModule.INSTANCE)
            registerModule(AutoCroesusModule.INSTANCE)
            registerModule(PriceDisplayModule.INSTANCE)
            registerModule(ItemListModule.INSTANCE)
            ItemListModule.INSTANCE.registerScreenEvents()
            HudManager.registerScreenEvents()
            geiler.addons.client.module.impl.DiscordChatModule.INSTANCE.registerScreenEvents()
            registerModule(TerminalSimulatorModule.INSTANCE)
            registerModule(DeviceSimulatorModule.INSTANCE)
            registerModule(TerminalTimesModule.INSTANCE)
            registerModule(FishingBobberTimerModule.INSTANCE)
            registerModule(FishingHookDisplayModule.INSTANCE)
            registerModule(FishingBaitModule.INSTANCE)
            registerModule(SeaCreatureAlertModule.INSTANCE)
            registerModule(SeaCreatureCapModule.INSTANCE)
            registerModule(GeyserFishingModule.INSTANCE)
            registerModule(AshfangHelperModule.INSTANCE)
            registerModule(AccountSwitcherModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.SessionLoginModule.INSTANCE)
            registerModule(VideoPanelModule.INSTANCE)
            registerModule(ReputationHelperModule.INSTANCE)
            registerModule(MatriarchHelperModule.INSTANCE)
            registerModule(HotspotRadarModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DianaBurrowsModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DianaWarpModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DianaDropAnnouncerModule)
            registerModule(geiler.addons.client.module.impl.DianaMobHighlightModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DianaMobSharingModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.RareMobSpawnModule.INSTANCE)
            registerModule(LavaReplacementModule.INSTANCE)
            registerModule(MiningCommissionsModule.INSTANCE)
            registerModule(MiningPowderModule.INSTANCE)
            registerModule(DianaProfitModule)
            registerModule(DragonProfitModule)
            registerModule(ExperimentProfitModule)
            registerModule(FishingProfitModule)
            registerModule(geiler.addons.client.module.impl.WormholeFinderModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.PetExpTooltipModule.INSTANCE)
            registerModule(GhostProfitModule)
            registerModule(MiningProfitModule)
            registerModule(HotmTreeHelperModule.INSTANCE)
            registerModule(HotfTreeHelperModule.INSTANCE)
            registerModule(PowderChestModule.INSTANCE)
            registerModule(MineshaftTimerModule.INSTANCE)
            registerModule(CorpseFinderModule.INSTANCE)
            registerModule(MetalDetectorModule.INSTANCE)
            registerModule(GlaciteGuideModule.INSTANCE)
            registerModule(GoblinHighlighterModule.INSTANCE)
            registerModule(RareMobHighlighterModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DamageIndicatorModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.HideDamageSplashModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.CocoonAlertModule.INSTANCE)
            registerModule(LegionDisplayModule.INSTANCE)
            registerModule(LootshareRangeModule.INSTANCE)
            registerModule(EquipmentInInventoryModule.INSTANCE)
            registerModule(CrystalHollowsHelperModule.INSTANCE)
            registerModule(MiningSolversModule.INSTANCE)
            registerModule(MiningEventsModule.INSTANCE)
            registerModule(HeatAndColdModule.INSTANCE)
            registerModule(TabWidgetModule.INSTANCE)
            registerModule(CarnivalModule.INSTANCE)
            registerModule(CollectionTrackerModule.INSTANCE)
            registerModule(SpotifyModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DiscordChatModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ConfigSyncModule.INSTANCE)
            registerModule(DojoHelperModule.INSTANCE)
            registerModule(BiggerSecretHitboxesModule.INSTANCE)
            registerModule(HuntingMethodsModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ShardFusionModule.INSTANCE)
            registerModule(DungeonAutoSplitModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.DungeonProfitModule.INSTANCE)
            registerModule(geiler.addons.client.module.impl.ShitterListModule.INSTANCE)
            // The Macros workspace: its modules live in their own categories and their own config file.
            registerModule(SpeedSimModule.INSTANCE)
            registerModule(JumpBoostModule.INSTANCE)
            registerModule(OneTapModule.INSTANCE)
            registerModule(EtherwarpSimModule.INSTANCE)
            registerModule(EtherwarpModule.INSTANCE)
            registerModule(RotationEngineModule.INSTANCE)
            registerModule(geiler.addons.client.macros.module.FailsafeEngineModule.INSTANCE)
            registerModule(HumanRecorderModule.INSTANCE)
            registerModule(PathfinderModule.INSTANCE)
            registerModule(AreaKillerModule.INSTANCE)
            registerModule(geiler.addons.client.macros.module.DojoMacroModule.INSTANCE)
            registerModule(geiler.addons.client.macros.module.TikiMacroModule.INSTANCE)
            // Last: its per-module toggles are built from the modules registered before it.
            registerModule(geiler.addons.client.module.impl.LogsModule.INSTANCE)
        }

        private fun registerModule(module: Module) {
            if (!ModuleManager.contains(module.category(), module)) ModuleManager.register(module)
        }

        private fun updateOdinClientObservations(client: Minecraft) {
            val odin = DungeonAssistModule.INSTANCE
            val level = client.level
            val player = client.player
            DungeonLividHighlight.onLevel(level)
            if (player == null || level == null || !DungeonContextTracker.inDungeon()) {
                odin.updateLeapRoster(emptyList(), null)
                DungeonLividHighlight.skip(
                    when {
                        player == null -> "player-unavailable"
                        level == null -> "world-unavailable"
                        else -> "outside-dungeon"
                    },
                    level,
                )
                return
            }

            val localName = player.name.string
            val party = PartyListBackend.snapshot()
            val members = ArrayList<SpiritLeapRoster.Member>()
            val tabPlayersByName = LinkedHashMap<String, DungeonPlayerMap.TabPlayer>()
            if (SpiritLeapMenuModule.INSTANCE.isEnabled()) {
                for (tabPlayer in DungeonPlayerRoster.snapshot()) {
                    if (tabPlayer != null && tabPlayer.name() != null && tabPlayer.dungeonClass() != null) {
                        tabPlayersByName.putIfAbsent(tabPlayer.name().lowercase(java.util.Locale.ROOT), tabPlayer)
                    }
                }
            }
            if (party.inParty()) {
                // One name lookup for the tick instead of a scan of every player per party member.
                val onlineByName = HashMap<String, net.minecraft.world.entity.player.Player>()
                for (candidate in level.players()) onlineByName.putIfAbsent(candidate.name.string.lowercase(java.util.Locale.ROOT), candidate)
                for (member in party.members()) {
                    val memberName = member.name() ?: continue
                    val online = onlineByName[memberName.lowercase(java.util.Locale.ROOT)]
                    val tabPlayer = tabPlayersByName[memberName.lowercase(java.util.Locale.ROOT)]
                    val tabClass = tabPlayer?.dungeonClass()
                    val parsedTabClass = DungeonClass.parse(tabClass)
                    val dungeonClass = parsedTabClass?.displayName()
                        ?: member.dungeonClass()?.displayName().orEmpty()
                    val health = if (online == null || online.maxHealth <= 0.0f) 0
                        else Math.round(online.health / online.maxHealth * 100.0f)
                    val dead = (tabPlayer?.dead() == true)
                        || (online != null && (!online.isAlive || online.health <= 0.0f))
                    members += SpiritLeapRoster.Member(memberName, dungeonClass, health, online != null, dead)
                }
            }
            odin.updateLeapRoster(members, localName)

            DungeonLividHighlight.observeEntities(level, player, DungeonRunSplitsModule.INSTANCE.isEnabled())
        }
    }
}
