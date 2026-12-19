package geiler.addons.client.sync;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import geiler.addons.client.party.ShitterListRules;
import geiler.addons.client.presentation.PlayerPresentationProfiles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Offline checks for the unified sync list: parsing, per-toggle visibility, upload body, pending-upload decision. */
public final class SyncChecks {
	private static final String ALICE = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
	private static final String BOB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
	private static final String CARL = "cccccccccccccccccccccccccccccccc";
	private static final String DAVE = "dddddddddddddddddddddddddddddddd";

	private SyncChecks() { }

	public static void run() {
		checkParseSkipsBadUsers();
		checkPrefixUsers();
		checkEntryRespectsToggles();
		checkEntryDropsInvalidFields();
		checkSharedReports();
		checkBuildProfileAndBody();
		checkOwnReports();
		checkUploadDecision();
		checkSizeBoundsAreWorkerBounds();
		checkShareAndShowAreIndependent();
		checkClearRequest();
		checkIntervalAndJitter();
		checkTickAction();
	}

	private static final String LIST = "{\"version\":2,\"updatedAt\":9,\"users\":{"
		+ "\"" + ALICE + "\":{\"name\":\"Alice\",\"profile\":{\"prefix\":1,\"alias\":\"Ally\",\"color\":\"#FF0000\","
		+ "\"size\":[2.0,1.0,1.5],\"cos\":{\"halo\":{\"style\":\"plain\"}}},"
		+ "\"reports\":[{\"t\":\"" + CARL + "\",\"n\":\"Carl\",\"r\":\"threw pad\",\"u\":5}]},"
		+ "\"" + BOB + "\":{\"name\":\"Bob\",\"profile\":{},\"reports\":[]},"
		+ "\"not-a-uuid\":{\"name\":\"Bad\",\"profile\":{},\"reports\":[]},"
		+ "\"" + DAVE + "\":{\"name\":\"bad name!\",\"profile\":{},\"reports\":[]},"
		+ "\"" + CARL + "\":{\"name\":\"Carl\",\"profile\":\"oops\",\"reports\":7}}}";

	private static Map<String, SyncRules.User> users() {
		Map<String, SyncRules.User> parsed = SyncRules.parseList(LIST);
		require(parsed != null, "list parses");
		return parsed;
	}

	private static void checkParseSkipsBadUsers() {
		Map<String, SyncRules.User> users = users();
		require(users.containsKey(ALICE) && users.containsKey(BOB), "good users kept");
		require(!users.containsKey("not-a-uuid"), "bad uuid skipped");
		require(!users.containsKey(DAVE), "bad name skipped");
		require(users.containsKey(CARL) && users.get(CARL).getProfile().size() == 0 && users.get(CARL).getReports().isEmpty(),
			"a user with a malformed profile and reports stays, with nothing shared");
		require(SyncRules.parseList("not json") == null, "broken JSON is rejected");
		require(SyncRules.parseList("{\"users\":[]}") != null && SyncRules.parseList("{\"users\":[]}").isEmpty(), "empty list is fine");
		require(SyncRules.parseList(null) == null, "null is rejected");
	}

	private static void checkPrefixUsers() {
		Map<String, String> prefix = SyncRules.prefixUsers(users());
		require(prefix.size() == 1 && "Alice".equals(prefix.get(ALICE)), "only users whose profile has prefix=1 count");
	}

	private static void checkEntryRespectsToggles() {
		SyncRules.User alice = users().get(ALICE);
		PlayerPresentationProfiles.Entry all = SyncRules.entryFor(alice, new SyncRules.Toggles(true, true, true, true, true));
		require(all != null && "Ally".equals(all.alias()) && all.color() != null && all.color() == 0xFF0000, "names toggle shows alias and color");
		require(all.hasSizeOverride() && all.sizeX() == 2.0f && all.sizeY() == 1.0f && all.sizeZ() == 1.5f, "size toggle shows size");
		require(all.effectMetadata() != null && all.effectMetadata().contains("\"cosmetics\"") && all.effectMetadata().contains("halo"),
			"cosmetics are wrapped for the existing codec");

		PlayerPresentationProfiles.Entry namesOnly = SyncRules.entryFor(alice, new SyncRules.Toggles(false, true, false, false, false));
		require(namesOnly != null && "Ally".equals(namesOnly.alias()) && !namesOnly.hasSizeOverride() && namesOnly.effectMetadata() == null,
			"toggles off hide size and cosmetics");
		PlayerPresentationProfiles.Entry sizeOnly = SyncRules.entryFor(alice, new SyncRules.Toggles(false, false, true, false, false));
		require(sizeOnly != null && sizeOnly.alias() == null && sizeOnly.color() == null && sizeOnly.hasSizeOverride(), "size only");
		require(SyncRules.entryFor(alice, new SyncRules.Toggles(false, false, false, true, true)) == null, "nothing visible gives no entry");
		require(SyncRules.entryFor(users().get(BOB), new SyncRules.Toggles(true, true, true, true, true)) == null, "empty profile gives no entry");
	}

	private static void checkEntryDropsInvalidFields() {
		JsonObject profile = JsonParser.parseString(
			"{\"alias\":\"has\\u00a7code\",\"color\":\"red\",\"size\":[9,1,1],\"gradient\":[\"#FF0000\"],"
				+ "\"cos\":{\"head\":{\"style\":\"x\"}}}").getAsJsonObject();
		SyncRules.User user = new SyncRules.User(ALICE, "Alice", profile, List.of());
		PlayerPresentationProfiles.Entry entry = SyncRules.entryFor(user, new SyncRules.Toggles(true, true, true, true, true));
		require(entry != null && entry.alias() == null && entry.color() == null && !entry.hasSizeOverride() && entry.gradient().isEmpty(),
			"each invalid field is dropped on its own");
		require(entry.effectMetadata() != null, "valid cosmetics survive their invalid neighbours");

		JsonObject both = JsonParser.parseString("{\"color\":\"#FFFFFF\",\"gradient\":[\"#FF0000\",\"#00FF00\"],\"anim\":0.5}").getAsJsonObject();
		PlayerPresentationProfiles.Entry g = SyncRules.entryFor(new SyncRules.User(ALICE, "Alice", both, List.of()),
			new SyncRules.Toggles(true, true, true, true, true));
		require(g != null && g.color() == null && g.gradient().size() == 2 && g.animation() != null, "gradient wins over color");
	}

	private static void checkSharedReports() {
		Map<String, ShitterListRules.PlayerRecord> shared = SyncRules.sharedReports(users());
		ShitterListRules.PlayerRecord carl = shared.get(CARL);
		require(carl != null && "Carl".equals(carl.targetName) && carl.entries.size() == 1, "report grouped under its target");
		ShitterListRules.Entry entry = carl.entries.values().iterator().next();
		require("Alice".equals(entry.reporterName) && "threw pad".equals(entry.reason) && ALICE.equals(entry.reporterUuid)
			&& entry.updatedAt == 5L, "reporter is the owning user");
	}

	private static void checkBuildProfileAndBody() {
		JsonObject cos = JsonParser.parseString("{\"halo\":{\"style\":\"plain\"}}").getAsJsonObject();
		SyncRules.Toggles all = new SyncRules.Toggles(true, true, true, true, true);
		JsonObject full = SyncRules.buildProfile(all, "Ally", 0xFF0000, List.of(), null, new float[] {2f, 1f, 1.5f}, cos);
		require(full.get("prefix").getAsInt() == 1 && "Ally".equals(full.get("alias").getAsString())
			&& "#FF0000".equals(full.get("color").getAsString()) && full.getAsJsonArray("size").size() == 3
			&& full.getAsJsonObject("cos").has("halo"), "full profile");

		JsonObject prefixOnly = SyncRules.buildProfile(new SyncRules.Toggles(false, false, false, true, false), "Ally", 0xFF0000,
			List.of(), null, new float[] {2f, 1f, 1.5f}, cos);
		require(prefixOnly.size() == 1 && prefixOnly.has("prefix"), "toggles off keep that data out of the upload");

		JsonObject gradient = SyncRules.buildProfile(all, null, 0xFF0000, List.of(0x112233, 0xAABBCC), 0.5f, null, null);
		require(!gradient.has("color") && gradient.getAsJsonArray("gradient").size() == 2
			&& "#112233".equals(gradient.getAsJsonArray("gradient").get(0).getAsString()) && gradient.get("anim").getAsFloat() == 0.5f,
			"gradient replaces color and carries its speed");

		JsonObject empty = SyncRules.buildProfile(new SyncRules.Toggles(false, false, false, false, true), null, null, List.of(), null, null, null);
		require(empty.size() == 0, "no shared categories gives an empty profile");

		String withReports = SyncRules.uploadBody("Alice", "abc", full, List.of(new SyncRules.Report(CARL, "Carl", "threw pad", 5L)));
		JsonObject body = JsonParser.parseString(withReports).getAsJsonObject();
		JsonArray reports = body.getAsJsonArray("reports");
		require("Alice".equals(body.get("name").getAsString()) && "abc".equals(body.get("serverId").getAsString())
			&& body.has("profile") && reports.size() == 1 && CARL.equals(reports.get(0).getAsJsonObject().get("t").getAsString())
			&& "threw pad".equals(reports.get(0).getAsJsonObject().get("r").getAsString()), "upload body shape");
		require(!JsonParser.parseString(SyncRules.uploadBody("Alice", "abc", full, null)).getAsJsonObject().has("reports"),
			"shitter toggle off sends no reports key, so the server keeps them");
	}

	private static void checkOwnReports() {
		Map<String, ShitterListRules.PlayerRecord> local = new LinkedHashMap<>();
		ShitterListRules.upsert(local, CARL, "Carl", ALICE, "Alice", "mine", 1L);
		ShitterListRules.upsert(local, DAVE, "Dave", BOB, "Bob", "not mine", 2L);
		ShitterListRules.upsert(local, null, "NoUuid", ALICE, "Alice", "name only", 3L);
		List<SyncRules.Report> own = SyncRules.ownReports(local, ALICE);
		require(own.size() == 1 && CARL.equals(own.get(0).getTargetUuid()) && "mine".equals(own.get(0).getReason()),
			"only my own, uuid-resolved reports are uploaded");
	}

	private static void checkUploadDecision() {
		SyncRules.UploadState fresh = new SyncRules.UploadState();
		SyncRules.Toggles on = new SyncRules.Toggles(true, false, false, false, false);
		SyncRules.Toggles off = new SyncRules.Toggles(false, false, false, false, false);
		String hash = SyncRules.payloadHash(new JsonObject(), null);
		require(SyncRules.needsUpload(on, fresh, hash), "first session uploads");
		require(!SyncRules.needsUpload(off, fresh, hash), "all toggles off never uploads");
		SyncRules.UploadState done = new SyncRules.UploadState();
		done.lastHash = hash;
		require(!SyncRules.needsUpload(on, done, hash), "nothing changed, no request");
		require(SyncRules.needsUpload(on, done, SyncRules.payloadHash(JsonParser.parseString("{\"prefix\":1}").getAsJsonObject(), null)),
			"a changed payload uploads");
		done.pending = true;
		require(SyncRules.needsUpload(on, done, hash), "a flagged-uncompleted upload is retried");
		require(!SyncRules.payloadHash(new JsonObject(), null).equals(SyncRules.payloadHash(new JsonObject(), List.of())),
			"shitter toggle on with zero reports differs from toggle off");
	}

	private static void checkSizeBoundsAreWorkerBounds() {
		JsonObject low = JsonParser.parseString("{\"size\":[0.1,0.1,0.1]}").getAsJsonObject();
		JsonObject high = JsonParser.parseString("{\"size\":[4.0,4.0,4.0]}").getAsJsonObject();
		JsonObject out = JsonParser.parseString("{\"size\":[0.05,1,1]}").getAsJsonObject();
		SyncRules.Toggles t = new SyncRules.Toggles(false, false, true, false, false);
		require(SyncRules.entryFor(new SyncRules.User(ALICE, "A", low, List.of()), t) != null, "0.1 accepted");
		require(SyncRules.entryFor(new SyncRules.User(ALICE, "A", high, List.of()), t) != null, "4.0 accepted");
		require(SyncRules.entryFor(new SyncRules.User(ALICE, "A", out, List.of()), t) == null, "below 0.1 dropped");
	}

	private static void checkClearRequest() {
		JsonObject clear = JsonParser.parseString(SyncRules.clearBody("Alice", "abc")).getAsJsonObject();
		require(clear.get("clear").getAsBoolean() && !clear.has("profile") && !clear.has("reports"), "clear-only body carries no data");
		JsonObject withData = JsonParser.parseString(SyncRules.uploadBody("Alice", "abc", new JsonObject(), List.of(), true)).getAsJsonObject();
		require(withData.get("clear").getAsBoolean() && withData.has("profile"), "clear and share again fit in one request");
		require(!JsonParser.parseString(SyncRules.uploadBody("Alice", "abc", new JsonObject(), null)).getAsJsonObject().has("clear"),
			"a normal upload never clears");
		SyncRules.UploadState state = new SyncRules.UploadState();
		require(!SyncRules.needsClear(state), "no clear by default");
		state.clear = true;
		require(SyncRules.needsClear(state), "the clear flag is honoured even with every Share switch off");
	}

	private static void checkShareAndShowAreIndependent() {
		Map<String, SyncRules.User> users = users();
		SyncRules.Toggles none = new SyncRules.Toggles(false, false, false, false, false);
		SyncRules.Toggles names = new SyncRules.Toggles(false, true, false, false, false);
		SyncRules.Toggles shitter = new SyncRules.Toggles(false, false, false, false, true);

		require(SyncRules.visibleEntries(users, none, none, BOB).isEmpty(), "show off hides other players' data");
		require(SyncRules.visibleEntries(users, none, names, BOB).isEmpty(), "share on does not show others");
		require(SyncRules.visibleEntries(users, names, none, BOB).size() == 1, "show on applies other players' names");
		List<PlayerPresentationProfiles.Entry> own = SyncRules.visibleEntries(users, none, new SyncRules.Toggles(true, true, true, false, false), ALICE);
		require(own.size() == 1 && own.get(0).effectMetadata() != null, "your own row comes back when you share, so it is not wiped");

		require(SyncRules.visibleReports(users, none, none, ALICE).isEmpty(), "no switches, no reports");
		require(SyncRules.visibleReports(users, shitter, none, BOB).containsKey(CARL), "show applies everyone's reports");
		require(SyncRules.visibleReports(users, none, shitter, ALICE).containsKey(CARL), "share alone keeps your own reports");
		require(SyncRules.visibleReports(users, none, shitter, BOB).isEmpty(), "share alone hides other players' reports");
		require(!names.union(shitter).cosmetics && names.union(shitter).names && names.union(shitter).shitter, "union");
		require(names.equals(new SyncRules.Toggles(false, true, false, false, false)), "toggles equality");
		require(!names.equals(shitter), "toggles inequality");
	}

	private static void checkIntervalAndJitter() {
		require(SyncRules.clampIntervalMinutes(0) == 3, "interval clamped to minimum 3 min");
		require(SyncRules.clampIntervalMinutes(1) == 3, "1 min clamped to minimum 3 min");
		require(SyncRules.clampIntervalMinutes(3) == 3, "3 min kept");
		require(SyncRules.clampIntervalMinutes(10) == 10, "10 min kept");
		require(SyncRules.clampIntervalMinutes(999) == 60, "interval clamped to maximum 60 min");

		require(SyncRules.nextDelayMillis(3, 0.0) == 180_000L, "zero jitter is exact base interval");
		require(SyncRules.nextDelayMillis(3, -1.0) == 165_000L, "min jitter subtracts 15s");
		require(SyncRules.nextDelayMillis(3, 1.0) == 195_000L, "max jitter adds 15s");
		require(SyncRules.nextDelayMillis(1, -5.0) == 165_000L, "out-of-range interval and jitter clamped");
		require(SyncRules.nextDelayMillis(5, Double.NaN) == 300_000L, "NaN jitter falls back to zero");
	}

	private static void checkTickAction() {
		SyncRules.Toggles off = new SyncRules.Toggles(false, false, false, false, false);
		SyncRules.Toggles showOnly = new SyncRules.Toggles(true, false, false, false, false);
		SyncRules.Toggles shareOnly = new SyncRules.Toggles(false, true, false, false, false);
		String hashA = SyncRules.payloadHash(JsonParser.parseString("{\"alias\":\"A\"}").getAsJsonObject(), null, "Alice");
		String hashB = SyncRules.payloadHash(JsonParser.parseString("{\"alias\":\"B\"}").getAsJsonObject(), null, "Alice");

		SyncRules.UploadState clean = new SyncRules.UploadState();
		clean.lastHash = hashA;

		require(SyncRules.tickAction(off, off, clean, hashA) == SyncRules.TickAction.SKIP, "all off skips network");
		require(SyncRules.tickAction(showOnly, off, clean, hashA) == SyncRules.TickAction.READ_ONLY, "show-only reads");
		require(SyncRules.tickAction(off, shareOnly, clean, hashA) == SyncRules.TickAction.READ_ONLY, "clean share reads");
		require(SyncRules.tickAction(off, shareOnly, clean, hashB) == SyncRules.TickAction.WRITE_AND_READ, "dirty share writes");

		SyncRules.UploadState pending = new SyncRules.UploadState();
		pending.lastHash = hashA;
		pending.pending = true;
		require(SyncRules.tickAction(off, shareOnly, pending, hashA) == SyncRules.TickAction.WRITE_AND_READ, "pending retries write");

		SyncRules.UploadState clearing = new SyncRules.UploadState();
		clearing.clear = true;
		require(SyncRules.tickAction(off, off, clearing, hashA) == SyncRules.TickAction.WRITE_AND_READ, "clear writes even with switches off");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
