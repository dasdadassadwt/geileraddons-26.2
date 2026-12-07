package geiler.addons.client.farming;

import java.util.List;
import java.util.Set;

/** Offline checks for the shared pest core: names, reconciliation, widget, scoreboard and kills. */
public final class PestApiChecks {
	private PestApiChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		checkNamesAndSpawns();
		checkFix();
		checkWidgetAndScoreboard();
		checkKillAndText();
		checkSprayAndBonus();
		checkTrapsVinylMantid();
		System.out.println("Pest API checks passed");
	}

	private static PestApi.State fresh() {
		return new PestApi.State(new GardenProfileStore.Garden());
	}

	private static void checkNamesAndSpawns() {
		var s = fresh();
		require(s.spawn(2, List.of("4")) && s.pests(4) == 2 && s.getTotal() == 2, "unnamed plot 4 is found by its id");
		require(!s.spawn(1, List.of("Banana")), "an unknown name asks for the plot menu");
		s.getGarden().getPlotNames().put(4, "Home");
		require(s.spawn(1, List.of("Home")) && s.pests(4) == 3, "a renamed plot is found by its name");
		require(!s.spawn(1, List.of("4")), "a renamed plot no longer answers to its id");
		require(s.byName("The Barn") == 0, "the barn by name");
		require(s.spawn(null, List.of("12")) && s.inaccurate(12) && s.pests(12) == 0, "an offline spawn marks the count unknown");
		var menu = fresh();
		menu.spawn(3, List.of("5"));
		menu.plotMenu(java.util.Map.of(5, 0, 6, 2, 0, 4));
		require(menu.pests(5) == 0 && menu.pests(6) == 2 && menu.pests(0) == 0, "plot menu counts; the barn is skipped");
	}

	private static void checkFix() {
		var one = fresh();
		one.set(4, 2, false);
		one.set(7, 0, true);
		one.setTotal(5);
		require(!one.fix() && one.pests(7) == 3 && !one.inaccurate(7), "the only unknown plot gets the rest");
		var each = fresh();
		each.set(7, 0, true);
		each.set(8, 0, true);
		each.setTotal(2);
		require(!each.fix() && each.pests(7) == 1 && each.pests(8) == 1, "unknown plots get one pest each when the total fits");
		var bad = fresh();
		bad.set(4, 3, false);
		bad.set(7, 0, true);
		bad.set(8, 0, true);
		bad.setTotal(1);
		require(bad.fix() && bad.inaccurate(4) && bad.pests(4) == 0, "impossible counts reset the infested plots to unknown");
	}

	private static void checkWidgetAndScoreboard() {
		var s = fresh();
		s.set(4, 2, false);
		require(s.widget(Set.of(4, 9)) && s.pests(4) == 2 && s.inaccurate(9), "a listed plot without a count becomes unknown");
		require(s.widget(Set.of(9)) && s.pests(4) == 0 && !s.inaccurate(4), "an unlisted plot is clear");
		require(!s.widget(Set.of(9)), "the same list changes nothing");

		var b = fresh();
		b.getGarden().getPlotNames().put(4, "Home");
		require(b.scoreboard(List.of("§7⏣ §cThe Garden §4§l§7 x5", "   §aPlot §7- §bHome §4§l§7 x2")), "rows change the counts");
		require(b.getTotal() == 5 && b.pests(4) == 2, "total and current plot from the sidebar: " + b.getTotal() + " " + b.pests(4));
		require(b.scoreboard(List.of("§7⏣ §cThe Garden §4§l§7 x5", "   §aPlot §7- §bHome")) && b.pests(4) == 0, "a plot row without a count is clear");
		require(b.scoreboard(List.of("§7⏣ §aPlot §7- §bHome")) && b.getTotal() == 0, "only a location row: no pests anywhere");
		b.setTotal(3);
		require(b.scoreboard(List.of("§7⏣ §aThe Garden")) && b.getTotal() == 0, "The Garden without a count resets");
	}

	private static void checkKillAndText() {
		var s = fresh();
		s.set(4, 2, false);
		s.set(24, 2, false);
		s.setTotal(4);
		var plot4 = GardenPlotGrid.INSTANCE.plotById(4).get();
		s.kill(plot4.centerX(), plot4.centerZ());
		require(s.pests(4) == 1 && s.getTotal() == 3, "a kill takes a pest from the nearest infested plot");
		require(s.nearest(plot4.centerX(), plot4.centerZ(), true) == 24, "ignore single-pest plots");
		require("§e1 §aPest Spawned in §b4§a!".equals(PestApi.spawnText(1, "4"))
			&& "§e3 §aPests Spawned in §bThe Barn§a!".equals(PestApi.spawnText(3, "The Barn")), "spawn title text");
		require("barn".equals(PestApi.tpName("The Barn")) && "Home".equals(PestApi.tpName("Home")), "teleport names");
		require(PestApi.isSpawnSound("minecraft:block.note_block.bass", 1f, 1.4920635f, 3.0)
			&& !PestApi.isSpawnSound("minecraft:block.note_block.bass", 1f, 1.0f, 3.0), "spawn sound");
		var rows = PestApi.finderRows(s);
		require(rows.get(0).equals("§6Total pests: §e3§6/§e8") && rows.get(1).equals("§e1 §cpest §7in §b4"), "finder rows: " + rows);
		var bugged = fresh();
		bugged.setTotal(2);
		require(PestApi.finderRows(bugged).size() == 4, "bugged pests rows");
	}

	private static void checkSprayAndBonus() {
		var sprayed = PestApi.parseSprayed("SPRAYONATOR! You sprayed Plot - 7 with 3 Plant Matter!");
		require(sprayed != null && "7".equals(sprayed.getFirst()) && "Plant Matter".equals(sprayed.getSecond()), "sprayed line");
		require(PestApi.parseSprayed("SPRAYONATOR! You sprayed Plot - 6 with Compost!") != null
			&& PestApi.parseSprayed("SPRAYONATOR! You sprayed Plot - 6 with Glue!") == null, "spray types");
		require(PestApi.sprayMinutes("SALTY_SPRAYONATOR") == 60 && PestApi.sprayMinutes(null) == 30, "sprayonator durations");
		require("§7Your spray on §aPlot §7- §b4 §7expired.".equals(PestApi.expiredText(List.of("4"), false)), "one expired spray");
		require("§7While you were away, your sprays on §aPlot §7- §b1§7, §b2§7 and §b3 §7expired.".equals(PestApi.expiredText(List.of("1", "2", "3"), true)),
			"expired list: " + PestApi.expiredText(List.of("1", "2", "3"), true));
		require("§2 Bonus Pest Chance §f42%".equals(PestApi.bonusChanceText(" Bonus Pest Chance: 42", false)), "bonus chance");
		require("§2 BPC §c§m42%".equals(PestApi.bonusChanceText(" Bonus Pest Chance: §m42", true)), "struck-through bonus chance");
		require(PestApi.bonusChanceText(" Farming Fortune: 300", false) == null, "other stats rows");
	}

	private static void checkTrapsVinylMantid() {
		var t = PestApi.readTraps(List.of(" Pest Traps: §a2/3", " Full Traps: §a#1, #3", " No Bait: §cNone"), 3);
		require(t.getPlaced() == 2 && t.getMax() == 3 && t.getFull().equals(Set.of(1, 3)) && t.getNoBait().isEmpty(), "trap widget: " + t);
		var w = PestApi.trapWarnings(t, true, true, true);
		require(w.size() == 2 && w.get(0).equals("§aUnplaced Trap: §c2§4/§c3 §aTraps Placed") && w.get(1).equals("§cFull Traps: §f§a#1§7, §a#3"),
			"trap warnings: " + w);
		require(PestApi.trapWarnings(t, false, false, false).isEmpty(), "warnings off");
		require("Wings of Harmony".equals(PestApi.playingVinyl(List.of("§7Now Playing: §aWings of Harmony §8(Moth)")))
			&& "".equals(PestApi.playingVinyl(List.of("§7Now Playing: §a§cNone"))) && PestApi.playingVinyl(List.of("§7Other")) == null, "now playing");
		require(PestApi.mantidGroup(List.of(1_000L, 20_000L, 40_000L), 30) == 2 && PestApi.mantidGroup(List.of(), 30) == 0, "mantid expiry groups");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
