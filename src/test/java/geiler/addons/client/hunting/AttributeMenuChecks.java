package geiler.addons.client.hunting;

import geiler.addons.client.config.ModConfigMigrations;
import java.util.List;

public final class AttributeMenuChecks {
	private AttributeMenuChecks() { }

	public static void run() {
		check(AttributeMenuRules.isMenu("Attribute Menu") && AttributeMenuRules.isMenu("(2/3) Attribute Menu")
			&& !AttributeMenuRules.isMenu("Hunting Box"), "the menu title matches with and without a page counter");

		var read = AttributeMenuRules.read("Nature Elemental IV", List.of("Some text", "Source: Grove Shard (C1)", "Rarity: Common"));
		check(read != null && read.getName().equals("Nature Elemental") && read.getLevel() == 4
			&& read.getShardId().equals("C1") && read.getShardName().equals("Grove") && read.getRarity().equals("COMMON"),
			"name, Roman level, shard id and rarity are read");
		var locked = AttributeMenuRules.read("Nature Elemental", List.of("Source: Grove Shard (C1)"));
		check(locked != null && locked.getLevel() == 0, "a name without a Roman numeral is a locked attribute");
		check(AttributeMenuRules.read("Close", List.of("Click to close")) == null, "items without a Source line are not attributes");
		var partial = AttributeMenuRules.read("Nature Elemental IV", List.of("Source: Grove Shard (C1)", "Syphon 3 shards to level up!"));
		check(partial != null && partial.getSyphonLeft() == 3, "the Syphon line gives the shards left for the next level");
		var partialRow = AttributeMenuRules.row(partial, "SHARD_GROVE", List.of(1, 3, 5, 6, 7, 8, 10, 14, 18, 24), null);
		check(partialRow.getNext() == 3 && partialRow.getMax() == 3 + 8 + 10 + 14 + 18 + 24, "Syphon replaces the current level's cost; later levels come from the table");
		check(AttributeMenuRules.read("Nature Elemental", List.of("Source: Grove Shard (C1)", "Syphon 1 shard to unlock!")).getSyphonLeft() == 1, "the unlock wording counts too");

		List<Integer> common = List.of(1, 3, 5, 6, 7, 8, 10, 14, 18, 24);
		check(AttributeMenuRules.toNext(common, 0) == 1 && AttributeMenuRules.toNext(common, 4) == 7, "next level costs the entry at the current level");
		check(AttributeMenuRules.toNext(common, 10) == null && AttributeMenuRules.toMax(common, 10) == 0, "a maxed attribute needs nothing");
		check(AttributeMenuRules.toMax(common, 8) == 42, "to max sums the remaining entries");

		var cheap = new ShardPrice(90.0, 100.0);
		check(AttributeMenuRules.unit(cheap) == 100.0, "the instant buy price (lowest sell offer) is the unit price");
		check(AttributeMenuRules.unit(new ShardPrice(80.0, 0.0)) == 80.0, "an empty sell side falls back to buy orders");
		var a = AttributeMenuRules.row(read, "SHARD_GROVE", common, cheap);
		var b = AttributeMenuRules.row(new AttributeMenuRules.Reading("B", "B", "U1", "COMMON", 1), "SHARD_B", common, new ShardPrice(10.0, 10.0));
		var c = AttributeMenuRules.row(locked, "SHARD_GROVE", common, cheap);
		var unpriced = AttributeMenuRules.row(new AttributeMenuRules.Reading("D", "D", "R1", "COMMON", 2), null, common, null);
		check(a.getNextCoins() == 700.0 && a.getMaxCoins() == 100.0 * (7 + 8 + 10 + 14 + 18 + 24), "coins are shards times the unit price");
		var rows = List.of(a, b, c, unpriced);
		check(AttributeMenuRules.cheapestNext(rows, 5).equals(List.of(b, a)), "next level ranks unlocked, priced attributes cheapest first");
		check(AttributeMenuRules.cheapestUnlock(rows, 5).equals(List.of(c)), "unlock lists only locked attributes");
		check(AttributeMenuRules.cheapestMax(rows, 1).equals(List.of(b)), "the limit caps each list");
		check(a.getRarity().equals("COMMON"), "row exposes resolved rarity");
		var rareRow = AttributeMenuRules.row(read, "SHARD_GROVE", common, cheap, "RARE");
		check(rareRow.getRarity().equals("RARE"), "row accepts explicit catalog rarity override");

		var pages = new HuntingMenuPages<AttributeMenuRules.Row>(r -> r.getReading().getShardId());
		pages.update("(1/2) Attribute Menu", List.of(a));
		pages.update("(2/2) Attribute Menu", List.of(b, unpriced));
		pages.update("(1/2) Attribute Menu", List.of(a));
		check(pages.visitedCount() == 2 && pages.allItems().size() == 3, "attribute menu pages merge across visited pages");
		check(AttributeMenuRules.cheapestNext(pages.allItems(), 5).equals(List.of(b, a)), "cheapestNext works across merged pages");

		check(AttributeMenuRules.cheapest(rows, "Next Level", 5).equals(List.of(b, a)), "the Next Level list is the cheapest next level");
		check(AttributeMenuRules.cheapest(rows, "To Max", 5).equals(AttributeMenuRules.cheapestMax(rows, 5)), "the To Max list is the cheapest to max");
		check(AttributeMenuRules.cheapest(rows, "To Unlock", 5).equals(List.of(c)), "the To Unlock list is the locked attributes");
		check(AttributeMenuRules.cheapest(rows, "bogus", 5).equals(List.of(b, a)), "an unknown list falls back to Next Level");
		check(AttributeMenuRules.shards(a, "To Max") == a.getMax() && AttributeMenuRules.shards(a, "Next Level") == a.getNext(), "shards are the amount the chosen list ranks");

		var next = "Attribute Menu Helper.Show Next Level";
		var max = "Attribute Menu Helper.Show To Max";
		var unlock = "Attribute Menu Helper.Show To Unlock";
		var list = "Attribute Menu Helper.Cheapest List";
		var toggles = new java.util.HashMap<String, Boolean>(java.util.Map.of(next, false, max, true, unlock, true));
		var choices = new java.util.HashMap<String, String>();
		check(ModConfigMigrations.migrateAttributeMenuList(toggles, choices) && "To Max".equals(choices.get(list)) && toggles.isEmpty(),
			"the first old toggle that was on picks the list and the old keys go");
		check(!ModConfigMigrations.migrateAttributeMenuList(toggles, choices), "the migration runs once");
		var onlyNext = new java.util.HashMap<String, Boolean>(java.util.Map.of(next, true, max, false, unlock, false));
		var c1 = new java.util.HashMap<String, String>();
		ModConfigMigrations.migrateAttributeMenuList(onlyNext, c1);
		check("Next Level".equals(c1.get(list)), "only Next on gives Next Level");
		var onlyUnlock = new java.util.HashMap<String, Boolean>(java.util.Map.of(unlock, true));
		var c2 = new java.util.HashMap<String, String>();
		ModConfigMigrations.migrateAttributeMenuList(onlyUnlock, c2);
		check("To Unlock".equals(c2.get(list)), "only Unlock on gives To Unlock");
		var allOff = new java.util.HashMap<String, Boolean>(java.util.Map.of(next, false, max, false, unlock, false));
		var c3 = new java.util.HashMap<String, String>();
		check(ModConfigMigrations.migrateAttributeMenuList(allOff, c3) && "Next Level".equals(c3.get(list)), "all three off gives Next Level");
		var fresh = new java.util.HashMap<String, Boolean>();
		var c4 = new java.util.HashMap<String, String>();
		check(!ModConfigMigrations.migrateAttributeMenuList(fresh, c4) && c4.isEmpty(), "no old keys leaves the config alone");
		var kept = new java.util.HashMap<String, Boolean>(java.util.Map.of(max, true));
		var c5 = new java.util.HashMap<String, String>(java.util.Map.of(list, "To Unlock"));
		ModConfigMigrations.migrateAttributeMenuList(kept, c5);
		check("To Unlock".equals(c5.get(list)) && kept.isEmpty(), "a saved Cheapest List is never overwritten");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("AttributeMenuChecks: " + message);
	}
}
