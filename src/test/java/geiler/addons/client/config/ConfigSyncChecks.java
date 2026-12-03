package geiler.addons.client.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Offline checks for Config Sync: which files travel, the folder selection, archive round trip, hash, launch decision, version guard. */
public final class ConfigSyncChecks {
	private static final String OWN = "config/geileraddons/";

	private ConfigSyncChecks() { }

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkFilter();
		checkSelection();
		checkArchive();
		checkDecision();
		checkVersion();
		checkGistJson();
		checkToken();
		checkProgress();
	}

	private static void checkProgress() {
		ConfigSyncRules.Stage up = ConfigSyncRules.Stage.UPLOADING;
		require("Uploading 412 / 1203 KB (34%)".equals(ConfigSyncRules.progressLine(up, 412L * 1024, 1203L * 1024)), "upload line");
		require(ConfigSyncRules.progressLine(up, 5000, 0).endsWith("(0%)"), "unknown total is 0%");
		require(ConfigSyncRules.progressLine(up, 9999, 1024).endsWith("(100%)"), "overshoot clamps to 100%");
		require(ConfigSyncRules.progressFraction(up, 512, 1024) == 0.5f, "half bar");
		require(ConfigSyncRules.progressFraction(ConfigSyncRules.Stage.WAITING, 0, 0) == 1f, "waiting bar full");
		require(ConfigSyncRules.progressFraction(ConfigSyncRules.Stage.DONE, 1, 1) == null, "no bar when done");
		require(ConfigSyncRules.progressLine(ConfigSyncRules.Stage.DONE, 1, 1).isEmpty(), "done shows the result instead");
	}

	private static void checkFilter() {
		require(ConfigSyncRules.isSynced(OWN + "config.json"), "config.json syncs");
		require(ConfigSyncRules.isSynced(OWN + "macros/a.json"), "macros sync");
		require(ConfigSyncRules.isSynced("options.txt"), "options.txt can sync");
		require(ConfigSyncRules.isSynced("config/othermod/settings.json"), "other mods can sync");
		require(!ConfigSyncRules.isSynced(OWN + "discord-token.json"), "discord token stays local");
		require(!ConfigSyncRules.isSynced(OWN + "sub/any-TOKEN.json"), "any token file stays local");
		require(!ConfigSyncRules.isSynced("config/othermod/accounts.json"), "account files stay local");
		require(!ConfigSyncRules.isSynced("config/othermod/api-secret.txt"), "secret files stay local");
		require(!ConfigSyncRules.isSynced("config/othermod/session.dat"), "session files stay local");
		require(!ConfigSyncRules.isSynced(OWN + "exports/a.gacfg.zip"), "exports stay local");
		require(!ConfigSyncRules.isSynced(OWN + "captures/inventory.txt"), "captures stay local");
		require(!ConfigSyncRules.isSynced(OWN + "neu-constants/bestiary.json"), "neu cache stays local");
		require(!ConfigSyncRules.isSynced(OWN + "neu-item-list.json.gz"), "neu item list stays local");
		require(!ConfigSyncRules.isSynced(OWN + "config.json.bak-before-onyx"), "config backups stay local");
		require(!ConfigSyncRules.isSynced("a.tmp"), "temp files stay local");
		require(!ConfigSyncRules.isSynced("mods/evil.json"), "mods never sync");
		require(!ConfigSyncRules.isSynced("MODS/x.json"), "block list ignores case");
		require(!ConfigSyncRules.isSynced("saves/world/level.dat"), "saves never sync");
		require(!ConfigSyncRules.isSynced("config/x/run.jar"), "jars never sync");
		require(!ConfigSyncRules.isSynced("config/x/run.bat"), "scripts never sync");
		require(ConfigSyncRules.blocked("mods") && ConfigSyncRules.blocked("logs") && !ConfigSyncRules.blocked("config"), "browser block list");
		require(!ConfigSyncRules.isSynced("../x.json"), "parent path rejected");
		require(!ConfigSyncRules.isSynced("/x.json"), "absolute path rejected");
		require(!ConfigSyncRules.isSynced("C:/x.json"), "drive path rejected");
		require(!ConfigSyncRules.isSynced(""), "empty path rejected");
	}

	private static void checkSelection() {
		ConfigSyncRules.Selection def = ConfigSyncRules.Selection.DEFAULT;
		require(ConfigSyncRules.selected(OWN + "config.json", def), "default syncs own config");
		require(!ConfigSyncRules.selected("options.txt", def), "default leaves the rest");
		require(!ConfigSyncRules.selected("config/geileraddons2/x.json", def), "prefix needs a folder boundary");

		ConfigSyncRules.Selection sel = ConfigSyncRules.toggle(def, "config");
		require(ConfigSyncRules.selected("config/othermod/a.json", sel), "ticking a folder takes everything in it");
		require(sel.getInclude().equals(Set.of("config")), "child rule folded into the folder, got " + sel);
		sel = ConfigSyncRules.toggle(sel, "config/othermod/cache");
		require(!ConfigSyncRules.selected("config/othermod/cache/x.json", sel), "unticked subfolder is left out");
		require(ConfigSyncRules.selected("config/othermod/a.json", sel), "sibling still syncs");
		require(ConfigSyncRules.tick("config", sel) == ConfigSyncRules.Tick.PARTIAL, "folder with an exclusion is partial");
		require(ConfigSyncRules.tick("config/othermod/cache", sel) == ConfigSyncRules.Tick.OFF, "excluded folder off");
		require(ConfigSyncRules.tick("config/othermod/a.json", sel) == ConfigSyncRules.Tick.ON, "file under ticked folder on");
		require(ConfigSyncRules.tick("", sel) == ConfigSyncRules.Tick.PARTIAL, "instance root shows partial");
		sel = ConfigSyncRules.toggle(sel, "config");
		require(ConfigSyncRules.selected("config/othermod/cache/x.json", sel), "partial folder ticks fully on");
		require(sel.getExclude().isEmpty(), "redundant exclusions dropped");
		sel = ConfigSyncRules.toggle(sel, "config");
		require(!ConfigSyncRules.selected(OWN + "config.json", sel), "own config can be unticked");
		require(sel.getInclude().isEmpty() && sel.getExclude().isEmpty(), "nothing left, got " + sel);
		require(ConfigSyncRules.toggle(def, "mods").equals(def), "blocked folders cannot be ticked");

		ConfigSyncRules.Selection dirty = ConfigSyncRules.Selection.clean(Arrays.asList("config", null, "../x", "mods", "a\\b"), List.of("config/x"));
		require(dirty.getInclude().equals(Set.of("config")), "clean drops unsafe and blocked rules, got " + dirty);
		require(dirty.getExclude().equals(Set.of("config/x")), "clean keeps safe exclusions");

		ConfigSyncRules.Selection two = ConfigSyncRules.toggle(ConfigSyncRules.toggle(def, "options.txt"), OWN + "macros");
		String meta = ConfigSyncRules.metaJson("h", "2.1.0", 1, 10, "pc", "now", two);
		require(meta.contains("\"format\":2"), "meta carries the format");
		String gist = "{\"id\":\"abc\",\"files\":{\"" + ConfigSyncRules.META_FILE + "\":{\"content\":" + quote(meta) + "},"
			+ "\"" + ConfigSyncRules.DATA_FILE + "\":{\"content\":\"QUJD\"}}}";
		ConfigSyncRules.Remote remote = ConfigSyncRules.parseGist(gist);
		require(remote != null && remote.getFormat() == 2 && two.equals(remote.getSelection()), "selection round-trips through meta");
	}

	private static void checkArchive() throws Exception {
		ConfigSyncRules.Selection sel = ConfigSyncRules.toggle(ConfigSyncRules.toggle(ConfigSyncRules.Selection.DEFAULT, "options.txt"), "config/othermod");
		sel = ConfigSyncRules.toggle(sel, "config/othermod/cache");
		Path root = Files.createTempDirectory("ga-sync-src");
		Files.createDirectories(root.resolve(OWN + "macros"));
		Files.writeString(root.resolve(OWN + "config.json"), "{\"a\":1}");
		Files.writeString(root.resolve(OWN + "macros/m.json"), "[]");
		Files.writeString(root.resolve(OWN + "discord-token.json"), "{\"token\":\"secret\"}");
		Files.writeString(root.resolve("options.txt"), "fov:90");
		Files.createDirectories(root.resolve("config/othermod/cache"));
		Files.writeString(root.resolve("config/othermod/a.json"), "{}");
		Files.writeString(root.resolve("config/othermod/cache/big.bin"), "x");
		Files.createDirectories(root.resolve("config/unticked"));
		Files.writeString(root.resolve("config/unticked/b.json"), "{}");
		Files.createDirectories(root.resolve("mods"));
		Files.writeString(root.resolve("mods/x.json"), "{}");
		Map<String, byte[]> files = ConfigSyncRules.collect(root, sel);
		require(files.keySet().equals(new TreeSet<>(List.of(OWN + "config.json", OWN + "macros/m.json", "options.txt", "config/othermod/a.json"))),
			"collect follows the selection, got " + files.keySet());
		long[] measured = ConfigSyncRules.measure(root, sel);
		require(measured[0] == 4 && measured[1] == 7 + 2 + 6 + 2, "measure counts the selection, got " + measured[0] + "/" + measured[1]);
		byte[] zip = ConfigSyncRules.pack(files);
		Map<String, byte[]> back = ConfigSyncRules.unpack(zip);
		require(back.keySet().equals(files.keySet()), "round trip keeps paths");
		require(ConfigSyncRules.hash(back, sel).equals(ConfigSyncRules.hash(files, sel)), "round trip keeps hash");
		require(new String(back.get(OWN + "config.json"), StandardCharsets.UTF_8).equals("{\"a\":1}"), "round trip keeps bytes");
		require(!ConfigSyncRules.hash(files, sel).equals(ConfigSyncRules.hash(files, ConfigSyncRules.Selection.DEFAULT)), "hash sees a selection change");

		List<String> keys = new ArrayList<>(files.keySet());
		Collections.reverse(keys);
		Map<String, byte[]> reordered = new LinkedHashMap<>();
		for (String key : keys) reordered.put(key, files.get(key));
		require(ConfigSyncRules.hash(reordered, sel).equals(ConfigSyncRules.hash(files, sel)), "hash ignores order");
		Map<String, byte[]> changed = new LinkedHashMap<>(files);
		changed.put(OWN + "config.json", "{\"a\":2}".getBytes(StandardCharsets.UTF_8));
		require(!ConfigSyncRules.hash(changed, sel).equals(ConfigSyncRules.hash(files, sel)), "hash sees a change");

		Path target = Files.createTempDirectory("ga-sync-dst");
		Files.createDirectories(target.resolve(OWN));
		Files.writeString(target.resolve(OWN + "discord-token.json"), "keep");
		ConfigSyncRules.install(back, target);
		require(Files.readString(target.resolve(OWN + "macros/m.json")).equals("[]"), "install writes nested file");
		require(Files.readString(target.resolve("options.txt")).equals("fov:90"), "install writes instance files");
		require(Files.readString(target.resolve(OWN + "discord-token.json")).equals("keep"), "install leaves local-only files");

		byte[] oldZip = ConfigSyncRules.packUnchecked(Map.of("config.json", new byte[] { 1 }, "macros/m.json", new byte[] { 2 }));
		Map<String, byte[]> old = ConfigSyncRules.unpackLegacy(oldZip);
		require(old.keySet().equals(Set.of("config.json", "macros/m.json")), "old snapshot paths unpack as they were");
		require(ConfigSyncRules.migrateLegacy(old).keySet().equals(Set.of(OWN + "config.json", OWN + "macros/m.json")), "old snapshots move under config/geileraddons");

		for (String evilPath : new String[] { "../evil.json", "mods/evil.json" }) {
			boolean refused = false;
			try {
				ConfigSyncRules.unpack(ConfigSyncRules.packUnchecked(Map.of(evilPath, new byte[] { 1 })));
			} catch (java.io.IOException expected) {
				refused = true;
			}
			require(refused, "unpack refuses " + evilPath);
		}

		boolean empty = false;
		try {
			ConfigSyncRules.pack(Map.of());
		} catch (java.io.IOException expected) {
			empty = true;
		}
		require(empty, "pack refuses an empty snapshot");
		require(ConfigSyncRules.pack(Map.of("options.txt", new byte[] { 1 })).length > 0, "snapshot without our config.json is fine");
	}

	private static void checkDecision() {
		require(ConfigSyncRules.decide(null, "L", null, false) == ConfigSyncRules.Decision.UPLOAD_ON_CLOSE, "no gist: upload later");
		require(ConfigSyncRules.decide("R", "R", null, false) == ConfigSyncRules.Decision.IN_SYNC, "same hash: in sync");
		require(ConfigSyncRules.decide("R", "L", null, false) == ConfigSyncRules.Decision.APPLY_REMOTE, "new PC: apply remote");
		require(ConfigSyncRules.decide("R2", "L", "R1", false) == ConfigSyncRules.Decision.APPLY_REMOTE, "remote changed: apply");
		require(ConfigSyncRules.decide("R", "L", "R", false) == ConfigSyncRules.Decision.UPLOAD_ON_CLOSE, "only local changed: keep local");
		require(ConfigSyncRules.decide("R", "R", "R", true) == ConfigSyncRules.Decision.IN_SYNC, "forced download of same data is a no-op");
		require(ConfigSyncRules.decide("R", "L", "R", true) == ConfigSyncRules.Decision.APPLY_REMOTE, "forced download applies");
	}

	private static void checkVersion() {
		require(ConfigSyncRules.newerThan("2.2.0", "2.1.0"), "minor newer");
		require(ConfigSyncRules.newerThan("3.0", "2.9.9"), "major newer");
		require(!ConfigSyncRules.newerThan("2.1.0", "2.1.0"), "same version");
		require(!ConfigSyncRules.newerThan("2.0.9", "2.1.0"), "older");
		require(!ConfigSyncRules.newerThan("2.1.0+build", "2.1.0"), "build suffix ignored");
		require(!ConfigSyncRules.newerThan("", "2.1.0"), "unknown version is not newer");
	}

	private static void checkGistJson() {
		String list = "[{\"id\":\"x\",\"description\":\"other\"},{\"id\":\"abc\",\"description\":\"" + ConfigSyncRules.GIST_DESCRIPTION + "\"}]";
		require("abc".equals(ConfigSyncRules.findGistId(list)), "find gist by description");
		require(ConfigSyncRules.findGistId("[]") == null, "no gist");
		String gist = "{\"id\":\"abc\",\"files\":{\"" + ConfigSyncRules.META_FILE + "\":{\"content\":\"{\\\"hash\\\":\\\"h1\\\",\\\"modVersion\\\":\\\"2.1.0\\\"}\"},"
			+ "\"" + ConfigSyncRules.DATA_FILE + "\":{\"raw_url\":\"https://gist.githubusercontent.com/u/abc/raw/x\",\"truncated\":true}}}";
		ConfigSyncRules.Remote remote = ConfigSyncRules.parseGist(gist);
		require(remote != null && "h1".equals(remote.getHash()), "parse meta hash");
		require("2.1.0".equals(remote.getModVersion()), "parse mod version");
		require("https://gist.githubusercontent.com/u/abc/raw/x".equals(remote.getRawUrl()), "parse raw url");
		require(remote.getFormat() == 1 && remote.getSelection() == null, "meta without format is the old layout");
		require(ConfigSyncRules.parseGist("{\"files\":{}}") == null, "gist without our files");
		String body = ConfigSyncRules.uploadBody("QUJD", "{\"hash\":\"h\"}", true);
		require(body.contains("\"public\":false") && body.contains(ConfigSyncRules.GIST_DESCRIPTION), "create body is secret and tagged");
		require(!ConfigSyncRules.uploadBody("QUJD", "{}", false).contains("public"), "update body leaves visibility alone");
	}

	private static void checkToken() {
		require(ConfigSyncRules.plausibleToken("ghp_" + "a".repeat(36)), "classic token");
		require(ConfigSyncRules.plausibleToken("github_pat_" + "a".repeat(70)), "fine-grained token");
		require(!ConfigSyncRules.plausibleToken("hello world"), "random text");
		require(!ConfigSyncRules.plausibleToken(""), "empty");
		String secret = "ghp_" + "b".repeat(36);
		require(!ConfigSyncRules.redact("failed with " + secret, secret).contains(secret), "token redacted");
	}

	private static String quote(String text) {
		return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	private static void require(boolean ok, String label) {
		if (!ok) throw new AssertionError(label);
	}
}
