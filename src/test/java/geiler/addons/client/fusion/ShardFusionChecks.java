package geiler.addons.client.fusion;

import geiler.addons.client.hunting.BookLevel;
import geiler.addons.client.hunting.ShardBook;
import geiler.addons.client.hunting.ShardPrice;
import geiler.addons.client.hunting.ShardPriceParsing;

import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Offline checks for Shard Fusion: catalog data, route ranking in all four price modes, book depth, rate, Crocodile X,
 * input filter, batch scaling, the bulk optimizer, grouping and the deep price parse. Numbers are worked out by hand
 * from the fixture below.
 */
public final class ShardFusionChecks {
	private ShardFusionChecks() {
	}

	// Alpha(1) Beta(1) Gamma(1) Delta(2, reptile) Echo(1) Foxtrot(1, never priced).
	// Gamma <- Alpha + Beta (yield 1); Echo <- Gamma + Alpha (yield 2); Echo <- Delta + Beta (yield 1); Gamma <- Foxtrot + Alpha.
	private static final String CATALOG = "{\"shards\":[[\"SHARD_A\",\"Alpha\",1,0],[\"SHARD_B\",\"Beta\",1,0],[\"SHARD_C\",\"Gamma\",1,0],"
		+ "[\"SHARD_D\",\"Delta\",2,1],[\"SHARD_E\",\"Echo\",1,0],[\"SHARD_F\",\"Foxtrot\",1,0]],"
		+ "\"recipes\":[[2,1,0,1,5,0],[4,2,2,0],[4,1,3,1]]}";

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		FusionCatalog catalog = FusionCatalog.parse(new StringReader(CATALOG));
		checkCatalog(catalog);
		checkModes(catalog);
		checkDepthAndRate(catalog);
		checkCrocodile(catalog);
		checkInputFilter(catalog);
		checkBatch(catalog);
		checkOptimizer(catalog);
		checkGrouping(catalog);
		checkRouteText();
		checkPriceParsing();
		checkBundledData();
		System.out.println("Shard Fusion checks passed");
	}

	private static Map<String, ShardPrice> market() {
		Map<String, ShardPrice> m = new HashMap<>();
		m.put("SHARD_A", price(List.of(level(1, 10), level(10, 30)), List.of(level(5, 8)), 1680, 1680));
		m.put("SHARD_B", price(List.of(level(10, 25)), List.of(level(5, 15)), 16800, 16800));
		m.put("SHARD_C", price(List.of(level(10, 80)), List.of(level(10, 60)), 16800, 3360));
		m.put("SHARD_D", price(List.of(level(10, 5)), List.of(level(5, 4)), 16800, 16800));
		m.put("SHARD_E", price(List.of(level(10, 400)), List.of(level(1, 200), level(5, 100)), 16800, 16800));
		return m;
	}

	private static ShardPrice price(List<BookLevel> offers, List<BookLevel> orders, long buyWeek, long sellWeek) {
		double instant = orders.isEmpty() ? 0 : orders.get(0).getPrice();
		double offer = offers.isEmpty() ? 0 : offers.get(0).getPrice();
		return new ShardPrice(instant, offer, new ShardBook(offers, orders, buyWeek, sellWeek));
	}

	private static BookLevel level(long amount, double price) {
		return new BookLevel(amount, price);
	}

	private static Rankings rank(FusionCatalog catalog, FusionMode mode, double tax, String input, boolean croc) {
		return FusionRanker.rank(catalog, market(), mode, tax, 10, input, croc);
	}

	private static Opportunity find(List<Opportunity> list, String output, int steps) {
		for (Opportunity o : list) if (o.getOutput().equals(output) && o.getSteps() == steps) return o;
		return null;
	}

	private static void checkCatalog(FusionCatalog catalog) {
		eq(6, catalog.getShardCount(), "fixture shards");
		eq(4, catalog.getRecipeCount(), "pairs in a group are split");
		eq(5, catalog.getRecipeFirst()[1], "second pair of the first group");
		eq(true, catalog.recipeReptile(3), "a reptile input makes a reptile recipe");
		eq(2, catalog.index("Gamma"), "name lookup");
	}

	private static void checkModes(FusionCatalog catalog) {
		close(25, find(rank(catalog, FusionMode.BUY_SELL, 0, "", false).getByProfit(), "Gamma", 1).getProfit(), "insta buy 10+25, insta sell 60");
		close(45, find(rank(catalog, FusionMode.BUY_OFFER, 0, "", false).getByProfit(), "Gamma", 1).getProfit(), "insta buy 35, sell offer 80");
		close(37, find(rank(catalog, FusionMode.ORDER_SELL, 0, "", false).getByProfit(), "Gamma", 1).getProfit(), "buy orders 8+15, insta sell 60");
		close(57, find(rank(catalog, FusionMode.ORDER_OFFER, 0, "", false).getByProfit(), "Gamma", 1).getProfit(), "buy orders 23, sell offer 80");
		close(24.25, find(rank(catalog, FusionMode.BUY_SELL, 1.25, "", false).getByProfit(), "Gamma", 1).getProfit(), "tax comes off the sale");
		eq(FusionMode.BUY_SELL, FusionMode.of("nonsense"), "unknown mode label falls back");
	}

	private static void checkDepthAndRate(FusionCatalog catalog) {
		Rankings r = rank(catalog, FusionMode.BUY_SELL, 0, "", false);
		Opportunity gamma = find(r.getByProfit(), "Gamma", 1);
		close(10, gamma.getBatchesPerHour(), "rate is the slowest input (Alpha 1680/week)");
		close(250, gamma.getProfitPerHour(), "profit per hour");
		eq(List.of(new Ingredient("Alpha", 1), new Ingredient("Beta", 1)), gamma.getMaterials(), "materials");
		close(210, find(r.getByProfit(), "Echo", 1).getProfit(), "bought Gamma 80 + Alpha 10, sold 2 into 200+100");
		Opportunity two = find(r.getByProfit(), "Echo", 2);
		close(235, two.getProfit(), "Alpha twice is priced at combined depth 10+30, not 10+10");
		eq(List.of(new Ingredient("Alpha", 2), new Ingredient("Beta", 1)), two.getMaterials(), "merged shopping list");
		eq(2, two.getRoute().size(), "two fusion steps");
		eq("Gamma", two.getRoute().get(0).getOutput().getName(), "intermediate first");
		for (Opportunity o : r.getByProfit()) {
			for (Ingredient i : o.getMaterials()) eq(false, i.getName().equals("Foxtrot"), "unpriced shard never bought");
		}
		Opportunity percent = find(r.getByPercent(), "Echo", 1);
		eq("Delta", percent.getRoute().get(0).getFirst().getName(), "best percent uses the cheap Delta recipe");
		close(165, percent.getProfit(), "Delta x2 (10) + Beta (25) into 200");
	}

	private static void checkCrocodile(FusionCatalog catalog) {
		Opportunity o = find(rank(catalog, FusionMode.BUY_SELL, 0, "", true).getByPercent(), "Echo", 1);
		close(220, o.getRevenue(), "bonus stack valued at (300-200)/5");
		close(1.2, o.getExpectedOutput(), "reptile recipe yields 6/5");
		eq(true, o.getBoostedOutput(), "boosted flag");
		eq(30, FusionYield.expected(5, true), "yield in fifths");
	}

	private static void checkInputFilter(FusionCatalog catalog) {
		eq(Set.of("Alpha"), FusionRanker.inputNames(catalog, "alpha shard"), "exact name, trailing shard ignored");
		eq(Set.of("Alpha", "Beta", "Gamma", "Delta"), FusionRanker.inputNames(catalog, "a"), "part of a name");
		eq(null, FusionRanker.inputNames(catalog, "zzz"), "no match");
		eq(0, rank(catalog, FusionMode.BUY_SELL, 0, "zzz", false).getByProfit().size(), "no match, no routes");
		Rankings delta = rank(catalog, FusionMode.BUY_SELL, 0, "Delta", false);
		eq(1, delta.getByProfit().size(), "only routes using Delta");
		close(165, delta.getByProfit().get(0).getProfit(), "Delta route kept though not the most profitable");
	}

	private static void checkBatch(FusionCatalog catalog) {
		Opportunity two = find(rank(catalog, FusionMode.BUY_SELL, 0, "", false).getByProfit(), "Echo", 2);
		FusionBatch batch = FusionBatch.plan(two, 3, false, catalog);
		eq(4, batch.getOutput(), "2 batches of 2");
		eq(4L, batch.getActions(), "2 + 2 actions");
		eq(List.of(new Ingredient("Alpha", 4), new Ingredient("Beta", 2)), batch.getMaterials(), "intermediates are made, not bought");
		close(4.0, batch.getExpectedOutput(), "expected output");
		boolean threw = false;
		try {
			FusionBatch.plan(two, 0, false, catalog);
		} catch (IllegalArgumentException expected) {
			threw = true;
		}
		eq(true, threw, "target 0 rejected");
	}

	private static void checkOptimizer(FusionCatalog catalog) {
		Opportunity one = find(rank(catalog, FusionMode.BUY_SELL, 0, "", false).getByProfit(), "Echo", 1);
		FusionBulkOptimizer.Result r = FusionBulkOptimizer.optimize(catalog, one, 2, market(), FusionMode.BUY_SELL, Set.of(), false);
		close(90, r.getOriginalCost(), "plain list: Gamma 80 + Alpha 10");
		close(65, r.getPurchaseCost(), "fusing Gamma from Alpha + Beta is cheaper");
		eq(List.of(new Ingredient("Alpha", 2), new Ingredient("Beta", 1)), r.getBatch().getMaterials(), "optimized list");
		eq(2, r.getBatch().getSteps().size(), "Gamma step added before Echo");
		FusionBulkOptimizer.Result kept = FusionBulkOptimizer.optimize(catalog, one, 2, market(), FusionMode.BUY_SELL, Set.of("Gamma"), false);
		close(90, kept.getPurchaseCost(), "a filtered input stays a purchase");
	}

	private static void checkGrouping(FusionCatalog catalog) {
		Rankings r = rank(catalog, FusionMode.BUY_SELL, 0, "", false);
		List<FusionGroup> groups = FusionRows.group(r, FusionSort.PROFIT, 0, "");
		eq("Echo", groups.get(0).getOutput(), "best output first");
		eq(2, groups.get(0).getRoutes().size(), "one row per output, its routes inside");
		eq(2, groups.get(0).getBest().getSteps(), "235 beats 210");
		eq(1, FusionRows.group(r, FusionSort.PROFIT, 1, "").get(0).getRoutes().size(), "steps filter applies inside a row");
		eq(1, FusionRows.group(r, FusionSort.PROFIT, 0, "gam").size(), "output search");
		eq(groups.size(), FusionRows.group(r, FusionSort.SALES, 0, "").size(), "every sort groups");
	}

	/** The text the clipboard and the pinned HUD share: title, cost, materials, then numbered fusion steps. */
	private static void checkRouteText() {
		FusionStep step = new FusionStep(new Ingredient("Alpha", 1), new Ingredient("Beta", 1), new Ingredient("Gamma", 1), 4);
		FusionBatch batch = new FusionBatch(4, 4L, List.of(new Ingredient("Alpha", 4), new Ingredient("Beta", 4)), List.of(step), 4.0);
		List<RouteLine> lines = FusionRows.routeText("Gamma", 4, batch, false, 1500.0);
		eq(List.of(
			new RouteLine("Gamma Shard - target 4", true),
			new RouteLine("Buy cost 1.5k", false),
			new RouteLine("Materials to buy", true),
			new RouteLine("4× Alpha Shard", false),
			new RouteLine("4× Beta Shard", false),
			new RouteLine("Fusion order", true),
			new RouteLine("1. 4× (1 Alpha + 1 Beta → 1 Gamma)", false)), lines, "route text");
		FusionBatch boosted = new FusionBatch(4, 4L, List.of(), List.of(), 4.8);
		List<RouteLine> croc = FusionRows.routeText("Gamma", 4, boosted, true, Double.POSITIVE_INFINITY);
		eq("Average output 4.80 · base output 4", croc.get(1).getText(), "boosted output line");
		eq("Estimated materials to buy", croc.get(2).getText(), "croc materials heading, no cost when unpriced");
	}

	private static void checkPriceParsing() {
		String json = "{\"success\":true,\"products\":{"
			+ "\"SHARD_X\":{\"sell_summary\":[{\"amount\":5,\"pricePerUnit\":100.0,\"orders\":1},{\"amount\":2,\"pricePerUnit\":90.0}],"
			+ "\"buy_summary\":[{\"amount\":3,\"pricePerUnit\":150.0}],\"quick_status\":{\"buyMovingWeek\":700,\"sellMovingWeek\":350}},"
			+ "\"WHEAT\":{\"sell_summary\":[],\"buy_summary\":[]}}}";
		Map<String, ShardPrice> plain = ShardPriceParsing.parse(new StringReader(json), Set.of("SHARD_X"));
		eq(null, plain.get("SHARD_X").getBook(), "normal parse keeps no book");
		close(100, plain.get("SHARD_X").getInstantSell(), "normal parse top price unchanged");
		Map<String, ShardPrice> deep = ShardPriceParsing.parse(new StringReader(json), Set.of(), true);
		eq(1, deep.size(), "deep parse reads every shard, no other product");
		ShardBook book = deep.get("SHARD_X").getBook();
		eq(2, book.getBuyOrders().size(), "all buy order levels");
		close(90, book.getBuyOrders().get(1).getPrice(), "second level");
		eq(3L, book.getSellOffers().get(0).getAmount(), "offer amount");
		eq(700L, book.getBuyMovingWeek(), "buy week volume");
		eq(350L, book.getSellMovingWeek(), "sell week volume");
		close(150, deep.get("SHARD_X").getSellOffer(), "deep top offer");
	}

	private static void checkBundledData() {
		FusionCatalog c = FusionCatalog.load();
		eq(325, c.getShardCount(), "SkyShards shard count");
		eq(131_312, c.getRecipeCount(), "SkyShards recipe pairs");
		eq("SHARD_GROVE", c.getIds()[0], "source order kept");
		eq("Grove", c.getNames()[c.getRecipeOutput()[0]], "first recipe output");
		eq(2, c.getRecipeYield()[0], "first recipe yield");
		eq("Phanpyre", c.getNames()[c.getRecipeFirst()[0]], "first recipe first input");
		eq("Bramble", c.getNames()[c.getRecipeSecond()[0]], "first recipe second input");
		int last = c.getRecipeCount() - 1;
		eq("Titanoboa", c.getNames()[c.getRecipeOutput()[last]], "last recipe output");
		eq("Starborn", c.getNames()[c.getRecipeFirst()[last]], "last recipe first input");
		eq("Wumpa", c.getNames()[c.getRecipeSecond()[last]], "last recipe second input");
		eq(true, c.reptile("Newt"), "reptile family");
	}

	private static void eq(Object expected, Object actual, String what) {
		if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(what + ": expected " + expected + " but was " + actual);
	}

	private static void close(double expected, double actual, String what) {
		if (Math.abs(expected - actual) > 1e-6) throw new AssertionError(what + ": expected " + expected + " but was " + actual);
	}
}
