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
		check(tiki != null && tiki.getOwned() == 1329 && tiki.getShardId().equals("U69") && tiki.getName().equals("Cheeky Tiki")
			&& tiki.getRarity().equals("UNCOMMON"),
			"owned count with a thousands comma, shard id and rarity are read");
		var rareShard = HuntingBoxValueRules.read("Bal", List.of("Owned: 5 Shards", "RARE COMBAT SHARD (ID R12)"));
		check(rareShard != null && rareShard.getRarity().equals("RARE"), "rare combat shard reads RARE rarity");
		var fallbackRarity = HuntingBoxValueRules.read("Epic Test", List.of("Owned: 2 Shards", "SHARD (ID E4)"));
		check(fallbackRarity != null && fallbackRarity.getRarity().equals("EPIC"), "rarity falls back to shard id prefix");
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

		var priced = HuntingBoxValueRules.display(new HuntingBoxValueRules.Row(tiki, 100.0));
		check(priced.getAmount().equals("x1329") && priced.getPriced()
			&& priced.getValue().equals(geiler.addons.client.utility.CoinFormat.coins(expected)), "a priced row shows owned and the after-tax total");
		var unpriced = HuntingBoxValueRules.display(new HuntingBoxValueRules.Row(zombie, 0.0));
		check(unpriced.getAmount().equals("x9") && !unpriced.getPriced() && unpriced.getValue().equals("no price"), "an unpriced row says no price");

		// Multi-page cache: visiting pages 1, 2, 3 and returning to 1 keeps all pages and deduplicates by shard id.
		var p1 = HuntingMenuPages.parseTitle("(2/3) Hunting Box");
		check(p1.getPage() == 2 && Integer.valueOf(3).equals(p1.getTotal()), "page prefix parses page and total");
		var pSingle = HuntingMenuPages.parseTitle("Hunting Box");
		check(pSingle.getPage() == 1 && pSingle.getTotal() == null, "unprefixed title is page 1 with unknown total");

		var cache = new HuntingMenuPages<HuntingBoxValueRules.Entry>(HuntingBoxValueRules.Entry::getShardId);
		cache.update("(1/3) Hunting Box", List.of(tiki));
		cache.update("(2/3) Hunting Box", List.of(rareShard));
		cache.update("(3/3) Hunting Box", List.of(zombie));
		cache.update("(1/3) Hunting Box", List.of(tiki));
		check(cache.visitedCount() == 3 && cache.getKnownTotal() == 3 && cache.hasAllPages(), "all 3 pages tracked after returning to page 1");
		check(cache.allItems().size() == 3 && cache.currentItems().size() == 1, "allItems spans visited pages while currentItems is open page");

		// Live update on current page overrides duplicate shard id from another page.
		var updatedRare = HuntingBoxValueRules.read("Bal", List.of("Owned: 99 Shards", "RARE COMBAT SHARD (ID R12)"));
		cache.update("(1/3) Hunting Box", List.of(tiki, updatedRare));
		var merged = cache.allItems();
		check(merged.size() == 3 && merged.stream().anyMatch(e -> e.getShardId().equals("R12") && e.getOwned() == 99),
			"current page entry wins on duplicate shard id");

		// Shrinking totalPages prunes stale higher pages.
		cache.update("(1/2) Hunting Box", List.of(tiki));
		check(cache.visitedCount() == 2 && cache.getKnownTotal() == 2 && cache.allItems().size() == 2,
			"shrinking total pages prunes pages beyond the new total");

		// Extracting a shard empties its slot for a moment: a clicked slot keeps its entry until the item is back or the grace ends.
		var hold = new HuntingBoxValueRules.SlotHold(3000L);
		var slots = new java.util.ArrayList<HuntingBoxValueRules.Entry>(java.util.Collections.nCopies(54, null));
		slots.set(10, tiki);
		check(hold.resolve(slots, 0L).size() == 1, "a shown shard is listed");
		slots.set(10, null);
		check(hold.resolve(slots, 100L).isEmpty(), "an empty slot nobody clicked drops out");
		slots.set(10, tiki);
		hold.click(10, tiki, 1000L);
		slots.set(10, null);
		check(hold.resolve(slots, 1500L).size() == 1, "a clicked slot that went empty keeps its entry");
		var fewer = HuntingBoxValueRules.read("Cheeky Tiki", List.of("Owned: 1,328 Shards", "UNCOMMON COMBAT SHARD (ID U69)"));
		slots.set(10, fewer);
		check(hold.resolve(slots, 2000L).get(0).getOwned() == 1328, "the item showing again replaces the held entry");
		slots.set(10, null);
		check(hold.resolve(slots, 2100L).isEmpty(), "once resolved, the slot is no longer held");
		hold.click(10, tiki, 5000L);
		check(hold.resolve(slots, 7999L).size() == 1 && hold.resolve(slots, 8000L).isEmpty(), "the entry is dropped after the grace time");
		hold.click(10, tiki, 9000L);
		hold.clear();
		check(hold.resolve(slots, 9100L).isEmpty(), "clear forgets held slots");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HuntingBoxValueChecks: " + message);
	}
}
