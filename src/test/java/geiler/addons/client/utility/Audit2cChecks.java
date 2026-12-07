package geiler.addons.client.utility;

import geiler.addons.client.config.ConfigProfileInstaller;
import geiler.addons.client.config.ConfigSyncRules;
import geiler.addons.client.dungeon.DungeonGuideNode;
import geiler.addons.client.enchanting.AutoExperimentAutomationEngine;
import geiler.addons.client.macros.pathing.WalkGraph;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Audit 2026-12-01 batch 2C: standalone Medium bugs M-01 to M-31. Behavior where the code is pure, source pins where it
 * needs a running client. M-06 lives in CustomCapeChecks and M-10 in ThreeWeirdosLogicChecks.
 */
public final class Audit2cChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";
	private static final String JAVA = "src/client/java/geiler/addons/client/";

	private Audit2cChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkProfileInstaller();
		checkConfigSync();
		checkGuidePhase();
		checkExperimentPause();
		checkWalkGraphSignature();
		checkSourcePins();
	}

	/** M-02: a stage left by a crashed install does not block imports. M-03: a failed first install leaves nothing. */
	private static void checkProfileInstaller() throws IOException {
		Path root = Files.createTempDirectory("ga-2c-profile");
		try {
			Path stale = root.resolve("leftover/.ga-profile-stage-123");
			Files.createDirectories(stale);
			Files.writeString(stale.resolve("config.json"), "stale");
			ConfigProfileInstaller.Result installed = ConfigProfileInstaller.install(root.resolve("leftover"),
				Map.of("config.json", bytes("new")), null, path -> path.equals("config.json"), files -> { }, null);
			require(installed.installed() && !installed.recoveryRestored(), "an install succeeds next to a leftover stage and reports no recovery");
			require(Files.readString(root.resolve("leftover/config.json")).equals("new"), "the install wrote config.json");

			Path fresh = root.resolve("fresh");
			Files.createDirectories(fresh);
			Map<String, byte[]> incoming = new LinkedHashMap<>();
			incoming.put("config.json", bytes("a"));
			incoming.put("macro-index.json", bytes("b"));
			ConfigProfileInstaller.Result failed = ConfigProfileInstaller.install(fresh, incoming, null,
				path -> path.equals("config.json") || path.equals("macro-index.json"), files -> { },
				(restoring, index, target) -> { if (index == 1) throw new IOException("injected"); });
			require(!failed.installed() && !failed.recoveryRestored(), "a failed first install reports failure");
			require(!Files.exists(fresh.resolve("config.json")), "a failed first install removes the files it already moved");
			try (Stream<Path> left = Files.list(fresh)) {
				require(left.findAny().isEmpty(), "a failed first install leaves no stage or partial file");
			}

			ConfigProfileInstaller.Result noValidator = ConfigProfileInstaller.install(root.resolve("novalidator"),
				Map.of("config.json", bytes("x")), null, path -> path.equals("config.json"), null, null);
			require(!noValidator.installed(), "a missing validator fails as an install error instead of throwing");
		} finally {
			deleteTree(root);
		}
	}

	/** M-04: one oversize file is left out and reported; recordings and walk-graph caches never travel. */
	private static void checkConfigSync() throws IOException {
		Path root = Files.createTempDirectory("ga-2c-sync");
		try {
			Path own = root.resolve("config/geileraddons");
			Files.createDirectories(own);
			Files.writeString(own.resolve("config.json"), "{}");
			try (RandomAccessFile big = new RandomAccessFile(own.resolve("huge.json").toFile(), "rw")) {
				big.setLength(8L * 1024 * 1024 + 1);
			}
			List<String> skipped = new ArrayList<>();
			Map<String, byte[]> files = ConfigSyncRules.collect(root, ConfigSyncRules.Selection.DEFAULT, skipped);
			require(files.containsKey("config/geileraddons/config.json"), "the small file still syncs");
			require(skipped.equals(List.of("config/geileraddons/huge.json")) && !files.containsKey("config/geileraddons/huge.json"),
				"the oversize file is skipped and reported: " + skipped);
			require(!ConfigSyncRules.isSynced("config/geileraddons/recordings/run.json")
				&& !ConfigSyncRules.isSynced("config/geileraddons/macros/worlds/hub.bin"), "recordings and walk-graph caches stay local");
		} finally {
			deleteTree(root);
		}
	}

	/** M-08: a phase that is not a folder-safe id falls back to ENTRY. */
	private static void checkGuidePhase() {
		for (String bad : List.of("..", "", "a b", "1ST", "x/y")) {
			DungeonGuideNode node = new DungeonGuideNode();
			node.phase = bad;
			node.sanitize();
			require("ENTRY".equals(node.phase), "phase '" + bad + "' sanitizes to ENTRY, got " + node.phase);
		}
		DungeonGuideNode ok = new DungeonGuideNode();
		ok.phase = "boss_1";
		ok.sanitize();
		require("BOSS_1".equals(ok.phase), "a valid phase is kept (upper-cased)");
	}

	/** M-11: a correct manual click does not end a pause. */
	private static void checkExperimentPause() {
		AutoExperimentAutomationEngine engine = new AutoExperimentAutomationEngine();
		require(!engine.pauseForManualInput().isEmpty(), "the first manual input pauses");
		engine.synchronizeAfterManualProgress(null, 0L, 0L);
		require(engine.pauseForManualInput().isEmpty(), "still paused after a correct manual click");
		engine.reset();
		require(!engine.pauseForManualInput().isEmpty(), "a toggle (reset) ends the pause");
	}

	/** M-31: the walk graph is keyed by jump cost (it weighs edges), not by straightness (A* only). */
	private static void checkWalkGraphSignature() {
		List<String> names = Arrays.stream(WalkGraph.Signature.class.getDeclaredFields()).map(f -> f.getName()).toList();
		require(names.contains("jumpCost") && !names.contains("straightness"), "WalkGraph.Signature fields: " + names);
	}

	private static void checkSourcePins() throws IOException {
		// M-01
		String mixin = read(JAVA + "mixin/KeyMappingInputBlockMixin.java");
		require(mixin.contains("method = \"lambda$click$0\"") && mixin.contains("isApplyingSyntheticInput()) return;\n\t\tif (Minecraft.getInstance().gui.screen() == null && isGameplayControl(mapping.getName())) ci.cancel();"),
			"physical gameplay clicks are dropped while a macro blocks input");
		// M-05
		require(read(KT + "config/ModConfig.kt").contains("success = macroError == null"), "config.json is written even when a macro file fails");
		// M-07
		require(read(KT + "dungeon/DungeonGuideStore.kt").contains("DungeonFloor.entries.any { it.displayName() == parts[0] }"),
			"guide journal accepts M and Entrance route files");
		// M-09
		String pbStore = read(KT + "dungeon/DungeonSplitPersonalBestStore.kt");
		require(pbStore.indexOf("next.encode()") < pbStore.indexOf("book = next"), "split PBs encode before the book is replaced");
		require(!read(KT + "dungeon/DungeonSplitPersonalBestBook.kt").contains("setPrettyPrinting"), "split PB JSON is compact");
		// M-12
		require(read(KT + "gui/ClickGuiClassicScreen.kt").contains("search.invalidate()"), "classic GUI drops its search index on a workspace switch");
		// M-13
		require(read(KT + "gui/GuiColorPickerScreen.kt").contains("if (!syncingHex) color.setHex(value)"), "picker echoes do not re-quantize HSV");
		// M-14
		String overlay = read(KT + "gui/InventoryButtonOverlay.kt");
		require(count(overlay, "deleteSelected()") == 3 && overlay.contains("selectedTextAction = null\n        textActionMode = false\n        hoverTooltipValue = \"\"\n        status = \"Button deleted.\""),
			"deleting a button clears its text action and tooltip");
		// M-15..M-18
		String scratch = read(KT + "gui/ScratchMacroEditorScreen.kt") + read(KT + "gui/ScratchEditorEdits.kt") + read(KT + "gui/ScratchEditorModals.kt")
			+ read(KT + "gui/ScratchEditorCanvas.kt");
		require(scratch.contains("(focusedField?.let { liveSetters[it] } ?: focusedSetter)?.accept(fieldText)"), "field commits use the newest setter");
		require(count(scratch, "val activeMacro = macro ?: return true") == 2 && !scratch.contains("val activeMacro = macro!!\n            drag = DragState.pan"),
			"canvas clicks with no macro do not throw");
		require(scratch.contains("measuredListWidths.clear()\n    // A gap shifts blocks by BLOCK_HEIGHT; replaying pre-gap drop slots or placements would misplace them.\n    canvasTargetCacheValid = false\n    visibleScriptsRevision = -1"),
			"a drop gap invalidates the canvas target cache");
		require(scratch.contains("if (owner === macro?.detachedBlocks()) return") && scratch.contains("requiredStepWidth(step, 0)\n            if (intersectsViewport(x, y, extent,"),
			"stored blocks get no drop slots and cull by their full width");
		// M-19
		require(read(KT + "inventory/PlayerInventoryControlsRuntime.kt").contains("if (geiler.addons.client.gui.TextInputFocus.active(screen)) return false")
				&& read(KT + "gui/TextInputFocus.kt").contains("screen?.focused is EditBox ||")
				&& read(KT + "gui/TextInputFocus.kt").contains("ItemListModule.INSTANCE.panel.searchFocused"),
			"the slot-binding key yields to focused text input");
		// M-20..M-23
		String runner = read(KT + "macro/MacroRunner.kt") + read(KT + "macro/MacroRunnerConditions.kt") + read(KT + "macro/MacroRunnerRuns.kt");
		require(runner.contains("HypixelModApi.currentIsland() == worldSwitchTarget) {") && runner.contains("private fun finishWorldSwitch()"),
			"World Switch finishes when the island reaches the target without a level change");
		require(runner.contains("var end = minOf(result.length, MacroFlowRules.MAX_CHAT_LENGTH)") && runner.contains("reason=empty_after_variables"),
			"expanded chat and commands are clamped and blank ones skipped");
		require(runner.contains("viewOwner = this") && runner.contains("if (viewUntilNanos > 0 && viewOwner === this) {"), "only the Set View owner releases the shared look");
		require(count(runner, "chatStartSequence, cursor.frame.variables, true)") == 0 && runner.contains("popped.repeatUntil?.let { waitChatSequenceFloors.remove(it) }"),
			"Repeat Until uses a per-loop chat floor cleared on exit");
		// M-24, M-29
		String detect = read(KT + "macros/input/TeleportDetect.kt");
		require(detect.contains("config.canInstantHop = found.info.instant") && detect.contains("config.useEtherwarp = false\n            if (applied == NONE)"),
			"a warp-only item disables instant hops and a missing item disables teleports");
		require(read(KT + "macros/navigation/RouteRunner.kt").contains("if (!hopGapOpen || !config.canInstantHop) return null"), "route hops respect canInstantHop");
		require(read(KT + "macros/module/AreaKillerModule.kt").contains("override fun onWorldChanged() = TeleportDetect.clear()"), "teleport item cache clears on world change");
		require(read(KT + "macros/module/PathfinderModule.kt").contains("if (!AreaKillerMacro.isRunning()) pullTravel()\n        PathfindMacro.start(destination)"),
			"Pathfinder applies its Travel settings before the trip begins");
		// M-25, M-26
		require(read(KT + "macros/dojo/DojoMacro.kt").contains("mastery draw lost") && count(read(KT + "macros/dojo/DojoMacro.kt"), "dropCharge(mc)") >= 3,
			"mastery lets go of a lost or impossible draw");
		require(read(KT + "macros/input/ItemSwitcher.kt").contains("if (reached && !held) dueAtMillis"), "item switcher waits a fresh pause before switching back");
		// M-27, M-28
		String killer = read(KT + "macros/killer/AreaKillerCombat.kt");
		require(killer.contains("val next = byPattern(player, found).firstOrNull() ?: return") && killer.contains("plannedTargetPosition = adjacent.position()\n        // Already in reach: fight it now instead of searching a route to it.\n        beginEngage()"),
			"handover filters like a fresh search and engages an adjacent mob");
		require(killer.indexOf("if (clusterStanding) retargetInCrowd(crowd)") >= 0
			&& killer.indexOf("if (clusterStanding) retargetInCrowd(crowd)") < killer.indexOf("val canHit = canHit(player)\n    var chased"),
			"engage retargets in the crowd before testing reach");
		// M-30
		require(read(KT + "macros/module/RotationPreviews.kt").contains("GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {\n            pressedAt = 0L"),
			"a lost release does not leave the hold switch armed");
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	private static int count(String haystack, String needle) {
		int n = 0;
		for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
		return n;
	}

	private static String read(String path) throws IOException {
		return Files.readString(Path.of(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static void deleteTree(Path root) throws IOException {
		if (!Files.exists(root)) return;
		try (Stream<Path> walk = Files.walk(root)) {
			for (Path p : (Iterable<Path>) walk.sorted((a, b) -> b.getNameCount() - a.getNameCount())::iterator) Files.deleteIfExists(p);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("Audit2cChecks: " + message);
	}
}
