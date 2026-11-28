package geiler.addons.client.dungeon.helpers;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Water Board recovery and water path preview (behavior after Skyblocker's waterboard solver). */
public final class DungeonWaterBoardRecoveryChecks {
	private DungeonWaterBoardRecoveryChecks() { }

	private static DungeonWaterBoardCatalog.Click click(String lever, double seconds) {
		return new DungeonWaterBoardCatalog.Click(lever, seconds);
	}

	public static void run() {
		var route = List.of(click("gold_block", 0.0), click("water", 0.0), click("coal_block", 2.5), click("gold_block", 4.0));
		var fresh = new DungeonWaterBoardRecovery(route, Set.of());
		check(fresh.pending().equals(route), "a fresh board keeps the catalog route");

		check(fresh.clicked("coal_block") == DungeonWaterBoardRecovery.Outcome.WRONG_NEEDS_UNDO
			&& fresh.undoLevers().equals(Set.of("coal_block"))
			&& fresh.pending().get(0).equals(click("coal_block", 0.0)),
			"a wrong lever before the water starts asks for the same lever again first");
		check(fresh.clicked("coal_block") == DungeonWaterBoardRecovery.Outcome.UNDO_DONE && fresh.undoLevers().isEmpty()
			&& fresh.pending().equals(route), "clicking it back restores the route");
		check(fresh.clicked("gold_block") == DungeonWaterBoardRecovery.Outcome.ROUTE
			&& fresh.clicked("water") == DungeonWaterBoardRecovery.Outcome.ROUTE && fresh.waterStarted()
			&& fresh.pending().equals(List.of(click("coal_block", 2.5), click("gold_block", 4.0))),
			"route clicks advance the schedule and the water lever starts the flow");
		check(fresh.clicked("emerald_block") == DungeonWaterBoardRecovery.Outcome.EXTRA && fresh.undoLevers().isEmpty(),
			"after the water starts an off-route lever is only recorded");

		var resumedDone = new DungeonWaterBoardRecovery(route, Set.of("gold_block"));
		check(resumedDone.pending().equals(List.of(click("water", 0.0), click("coal_block", 2.5), click("gold_block", 4.0))),
			"a lever already flipped whose first route click is before the water counts as done");
		var resumedWrong = new DungeonWaterBoardRecovery(route, Set.of("coal_block"));
		check(resumedWrong.undoLevers().equals(Set.of("coal_block")) && resumedWrong.pending().get(0).equals(click("coal_block", 0.0)),
			"a lever already flipped that the route does not flip first must be flipped back");

		flow();
	}

	private static void flow() {
		// Empty board: the water falls straight to the bottom row, then spreads up to 7 blocks both ways.
		var open = DungeonWaterBoardFlow.path((x, y) -> true);
		check(open.get(0).equals(new DungeonWaterBoardFlow.Segment(15, 83, 15, 81))
			&& open.get(1).equals(new DungeonWaterBoardFlow.Segment(15, 81, 15, 58))
			&& open.contains(new DungeonWaterBoardFlow.Segment(15, 58, 22, 58))
			&& open.contains(new DungeonWaterBoardFlow.Segment(15, 58, 8, 58)),
			"open water falls, then spreads seven blocks each way on the floor");

		// A floor at y=70 with one hole at x=17: the water picks the nearer hole and falls through it.
		Set<Long> walls = new HashSet<>();
		for (int x = 6; x <= 24; x++) if (x != 17) walls.add(key(x, 70));
		var holed = DungeonWaterBoardFlow.path((x, y) -> !walls.contains(key(x, y)));
		check(holed.get(1).equals(new DungeonWaterBoardFlow.Segment(15, 81, 15, 71))
			&& holed.get(2).equals(new DungeonWaterBoardFlow.Segment(15, 71, 17, 71))
			&& holed.get(3).equals(new DungeonWaterBoardFlow.Segment(17, 71, 17, 58)),
			"water flows only toward a hole within five blocks and drops through it");

		check(DungeonWaterBoardFlow.path((x, y) -> y != 80).size() == 1,
			"a closed row under the entrance stops the water at the entrance");
		check(DungeonWaterBoardFlow.path((x, y) -> true).size() <= DungeonWaterBoardFlow.MAX_SEGMENTS,
			"the path is bounded");
	}

	private static long key(int x, int y) {
		return ((long) x << 32) ^ (y & 0xffffffffL);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("DungeonWaterBoardRecoveryChecks: " + message);
	}
}
