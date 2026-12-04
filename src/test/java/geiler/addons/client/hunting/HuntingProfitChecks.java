package geiler.addons.client.hunting;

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

		gain("FLOOR DROP! You found Litterbug Shard on the ground!", "Litterbug", 1);
		gain("SHARD! Your contribution earned you the End Stone Protector Shard!", "End Stone Protector", 1);
		gain("You have been given a Gimmiegold!", "Gimmiegold", 1);
		check(HuntingProfitRules.parse("You have been given a Gimmiegold!").getUnsure(), "the given line names anything, so only a known shard counts");
		check(!HuntingProfitRules.parse("You caught x2 Bal Shards!").getUnsure(), "a shard line is sure");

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

		var back = new com.google.gson.Gson().fromJson("{\"activeMs\":90000,\"mobs\":1,\"counts\":{\"Bal\":3}}", HuntingProfitRules.TotalTime.class);
		check(back.getActiveMs() == 90_000L && back.getCounts().get("Bal") == 3 && back.getMobs() == 1 && back.total() == 3,
			"the old all-time total still loads for the import");
		var old = new com.google.gson.Gson().fromJson("{\"activeMs\":5000}", HuntingProfitRules.TotalTime.class);
		check(old.getActiveMs() == 5000L && old.getCounts().isEmpty() && old.getMobs() == 0, "a total file from before counts loads with none");
	}

	private static void gain(String line, String shard, int amount) {
		var g = HuntingProfitRules.parse(line);
		check(g != null && g.getShard().equals(shard) && g.getAmount() == amount, "parses: " + line);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HuntingProfitChecks: " + message);
	}
}
