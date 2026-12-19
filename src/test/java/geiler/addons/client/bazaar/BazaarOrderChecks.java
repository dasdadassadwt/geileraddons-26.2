package geiler.addons.client.bazaar;

import geiler.addons.client.hunting.ShardPrice;
import geiler.addons.client.hunting.ShardPriceParsing;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BazaarOrderChecks {
	private BazaarOrderChecks() { }

	public static void run() {
		chat();
		menu();
		status();
		alerts();
		feed();
		volume();
		fills();
		maxRows();
		checkSellCancelWithRoundedFill();
		checkRobustOrderTracking();
	}

	private static void chat() {
		var setup = (BazaarOrderRules.ChatEvent.Setup) BazaarOrderRules.parseChat("[Bazaar] Buy Order Setup! 64x Enchanted Diamond for 10,240 coins.");
		check(setup != null && setup.getOrder().getSide() == BazaarOrderRules.Side.BUY, "buy order setup is parsed");
		check(setup.getOrder().getName().equals("Enchanted Diamond") && setup.getOrder().getAmount() == 64, "setup name and amount");
		check(Math.abs(setup.getOrder().getUnitPrice() - 160.0) < 1e-9 && setup.getOrder().getApprox(), "unit price is total over amount, marked approximate");
		var sell = (BazaarOrderRules.ChatEvent.Setup) BazaarOrderRules.parseChat("[Bazaar] Sell Offer Setup! 1x Hyperion for 1,000,000,000 coins.");
		check(sell != null && sell.getOrder().getSide() == BazaarOrderRules.Side.SELL, "sell offer setup is parsed");
		check(BazaarOrderRules.parseChat("[Bazaar] Your Buy Order for 64x Enchanted Diamond was filled!") instanceof BazaarOrderRules.ChatEvent.Filled, "filled");
		check(BazaarOrderRules.parseChat("[Bazaar] Claimed 64x Enchanted Diamond worth 10,240 coins bought for 160 each!") instanceof BazaarOrderRules.ChatEvent.Claimed, "buy claim");
		check(BazaarOrderRules.parseChat("[Bazaar] Claimed 10,240 coins from selling 64x Enchanted Diamond at 160 each!") instanceof BazaarOrderRules.ChatEvent.Claimed, "sell claim");
		check(BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 10,240 coins from cancelling Buy Order!") instanceof BazaarOrderRules.ChatEvent.Cancelled, "buy cancel");
		check(BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 64x Enchanted Diamond from cancelling Sell Offer!") instanceof BazaarOrderRules.ChatEvent.Cancelled, "sell cancel");
		check(BazaarOrderRules.parseChat("[Bazaar] Order Flipped! 64x Enchanted Diamond for 12,800 coins of total expected profit.") instanceof BazaarOrderRules.ChatEvent.Flipped, "flip");
		check(BazaarOrderRules.parseChat("Player: [Bazaar] Buy Order Setup! 64x Enchanted Diamond for 10,240 coins.") == null, "a quoted line is not an order");

		BazaarOrderRules.Order buy = setup.getOrder();
		List<BazaarOrderRules.Order> list = BazaarOrderRules.apply(List.of(), setup, "ENCHANTED_DIAMOND", "Enchanted Diamond");
		check(list.size() == 1 && "ENCHANTED_DIAMOND".equals(list.get(0).getProductId()), "setup takes the product id of the page just viewed");
		check(BazaarOrderRules.apply(List.of(), setup, "ENCHANTED_GOLD", "Enchanted Gold").get(0).getProductId() == null, "another page's id is not used");
		list = BazaarOrderRules.apply(list, BazaarOrderRules.parseChat("[Bazaar] Your Buy Order for 64x Enchanted Diamond was filled!"), null, null);
		check(list.get(0).getFilled() == 64, "filled marks the order full");
		list = BazaarOrderRules.apply(list, BazaarOrderRules.parseChat("[Bazaar] Claimed 64x Enchanted Diamond worth 10,240 coins bought for 160 each!"), null, null);
		check(list.isEmpty(), "a full claim removes the order");
		list = BazaarOrderRules.apply(List.of(buy), BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 10,240 coins from cancelling Buy Order!"), null, null);
		check(list.isEmpty(), "a buy cancel removes the order whose remaining value matches");
		list = BazaarOrderRules.apply(List.of(buy), BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 99 coins from cancelling Buy Order!"), null, null);
		check(list.size() == 1, "a cancel that matches nothing keeps the list");
	}

	private static void menu() {
		check(BazaarOrderRules.isOrdersMenu("Your Bazaar Orders") && BazaarOrderRules.isOrdersMenu("Co-op Bazaar Orders"), "orders menus");
		check(!BazaarOrderRules.isOrdersMenu("Bazaar ➜ Mining"), "category page is not the orders menu");
		var o = BazaarOrderRules.parseMenuItem("BUY Enchanted Diamond", List.of(
			"Worth 10,240 coins", "", "Order amount: 64x", "Filled: 16/64 25%", "", "Price per unit: 160.1 coins", "", "Click to view options!"), "ENCHANTED_DIAMOND");
		check(o != null && o.getSide() == BazaarOrderRules.Side.BUY && o.getAmount() == 64 && o.getFilled() == 16, "menu buy order");
		check(Math.abs(o.getUnitPrice() - 160.1) < 1e-9 && !o.getApprox(), "menu price is exact");
		var s = BazaarOrderRules.parseMenuItem("SELL Hyperion", List.of("Offer amount: 1x", "Price per unit: 1,000,000,000 coins"), "HYPERION");
		check(s != null && s.getSide() == BazaarOrderRules.Side.SELL && s.getFilled() == 0, "menu sell offer without a filled line");
		check(BazaarOrderRules.parseMenuItem("Go Back", List.of("To Bazaar"), "") == null, "buttons are not orders");
		// Captured 2026-11-29 from Co-op Bazaar Orders.
		var coal = BazaarOrderRules.parseMenuItem("BUY Coal", List.of("Worth 589.3k coins", "", "Order amount: 71,000x",
			"Filled: 71k/71k 100%!", "", "Expired!", "", "Price per unit: 8.3 coins"), "COAL");
		check(coal != null && coal.getFull() && coal.getFilled() == 71_000, "k fill counts parse; a full expired order is finished");
		var expired = BazaarOrderRules.parseMenuItem("BUY Coal", List.of("Order amount: 71,000x", "Filled: 1.2k/71k 1.7%", "Expired!", "Price per unit: 8.3 coins"), "COAL");
		check(expired != null && expired.getFull(), "an expired order is never outbid");
		var lava = BazaarOrderRules.parseMenuItem("BUY Lava Flame Shard", List.of("Order amount: 325x", "Filled: 63/325 (19.4%)", "", "Price per unit: 10,915.0 coins"), null);
		check(lava != null && lava.getFilled() == 63 && !lava.getFull(), "plain fill counts");
		var tiki = BazaarOrderRules.parseMenuItem("SELL Sneaky Tiki Shard", List.of("Offer amount: 873x", "", "Price per unit: 74,991.1 coins"), null);
		var shards = Map.of("Sneaky Tiki", "SHARD_SNEAKY_TIKI");
		check("SHARD_SNEAKY_TIKI".equals(BazaarOrderRules.withShardId(tiki, shards).getProductId()), "a shard order gets its bazaar id from its name");
		check(BazaarOrderRules.status(BazaarOrderRules.withShardId(tiki, shards), 74991.0, 1, 0) == BazaarOrderRules.State.OUTBID, "captured undercut by 0.1 is outbid");
		check(BazaarOrderRules.withShardId(coal, shards) == coal, "an order with an id is left alone");
		// Captured Top Offers of Sneaky Tiki: 253x at 74,991.0 in 1 offer is ahead of ours at 74,991.1.
		var offers = List.of(new geiler.addons.client.hunting.BookLevel(253, 74991.0, 1), new geiler.addons.client.hunting.BookLevel(873, 74991.1, 1),
			new geiler.addons.client.hunting.BookLevel(421, 74991.3, 1));
		var ahead = BazaarOrderRules.ahead(BazaarOrderRules.withShardId(tiki, shards), offers);
		check(ahead.getItems() == 253 && ahead.getOrders() == 1, "items and orders ahead of a sell offer");
		var bids = List.of(new geiler.addons.client.hunting.BookLevel(305, 32701.0, 2), new geiler.addons.client.hunting.BookLevel(7, 32700.9, 1),
			new geiler.addons.client.hunting.BookLevel(9, 32700.0, 1));
		var mine = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Sneaky Tiki Shard", "SHARD_SNEAKY_TIKI", 32700.5, 10, 0, false);
		var b = BazaarOrderRules.ahead(mine, bids);
		check(b.getItems() == 312 && b.getOrders() == 3, "items and orders ahead of a buy order");
		check(BazaarOrderRules.kind(coal, BazaarOrderRules.State.UNKNOWN) == BazaarOrderRules.Kind.FILLED, "a full order is filled (green)");
		check(BazaarOrderRules.kind(lava, BazaarOrderRules.State.OUTBID) == BazaarOrderRules.Kind.OUTBID, "outbid (red)");
		check(BazaarOrderRules.kind(lava, BazaarOrderRules.State.UNKNOWN) == BazaarOrderRules.Kind.OPEN, "no price yet is still open (yellow)");
		check(BazaarOrderRules.kind(lava, BazaarOrderRules.State.MATCHED) == BazaarOrderRules.Kind.MATCHED, "matched");
		// Orders menu highlight: only slots whose order is outbid, keyed like the tracked orders.
		var tikiId = BazaarOrderRules.withShardId(tiki, shards);
		var states = Map.of(BazaarOrderRules.key(tikiId), BazaarOrderRules.State.OUTBID,
			BazaarOrderRules.key(lava), BazaarOrderRules.State.MATCHED);
		var slots = BazaarOrderRules.outbidSlots(Map.of(10, tikiId, 11, lava, 12, coal), states);
		check(slots.equals(java.util.Set.of(10)), "only the outbid order's slot is highlighted");
	}

	private static void status() {
		var buy = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 64, 0, false);
		check(BazaarOrderRules.status(buy, 160.0, 1, 1) == BazaarOrderRules.State.OK, "alone at the top");
		check(BazaarOrderRules.status(buy, 160.1, 1, 1) == BazaarOrderRules.State.OUTBID, "higher buy order outbids");
		check(BazaarOrderRules.status(buy, 160.0, 2, 1) == BazaarOrderRules.State.MATCHED, "another order at the same price matches");
		check(BazaarOrderRules.status(buy, 159.0, 3, 1) == BazaarOrderRules.State.OK, "below us is fine");
		check(BazaarOrderRules.status(buy, 0.0, 0, 1) == BazaarOrderRules.State.UNKNOWN, "empty book is unknown");
		check(Math.abs(BazaarOrderRules.gap(buy, 160.3) - 0.3) < 1e-9, "gap");
		var sell = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Enchanted Diamond", "ENCHANTED_DIAMOND", 170.0, 64, 0, false);
		check(BazaarOrderRules.status(sell, 169.9, 1, 1) == BazaarOrderRules.State.OUTBID, "cheaper sell offer undercuts");
		check(BazaarOrderRules.status(sell, 171.0, 1, 1) == BazaarOrderRules.State.OK, "pricier offers are fine");
		var approx = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 3, 0, true);
		check(BazaarOrderRules.status(approx, 160.3, 1, 1) == BazaarOrderRules.State.OK, "a rounded chat price is not outbid within its tolerance");
		check(BazaarOrderRules.status(approx, 161.0, 1, 1) == BazaarOrderRules.State.OUTBID, "past the tolerance it is outbid");
		var full = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 64, 64, false);
		check(BazaarOrderRules.status(full, 200.0, 1, 1) == BazaarOrderRules.State.UNKNOWN, "a filled order is never outbid");
	}

	private static void alerts() {
		check(BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OK, BazaarOrderRules.State.OUTBID, true), "ok to outbid alerts");
		check(BazaarOrderRules.shouldAlert(null, BazaarOrderRules.State.OUTBID, true), "first sight of an outbid order alerts");
		check(!BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OUTBID, BazaarOrderRules.State.OUTBID, true), "staying outbid does not repeat");
		check(BazaarOrderRules.shouldAlert(BazaarOrderRules.State.MATCHED, BazaarOrderRules.State.OUTBID, false), "matched to outbid alerts");
		check(BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OK, BazaarOrderRules.State.MATCHED, true), "matched alerts when wanted");
		check(!BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OK, BazaarOrderRules.State.MATCHED, false), "matched alert can be off");
		check(!BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OUTBID, BazaarOrderRules.State.MATCHED, true), "getting better does not alert");
		check(!BazaarOrderRules.shouldAlert(BazaarOrderRules.State.OUTBID, BazaarOrderRules.State.UNKNOWN, true), "unknown never alerts");
	}

	private static void feed() {
		String json = "{\"success\":true,\"products\":{"
			+ "\"ENCHANTED_DIAMOND\":{\"sell_summary\":[{\"amount\":640,\"pricePerUnit\":160.2,\"orders\":3}],"
			+ "\"buy_summary\":[{\"amount\":10,\"pricePerUnit\":170.0,\"orders\":1}],\"quick_status\":{}},"
			+ "\"SHARD_BAL\":{\"sell_summary\":[],\"buy_summary\":[]},"
			+ "\"OTHER\":{\"sell_summary\":[],\"buy_summary\":[]}}}";
		Map<String, ShardPrice> out = ShardPriceParsing.parse(new StringReader(json), Set.of("ENCHANTED_DIAMOND", "SHARD_BAL"));
		check(out != null && out.size() == 2 && !out.containsKey("OTHER"), "any wanted product id is read, others skipped");
		ShardPrice d = out.get("ENCHANTED_DIAMOND");
		check(d.getInstantSell() == 160.2 && d.getSellOffer() == 170.0, "top of both books");
		check(d.getBuyOrdersAtTop() == 3 && d.getSellOffersAtTop() == 1, "order counts at the top level");
	}

	private static void maxRows() {
		check(BazaarOrderRules.shownCount(3, 10) == 3, "fewer orders than the limit are all shown");
		check(BazaarOrderRules.shownCount(25, 10) == 10, "more orders than the limit are cut to it");
		check(BazaarOrderRules.shownCount(25, 1) == 1, "a limit of one shows one order");
		check(BazaarOrderRules.shownCount(25, 20) == 20, "a limit of twenty shows twenty orders");
		check(BazaarOrderRules.shownCount(5, 0) == 1, "a limit below one still shows one order");
		check(BazaarOrderRules.hiddenCount(3, 10) == 0, "nothing is hidden when everything fits");
		check(BazaarOrderRules.hiddenCount(25, 10) == 15 && BazaarOrderRules.hiddenCount(25, 20) == 5, "the rest are counted as hidden");
	}

	private static void volume() {
		String json = "{\"products\":{\"BOOSTER_COOKIE\":{\"sell_summary\":[{\"amount\":5,\"pricePerUnit\":13.0,\"orders\":1}],"
			+ "\"buy_summary\":[],\"quick_status\":{\"buyMovingWeek\":70000,\"sellMovingWeek\":13}}}}";
		Map<String, ShardPrice> out = ShardPriceParsing.parse(new StringReader(json), Set.of(), false, Set.of("BOOSTER_COOKIE"));
		var book = out.get("BOOSTER_COOKIE").getBook();
		check(book != null && book.getBuyMovingWeek() == 70000 && book.getSellMovingWeek() == 13, "page product reads its week volumes");
		List<String> lines = BazaarMenus.volumeLines(book, 30);
		check(lines.stream().anyMatch(l -> l.contains("Insta-Buys per day") && l.endsWith("10,000")), "daily buys are the week over 7: " + lines);
		check(lines.stream().anyMatch(l -> l.contains("Insta-Buys per week") && l.endsWith("70,000")), "weekly buys");
		check(lines.stream().anyMatch(l -> l.contains("Insta-Sells per day") && l.endsWith("2")), "daily sells round to the nearest unit");
		check(lines.stream().anyMatch(l -> l.contains("Insta-Sells per week") && l.endsWith("13")), "weekly sells");
		check(BazaarMenus.volumeLines(null, -1).stream().anyMatch(l -> l.contains("Loading")), "no data yet says loading");
		check(BazaarMenus.volumeLines(null, -1, "ENCHANTMENT_X_1").stream().anyMatch(l -> l.contains("No bazaar data") && l.contains("ENCHANTMENT_X_1")), "a fetched-but-missing id says so");
		check(BazaarMenus.volumeLines(null, -1, "").stream().anyMatch(l -> l.contains("No bazaar id")), "an unknown id says so");

		// The bazaar menu's enchanted book carries no item id (capture 2026-11-29, Sharpness VII).
		check("ENCHANTMENT_SHARPNESS_7".equals(BazaarMenus.bookId("Sharpness VII")), "book id from its name");
		check("ENCHANTMENT_ULTIMATE_WISE_5".equals(BazaarMenus.bookId("Ultimate Wise V")), "ultimate book id");
		check("ENCHANTMENT_TURBO_WHEAT_4".equals(BazaarMenus.bookId("Turbo-Wheat IV")), "dash becomes underscore");
		check("ENCHANTMENT_BANE_OF_ARTHROPODS_10".equals(BazaarMenus.bookId("Bane of Arthropods X")), "level ten");
		check(BazaarMenus.bookId("Sharpness") == null, "no level, no id");

		List<String> page = new java.util.ArrayList<>(java.util.Collections.nCopies(36, ""));
		page.set(10, "Buy Instantly");
		page.set(11, "Sell Instantly");
		check(BazaarMenus.isProductPage("Oddities ➜ Booster Cookie", page), "a product page");
		check(!BazaarMenus.isProductPage("Bazaar ➜ Oddities", page), "a category page is not a product page");
		check(!BazaarMenus.isProductPage("Oddities ➜ Booster Cookie", List.of("Buy Instantly")), "too few slots");
	}

	private static void fills() {
		var order = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 640, 0, false);
		var partial = BazaarOrderRules.apply(List.of(order),
			BazaarOrderRules.parseChat("[Bazaar] Claimed 100x Enchanted Diamond worth 16,000 coins bought for 160 each!"), null, null);
		check(partial.size() == 1 && partial.get(0).getFilled() == 100, "a partial claim raises the fill count");
		var level = List.of(new geiler.addons.client.hunting.BookLevel(240, 160.0, 1));
		check(BazaarOrderRules.filledFromBook(order, level, 1) == 400, "alone at its price, the level's amount is what is left");
		check(BazaarOrderRules.filledFromBook(order, List.of(new geiler.addons.client.hunting.BookLevel(240, 160.0, 2)), 1) == 0, "a shared level says nothing");
		check(BazaarOrderRules.filledFromBook(order, level, 2) == 0, "two own orders at one price say nothing");
		check(BazaarOrderRules.filledFromBook(new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 640, 500, false), level, 1) == 500,
			"the count never goes down");
		check(BazaarOrderRules.filledFromBook(new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 640, 0, true), level, 1) == 0,
			"a rounded chat price is not trusted for the book");
		var expired = BazaarOrderRules.parseMenuItem("BUY Coal", List.of("Order amount: 71,000x", "Filled: 1.2k/71k 1.7%", "Expired!", "Price per unit: 8.3 coins"), "COAL");
		check(expired.getFilled() == 1_200 && expired.getExpired() && BazaarOrderRules.kind(expired, BazaarOrderRules.State.UNKNOWN) == BazaarOrderRules.Kind.EXPIRED,
			"an expired order keeps its real fill count and reads expired");
	}

	/** Fill counts are rounded (`1.8k`), so a sell cancel removes the same-name offer whose remainder is closest to the refund. */
	private static void checkSellCancelWithRoundedFill() {
		var a = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Cheeky Tiki Shard", null, 30000.0, 4000, 1800, false);
		var b = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Cheeky Tiki Shard", null, 30000.0, 500, 0, false);
		var c = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Sneaky Tiki Shard", null, 30000.0, 2195, 0, false);
		var list = BazaarOrderRules.apply(List.of(a, b, c),
			BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 2,195x Cheeky Tiki Shard from cancelling Sell Offer!"), null, null);
		check(list.equals(List.of(b, c)), "the closest same-name sell offer is removed");
		list = BazaarOrderRules.apply(List.of(b),
			BazaarOrderRules.parseChat("[Bazaar] Cancelled! Refunded 2,195x Cheeky Tiki Shard from cancelling Sell Offer!"), null, null);
		check(list.equals(List.of(b)), "a refund larger than the whole offer matches nothing");
		check(BazaarOrderRules.saysNoOrders(List.of("Manage your active Bazaar orders.", "", "You don't have any ongoing orders.")),
			"Manage Orders lore with no orders is recognised");
		check(!BazaarOrderRules.saysNoOrders(List.of("SELL Cheeky Tiki Shard", "Click to manage!")), "lore with orders is not");
	}

	private static void checkRobustOrderTracking() {
		// Partial-load protection: border glass panes alone must not look loaded without footer chrome.
		List<String> panesOnly = java.util.Collections.nCopies(20, " ");
		check(!BazaarMenus.isOrdersMenuLoaded(panesOnly, 20, 10), "border panes alone are not a loaded orders menu");
		List<String> withFooter = new java.util.ArrayList<>(panesOnly);
		withFooter.add("Go Back");
		check(BazaarMenus.isOrdersMenuLoaded(withFooter, 21, 10), "orders menu with Go Back footer is loaded");
		check(!BazaarMenus.isOrdersMenuLoaded(List.of("Go Back"), 1, 10), "too few loaded slots is still not loaded");

		// Shared product-id resolution: NBT id, enchanted books, shards, and display-name fallback.
		var shards = Map.of("Sneaky Tiki", "SHARD_SNEAKY_TIKI");
		var fallback = Map.of("Booster Cookie", "BOOSTER_COOKIE");
		check("ENCHANTED_DIAMOND".equals(BazaarMenus.resolveProductId("ENCHANTED_DIAMOND", false, "Enchanted Diamond", shards, fallback)), "nbt api id wins");
		check("ENCHANTMENT_SHARPNESS_7".equals(BazaarMenus.resolveProductId("ENCHANTED_BOOK", true, "Sharpness VII", shards, fallback)), "book id resolves from name");
		check("SHARD_SNEAKY_TIKI".equals(BazaarMenus.resolveProductId(null, false, "SELL Sneaky Tiki Shard", shards, fallback)), "shard id resolves from name");
		check("BOOSTER_COOKIE".equals(BazaarMenus.resolveProductId(null, false, "BUY Booster Cookie", shards, fallback)), "fallback map resolves unknown chat/menu item");
		var bookOrder = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Sharpness VII", "ENCHANTED_BOOK", 1000.0, 1, 0, false);
		check("ENCHANTMENT_SHARPNESS_7".equals(BazaarOrderRules.withResolvedId(bookOrder, shards, fallback).getProductId()), "withResolvedId fixes bare ENCHANTED_BOOK");

		// Claimed matches by unit price so a partial claim does not delete another order of the same item.
		var big = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Cheeky Tiki Shard", "SHARD_CHEEKY_TIKI", 55000.0, 2240, 0, false);
		var small = new BazaarOrderRules.Order(BazaarOrderRules.Side.SELL, "Cheeky Tiki Shard", "SHARD_CHEEKY_TIKI", 54000.0, 158, 0, false);
		var afterPartial = BazaarOrderRules.apply(List.of(big, small),
			BazaarOrderRules.parseChat("[Bazaar] Claimed 8,690,000 coins from selling 158x Cheeky Tiki Shard at 55,000 each!"), null, null);
		check(afterPartial.size() == 2 && afterPartial.get(0).getFilled() == 158 && afterPartial.get(1).equals(small),
			"partial claim at 55k updates the 55k order instead of deleting the 158x order at 54k");

		// Flipped replaces the buy order with an approximate sell offer keeping productId.
		var buy = new BazaarOrderRules.Order(BazaarOrderRules.Side.BUY, "Enchanted Diamond", "ENCHANTED_DIAMOND", 160.0, 64, 64, false);
		var afterFlip = BazaarOrderRules.apply(List.of(buy),
			BazaarOrderRules.parseChat("[Bazaar] Order Flipped! 64x Enchanted Diamond for 640 coins of total expected profit."), null, null);
		check(afterFlip.size() == 1 && afterFlip.get(0).getSide() == BazaarOrderRules.Side.SELL
			&& "ENCHANTED_DIAMOND".equals(afterFlip.get(0).getProductId())
			&& Math.abs(afterFlip.get(0).getUnitPrice() - 170.0) < 1e-6 && afterFlip.get(0).getApprox(),
			"flipped buy order becomes an approximate sell offer");

		// Duplicate state keys disambiguate identical orders.
		check(BazaarOrderRules.stateKey(buy, 0).equals(BazaarOrderRules.key(buy)), "first occurrence uses base key");
		check(!BazaarOrderRules.stateKey(buy, 1).equals(BazaarOrderRules.key(buy)), "second occurrence has distinct state key");

		// Product-page Manage Orders ("don't have any ... for this item") must not clear orders of other products.
		check(!BazaarOrderRules.saysNoOrders(List.of("You don't have any ongoing orders for this item.")),
			"product-page no-orders lore must not clear all orders");

		// Confirm Sell Offer price overrides post-tax chat total so sell offers are exact, not ~1.125% too low.
		check(BazaarOrderRules.confirmSide("Confirm Sell Offer") == BazaarOrderRules.Side.SELL, "confirm sell side");
		check(BazaarOrderRules.confirmSide("Confirm Buy Order") == BazaarOrderRules.Side.BUY, "confirm buy side");
		check(BazaarOrderRules.confirmSide("Co-op Bazaar Orders") == null, "orders menu is not confirm screen");
		Double confirmPrice = BazaarOrderRules.parseConfirmPrice(List.of("Selling: 1,570x Sneaky Tiki Shard", "Price per unit: 41,652.8 coins", "Click to submit!"));
		check(confirmPrice != null && Math.abs(confirmPrice - 41652.8) < 1e-9, "confirm price parses exact unit price");
		var setupWithConfirm = BazaarOrderRules.apply(List.of(),
			BazaarOrderRules.parseChat("[Bazaar] Sell Offer Setup! 1,570x Sneaky Tiki Shard for 64,659,203 coins."),
			"SHARD_SNEAKY_TIKI", "Sneaky Tiki Shard", BazaarOrderRules.Side.SELL, confirmPrice);
		check(setupWithConfirm.size() == 1 && !setupWithConfirm.get(0).getApprox()
			&& Math.abs(setupWithConfirm.get(0).getUnitPrice() - 41652.8) < 1e-9,
			"sell offer setup uses exact confirm price instead of post-tax chat total");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("BazaarOrderChecks: " + message);
	}
}
