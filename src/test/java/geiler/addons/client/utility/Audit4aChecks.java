package geiler.addons.client.utility;

import geiler.addons.client.hud.HudFrameMemo;
import geiler.addons.client.macros.killer.MobNames;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Audit 2026-12-01 batch 4A: high-impact performance clusters C-14 (ThreadLocal per glyph and item), C-15 (Regex compiled
 * on hot paths), C-16 (HUD rows rebuilt 3 to 5 times per frame), C-17 (deep NBT copies) and C-22 (eager diagnostics).
 * Behavior where the code is pure; source pins where it needs a running client.
 */
public final class Audit4aChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private Audit4aChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkFrameMemo();
		checkReadTagIsCachedAndSkyblockIdReads();
		checkPaddedNames();
		checkThreadLocalsNeverRemoved();
		checkNoRegexOnHotPaths();
		checkHudRowsAreMemoized();
		checkCopyTagOnlyInTheSharedReader();
		checkDiagnosticsAreLazy();
	}

	/** C-16: the rows are built once inside a draw pass and again on the next one. */
	private static void checkFrameMemo() {
		long[] clock = {1_000L};
		int[] builds = {0};
		HudFrameMemo<Integer> memo = new HudFrameMemo<>(3_000_000L, () -> clock[0], () -> ++builds[0]);
		require(memo.get() == 1 && memo.get() == 1 && memo.get() == 1 && builds[0] == 1, "one draw pass builds the rows once");
		clock[0] += 2_999_000L;
		require(memo.get() == 1 && builds[0] == 1, "a call at the end of the draw pass window still reuses the rows");
		clock[0] += 2_000L;
		require(memo.get() == 2 && builds[0] == 2, "the next frame rebuilds the rows");
		memo.invalidate();
		require(memo.get() == 3, "invalidate forces a rebuild");
		clock[0] -= 10_000_000L;
		require(memo.get() == 4, "a clock that moved backwards rebuilds instead of serving stale rows");
	}

	/** C-17: one deep copy per CustomData instance; the id readers go through it. */
	private static void checkReadTagIsCachedAndSkyblockIdReads() {
		CompoundTag tag = new CompoundTag();
		tag.putString("id", "ASPECT_OF_THE_VOID");
		tag.putString("uuid", "abc");
		CustomData data = CustomData.of(tag);
		CompoundTag first = SkyblockItems.readTag(data);
		CompoundTag second = SkyblockItems.readTag(data);
		require(first != null && first == second, "the same CustomData instance reads the same cached tag");
		require("ASPECT_OF_THE_VOID".equals(SkyblockItems.skyBlockId(data)), "the id is read from the cached tag");
		CustomData other = CustomData.of(tag.copy());
		require(SkyblockItems.readTag(other) != first, "a different CustomData instance has its own entry");
		require(SkyblockItems.readTag((CustomData) null) == null, "no custom data reads as null");
		require("".equals(SkyblockItems.skyBlockId((CustomData) null)), "no custom data has no id");
	}

	/** S19-11: a kill list with many name entries normalizes an entity's names once. */
	private static void checkPaddedNames() {
		List<String> padded = List.of(" cave spider ", " zombie ");
		require(MobNames.matchesPadded(padded, "spider"), "a whole word of the name matches");
		require(MobNames.matchesPadded(padded, "cave spider"), "the whole name matches");
		require(!MobNames.matchesPadded(List.of(" werewolf "), "wolf"), "a part of a word does not match");
		require(!MobNames.matchesPadded(List.of(), "wolf"), "an entity with no names matches nothing");
	}

	/** C-14: a ThreadLocal that is removed whenever it empties allocates a new deque for every glyph and item. */
	private static void checkThreadLocalsNeverRemoved() throws IOException {
		require(!read(KT + "module/impl/ItemAnimationsModule.kt").contains("itemScaleScopes.remove()"),
			"item scale scopes keep their deque instead of removing the ThreadLocal on every item");
		require(!read(KT + "presentation/PlayerNameGradientRenderState.kt").contains("activeGlyphs.remove()"),
			"the glyph stack keeps its deque instead of removing the ThreadLocal on every glyph");
	}

	/** C-15: the audited hot paths do not build a Regex or Pattern per call. */
	private static void checkNoRegexOnHotPaths() throws IOException {
		String[][] forbidden = {
			{"module/impl/DungeonBloodCampModule.kt", "matches(Regex("},
			{"module/impl/CompactDamageLogic.kt", "Regex(\"\\\\D\")"},
			{"module/impl/ExperimentSolverModule.kt", "matches(Regex(\"\\\\d+\")"},
			{"module/impl/KuudraModules.kt", ".replace(Regex("},
			{"dungeon/DungeonKeyRules.kt", ".replace(Regex("},
			{"dungeon/DungeonKeyAlertRules.kt", ".replace(Regex("},
			{"dungeon/helpers/DungeonQuizRules.kt", "matches(Regex(\"question"},
			{"dungeon/helpers/DungeonQuizRules.kt", ".replace(Regex("},
			{"config/GeilerAddonsLog.kt", "value.replace(Regex("},
			{"config/ModConfig.kt", "!Regex(\"[A-Za-z0-9._-]{1,128}"},
			{"discord/DiscordCore.kt", "in Regex(\" +|"},
			{"discord/DiscordCore.kt", "name.replace(Regex("},
			{"bazaar/BazaarMenus.kt", "split(Regex("},
			{"macros/killer/MobIds.kt", "Regex("},
			{"macros/killer/MobNames.kt", "split(Regex("},
			{"mining/CrystalHollowsRules.kt", "name.replace(Regex("},
			{"mining/GlaciteGraph.kt", "label.replace(Regex("},
			{"party/PartyListBackend.kt", "Pattern.compile(\"([A-Za-z0-9_]{1,16})(?:\\\\s*\u25cf)?\\\\s*$\").matcher("},
			{"party/PartyListBackend.kt", "split(Regex("},
			{"scoreboard/ScoreboardFontService.kt", ".replace(Regex("},
			{"module/impl/MinibossAppearanceCapture.kt", "matches(Regex("},
			{"module/impl/MinibossAppearanceCatalog.kt", "matches(Regex("},
			{"module/impl/GardenPackModules.kt", ".replace(Regex("},
			{"module/impl/PlayerNamesModule.kt", "split(Regex("},
			{"module/impl/DungeonTerminalStatsDiagnostics.kt", "replace(Regex("},
			{"gui/HuntingMethodsScreen.kt", "replace(Regex("},
			{"gui/ConfigResetScreen.kt", "split(Regex("},
			{"gui/ScratchMacroEditorScreen.kt", "split(Regex("},
		};
		for (String[] pin : forbidden) {
			require(!read(KT + pin[0]).contains(pin[1]), pin[0] + " no longer builds `" + pin[1] + "` per call");
		}
		String bloodCamp = read(KT + "module/impl/DungeonBloodCampModule.kt");
		int gate = bloodCamp.indexOf("if (!rawName.contains(\"The Watcher\")) return");
		int regex = bloodCamp.indexOf("WATCHER_BAR_PATTERN.matches(plainName)");
		require(gate > 0 && regex > gate, "the Watcher boss bar test runs the cheap substring check before the pattern");
	}

	/** C-16: the HUD elements that rebuilt their rows for width, height, visible and render share one build per draw pass. */
	private static void checkHudRowsAreMemoized() throws IOException {
		String[][] pins = {
			{"hud/TextLinesPanel.kt", "HudFrameMemo(build = content)"},
			{"module/impl/PerformanceHudModule.kt", "HudFrameMemo { buildLines() }"},
			{"module/impl/DungeonRunSplitsModule.kt", "HudFrameMemo { buildRows(false) }"},
			{"module/impl/ItemCooldownsModule.kt", "HudFrameMemo { tracker.readings("},
			{"module/impl/LegionDisplayModule.kt", "HudFrameMemo { buildRows() }"},
			{"module/impl/KuudraModules.kt", "HudFrameMemo { buildLines() }"},
			{"macros/module/AreaKillerModule.kt", "HudFrameMemo { buildLines() }"},
		};
		for (String[] pin : pins) require(read(KT + pin[0]).contains(pin[1]), pin[0] + " builds its rows once per draw pass");
		require(!read(KT + "module/impl/PerformanceHudModule.kt").contains("lastLines = lines.joinToString"),
			"the Performance HUD formats its diagnostic text only when a status line is written");
		require(!read(KT + "module/impl/KuudraModules.kt").contains("lists.flatten()"),
			"Kuudra waypoints walk their lists in place instead of flattening a new list per frame");
	}

	/** C-17: nothing outside the shared reader deep-copies custom data. */
	private static void checkCopyTagOnlyInTheSharedReader() throws IOException {
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(Path.of("src/client/kotlin"))) {
			for (Path file : (Iterable<Path>) walk.filter(p -> p.toString().endsWith(".kt"))::iterator) {
				String unix = file.toString().replace('\\', '/');
				if (unix.endsWith("utility/SkyblockItems.kt") || unix.endsWith("itemlist/LegacyItemStacks.kt")) continue;
				if (read(file.toString()).contains("CUSTOM_DATA)?.copyTag()")) offenders.add(unix);
			}
		}
		require(offenders.isEmpty(), "custom data is read through SkyblockItems.readTag, not copied per call: " + offenders);
	}

	/** C-22: status strings are built after the throttle gate, and per-frame callbacks do not log. */
	private static void checkDiagnosticsAreLazy() throws IOException {
		String menu = read(KT + "module/impl/SpiritLeapMenuModule.kt");
		require(menu.contains("fun recordStatus(tick: Long, signature: () -> String, state: () -> String)"),
			"the leap menu status takes a cheap signature and builds the 3 KB state only when it writes");
		require(read(KT + "module/impl/SpiritLeapPovLifecycle.kt").contains("fun SpiritLeapPovRenderer.diagnosticSignature()"),
			"the POV renderer has a signature without per-tick counters");
		require(!read(KT + "module/impl/DungeonBloodCampModule.kt").contains("render-submit"),
			"Blood Camp does not log from every rendered frame");
		String overlay = read(KT + "module/impl/DungeonRoomOverlayState.kt");
		require(overlay.indexOf("lastAutomaticDiagnosticTick != Long.MIN_VALUE && diagnosticTick - lastAutomaticDiagnosticTick < 20) return")
			< overlay.indexOf("val coreDiagnostics = roomCoreScanner.diagnostics()"),
			"the room overlay checks its 20-tick gate before scanning rooms and formatting");
		String mob = read(KT + "module/impl/MobHighlightModule.kt");
		require(mob.indexOf("diagnosticTick - lastDiagnosticTick < DIAGNOSTIC_MIN_INTERVAL_TICKS) return")
			< mob.indexOf("val enabledHighlights = highlights.count"), "Mob Highlight gates before building its status");
		String pest = read(KT + "module/impl/PestHighlighterModule.kt");
		require(pest.indexOf("diagnosticTick - lastDiagnosticTick < DIAGNOSTIC_MIN_INTERVAL_TICKS) return")
			< pest.indexOf("val ticksUntilScan"), "Pest Highlighter gates before building its status");
		require(read(KT + "module/impl/PartyFinderListingsModule.kt").contains("if (stack !== lastTooltipStack)"),
			"the Party Finder tooltip event is logged when the hovered listing changes, not every frame");
		String boxDoors = read(KT + "module/impl/BoxDoorsModule.kt");
		require(boxDoors.contains("private var lastRenderTraceOutcome: () -> String"),
			"Box Doors formats its render outcome only when a diagnostic is written");
		String tiki = read(KT + "module/impl/TikiHelperModule.kt");
		require(tiki.contains("private var lastRenderSummary: () -> String") && !tiki.contains("Vec3.atCenterOf(coord)"),
			"Tiki Helper formats its summaries lazily and measures distance without allocating a Vec3 per coordinate");
		String door = read(KT + "dungeon/DungeonDoorTracker.kt");
		require(door.contains("private var startDiagnosticsDirty") && !door.contains("        updateStartDiagnosticsSummary()\n        val inspectedThisTick"),
			"the door tracker builds its start summary when read, not on every tick");
		require(read(KT + "dungeon/helpers/DungeonPuzzleObserver.kt").contains("internal var tpMazeConfirmedRoom"),
			"the puzzle observer formats its identity text when read, not on every currentRoom call");
	}

	private static String read(String path) throws IOException {
		return Files.readString(Path.of(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("Audit4aChecks: " + message);
	}
}
