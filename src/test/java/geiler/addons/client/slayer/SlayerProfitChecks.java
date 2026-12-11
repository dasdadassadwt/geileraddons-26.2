package geiler.addons.client.slayer;

import geiler.addons.client.location.Island;
import geiler.addons.client.profit.ProfitText;

/** Offline checks for the Slayer Profit Tracker rules: quest type, purse, bank cost, slayer area and the saved total. */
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
		require(SlayerProfitRules.autoSlayerBankCost("Took 1.9k coins from your bank for auto-slayer...") == 1_900L, "auto-slayer bank");
		require(SlayerProfitRules.autoSlayerBankCost("Took 50,000 coins from your bank for auto-slayer...") == 50_000L, "plain number");
		require(SlayerProfitRules.autoSlayerBankCost("You took 5 coins") == null, "other lines");
		require(SlayerProfitRules.shortCoins("2.5m") == 2_500_000L && SlayerProfitRules.shortCoins("x") == null, "short coins");
	}

	private static void checkGainsAndProfit() {
		require(SlayerProfitRules.areaType(" Early Winter 1st\n \u23e3 Graveyard\n Purse: 5") == SlayerProfitRules.Type.REVENANT, "graveyard");
		require(SlayerProfitRules.areaType(" \u23e3 Arachne's \ud83c\udf83Burrow") == SlayerProfitRules.Type.TARANTULA, "junk inside the row");
		require(SlayerProfitRules.areaType(" \u23e3 The End") == SlayerProfitRules.Type.VOIDGLOOM, "no named area in The End");
		require(SlayerProfitRules.extraDrop(SlayerProfitRules.Type.SVEN, "HOUND;0") && SlayerProfitRules.extraDrop(SlayerProfitRules.Type.SVEN, "PET_ITEM_FORAGING_SKILL_BOOST_RARE"), "new Sven drops are listed");
		require(!SlayerProfitRules.extraDrop(SlayerProfitRules.Type.REVENANT, "HOUND;0"), "only for Sven");
		require(SlayerProfitRules.areaType(" \u23e3 Restless Cave") == SlayerProfitRules.Type.SVEN, "Tier V wolf fights in the Restless Cave");
		require(SlayerProfitRules.areaType(" \u0444 Stillgore Ch\u00e2teau") == SlayerProfitRules.Type.VAMPIRE, "rift marker");
		require(SlayerProfitRules.areaType(" \u23e3 Dragon's Nest") == null, "the nest is not Voidgloom");
		require(SlayerProfitRules.areaType(" \u23e3 Ruins of Ashfang") == null, "only the whole area name");
		require(SlayerProfitRules.areaType("Revenant Cave quest") == null, "no location row");
		require(SlayerProfitRules.inPlace(SlayerProfitRules.Type.REVENANT, null, Island.HUB), "unread area falls back to the island");
		// Hypixel's location row now starts with a font glyph (U+E067) instead of the old marker.
		require(SlayerProfitRules.areaType(" 6:30am\n  Restless Cave\n Purse: 5") == SlayerProfitRules.Type.SVEN, "glyph marker");
		require("Village".equals(geiler.addons.client.scoreboard.ScoreboardSnapshotCapture.locationArea(" 6:30am\n  Village\n Purse: 5")),
			"the location row's area name");
		require(geiler.addons.client.scoreboard.ScoreboardSnapshotCapture.locationArea("Slayer Quest\n Purse: 5") == null, "no location row");
		require(!SlayerProfitRules.inPlace(SlayerProfitRules.Type.SVEN, null, Island.HUB, true),
			"a read location that is no slayer area does not fall back to the island");
		require("Revenant Horror".equals(SlayerProfitRules.Type.REVENANT.getListName()) && "Inferno Demonlord".equals(SlayerProfitRules.Type.BLAZE.getListName()),
			"drop list keys have spaces");
		ProfitText.Reward rare = SlayerProfitRules.rareDrop("RARE DROP! Enchanted Gold Ingot (+121 Magic Find)");
		require(rare != null && "Enchanted Gold Ingot".equals(rare.getName()) && rare.getAmount() == 1L, "rare drop line");
		rare = SlayerProfitRules.rareDrop("VERY RARE DROP! (2x Foul Flesh) (+91% \u272f Magic Find)");
		require(rare != null && "Foul Flesh".equals(rare.getName()) && rare.getAmount() == 2L, "bracketed rare drop with a count");
		require(SlayerProfitRules.rareDrop("Someone: RARE DROP! Dirt (+1 Magic Find)") == null, "chat quoting a drop");
		require(!SlayerProfitRules.inPlace(SlayerProfitRules.Type.TARANTULA, null, Island.DWARVEN_MINES), "a quest line alone is not enough");
		require(!SlayerProfitRules.inPlace(SlayerProfitRules.Type.REVENANT, SlayerProfitRules.Type.SVEN, Island.HUB), "another slayer's area");
		require(SlayerProfitRules.panelShown(1_000L, 30_999L) && !SlayerProfitRules.panelShown(1_000L, 31_000L)
			&& !SlayerProfitRules.panelShown(0L, 5L), "panel only for 30 s after a gain");

		SlayerProfitRules.Stats stats = new SlayerProfitRules.Stats();
		stats.getItems().put("REVENANT_FLESH", 15L);
		require(stats.getItems().get("REVENANT_FLESH") == 15L, "the old item totals are readable");
		SlayerProfitRules.Data data = new SlayerProfitRules.Data();
		data.of(SlayerProfitRules.Type.SVEN).setBosses(3);
		require(data.get(SlayerProfitRules.Type.SVEN).getBosses() == 3 && data.get(SlayerProfitRules.Type.VOIDGLOOM) == null,
			"stats are kept per slayer");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
