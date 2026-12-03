package geiler.addons.client.slayer;

import java.util.Map;

/** Offline checks for the Slayer Profit Tracker rules: quest type, purse, quest cost, gain window and profit. */
public final class SlayerProfitChecks {
	private SlayerProfitChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkQuestType();
		checkCosts();
		checkGainsAndProfit();
	}

	private static void checkQuestType() {
		String sidebar = "SKYBLOCK\n Purse: 1,234,567\n\nSlayer Quest\n Revenant Horror IV\n (120/2,400) Combat XP\n";
		require(SlayerProfitRules.questType(sidebar) == SlayerProfitRules.Type.REVENANT, "quest name under the header");
		require(SlayerProfitRules.questType("Slayer Quest\n Inferno Demonlord II\n Slay the boss!") == SlayerProfitRules.Type.BLAZE,
			"inferno quest");
		require(SlayerProfitRules.questType("Revenant Horror IV\n Purse: 5") == null, "no header, no quest");
		require(SlayerProfitRules.questType(null) == null, "no sidebar");
		require(SlayerProfitRules.purse(sidebar) == 1_234_567L, "purse with commas");
		require(SlayerProfitRules.purse("Piggy: 12.5") == 12L, "piggy bank with decimals");
		require(SlayerProfitRules.purse("Bits: 300") == null, "no purse row");
	}

	private static void checkCosts() {
		require(SlayerProfitRules.questCost(100_000L, 50_000L) == 50_000L, "purse drop is the cost");
		require(SlayerProfitRules.questCost(100_000L, 100_000L) == null, "no drop, no cost");
		require(SlayerProfitRules.questCost(1_000_000L, 500_000L) == null, "a drop above 350k is not a quest");
		require(SlayerProfitRules.questCost(null, 5L) == null, "unknown purse");
		require(SlayerProfitRules.autoSlayerBankCost("Took 1.9k coins from your bank for auto-slayer...") == 1_900L, "auto-slayer bank");
		require(SlayerProfitRules.autoSlayerBankCost("Took 50,000 coins from your bank for auto-slayer...") == 50_000L, "plain number");
		require(SlayerProfitRules.autoSlayerBankCost("You took 5 coins") == null, "other lines");
		require(SlayerProfitRules.shortCoins("2.5m") == 2_500_000L && SlayerProfitRules.shortCoins("x") == null, "short coins");
	}

	private static void checkGainsAndProfit() {
		require(SlayerProfitRules.countsGain(true, 0L, 1_000L), "gains during the quest count");
		require(SlayerProfitRules.countsGain(false, 10_000L, 20_000L), "gains 10 s after the kill count");
		require(!SlayerProfitRules.countsGain(false, 10_000L, 30_000L), "gains 20 s after the kill do not");
		require(!SlayerProfitRules.countsGain(false, 0L, 30_000L), "no quest and no kill");

		SlayerProfitRules.Stats stats = new SlayerProfitRules.Stats();
		stats.addItem("REVENANT_FLESH", 10);
		stats.addItem("REVENANT_FLESH", 5);
		stats.addItem("UNKNOWN_THING", 1);
		stats.setQuestCost(50_000L);
		stats.addTime(1_000L);
		stats.addTime(10_000L);
		require(stats.getActiveMs() == 1_000L, "a step over 5 s adds no time");
		Map<String, Double> prices = Map.of("REVENANT_FLESH", 4_000.0);
		SlayerProfitRules.Profit profit = SlayerProfitRules.profit(stats, prices::get);
		require(profit.getDropValue() == 60_000.0 && profit.getProfit() == 10_000.0, "profit is drops minus quest cost");
		require(profit.getMissingPrices() == 1, "unpriced items are reported");
		require(SlayerProfitRules.perHour(10_000.0, 1_800_000L) == 20_000.0 && SlayerProfitRules.perHour(5.0, 1_000L) == 0.0,
			"rate needs a minute of time");

		SlayerProfitRules.Data data = new SlayerProfitRules.Data();
		data.of(SlayerProfitRules.Type.SVEN).setBosses(3);
		require(data.get(SlayerProfitRules.Type.SVEN).getBosses() == 3 && data.get(SlayerProfitRules.Type.VOIDGLOOM) == null,
			"stats are kept per slayer");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
