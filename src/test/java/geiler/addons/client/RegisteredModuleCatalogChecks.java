package geiler.addons.client;

import geiler.addons.client.module.ModuleManager;
import geiler.addons.client.module.ModuleAction;
import geiler.addons.client.module.SettingGroup;

import java.util.List;
import java.util.stream.Collectors;

/** Guards the registered feature catalog and ordering against the frozen 26.1.2 target. */
public final class RegisteredModuleCatalogChecks {
	private static final List<String> EXPECTED_MODULES = List.of(
		"DebugModule",
		"GeneralModule",
		"SlotIdsModule",
		"CursorTrackerModule",
		"InventoryCaptureModule",
		"KuudraInfoModule",
		"PearlWaypointsModule",
		"SupplyHelperModule",
		"KuudraWaypointsModule",
		"BuildHelperModule",
		"DangerZoneAlertModule",
		"CommandKeybindsModule",
		"MouseLockModule",
		"RareCropTitleModule",
		"ComposterDisplayModule",
		"CropMilestonesModule",
		"PestSpawnModule",
		"PestFinderModule",
		"PestTimerModule",
		"SprayModule",
		"BonusChanceDisplayModule",
		"PestTrapModule",
		"StereoHarmonyModule",
		"MantidKillDisplayModule",
		"CompactTabListModule",
		"GardenKeybindsModule",
		"GardenCommandKeybindsModule",
		"VisitorShoppingListModule",
		"GreenhouseHelperModule",
		"VisitorMessageHiderModule",
		"GardenPlotsOverlayModule",
		"I4HelperModule",
		"ExperimentSolverModule",
		"AutoExperimentsModule",
		"EnchantColorsModule",
		"MissingEnchantsModule",
		"InventoryHudModule",
		"AutoKickModule",
		"PartyFinderStatsModule",
		"PartyFinderListingsModule",
		"CustomPartyFinderModule",
		"DungeonHelperModule",
		"BoxDoorsModule",
		"DungeonDoorBlockReplacementModule",
		"DungeonRoomOverlayModule",
		"DungeonRoomAlertModule",
		"DungeonKeyPickupModule",
		"DungeonPuzzleSolversModule",
		"DungeonScorerModule",
		"DungeonRunSplitsModule",
		"DungeonBloodCampModule",
		"DungeonLividSolverModule",
		"DungeonInvincibilityTimerModule",
		"SpiritLeapMenuModule",
		"DungeonTerminalStatsModule",
		"DungeonTerminalTitlesModule",
		"SecretClickedModule",
		"SecretCountModule",
		"SecretRoutesModule",
		"SecretRouteRecorderModule",
		"DungeonAutoRecordModule",
		"TikiHelperModule",
		"SafariFloorDropsModule",
		"HideyhoFinderModule",
		"SparklingCritterModule",
		"CritterTrackerModule",
		"CritterMarkersModule",
		"CritterAlertsModule",
		"CapsulePredictModule",
		"CritterPredictModule",
		"SafariMapModule",
		"QueenAntAlertModule",
		"BlueJayEspModule",
		"LassoModule",
		"PestHighlighterModule",
		"PestTrackerModule",
		"SlayerAlertsModule",
		"SlayerHudModule",
		"SlayerBossHighlightModule",
		"EndermanSlayerModule",
		"BlazeSlayerModule",
		"WolfSlayerModule",
		"VampireSlayerModule",
		"WolfSlayerRecorderModule",
		"CropFeverTimerModule",
		"ChatChannelsModule",
		"ChatModule",
		"PartyCommandsModule",
		"HideAllParticlesModule",
		"HidePlayersModule",
		"GamblingModule",
		"HideF7BossSoundsModule",
		"SoundHiderModule",
		"ProfileViewerModule",
		"FancyAuctionHouseModule",
		"BazaarBuyPresetsModule",
		"HideSpamModule",
		"SphinxSolverModule",
		"ChatStackingModule",
		"ScreenshotCopyModule",
		"AttributeMenuHelperModule",
		"HuntingBoxValueModule",
		"CurrencyValueModule",
		"AccessoryHelperModule",
		"ContainerValueModule",
		"HuntingProfitTrackerModule",
		"HuntingAxeBlockerModule",
		"SlayerProfitTrackerModule",
		"BazaarModule",
		"BazaarVolumeModule",
		"AutoClickerModule",
		"TriggerBotModule",
		"BossBarPercentModule",
		"ItemAnimationsModule",
		"LobbyTargetWatchModule",
		"PlayerInventoryControlsModule",
		"PlayerNamesModule",
		"PlayerSizeModule",
		"CosmeticsModule",
		"ScoreboardModule",
		"SystemClockHudModule",
		"PerformanceHudModule",
		"ThirdPersonCameraModule",
		"TreeTrackerModule",
		"TreeNotifierModule",
		"ForagingHighlightsModule",
		"TemplePuzzlesModule",
		"TunerSolverModule",
		"SweepOverlayModule",
		"ContestTimerHudModule",
		"MacrosModule",
		"VisualModule",
		"MobHighlightModule",
		"DungeonMobEspModule",
		"DungeonBossEspModule",
		"DungeonClassEspModule",
		"PlayerEspModule",
		"ItemRarityBackgroundsModule",
		"AnyRenameModule",
		"NoCursorResetModule",
		"AliasesModule",
		"InstanceRequeueModule",
		"TrailModule",
		"NoLoadingScreenModule",
		"FastSkyblockModule",
		"BlockEspModule",
		"InventoryButtonsModule",
		"SnapTapModule",
		"AutoSprintModule",
		"FullbrightModule",
		"CustomMainMenuModule",
		"BlockOverlayModule",
		"ScrollableTooltipModule",
		"FreecamModule",
		"ZoomModule",
		"BorderlessFullscreenModule",
		"NoRenderModule",
		"ArmorTransparencyModule",
		"IslandLodModule",
		"WorldPaintModule",
		"LegacyTexturesModule",
		"AnimationFixModule",
		"DoubleUseFixModule",
		"DisconnectFixModule",
		"DontPlaceSkullsModule",
		"ItemCooldownsModule",
		"GyroWandModule",
		"MimicAnnouncerModule",
		"WaypointsModule",
		"ChatWaypointsModule",
		"BlessingDisplayModule",
		"TerminalEspModule",
		"MelodyMessageModule",
		"TrappedChestEspModule",
		"ArrowAlignModule",
		"SimonSaysModule",
		"CroesusModule",
		"ChestRollModule",
		"SpeedDisplayModule",
		"QuiverDisplayModule",
		"GhostVisionModule",
		"TerracottaTimerModule",
		"WardrobeKeybindsModule",
		"LoadoutKeybindsModule",
		"FusionKeybindsModule",
		"PetKeybindsModule",
		"SpringBootsModule",
		"RagnarockModule",
		"TickTimersModule",
		"RelicTimerModule",
		"FireFreezeTimerModule",
		"SpiritBearModule",
		"WitherDragonsModule",
		"KingRelicModule",
		"DragonStackAimerModule",
		"CompactDamageModule",
		"StorageOverlayModule",
		"TerminalSolverModule",
		"AutoTermsModule",
		"LeverAimAssistModule",
		"AutoSimonSaysModule",
		"AutoI4Module",
		"AutoMaskModule",
		"RareDropRatModule",
		"RareDropEffectModule",
		"AutoCroesusModule",
		"PriceDisplayModule",
		"ItemListModule",
		"TerminalSimulatorModule",
		"DeviceSimulatorModule",
		"TerminalTimesModule",
		"FishingBobberTimerModule",
		"FishingHookDisplayModule",
		"FishingBaitModule",
		"SeaCreatureAlertModule",
		"SeaCreatureCapModule",
		"GeyserFishingModule",
		"AshfangHelperModule",
		"AccountSwitcherModule",
		"SessionLoginModule",
		"VideoPanelModule",
		"ReputationHelperModule",
		"MatriarchHelperModule",
		"HotspotRadarModule",
		"DianaBurrowsModule",
		"DianaWarpModule",
		"DianaDropAnnouncerModule",
		"DianaMobHighlightModule",
		"DianaMobSharingModule",
		"RareMobSpawnModule",
		"LavaReplacementModule",
		"MiningCommissionsModule",
		"MiningPowderModule",
		"DianaProfitModule",
		"DragonProfitModule",
		"ExperimentProfitModule",
		"FishingProfitModule",
		"WormholeFinderModule",
		"PetExpTooltipModule",
		"GhostProfitModule",
		"MiningProfitModule",
		"HotmTreeHelperModule",
		"HotfTreeHelperModule",
		"PowderChestModule",
		"MineshaftTimerModule",
		"CorpseFinderModule",
		"MetalDetectorModule",
		"GlaciteGuideModule",
		"GoblinHighlighterModule",
		"RareMobHighlighterModule",
		"DamageIndicatorModule",
		"HideDamageSplashModule",
		"CocoonAlertModule",
		"LegionDisplayModule",
		"LootshareRangeModule",
		"EquipmentInInventoryModule",
		"CrystalHollowsHelperModule",
		"MiningSolversModule",
		"MiningEventsModule",
		"HeatAndColdModule",
		"TabWidgetModule",
		"CarnivalModule",
		"CollectionTrackerModule",
		"SpotifyModule",
		"DiscordChatModule",
		"ConfigSyncModule",
		"DojoHelperModule",
		"BiggerSecretHitboxesModule",
		"HuntingMethodsModule",
		"ShardFusionModule",
		"DungeonAutoSplitModule",
		"DungeonProfitModule",
		"ShitterListModule",
		"SpeedSimModule",
		"JumpBoostModule",
		"OneTapModule",
		"EtherwarpSimModule",
		"EtherwarpModule",
		"RotationEngineModule",
		"FailsafeEngineModule",
		"HumanRecorderModule",
		"PathfinderModule",
		"AreaKillerModule",
		"DojoMacroModule",
		"TikiMacroModule",
		// Registered last so its per-module log toggles see every other module.
		"LogsModule"
	);

	private RegisteredModuleCatalogChecks() { }

	public static void run() {
		checkSettingGroupRecordAbi();
		checkModuleActionRecordAbi();
		List<String> actual = ModuleManager.modules().stream()
			.map(module -> module.getClass().getSimpleName())
			.collect(Collectors.toList());
		if (!EXPECTED_MODULES.equals(actual)) {
			throw new AssertionError("Registered module catalog/order changed: expected "
				+ EXPECTED_MODULES + ", got " + actual);
		}
		checkEverySettingIsShown();
	}

	/** A module with settings but no shown group would give the Click GUI nothing to draw (an empty group() call did that). */
	private static void checkEverySettingIsShown() {
		List<String> hidden = new java.util.ArrayList<>();
		for (geiler.addons.client.module.Module module : ModuleManager.modules()) {
			java.util.Set<Object> shown = new java.util.HashSet<>();
			collect(module.groups(), shown);
			boolean hasSettings = !module.colorSettings().isEmpty() || !module.numberSettings().isEmpty()
				|| !module.booleanSettings().isEmpty() || !module.choiceSettings().isEmpty() || !module.textSettings().isEmpty();
			if (hasSettings && shown.isEmpty()) hidden.add(module.name());
		}
		if (!hidden.isEmpty()) {
			throw new AssertionError("Modules whose settings are all hidden by an empty group list: " + hidden);
		}
	}

	private static void collect(List<SettingGroup> groups, java.util.Set<Object> into) {
		for (SettingGroup group : groups) {
			into.addAll(group.settings());
			if (group.toggle() != null) into.add(group.toggle());
			collect(group.children(), into);
		}
	}

	private static void checkSettingGroupRecordAbi() {
		if (!SettingGroup.class.isRecord()) {
			throw new AssertionError("SettingGroup must retain its Java record ABI.");
		}
		String[] actual = java.util.Arrays.stream(SettingGroup.class.getRecordComponents())
			.map(java.lang.reflect.RecordComponent::getName).toArray(String[]::new);
		String[] expected = {"name", "toggle", "collapsedByDefault", "settings", "children", "debugOnly", "stateKey"};
		if (!java.util.Arrays.equals(expected, actual)) {
			throw new AssertionError("SettingGroup record components/order changed: "
				+ java.util.Arrays.toString(actual));
		}
		SettingGroup group = new SettingGroup("Heading");
		if (!("SettingGroup[name=Heading, toggle=null, collapsedByDefault=false, settings=[], "
			+ "children=[], debugOnly=false, stateKey=null]").equals(group.toString())) {
			throw new AssertionError("SettingGroup record value formatting changed: " + group);
		}
	}

	private static void checkModuleActionRecordAbi() {
		if (!ModuleAction.class.isRecord()) {
			throw new AssertionError("ModuleAction must retain its Java record ABI.");
		}
		String[] actual = java.util.Arrays.stream(ModuleAction.class.getRecordComponents())
			.map(java.lang.reflect.RecordComponent::getName).toArray(String[]::new);
		String[] expected = {"label", "description", "onClick"};
		if (!java.util.Arrays.equals(expected, actual)) {
			throw new AssertionError("ModuleAction record components/order changed: "
				+ java.util.Arrays.toString(actual));
		}
		Runnable callback = () -> { };
		ModuleAction action = new ModuleAction("Manage", "Open settings", callback);
		if (!"Manage".equals(action.label()) || !"Open settings".equals(action.description())
			|| action.onClick() != callback || !"Manage".equals(action.name())) {
			throw new AssertionError("ModuleAction accessors and Setting name remain stable.");
		}
		if (new ModuleAction("Simple", callback).description() != null) {
			throw new AssertionError("The short ModuleAction constructor keeps its null description.");
		}
	}
}
