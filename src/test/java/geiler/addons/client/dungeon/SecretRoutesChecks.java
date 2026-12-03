package geiler.addons.client.dungeon;

import com.google.gson.JsonObject;
import geiler.addons.client.dungeon.helpers.DungeonRoomCatalog;
import geiler.addons.client.dungeon.secretroutes.ItemSecretProximityTracker;
import geiler.addons.client.dungeon.secretroutes.SecretRouteAttempt;
import geiler.addons.client.dungeon.secretroutes.SecretRouteCatalog;
import geiler.addons.client.dungeon.secretroutes.SecretRouteDataSync;
import geiler.addons.client.dungeon.secretroutes.SecretRoutePersonalBestSession;
import geiler.addons.client.dungeon.secretroutes.SecretRoutePreferencesSession;
import geiler.addons.client.dungeon.secretroutes.SecretRouteRecorder;
import geiler.addons.client.dungeon.secretroutes.SecretRouteRoomResolver;
import geiler.addons.client.dungeon.secretroutes.SecretRouteSession;
import geiler.addons.client.module.ModuleSettingsSpec;
import geiler.addons.client.module.impl.SecretRoutesModule;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import geiler.addons.client.utility.ClientJsonFile;

/** Offline checks for Secret Routes data integrity, GitHub version sync, transforms, variants, progression, PBs, profiles, and recording. */
public final class SecretRoutesChecks {
	private SecretRoutesChecks() { }

	public static void run() {
		checkHostedCatalogAndRoomBijection();
		checkGitHubDataSync();
		checkOrientationInverseAndYawRoundTrips();
		checkVariantSelectionAndCycling();
		checkLockedChestLeverLookup();
		checkItemProximityAndEtherwarpAutoSkip();
		checkPersonalBestsAndRouteAttempt();
		checkPreferencesAndColorProfiles();
		checkRecorderRoundTrip();
		checkModuleSpecAndBossBounds();
	}

	private static void checkHostedCatalogAndRoomBijection() {
		// Verify large route & waypoint JSONs are NOT bundled in the mod JAR resources
		check(SecretRouteCatalog.class.getResource("/data/geileraddons/secretroutes/fowroutes.json") == null,
			"fowroutes.json must not be bundled in JAR resources");
		check(SecretRouteCatalog.class.getResource("/data/geileraddons/secretroutes/3ppopkaroutes.json") == null,
			"3ppopkaroutes.json must not be bundled in JAR resources");
		check(SecretRouteCatalog.class.getResource("/data/geileraddons/secretroutes/secretlocations.json") == null,
			"secretlocations.json must not be bundled in JAR resources");
		check(SecretRouteCatalog.class.getResource("/data/geileraddons/dungeon-waypoints.json") == null,
			"dungeon-waypoints.json must not be bundled in JAR resources");

		// Load hosted files from 26.2/routes/ into the config-backed catalog
		Path hostedDir = Path.of("routes");
		check(Files.isRegularFile(hostedDir.resolve(SecretRouteDataSync.VERSION_FILE)), "routes/version.json exists");
		SecretRouteDataSync.VersionManifest hostedVer = SecretRouteDataSync.readLocalVersion(hostedDir);
		check(hostedVer != null && !hostedVer.getRoutesVersion().isBlank() && !hostedVer.getWaypointsVersion().isBlank(),
			"routes/version.json parses valid routesVersion and waypointsVersion tags");
		SecretRouteCatalog.reloadFromDisk(hostedDir);
		check(SecretRouteCatalog.isLoaded(), "SecretRouteCatalog loaded hosted route files from disk");

		Map<String, String> map = SecretRouteCatalog.bundledRoomNameMap();
		check(map.size() == 140, "room-name-map contains all 140 rooms, got " + map.size());
		check(new HashSet<>(map.values()).size() == 140, "room-name-map is a 1:1 bijection");

		Set<String> localRooms = new HashSet<>();
		for (DungeonRoomCatalog.RoomData data : DungeonRoomCatalog.bundled().byCore().values()) {
			localRooms.add(data.name());
		}
		check(localRooms.size() == 140, "local Odin room catalog has 140 rooms");
		for (String odinName : localRooms) {
			String srmName = SecretRouteCatalog.srmRoomName(odinName);
			check(srmName != null && !srmName.isBlank(), "every Odin room maps to a non-blank SRM name: " + odinName);
			check(map.containsKey(odinName), "every Odin room exists in room-name-map: " + odinName);
		}

		// Both FlameOfWar and 3ppopka packs contain normal rooms and both F7 predev modes
		Path dummyDir = Path.of("build");
		List<SecretRouteCatalog.RouteVariant> fowAltar = SecretRouteCatalog.variantsFor(
			SecretRouteCatalog.RoutePack.FOW, null, "Altar", SecretRouteCatalog.BossRouteMode.ADG, dummyDir);
		check(!fowAltar.isEmpty() && !fowAltar.get(0).getSteps().isEmpty(), "FlameOfWar pack resolves Odin room 'Altar' -> 'Altar-6'");

		List<SecretRouteCatalog.RouteVariant> ppopkaAltar = SecretRouteCatalog.variantsFor(
			SecretRouteCatalog.RoutePack.THREE_PPOPKA, null, "Altar", SecretRouteCatalog.BossRouteMode.ADG, dummyDir);
		check(!ppopkaAltar.isEmpty() && !ppopkaAltar.get(0).getSteps().isEmpty(), "3ppopka pack resolves Odin room 'Altar' -> 'Altar-6'");

		for (SecretRouteCatalog.RoutePack pack : List.of(SecretRouteCatalog.RoutePack.FOW, SecretRouteCatalog.RoutePack.THREE_PPOPKA)) {
			for (SecretRouteCatalog.BossRouteMode mode : SecretRouteCatalog.BossRouteMode.values()) {
				List<SecretRouteCatalog.RouteVariant> boss = SecretRouteCatalog.variantsFor(
					pack, null, SecretRouteCatalog.F7_BOSS_ROOM, mode, dummyDir);
				check(boss.size() == 1 && boss.get(0).getJsonKey().equalsIgnoreCase(mode.getRouteKey()),
					pack + " provides F7 boss predev route for " + mode);
			}
		}

		check(SecretRouteCatalog.safeRouteFile("../escape.json", dummyDir) == null, "path traversal route file is rejected");
		check(SecretRouteCatalog.safeRouteFile("my_routes", dummyDir) != null, "clean route filename is accepted and suffixed");
	}

	private static void checkGitHubDataSync() {
		try {
			Path hostedDir = Path.of("routes");
			byte[] fowBytes = Files.readAllBytes(hostedDir.resolve(SecretRouteDataSync.FOW_FILE));
			byte[] ppopkaBytes = Files.readAllBytes(hostedDir.resolve(SecretRouteDataSync.THREE_PPOPKA_FILE));
			byte[] locBytes = Files.readAllBytes(hostedDir.resolve(SecretRouteDataSync.SECRET_LOCATIONS_FILE));
			byte[] wpBytes = Files.readAllBytes(hostedDir.resolve(SecretRouteDataSync.WAYPOINTS_FILE));

			Path tmp = Files.createTempDirectory("ga-secret-routes-sync-");
			try {
				Map<String, byte[]> remote = new HashMap<>();
				remote.put(SecretRouteDataSync.VERSION_FILE,
					"{\"routesVersion\":\"1\",\"waypointsVersion\":\"1\"}".getBytes(StandardCharsets.UTF_8));
				remote.put(SecretRouteDataSync.FOW_FILE, fowBytes);
				remote.put(SecretRouteDataSync.THREE_PPOPKA_FILE, ppopkaBytes);
				remote.put(SecretRouteDataSync.SECRET_LOCATIONS_FILE, locBytes);
				remote.put(SecretRouteDataSync.WAYPOINTS_FILE, wpBytes);

				List<String> requested = new ArrayList<>();
				AtomicInteger reloads = new AtomicInteger();

				// 1. Fresh config dir imports everything
				SecretRouteDataSync.SyncOutcome first = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> { requested.add(file); return remote.get(file); },
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(first.getState() == SecretRouteDataSync.SyncState.UPDATED && first.getRoutesUpdated() && first.getWaypointsUpdated(),
					"first launch downloads both routes and waypoints into config folder");
				check(reloads.get() == 1, "first launch reloads catalogs once");
				check(Files.isRegularFile(tmp.resolve(SecretRouteDataSync.FOW_FILE))
					&& Files.isRegularFile(tmp.resolve(SecretRouteDataSync.THREE_PPOPKA_FILE))
					&& Files.isRegularFile(tmp.resolve(SecretRouteDataSync.SECRET_LOCATIONS_FILE))
					&& Files.isRegularFile(tmp.resolve(SecretRouteDataSync.WAYPOINTS_FILE))
					&& Files.isRegularFile(tmp.resolve(SecretRouteDataSync.VERSION_FILE)),
					"all 4 data files and version.json exist in config folder after initial sync");

				// 2. Matching tags on next launch only fetches version.json
				requested.clear();
				SecretRouteDataSync.SyncOutcome second = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> { requested.add(file); return remote.get(file); },
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(second.getState() == SecretRouteDataSync.SyncState.UP_TO_DATE && !second.getRoutesUpdated() && !second.getWaypointsUpdated(),
					"matching version tags skip downloads");
				check(requested.equals(List.of(SecretRouteDataSync.VERSION_FILE)),
					"matching version tags request only version.json, got " + requested);
				check(reloads.get() == 1, "no reload when already up to date");

				// 3. Bumping only routesVersion downloads only routes
				remote.put(SecretRouteDataSync.VERSION_FILE,
					"{\"routesVersion\":\"2\",\"waypointsVersion\":\"1\"}".getBytes(StandardCharsets.UTF_8));
				requested.clear();
				SecretRouteDataSync.SyncOutcome third = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> { requested.add(file); return remote.get(file); },
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(third.getState() == SecretRouteDataSync.SyncState.UPDATED && third.getRoutesUpdated() && !third.getWaypointsUpdated(),
					"routesVersion bump updates only routes");
				check(!requested.contains(SecretRouteDataSync.WAYPOINTS_FILE),
					"routesVersion bump does not re-download dungeon-waypoints.json");

				// 4. Bumping only waypointsVersion downloads only waypoints
				remote.put(SecretRouteDataSync.VERSION_FILE,
					"{\"routesVersion\":\"2\",\"waypointsVersion\":\"2\"}".getBytes(StandardCharsets.UTF_8));
				requested.clear();
				SecretRouteDataSync.SyncOutcome fourth = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> { requested.add(file); return remote.get(file); },
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(fourth.getState() == SecretRouteDataSync.SyncState.UPDATED && !fourth.getRoutesUpdated() && fourth.getWaypointsUpdated(),
					"waypointsVersion bump updates only waypoints");
				check(requested.equals(List.of(SecretRouteDataSync.VERSION_FILE, SecretRouteDataSync.WAYPOINTS_FILE)),
					"waypointsVersion bump requests only version.json and dungeon-waypoints.json");

				// 5. Deleting a local route file forces recovery even when tag matches
				Files.delete(tmp.resolve(SecretRouteDataSync.FOW_FILE));
				requested.clear();
				SecretRouteDataSync.SyncOutcome fifth = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> { requested.add(file); return remote.get(file); },
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(fifth.getRoutesUpdated() && !fifth.getWaypointsUpdated() && Files.isRegularFile(tmp.resolve(SecretRouteDataSync.FOW_FILE)),
					"missing local route file triggers automatic re-import");

				// 6. Malformed remote JSON is rejected and preserves local cache & version tag
				remote.put(SecretRouteDataSync.VERSION_FILE,
					"{\"routesVersion\":\"3\",\"waypointsVersion\":\"2\"}".getBytes(StandardCharsets.UTF_8));
				remote.put(SecretRouteDataSync.FOW_FILE, "{bad-json".getBytes(StandardCharsets.UTF_8));
				SecretRouteDataSync.SyncOutcome sixth = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> remote.get(file),
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(sixth.getState() == SecretRouteDataSync.SyncState.FAILED && !sixth.getRoutesUpdated(),
					"corrupt remote JSON fails safely without overwriting local cache");
				SecretRouteDataSync.VersionManifest preserved = SecretRouteDataSync.readLocalVersion(tmp);
				check(preserved != null && "2".equals(preserved.getRoutesVersion()),
					"corrupt remote JSON preserves previous local routesVersion tag");

				// 7. Offline failure preserves local files without throwing
				SecretRouteDataSync.SyncOutcome offline = SecretRouteDataSync.syncBlocking(
					tmp,
					(file, max) -> null,
					() -> { reloads.incrementAndGet(); return kotlin.Unit.INSTANCE; });
				check(offline.getState() == SecretRouteDataSync.SyncState.FAILED,
					"offline launch fails gracefully and preserves local files");

				// Confirm catalogs load cleanly from the synced temp config folder
				SecretRouteCatalog.reloadFromDisk(tmp);
				check(SecretRouteCatalog.isLoaded(), "SecretRouteCatalog loads from synced config dir");
				check(DungeonWaypointCatalog.reloadFromDisk(tmp.resolve(SecretRouteDataSync.WAYPOINTS_FILE)).available(),
					"DungeonWaypointCatalog loads from synced config dir");
			} finally {
				// Restore hostedDir for remaining tests in this check run
				SecretRouteCatalog.reloadFromDisk(hostedDir);
				DungeonWaypointCatalog.reloadFromDisk(hostedDir.resolve(SecretRouteDataSync.WAYPOINTS_FILE));
				deleteTree(tmp);
			}
		} catch (IOException error) {
			throw new AssertionError("GitHub data sync check failed", error);
		}
	}

	private static void checkOrientationInverseAndYawRoundTrips() {
		for (int rot = 0; rot < 4; rot++) {
			DungeonRoomOrientationRules.Candidate orient = new DungeonRoomOrientationRules.Candidate(rot, -168, 80, -136);
			int rx = 14, ry = 71, rz = 23;
			DungeonRoomOrientationRules.Position world = DungeonRoomOrientationRules.toWorld(orient, rx, ry, rz);
			check(world != null, "toWorld succeeds for rot " + rot);
			DungeonRoomOrientationRules.Position back = DungeonRoomOrientationRules.toRelative(orient, world.x(), world.y(), world.z());
			check(back != null && back.x() == rx && back.y() == ry && back.z() == rz,
				"integer toWorld/toRelative round-trip holds for rot " + rot);

			double[] worldD = DungeonRoomOrientationRules.toWorldDouble(orient, 14.25, 71.5, 23.75);
			check(worldD != null, "toWorldDouble succeeds for rot " + rot);
			double[] backD = DungeonRoomOrientationRules.toRelativeDouble(orient, worldD[0], worldD[1], worldD[2]);
			check(backD != null && Math.abs(backD[0] - 14.25) < 1e-6 && Math.abs(backD[1] - 71.5) < 1e-6 && Math.abs(backD[2] - 23.75) < 1e-6,
				"double toWorldDouble/toRelativeDouble round-trip holds for rot " + rot);

			float actualYaw = DungeonRoomOrientationRules.relativeToActualYaw(37.5f, rot);
			float relYaw = DungeonRoomOrientationRules.actualToRelativeYaw(actualYaw, rot);
			check(Math.abs(relYaw - 37.5f) < 1e-5f, "yaw round-trip holds for rot " + rot);
		}
	}

	private static void checkVariantSelectionAndCycling() {
		SecretRouteCatalog.Vec3i start0 = new SecretRouteCatalog.Vec3i(2, 70, 2);
		SecretRouteCatalog.Vec3i start1 = new SecretRouteCatalog.Vec3i(28, 70, 28);
		SecretRouteCatalog.SecretStep step0 = new SecretRouteCatalog.SecretStep(
			List.of(start0), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
			SecretRouteCatalog.SecretType.INTERACT, new SecretRouteCatalog.Vec3i(5, 70, 5));
		SecretRouteCatalog.SecretStep step1 = new SecretRouteCatalog.SecretStep(
			List.of(start1), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
			SecretRouteCatalog.SecretType.ITEM, new SecretRouteCatalog.Vec3i(25, 70, 25));

		List<SecretRouteCatalog.RouteVariant> variants = List.of(
			new SecretRouteCatalog.RouteVariant("TestRoom", 0, List.of(step0), start0),
			new SecretRouteCatalog.RouteVariant("TestRoom:1", 1, List.of(step1), start1));

		SecretRouteCatalog.Selection near1 = SecretRouteCatalog.selectClosest(variants, new SecretRouteCatalog.Vec3i(27, 70, 29));
		check(near1 != null && near1.getIndex() == 1, "closest variant picks nearest start location");

		SecretRouteCatalog.Selection tie = SecretRouteCatalog.selectClosest(variants, new SecretRouteCatalog.Vec3i(15, 70, 15));
		check(tie != null && tie.getIndex() == 0, "equal-distance tie breaks deterministically to lower variant number");

		check(SecretRouteCatalog.cycleIndex(0, 2, 1) == 1, "cycleIndex advances forward");
		check(SecretRouteCatalog.cycleIndex(1, 2, 1) == 0, "cycleIndex wraps forward");
		check(SecretRouteCatalog.cycleIndex(0, 2, -1) == 1, "cycleIndex wraps backward");
	}

	private static void checkLockedChestLeverLookup() {
		// Verify bundled secretlocations.json has entries and locked chest -> lever matching works
		boolean matchedAnyLever = false;
		for (String srmName : SecretRouteCatalog.bundledRoomNameMap().values()) {
			List<SecretRouteCatalog.RoomSecretEntry> entries = SecretRouteCatalog.secretLocationsFor(srmName);
			for (SecretRouteCatalog.RoomSecretEntry entry : entries) {
				if ("chest".equalsIgnoreCase(entry.getCategory())) {
					SecretRouteCatalog.RoomSecretEntry lever = SecretRouteCatalog.findLockedChestLever(srmName, entry.getPos());
					if (lever != null) {
						check("lever".equalsIgnoreCase(lever.getCategory()), "matched locked chest entry is a lever");
						matchedAnyLever = true;
						break;
					}
				}
			}
			if (matchedAnyLever) break;
		}
		check(matchedAnyLever, "bundled secretlocations.json resolves at least one locked chest to its lever");
	}

	private static void checkItemProximityAndEtherwarpAutoSkip() {
		ItemSecretProximityTracker tracker = new ItemSecretProximityTracker(1_500_000_000L);
		BlockPos target = new BlockPos(10, 70, 10);
		check(!tracker.update("Room", 0, true, target, new BlockPos(20, 70, 20), 0L), "far player does not arm timer");
		check(!tracker.isPending(), "tracker stays idle when out of range");
		check(!tracker.update("Room", 0, true, target, new BlockPos(11, 70, 10), 1_000_000_000L), "nearby player arms timer");
		check(tracker.isPending(), "tracker is pending after entering 2-block radius");
		check(!tracker.update("Room", 0, true, target, new BlockPos(11, 70, 10), 2_499_999_999L), "timer waits full delay");
		check(tracker.update("Room", 0, true, target, new BlockPos(11, 70, 10), 2_500_000_000L), "timer fires at deadline");
		check(!tracker.isPending(), "tracker resets after firing");

		List<BlockPos> ews = List.of(new BlockPos(0, 70, 0), new BlockPos(5, 70, 0), new BlockPos(10, 70, 0));
		int skipped = SecretRouteSession.advanceEtherwarpIndex(ews, Set.of(), 0, 10.5, 71.0, 0.5, 1.5, true);
		check(skipped == 3, "auto-skip jumps past earlier etherwarps when player lands on last etherwarp, got " + skipped);
		int noSkip = SecretRouteSession.advanceEtherwarpIndex(ews, Set.of(), 0, 10.5, 71.0, 0.5, 1.5, false);
		check(noSkip == 0, "with auto-skip off, distant later etherwarp does not advance current index");
		int brokenSkip = SecretRouteSession.advanceEtherwarpIndex(ews, Set.of(new BlockPos(0, 70, 0)), 0, 0.5, 71.0, 0.5, 1.5, true);
		check(brokenSkip == 0, "broken etherwarp block is not treated as reached");
	}

	private static void checkPersonalBestsAndRouteAttempt() {
		AtomicLong clock = new AtomicLong(1_000_000_000L);
		SecretRouteAttempt attempt = new SecretRouteAttempt(clock::get);
		SecretRouteCatalog.SecretStep s0 = new SecretRouteCatalog.SecretStep(
			List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
			SecretRouteCatalog.SecretType.INTERACT, new SecretRouteCatalog.Vec3i(1, 70, 1));
		SecretRouteCatalog.SecretStep s1 = new SecretRouteCatalog.SecretStep(
			List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
			SecretRouteCatalog.SecretType.ITEM, new SecretRouteCatalog.Vec3i(2, 70, 2));
		SecretRouteCatalog.SecretStep exit = new SecretRouteCatalog.SecretStep(
			List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
			SecretRouteCatalog.SecretType.EXITROUTE, new SecretRouteCatalog.Vec3i(3, 70, 3));
		attempt.bindRoute(List.of(s0, s1, exit));

		clock.set(3_500_000_000L);
		check(attempt.completeStep(0) == null, "first secret does not finish 2-secret route");
		clock.set(7_250_000_000L);
		Long finished = attempt.completeStep(1);
		check(finished != null && finished == 6_250L, "completing last collectible secret returns total room ms (ignoring exitroute)");
		check(attempt.splitsMillis().equals(List.of(2_500L, 6_250L)), "splits record cumulative timestamps");
		check(SecretRoutePersonalBestSession.formatDuration(6_250L).equals("6.250s"), "PB duration formats cleanly");
		try {
			String sessionSource = Files.readString(Path.of("src", "client", "kotlin", "geiler", "addons", "client",
				"dungeon", "secretroutes", "SecretRouteSession.kt"));
			check(!sessionSource.contains("SecretRouteAttempt { nowNanos }")
				&& sessionSource.contains("SecretRouteAttempt()"),
				"SecretRouteSession must construct SecretRouteAttempt with a live advancing clock, not a frozen timestamp");
		} catch (IOException error) {
			throw new AssertionError("Could not read SecretRouteSession.kt", error);
		}

		try {
			Path tmp = Files.createTempDirectory("ga-sr-pb-");
			try {
				Path file = tmp.resolve("pb.json");
				SecretRoutePersonalBestSession store = new SecretRoutePersonalBestSession(file);
				check(store.record("Altar-6", 8_000L), "first PB records");
				check(!store.record("Altar-6:1", 9_000L), "slower run does not replace PB (variant suffix normalized)");
				check(store.record("Altar-6:1", 6_250L), "faster run replaces PB");
				check(store.get("Altar-6") == 6_250L, "PB readback matches");
				ClientJsonFile.flush();

				SecretRoutePersonalBestSession reloaded = new SecretRoutePersonalBestSession(file);
				check(reloaded.get("Altar-6") == 6_250L, "PB persists cleanly across reload");
				check(reloaded.remove("Altar-6") && reloaded.get("Altar-6") == -1L, "PB removal works");
			} finally {
				ClientJsonFile.flush();
				deleteTree(tmp);
			}
		} catch (IOException error) {
			throw new AssertionError("PB persistence check failed", error);
		}
	}

	private static void checkPreferencesAndColorProfiles() {
		try {
			Path tmp = Files.createTempDirectory("ga-sr-pref-");
			try {
				Path overrides = tmp.resolve("room-overrides.json");
				Path profiles = tmp.resolve("profiles");
				SecretRoutePreferencesSession prefs = new SecretRoutePreferencesSession(overrides, profiles);
				check(prefs.isRoomEnabled("Altar-6"), "rooms default to enabled");
				check(!prefs.toggleRoom("Altar-6") && !prefs.isRoomEnabled("Altar"), "disabling room matches both SRM and Odin names");
				prefs.setPackOverride("Altar", SecretRouteCatalog.RoomPackOverride.THREE_PPOPKA);
				check(prefs.packOverride("Altar-6") == SecretRouteCatalog.RoomPackOverride.THREE_PPOPKA, "pack override persists canonically");

				Map<String, Object> profile = new LinkedHashMap<>();
				profile.put("Line Color", new int[] { 10, 20, 30, 255 });
				profile.put("Line Width", 7f);
				profile.put("Through Walls", false);
				profile.put("Line Type", "PARTICLES");
				check(prefs.saveColorProfile("my-theme", profile), "valid color profile saves");
				check(!prefs.saveColorProfile("../bad", profile), "path traversal color profile name rejected");
				ClientJsonFile.flush();

				SecretRoutePreferencesSession reloaded = new SecretRoutePreferencesSession(overrides, profiles);
				check(!reloaded.isRoomEnabled("Altar-6"), "disabled room survives reload");
				check(reloaded.packOverride("Altar-6") == SecretRouteCatalog.RoomPackOverride.THREE_PPOPKA, "pack override survives reload");
				SecretRoutePreferencesSession.ColorProfileData loaded = reloaded.loadColorProfile("my-theme");
				check(loaded != null && loaded.getColors().get("Line Color")[1] == 20
					&& loaded.getNumbers().get("Line Width") == 7f
					&& Boolean.FALSE.equals(loaded.getToggles().get("Through Walls"))
					&& "PARTICLES".equals(loaded.getChoices().get("Line Type")),
					"color profile round-trips all typed entries");
			} finally {
				ClientJsonFile.flush();
				deleteTree(tmp);
			}
		} catch (IOException error) {
			throw new AssertionError("Preferences/profile check failed", error);
		}
	}

	private static void checkRecorderRoundTrip() {
		SecretRouteRecorder recorder = new SecretRouteRecorder(ignored -> kotlin.Unit.INSTANCE, ignored -> kotlin.Unit.INSTANCE);
		JsonObject recorded = recorder.recordStepForTest(
			"Altar-6",
			2,
			List.of(new SecretRouteCatalog.Vec3i(1, 70, 1), new SecretRouteCatalog.Vec3i(4, 70, 5)),
			List.of(new SecretRouteCatalog.Vec3i(3, 71, 4)),
			SecretRouteCatalog.SecretType.INTERACT,
			new SecretRouteCatalog.Vec3i(5, 70, 6));
		List<SecretRouteCatalog.RouteVariant> parsed = SecretRouteCatalog.parseVariants(recorded, "Altar-6", SecretRouteCatalog.BossRouteMode.ADG);
		check(parsed.size() == 1 && parsed.get(0).getVariantNumber() == 2 && parsed.get(0).getSteps().size() == 1,
			"recorded route JSON parses back via SecretRouteCatalog");
		SecretRouteCatalog.SecretStep step = parsed.get(0).getSteps().get(0);
		check(step.getLocations().size() == 2 && step.getEtherwarps().size() == 1
			&& step.getSecretType() == SecretRouteCatalog.SecretType.INTERACT
			&& step.getSecretLocation().equals(new SecretRouteCatalog.Vec3i(5, 70, 6)),
			"recorded step fields round-trip losslessly");
	}

	private static void checkModuleSpecAndBossBounds() {
		ModuleSettingsSpec.Spec spec = ModuleSettingsSpec.of("Secret Routes");
		check(spec.getSettings().size() >= 80, "Secret Routes settings spec loaded cleanly");
		SecretRoutesModule module = SecretRoutesModule.INSTANCE;
		check("Secret Routes".equals(module.name()), "Secret Routes module name is exact");
		check(!module.isEnabled(), "Secret Routes defaults to disabled");
		check(SecretRouteRoomResolver.isF7Floor(DungeonFloor.F7) && SecretRouteRoomResolver.isF7Floor(DungeonFloor.M7)
			&& !SecretRouteRoomResolver.isF7Floor(DungeonFloor.F6), "F7/M7 floor gate is exact");
		check(SecretRouteRoomResolver.isInBossBounds(50, 50) && !SecretRouteRoomResolver.isInBossBounds(-100, -100),
			"F7 boss bounding box matches SRM");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("SecretRoutesChecks: " + message);
	}

	private static void deleteTree(Path root) throws IOException {
		if (!Files.exists(root)) return;
		try (var paths = Files.walk(root)) {
			for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
		}
	}
}
