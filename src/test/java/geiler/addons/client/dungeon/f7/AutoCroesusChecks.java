package geiler.addons.client.dungeon.f7;

import java.util.List;
import java.util.Set;

/** Offline checks for Auto Croesus: the list, preview and chest decisions of a claim run. */
public final class AutoCroesusChecks {
	private AutoCroesusChecks() { }

	public static void main(String[] args) {
		run();
	}

	private static CroesusRules.ChestResult chest(String name, double profit, int slot) {
		return new CroesusRules.ChestResult(name, List.of(), profit, slot);
	}

	private static AutoCroesusRules.Settings settings(double minProfit, boolean keys, boolean kismet, String floors) {
		return new AutoCroesusRules.Settings(minProfit, keys, 500_000, 1_000_000, kismet, 2_000_000, floors);
	}

	public static void run() {
		checkMenu();
		checkFloors();
		checkClaimFlow();
		checkSkipAndKismet();
		checkReopen();
	}

	private static void checkMenu() {
		List<AutoCroesusRules.MenuRun> runs = List.of(new AutoCroesusRules.MenuRun(10, false), new AutoCroesusRules.MenuRun(11, true),
			new AutoCroesusRules.MenuRun(12, true));
		AutoCroesusRules.Decision d = AutoCroesusRules.menu(runs, Set.of(), 53);
		require(d.getAction() == AutoCroesusRules.Action.RUN && d.getSlot() == 11, "the first fresh run is opened");
		d = AutoCroesusRules.menu(runs, Set.of(11), 53);
		require(d.getSlot() == 12, "a skipped run is passed over");
		d = AutoCroesusRules.menu(runs, Set.of(11, 12), 53);
		require(d.getAction() == AutoCroesusRules.Action.PAGE && d.getSlot() == 53, "then the next page");
		d = AutoCroesusRules.menu(runs, Set.of(11, 12), -1);
		require(d.getAction() == AutoCroesusRules.Action.DONE, "no fresh runs and no next page is done");
		d = AutoCroesusRules.menu(List.of(new AutoCroesusRules.MenuRun(14, true, true)), Set.of(), -1);
		require(AutoCroesusRules.Run.from(d).getKismetted(), "a run whose Kismet Feather is struck is never rerolled again");
		d = AutoCroesusRules.menu(List.of(new AutoCroesusRules.MenuRun(15, true)), Set.of(), -1);
		require(!AutoCroesusRules.Run.from(d).getKismetted(), "an untouched run may still be rerolled");
	}

	private static void checkFloors() {
		require("M7".equals(AutoCroesusRules.floorCode("Master Catacombs - Floor VII")), "master floor 7");
		require("F3".equals(AutoCroesusRules.floorCode("Catacombs - Floor III")), "floor 3");
		require("E".equals(AutoCroesusRules.floorCode("Catacombs - Entrance")), "the entrance");
		require("M7".equals(AutoCroesusRules.floorCode("Master Catacombs - F7")), "short master title");
		require("F5".equals(AutoCroesusRules.floorCode("Catacombs - F5")), "short floor title");
		require(AutoCroesusRules.floorCode("Catacombs - Boss") == null, "an unknown part is no floor");
		require(CroesusRules.isChestPreview("Catacombs - Entrance") && CroesusRules.isChestPreview("Master Catacombs - Floor VII"),
			"the Entrance preview is a preview too");
		require(AutoCroesusRules.floorAllowed("M7", "m6, M7"), "a listed floor is allowed, any case");
		require(!AutoCroesusRules.floorAllowed(null, "M7"), "an unparsed title is never rerolled when floors are listed");
		require(!AutoCroesusRules.floorAllowed("F7", "M7"), "an unlisted floor is not");
		require(AutoCroesusRules.floorAllowed("F1", " "), "an empty list allows every floor");
	}

	private static void checkClaimFlow() {
		List<CroesusRules.ChestResult> chests = List.of(chest("Bedrock", 5_000_000, 15), chest("Obsidian", 3_000_000, 14),
			chest("Diamond", 100_000, 13));
		AutoCroesusRules.Run run = new AutoCroesusRules.Run();
		AutoCroesusRules.Settings s = settings(0, true, false, "");
		AutoCroesusRules.Decision d = AutoCroesusRules.preview(chests, run, s, "M7", 49);
		require(d.getAction() == AutoCroesusRules.Action.CHEST && d.getSlot() == 15, "the best chest is opened first");
		require(run.getGoal() == AutoCroesusRules.Goal.NONE, "deciding alone never changes the run (M-35)");
		AutoCroesusRules.afterClick(run, d);

		d = AutoCroesusRules.chest(run, 15, 31, 50, true, 49);
		require(d.getAction() == AutoCroesusRules.Action.CLAIM && d.getSlot() == 31 && !run.claimed(), "the chest is claimed, once sent");
		AutoCroesusRules.afterClick(run, d);
		require(run.getClaimedSlot() == 15 && run.getGoal() == AutoCroesusRules.Goal.NONE, "the claim is remembered");
		d = AutoCroesusRules.chest(run, 15, 31, 50, true, 49);
		require(d.getAction() == AutoCroesusRules.Action.BACK && d.getSlot() == 49, "after claiming, back to the preview");

		d = AutoCroesusRules.preview(chests, run, s, "M7", 49);
		require(d.getAction() == AutoCroesusRules.Action.CHEST && d.getSlot() == 14, "the key chest is the next best above the key minimum");
		AutoCroesusRules.afterClick(run, d);
		d = AutoCroesusRules.chest(run, 14, 31, 50, true, 49);
		AutoCroesusRules.afterClick(run, d);
		require(run.getKeyed() && run.getClaimedSlot() == 15, "the key chest does not replace the claimed chest");
		d = AutoCroesusRules.preview(chests, run, s, "M7", 49);
		require(d.getAction() == AutoCroesusRules.Action.BACK, "with both opened the run is done");

		AutoCroesusRules.Run noKeys = new AutoCroesusRules.Run();
		noKeys.setClaimedSlot(15);
		d = AutoCroesusRules.preview(chests, noKeys, settings(0, false, false, ""), "M7", 49);
		require(d.getAction() == AutoCroesusRules.Action.BACK, "without keys one chest per run");
		AutoCroesusRules.Run cheap = new AutoCroesusRules.Run();
		cheap.setClaimedSlot(15);
		d = AutoCroesusRules.preview(List.of(chest("Bedrock", 5_000_000, 15), chest("Gold", 1_200_000, 12)), cheap, s, "M7", 49);
		require(d.getAction() == AutoCroesusRules.Action.BACK, "a key chest below the key minimum after the key price is left");
	}

	private static void checkSkipAndKismet() {
		AutoCroesusRules.Decision d = AutoCroesusRules.preview(List.of(chest("Wood", 20_000, 10)), new AutoCroesusRules.Run(),
			settings(100_000, false, false, ""), "F1", 49);
		require(d.getAction() == AutoCroesusRules.Action.SKIP && d.getSlot() == 49, "a run below the minimum is skipped");

		List<CroesusRules.ChestResult> chests = List.of(chest("Bedrock", 900_000, 15), chest("Obsidian", 300_000, 14));
		AutoCroesusRules.Run run = new AutoCroesusRules.Run();
		AutoCroesusRules.Settings s = settings(0, false, true, "M7");
		d = AutoCroesusRules.preview(chests, run, s, "F7", 49);
		require(d.getSlot() == 15 && d.getGoal() == AutoCroesusRules.Goal.CLAIM, "no kismet on a floor that is not listed");
		require(d.getReason().contains("floor=F7") && d.getReason().contains("kismetFloor=false"),
			"the claim reason names the floor and why it was not rerolled");
		for (String floor : new String[] {"F1", "F4", "F6", "M1", "M6", "E"}) {
			run = new AutoCroesusRules.Run();
			require(AutoCroesusRules.preview(chests, run, s, floor, 49).getGoal() != AutoCroesusRules.Goal.KISMET, "no kismet on unlisted floor " + floor);
		}

		run = new AutoCroesusRules.Run();
		d = AutoCroesusRules.preview(chests, run, s, "M7", 49);
		require(d.getGoal() == AutoCroesusRules.Goal.KISMET && d.getSlot() == 15, "a poor bedrock on a listed floor is rerolled");
		AutoCroesusRules.afterClick(run, d);
		d = AutoCroesusRules.chest(run, 15, 31, 50, true, 49);
		require(d.getAction() == AutoCroesusRules.Action.KISMET && d.getSlot() == 50, "the kismet button is clicked");
		AutoCroesusRules.afterClick(run, d);
		require(run.getKismetted(), "one reroll per run");
		d = AutoCroesusRules.preview(chests, run, s, "M7", 49);
		require(d.getGoal() == AutoCroesusRules.Goal.CLAIM, "after the reroll the best chest is claimed");

		run = new AutoCroesusRules.Run();
		AutoCroesusRules.afterClick(run, AutoCroesusRules.preview(chests, run, s, "M7", 49));
		d = AutoCroesusRules.chest(run, 15, 31, 50, false, 49);
		require(d.getAction() == AutoCroesusRules.Action.BACK && !run.getKismetted(), "a feather slot not loaded yet does not latch the run (M-35)");
		AutoCroesusRules.afterClick(run, d);
		require(run.getKismetted(), "without a feather it goes back and claims instead");
	}

	private static void checkReopen() {
		require(AutoCroesusRules.reopen(0, true) == null, "a closed menu is reopened when Croesus is under the crosshair");
		require(AutoCroesusRules.reopen(AutoCroesusRules.MAX_REOPENS - 1, true) == null, "up to the attempt limit");
		require(AutoCroesusRules.reopen(AutoCroesusRules.MAX_REOPENS, true) != null, "then it stops instead of clicking forever");
		require(AutoCroesusRules.reopen(0, false) != null, "never clicks when Croesus is not under the crosshair");
		require(AutoCroesusRules.isCroesusName("§dCroesus") && AutoCroesusRules.isCroesusName(" Croesus ")
			&& !AutoCroesusRules.isCroesusName("CLICK") && !AutoCroesusRules.isCroesusName("Croesus Shop"), "the Croesus NPC name");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
