package geiler.addons.client.utility;

import geiler.addons.client.config.ConfigResetPlan;
import geiler.addons.client.dungeon.helpers.DungeonMapGrid;
import geiler.addons.client.dungeon.helpers.DungeonPuzzleObserver;
import geiler.addons.client.dungeon.helpers.DungeonTpMazeRenderGeometry;
import geiler.addons.client.enchanting.ChronomatronEvent;
import geiler.addons.client.enchanting.ExperimentCell;
import geiler.addons.client.enchanting.ExperimentPhase;
import geiler.addons.client.enchanting.ExperimentSnapshot;
import geiler.addons.client.enchanting.ExperimentTier;
import geiler.addons.client.enchanting.SolverView;
import geiler.addons.client.macro.MacroFunction;
import geiler.addons.client.macro.MacroValue;
import geiler.addons.client.inventory.PlayerSlotLockRules;
import geiler.addons.client.module.impl.BlockClusterer;
import geiler.addons.client.module.impl.DungeonSpecialMobRules;
import geiler.addons.client.party.PartySnapshot;
import geiler.addons.client.scoreboard.ScoreboardSnapshot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Behavior checks for Audit 2026-12-01 Batch 3B (C-40, C-41): the value types and facades that were
 * merged keep their observable behavior (Q-17 replaces the old reflection pins with these), and the
 * merged forwarding files stay gone.
 */
public final class Audit3bChecks {
	private Audit3bChecks() {
	}

	public static void run() throws IOException {
		checkConfigResetPlan();
		checkChronomatronEvent();
		checkExperimentCell();
		checkExperimentSnapshot();
		checkSolverView();
		checkTpMazeRenderGeometry();
		checkMacroFunction();
		checkMergedFilesStayGone();
	}

	private static void checkConfigResetPlan() {
		ConfigResetPlan.Plan all = ConfigResetPlan.create(true, false, false, true, "macros", Set.of("esp-a"));
		check(all.resetAllModules(), "reset-all plan keeps resetAllModules");
		check(all.excludedModules().equals(Set.of("macros", "esp-a")), "reset-all excludes the unchecked macro and ESP modules");
		check(all.namedModules().isEmpty(), "reset-all names nothing");
		ConfigResetPlan.Plan some = ConfigResetPlan.create(false, true, true, false, "macros", Set.of("esp-a"));
		check(some.namedModules().equals(Set.of("macros", "esp-a")), "partial plan names the checked modules");
		check(some.excludedModules().isEmpty(), "partial plan excludes nothing");
		check(some.equals(ConfigResetPlan.create(false, true, true, false, "macros", Set.of("esp-a"))), "equal plans compare equal");
		check(some.hashCode() == ConfigResetPlan.create(false, true, true, false, "macros", Set.of("esp-a")).hashCode(), "equal plans hash equal");
		check(ConfigResetPlan.create(false, false, false, false, null, null).namedModules().isEmpty(), "null inputs are tolerated");
	}

	private static void checkChronomatronEvent() {
		ChronomatronEvent board = ChronomatronEvent.board(3, "  red  ", true);
		check(board.kind() == ChronomatronEvent.Kind.BOARD && board.slotId() == 3, "board event keeps kind and slot");
		check("red".equals(board.value()) && board.highlighted() && board.status().isEmpty(), "board value is trimmed");
		check(ChronomatronEvent.board(1, "   ", false).value() == null, "blank board value becomes null");
		ChronomatronEvent status = ChronomatronEvent.status("  Remember  ");
		check(status.kind() == ChronomatronEvent.Kind.STATUS && status.slotId() == -1 && "Remember".equals(status.status()), "status event trims");
		check(ChronomatronEvent.status(null).status().isEmpty(), "null status becomes empty");
		check(board.equals(ChronomatronEvent.board(3, "red", true)) && board.hashCode() == ChronomatronEvent.board(3, "red", true).hashCode(),
			"equal board events compare and hash equal");
		throwsIllegal(() -> ChronomatronEvent.board(-1, "x", false), "board event rejects a negative slot");
	}

	private static void checkExperimentCell() {
		ExperimentCell token = ExperimentCell.token(4, "  Dye ", true);
		check("Dye".equals(token.value()) && token.hasValue() && token.revealed() && token.highlighted() && !token.removed(), "token cell");
		check(token.numericValue() == -1, "non numeric token has no numeric value");
		ExperimentCell number = ExperimentCell.number(5, 7);
		check(number.numericValue() == 7 && "7".equals(number.value()), "number cell reports its number");
		check(ExperimentCell.of(6, "12", true, false).numericValue() == 12, "numeric text parses");
		check(!ExperimentCell.of(6, "   ", true, false).hasValue(), "blank cell has no value");
		check(token.equals(ExperimentCell.token(4, "Dye", true)) && token.hashCode() == ExperimentCell.token(4, "Dye", true).hashCode(), "equal cells compare and hash equal");
		throwsIllegal(() -> ExperimentCell.number(-1, 1), "negative slot is rejected");
	}

	private static void checkExperimentSnapshot() {
		ExperimentCell low = ExperimentCell.token(2, "b", false);
		ExperimentCell high = ExperimentCell.token(9, "a", true);
		ExperimentSnapshot snapshot = ExperimentSnapshot.of("  Superpairs (High)  ", " Click! ", List.of(high, low), " RED ", 5L, true);
		check(snapshot.cells().get(0).slotId() == 2, "snapshot cells are sorted by slot");
		check("Superpairs (High)".equals(snapshot.title()) && "Click!".equals(snapshot.status()), "snapshot text is trimmed");
		check("red".equals(snapshot.ultrasequencerPaneColor()), "pane color is lower-cased");
		check(snapshot.highlightedCell().isPresent() && snapshot.highlightedCell().get().slotId() == 9, "highlighted cell found");
		check(snapshot.revision() == 5L && snapshot.statusEvent(), "snapshot keeps revision and status flag");
		check(ExperimentSnapshot.of(null, null, null).cells().isEmpty(), "null cells become empty");
		check(snapshot.equals(ExperimentSnapshot.of("Superpairs (High)", "Click!", List.of(low, high), "red", 5L, true)), "equal snapshots compare equal");
	}

	private static void checkSolverView() {
		SolverView idle = SolverView.idle();
		check(idle.phase() == ExperimentPhase.IDLE && idle.tier() == ExperimentTier.UNKNOWN, "idle view is idle");
		check(idle.upcoming(3).isEmpty() && idle.current().isEmpty(), "idle view has no upcoming steps");
		check(idle.equals(SolverView.idle()), "idle views are equal");
	}

	private static void checkTpMazeRenderGeometry() {
		check(DungeonTpMazeRenderGeometry.padStyle(true, false, 0) == DungeonTpMazeRenderGeometry.PadStyle.VISITED, "visited pad");
		check(DungeonTpMazeRenderGeometry.padStyle(false, true, 1) == DungeonTpMazeRenderGeometry.PadStyle.SINGLE_CANDIDATE, "single candidate");
		check(DungeonTpMazeRenderGeometry.padStyle(false, true, 3) == DungeonTpMazeRenderGeometry.PadStyle.MULTIPLE_CANDIDATES, "multiple candidates");
		check(DungeonTpMazeRenderGeometry.padStyle(false, false, 3) == DungeonTpMazeRenderGeometry.PadStyle.UNKNOWN, "non candidate");
		check(!DungeonTpMazeRenderGeometry.depthTested(DungeonTpMazeRenderGeometry.PadStyle.SINGLE_CANDIDATE), "single candidate is through-wall");
		check(DungeonTpMazeRenderGeometry.depthTested(DungeonTpMazeRenderGeometry.PadStyle.VISITED), "visited is depth tested");
		check(DungeonTpMazeRenderGeometry.tracerDepthTested(), "tracer is depth tested");
		check(DungeonTpMazeRenderGeometry.cameraToPadTracer(null, null) == null, "missing endpoint has no tracer");
	}

	private static void checkMacroFunction() {
		MacroFunction function = new MacroFunction("id-1");
		check("id-1".equals(function.id()) && "My Block".equals(function.name()), "function keeps id and default name");
		check(new MacroFunction("  ").id().length() == 36, "blank id generates a UUID");
		function.setName("  " + "x".repeat(60) + "  ");
		check(function.name().length() == 48, "name is stripped and capped at 48");
		function.setName("   ");
		check("My Block".equals(function.name()), "blank name falls back");
		function.setCanvasPosition(Float.NaN, 1.0e9f);
		check(function.canvasX() == 0.0f && function.canvasY() == 100_000.0f, "canvas position is clamped");
		MacroFunction.Parameter parameter = new MacroFunction.Parameter(null, null, "d".repeat(200));
		check("value".equals(parameter.name()) && parameter.type() == MacroValue.Type.TEXT && parameter.defaultValue().length() == 128,
			"parameter fields are normalized");
		function.parameters().add(parameter);
		check(function.bindArguments(List.of(), null).containsKey("value"), "unbound parameter gets its default");
	}

	/** Forwarding files merged into their facade by 3B; they must not come back. */
	private static void checkMergedFilesStayGone() throws IOException {
		Path root = Path.of("src/client/kotlin/geiler/addons/client");
		if (!Files.isDirectory(root)) return;
		for (String merged : new String[] {
			"config/ConfigResetPlanLogic.kt", "enchanting/ChronomatronEventLogic.kt", "enchanting/ExperimentCellLogic.kt",
			"enchanting/ExperimentSnapshotLogic.kt", "enchanting/SolverViewSupport.kt", "dungeon/helpers/DungeonTpMazeRenderGeometryCore.kt",
			"macro/MacroFunctionSupport.kt", "config/ModConfigCore.kt", "config/ConfigTransferServiceCore.kt", "config/GeilerAddonsLogCore.kt",
			"dungeon/ClientJsonFileLogic.kt", "dungeon/DungeonMapRoomDetectorLogic.kt", "dungeon/DungeonRoomTrackerLogic.kt",
			"dungeon/DungeonWaypointCatalogLogic.kt", "dungeon/StartDoorAnchorCaptureRulesLogic.kt",
			"dungeon/helpers/DungeonTicTacToeRulesLogic.kt", "party/PartyLookupAttemptsCore.kt",
			"module/impl/ExperimentControllerCore.kt", "dungeon/helpers/DungeonLividTrackerCore.kt",
				"chat/ChatReplyEntryLogic.kt", "dungeon/DungeonRoomMapRasterTextLogic.kt", "dungeon/DungeonRoomOverlayRenderCacheLogic.kt",
				"dungeon/helpers/DungeonBlazeOverlayLogic.kt", "enchanting/AutoExperimentAutomationSupport.kt",
				"enchanting/ExperimentMilestoneSupport.kt", "enchanting/ExperimentSolverEngineLogic.kt",
				"enchanting/SuperpairsBoardLogic.kt", "enchanting/UltrasequencerSequenceExecutorSupport.kt",
				"inventory/PlayerInventoryControlsDataLogic.kt", "macro/MacroConditionSupport.kt", "macro/MacroValueSupport.kt",
				"macro/MacroVariableStoreSupport.kt", "utility/LobbySniperStoreLogic.kt",
				"dungeon/DungeonStatsServiceCore.kt", "dungeon/helpers/DungeonPuzzleObserverCore.kt",
				"dungeon/helpers/DungeonPuzzleObserverLogic.kt" }) {
			check(!Files.exists(root.resolve(merged)), merged + " was merged into its facade and must not return");
		}
	}

	/** C-40 data classes: private constructor, normalizing factory, structural equality. */
	private static void checkNormalizingDataClasses() {
		var mutableSegments = new java.util.ArrayList<>(List.of(1, 2));
		DungeonMapGrid.Room room = DungeonMapGrid.Room.of(mutableSegments, null, null, "1x2");
		mutableSegments.clear();
		check(room.segments().equals(List.of(1, 2)), "Room copies its segment list defensively");
		check(room.equals(DungeonMapGrid.Room.of(List.of(1, 2), null, null, "1x2")), "equal rooms compare equal");
		check(DungeonMapGrid.Room.of(null, null, null, null).segments().isEmpty(), "null segments become empty");
		DungeonMapGrid.ScanResult scan = DungeonMapGrid.ScanResult.of(false, null, null, null, null, null);
		check(scan.tiles().isEmpty() && scan.rooms().isEmpty() && scan.doors().isEmpty() && scan.reason().isEmpty(),
			"null scan components become empty");
		check(scan.equals(DungeonMapGrid.ScanResult.of(false, null, List.of(), List.of(), List.of(), "")),
			"normalized scan results compare equal");
		PlayerSlotLockRules.QuickMoveDestination destination =
			PlayerSlotLockRules.QuickMoveDestination.of(false, false, true, false, -5, -1);
		check(destination.existingCount() == 0 && destination.maxStackSize() == 0, "quick-move counts clamp at zero");
		check(destination.equals(PlayerSlotLockRules.QuickMoveDestination.of(false, false, true, false, 0, 0)),
			"clamped quick-move destinations compare equal");

		var members = new java.util.ArrayList<geiler.addons.client.party.PartyMember>();
		PartySnapshot party = PartySnapshot.of(members, "Leader", true, 4L);
		members.add(new geiler.addons.client.party.PartyMember("A", null, null));
		check(party.members().isEmpty(), "party snapshot copies its member list");
		try {
			PartySnapshot.of(null, null, false, 0L);
			throw new AssertionError("party snapshot must reject a null member list");
		} catch (NullPointerException expected) {
			// List.copyOf semantics are kept
		}

		DungeonPuzzleObserver.Guidance guidance = DungeonPuzzleObserver.Guidance.of(null, null);
		check("Puzzle".equals(guidance.name()) && guidance.lines().isEmpty()
			&& guidance.scanStatus() == DungeonPuzzleObserver.ScanStatus.COMPLETE, "guidance defaults its name and scan status");

		check(MacroValue.of(null, false, "x".repeat(300)).value().length() == 256, "macro text is capped at 256 characters");
		check(MacroValue.of(MacroValue.Type.TEXT, true, "v", null).scope() == MacroValue.Scope.LOCAL,
			"a variable reference without a scope becomes local");
		check(MacroValue.of(MacroValue.Type.TEXT, false, "v", MacroValue.Scope.GLOBAL).scope() == MacroValue.Scope.NONE,
			"a literal always has no scope");

		ScoreboardSnapshot board = ScoreboardSnapshot.of(true, null, null);
		check(board.title().getString().isEmpty() && board.entries().isEmpty(), "scoreboard snapshot defaults title and entries");

		BlockClusterer.Cluster cluster = BlockClusterer.Cluster.of(List.of(), null);
		check(cluster.center() == null && cluster.equals(BlockClusterer.Cluster.of(List.of(), null)),
			"cluster keeps a nullable center and structural equality");
	}

	private interface Action {
		void run();
	}

	private static void throwsIllegal(Action action, String message) {
		try {
			action.run();
		} catch (IllegalArgumentException expected) {
			return;
		}
		throw new AssertionError(message);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
