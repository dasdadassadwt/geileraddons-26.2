package geiler.addons.client.diana;

import java.util.List;

/** Offline checks for the warp advice, the route pick and learned travel time. */
public final class DianaRouteChecks {
	private DianaRouteChecks() {
	}

	public static void run() {
		warps();
		route();
		travel();
		chains();
	}

	private static void chains() {
		require(ChainSteps.parse("You dug out a Griffin Burrow! (2/4)")[0] == 2 && ChainSteps.parse("You finished the Griffin burrow chain! (4/4)")[1] == 4,
			"the step and total come from the dig message");
		require(ChainSteps.parse("You dug out a Minos Hunter!") == null, "a mob dig has no step");
		ChainSteps c = new ChainSteps();
		c.onDig(1, 4, 0, 70, 0, 0);
		c.onArrow(0.5, 70.5, 0.5, List.of(new int[] {90, 72, 40}), 1_000);
		int[] s = c.stepAt(95, 72, 40);
		require(s != null && s[0] == 2 && s[1] == 4, "an arrow from a dig is the chain's next step, also near it");
		c.onDig(2, 4, 90, 72, 40, 20_000);
		require(c.stepAt(90, 72, 40) == null, "a dug step is gone");
		c.onSpadeGuess(200, 70, 0);
		s = c.stepAt(200, 70, 0);
		require(s != null && s[0] == 3, "the spade after a dig points at the next step");
		c.onDig(4, 4, 0, 70, 0, 30_000);
		c.onSpadeGuess(300, 70, 0);
		require(c.stepAt(300, 70, 0) == null, "after a chain's last burrow the spade starts a new chain");
		ChainSteps late = new ChainSteps();
		late.onDig(1, 4, 0, 70, 0, 0);
		late.onArrow(0.5, 70.5, 0.5, List.of(new int[] {90, 72, 40}), 6_000);
		require(late.stepAt(90, 72, 40) == null, "an arrow more than 5 s after the dig is not its");
	}

	private static void warps() {
		List<DianaWarps.Warp> all = DianaWarps.ALL;
		require(all.get(0).getCommand().equals("hub") && all.stream().anyMatch(w -> w.getCommand().equals("crypt") && w.getExtraBlocks() == 10),
			"hub first; crypt carries 10 extra blocks");
		// Target near the Wizard warp (44.5, 93.5), player far west.
		DianaWarps.Warp w = DianaWarps.best(-200, 0, 50, 90, all, 60, null);
		require(w != null && w.getCommand().equals("wizard"), "the warp nearest the target wins");
		require(DianaWarps.best(40, 80, 50, 90, all, 60, null) == null, "no warp when you are close already");
		require(DianaWarps.best(-10, 90, 50, 90, all, 60, null) == null, "no warp when it saves less than Don't Warp Within");
		require(DianaWarps.best(-200, 0, 50, 90, List.of(all.get(0)), 60, null).getCommand().equals("hub"), "only enabled warps are used");
		TravelTime time = new TravelTime();
		DianaWarps.Warp timed = DianaWarps.best(-200, 0, 50, 90, all, 60, time);
		require(timed != null && timed.getCommand().equals("wizard"), "by travel time the nearest warp still wins, not the cheap hub");
		require(DianaWarps.best(-20, 90, 50, 90, all, 60, time) == null, "by travel time flying wins when it is faster");
		require(DianaWarps.best(0, 100, 50, 90, all, 40, time) == null, "a warp that costs more than flying is not taken");
		TravelTime slow = new TravelTime();
		for (int i = 0; i < 70; i++) slow.onTrip(100, 3_260);
		require(DianaWarps.best(100, -80, 100, -200, all, 60, slow) == null, "a slow flyer also flies the leg after landing");
		List<double[]> near = List.of(new double[] {30, 40});
		require(DianaWarps.anyWithin(0, 0, near, 60), "a waypoint 50 blocks away is within 60");
		require(!DianaWarps.anyWithin(0, 0, near, 40) && !DianaWarps.anyWithin(0, 0, List.of(), 60), "farther or no waypoints are not");
	}

	private static void route() {
		double[][] stops = {{100, 0}, {20, 0}, {25, 5}};
		require(DianaRoute.first(0, 0, stops, new boolean[3], new double[3]) == 1, "the nearest stop within 130 blocks is first");
		double[][] far = {{150, 0}, {-160, 0}, {-170, 10}, {-180, 0}};
		int pick = DianaRoute.first(0, 0, far, new boolean[4], new double[4]);
		require(pick == 1, "far away, the group of three beats the slightly nearer single one, got " + pick);
		double[][] end = {{40, 0}, {60, 0}};
		require(DianaRoute.first(0, 0, end, new boolean[] {true, false}, new double[2]) == 1,
			"a chain end goes last when that costs at most 30 blocks more");
		double[][] endFar = {{40, 0}, {120, 0}};
		require(DianaRoute.first(0, 0, endFar, new boolean[] {true, false}, new double[2]) == 0,
			"a chain end stays first when going around costs more");
	}

	private static void travel() {
		TravelTime t = new TravelTime();
		require(t.getScale() == 1.0, "nothing is learned before the first trip");
		for (int i = 0; i < 70; i++) t.onTrip(100, 3_260);
		require(Math.abs(t.getScale() - 2.0) <= 0.021, "trips taking twice the default teach a scale of 2, got " + t.getScale());
		double scale = t.getScale();
		t.onTrip(20, 60_000);
		t.onTrip(100, 25_000);
		require(t.getScale() == scale, "short trips and trips over 20 s teach nothing");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
