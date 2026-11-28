package geiler.addons.client.hunting;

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
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("AttributeMenuChecks: " + message);
	}
}
