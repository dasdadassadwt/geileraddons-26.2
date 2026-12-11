package geiler.addons.client.crimson;

import geiler.addons.client.mining.GlaciteGraph;
import java.util.List;

/** Offline checks for Matriarch Helper: pearl ordering, the area row and the island graph's current file format. */
public final class MatriarchRulesChecks {
	private MatriarchRulesChecks() { }

	public static void run() {
		checkArea();
		checkOrder();
		checkGraph();
	}

	private static void checkArea() {
		require(MatriarchRules.INSTANCE.inBelly("Crimson Isle\n ⏣ Belly of the Beast\n"), "belly row");
		require(!MatriarchRules.INSTANCE.inBelly(" ⏣ Stronghold\nBelly of the Beast"), "only the location row counts");
		require(MatriarchRules.INSTANCE.inBelly("Crimson Isle\n  Belly of the Beast\n"), "Hypixel's glyph marker");
	}

	private static void checkOrder() {
		MatriarchRules.Point start = new MatriarchRules.Point(0, 50, 0);
		MatriarchRules.Point high = new MatriarchRules.Point(1, 60, 0);
		MatriarchRules.Point low = new MatriarchRules.Point(20, 30, 0);
		MatriarchRules.Point middle = new MatriarchRules.Point(2, 40, 0);
		List<MatriarchRules.Point> pearls = List.of(high, low, middle);
		require(MatriarchRules.INSTANCE.byHeight(pearls).equals(List.of(low, middle, high)), "lowest first");
		require(MatriarchRules.INSTANCE.shortest(start, pearls, (a, b) -> Math.abs(a.getX() - b.getX())).equals(List.of(high, middle, low)),
			"shortest walk");
		require(MatriarchRules.INSTANCE.shortest(start, List.of(), (a, b) -> 0.0).isEmpty(), "no pearls");
	}

	private static void checkGraph() {
		GlaciteGraph graph = GlaciteGraph.parse("{\"0\":{\"Position\":\"0:1:2\",\"Neighbours\":{\"1\":5.0}},"
			+ "\"1\":{\"Position\":\"5:1:2\",\"Name\":\"§aHeavy Pearls\",\"Tags\":[\"poi\"],\"Neighbours\":{\"0\":5.0}}}");
		require(graph.size() == 2, "both nodes read");
		require(graph.named("Heavy Pearls").size() == 1, "found by plain name");
		require(graph.shortest(graph.node(0), graph.named("Heavy Pearls").get(0)).getLength() == 5.0, "edge weight");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Matriarch Helper: " + message);
	}
}
