package geiler.addons.client.utility;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import geiler.addons.client.kuudra.KuudraData;
import geiler.addons.client.pricing.NeuRecipeStore;
import geiler.addons.client.pricing.PriceLines;
import geiler.addons.client.profileviewer.PvMinions;
import geiler.addons.client.rename.RenameOverride;
import geiler.addons.client.update.AutoUpdateRules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Audit 2026-12-01 batch 2A: C-02 (Locale.ROOT), C-05 (level/screen/texture leaks), C-07 (one atomic writer),
 * C-08 (bounded, per-entry tolerant parsing), C-11 (nanoTime sentinels), C-12 (transfer and reload gates).
 */
public final class Audit2aChecks {
	private static final Path SRC = Path.of("src/client");
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private Audit2aChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkLocaleRoot();
		checkAtomicFiles();
		checkSharedTimerDecode();
		checkParsers();
		checkSourcePins();
	}

	/** C-02: no locale-sensitive case conversion or formatting without an explicit locale in production code. */
	private static void checkLocaleRoot() throws IOException {
		List<Pattern> bare = List.of(
			Pattern.compile("\\.(lowercase|uppercase)\\(\\)"),
			Pattern.compile("\\.(toLowerCase|toUpperCase)\\(\\)"),
			Pattern.compile("\"\\.format\\((?!\\s*(java\\.util\\.)?Locale)"),
			Pattern.compile("\\bString\\.format\\((?!\\s*(java\\.util\\.)?Locale)"),
			Pattern.compile("\"\\.formatted\\("));
		List<String> offenders = new ArrayList<>();
		int scanned = 0;
		try (Stream<Path> files = Files.walk(SRC)) {
			for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java"))::iterator) {
				scanned++;
				// whole text, so a multi-line String.format( with Locale.ROOT on the next line counts as fixed
				String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
				for (Pattern p : bare) {
					Matcher m = p.matcher(text);
					while (m.find()) {
						int line = text.substring(0, m.start()).split("\n", -1).length;
						offenders.add(file + ":" + line);
					}
				}
			}
		}
		require(scanned > 500, "the Locale scan covers the client sources: " + scanned);
		require(offenders.isEmpty(), "locale-sensitive calls without Locale.ROOT:\n  " + String.join("\n  ", offenders));
	}

	/** C-07: unique temp files next to the target, replaced atomically, never left behind on a failure. */
	private static void checkAtomicFiles() throws IOException {
		Path dir = Files.createTempDirectory("ga-atomic");
		try {
			Path target = dir.resolve("nested/file.json");
			AtomicFiles.writeString(target, "one");
			AtomicFiles.writeString(target, "two");
			require(Files.readString(target).equals("two"), "a second write replaces the first");
			try {
				AtomicFiles.write(target, out -> {
					try {
						out.write(1);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
					throw new IllegalStateException("boom");
				});
				require(false, "a failing body propagates");
			} catch (IllegalStateException expected) {
				// the body's failure reaches the caller
			}
			require(Files.readString(target).equals("two"), "a failed write leaves the old file intact");
			try (Stream<Path> left = Files.list(target.getParent())) {
				require(left.allMatch(p -> p.equals(target)), "no temp file is left behind");
			}
		} finally {
			try (Stream<Path> all = Files.walk(dir)) {
				for (Path p : (Iterable<Path>) all.sorted(java.util.Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
			}
		}
	}

	/** C-07 (S34-13): out-of-range or overflowing times in the shared timer file are refused, not restored. */
	private static void checkSharedTimerDecode() {
		String ok = "{\"revision\":1,\"writer\":\"w\",\"initialMs\":60000,\"remainingMs\":1000,\"running\":false,\"endEpochMs\":0}";
		require(SharedTimerStore.decode(ok) != null, "a normal record decodes");
		require(SharedTimerStore.decode(ok.replace("60000", "-5")) == null, "a negative duration is refused");
		require(SharedTimerStore.decode(ok.replace("60000", String.valueOf(Long.MAX_VALUE))) == null, "an overflowing duration is refused");
		require(SharedTimerStore.decode(ok.replace("\"endEpochMs\":0", "\"endEpochMs\":" + Long.MIN_VALUE)) == null,
			"an overflowing end time is refused");
	}

	/** C-08: one bad entry is skipped, wrong types fall back, untrusted numbers stay in range. */
	private static void checkParsers() {
		// S33-01: the default "no dye" (-1) must not be masked into white
		RenameOverride undyed = RenameOverride.fromJson(JsonParser.parseString("{\"dye\":-1}").getAsJsonObject());
		require(undyed.getDye() == -1, "dye -1 stays un-dyed: " + undyed.getDye());
		RenameOverride dyed = RenameOverride.fromJson(JsonParser.parseString("{\"dye\":16711680}").getAsJsonObject());
		require(dyed.getDye() == 0xFF0000, "a real dye is kept");

		// S17-07: a 2-number position or a bad entry no longer drops the whole list (or throws on [2])
		List<KuudraData.Pile> piles = KuudraData.parsePiles(
			"{\"piles\":[{\"name\":\"bad\",\"position\":[1,2]},{\"name\":\"worse\",\"position\":\"x\"},{\"name\":\"ok\",\"position\":[1,2,3]}]}");
		require(piles.size() == 1 && piles.get(0).getName().equals("ok"), "only the malformed piles are skipped: " + piles.size());

		// S32-04: one malformed recipe row is skipped, the others load
		JsonObject recipes = JsonParser.parseString(
			"{\"A\":{\"o\":\"x\",\"i\":{\"B\":1}},\"C\":{\"o\":1,\"i\":[1]},\"D\":{\"o\":2,\"i\":{\"E\":3,\"F\":\"bad\"}}}").getAsJsonObject();
		var decoded = NeuRecipeStore.decode(recipes);
		require(decoded != null && decoded.size() == 1 && decoded.containsKey("D"), "bad recipe rows are skipped: " + decoded);

		// S32-12: a zero or negative count never divides by zero
		require(!PriceLines.coins(100.0, 0, true).contains("Infinity") && !PriceLines.coins(100.0, -3, true).contains("NaN"),
			"coins() with a non-positive count stays finite");

		// S33-08: a crafted tier id past Int range is skipped, not thrown
		JsonObject misc = JsonParser.parseString("{\"minions\":{\"WHEAT_GENERATOR\":11}}").getAsJsonObject();
		require(PvMinions.parse(misc, Set.of("WHEAT_99999999999", "WHEAT_3")).get(0).getHighest() == 3, "huge tiers are skipped");

		// S34-11: the swap script is US-ASCII, so a non-ASCII mods path is refused before anything is staged
		require(!AutoUpdateRules.safePath("C:\\Users\\J\u00fcrgen\\mods\\x.jar"), "non-ASCII paths are refused");
		require(AutoUpdateRules.safePath("C:\\Users\\me\\mods\\geileraddons-1.8.2.jar"), "plain paths are still accepted");
	}

	/** Behaviour that needs a running client, pinned in the source. */
	private static void checkSourcePins() throws IOException {
		// C-05
		for (String file : List.of("waypoint/ChatWaypointsModule.kt", "waypoint/WaypointsModule.kt")) {
			String source = read(KT + file);
			require(count(source, "lastLevel = null") >= 2, file + " drops the level on the null-level path and on disable");
		}
		require(read(KT + "module/impl/DungeonRoomOverlayModule.kt").contains("lastRenderSummary = \"disconnected\"\n        clearRasterTextTextures()"),
			"room overlay frees its raster text textures on disconnect");
		require(count(read(KT + "module/impl/DungeonAssistModule.kt") + read(KT + "module/impl/DungeonAssistTick.kt"), "clearTicTacToeFacing()") >= 3,
			"tic-tac-toe facing cache is cleared on reset and puzzle level load");
		require(read(KT + "gui/SlotIdOverlay.kt").contains("WeakReference") && read(KT + "gui/SlotIdOverlay.kt").contains("slot.isActive"),
			"slot id overlay keeps no closed menu and skips inactive slots");
		require(read(KT + "module/impl/PestHighlighterModule.kt").contains("detectionCache.clear()"), "pest head cache is cleared on reset");
		require(read(KT + "macros/killer/AreaKillerNext.kt").contains("WalkGraphs.clear()"), "area killer drops its walk graph when it stops");
		// C-07
		for (String file : List.of("itemlist/LegacyItemStacks.kt", "itemlist/NeuRepo.kt", "macros/pathing/AreaMemory.kt",
			"macros/pathing/WorldStore.kt", "utility/SharedTimerStore.kt", "macros/command/WalkableSnapshot.kt",
			"macros/area/AreaPaint.kt", "cosmetics/CustomCapeStore.kt", "profileviewer/PvConstants.kt")) {
			String source = read(KT + file);
			require(source.contains("AtomicFiles."), file + " writes through AtomicFiles");
			require(!source.contains("\".tmp\")") && !source.contains(".tmp\")"), file + " has no fixed temp name");
		}
		require(read(KT + "macros/area/AreaPaint.kt").contains("dirty.remove(key)") && !read(KT + "macros/area/AreaPaint.kt").contains("dirty.clear()"),
			"a failed area save stays dirty");
		require(read(KT + "macros/pathing/AreaMemory.kt").contains("awaitWrites()\n        val read = read("), "area memory waits for queued writes before reading");
		// C-08
		for (String file : List.of("itemlist/LegacyItemStacks.kt", "pricing/NetworthSupport.kt")) {
			require(!read(KT + file).contains("unlimitedHeap()"), file + " reads NBT with a bounded accounter");
		}
		require(read(KT + "profileviewer/PvBackend.kt").contains("BoundedHttpBodyReader.send("), "profile viewer bounds its HTTP bodies while reading");
		// C-12
		for (String file : List.of("module/impl/ScoreboardModule.kt", "module/impl/PlayerInventoryControlsModule.kt")) {
			require(!read(KT + file).contains("END_CLIENT_TICK"), file + " ticks from the central loop, which is gated on ConfigTransferService.isBusy()");
		}
		Matcher central = Pattern.compile("END_CLIENT_TICK\\.register \\{ client ->[^}]*isBusy\\(\\)").matcher(read(KT + "GeilerAddonsClient.kt"));
		require(central.find(), "the central client tick is gated on ConfigTransferService.isBusy()");
		require(read(KT + "itemlist/LegacyItemStacks.kt").contains("item_list_models"), "item model answers are dropped on resource reload");
		require(read(KT + "module/impl/SpiritLeapPovProfile.kt").contains("isEnabled()) rebuildTransparencyChain(Minecraft.getInstance()) else closeTransparencyChain()"),
			"spirit leap reload allocates its chain only while enabled");
	}

	private static int count(String haystack, String needle) {
		int n = 0;
		for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
		return n;
	}

	private static String read(String path) throws IOException {
		return Files.readString(Path.of(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("Audit2aChecks: " + message);
	}
}
