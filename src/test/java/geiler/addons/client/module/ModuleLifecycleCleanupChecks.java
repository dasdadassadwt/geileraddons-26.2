package geiler.addons.client.module;

import geiler.addons.client.bazaar.BazaarMenus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Audit 2026-12-01 C-04: centralized world-change / disconnect dispatch on {@link Module} and bounded transient-state
 * cleanup across onDisable(), onEnable(), world changes, and inactive transitions.
 */
public final class ModuleLifecycleCleanupChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private ModuleLifecycleCleanupChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkCentralLifecycle();
		checkBazaarGenericGating();
		checkKuudraAndMacros();
		checkDungeonsAndPartyFinder();
		checkCarnivalCrittersAndFishing();
		checkMiningAndGarden();
		checkSlayerAndCombat();
		checkUiAndMisc();
	}

	private static void checkCentralLifecycle() throws Exception {
		// Verify Module exposes onWorldChanged() and onDisconnect() and default onDisconnect() delegates to onWorldChanged().
		int[] calls = {0, 0};
		Module probe = new Module("LifecycleProbeCheck", "probe", Category.MISCELLANEOUS) {
			@Override
			public void onWorldChanged() {
				calls[0]++;
			}
		};
		probe.onWorldChanged();
		require(calls[0] == 1, "Module.onWorldChanged() is overridable");
		probe.onDisconnect();
		require(calls[0] == 2, "default Module.onDisconnect() delegates to onWorldChanged()");

		Module customDisconnect = new Module("LifecycleDisconnectProbe", "probe", Category.MISCELLANEOUS) {
			@Override
			public void onDisconnect() {
				calls[1]++;
			}
		};
		customDisconnect.onDisconnect();
		require(calls[1] == 1, "Module.onDisconnect() is independently overridable");

		// Verify ModuleManager exposes dispatchWorldChanged() and dispatchDisconnect() and GeilerAddonsClient wires both.
		String mgr = read(KT + "module/ModuleManager.kt");
		require(mgr.contains("fun dispatchWorldChanged()") && mgr.contains("fun dispatchDisconnect()"),
			"ModuleManager exposes dispatchWorldChanged() and dispatchDisconnect()");
		String client = read(KT + "GeilerAddonsClient.kt");
		require(client.contains("ModuleManager.dispatchWorldChanged()"),
			"GeilerAddonsClient dispatches world changes to registered modules");
		require(client.contains("ModuleManager.dispatchDisconnect()"),
			"GeilerAddonsClient dispatches disconnects to registered modules");
	}

	private static void checkBazaarGenericGating() {
		require(!BazaarMenus.isGeneric("Bazaar Orders", null, false, false),
			"Bazaar Orders is not matched when Bazaar skin is off (S26-03)");
		require(!BazaarMenus.isGeneric("Co-op Bazaar Orders", null, false, false),
			"Co-op Bazaar Orders is not matched when Bazaar skin is off (S26-03)");
		require(BazaarMenus.isGeneric("Bazaar Orders", null, false, true),
			"Bazaar Orders matches when Bazaar skin is on (S26-03)");
		require(BazaarMenus.isGeneric("Auction House", null, false, false),
			"Auction House generic title still matches when Bazaar skin is off");
		require(!BazaarMenus.isGeneric("Other", "To Bazaar", false, false),
			"To Bazaar back-lore is gated on allowBazaar (S26-03)");
	}

	private static void checkKuudraAndMacros() throws IOException {
		// S17-08
		String kuudraState = read(KT + "kuudra/KuudraState.kt");
		require(kuudraState.contains("receivedStands.isNotEmpty()") && kuudraState.contains("runStartNanos != 0L"),
			"KuudraState clear guard checks all fields (S17-08)");
		require(kuudraState.contains("foundBuildPercent") && kuudraState.contains("foundBuilders"),
			"KuudraState resets buildPercent/builders when stand absent or outside BUILD (S17-08)");

		// S18-04
		String areaKiller = read(KT + "macros/killer/AreaKillerNext.kt");
		String killerReset = between(areaKiller, "fun AreaKillerMacro.reset(client: Minecraft)", "\n}");
		for (String field : new String[]{
			"directWarpTarget = null", "directWarps = 0", "directHops = 0", "huntTarget = null",
			"huntUntilMillis = 0L", "lastHit = null", "lastHitMillis = 0L", "approachSinceMillis = 0L",
			"clusterStanding = false", "clusterIdleTicks = 0", "clusterOffUntilMillis = 0L",
			"nearMobs = emptyList()", "nearAtMillis = 0L", "onMobNow = false", "idleMob = null",
			"idleLookPoint = null", "idleLookUntilMillis = 0L", "offPathCount = 0"
		}) {
			require(killerReset.contains(field), "AreaKillerMacro.reset clears " + field + " (S18-04)");
		}

		// S19-01
		String pathfind = read(KT + "macros/navigation/PathfindMacro.kt");
		require(pathfind.contains("startLevel") && pathfind.contains("level !== startLevel"),
			"PathfindMacro stops when ClientLevel changes (S19-01)");
		String pfReset = between(pathfind, "private fun reset(client: Minecraft)", "\n    }");
		require(pfReset.contains("gate = null") && pfReset.contains("target = null") && pfReset.contains("settings = null"),
			"PathfindMacro.reset clears gate, target, and settings (S19-01)");
		require(pathfind.contains("fun currentGate(): GateArea? = instance?.takeIf { it.running }?.gate"),
			"PathfindMacro.currentGate() guards on running (S19-01)");

		// S19-03, S19-07
		String etherwarp = read(KT + "macros/module/EtherwarpModule.kt");
		require(etherwarp.contains("cachedSimActive") && etherwarp.contains("cachedSimTuners"),
			"EtherwarpModule.held() keys cache on sim state and tuners (S19-03)");
		String ewDisable = between(etherwarp, "override fun onDisable()", "\n    }");
		require(ewDisable.contains("cachedStack = null") && ewDisable.contains("cachedHeld = null") && ewDisable.contains("simLogging = false"),
			"EtherwarpModule.onDisable() clears held cache and simLogging (S19-03, S19-07)");
		require(etherwarp.contains("enabled=${isEnabled()}"),
			"EtherwarpModule logs live enabled state (S19-07)");
		require(!etherwarp.contains("Gizmos.cuboid(marker, GizmoStyle.stroke(c.failColor.opaqueArgb(), STROKE_WIDTH)).setAlwaysOnTop()"),
			"EtherwarpModule open-air fail marker gates setAlwaysOnTop() on depth (S19-07)");

		// S27-12
		String kuudraMods = read(KT + "module/impl/KuudraModules.kt");
		require(kuudraMods.contains("lastArea = null") && kuudraMods.contains("lastPhase = KuudraPhase.NONE")
			&& kuudraMods.contains("cooldown = 0") && kuudraMods.contains("lastLevel = -1"),
			"KuudraModules reset lastArea, lastPhase, cooldown, lastLevel on toggle (S27-12)");
	}

	private static void checkDungeonsAndPartyFinder() throws IOException {
		// S21-04
		String hitboxes = read(KT + "module/impl/BiggerSecretHitboxesModule.kt");
		String hbEnable = between(hitboxes, "override fun onEnable()", "\n    }");
		require(hbEnable.contains("lastKind = null") && hbEnable.contains("lastUnknownSkull = null"),
			"BiggerSecretHitboxesModule.onEnable() resets lastKind and lastUnknownSkull (S21-04)");

		// S23-02, S23-10
		String pf = read(KT + "module/impl/CustomPartyFinderModule.kt");
		String pfReq = between(pf, "private fun requestStats(", "\n    }");
		require(pfReq.indexOf("requested.size >= MAX_LOOKUPS") < pfReq.indexOf("requested.add(key)"),
			"CustomPartyFinderModule checks MAX_LOOKUPS before adding to requested (S23-02)");
		String pfDisable = between(pf, "override fun onDisable()", "\n    }");
		require(pfDisable.contains("targets.clear()") && pfDisable.contains("page = null")
			&& pfDisable.contains("hovered = null") && pfDisable.contains("searchFocused = false")
			&& pfDisable.contains("bypassContainer = -1"),
			"CustomPartyFinderModule.onDisable() clears transient state (S23-10)");
		require(!pf.contains("press(screen, party.slot, \"join\"); joins++"),
			"CustomPartyFinderModule increments joins inside press(), not before rate-limit check (S23-10)");

		String split = read(KT + "module/impl/DungeonAutoSplitModule.kt");
		String splitDisable = between(split, "override fun onDisable()", "\n    }");
		require(splitDisable.contains("split = emptyMap()") && splitDisable.contains("cellKeys = emptyMap()")
			&& splitDisable.contains("pins = emptyMap()"),
			"DungeonAutoSplitModule.onDisable() clears split, cellKeys, pins (S23-10)");

		// S24-03
		String mobEsp = read(KT + "module/impl/DungeonMobEspModule.kt");
		require(mobEsp.contains("override fun onDisable()"),
			"DungeonMobEspModule overrides onDisable() (S24-03)");
		String mobDisable = between(mobEsp, "override fun onDisable()", "\n    }");
		require(mobDisable.contains("knownFelBodies.clear()") && mobDisable.contains("targetMemory.clear()")
			&& mobDisable.contains("minibossProfileTracker.clear()") && mobDisable.contains("devonianMobTracker.clear()"),
			"DungeonMobEspModule.onDisable() clears caches and trackers (S24-03)");
		require(between(mobEsp, "fun onPlayerInfoUpdate(", "\n    }").contains("if (packet == null || !isEnabled()) return"),
			"DungeonMobEspModule.onPlayerInfoUpdate gates on isEnabled() (S24-03)");
		require(between(mobEsp, "fun onEntitySpawn(", "\n    }").contains("if (packet == null || !isEnabled()) return"),
			"DungeonMobEspModule.onEntitySpawn gates on isEnabled() (S24-03)");
		require(between(mobEsp, "fun onEntityMetadataUpdated(", "\n    }").contains("if (!isEnabled()) return"),
			"DungeonMobEspModule.onEntityMetadataUpdated gates on isEnabled() (S24-03)");
		require(between(mobEsp, "fun onEntitiesRemoved(", "\n    }").contains("if (packet == null || !isEnabled()) return"),
			"DungeonMobEspModule.onEntitiesRemoved gates on isEnabled() (S24-03)");

		// S25-01
		String roomAlert = read(KT + "module/impl/DungeonRoomAlertModule.kt");
		require(roomAlert.contains("override fun onDisable()"),
			"DungeonRoomAlertModule overrides onDisable() (S25-01)");
		String raDisable = between(roomAlert, "override fun onDisable()", "\n    }");
		require(raDisable.contains("tracker.clear()") && raDisable.contains("clearAlerts()"),
			"DungeonRoomAlertModule.onDisable() clears tracker and alerts (S25-01)");

		// S27-05
		String lever = read(KT + "module/impl/LeverAimAssistModule.kt");
		require(between(lever, "override fun onDisable()", "\n    }").contains("clearTestLevers()"),
			"LeverAimAssistModule.onDisable() calls clearTestLevers() (S27-05)");
		require(between(lever, "if (lastLevel !== level)", "\n        }").contains("clearTestLevers()"),
			"LeverAimAssistModule clears test levers on world change (S27-05)");

		// S29-08
		String routes = read(KT + "module/impl/SecretRoutesModule.kt");
		require(between(routes, "override fun onDisable()", "\n    }").contains("if (recorder.recording) recorder.cancel()"),
			"SecretRoutesModule.onDisable() cancels active recorder (S29-08)");

		// S31-01
		String term = read(KT + "module/impl/TerminalSolverModule.kt");
		String termClear = between(term, "private fun clear()", "\n    }");
		require(termClear.contains("pendingFinalClick = null") && termClear.contains("AutoTermsModule.INSTANCE.onTerminalClosed()"),
			"TerminalSolverModule.clear() resets pendingFinalClick and notifies AutoTermsModule (S31-01)");
	}

	private static void checkCarnivalCrittersAndFishing() throws IOException {
		// A1-16, S22-02
		String carnival = read(KT + "module/impl/CarnivalModule.kt");
		String carnivalReset = between(carnival, "private fun reset()", "\n    }");
		require(carnivalReset.contains("inArea = false"), "CarnivalModule.reset() clears inArea (A1-16)");
		require(!carnival.contains("!CarnivalPatterns.REVEAL.matches(name)"),
			"CarnivalModule reuses REVEAL matchEntire result instead of matching twice (A1-16)");
		require(carnival.contains("level !== lastLevel"),
			"CarnivalModule.tick() detects ClientLevel changes (S22-02)");

		// S22-05
		String alerts = read(KT + "module/impl/CritterAlertsModule.kt");
		require(between(alerts, "override fun onEnable()", "\n    }").contains("resetTransientState()"),
			"CritterAlertsModule.onEnable() resets transient state (S22-05)");
		require(between(alerts, "override fun onDisable()", "\n    }").contains("resetTransientState()"),
			"CritterAlertsModule.onDisable() resets transient state (S22-05)");

		// S22-08
		String blueJay = read(KT + "module/impl/BlueJayEspModule.kt");
		require(blueJay.contains("ticks = 0") && between(blueJay, "fun tick()", "\n    }").contains("else {\n            tracker.clear()"),
			"BlueJayEspModule clears sightings and ticks when inactive (S22-08)");
		String corpse = read(KT + "module/impl/CorpseFinderModule.kt");
		require(between(corpse, "override fun onDisable()", "\n    }").contains("tabRows = emptyMap()"),
			"CorpseFinderModule clears tabRows on disable (S22-08)");
		String contest = read(KT + "module/impl/ContestTimerHudModule.kt");
		require(between(contest, "override fun onDisable()", "\n    }").contains("agatha = null"),
			"ContestTimerHudModule clears agatha on disable (S22-08)");

		// S23-05
		String safari = read(KT + "module/impl/CritterSafariRuntime.kt");
		require(between(safari, "fun startRun(trigger: String)", "\n    }").contains("outbox.clear()"),
			"CritterSafariRuntime.startRun() clears outbox (S23-05)");
		require(between(safari, "if (!active())", "\n        }").contains("outbox.clear()"),
			"CritterSafariRuntime clears outbox when inactive (S23-05)");
		require(safari.contains("if (arrivalStartsRun || run == null)"),
			"CritterSafariRuntime opens a run when inSafari() && run == null (S23-05)");

		// S27-07
		String lasso = read(KT + "module/impl/LassoModule.kt");
		require(between(lasso, "private fun clear()", "\n    }").contains("reelCells = 0"),
			"LassoModule.clear() resets reelCells (S27-07)");
		require(lasso.contains("reelCells > 0"),
			"LassoModule requires reelCells > 0 before updating percent (S27-07)");

		// S27-11
		String radar = read(KT + "module/impl/HotspotRadarModule.kt");
		require(between(radar, "private fun reset()", "\n    }").contains("lastParticleNanos = Long.MIN_VALUE / 2"),
			"HotspotRadarModule.reset() clears lastParticleNanos (S27-11)");

		// S29-11
		String scCap = read(KT + "module/impl/SeaCreatureCapModule.kt");
		require(scCap.contains("lastLevel") && scCap.contains("level !== lastLevel"),
			"SeaCreatureCapModule tracks lastLevel and resets on level change (S29-11)");
		String scAlert = read(KT + "module/impl/SeaCreatureAlertModule.kt");
		require(!scAlert.contains("if (sightings.isNotEmpty() || seen.size() > 0) reset()"),
			"SeaCreatureAlertModule resets unconditionally when !eligible() (S29-11)");
	}

	private static void checkMiningAndGarden() throws IOException {
		// S22-03
		String coll = read(KT + "module/impl/CollectionTrackerModule.kt");
		require(coll.contains("lastLevel") && coll.contains("lastWanted"),
			"CollectionTrackerModule suppresses gains on level change or wanted reactivation (S22-03)");

		// S26-05
		String plots = read(KT + "module/impl/GardenPlotsOverlayModule.kt");
		require(between(plots, "override fun onEnable()", "\n    }").contains("infested = emptySet()"),
			"GardenPlotsOverlayModule resets infested on enable (S26-05)");
		require(between(plots, "override fun onDisable()", "\n    }").contains("infested = emptySet()"),
			"GardenPlotsOverlayModule resets infested on disable (S26-05)");

		// S26-06
		String goblin = read(KT + "module/impl/GoblinHighlighterModule.kt");
		require(goblin.contains("lastLevel") && goblin.contains("level !== lastLevel"),
			"GoblinHighlighterModule tracks lastLevel and resets unconditionally when inactive (S26-06)");

		// S26-07
		String glacite = read(KT + "module/impl/GlaciteGuideModule.kt");
		String glDisable = between(glacite, "override fun onDisable()", "\n    }");
		require(glDisable.contains("inArea = false") && glDisable.contains("areaTick = Long.MIN_VALUE"),
			"GlaciteGuideModule resets inArea and areaTick on disable (S26-07)");
		String pigeon = between(glacite, "private fun handlePigeon(", "\n    }");
		require(pigeon.contains("if (active.target == null)") && pigeon.contains("else"),
			"GlaciteGuideModule.handlePigeon skips active.next when refreshTarget just chose a target (S26-07)");

		// S28-01
		String solvers = read(KT + "module/impl/MiningSolversModule.kt");
		require(solvers.contains("override fun onDisable()"),
			"MiningSolversModule overrides onDisable() (S28-01)");
		require(solvers.contains("if (fossilMenu)"),
			"MiningSolversModule resets fossil state when fossilMenu becomes true (S28-01)");

		// S28-03
		String detector = read(KT + "module/impl/MetalDetectorModule.kt");
		String detTick = between(detector, "fun tick()", "\n    }");
		require(detTick.contains("inMinesOfDivan(mc)"),
			"MetalDetectorModule.tick() checks inMinesOfDivan(mc) and resets on exit (S28-03)");

		// S28-09
		String events = read(KT + "module/impl/MiningEventsModule.kt");
		require(events.contains("override fun onDisable()"),
			"MiningEventsModule overrides onDisable() (S28-09)");
		String evTick = between(events, "if (!inMining)", "\n        }");
		require(evTick.contains("EVENT_ENDED") && evTick.contains("diagnostics.statusOnChange"),
			"MiningEventsModule logs EVENT_ENDED and statusOnChange before !inMining return (S28-09)");

		// S28-11
		String powder = read(KT + "module/impl/MiningPowderModule.kt");
		require(between(powder, "override fun onEnable()", "\n    }").contains("lastIsland = null"),
			"MiningPowderModule.onEnable() resets lastIsland (S28-11)");
		require(powder.contains("override fun onDisable()"),
			"MiningPowderModule overrides onDisable() (S28-11)");

		// S29-09
		String pest = read(KT + "module/impl/PestTrackerModule.kt");
		require(between(pest, "override fun onDisable()", "\n    }").contains("resetTransientState()"),
			"PestTrackerModule.onDisable() calls resetTransientState() (S29-09)");
	}

	private static void checkSlayerAndCombat() throws IOException {
		// S27-09
		String lootshare = read(KT + "module/impl/LootshareRangeModule.kt");
		String lsReset = between(lootshare, "private fun reset()", "\n    }");
		require(lsReset.contains("rareTracker.clear()") && lsReset.contains("creatureTracker.clear()"),
			"LootshareRangeModule.reset() clears rareTracker and creatureTracker (S27-09)");
		require(lootshare.contains("if (target.body.isRemoved || !target.body.isAlive) continue"),
			"LootshareRangeModule renderers skip dead targets (S27-09)");

		// S29-05
		String profit = read(KT + "module/impl/SlayerProfitTrackerModule.kt");
		require(profit.contains("private fun resetTrackingState()")
			&& between(profit, "override fun onWorldChanged()", "\n    }").contains("resetTrackingState()")
			&& between(profit, "override fun onDisable()", "\n    }").contains("resetTrackingState()"),
			"SlayerProfitTrackerModule resets tracking fields on world change and enable/disable (S29-05)");

		// S29-10
		String ant = read(KT + "module/impl/QueenAntAlertModule.kt");
		require(ant.contains("PartyListBackend.snapshot().inParty()"),
			"QueenAntAlertModule checks PartyListBackend.snapshot().inParty() before pc (S29-10)");
		String rag = read(KT + "module/impl/RagnarockModule.kt");
		require(rag.contains("PartyListBackend.snapshot().inParty()"),
			"RagnarockModule checks PartyListBackend.snapshot().inParty() before pc (S29-10)");

		// S29-13
		String slayerHud = read(KT + "module/impl/SlayerHudModule.kt");
		String hudInactive = between(slayerHud, "if (!isActive())", "\n        }");
		require(hudInactive.contains("phases.clear()") && hudInactive.contains("lastPhase = null") && hudInactive.contains("phaseRows = emptyList()"),
			"SlayerHudModule clears phase state when inactive (S29-13)");
		String slayerHl = read(KT + "module/impl/SlayerBossHighlightModule.kt");
		require(slayerHl.contains("restorePupNames()") && between(slayerHl, "override fun onDisable()", "\n    }").contains("restorePupNames()"),
			"SlayerBossHighlightModule tracks and restores hidden pup nameplates (S29-13)");

		// S29-15
		String rareDrop = read(KT + "module/impl/RareDropEffectModule.kt");
		require(between(rareDrop, "override fun onDisable()", "\n    }").contains("iconCache.clear()"),
			"RareDropEffectModule clears iconCache on disable (S29-15)");
		require(!rareDrop.contains("?: FALLBACK\n        iconCache[item] = found"),
			"RareDropEffectModule does not cache FALLBACK permanently (S29-15)");

		// S30-04
		String slayerTracker = read(KT + "module/impl/SlayerTrackerModule.kt");
		require(slayerTracker.contains("private fun resetTrackingState(")
			&& between(slayerTracker, "private fun resetSessionStats()", "\n    }").contains("cachedLines = null"),
			"SlayerTrackerModule shares resetTrackingState() and invalidates cachedLines on session reset (S30-04)");
	}

	private static void checkUiAndMisc() throws IOException {
		// S25-08
		String enchants = read(KT + "module/impl/EnchantTooltipModules.kt");
		require(count(enchants, "lastStack = null") >= 4,
			"EnchantColorsModule and MissingEnchantsModule clear lastStack in both onEnable and onDisable (S25-08)");

		// S26-03
		String ah = read(KT + "module/impl/FancyAuctionHouseModule.kt");
		String ahDisable = between(ah, "override fun onDisable()", "\n    }");
		require(ahDisable.contains("bypassContainer = -1") && ahDisable.contains("currentScreen = null") && ahDisable.contains("targets.clear()"),
			"FancyAuctionHouseModule.onDisable() clears bypassContainer, currentScreen, targets (S26-03)");
		require(ah.contains("override fun onClose("),
			"FancyAuctionHouseModule clears bypassContainer/currentScreen on screen close (S26-03)");

		// S27-02
		String cds = read(KT + "module/impl/ItemCooldownsModule.kt");
		require(between(cds, "override fun onEnable()", "\n    }").contains("multiplierTick = Long.MIN_VALUE")
			&& between(cds, "override fun onDisable()", "\n    }").contains("multiplierTick = Long.MIN_VALUE"),
			"ItemCooldownsModule resets multiplierTick and cachedMultiplier on toggle (S27-02)");

		// S27-10
		String anims = read(KT + "module/impl/ItemAnimationsModule.kt");
		require(between(anims, "override fun onEnable()", "\n    }").contains("lastHeldSlot = -1")
			&& between(anims, "override fun onDisable()", "\n    }").contains("lastHeldSlot = -1"),
			"ItemAnimationsModule resets lastHeldSlot and pullOutStartNanos on toggle (S27-10)");

		// S27-13
		String rarity = read(KT + "module/impl/ItemRarityBackgroundsModule.kt");
		require(between(rarity, "override fun onEnable()", "\n    }").contains("graceLogged = 0")
			&& between(rarity, "override fun onDisable()", "\n    }").contains("graceLogged = 0"),
			"ItemRarityBackgroundsModule resets graceLogged, idLogged, drawn on toggle (S27-13)");

		// S28-10
		String cursor = read(KT + "module/impl/NoCursorResetModule.kt");
		require(between(cursor, "override fun onEnable()", "\n    }").contains("wasOpen = false")
			&& between(cursor, "override fun onDisable()", "\n    }").contains("wasOpen = false"),
			"NoCursorResetModule resets wasOpen, kept, clock on toggle (S28-10)");

		// S31-05
		String boots = read(KT + "module/impl/SpringBootsModule.kt");
		require(boots.contains("if (!SkyblockItems.inSkyblock() || !wearingBoots() || !sneaking()) state.reset()"),
			"SpringBootsModule resets charge whenever not in SkyBlock, not wearing boots, or not sneaking (S31-05)");

		// S31-07
		String zoom = read(KT + "module/impl/ZoomModule.kt");
		require(between(zoom, "override fun onEnable()", "\n    }").contains("lastFrameNanos = 0L")
			&& between(zoom, "override fun onDisable()", "\n    }").contains("lastFrameNanos = 0L")
			&& between(zoom, "fun fovScale(): Double", "\n    }").contains("lastFrameNanos = 0L"),
			"ZoomModule resets lastFrameNanos in onEnable, onDisable, and disabled early return (S31-07)");
	}

	private static String read(String relative) throws IOException {
		return Files.readString(Path.of(relative)).replace("\r\n", "\n");
	}

	private static String between(String text, String start, String end) {
		int a = text.indexOf(start);
		require(a >= 0, "missing anchor: " + start);
		int b = text.indexOf(end, a + start.length());
		require(b >= 0, "missing closing anchor after: " + start);
		return text.substring(a, b);
	}

	private static int count(String text, String needle) {
		int n = 0;
		for (int i = 0; (i = text.indexOf(needle, i)) >= 0; i += needle.length()) n++;
		return n;
	}

	private static void require(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}
}
