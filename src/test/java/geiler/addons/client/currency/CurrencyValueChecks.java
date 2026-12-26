package geiler.addons.client.currency;

import geiler.addons.client.pricing.BazaarProduct;
import geiler.addons.client.pricing.PriceSnapshot;
import java.util.List;
import java.util.Map;

/** Offline checks for reading shop costs and turning a currency into coins. */
public final class CurrencyValueChecks {
	private CurrencyValueChecks() { }

	public static void run() {
		// Lore as captured from the live menus (2026-12-21).
		var gems = CurrencyRules.cost(List.of("Combinable in Anvil", "", "MYTHIC COSMETIC", "", "Cost", "1,350 Gems", "", "Click to trade!"));
		check(gems != null && gems.getCurrency() == Currency.GEMS && gems.getAmount() == 1350L, "a Gems cost with a thousands comma is read");
		var bits = CurrencyRules.cost(List.of("SPECIAL", "", "Cost", "1,500 Bits", "", "Click to trade!"));
		check(bits != null && bits.getCurrency() == Currency.BITS && bits.getAmount() == 1500L, "a Bits cost is read");
		var copper = CurrencyRules.cost(List.of("RARE FARMING TOOL", "", "Cost", "5 Copper", "", "Click to trade!"));
		check(copper != null && copper.getCurrency() == Currency.COPPER && copper.getAmount() == 5L, "a Copper cost is read");
		check(CurrencyRules.cost(List.of("Cost", "Sam's Scythe", "20 Copper", "", "Click to trade!")) == null,
			"an item plus currency cost is not a pure Copper cost");
		check(CurrencyRules.cost(List.of("Cost", "4,850 Coins", "", "Click to trade!")) == null, "a coin cost is not a currency cost");
		check(CurrencyRules.cost(List.of("Cost", "Experience Bottle \u2716", "")) == null, "an item-only cost is not a currency cost");
		var fire = CurrencyRules.cost(List.of("LEGENDARY COSMETIC", "", "------------", "Cost: 950 SkyBlock Gems", "You have: 1,855 SkyBlock Gems", "", "For sale: 1,395/3,000x"));
		check(fire != null && fire.getCurrency() == Currency.GEMS && fire.getAmount() == 950L, "the Fire Sale cost is read and the You have line is not");
		check(CurrencyRules.cost(List.of("Gems: 1,855", "Bits: 873")) == null, "the balance lines of the Community Shop are not a cost");

		var rewards = CurrencyRules.rewards(List.of("Items Required:", "Enchanted Melon x7", "", "Rewards:", "+878 Farming XP", "+15 Garden Experience", "+35 Copper"));
		check(rewards.size() == 1 && rewards.get(0).getCurrency() == Currency.COPPER && rewards.get(0).getAmount() == 35L,
			"only the currency reward of a visitor offer is read");

		var bundle = CurrencyRules.bundle(List.of("", "Booster Cookie x6", "Consume to gain the Cookie Buff for"));
		check(bundle != null && bundle.getName().equals("Booster Cookie") && bundle.getCount() == 6, "a bundle line names the item and the count");
		check(CurrencyRules.bundle(List.of("Combinable in Anvil", "")) == null, "ordinary lore has no bundle line");
		check(CurrencyRules.cleanName("\u25C6 Snowrider Rune III").equals("Snowrider Rune III"), "a leading rune symbol is dropped");
		check(CurrencyRules.cleanName("Cursed Skull Skin").equals("Cursed Skull Skin"), "a plain name is unchanged");

		var bazaar = new PriceSnapshot(Map.of("NPC_ONLY", 7.0), null, null,
			Map.of("BZ", new BazaarProduct("BZ", 110.0, 100.0)), Map.of("SKIN", 5000.0), null, null);
		check(CurrencyRules.itemValue(bazaar, "BZ", PriceSource.INSTA_SELL) == 100.0, "insta-sell is the Bazaar sell price");
		check(CurrencyRules.itemValue(bazaar, "BZ", PriceSource.SELL_OFFER) == 110.0, "sell offer is the Bazaar buy price");
		check(CurrencyRules.itemValue(bazaar, "SKIN", PriceSource.INSTA_SELL) == 5000.0
			&& CurrencyRules.itemValue(bazaar, "SKIN", PriceSource.SELL_OFFER) == 5000.0, "an auction item uses its lowest BIN");
		check(CurrencyRules.itemValue(bazaar, "NPC_ONLY", PriceSource.NPC) == 7.0
			&& CurrencyRules.itemValue(bazaar, "SKIN", PriceSource.NPC) == null, "NPC reads only the NPC prices");
		check(CurrencyRules.itemValue(bazaar, "MISSING", PriceSource.INSTA_SELL) == null, "an unknown item is unpriced");
		check(PriceSource.INSTA_SELL.next() == PriceSource.NPC && PriceSource.NPC.next() == PriceSource.SELL_OFFER
			&& PriceSource.Companion.of("Insta-Sell") == PriceSource.INSTA_SELL && PriceSource.Companion.of("nope") == PriceSource.INSTA_SELL,
			"the price source cycles and parses its label");

		var data = new PriceSnapshot(null, null, null,
			Map.of("A", new BazaarProduct("A", 1_600_000.0, 1_500_000.0), "B", new BazaarProduct("B", 800_000.0, 400_000.0)),
			Map.of("C", 9.0), null, null);
		var book = new CurrencyBook();
		book.record(Currency.GEMS, "Alpha", "A", 1, 1000L);
		book.record(Currency.GEMS, "Beta", "B", 1, 500L);
		book.record(Currency.GEMS, "Gamma", "C", 1, 0L);
		book.record(Currency.GEMS, "Delta", "MISSING", 1, 100L);
		var rows = book.rows(Currency.GEMS, data, PriceSource.INSTA_SELL);
		check(rows.size() == 2 && rows.get(0).getName().equals("Alpha") && rows.get(0).getPerUnit() == 1500.0
			&& rows.get(1).getPerUnit() == 800.0, "rows are best first, and a zero cost or unpriced item is left out");
		var rate = book.rate(Currency.GEMS, data, PriceSource.INSTA_SELL);
		check(rate != null && rate.getName().equals("Alpha") && rate.getPerUnit() == 1500.0, "the rate is the best item");
		var offer = book.rate(Currency.GEMS, data, PriceSource.SELL_OFFER);
		check(offer != null && offer.getPerUnit() == 1600.0, "a new price source changes the rate without a reopen");
		check(book.rate(Currency.GEMS, data, PriceSource.NPC) == null, "no NPC price means no rate");
		check(book.rate(Currency.BITS, data, PriceSource.INSTA_SELL) == null, "another currency has no rate yet");
		book.record(Currency.GEMS, "Alpha", "A", 2, 1000L);
		check(book.rate(Currency.GEMS, data, PriceSource.INSTA_SELL).getPerUnit() == 3000.0, "a stack of two is worth twice the unit price");
		book.clear();
		check(book.rate(Currency.GEMS, data, PriceSource.INSTA_SELL) == null, "clear forgets every rate");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("CurrencyValueChecks: " + message);
	}
}
