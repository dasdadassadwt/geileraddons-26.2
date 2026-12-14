package geiler.addons.client.enchanting;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The Start button's run through the Experimentation Table, fed with item text from the 2026-12-08 captures. */
public final class ExperimentRunChecks {
	private ExperimentRunChecks() { }

	private static final ExperimentType CHRONO = ExperimentType.CHRONOMATRON;
	private static final ExperimentType ULTRA = ExperimentType.ULTRASEQUENCER;

	public static void run() {
		checkFullRun();
		checkTable();
		checkStakes();
		checkStops();
		checkRealClaim();
		checkLabels();
	}

	private static void checkFullRun() {
		ExperimentRun run = run(ExperimentRun.HIGHEST);
		Object table = new Object();
		check(run.tick(0, table, "Experimentation Table", table(true, true)).getAction() == ExperimentRun.Action.WAIT,
			"a menu is not clicked before the click delay");
		expectClick(run.tick(10, table, "Experimentation Table", table(true, true)), 29, "Chronomatron comes first");
		check(run.tick(11, table, "Experimentation Table", table(true, true)).getAction() == ExperimentRun.Action.WAIT,
			"one click per menu");

		Object stakes = new Object();
		run.tick(12, stakes, "Chronomatron ➜ Stakes", stakes());
		expectClick(run.tick(22, stakes, "Chronomatron ➜ Stakes", stakes()), 24, "the highest unlocked stake");

		Object board = new Object();
		check(run.tick(23, board, "Chronomatron (Metaphysical)", List.of()).getAction() == ExperimentRun.Action.WAIT
			&& run.tick(900, board, "Chronomatron (Metaphysical)", List.of()).getAction() == ExperimentRun.Action.WAIT,
			"the board belongs to the automation and never times out");
		run.boardFinished();
		check(run.tick(901, null, "", List.of()).getAction() == ExperimentRun.Action.WAIT, "wait after the close");
		check(run.tick(921, null, "", List.of()).getAction() == ExperimentRun.Action.REOPEN, "then right-click the table");

		Object over = new Object();
		run.tick(922, over, "Experiment Over", over("Chronomatron"));
		expectClick(run.tick(932, over, "Experiment Over", over("Chronomatron")), 11, "claim, never Decline");
		run.tick(933, null, "", List.of());
		check(run.tick(953, null, "", List.of()).getAction() == ExperimentRun.Action.REOPEN, "reopen after the claim");

		Object second = new Object();
		run.tick(954, second, "Experimentation Table", table(true, true));
		expectClick(run.tick(964, second, "Experimentation Table", table(true, true)), 33,
			"a claimed game is not started again even while its item still offers it");
	}

	private static void checkTable() {
		expectClick(open(run(ExperimentRun.HIGHEST), "Experimentation Table", table(false, true)), 33,
			"a game without Click to play is skipped");
		expectClick(open(run(ExperimentRun.HIGHEST), "Experimentation Table", table(false, false)), 22,
			"both done: Superpairs");
		ExperimentRun superpairs = run(ExperimentRun.HIGHEST);
		check(open(superpairs, "Experimentation Table", table(false, false)).getEnds(), "Superpairs ends the run");
		ExperimentRun ultraOnly = new ExperimentRun(Set.of(ULTRA), Map.of());
		expectClick(open(ultraOnly, "Experimentation Table", table(true, true)), 33, "a toggled-off game is skipped");
		check(!ExperimentRun.playable(List.of("Click to play!", "Costs 100 XP Levels")), "a paid replay is not started");
		check(open(run(ExperimentRun.HIGHEST), "Experimentation Table", List.of()).getAction() == ExperimentRun.Action.WAIT,
			"items that have not arrived yet are waited for");
	}

	private static void checkStakes() {
		ExperimentRun grand = new ExperimentRun(Set.of(CHRONO), Map.of(CHRONO, "Grand"));
		open(grand, "Experimentation Table", table(true, true));
		Object menu = new Object();
		grand.tick(20, menu, "Chronomatron ➜ Stakes", stakes());
		expectClick(grand.tick(30, menu, "Chronomatron ➜ Stakes", stakes()), 21, "the configured stake");

		ExperimentRun locked = new ExperimentRun(Set.of(CHRONO), Map.of(CHRONO, "Metaphysical"));
		open(locked, "Experimentation Table", table(true, true));
		List<ExperimentRun.Item> items = List.of(
			item(23, "Transcendent Experiment", "Click to play!"),
			item(24, "Metaphysical Experiment", "Requires: Enchanting 40"));
		locked.tick(20, menu, "Chronomatron ➜ Stakes", items);
		check(locked.tick(30, menu, "Chronomatron ➜ Stakes", items).getAction() == ExperimentRun.Action.STOP,
			"a locked configured stake stops instead of picking another");
	}

	private static void checkStops() {
		check(open(run(ExperimentRun.HIGHEST), "Experiment Over", over("Chronomatron")).getAction()
			== ExperimentRun.Action.STOP, "a game that did not reach its bonus clicks is left to the player");
		check(open(run(ExperimentRun.HIGHEST), "Bazaar", List.of()).getAction() == ExperimentRun.Action.STOP,
			"an unrelated menu stops the run");
		ExperimentRun escaped = run(ExperimentRun.HIGHEST);
		open(escaped, "Experimentation Table", table(true, true));
		escaped.tick(11, null, "", List.of());
		check(escaped.tick(40, null, "", List.of()).getAction() == ExperimentRun.Action.STOP,
			"a menu the run did not close stops it");
		ExperimentRun stuck = run(ExperimentRun.HIGHEST);
		Object menu = new Object();
		stuck.tick(0, menu, "Experimentation Table", table(true, true));
		stuck.tick(10, menu, "Experimentation Table", table(true, true));
		check(stuck.tick(300, menu, "Experimentation Table", table(true, true)).getAction() == ExperimentRun.Action.STOP,
			"a click with no new menu times out");
		ExperimentRun lost = run(ExperimentRun.HIGHEST);
		open(lost, "Experimentation Table", table(true, true));
		lost.boardFinished();
		ExperimentRun.Action last = ExperimentRun.Action.WAIT;
		for (int tick = 11; tick < 400 && last != ExperimentRun.Action.STOP; tick++) {
			last = lost.tick(tick, null, "", List.of()).getAction();
		}
		check(last == ExperimentRun.Action.STOP, "a table that never opens stops after a few tries");
	}

	/** The "Experiment Over" menu captured on 2026-12-12: the claim head is slot 11, Decline is slot 15. */
	private static void checkRealClaim() {
		ExperimentRun run = run(ExperimentRun.HIGHEST);
		Object table = new Object();
		run.tick(0, table, "Experimentation Table", table(true, true));
		run.tick(10, table, "Experimentation Table", table(true, true));
		Object board = new Object();
		run.tick(20, board, "Chronomatron (Metaphysical)", List.of());
		run.boardFinished();
		check(run.tick(21, board, "Chronomatron (Metaphysical)", List.of()).getAction() == ExperimentRun.Action.WAIT,
			"the board stays up (no empty screen) until the server sends the next menu");
		Object over = new Object();
		List<ExperimentRun.Item> items = List.of(
			item(11, "Chronomatron", "Claim", "", "You closed the game!", "", "Rewards:", " +54,000 Enchanting Exp",
				" +3 Superpairs clicks", "", "Click to claim rewards!"),
			item(15, "Decline", "Do you think you can do better", "Click to decline rewards!"));
		run.tick(22, over, "Experiment Over", items);
		expectClick(run.tick(32, over, "Experiment Over", items), 11, "the real claim head");
	}

	private static void checkLabels() {
		java.util.function.Predicate<String> narrow = text -> text.length() <= 10;
		check(label("33k Enchanting Exp", narrow).equals("33k"), "XP amount only");
		check(label("138k Enchanting Exp", narrow).equals("138k"), "XP amount only, big");
		check(label("Titanic Experience Bottle", narrow).equals("Titanic XP"), "bottle: size + XP, got " + label("Titanic Experience Bottle", narrow));
		check(label("Grand Experience Bottle", narrow).equals("Grand XP"), "grand bottle");
		check(label("Enchanted Golden Apple", narrow).equals("Ench Apple"), "apple");
		check(label("Instant Find", narrow).equals("Inst Find"), "instant find");
		check(label("Ultimate Wise V", narrow).equals("Ult Wise V"), "ultimate enchant");
		check(label("Sharpness VI", narrow).equals("Sharpness"), "cut without ellipsis, got " + label("Sharpness VI", narrow));
		check(!label("Something Really Long Indeed", narrow).contains("..."), "never an ellipsis");
		check(label("Dragon", narrow).equals("Dragon"), "a name that fits is untouched");
	}

	private static String label(String name, java.util.function.Predicate<String> fits) {
		return SuperpairsLabels.shorten(name, fits::test);
	}

	private static ExperimentRun run(String stake) {
		return new ExperimentRun(Set.of(CHRONO, ULTRA), Map.of(CHRONO, stake, ULTRA, stake));
	}

	/** Shows one new menu and ticks past the click delay. */
	private static ExperimentRun.Step open(ExperimentRun run, String title, List<ExperimentRun.Item> items) {
		Object menu = new Object();
		run.tick(0, menu, title, items);
		return run.tick(10, menu, title, items);
	}

	private static List<ExperimentRun.Item> table(boolean chrono, boolean ultra) {
		return List.of(
			item(22, "Superpairs", "Main Experiment", "Play add-ons first!"),
			item(29, "Chronomatron", "Add-on Experiment", chrono ? "Click to play!" : "Completed"),
			item(33, "Ultrasequencer", "Add-on Experiment", ultra ? "Click to play!" : "Completed"));
	}

	private static List<ExperimentRun.Item> stakes() {
		return List.of(
			item(20, "High Experiment", "Click to play!"),
			item(21, "Grand Experiment", "Click to play!"),
			item(24, "Metaphysical Experiment", "Requires: Enchanting 40", "Click to play!"));
	}

	private static List<ExperimentRun.Item> over(String game) {
		return List.of(
			item(11, game, "Game closed", "Stakes: Metaphysical", "Click to claim rewards!"),
			item(15, "Decline", "Click to decline rewards!"));
	}

	private static ExperimentRun.Item item(int slot, String name, String... lore) {
		return new ExperimentRun.Item(slot, name, List.of(lore));
	}

	private static void expectClick(ExperimentRun.Step step, int slot, String message) {
		check(step.getAction() == ExperimentRun.Action.CLICK && step.getSlot() == slot,
			message + " (got " + step + ")");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
