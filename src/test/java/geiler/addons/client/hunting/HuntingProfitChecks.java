package geiler.addons.client.hunting;

import java.util.Map;

public final class HuntingProfitChecks {
	private HuntingProfitChecks() { }

	public static void run() {
		gain("CAPTURE! You caught a Solsnatcher and gained 2x Solsnatcher Shard!", "Solsnatcher", 2);
		gain("CAPTURE! You caught an Areita and gained an Areita Shard!", "Areita", 1);
		gain("CAPTURE! You found the Hideyho, and as a reward it gave you 4x Hideyho Shard!", "Hideyho", 4);
		gain("You caught x2 Voracious Spider Shards!", "Voracious Spider", 2);
		gain("You caught an Invisibug Shard!", "Invisibug", 1);
		gain(" GOOD CATCH! You caught Water Snake Shard x3!", "Water Snake", 3);
		gain("GREAT CATCH! You caught a Giant Water Bug Shard!", "Giant Water Bug", 1);
		gain("LOOT SHARE You received 2 Mossybit Shards for assisting someone!", "Mossybit", 2);
		gain("LOOT SHARE! You received 2x Parakeet Shard from someone catching a Parakeet!", "Parakeet", 2);
		gain("CHARM! You charmed the Slug and received 1 Keeled Slug Shard!", "Keeled Slug", 1);
		check(HuntingProfitRules.parse("FUSION! You obtained Bolt Shard x2!") == null, "fusion results are not hunting profit");
		check(HuntingProfitRules.parse("You sent 6 Voracious Spider Shards to your Hunting Box.") == null, "box transfers repeat a catch and are skipped");
		check(HuntingProfitRules.parse("Player: You caught x2 Bal Shards!") == null, "a player quoting the line is not a gain");

		var s = new HuntingProfitRules.Session(60_000L);
		s.add(new HuntingProfitRules.Gain("Bal", 2), 0L);
		s.add(new HuntingProfitRules.Gain("Bal", 1), 30_000L);
		s.add(new HuntingProfitRules.Gain("Lapis Creeper", 1), 600_000L);
		check(s.total() == 4 && s.getCounts().get("Bal") == 3, "gains of one shard add up");
		check(s.getActiveMs() == 90_000L, "a gap past the pause counts only the pause, not the break");
		check(s.activeAt(610_000L) == 100_000L, "time keeps running after the last gain, capped the same way");

		Map<String, ShardPrice> prices = Map.of("SHARD_BAL", new ShardPrice(100.0, 200.0));
		var values = HuntingProfitRules.values(s.getCounts(), n -> n.equals("Bal") ? "SHARD_BAL" : null, prices, false);
		check(values.get(0).getFirst().equals("Bal") && Math.abs(values.get(0).getSecond() - 300.0 * (1 - ShardValue.TAX)) < 1e-9,
			"value is count times insta-sell after tax, highest first");
		check(values.get(1).getSecond() == 0.0, "a shard without a bazaar product is worth 0, not an error");
		var offers = HuntingProfitRules.values(s.getCounts(), n -> n.equals("Bal") ? "SHARD_BAL" : null, prices, true);
		check(Math.abs(offers.get(0).getSecond() - 600.0 * (1 - ShardValue.TAX)) < 1e-9, "sell offer mode uses the sell offer price");

		check(HuntingProfitRules.parse("LOOT SHARE! You received 2x Parakeet Shard from someone catching a Parakeet!").getMob() == false,
			"loot share is not a mob you caught");
		check(HuntingProfitRules.parse("CAPTURE! You caught a Solsnatcher and gained 2x Solsnatcher Shard!").getMob(), "a capture is a mob");
		check(HuntingProfitRules.parse("You caught x2 Bal Shards!").getMob(), "a catch line is a mob");

		var m = new HuntingProfitRules.Session(30_000L);
		m.add(new HuntingProfitRules.Gain("Bal", 2, true), 0L);
		m.add(new HuntingProfitRules.Gain("Mossybit", 2, false), 10_000L);
		m.add(new HuntingProfitRules.Gain("Bal", 1, true), 20_000L);
		check(m.getMobs() == 2, "each catch counts one mob and loot share does not");
		check(m.getActiveMs() == 20_000L, "active time adds each gap");
		check(!m.isPaused(25_000L), "5 seconds after the last gain is still hunting");
		check(m.isPaused(50_001L), "after 30 seconds with no gain the session is paused");
		check(m.activeAt(500_000L) == 50_000L, "a paused session stops its clock at the pause length");
		check(!new HuntingProfitRules.Session(30_000L).isPaused(999_999L), "an empty session is not paused");
		m.reset();
		check(m.getMobs() == 0 && m.getActiveMs() == 0L, "reset clears mobs and time");

		check(Math.abs(HuntingProfitRules.perHour(37, 3_600_000L) - 37.0) < 1e-9, "37 shards in an hour is 37 per hour");
		check(HuntingProfitRules.perHour(5, 30_000L) == 0.0, "under a minute gives no rate");
		check(HuntingProfitRules.nextPrice("Insta-Sell").equals("Sell Offer"), "a click moves insta-sell to sell offer");
		check(HuntingProfitRules.nextPrice("Sell Offer").equals("Insta-Sell"), "a click moves sell offer back to insta-sell");

		// The price switch takes clicks only on the "(Insta-Sell)" text of the header line.
		check(HuntingProfitRules.hitsSpan(60.0, 8.0, 4, 10, 50, 90), "a click on the price text switches");
		check(!HuntingProfitRules.hitsSpan(20.0, 8.0, 4, 10, 50, 90), "a click on the header title does not switch");
		check(!HuntingProfitRules.hitsSpan(60.0, 20.0, 4, 10, 50, 90), "a click on a lower line does not switch");
		check(HuntingProfitRules.hitsSpan(20.0, 26.0, 4, 10, 0, 40, 2), "a click on the third line hits its span");
		check(!HuntingProfitRules.hitsSpan(20.0, 16.0, 4, 10, 0, 40, 2), "a click on the second line misses the third line span");
		check(HuntingProfitRules.nextView("Session").equals("Total") && HuntingProfitRules.nextView("Total").equals("Session"),
			"a click switches session and total");

		var t = new HuntingProfitRules.Session(30_000L);
		check(t.add(new HuntingProfitRules.Gain("Bal", 1), 0L) == 0L, "the first gain adds no time");
		check(t.add(new HuntingProfitRules.Gain("Bal", 1), 10_000L) == 10_000L, "add returns the hunting time it counted");
		check(t.add(new HuntingProfitRules.Gain("Bal", 1), 900_000L) == 30_000L, "a break adds only the pause length");

		var methods = java.util.List.of(
			new HuntingMethods.Method("SHARD_SNEAKY_TIKI", "Sneaky Tiki Shard", "Sneaky Tiki", "", null, 1.0, "g1"),
			new HuntingMethods.Method("SHARD_CHEEKY_TIKI", "Cheeky Tiki Shard", "Cheeky Tiki", "", null, 1.0, "g1"),
			new HuntingMethods.Method("SHARD_BAL", "Bal Shard", "Bal", "", null, 1.0));
		var groups = java.util.List.of(new HuntingMethods.Group("g1", "Sneaky Tiki + Cheeky Tiki", null));
		var tiki = HuntingProfitRules.methodOf("SHARD_CHEEKY_TIKI", methods, groups);
		check(tiki != null && tiki.getKey().equals("group:g1") && tiki.getName().equals("Sneaky Tiki + Cheeky Tiki"),
			"a shard in a group counts for the group");
		var bal = HuntingProfitRules.methodOf("SHARD_BAL", methods, groups);
		check(bal != null && bal.getKey().equals("shard:SHARD_BAL") && bal.getName().equals("Bal"), "a lone shard counts for its own method");
		check(HuntingProfitRules.methodOf("SHARD_LAPIS_CREEPER", methods, groups) == null, "a shard not in the list has no method");
		check(HuntingProfitRules.methodOf(null, methods, groups) == null, "an unknown bazaar id has no method");

		var store = new HuntingProfitRules.TotalTime();
		store.add(90_000L);
		store.add(-5L);
		store.add(new HuntingProfitRules.Gain("Bal", 2));
		store.add(new HuntingProfitRules.Gain("Bal", 1, false));
		var copy = com.google.gson.JsonParser.parseString(new com.google.gson.Gson().toJson(store));
		var back = new com.google.gson.Gson().fromJson(copy, HuntingProfitRules.TotalTime.class);
		check(back.getActiveMs() == 90_000L, "the all-time hunting time survives a save and load, negative time is ignored");
		check(back.getCounts().get("Bal") == 3 && back.getMobs() == 1 && back.total() == 3, "all-time shards and mobs survive a save and load");
		var old = new com.google.gson.Gson().fromJson("{\"activeMs\":5000}", HuntingProfitRules.TotalTime.class);
		check(old.getActiveMs() == 5000L && old.getCounts().isEmpty() && old.getMobs() == 0, "a total file from before counts loads with none");
		back.clear();
		check(back.getActiveMs() == 0L && back.getCounts().isEmpty() && back.getMobs() == 0, "reset total clears time, shards and mobs");
	}

	private static void gain(String line, String shard, int amount) {
		var g = HuntingProfitRules.parse(line);
		check(g != null && g.getShard().equals(shard) && g.getAmount() == amount, "parses: " + line);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HuntingProfitChecks: " + message);
	}
}
