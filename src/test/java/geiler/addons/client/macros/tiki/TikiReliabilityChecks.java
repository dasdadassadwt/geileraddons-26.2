package geiler.addons.client.macros.tiki;

import java.util.List;

import geiler.addons.client.macros.failsafe.ExpectedMove;
import geiler.addons.client.macros.failsafe.FailsafeConfig;
import geiler.addons.client.macros.failsafe.FailsafeTracker;
import geiler.addons.client.tiki.TikiSolver;
import geiler.addons.client.tiki.TikiTargetRules;

/** Predicted clicks, Black Hole throws and teleports, and what happens when the server disagrees. */
public final class TikiReliabilityChecks {
	private TikiReliabilityChecks() { }

	public static void run() {
		checkClickPrediction();
		checkSkullPace();
		checkBlackHoleHold();
		checkOwnBlackHole();
		checkLostTeleport();
		checkGuards();
		checkMana();
		checkStaleLive();
		checkUnusableRoutes();
		checkBreaks();
	}

	private static void checkClickPrediction() {
		TikiSolver.Rule rule = TikiSolver.Rule.OBSERVED;
		int[] start = {0, 4, 8};
		int[] one = TikiSolver.applyMove(start, 0, 1, rule);
		int[] two = TikiSolver.applyMove(one, 0, 1, rule);
		TikiClickPredictor p = new TikiClickPredictor();
		require(p.observe(start, 0L, 600L) == TikiClickPredictor.Result.SAME, "first read is the base");
		p.clicked(0, 1, rule, 100L);
		p.clicked(0, 1, rule, 200L);
		require(java.util.Arrays.equals(p.predicted(), two) && p.getPending() == 2, "plans from the state after both clicks");
		require(p.observe(start, 300L, 600L) == TikiClickPredictor.Result.SAME && p.getPending() == 2, "an old read changes nothing");
		require(p.observe(one, 350L, 600L) == TikiClickPredictor.Result.ADVANCED && p.getPending() == 1, "first click confirmed");
		require(p.observe(one, 700L, 600L) == TikiClickPredictor.Result.SAME, "second click still inside its window");
		require(p.observe(one, 900L, 600L) == TikiClickPredictor.Result.LOST && p.getPending() == 0
			&& java.util.Arrays.equals(p.predicted(), one), "a lost click is planned again from the real state");

		p.clicked(0, 1, rule, 1_000L);
		int[] other = {2, 2, 14};
		for (int i = 1; i < TikiClickPredictor.SETTLE_READS; i++) {
			require(p.observe(other, 1_000L + i * 50L, 600L) == TikiClickPredictor.Result.SAME, "half an update is not a mispredict");
		}
		require(p.observe(other, 1_300L, 600L) == TikiClickPredictor.Result.DIVERGED
			&& java.util.Arrays.equals(p.predicted(), other), "a settled foreign state restarts");
		require(TikiClickPredictor.confirmWindowMs(0.0) == 600L && TikiClickPredictor.confirmWindowMs(300.0) == 1_000L
			&& TikiClickPredictor.confirmWindowMs(5_000.0) == 2_500L, "window follows the ping");

		require(TikiPuzzleExecutor.skullsGoneMeansAwake(1_000L, 1_500L), "gone right after our click is our wake");
		require(!TikiPuzzleExecutor.skullsGoneMeansAwake(0L, 9_000L) && !TikiPuzzleExecutor.skullsGoneMeansAwake(1_000L, 9_000L),
			"gone without a recent click is someone else's");
	}

	/** The server took no click sent within 447 ms of the last one it took, and every one from 547 ms on. */
	private static void checkSkullPace() {
		require(TikiPuzzleExecutor.skullClickGapMs(0.0) == 550L && TikiPuzzleExecutor.skullClickGapMs(1.0) == 580L, "skull click pace");
	}

	private static void checkBlackHoleHold() {
		require(!TikiCombatExecutor.holdDone(0L, 9_000L), "not down: nothing to let go of");
		require(!TikiCombatExecutor.holdDone(300L, 300L) && TikiCombatExecutor.holdDone(450L, 450L), "no refusal for 450 ms: it is out");
		require(!TikiCombatExecutor.holdDone(2_000L, 100L), "refused a moment ago: keep holding");
		require(TikiCombatExecutor.holdDone(2_500L, 100L), "never holds for ever");
	}

	private static void checkOwnBlackHole() {
		TikiOwnBlackHole own = new TikiOwnBlackHole();
		require(!own.isNear(0, 0, 0, 0L) && !own.refused(0L), "nothing thrown");
		own.thrown(100, 100, 100, 1_000L);
		own.thrown(0, 100, 0, 50_000L);
		require(own.isNear(3, 100, 0, 50_100L) && !own.isNear(100, 100, 100, 50_100L), "a throw moves the hole");
		require(own.refused(50_400L) && !own.isNear(3, 100, 0, 50_400L) && own.isNear(100, 100, 100, 50_400L),
			"a refused throw leaves it at the old Tiki");
		require(!own.refused(50_500L), "an unrelated cooldown line does not take back an old throw");
		own.thrown(0, 100, 0, 60_000L);
		own.thrown(0, 100, 0, 60_100L);
		require(own.refused(60_300L) && own.isNear(0, 100, 0, 60_300L), "a second right-click refused keeps the first");
		require(!own.isNear(0, 100, 0, 60_000L + TikiOwnBlackHole.LIFETIME_MS + 1L), "it runs out");
		require(TikiTargetRules.isBlackHoleRefusal("You can't move your Black Hole yet!")
			&& !TikiTargetRules.isBlackHoleRefusal("You caught x2 Sneaky Tiki Shards!"), "refusal line");
	}

	/** One lost AOTV click used to compare the next Etherwarp landing with the lost hop and stop the macro. */
	private static void checkLostTeleport() {
		FailsafeConfig cfg = new FailsafeConfig();
		ExpectedMove hop = new ExpectedMove("AOTV", 0, 100, 0, 12, 100, 0, 1, 0, 0);
		ExpectedMove ether = new ExpectedMove("EW", 0, 100, 0, 0, 100, 40, 0, 0, 1);
		List<ExpectedMove> queue = List.of(hop, ether);
		require(FailsafeTracker.matchingMove(0, 100, 0, 12, 100, 0, queue, cfg) == 0, "the hop landed");
		require(FailsafeTracker.matchingMove(0, 100, 0, 0, 100, 40, queue, cfg) == 1, "the hop was lost, the Etherwarp landed");
		require(FailsafeTracker.matchingMove(0, 100, 0, -60, 100, -60, queue, cfg) == -1, "a foreign teleport fits neither");

		// 2026-12-22: a hop flown half a second after a rescue click was compared with the rescue and stopped the macro.
		ExpectedMove rescue = new ExpectedMove("RESCUE", 0, 103, 0, 0, 115, 0, 0, 1, 0);
		ExpectedMove next = new ExpectedMove("AOTV", 0, 114, 0, 12, 114, 0, 1, 0, 0);
		require(FailsafeTracker.landedMove(0, 114, 0, 12, 114, 0, List.of(rescue, next), cfg) == next, "the landing is the hop's");
		require(FailsafeTracker.landedMove(0, 103, 0, 0, 115, 0, List.of(rescue, next), cfg) == rescue, "a late rescue is still its own");
		require(FailsafeTracker.landedMove(0, 114, 0, -60, 100, -60, List.of(rescue, next), cfg) == next
			&& FailsafeTracker.landedMove(0, 0, 0, 1, 1, 1, List.of(), cfg) == null, "a foreign teleport still fails against the newest");
		require(TikiRecoveryRules.landingWaitMs(0.0) == 200L && TikiRecoveryRules.landingWaitMs(100.0) == 250L
			&& TikiRecoveryRules.landingWaitMs(5_000.0) == 700L, "waits a round trip for the last click to land");
	}

	private static void checkGuards() {
		require(TikiGuardRules.noCatchAction(179_000L, false, true) == TikiGuardRules.NoCatchAction.NONE, "still patient");
		require(TikiGuardRules.noCatchAction(180_000L, false, true) == TikiGuardRules.NoCatchAction.HOP, "first time another lobby");
		require(TikiGuardRules.noCatchAction(180_000L, true, true) == TikiGuardRules.NoCatchAction.STOP
			&& TikiGuardRules.noCatchAction(180_000L, false, false) == TikiGuardRules.NoCatchAction.STOP, "then stop");
		require(TikiGuardRules.missingItem(true, true, true) == null
			&& "Pocket Black Hole".equals(TikiGuardRules.missingItem(true, false, true)), "names the missing item");
		require(TikiGuardRules.serverElapsedMs(4_000L, 2L) == 100L && TikiGuardRules.serverElapsedMs(3_000L, 80L) == 3_000L,
			"a lagging server does not count as an invincible Tiki");
		require(TikiGuardRules.isWarpRefusal("Couldn't warp you! Try again later.")
			&& !TikiGuardRules.isWarpRefusal("Warping..."), "warp refusal");
		require(TikiGuardRules.etherAimTicks(true, 170.0) == 18 && TikiGuardRules.etherAimTicks(false, 0.0) == 14
			&& TikiGuardRules.etherAimTicks(false, 180.0) == 26, "a big turn gets more time");
	}

	private static void checkMana() {
		TikiManaGauge gauge = new TikiManaGauge();
		require(gauge.need(4) == 100, "starts low");
		gauge.observe(1_000, 0);
		for (int i = 1; i <= 20; i++) gauge.observe(1_000 - i * 45, i);
		require(gauge.need(4) >= 178 && gauge.need(4) <= 180, "learns 45 a hop: " + gauge.need(4));
		require(TikiGuardRules.waitForMana(100, 1_000, 180, 0L) && !TikiGuardRules.waitForMana(200, 1_000, 180, 0L), "waits only when short");
		require(!TikiGuardRules.waitForMana(100, 1_000, 180, 8_000L), "never waits for ever");
		require(!TikiGuardRules.waitForMana(95, 100, 400, 0L), "a pool too small for the flight goes when full");
	}

	private static void checkStaleLive() {
		geiler.addons.client.tiki.TikiLobbyState lobby = new geiler.addons.client.tiki.TikiLobbyState();
		lobby.reset(List.of(new int[] {1, 1, 1}, new int[] {2, 2, 2}));
		lobby.observe(1, 1, 1, true, 1_000L);
		lobby.observe(2, 2, 2, true, 1_000L);
		lobby.observe(2, 2, 2, true, 100_000L);
		lobby.expire(125_000L, 0L);
		require(lobby.liveSpots().size() == 1 && lobby.liveSpots().get(0)[0] == 2, "a live Tiki not seen for 2 minutes is checked again");
		require(lobby.neverSeenSpots().isEmpty(), "and does not hold back a lobby hop");
	}

	private static void checkBreaks() {
		TikiSessionBreaks breaks = new TikiSessionBreaks(() -> 0.5);
		TikiSessionBreaks.Plan off = new TikiSessionBreaks.Plan(false, 10, 20, 2, 4);
		TikiSessionBreaks.Plan on = new TikiSessionBreaks.Plan(true, 10, 20, 2, 4);
		long minute = 60_000L;
		require(!breaks.tick(off, 1L, true) && !breaks.tick(off, 500 * minute, true), "off never pauses");
		require(!breaks.tick(on, minute, true) && !breaks.tick(on, 15 * minute, true), "not before 15 minutes of hunting");
		require(!breaks.tick(on, 17 * minute, false), "never in the middle of something");
		require(breaks.tick(on, 18 * minute, true) && breaks.remainingMs(18 * minute) == 3 * minute, "then for 3 minutes");
		require(breaks.tick(on, 20 * minute, false), "a break goes on");
		require(!breaks.tick(on, 21 * minute, true) && !breaks.tick(on, 35 * minute, true) && breaks.tick(on, 36 * minute, true),
			"the next one is counted from the end");
		require(!TikiSessionBreaks.limitReached(Long.MAX_VALUE, 0) && !TikiSessionBreaks.limitReached(59 * minute, 60)
			&& TikiSessionBreaks.limitReached(60 * minute, 60), "session limit, 0 is none");
		require(TikiLobbyHopperRules.pauseTailMs(0.5, 1.0) == 0L && TikiLobbyHopperRules.pauseTailMs(0.05, 1.0) == 8_000L,
			"only some hops wait longer");
	}

	private static void checkUnusableRoutes() {
		TikiTransitGraph g = new TikiTransitGraph("unusable");
		TikiTransitGraph.Node a = g.addOrMergeNode(0, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {0, 99, 0}, 2.5);
		TikiTransitGraph.Node b = g.addOrMergeNode(40, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {40, 99, 0}, 2.5);
		TikiTransitGraph.Node t = g.addOrMergeNode(20, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {20, 99, 0}, 2.5);
		TikiTransitGraph.Node far = g.addOrMergeNode(20, 100, 60, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		TikiTransitGraph.Node near = g.addOrMergeNode(20, 100, 8, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		require("through_tiki".equals(reason(g, a, b, edge(g, a, t, 1.0), edge(g, t, b, 1.0))), "a stop at another Tiki");
		require("detour".equals(reason(g, a, b, edge(g, a, far, 1.0), edge(g, far, b, 1.0))), "more than twice the way");
		TikiTransitGraph.Edge blink = g.addOrUpdateEdge(a.getId(), near.getId(), TikiTransitGraph.EdgeKind.WALK, 0.4, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		require("walk_time".equals(reason(g, a, b, blink, edge(g, near, b, 1.0))), "22 blocks walked in 0.4 s");
		require(reason(g, a, b, edge(g, a, near, 1.0), edge(g, near, b, 1.0)) == null, "a small bend is fine");
	}

	private static TikiTransitGraph.Edge edge(TikiTransitGraph g, TikiTransitGraph.Node from, TikiTransitGraph.Node to, double seconds) {
		return g.addOrUpdateEdge(from.getId(), to.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, seconds, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
	}

	private static String reason(TikiTransitGraph g, TikiTransitGraph.Node from, TikiTransitGraph.Node to, TikiTransitGraph.Edge... edges) {
		return TikiPairRoutesLogic.unusableReason(g, List.of(edges), from.getId(), to.getId());
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
