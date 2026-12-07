package geiler.addons.client.inventory;

import geiler.addons.client.inventory.ContainerValueRules.Kind;
import geiler.addons.client.inventory.ContainerValueRules.Row;
import java.util.List;

/** Offline checks for Container Value: which menus count, and how the most valuable items are picked. */
public final class ContainerValueRulesChecks {
	private ContainerValueRulesChecks() { }

	public static void run() {
		kind("Chest", Kind.CHEST);
		kind("Large Chest", Kind.CHEST);
		kind("Ender Chest (2/9)", Kind.ENDER_CHEST);
		kind("Jumbo Backpack (Slot #4)", Kind.BACKPACK);
		kind("Bedrock Chest", Kind.DUNGEON);
		kind("Personal Vault", Kind.OTHER);
		for (String market : List.of("Auction House", "Auctions Browser", "Auctions: \"hyperion\"", "BIN Auction View", "Co-op Auction House",
			"Manage Auctions", "Create BIN Auction", "Your Bids", "Confirm Purchase", "Bazaar ➜ Farming", "Farming ➜ Wheat",
			"Your Bazaar Orders", "Co-op Bazaar Orders", "How many do you want?", "Confirm Buy Order", "At what price are you buying?")) {
			require(ContainerValueRules.kind(market) == null, "market menus are never valued: " + market);
		}

		List<Row> rows = List.of(new Row("Hay", 64, 640.0), new Row("Staff", 1, 9_000_000.0), new Row("Hay", 64, 640.0),
			new Row("Stick", 1, 0.0), new Row("Gem", 2, 5_000.0));
		List<Row> top = ContainerValueRules.top(rows, 2);
		require(top.size() == 2 && top.get(0).getName().equals("Staff") && top.get(1).getName().equals("Gem"), "most valuable first, cut to the limit");
		Row hay = ContainerValueRules.top(rows, 10).get(2);
		require(hay.getName().equals("Hay") && hay.getCount() == 128 && hay.getValue() == 1280.0, "stacks of one item are one row");
		require(ContainerValueRules.top(rows, 10).size() == 3, "items without a price are not listed");
		require(ContainerValueRules.total(rows) == 9_006_280.0, "the total counts every stack");
	}

	private static void kind(String title, Kind expected) {
		require(ContainerValueRules.kind(title) == expected, title + " is " + expected + ", got " + ContainerValueRules.kind(title));
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("ContainerValueRulesChecks: " + message);
	}
}
