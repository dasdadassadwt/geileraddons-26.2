package geiler.addons.client.hunting;

import java.util.List;

/** Offline checks for reading and pricing the Hunting Box. */
public final class HuntingBoxValueChecks {
	private HuntingBoxValueChecks() { }

	public static void run() {
		check(HuntingBoxValueRules.isBox("Hunting Box") && HuntingBoxValueRules.isBox("(2/3) Hunting Box")
			&& !HuntingBoxValueRules.isBox("Attribute Menu"), "the box title matches with and without a page counter");

		// Lore as captured from the live Hunting Box (2026-11-29).
		var tiki = HuntingBoxValueRules.read("Cheeky Tiki", List.of("Creation Family", "", "Owned: 1,329 Shards",
			"Attribute Maxed!", "", "UNCOMMON COMBAT SHARD (ID U69)"));
		check(tiki != null && tiki.getOwned() == 1329 && tiki.getShardId().equals("U69") && tiki.getName().equals("Cheeky Tiki"),
			"owned count with a thousands comma and the shard id are read");
		check(HuntingBoxValueRules.read("Hunting Box", List.of("This is where all your Shards are", "Shards: 5")) == null,
			"the header chest is not a shard");
		check(HuntingBoxValueRules.read("Search", List.of("Click to search!")) == null, "buttons are not shards");

		var price = new ShardPrice(100.0, 120.0);
		check(HuntingBoxValueRules.each(price, false) == 100.0 && HuntingBoxValueRules.each(price, true) == 120.0
			&& HuntingBoxValueRules.each(null, false) == 0.0, "instant sell, sell offer, and no price");

		var zombie = HuntingBoxValueRules.read("Tank Zombie", List.of("Owned: 9 Shards", "COMMON COMBAT SHARD (ID C18)"));
		var rows = List.of(new HuntingBoxValueRules.Row(zombie, 0.0), new HuntingBoxValueRules.Row(tiki, 100.0));
		double expected = 1329 * 100.0 * (1.0 - ShardValue.TAX);
		check(Math.abs(HuntingBoxValueRules.total(rows) - expected) < 1e-6, "total is owned x price after bazaar tax");
		check(HuntingBoxValueRules.sorted(rows).get(0).getEntry() == tiki, "most valuable first, unpriced last");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HuntingBoxValueChecks: " + message);
	}
}
