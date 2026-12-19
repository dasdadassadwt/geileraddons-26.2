package geiler.addons.client.macros.tiki;

import geiler.addons.client.macros.rotation.RotationConfig;
import geiler.addons.client.macros.sim.EtherwarpMath;
import geiler.addons.client.tiki.TikiLobbyState;
import geiler.addons.client.tiki.TikiTargetRules;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Offline checks for the Tiki Macro pure systems: lobby spot tracking, Tiki combat/nameplate rules,
 * transit graph routing and JSON round-trip, curved AOTV spam control, separated exploration vs hunting,
 * player contention lobby-hop trigger, and macro input mutual exclusion.
 */
public final class TikiMacroChecks {
	private TikiMacroChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkTargetRules();
		checkLobbyState();
		checkTransitGraph();
		checkCurvedAotvLogic();
		checkLivePlannerAndCombatStandoff();
		checkPhysicsPathfinderAndAerialRules();
		checkLagResilienceSpamCombatAndScouting();
		checkFrontSideLandingCompositeCombatAndAirBlackHole();
		checkContention();
		checkLobbyHopRules();
		checkMutualExclusionWiring();
		checkOverhaulRules();
		checkPass2Fixes();
		checkPass3Fixes();
		checkPass4Fixes();
		checkPass5Fixes();
		checkPass6Fixes();
		checkTrainAllPairs();
		checkTikiPairRoutes();
		checkDefaultRouteDownload();
		checkTravelStyle();
		checkPairFixDetector();
		checkCommittedTarget();
		checkWp1LookWallFreecam();
		checkWp2RouteRepairExploreDeadline();
		checkWp3PlanBudgetNearbyEchoSimpleGraph();
		checkVerticalAimKeepsYaw();
		checkChainStallWatchdog();
		checkHumanParityOverhaul();
		checkV2ArchitecturalRework();
		checkV3Redesign();
		checkV4HumanizationAndPerformance();
		checkFailsafeV2SanityAndBounds();
		TikiMoveChecks.run();
	}

	/** A chosen Tiki is finished: no mid-route switch/yield, retry after recover, real-time pair cost. */
	private static void checkCommittedTarget() {
		// Old behaviour is unchanged without a commit (4-arg overload).
		require(TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(3.0, 40.0, true, false),
			"uncommitted: in-reach other Tiki still switches");
		require(TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(6.0, 40.0, false, true),
			"uncommitted: same-platform Tiki still switches");
		// Committed with edges left: never switch.
		require(!TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(3.0, 400.0, true, true, true, 6),
			"committed with 6 edges left must not switch even when in reach");
		require(!TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(3.0, 400.0, true, true, true, 2),
			"committed with 2 edges left must not switch");
		require(!TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(6.0, 40.0, false, true, true, 0),
			"committed never takes a same-platform (not in reach) Tiki");
		// Committed on the final edge (or none): switch only when the other Tiki is in skull reach.
		require(TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(3.0, 40.0, true, true, true, 1),
			"committed on the last edge may switch to an in-reach Tiki");
		require(TikiLivePlannerLogic.shouldOpportunisticallySwitchTiki(3.0, 40.0, true, true, true, 0),
			"committed with no edges left may switch to an in-reach Tiki");
		// Approach leg yields only when the committed target itself loads.
		require(!TikiLivePlannerLogic.shouldYieldCommittedApproach(true, false, true, true),
			"committed approach ignores new/direct Tikis while its target is unloaded");
		require(TikiLivePlannerLogic.shouldYieldCommittedApproach(true, true, false, false),
			"committed approach yields once its target loads");
		require(TikiLivePlannerLogic.shouldYieldCommittedApproach(false, false, true, false)
				&& TikiLivePlannerLogic.shouldYieldCommittedApproach(false, false, false, true)
				&& !TikiLivePlannerLogic.shouldYieldCommittedApproach(false, false, false, false),
			"uncommitted explore keeps the new/direct yield rule");
		// Retry the committed target until it is dead or backed off.
		require(TikiLivePlannerLogic.shouldRetryCommittedTarget(true, false, 0)
				&& TikiLivePlannerLogic.shouldRetryCommittedTarget(true, false, 1),
			"live committed target is retried after a stall");
		require(!TikiLivePlannerLogic.shouldRetryCommittedTarget(false, false, 0)
				&& !TikiLivePlannerLogic.shouldRetryCommittedTarget(true, true, 0)
				&& !TikiLivePlannerLogic.shouldRetryCommittedTarget(true, false, 2),
			"dead, cooling-down or twice-failed committed target is dropped");
		// Wiring: commit, ranking fallback and logs exist in the macro.
		try {
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String planner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLivePlanner.kt"));
			require(macro.contains("committedTarget") && macro.contains("shouldRetryCommittedTarget(")
					&& macro.contains("shouldYieldCommittedApproach(") && macro.contains("commit target=")
					&& macro.contains("commit end") && macro.contains("pickBestTarget("),
				"TikiMacro must commit to its chosen Tiki, retry it, log commits and keep the ranking fallback");
			require(planner.contains("edgesIn.sumOf { it.costSeconds }") && !planner.contains("entryCost + route.totalCost"),
				"recorded-route plans must rank by real edge time, not the pass-through penalty");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki commit wiring sources", error);
		}
	}

	/** Train-All visits every ordered Tiki pair exactly once and then ends. */
	private static void checkTrainAllPairs() {
		java.util.List<int[]> coords = new java.util.ArrayList<>();
		for (int i = 0; i < 26; i++) coords.add(new int[] {i * 17, 130 + i % 5, i * i % 97});
		int total = TikiRouteTrainerLogic.totalDirectedPairs(coords.size());
		require(total == 650, "26 Tikis make 650 directed pairs");
		java.util.Set<String> done = new java.util.HashSet<>();
		int[] at = null;
		int reposition = 0;
		for (kotlin.Pair<int[], int[]> next; (next = TikiRouteTrainerLogic.pickNextAllPairsTarget(coords, at, done)) != null; ) {
			if (at != null && !java.util.Arrays.equals(at, next.getFirst())) reposition++;
			require(!java.util.Arrays.equals(next.getFirst(), next.getSecond()), "train all never pairs a Tiki with itself");
			require(done.add(TikiRouteTrainerLogic.pairKey(next.getFirst(), next.getSecond())), "train all never repeats a pair");
			at = next.getSecond();
		}
		require(done.size() == total, "train all covers every directed pair");
		require(reposition <= coords.size(), "train all chains pairs instead of sending the player back each time");
	}

	/** The downloaded default route is only kept when the graph parses and every pair uses edges of that graph. */
	private static void checkDefaultRouteDownload() {
		TikiTransitGraph graph = new TikiTransitGraph("default");
		TikiTransitGraph.Node a = graph.addOrMergeNode(0, 64, 0, TikiTransitGraph.NodeKind.JUNCTION, null);
		TikiTransitGraph.Node b = graph.addOrMergeNode(10, 64, 0, TikiTransitGraph.NodeKind.JUNCTION, null);
		TikiTransitGraph.Edge edge = graph.addOrUpdateEdge(a.getId(), b.getId(), TikiTransitGraph.EdgeKind.WALK, 3.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		require(edge != null, "test edge added");
		String graphText = graph.toJson();
		String good = "{\"1,2,3->4,5,6\":[" + edge.getId() + "]}";
		require(TikiDefaultRouteSyncLogic.valid(graphText, good), "graph with pairs on its own edges is kept");
		require(!TikiDefaultRouteSyncLogic.valid(graphText, "{\"1,2,3->4,5,6\":[" + (edge.getId() + 99) + "]}"), "pair with an unknown edge is rejected");
		require(!TikiDefaultRouteSyncLogic.valid("not json", good), "broken graph is rejected");
		require(!TikiDefaultRouteSyncLogic.valid(graphText, "[1,2]"), "pairs that are not an object are rejected");
		require(!TikiDefaultRouteSyncLogic.valid(graphText, null), "missing pairs are rejected");
	}

	/** Per-pair trained routes: key format, chain validation, derivation, via penalty and the fixed Torrhus spawn. */
	private static void checkTikiPairRoutes() {
		// Bounded planner logs: the first one prints (a missing time must not overflow), then once per 5 s.
		require(TikiPairRoutesLogic.logDue(null, 1_000L), "never logged: log now");
		require(TikiPairRoutesLogic.logDue(null, Long.MIN_VALUE + 5L), "never logged at any clock value: log now");
		require(!TikiPairRoutesLogic.logDue(1_000L, 3_000L), "logged 2 s ago: wait");
		require(TikiPairRoutesLogic.logDue(1_000L, 6_000L), "logged 5 s ago: log again");
		int[] a = {10, 130, 20};
		int[] b = {50, 140, 25};
		require("spawn->50,140,25".equals(TikiPairRoutesLogic.spawnKey(b)), "spawn key format");
		require("10,130,20->50,140,25".equals(TikiRouteTrainerLogic.pairKey(a, b)), "pair key format");
		require(TikiPairRoutesLogic.isSpawnKey("spawn->1,2,3") && !TikiPairRoutesLogic.isSpawnKey("1,2,3->4,5,6"), "spawn key detection");
		require(TorrhusSpawn.X == -720.0 && TorrhusSpawn.Y == 94.0 && TorrhusSpawn.Z == 141.0
			&& TorrhusSpawn.YAW == -45.0f && TorrhusSpawn.PITCH == 0.0f, "Torrhus spawn is fixed");

		// Spawn keys pass completed-pair validation next to normal pairs.
		List<int[]> coords = List.of(a, b);
		Set<String> valid = TikiPairRoutesLogic.validPairKeys(coords);
		require(valid.contains("10,130,20->50,140,25") && valid.contains("50,140,25->10,130,20")
			&& valid.contains("spawn->10,130,20") && valid.contains("spawn->50,140,25") && valid.size() == 4,
			"valid pair keys hold tiki pairs and spawn keys");
		require(!valid.contains("spawn->1,1,1") && !valid.contains("10,130,20->10,130,20"), "unknown spawn key and self pair are invalid");
		TikiPairRoutesLogic.ParsedKey spawnParsed = TikiPairRoutesLogic.parseKey("spawn->50,140,25");
		require(spawnParsed != null && spawnParsed.getFrom() == null && spawnParsed.getTo()[0] == 50, "spawn key parses");
		TikiPairRoutesLogic.ParsedKey pairParsed = TikiPairRoutesLogic.parseKey("10,130,20->50,140,25");
		require(pairParsed != null && pairParsed.getFrom()[2] == 20 && pairParsed.getTo()[1] == 140, "pair key parses");
		require(TikiPairRoutesLogic.parseKey("garbage") == null && TikiPairRoutesLogic.parseKey("1,2->3,4,5") == null, "bad key does not parse");

		// Graph: A -> X (EW) -> B (EW), A -> T (walk) -> B (walk), A -> B (slow walk), plus a stray edge.
		TikiTransitGraph g = new TikiTransitGraph("pairs");
		TikiTransitGraph.Node nA = g.addOrMergeNode(10.5, 131.0, 20.5, TikiTransitGraph.NodeKind.TIKI_SPOT, a, 2.5);
		TikiTransitGraph.Node nB = g.addOrMergeNode(50.5, 141.0, 25.5, TikiTransitGraph.NodeKind.TIKI_SPOT, b, 2.5);
		TikiTransitGraph.Node nT = g.addOrMergeNode(30.5, 135.0, 22.5, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {30, 134, 22}, 2.5);
		TikiTransitGraph.Node nX = g.addOrMergeNode(31.0, 150.0, 60.0, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		TikiTransitGraph.Edge aX = g.addOrUpdateEdge(nA.getId(), nX.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 3.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge xB = g.addOrUpdateEdge(nX.getId(), nB.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 3.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge aT = g.addOrUpdateEdge(nA.getId(), nT.getId(), TikiTransitGraph.EdgeKind.WALK, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge tB = g.addOrUpdateEdge(nT.getId(), nB.getId(), TikiTransitGraph.EdgeKind.WALK, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);

		// isChain: valid, missing id, broken link, wrong endpoints, empty.
		require(TikiPairRoutesLogic.isChain(g, List.of(aX.getId(), xB.getId()), nA.getId(), nB.getId()), "contiguous chain is valid");
		require(!TikiPairRoutesLogic.isChain(g, List.of(aX.getId(), 9999), nA.getId(), nB.getId()), "chain with a missing edge id is invalid");
		require(!TikiPairRoutesLogic.isChain(g, List.of(aX.getId(), tB.getId()), nA.getId(), nB.getId()), "chain with a broken link is invalid");
		require(!TikiPairRoutesLogic.isChain(g, List.of(xB.getId()), nA.getId(), nB.getId()), "chain starting at the wrong node is invalid");
		require(!TikiPairRoutesLogic.isChain(g, List.of(aX.getId()), nA.getId(), nB.getId()), "chain ending at the wrong node is invalid");
		require(!TikiPairRoutesLogic.isChain(g, List.of(), nA.getId(), nB.getId()), "empty chain is invalid");

		// deriveRoute avoids chaining through another Tiki even when that path is cheaper (2.0 s vs 6.0 s).
		TikiTransitGraph.RouteResult plain = g.shortestPath(nA.getId(), nB.getId());
		require(plain != null && plain.getEdges().size() == 2 && plain.getEdges().get(0).getId() == aT.getId(),
			"plain Dijkstra goes through the middle Tiki");
		TikiTransitGraph.RouteResult derived = TikiPairRoutesLogic.deriveRoute(g, nA.getId(), nB.getId());
		require(derived != null && derived.getEdges().get(0).getId() == aX.getId() && derived.getEdges().get(1).getId() == xB.getId(),
			"derived route avoids an intermediate Tiki when a direct path exists");
		// ...but still uses it when it is the only way.
		g.removeEdge(aX.getId());
		TikiTransitGraph.RouteResult only = TikiPairRoutesLogic.deriveRoute(g, nA.getId(), nB.getId());
		require(only != null && only.getEdges().size() == 2, "derived route falls back to a Tiki hop when nothing else exists");
		require(TikiPairRoutesLogic.deriveRoute(g, nB.getId(), nA.getId()) == null, "unreachable pair derives to null");

		// viaPenalty default leaves shortestPath unchanged.
		TikiTransitGraph.RouteResult same = g.shortestToAny(nA.getId(), Set.of(nB.getId()), n -> 0.0, n -> 0.0);
		TikiTransitGraph.RouteResult again = g.shortestPath(nA.getId(), nB.getId());
		require(same != null && again != null && same.getEdges().equals(again.getEdges()) && same.getTotalCost() == again.getTotalCost(),
			"zero via penalty equals the plain shortest path");

		// Spawn: fixed node, bogus long fast walk edge is pruned, plausible edges stay.
		TikiTransitGraph s = new TikiTransitGraph("spawn");
		TikiTransitGraph.Node stray = s.addOrMergeNode(-500.0, 100.0, 100.0, TikiTransitGraph.NodeKind.SPAWN, null, 2.5);
		TikiTransitGraph.Node far = s.addOrMergeNode(-600.0, 100.0, 270.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {-600, 99, 270}, 2.5);
		s.addOrUpdateEdge(stray.getId(), far.getId(), TikiTransitGraph.EdgeKind.WALK, 0.4, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Node sp = TikiPairRoutesLogic.ensureSpawnNode(s);
		require(sp.getKind() == TikiTransitGraph.NodeKind.SPAWN && Math.abs(sp.getX() + 720.0) < 0.01 && Math.abs(sp.getZ() - 141.0) < 0.01,
			"ensureSpawnNode places the SPAWN node at the fixed spawn");
		require(TikiPairRoutesLogic.findSpawnNode(s) != null && TikiPairRoutesLogic.findSpawnNode(s).getId() == sp.getId(), "findSpawnNode finds it");
		TikiTransitGraph.Node flatA = new TikiTransitGraph.Node(1, 0.0, 100.0, 0.0, TikiTransitGraph.NodeKind.JUNCTION, 0, 0, 0, false, 0.0);
		TikiTransitGraph.Node flat35 = new TikiTransitGraph.Node(2, 35.0, 100.0, 0.0, TikiTransitGraph.NodeKind.JUNCTION, 0, 0, 0, false, 0.0);
		TikiTransitGraph.Node flat10 = new TikiTransitGraph.Node(3, 10.0, 100.0, 0.0, TikiTransitGraph.NodeKind.JUNCTION, 0, 0, 0, false, 0.0);
		require(!TikiTransitGraph.isWalkEdgePlausible(flatA, flat35) && TikiTransitGraph.isWalkEdgePlausible(flatA, flat10), "35 m flat walk is implausible, 10 m is fine");
		require(s.shortestPath(stray.getId(), far.getId()) == null, "bogus long spawn walk is skipped by Dijkstra");
		require(!TikiPairRoutesLogic.isWalkSpeedPlausible(180.0, 0.4) && TikiPairRoutesLogic.isWalkSpeedPlausible(30.0, 6.0), "walk speed plausibility");
		TikiTransitGraph.Node near = s.addOrMergeNode(-700.0, 94.0, 150.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {-700, 93, 150}, 2.5);
		s.addOrUpdateEdge(sp.getId(), near.getId(), TikiTransitGraph.EdgeKind.WALK, 4.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		require(s.shortestPath(sp.getId(), near.getId()) != null, "plausible spawn walk is kept");

		// Origin pick: a Tiki within 5.5 wins, spawn is used inside its radius, nothing elsewhere.
		TikiTransitGraph.Node o1 = TikiPairRoutesLogic.pickOriginNode(g, 11.0, 131.0, 21.0, n -> true);
		require(o1 != null && o1.getId() == nA.getId(), "origin is the nearby Tiki node");
		TikiTransitGraph.Node o2 = TikiPairRoutesLogic.pickOriginNode(s, -719.0, 94.0, 142.0, n -> true);
		require(o2 != null && o2.getId() == sp.getId(), "origin is the spawn node inside the spawn radius");
		require(TikiPairRoutesLogic.pickOriginNode(g, 200.0, 200.0, 200.0, n -> true) == null, "no origin far from every anchor");
		require(TikiPairRoutesLogic.pickOriginNode(g, 11.0, 131.0, 21.0, n -> false) == null, "invalid Tikis are not origins");
		require("spawn->50,140,25".equals(TikiPairRoutesLogic.keyFor(sp, b)), "key from a spawn origin");
		require("10,130,20->50,140,25".equals(TikiPairRoutesLogic.keyFor(nA, b)), "key from a Tiki origin");

		// Rejection window.
		require(TikiPairRoutesLogic.rejectedUntil(1000L) == 21_000L, "rejection lasts 20 seconds");
	}

	/** The recorded travel style: profile arc, hop budget, Etherwarp finish, determinism, yaw wrap, walk settle. */
	private static void checkTravelStyle() {
		TikiTransitGraph.Point3 s60 = new TikiTransitGraph.Point3(0, 140, 0);
		TikiTransitGraph.Point3 e60 = new TikiTransitGraph.Point3(42, 140, 42);
		List<TikiTransitGraph.CurveSample> arc = TikiLivePlannerLogic.buildUserProfileArc(s60, e60).getSamples();
		double bearing = Math.atan2(42, 42);
		double maxY = 0;
		boolean climb = false, glide = false, dive = false;
		double px = 0, py = 140, pz = 0;
		for (int i = 0; i < arc.size(); i++) {
			TikiTransitGraph.CurveSample w = arc.get(i);
			double flatBearing = Math.atan2(w.getX(), w.getZ());
			require(Math.abs(Math.toDegrees(flatBearing - bearing)) <= 10.0, "profile waypoint " + i + " stays on the bearing");
			double hop = Math.sqrt((w.getX() - px) * (w.getX() - px) + (w.getY() - py) * (w.getY() - py) + (w.getZ() - pz) * (w.getZ() - pz));
			if (i < arc.size() - 1) require(Math.abs(hop - TikiLivePlannerLogic.USER_HOP_BLOCKS) < 0.1, "profile hop " + i + " is about 11.8 m");
			else require(hop <= TikiLivePlannerLogic.USER_HOP_BLOCKS * 1.1 + 0.01, "profile final hop is not longer than a hop");
			if (w.getY() > py + 0.1) climb = true;
			if (Math.abs(w.getY() - py) < 0.05 && i > 0) glide = true;
			if (w.getY() < py - 5.0) dive = true;
			maxY = Math.max(maxY, w.getY());
			px = w.getX(); py = w.getY(); pz = w.getZ();
		}
		require(Math.abs(maxY - 149.0) < 0.5, "60 m flat pair peaks ~9 m above the higher endpoint, got " + maxY);
		require(climb && glide && dive, "profile climbs, glides and dives");
		require(arc.get(arc.size() - 1).getY() == 140.0, "profile ends on the target");
		List<TikiTransitGraph.CurveSample> up = TikiLivePlannerLogic.buildUserProfileArc(s60, new TikiTransitGraph.Point3(0, 150, 20)).getSamples();
		require(up.size() == 2 && up.get(0).getY() > 140.0, "short uphill pair is a 2-hop arch that climbs first");
		List<TikiTransitGraph.CurveSample> down = TikiLivePlannerLogic.buildUserProfileArc(s60, new TikiTransitGraph.Point3(0, 126, 20)).getSamples();
		require(down.size() == 2 && down.get(0).getY() < 140.0, "short downhill pair is a 2-hop dive");
		require(TikiLivePlannerLogic.buildUserProfileArc(s60, new TikiTransitGraph.Point3(0, 140, 8)).getSamples().size() == 1, "a pair within one hop is one hop");
		require(TikiLivePlannerLogic.buildUserProfileArc(s60, e60).equals(TikiLivePlannerLogic.buildUserProfileArc(s60, e60)),
			"the same inputs give the same arc");

		require(TikiLivePlannerLogic.computeMaxCurveHops(100.0, 12.0) == 11, "100 m budgets 11 hops");
		require(TikiLivePlannerLogic.computeMaxCurveHops(250.0, 12.0) == 20, "250 m is capped at 20 hops");

		require(TikiLivePlannerLogic.isEwFinishAllowed(13.0, 27.0), "13 m above and 27 m away may finish with Etherwarp");
		require(!TikiLivePlannerLogic.isEwFinishAllowed(2.0, 20.0), "2 m above is too low for an Etherwarp finish");
		require(!TikiLivePlannerLogic.isEwFinishAllowed(10.0, 45.0), "45 m away is too far for an Etherwarp finish");
		require(TikiLivePlannerLogic.shouldFinishWithEther(13.0, 27.0, 0.0, 80.0), "flat 80 m pair finishes at 13 above, 27 away");
		require(!TikiLivePlannerLogic.shouldFinishWithEther(13.0, 27.0, 0.0, 20.0), "pairs under 25 m never finish with Etherwarp");
		require(!TikiLivePlannerLogic.shouldFinishWithEther(13.0, 27.0, 20.0, 80.0), "a much higher destination is less willing");
		require(TikiLivePlannerLogic.shouldFinishWithEther(13.0, 35.0, -15.0, 80.0), "a much lower destination is more willing");

		TikiLivePlannerLogic.PlanOption ewNear = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.5, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 28.0);
		TikiLivePlannerLogic.PlanOption ewFar = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.5, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 52.0);
		TikiLivePlannerLogic.PlanOption arch = new TikiLivePlannerLogic.PlanOption(TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.4, List.of());
		require(TikiLivePlannerLogic.dropSingleEtherWhenArch(List.of(ewNear, arch)).contains(ewNear), "clean <=44m direct Etherwarp is kept alongside an arch");
		require(TikiLivePlannerLogic.dropSingleEtherWhenArch(List.of(ewFar, arch)).equals(List.of(arch)), "extreme >44m single Etherwarp yields to a passing arch");
		require(TikiLivePlannerLogic.dropSingleEtherWhenArch(List.of(ewFar)).equals(List.of(ewFar)), "a single Etherwarp stays when no arch passed");

		TikiTransitGraph.Edge walk1 = new TikiTransitGraph.Edge(1, 1, 2, TikiTransitGraph.EdgeKind.WALK, 2.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0, 1, 0);
		TikiTransitGraph.Edge walkLong = new TikiTransitGraph.Edge(2, 1, 2, TikiTransitGraph.EdgeKind.WALK, 6.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0, 1, 0);
		TikiTransitGraph.Edge ether = new TikiTransitGraph.Edge(3, 1, 2, TikiTransitGraph.EdgeKind.ETHERWARP, 0.5, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0, 1, 0);
		require(TikiLivePlannerLogic.isWalkOnlyAsSettle(List.of(ether, walk1)), "a short walk after the flight is the settle");
		require(!TikiLivePlannerLogic.isWalkOnlyAsSettle(List.of(walk1, ether)), "walking before the flight is travel");
		require(!TikiLivePlannerLogic.isWalkOnlyAsSettle(List.of(ether, walkLong)), "a long final walk is travel");

		float wrapped = TikiTransitGraph.normalizeYaw(-12292f);
		require(wrapped >= -180f && wrapped < 180f && Math.abs(wrapped + 52f) < 0.01f, "yaw -12292 wraps into [-180, 180)");
		require(TikiTransitGraph.normalizeYaw(180f) == -180f && TikiTransitGraph.normalizeYaw(0f) == 0f && TikiTransitGraph.normalizeYaw(Float.NaN) == 0f,
			"yaw wrap keeps 0, maps 180 to -180 and NaN to 0");
		TikiTransitGraph yg = new TikiTransitGraph("yaw");
		TikiTransitGraph.Node ya = yg.addOrMergeNode(0, 100, 0, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		TikiTransitGraph.Node yb = yg.addOrMergeNode(30, 100, 0, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		yg.addOrUpdateEdge(ya.getId(), yb.getId(), TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.0, 0, 0, 0, 0.0, 0.0, 0.0,
			List.of(new TikiTransitGraph.CurveSample(10, 100, 0, -12292f, 5f, 100L)), 2.0);
		TikiTransitGraph loaded = TikiTransitGraph.fromJson(yg.toJson());
		float loadedYaw = loaded.edges().get(0).getCurve().get(0).getYaw();
		require(loadedYaw >= -180f && loadedYaw < 180f, "loading wraps a stored yaw");

		List<TikiTransitGraph.CurveSample> chain = List.of(new TikiTransitGraph.CurveSample(1, 150, 1, 0f, 0f, 90L), new TikiTransitGraph.CurveSample(2, 160, 2, 0f, 0f, 90L));
		TikiTransitGraph.Edge chainEdge = new TikiTransitGraph.Edge(4, 1, 2, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, chain, 2.0, 1, 0);
		String desc = TikiLivePlannerLogic.describePlanProfile("curve-user(2+ew)", List.of(chainEdge, ether));
		require(desc.contains("profile=user") && desc.contains("hops=2") && desc.contains("cruiseY=160.0") && desc.contains("ewFinish=true"), "plan profile log fields: " + desc);
		require(TikiLivePlannerLogic.describePlanProfile("curve-straight(2+land)", List.of(chainEdge)).contains("profile=fallback"), "other arcs log as fallback");
		require(TikiLivePlannerLogic.describePlanProfile("plan(ew)", List.of(ether)).isEmpty(), "non-curve plans add nothing");
	}

	/** The broken-pair detector: one case per reason, a clean pair, bucket medians and log parsing. */
	private static void checkPairFixDetector() {
		TikiTransitGraph g = new TikiTransitGraph("fix");
		TikiTransitGraph.Node a = g.addOrMergeNode(0, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {0, 99, 0}, 2.5);
		TikiTransitGraph.Node b = g.addOrMergeNode(40, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {40, 99, 0}, 2.5);
		TikiTransitGraph.Node t = g.addOrMergeNode(20, 100, 0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {20, 99, 0}, 2.5);
		TikiTransitGraph.Node j = g.addOrMergeNode(20, 100, 40, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		TikiTransitGraph.Node c = g.addOrMergeNode(0, 100, 20, TikiTransitGraph.NodeKind.JUNCTION, null, 2.5);
		TikiTransitGraph.Edge bogus = g.addOrUpdateEdge(a.getId(), b.getId(), TikiTransitGraph.EdgeKind.WALK, 0.4, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge fastWalk = g.addOrUpdateEdge(a.getId(), c.getId(), TikiTransitGraph.EdgeKind.WALK, 0.4, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge at = g.addOrUpdateEdge(a.getId(), t.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge tb = g.addOrUpdateEdge(t.getId(), b.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge aj = g.addOrUpdateEdge(a.getId(), j.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge jb = g.addOrUpdateEdge(j.getId(), b.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 1.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiTransitGraph.Edge ab = g.addOrUpdateEdge(a.getId(), b.getId(), TikiTransitGraph.EdgeKind.AOTV_CHAIN, 3.0, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		TikiPairFixLogic.Reason none = null;
		require(TikiPairFixLogic.flag(g, List.of(bogus.getId()), b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.LONG_WALK, "a 40 m walk is flagged");
		require(TikiPairFixLogic.flag(g, List.of(fastWalk.getId()), c.getId(), 20.0, 3.0, 3.0) == TikiPairFixLogic.Reason.LONG_WALK, "a 50 blocks/s walk is flagged");
		require(TikiPairFixLogic.flag(g, List.of(at.getId(), tb.getId()), b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.THROUGH_TIKI, "passing through another Tiki is flagged");
		require(TikiPairFixLogic.flag(g, List.of(aj.getId(), jb.getId()), b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.DETOUR, "a 2x detour is flagged");
		require(TikiPairFixLogic.flag(g, List.of(ab.getId()), b.getId(), 40.0, 12.0, 3.0) == TikiPairFixLogic.Reason.SLOW, "over 10 s is flagged");
		require(TikiPairFixLogic.flag(g, List.of(ab.getId()), b.getId(), 40.0, 8.0, 2.0) == TikiPairFixLogic.Reason.SLOW, "over 3x the bucket median is flagged");
		require(TikiPairFixLogic.flag(g, null, b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.NO_ROUTE, "no route is flagged");
		require(TikiPairFixLogic.flag(g, List.of(), b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.NO_ROUTE, "an empty route is flagged");
		require(TikiPairFixLogic.flag(g, List.of(9999), b.getId(), 40.0, 3.0, 3.0) == TikiPairFixLogic.Reason.NO_ROUTE, "a missing edge is flagged");
		require(TikiPairFixLogic.flag(g, List.of(ab.getId()), b.getId(), 40.0, 3.0, 3.0) == none, "a clean pair is not flagged");
		require(TikiPairFixLogic.flag(g, List.of(ab.getId()), b.getId(), 40.0, null, null) == none, "no duration data is not slow");

		List<Double> medians = TikiPairFixLogic.bucketMedians(
			List.of(10.0, 12.0, 14.0, 30.0, 40.0, 70.0), List.of(2.0, 2.0, 100.0, 3.0, 3.0, 9.0));
		require(medians.get(0) == 2.0 && medians.get(1) == 3.0 && medians.get(2) == 9.0, "bucket medians ignore outliers: " + medians);
		require(TikiPairFixLogic.bucketMedians(List.of(10.0), List.of(2.0)).get(1) == null, "an empty bucket has no median");
		require(TikiPairFixLogic.bucketOf(24.9) == 0 && TikiPairFixLogic.bucketOf(25.0) == 1 && TikiPairFixLogic.bucketOf(60.0) == 1 && TikiPairFixLogic.bucketOf(60.1) == 2,
			"distance buckets");
		java.util.Map<String, Double> parsed = TikiPairFixLogic.parsePairSeconds(List.of(
			"12:00 EVENT train_pair_saved done=1 total=600 pair=1,2,3->4,5,6 ms=2950 route=chain",
			"12:01 EVENT rec_walk from=1 to=2",
			"12:02 EVENT train_pair_saved done=2 total=600 pair=spawn->4,5,6 ms=7000 route=derived"));
		require(parsed.size() == 2 && Math.abs(parsed.get("1,2,3->4,5,6") - 2.95) < 1e-9 && parsed.get("spawn->4,5,6") == 7.0, "pair durations parse from the recorder log");
	}

	private static void checkTargetRules() {
		// Exact nameplate observed in game: "[Lv71] <icon> Sneaky Tiki 50,000/50,000❤"
		// Capture chat: the previous fight's late message is not the new fight's capture.
		require(TikiTargetRules.captureChatIsPrevious(12_000L, 10_000L), "a capture 2 s after a despawn belongs to that fight");
		require(!TikiTargetRules.captureChatIsPrevious(16_000L, 10_000L), "after 5 s it is not pending any more");
		require(!TikiTargetRules.captureChatIsPrevious(12_000L, 0L), "nothing pending: the current fight");
		require(!TikiTargetRules.combatAcceptsCaptureChat(false, 0), "a fight with no Black Hole and no hit was not captured");
		require(TikiTargetRules.combatAcceptsCaptureChat(true, 0), "Black Hole placed: the capture is this fight's");
		require(TikiTargetRules.combatAcceptsCaptureChat(false, 2), "hits dealt: the capture is this fight's");
		// Contest: a nearby player only counts while hunting this Tiki.
		require(TikiTargetRules.contestReason(90.0, false, false, false, false) == null, "a player flying past does not contest");
		require("look".equals(TikiTargetRules.contestReason(20.0, false, false, false, false)), "looking at the Tiki contests");
		require(TikiTargetRules.contestReason(30.0, false, false, false, false) == null, "looking 30 degrees away does not");
		require("huntaxe".equals(TikiTargetRules.contestReason(90.0, true, false, false, false)), "holding a Huntaxe contests");
		require("blackhole".equals(TikiTargetRules.contestReason(90.0, false, true, false, false)), "holding a Black Hole contests");
		require("swing".equals(TikiTargetRules.contestReason(90.0, false, false, true, false)), "hitting near it contests");
		require("hologram".equals(TikiTargetRules.contestReason(90.0, false, false, false, true)), "a Black Hole at the Tiki contests");
		require(TikiTargetRules.contestReason(Double.NaN, false, false, false, false) == null, "no view angle: no look reason");
		require(TikiTargetRules.isTikiName("[Lv71] \uE001 Sneaky Tiki 50,000/50,000\u2764"), "Sneaky Tiki nameplate matches");
		require(TikiTargetRules.isTikiName("[Lv71] Shrieky Tiki 25,000/50,000\u2764"), "Shrieky Tiki nameplate matches");
		require(TikiTargetRules.isTikiName("[Lv71] Cheeky Tiki 1/50,000\u2764"), "Cheeky Tiki nameplate matches");
		require(!TikiTargetRules.isTikiName("[Lv55] Mountain Goat 12,000/12,000\u2764"), "Mountain Goat is rejected");
		require(!TikiTargetRules.isTikiName("Sneaky Tiki Shard"), "shard label is rejected");

		require(TikiTargetRules.isBlackHoleHologram("Black Hole 178s"), "Black Hole hologram matches");
		require(TikiTargetRules.isBlackHoleHologram("178s"), "countdown timer hologram matches");
		require(!TikiTargetRules.isBlackHoleHologram("[Lv71] Sneaky Tiki 50,000/50,000"), "Tiki nameplate is not Black Hole");

		require(TikiTargetRules.isHuntaxeItem("Prime Huntaxe - Nex Titanum", "PRIME_HUNTAXE"), "Huntaxe matches");
		require(TikiTargetRules.isHuntaxeItem("Worn Huntaxe - Genesis", "VENATOR_GENESIS"), "Worn Huntaxe matches");
		require(!TikiTargetRules.isHuntaxeItem("Aspect of the Void", "ASPECT_OF_THE_VOID"), "AOTV is not Huntaxe");
		require(TikiTargetRules.isBlackHoleItem("Large Pocket Black Hole", "LARGE_POCKET_BLACK_HOLE"), "Black Hole matches");
		require(!TikiTargetRules.isBlackHoleItem("Prime Huntaxe", "PRIME_HUNTAXE"), "Huntaxe is not Black Hole");

		require(TikiTargetRules.isSafeEmptySlot(true, "", false, false, false), "empty slot is safe for right-click");
		require(TikiTargetRules.isSafeEmptySlot(false, "", false, false, false), "plain item without right-click ability is safe");
		require(!TikiTargetRules.isSafeEmptySlot(false, "Ability: Instant Transmission  RIGHT CLICK", false, false, true), "AOTV is not safe");
		require(!TikiTargetRules.isSafeEmptySlot(false, "", true, false, false), "Huntaxe is not an empty/safe slot");
		require(!TikiTargetRules.isSafeEmptySlot(false, "", false, true, false), "Black Hole is not an empty/safe slot");

		require(TikiTargetRules.isCaptureChat("CAPTURE! You caught a Sneaky Tiki and gained 2x Sneaky Tiki Shard!"),
			"CAPTURE Tiki line recognized");
		require(TikiTargetRules.isCaptureChat("You caught x4 Shrieky Tiki Shards!"), "live Hypixel x4 Tiki line recognized");
		require(TikiTargetRules.isCaptureChat("You caught a Cheeky Tiki Shard!"), "You caught Tiki line recognized");
		require(!TikiTargetRules.isCaptureChat("CAPTURE! You caught a Bal and gained 1x Bal Shard!"), "non-Tiki shard ignored");
		require(TikiTargetRules.extractShardCount("You caught x4 Shrieky Tiki Shards!") == 4, "extracts x4 shard count");
		require(TikiTargetRules.extractShardCount("CAPTURE! You caught a Sneaky Tiki and gained 2x Sneaky Tiki Shard!") == 2, "extracts 2x shard count");
		require(TikiTargetRules.extractShardCount("You caught a Cheeky Tiki Shard!") == 1, "defaults to 1 shard");

		// Max-damage 2-tap sequence: deploy Black Hole right after 1st hit (or <= 55% HP).
		require(!TikiTargetRules.shouldDeployBlackHole(true, 0, 1.0, 50.0), "max damage waits for first hit");
		require(TikiTargetRules.shouldDeployBlackHole(true, 1, 1.0, 50.0), "max damage deploys right after 1st hit");
		require(TikiTargetRules.shouldDeployBlackHole(true, 0, 0.50, 50.0), "max damage also deploys at 50% HP");
		require(TikiTargetRules.isImmediateWakeBlackHole(true), "deploy-on-wake places Black Hole immediately before first hit");
		require(!TikiTargetRules.isImmediateWakeBlackHole(false), "deploy-on-wake off waits for hit/HP");

		// Floor-only Black Hole click gate: accepts solid block hit, rejects entity hit or air miss.
		require(TikiTargetRules.isValidBlackHoleFloorHit(true, false, true), "solid floor block hit is valid for Black Hole");
		require(!TikiTargetRules.isValidBlackHoleFloorHit(false, true, false), "entity hit is rejected for Black Hole placement");
		require(!TikiTargetRules.isValidBlackHoleFloorHit(false, false, false), "air miss is rejected for Black Hole placement");
		require(!TikiTargetRules.isValidBlackHoleFloorHit(true, false, false), "non-solid foliage block is rejected for Black Hole");
		require(!TikiTargetRules.isTikiName("[Lvl 200] Golden Dragon"), "Golden Dragon pet is rejected as Tiki");

		// Non-max sequence: hits until HP <= deployHpPercent.
		require(!TikiTargetRules.shouldDeployBlackHole(false, 1, 0.75, 50.0), "normal huntaxe waits until half HP");
		require(TikiTargetRules.shouldDeployBlackHole(false, 3, 0.48, 50.0), "normal huntaxe deploys at/below 50% HP");
		require(TikiTargetRules.isReadyToCapture(0.08, 10.0), "8% HP is ready to capture");
		require(!TikiTargetRules.isReadyToCapture(0.50, 10.0), "50% HP still needs final hit");
	}

	private static void checkLobbyState() {
		TikiLobbyState state = new TikiLobbyState();
		state.reset(List.of(new int[] {10, 130, 10}, new int[] {50, 140, 50}, new int[] {90, 150, 90}));
		require(state.unseenSpots().size() == 3 && state.liveSpots().isEmpty(), "fresh lobby starts all unseen");
		require(state.exploredFraction() == 0.0, "fresh lobby explored fraction is 0");

		state.observe(10, 130, 10, true, 1000L);
		state.observe(50, 140, 50, false, 1000L);
		require(state.liveSpots().size() == 1 && state.unseenSpots().size() == 1 && state.emptyCount() == 1,
			"loaded scans separate live, empty and unseen");

		state.markWoken(10, 130, 10, 2000L);
		require(state.statusOf(10, 130, 10) == TikiLobbyState.SpotStatus.WOKEN && state.liveSpots().isEmpty(),
			"woken spot is no longer live");

		// Contested spot is skipped until cooldown expires.
		state.observe(90, 150, 90, true, 2500L);
		require(state.liveSpots().size() == 1, "spot 3 becomes live");
		state.markContested(90, 150, 90, 62500L, 2500L);
		require(state.liveSpots().isEmpty() && state.contestedCount() == 1, "contested spot excluded from live targets");
		state.expire(63000L, 0L);
		require(state.contestedCount() == 0 && state.statusOf(90, 150, 90) == TikiLobbyState.SpotStatus.UNSEEN,
			"expired contest returns spot to unseen for recheck");

		// Respawn aging turns old EMPTY/WOKEN spots back to UNSEEN when respawnRecheckMs > 0.
		state.expire(200_000L, 120_000L);
		require(state.statusOf(50, 140, 50) == TikiLobbyState.SpotStatus.UNSEEN
			&& state.statusOf(10, 130, 10) == TikiLobbyState.SpotStatus.UNSEEN,
			"stale empty and woken spots reopen for respawn scouting");
	}

	private static void checkTransitGraph() {
		TikiTransitGraph graph = new TikiTransitGraph("torrhus");
		TikiTransitGraph.Node spawn = graph.addOrMergeNode(0.5, 130.0, 0.5, TikiTransitGraph.NodeKind.SPAWN, null, 2.5);
		TikiTransitGraph.Node tikiA = graph.addOrMergeNode(30.5, 140.0, 0.5, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {30, 139, 0}, 2.5);
		TikiTransitGraph.Node tikiB = graph.addOrMergeNode(60.5, 145.0, 20.5, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {60, 144, 20}, 2.5);
		TikiTransitGraph.Node tikiC = graph.addOrMergeNode(95.5, 152.0, 5.5, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {95, 151, 5}, 2.5);

		// Merging a nearby stand at the same Tiki returns the existing node.
		TikiTransitGraph.Node mergedA = graph.addOrMergeNode(31.0, 140.0, 1.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {30, 139, 0}, 2.5);
		require(mergedA.getId() == tikiA.getId() && graph.nodes().size() == 4, "nearby node merges into existing Tiki node");

		// Build edges: spawn->A (etherwarp 0.6s), A->B (walk 4.0s), B->C (walk 4.0s), and A->C (curved AOTV chain 1.1s).
		graph.addOrUpdateEdge(spawn.getId(), tikiA.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 0.6,
			30, 139, 0, 30.5, 140.0, 0.5, List.of(), 2.0);
		graph.addOrUpdateEdge(tikiA.getId(), tikiB.getId(), TikiTransitGraph.EdgeKind.WALK, 4.0,
			0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		graph.addOrUpdateEdge(tikiB.getId(), tikiC.getId(), TikiTransitGraph.EdgeKind.WALK, 4.0,
			0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		List<TikiTransitGraph.CurveSample> arc = List.of(
			new TikiTransitGraph.CurveSample(50.0, 154.0, 2.0, -85.0f, -25.0f, 140L),
			new TikiTransitGraph.CurveSample(75.0, 158.0, 4.0, -88.0f, -5.0f, 150L),
			new TikiTransitGraph.CurveSample(95.5, 152.0, 5.5, -90.0f, 18.0f, 160L)
		);
		graph.addOrUpdateEdge(tikiA.getId(), tikiC.getId(), TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.1,
			0, 0, 0, 0.0, 0.0, 0.0, arc, 2.5);

		// Dijkstra picks the fast AOTV shortcut A->C (1.1s) over A->B->C (8.0s).
		TikiTransitGraph.RouteResult route = graph.shortestPath(spawn.getId(), tikiC.getId());
		require(route != null && route.getEdges().size() == 2 && Math.abs(route.getTotalCost() - 1.7) < 0.01,
			"Dijkstra takes spawn->A->C shortcut via AOTV chain");

		// JSON round-trip preserves nodes, edges, curve samples and Tiki bindings.
		String json = graph.toJson();
		TikiTransitGraph restored = TikiTransitGraph.fromJson(json);
		require(restored != null && restored.nodes().size() == 4 && restored.edges().size() == 4,
			"graph round-trips through JSON");
		require(restored.spawnNode() != null && restored.nodeForTiki(95, 151, 5) != null,
			"spawn and Tiki bindings survive JSON");
		TikiTransitGraph.RouteResult restoredRoute = restored.shortestPath(restored.spawnNode().getId(), restored.nodeForTiki(95, 151, 5).getId());
		require(restoredRoute != null && restoredRoute.getEdges().get(1).getCurve().size() == 3,
			"curved AOTV waypoints survive JSON");
		require(TikiTransitGraph.fromJson("not json") == null, "corrupt JSON fails closed");
	}

	private static void checkCurvedAotvLogic() {
		List<TikiTransitGraph.CurveSample> curve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 145.0, 12.0, 0.0f, -30.0f, 140L),
			new TikiTransitGraph.CurveSample(0.0, 152.0, 24.0, 0.0f, -5.0f, 140L),
			new TikiTransitGraph.CurveSample(0.0, 146.0, 36.0, 0.0f, 22.0f, 140L)
		);

		// Passing close to waypoint 0 advances index to 1.
		require(TikiCurveLogic.advanceIndex(curve, 0, 0.2, 145.5, 11.5, 3.2) == 1,
			"reaching first curve point advances index");
		// Lookahead blends toward next point as we get close to current point.
		TikiTransitGraph.Point3 farAim = TikiCurveLogic.lookaheadTarget(curve, 0, 0.0, 138.0, 0.0);
		TikiTransitGraph.Point3 nearAim = TikiCurveLogic.lookaheadTarget(curve, 0, 0.0, 144.0, 8.5);
		require(nearAim.getZ() > farAim.getZ(), "lookahead smoothly pulls toward next curve point before reaching current");

		// Spam firing gate: fires mid-air once gap passed, aim within cone, safe trace gain, and not blocked.
		require(TikiCurveLogic.shouldFireClick(6.0, 12.0, 150L, 140L, 0, 2, 10.0, 4.0, false),
			"valid curved AOTV spam click is allowed");
		require(!TikiCurveLogic.shouldFireClick(22.0, 12.0, 150L, 140L, 0, 2, 10.0, 4.0, false),
			"too far off aim cone waits for sweep");
		require(!TikiCurveLogic.shouldFireClick(4.0, 12.0, 80L, 140L, 0, 2, 10.0, 4.0, false),
			"inside spam cadence gap waits");
		require(!TikiCurveLogic.shouldFireClick(4.0, 12.0, 150L, 140L, 2, 2, 10.0, 4.0, false),
			"in-flight lag bound prevents blind spam");
		require(!TikiCurveLogic.shouldFireClick(4.0, 12.0, 150L, 140L, 0, 2, 1.5, 4.0, false),
			"blocked obstacle trace (< minGain) refuses click");
		require(!TikiCurveLogic.shouldFireClick(4.0, 12.0, 150L, 140L, 0, 2, 10.0, 4.0, true),
			"forbidden/wall crossing refuses click");

		require(!TikiCurveLogic.isOffCorridor(curve, 0, 0.0, 140.0, 5.0, 16.0), "on approach is inside corridor");
		require(TikiCurveLogic.isOffCorridor(curve, 0, 40.0, 110.0, 5.0, 16.0), "far drop triggers corridor drift");
	}

	private static void checkLivePlannerAndCombatStandoff() {
		// Mid-air WALK edge filter: rejects walking up to a floating jump node (like recorded node 61 -> node 78).
		TikiTransitGraph.Node grounded = new TikiTransitGraph.Node(61, -622.5, 134.05, 284.5, TikiTransitGraph.NodeKind.TIKI_SPOT, -625, 133, 283, true, 0.0);
		TikiTransitGraph.Node midAir = new TikiTransitGraph.Node(78, -619.29, 137.70, 281.52, TikiTransitGraph.NodeKind.JUNCTION, 0, 0, 0, false, 0.0);
		TikiTransitGraph.Node nearbyGround = new TikiTransitGraph.Node(62, -616.0, 135.0, 284.5, TikiTransitGraph.NodeKind.JUNCTION, 0, 0, 0, false, 0.0);
		require(!TikiTransitGraph.isWalkEdgePlausible(grounded, midAir), "steep mid-air jump node is rejected as a WALK edge");
		require(TikiTransitGraph.isWalkEdgePlausible(grounded, nearbyGround), "gentle grounded step is a valid WALK edge");

		// Live planner generates 7 distinct 3D candidate arcs (direct, low arch, high arch, left/right curves).
		List<TikiLivePlannerLogic.ArcCandidate> arcs = TikiLivePlannerLogic.buildCurveArcs(
			new TikiTransitGraph.Point3(0.0, 135.0, 0.0),
			new TikiTransitGraph.Point3(60.0, 140.0, 0.0),
			12.0
		);
		require(arcs.size() == 7, "live planner builds 7 curve arc candidates");
		require(arcs.get(2).getSamples().stream().anyMatch(s -> s.getY() > 148.0), "high arch lifts above obstacles");
		require(arcs.get(3).getSamples().stream().anyMatch(s -> s.getZ() < -6.0), "left arc bends laterally");
		require(arcs.get(4).getSamples().stream().anyMatch(s -> s.getZ() > 6.0), "right arc bends laterally");

		// Plan cost comparison picks direct 1-hop Etherwarp over slower 2-hop / corridor / curve, and picks fast curve over 2-hop when faster.
		TikiLivePlannerLogic.PlanOption ether1 = new TikiLivePlannerLogic.PlanOption(TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.55, List.of());
		TikiLivePlannerLogic.PlanOption ether2 = new TikiLivePlannerLogic.PlanOption(TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2, 1.25, List.of());
		TikiLivePlannerLogic.PlanOption fastCurve = new TikiLivePlannerLogic.PlanOption(TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.85, List.of());
		TikiLivePlannerLogic.PlanOption slowCorridor = new TikiLivePlannerLogic.PlanOption(TikiLivePlannerLogic.PlanMode.GUIDELINE_CORRIDOR, 3.20, List.of());
		require(TikiLivePlannerLogic.pickBest(List.of(slowCorridor, ether2, fastCurve, ether1)).getMode() == TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1,
			"direct 1-hop Etherwarp wins when available");
		require(TikiLivePlannerLogic.pickBest(List.of(slowCorridor, ether2, fastCurve)).getMode() == TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV,
			"fast curved AOTV beats slower 2-hop Etherwarp and corridor");

		// Distance-weighted scoring prefers a nearby Tiki over a far Tiki with the same base teleport cost.
		TikiLivePlannerLogic.PlanOption nearCurve = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.70, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "near", 18.0);
		TikiLivePlannerLogic.PlanOption farCurve = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.70, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "far", 72.0);
		require(TikiLivePlannerLogic.pickBest(List.of(farCurve, nearCurve)) == nearCurve,
			"closer Tiki wins over distant Tiki with equal teleport cost");

		// Etherwarp landing verification: falling vertically 2.5 blocks while still 37 blocks from target is NOT a landing!
		require(!TikiLivePlannerLogic.isEtherwarpLanded(0.0, 145.0, 0.0, 0.1, 142.3, 0.1, 35.0, 144.0, 12.0),
			"falling downward while far from destination must not count as Etherwarp landed");
		require(TikiLivePlannerLogic.isEtherwarpLanded(0.0, 145.0, 0.0, 34.5, 144.05, 11.8, 35.0, 144.0, 12.0),
			"jumping close to Etherwarp destination counts as landed");

		// Natural combat standoff: never walk closer when already in melee reach!
		require(!TikiLivePlannerLogic.shouldStepCloserInCombat(true, 2.7), "already in melee reach stands still instead of walking into Tiki");
		require(!TikiLivePlannerLogic.shouldStepCloserInCombat(true, 1.8), "close melee reach never pushes into hitbox");
		require(TikiLivePlannerLogic.shouldStepCloserInCombat(false, 4.5), "out of reach walks closer");
		require(TikiLivePlannerLogic.shouldStepCloserInCombat(false, 3.3), "just outside reach steps in");

		// Guided trainer picks an unlinked Tiki spot different from current.
		TikiTransitGraph trainGraph = new TikiTransitGraph("train");
		TikiTransitGraph.Node a = trainGraph.addOrMergeNode(0.0, 130.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {0, 129, 0}, 2.0);
		TikiTransitGraph.Node b = trainGraph.addOrMergeNode(30.0, 130.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {30, 129, 0}, 2.0);
		trainGraph.addOrUpdateEdge(a.getId(), b.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 0.6, 30, 129, 0, 30.5, 130.0, 0.5, List.of(), 2.0);
		int[] picked = TikiRouteTrainerLogic.pickNextTarget(
			List.of(new int[] {0, 129, 0}, new int[] {30, 129, 0}, new int[] {80, 140, 20}),
			new int[] {0, 129, 0},
			trainGraph,
			0L
		);
		require(picked != null && picked[0] == 80 && picked[1] == 140 && picked[2] == 20,
			"trainer prefers unlinked Tiki spots over already-linked ones");
	}

	private static void checkPhysicsPathfinderAndAerialRules() {
		// 1. Lobby hop failsafe screen-open suppression: LevelLoadingScreen during LOBBY_HOP or world-change grace is ignored.
		require(TikiLivePlannerLogic.shouldIgnoreScreenOpen(true, 10_000L, 0L, 0L),
			"screen open is ignored during intentional LOBBY_HOP");
		require(TikiLivePlannerLogic.shouldIgnoreScreenOpen(false, 200L, 0L, 0L),
			"screen open is ignored during 500ms ClickGUI close grace");
		require(TikiLivePlannerLogic.shouldIgnoreScreenOpen(false, 12_000L, 0L, 10_500L),
			"screen open is ignored during post-world-change loading grace");
		require(!TikiLivePlannerLogic.shouldIgnoreScreenOpen(false, 20_000L, 0L, 10_000L),
			"unexpected menu open during normal hunting still triggers failsafe");

		// 2. Gravity fall simulation: Minecraft tick physics vy' = (vy - 0.08) * 0.98.
		double drop0 = TikiLivePlannerLogic.simulateGravityDrop(0.0, 0);
		double drop3 = TikiLivePlannerLogic.simulateGravityDrop(0.0, 3);
		double drop6 = TikiLivePlannerLogic.simulateGravityDrop(0.0, 6);
		require(drop0 == 0.0, "0 ticks has 0 gravity drop");
		require(drop3 > 0.20 && drop3 < 0.65, "3 ticks from rest drops ~0.24-0.5 blocks");
		require(drop6 > drop3 + 0.7 && drop6 < 2.1, "6 ticks from rest drops ~1.2-1.8 blocks");
		require(TikiLivePlannerLogic.simulateGravityDrop(-0.5, 3) > drop3 + 1.0,
			"existing downward velocity increases predicted drop");

		// 3. Forward-progress curve advancement: falling 4.5 blocks below waypoint 0 after passing it in Z must STILL advance!
		List<TikiTransitGraph.CurveSample> arc = List.of(
			new TikiTransitGraph.CurveSample(0.0, 145.0, 12.0, 0.0f, -15.0f, 140L),
			new TikiTransitGraph.CurveSample(0.0, 150.0, 24.0, 0.0f, 0.0f, 140L),
			new TikiTransitGraph.CurveSample(0.0, 144.0, 36.0, 0.0f, 20.0f, 140L)
		);
		require(TikiCurveLogic.advanceIndex(arc, 0, 0.0, 140.5, 13.5, 4.8) == 1,
			"passing waypoint 0 along travel axis advances index even after gravity drop");
		require(TikiCurveLogic.advanceIndex(arc, 0, 0.0, 144.0, 22.0, 4.8) >= 1,
			"jumping straight past waypoint 0 toward waypoint 1 advances index");

		// 4. Aerial rotation profile speeds up mid-air turns while respecting RotationConfig bounds & instant mode.
		RotationConfig.Settings base = new RotationConfig.Settings();
		RotationConfig.Settings fast = TikiCurveLogic.aerialRotationSettings(base);
		require(fast.paceMin >= 1.4 && fast.paceMax >= fast.paceMin && fast.paceMax <= RotationConfig.SPEED_HIGH,
			"aerial rotation boosts pace smoothly within valid RotationConfig bounds");
		require(fast.timeMaxMs <= 220.0 && fast.reactionMaxMs == 0.0 && fast.overshootChance == 0.0 && fast.pausesPerSecond == 0.0,
			"aerial rotation eliminates pauses, reaction delay and overshoot while avoiding robotic snaps");
		base.instant = true;
		require(TikiCurveLogic.aerialRotationSettings(base).instant, "aerial rotation preserves instant setting");

		// 5. Physics-verified curve simulation over a synthetic world probe:
		//    Floor at y=130 across x=0..40, tall stone wall at x=18..20 up to y=139, Tiki B at (36, 130, 0).
		//    A direct low ray hits the wall, while an arched Tiki-to-Tiki curve clears the wall and lands on Tiki B!
		EtherwarpMath.Probe canyonProbe = (x, y, z) -> {
			if (y <= 130 && x >= -4 && x <= 44 && z >= -12 && z <= 12) return EtherwarpMath.SOLID;
			if (x >= 18 && x <= 20 && y <= 139 && z >= -12 && z <= 12) return EtherwarpMath.SOLID;
			return EtherwarpMath.PASSABLE;
		};
		TikiLivePlannerLogic.CurveSimResult arched = TikiLivePlannerLogic.simulateCurveOverProbe(
			canyonProbe,
			new TikiTransitGraph.Point3(0.5, 131.0, 0.5),
			new TikiTransitGraph.Point3(36.5, 131.0, 0.5),
			12.0,
			true,
			61.0
		);
		require(arched != null && arched.getHops().size() >= 1 && (arched.getLandsOnGround() || arched.getFinishEtherFloor() != null),
			"physics curve simulator finds a wall-clearing Tiki-to-Tiki arc with verified ground or Etherwarp landing");
		double destX = arched.getFinishEtherFloor() != null ? arched.getFinishEtherFloor()[0] : arched.getFinalPoint().getX();
		require(destX >= 30.0, "simulated curve+Etherwarp destination actually reaches Tiki B past the wall");

		TikiLivePlannerLogic.CurveSimResult pureCurve = TikiLivePlannerLogic.simulateCurveOverProbe(
			canyonProbe,
			new TikiTransitGraph.Point3(0.5, 131.0, 0.5),
			new TikiTransitGraph.Point3(36.5, 131.0, 0.5),
			12.0,
			false,
			61.0
		);
		require(pureCurve != null && pureCurve.getLandsOnGround() && pureCurve.getFinalPoint().getX() >= 30.0,
			"without Etherwarp, physics curve flies completely over the wall and lands on solid ground at Tiki B");

		//    A completely enclosed cave ceiling at y=134 blocks all sky curves -> returns null (never emits blind mid-air curve!).
		EtherwarpMath.Probe enclosedCave = (x, y, z) -> {
			if (y <= 130 || y >= 134) return EtherwarpMath.SOLID;
			if (x >= 10 && x <= 14) return EtherwarpMath.SOLID;
			return EtherwarpMath.PASSABLE;
		};
		TikiLivePlannerLogic.CurveSimResult blocked = TikiLivePlannerLogic.simulateCurveOverProbe(
			enclosedCave,
			new TikiTransitGraph.Point3(0.5, 131.0, 0.5),
			new TikiTransitGraph.Point3(36.5, 131.0, 0.5),
			12.0,
			true,
			61.0
		);
		require(blocked == null, "enclosed cave rejects blind curves instead of emitting broken mid-air hops");

		// 6. Multi-modal plan ranking prefers grounded multi-hop over risky mid-air curve when cost is competitive,
		//    and exact Tiki floor validation rejects unrelated distant nodes.
		TikiLivePlannerLogic.PlanOption multiGround = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND, 0.95, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "walk+ew", 30.0);
		TikiLivePlannerLogic.PlanOption midAirCurve = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.95, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "curve", 30.0);
		require(TikiLivePlannerLogic.pickBest(List.of(midAirCurve, multiGround)) == multiGround,
			"grounded multi-modal plan beats equal-cost mid-air curve for reliability");
		require(TikiLivePlannerLogic.isArrivalNearTiki(36.5, 131.0, 0.5, 36, 130, 2),
			"landing within skull reach of exact target Tiki is accepted");
		require(!TikiLivePlannerLogic.isArrivalNearTiki(10.5, 131.0, 0.5, 36, 130, 2),
			"landing 25 blocks away from target Tiki is rejected");
	}

	private static void checkLagResilienceSpamCombatAndScouting() {
		// 1. Server lag handling for AOTV_HOP: staying motionless at click origin on tick 1 must NEVER count as landed!
		require(!TikiLivePlannerLogic.hasTeleportDeparted(0.0, 140.0, 0.0, 0.05, 140.0, 0.05),
			"motionless player before server teleport packet must not count as departed");
		require(TikiLivePlannerLogic.hasTeleportDeparted(0.0, 140.0, 0.0, 6.5, 142.0, 3.0),
			"moving >2 blocks confirms teleport departed");
		require(TikiLivePlannerLogic.shouldRetryLaggedTeleport(10, 0, 0.15),
			"lagged/eaten click motionless after 10 ticks triggers 1 clean retry");
		require(!TikiLivePlannerLogic.shouldRetryLaggedTeleport(10, 1, 0.15),
			"already retried once does not spam retries infinitely");
		require(!TikiLivePlannerLogic.shouldRetryLaggedTeleport(4, 0, 0.15),
			"does not retry before normal ping window (4 ticks)");
		require(!TikiLivePlannerLogic.shouldRetryLaggedTeleport(12, 0, 4.0),
			"already moved player does not retry click");

		// 2. Smooth continuous AOTV spam cursor advances monotonically with pipelined clicks (maxInFlight >= 2).
		List<TikiTransitGraph.CurveSample> curve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 142.0, 12.0, 0.0f, -20.0f, 100L),
			new TikiTransitGraph.CurveSample(0.0, 148.0, 24.0, 0.0f, -5.0f, 100L),
			new TikiTransitGraph.CurveSample(0.0, 144.0, 36.0, 0.0f, 18.0f, 100L)
		);
		require(TikiCurveLogic.effectiveSweepIndex(0, 1, curve.size()) == 1,
			"after 1st click, sweep cursor immediately leads smoothly toward waypoint 1 without waiting for server lag");
		require(TikiCurveLogic.effectiveSweepIndex(0, 2, curve.size()) == 2,
			"after 2nd click, sweep cursor leads toward final waypoint");
		require(TikiCurveLogic.effectiveSweepIndex(2, 1, curve.size()) == 2,
			"live index ahead of clicks is preserved");
		require(TikiCurveLogic.shouldFireClick(7.0, 10.0, 110L, 95L, 1, 2, 10.0, 4.0, false),
			"pipelined spam allows 2nd click while 1st packet is still in flight");

		// 3. Optimal detour & canyon-pit scoring: straight 2-hop ridge beats deep canyon pit & wide sideways dogleg!
		double straightMidScore = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 140.0, 0.0, 40.0, 146.0, 0.0, 80.0, 142.0, 0.0, true);
		double doglegScore = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 140.0, 0.0, 35.0, 146.0, 48.0, 80.0, 142.0, 0.0, true);
		double canyonPitScore = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 140.0, 0.0, 40.0, 108.0, 0.0, 80.0, 142.0, 0.0, true);
		require(straightMidScore < doglegScore, "straight corridor stepping-stone beats wide sideways dogleg");
		require(straightMidScore < canyonPitScore, "high canyon ridge beats diving down into y=108 canyon pit");

		// 4. Combat hit recovery: if crosshair misses target for >=4 ticks, override standoff to step closer & re-center.
		require(!TikiLivePlannerLogic.shouldStepCloserInCombat(true, 2.9, 0),
			"healthy melee hit keeps natural standoff");
		require(TikiLivePlannerLogic.shouldStepCloserInCombat(true, 2.9, 5),
			"stalled crosshair miss overrides standoff to step cleanly into vanilla hit reach");
		require(!TikiLivePlannerLogic.shouldStepCloserInCombat(true, 1.9, 6),
			"already very close (<=2.15m) does not push inside hitbox even while adjusting aim");
	}

	private static void checkFrontSideLandingCompositeCombatAndAirBlackHole() {
		// 1. Impossible special Tiki coord (-735, 128, 268; base -735, 129, 268) is skipped by macro.
		require(TikiTargetRules.isSkippedTikiCoord(-735, 128, 268), "impossible Tiki at -735,128,268 is skipped");
		require(TikiTargetRules.isSkippedTikiCoord(-735, 129, 268), "base skull coord -735,129,268 is skipped");
		require(TikiTargetRules.isSkippedTikiCoord(-335, 129, 268), "spoken alias -335,129,268 is also skipped");
		require(!TikiTargetRules.isSkippedTikiCoord(-731, 134, 153), "normal Tiki at -731,134,153 is not skipped");

		// 2. Composite Tiki hitbox (co-located Slime/Zombie riding/wrapping the matched Tiki) counts as a valid hit!
		require(TikiTargetRules.isSameCompositeTikiHit(0.25, 0.4, false, false),
			"co-located invisible Slime/Zombie hitbox counts as hitting the same Tiki");
		require(!TikiTargetRules.isSameCompositeTikiHit(3.5, 0.2, false, false),
			"distant unrelated mob is rejected as composite Tiki hit");
		require(!TikiTargetRules.isSameCompositeTikiHit(0.3, 0.2, true, false),
			"real player standing near Tiki is never treated as Tiki hitbox");
		require(!TikiTargetRules.isSameCompositeTikiHit(0.2, 0.5, false, true),
			"armor stand hologram is rejected as melee target");

		// 3. Fast air/open-space Black Hole placement: open air (MISS) and regular blocks are valid; entities & skulls rejected.
		require(TikiTargetRules.isValidBlackHoleAirOrBlockHit(false, false), "open air (MISS) is valid for fast Black Hole placement");
		require(!TikiTargetRules.isValidBlackHoleAirOrBlockHit(true, false), "entity hit is rejected for Black Hole placement");
		require(!TikiTargetRules.isValidBlackHoleAirOrBlockHit(false, true), "interactive skull block is rejected for Black Hole placement");

		// 4. Front-side (Blue) vs back-side (Green) landing selection when approaching from Yellow -> Pink:
		//    Yellow at (0, 140, 0), Pink Tiki at (30, 140, 0).
		//    Blue (in front of Pink) at (27.5, 140, 0) -> 0 deg post-landing turn!
		//    Green (behind Pink) at (32.5, 140, 0) -> 180 deg spin!
		double blueFrontScore = TikiLivePlannerLogic.scoreTikiLanding(
			0.0, 0.0,   // approachFrom XZ (Yellow)
			30.5, 0.5,  // tiki XZ (Pink)
			28.0, 0.5,  // candidate floor XZ (Blue - in front)
			0,          // dy
			3           // all 3 skulls visible
		);
		double greenBackScore = TikiLivePlannerLogic.scoreTikiLanding(
			0.0, 0.0,   // approachFrom XZ (Yellow)
			30.5, 0.5,  // tiki XZ (Pink)
			33.0, 0.5,  // candidate floor XZ (Green - behind)
			0,          // dy
			3           // all 3 skulls visible
		);
		require(blueFrontScore + 4.0 < greenBackScore,
			"front-side Blue landing strongly beats back-side Green landing to avoid 180-deg spin");

		// 5. Close-range natural travel: walking 7m or dropping off a ledge beats crouching for a tiny 7m Etherwarp!
		double tinyEwCost = TikiLivePlannerLogic.etherwarpEffectiveCost(7.0, 0.55);
		double normalEwCost = TikiLivePlannerLogic.etherwarpEffectiveCost(28.0, 0.55);
		require(tinyEwCost > normalEwCost + 0.4, "tiny <10m Etherwarp carries sneak-overhead penalty vs normal Etherwarp");
		TikiLivePlannerLogic.PlanOption tinyEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, tinyEwCost, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 7.0);
		TikiLivePlannerLogic.PlanOption shortWalk = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL, 1.15, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "walk", 7.0);
		require(TikiLivePlannerLogic.pickBest(List.of(tinyEw, shortWalk)) == shortWalk,
			"short natural walk beats crouching for a tiny 7m Etherwarp");
	}

	private static void checkContention() {
		TikiContentionTracker contention = new TikiContentionTracker();
		require(!contention.record(1000L, 120_000L, 3), "1st contention does not hop yet");
		require(!contention.record(20_000L, 120_000L, 3), "2nd contention does not hop yet");
		require(contention.record(40_000L, 120_000L, 3), "3rd contention in window triggers lobby hop");
	}

	private static void checkLobbyHopRules() {
		require("hub".equals(TikiLobbyHopperRules.warpCommand("HUB", "")), "default island is hub");
		require("warp home".equals(TikiLobbyHopperRules.warpCommand("PRIVATE_ISLAND", "")), "Private Island uses warp home");
		require("warp garden".equals(TikiLobbyHopperRules.warpCommand("GARDEN", "")), "Garden uses warp garden");
		require("warp custom_place".equals(TikiLobbyHopperRules.warpCommand("CUSTOM", "/warp custom_place")),
			"Custom command strips leading slash");
		require("torrhus".equals(TikiLobbyHopperRules.TORRHUS_WARP_TARGET), "return warp is torrhus");

		require("m14DB".equals(TikiLobbyHopperRules.extractScoreboardServerId(List.of("SKYBLOCK", "12/06/26 m14DB", "Torrhus Heights"))),
			"extracts server ID from scoreboard date line");
		require(TikiLobbyHopperRules.isSameLobby("mini14DB", "mini14DB"), "identical server IDs match");
		require(TikiLobbyHopperRules.isSameLobby("m14DB", "M14DB"), "case-insensitive match");
		require(!TikiLobbyHopperRules.isSameLobby("m14DB", "m29AA"), "different lobbies do not match");
		require(!TikiLobbyHopperRules.isSameLobby("", "m14DB"), "missing previous ID is not treated as same lobby");
	}

	private static void checkMutualExclusionWiring() {
		try {
			String tiki = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String dojo = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "dojo", "DojoMacro.kt"));
			String killer = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "killer", "AreaKillerTrace.kt"));
			String pathfind = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "navigation", "PathfindMacro.kt"));
			require(tiki.contains("AreaKillerMacro.stop(") && tiki.contains("PathfindMacro.stop(") && tiki.contains("DojoMacro.stop("),
				"TikiMacro must stop AreaKillerMacro, PathfindMacro, and DojoMacro before taking input");
			require(dojo.contains("TikiMacro.stop(") && killer.contains("TikiMacro.stop(") && pathfind.contains("TikiMacro.stop("),
				"DojoMacro, AreaKillerMacro, and PathfindMacro must stop TikiMacro before taking input");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read macro mutual exclusion sources", error);
		}
	}

	private static void checkOverhaulRules() {
		// 1. Leaf-proof landing material check: leaves and thin blocks atop leaves are rejected.
		require(TikiLivePlannerLogic.isForbiddenLandingMaterial(true, false), "leaves must be rejected as landing surface");
		require(TikiLivePlannerLogic.isForbiddenLandingMaterial(false, true), "thin block sitting atop leaves must be rejected");
		require(!TikiLivePlannerLogic.isForbiddenLandingMaterial(false, false), "solid non-leaf floor is allowed");

		// 2. Strict forward-progress explore check (never ping-pong backwards even on open sky).
		require(!TikiLivePlannerLogic.isForwardExploreStep(80.0, 92.0, 4.0, true), "backwards jump rejected in explore");
		require(!TikiLivePlannerLogic.isForwardExploreStep(80.0, 75.0, 0.0, true), "tiny <12m progress rejected without climb");
		require(TikiLivePlannerLogic.isForwardExploreStep(80.0, 62.0, 0.0, false), ">=12m forward progress accepted");
		require(TikiLivePlannerLogic.isForwardExploreStep(80.0, 75.0, 6.0, true), "cave climb >=5m onto open sky accepted with >=4m progress");

		// 3. 2-hop reachability bonus + backwards penalty in scoreVantageStep.
		double twoHopStone = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 130.0, 0.0, 45.0, 135.0, 0.0, 90.0, 135.0, 0.0, true, 61.0);
		double outOf2HopStone = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 130.0, 0.0, 20.0, 135.0, 0.0, 90.0, 135.0, 0.0, true, 61.0);
		double backwardsSkyStone = TikiLivePlannerLogic.scoreVantageStep(
			0.0, 130.0, 0.0, -30.0, 150.0, 0.0, 90.0, 135.0, 0.0, true, 61.0);
		require(twoHopStone < outOf2HopStone, "2-hop-reachable stepping stone beats non-2-hop stone");
		require(twoHopStone < backwardsSkyStone - 50.0, "forward stone strongly beats backwards high-sky stone");

		// 4. Curve pipeline safety: straight segments allow 2 in-flight, turning segments and final hop stay at 1.
		List<TikiTransitGraph.CurveSample> straightArc = List.of(
			new TikiTransitGraph.CurveSample(0.0, 140.0, 12.0, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0.0, 140.0, 24.0, 0f, 0f, 90L)
		);
		List<TikiTransitGraph.CurveSample> sharpTurnArc = List.of(
			new TikiTransitGraph.CurveSample(0.0, 140.0, 12.0, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(12.0, 140.0, 12.0, 0f, 0f, 90L)
		);
		require(TikiCurveLogic.maxPipelineForSegment(straightArc, 0, 0.0, 140.0, 0.0) == 2,
			"straight 2-hop segment allows 2 in-flight");
		require(TikiCurveLogic.maxPipelineForSegment(straightArc, 1, 0.0, 140.0, 12.0) == 1,
			"final curve hop stays strictly 1 in-flight (no N+1 overshoot)");
		require(TikiCurveLogic.maxPipelineForSegment(sharpTurnArc, 0, 0.0, 140.0, 0.0) == 1,
			"90-deg turn segment stays 1 in-flight until teleport lands");

		// 5. Humanized aerial & fast-chain rotation bounds.
		RotationConfig.Settings base = new RotationConfig.Settings();
		RotationConfig.Settings aerial = TikiCurveLogic.aerialRotationSettings(base);
		RotationConfig.Settings chain = TikiCurveLogic.fastChainRotationSettings(base);
		require(aerial.timeMaxMs <= 220.0 && aerial.curveStrength <= 0.45, "aerial rotation completes within 220ms with natural curve");
		require(chain.timeMaxMs <= 265.0 && chain.reactionMaxMs == 0.0, "fast-chain rotation skips reaction delay");

		// 6. Proximity-aware target selection: live Tiki 8m away beats 55m 1-hop Etherwarp; cluster bonus breaks ties.
		TikiLivePlannerLogic.PlanOption nearWalk = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL, 1.54, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "walk", 8.0);
		TikiLivePlannerLogic.PlanOption farEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.72, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 55.0);
		require(TikiLivePlannerLogic.pickBest(List.of(farEw, nearWalk)) == nearWalk,
			"nearby 8m live Tiki beats teleporting 55m away");
		TikiLivePlannerLogic.PlanOption isolated = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.72, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "ew-a", 40.0, 0.0);
		TikiLivePlannerLogic.PlanOption clustered = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.72, List.of(), new TikiTransitGraph.Point3(0, 0, 0), "ew-b", 40.0, 0.24);
		require(TikiLivePlannerLogic.pickBest(List.of(isolated, clustered)) == clustered,
			"cluster bonus prefers Tiki near other live Tikis on ties");

		// 7. Skull right-click 1-tick latch + packet/block-only mixin wiring.
		require(TikiPuzzleExecutor.isClickLatchActive(1000L, 1075L), "skull click latch remains active within 75ms tick window");
		require(!TikiPuzzleExecutor.isClickLatchActive(1080L, 1075L), "skull click latch expires after tick window");
		require(!TikiPuzzleExecutor.isClickLatchActive(1000L, 0L), "cleared skull click latch is inactive");
		try {
			String pktMixin = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "java", "geiler", "addons", "client", "mixin", "ClientPacketListenerMixin.java"));
			String useMixin = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "java", "geiler", "addons", "client", "mixin", "MinecraftDoubleUseFixMixin.java"));
			require(pktMixin.contains("TikiMacro.beforeServerMove()") && pktMixin.contains("TikiMacro.afterServerMove()"),
				"ClientPacketListenerMixin must notify TikiMacro of server teleport confirmations");
			require(useMixin.contains("TikiMacro.shouldCancelSkullItemUse()"),
				"MinecraftDoubleUseFixMixin must support Huntaxe (Block Only) skull right-clicks");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki mixin wiring sources", error);
		}
	}

	private static void checkPass2Fixes() {
		// 1. Lobby hop enforces at least 4000ms wait before returning via /warp torrhus even with legacy saved settings.
		int[] legacyWait = TikiLobbyHopperRules.effectiveReturnWaitBounds(1200, 2500);
		require(legacyWait[0] == 4000 && legacyWait[1] == 4000,
			"lobby hop return pause must floor legacy 1200..2500ms configs to at least 4000ms");
		int[] customWait = TikiLobbyHopperRules.effectiveReturnWaitBounds(4200, 5000);
		require(customWait[0] == 4200 && customWait[1] == 5000,
			"lobby hop return pause preserves configured bounds >= 4000ms");

		// 2. Shortest-path target selection (`pickBestTarget`) chooses closest reachable Tikis cleanly.
		TikiLivePlannerLogic.PlanOption closeWalk = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.CLOSE_NATURAL, 1.50,
			List.of(dummyEdge(-1, TikiTransitGraph.EdgeKind.WALK, 1.50)),
			new TikiTransitGraph.Point3(0, 0, 0), "walk", 10.0);
		TikiLivePlannerLogic.PlanOption farEw1 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.62,
			List.of(dummyEdge(-2, TikiTransitGraph.EdgeKind.ETHERWARP, 0.62)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 45.0);
		require(TikiLivePlannerLogic.pickBestTarget(List.of(farEw1, closeWalk)) == closeWalk,
			"shortest-path target picker prefers 10m walk over 45m Etherwarp");

		TikiLivePlannerLogic.PlanOption near2Step = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND, 1.50,
			List.of(
				dummyEdge(-3, TikiTransitGraph.EdgeKind.WALK, 0.75),
				dummyEdge(-4, TikiTransitGraph.EdgeKind.ETHERWARP, 0.75)),
			new TikiTransitGraph.Point3(0, 0, 0), "walk+ew", 16.0);
		TikiLivePlannerLogic.PlanOption distantEw1 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.62,
			List.of(dummyEdge(-5, TikiTransitGraph.EdgeKind.ETHERWARP, 0.62)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 50.0);
		require(TikiLivePlannerLogic.pickBestTarget(List.of(distantEw1, near2Step)) == near2Step,
			"shortest-path target picker prefers 16m 2-step over 50m Etherwarp");

		TikiLivePlannerLogic.PlanOption clean34Ew1 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.62,
			List.of(dummyEdge(-6, TikiTransitGraph.EdgeKind.ETHERWARP, 0.62)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 34.0);
		TikiLivePlannerLogic.PlanOption messy30Hop3 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND, 2.20,
			List.of(
				dummyEdge(-7, TikiTransitGraph.EdgeKind.ETHERWARP, 0.7),
				dummyEdge(-8, TikiTransitGraph.EdgeKind.ETHERWARP, 0.7),
				dummyEdge(-9, TikiTransitGraph.EdgeKind.WALK, 0.8)),
			new TikiTransitGraph.Point3(0, 0, 0), "ew+ew+walk", 30.0);
		require(TikiLivePlannerLogic.pickBestTarget(List.of(messy30Hop3, clean34Ew1)) == clean34Ew1,
			"shortest-path target picker prefers clean 34m 1-hop Etherwarp over messy 30m 3-hop route");

		TikiLivePlannerLogic.PlanOption inReach = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.ALREADY_IN_REACH, 0.0, List.of());
		require(TikiLivePlannerLogic.pickBestTarget(List.of(closeWalk, inReach)) == inReach,
			"in-reach target always wins immediately");

		// 3. Exploration pit-dive filter & tightened rotation profiles.
		require(TikiLivePlannerLogic.isExplorePitDive(140.0, 143.0, 109.0),
			"explore rejects diving from y=140 into y=109 canyon pit when goal is y=143");
		require(!TikiLivePlannerLogic.isExplorePitDive(140.0, 143.0, 128.0),
			"explore allows normal y=128 ridge steps");
		require(!TikiLivePlannerLogic.isExplorePitDive(140.0, 115.0, 109.0),
			"explore allows descending when unseen goal itself sits low");

		RotationConfig.Settings base = new RotationConfig.Settings();
		RotationConfig.Settings aerial = TikiCurveLogic.aerialRotationSettings(base);
		RotationConfig.Settings fastChain = TikiCurveLogic.fastChainRotationSettings(base);
		require(aerial.timeMaxMs <= 220.0 && aerial.paceMin >= 1.4 && aerial.paceMax <= RotationConfig.SPEED_HIGH,
			"aerial rotation softens snap speed while keeping crisp gravity tracking <= 220ms");
		require(fastChain.timeMaxMs <= 265.0 && fastChain.paceMin >= 1.1 && fastChain.reactionMaxMs == 0.0,
			"fast-chain rotation keeps user-like curve speed while dropping reaction pauses");

		// 4. Source wiring: TikiCurveRunner uses PathWalker (no RouteRunner), aims live eyes (no predictFeet in Etherwarp),
		//    and TikiMacro uses shortest-path pickBestTarget.
		try {
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			require(runner.contains("PathWalker") && !runner.contains("RouteRunner"),
				"TikiCurveRunner must use PathWalker directly instead of RouteRunner");
			int ewStart = runner.indexOf("private fun tickEtherwarp(");
			int ewEnd = runner.indexOf("private fun pickEtherFloor(");
			require(ewStart > 0 && ewEnd > ewStart, "could not locate tickEtherwarp bounds");
			String ewBody = runner.substring(ewStart, ewEnd);
			require(!ewBody.contains("predictFeet("),
				"tickEtherwarp must aim from live crouch eye position rather than predicted future feet");
			require(macro.contains("pickBestTarget("),
				"TikiMacro must select live Tikis using shortest-path pickBestTarget");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki Pass 2 wiring sources", error);
		}
	}

	private static void checkPass3Fixes() {
		// 1. Low-density lobby hop defers whenever a live Tiki is right nearby.
		require(TikiLivePlannerLogic.shouldDeferLowDensityHop(6.5),
			"low-density lobby hop must defer when standing 6.5m from a live Tiki");
		require(TikiLivePlannerLogic.shouldDeferLowDensityHop(28.0),
			"low-density lobby hop must defer up to 28m");
		require(!TikiLivePlannerLogic.shouldDeferLowDensityHop(35.0),
			"low-density lobby hop does not defer when nearest live Tiki is far away");
		require(!TikiLivePlannerLogic.shouldDeferLowDensityHop(Double.POSITIVE_INFINITY),
			"low-density lobby hop runs normally when zero loaded live Tikis exist");

		// 2. Teleport action expansion (`AOTV_CHAIN` expands to curve.size) & target selection.
		List<TikiTransitGraph.CurveSample> fourHops = List.of(
			new TikiTransitGraph.CurveSample(0, 140, 10, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 143, 20, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 144, 30, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 141, 40, 0f, 0f, 90L)
		);
		TikiTransitGraph.Edge fourHopChain = new TikiTransitGraph.Edge(
			-300, -1, -300, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.0,
			0, 0, 0, 0.0, 0.0, 0.0, fourHops, 3.2, 0, 0
		);
		int fiveClicks = TikiLivePlannerLogic.countTeleportActions(
			List.of(fourHopChain, dummyEdge(-301, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55))
		);
		require(fiveClicks == 5, "4-sample AOTV_CHAIN + Etherwarp counts 5 teleport clicks, not 2 edges");

		TikiLivePlannerLogic.PlanOption directEw34 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.55,
			List.of(dummyEdge(-10, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 34.0);
		TikiLivePlannerLogic.PlanOption fiveHopDetour30 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 1.85,
			List.of(fourHopChain, dummyEdge(-301, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55)),
			new TikiTransitGraph.Point3(0, 0, 0), "curve(4+ew)", 30.0);
		require(TikiLivePlannerLogic.pickBestTarget(List.of(fiveHopDetour30, directEw34)) == directEw34,
			"target picker prefers visible 1-click Etherwarp over 5-teleport curve detour");

		// 3. Etherwarp vs open-air AOTV spam decision rules.
		require(TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(55.0, 120.0, false, false),
			"non-open cave areas always prefer Etherwarp over open-air AOTV spam");
		require(TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(24.0, 20.0, true, true),
			"close range (<= 26m) with modest turn prefers direct Etherwarp");
		require(TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(29.0, 25.0, true, true),
			"<= 30m small camera turn with direct 1-hop EW prefers Etherwarp");
		require(!TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(52.0, 85.0, true, true),
			"far range in open sky with large camera turn allows open-air AOTV spam");
		require(!TikiLivePlannerLogic.shouldPreferEtherwarpOverSpam(42.0, 60.0, true, false),
			"far range in open sky without direct 1-hop EW allows open-air AOTV spam");

		List<TikiTransitGraph.CurveSample> threeHops = fourHops.subList(0, 3);
		TikiTransitGraph.Edge threeHopChain = new TikiTransitGraph.Edge(
			-302, -1, -302, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 0.48,
			0, 0, 0, 0.0, 0.0, 0.0, threeHops, 3.2, 0, 0
		);
		TikiLivePlannerLogic.PlanOption openSpam50 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.63,
			List.of(threeHopChain),
			new TikiTransitGraph.Point3(0, 0, 0), "curve-direct(3+land)", 50.0);
		TikiLivePlannerLogic.PlanOption twoHopEw50 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2, 1.16,
			List.of(
				dummyEdge(-20, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55),
				dummyEdge(-21, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55)),
			new TikiTransitGraph.Point3(0, 0, 0), "plan(ew+ew)", 50.0);
		require(TikiLivePlannerLogic.pickBest(List.of(twoHopEw50, openSpam50), true) == openSpam50,
			"long-range open sky picks clean 3-click AOTV spam over 2-hop Etherwarp");

		// 4. Landing tile randomization avoids repeating the exact same floor consecutively.
		List<Long> tiles = List.of(101L, 102L, 103L, 104L);
		Random rng = new Random(42L);
		Set<Long> seenFirst = new HashSet<>();
		Long prev = 101L;
		for (int i = 0; i < 6; i++) {
			List<Long> ordered = TikiLivePlannerLogic.orderLandingCandidatesWithVariation(tiles, prev, rng);
			require(ordered.size() == tiles.size() && new HashSet<>(ordered).equals(new HashSet<>(tiles)),
				"randomized landing order preserves all candidates");
			require(!ordered.get(0).equals(prev),
				"randomized landing order avoids repeating immediately previous tile");
			prev = ordered.get(0);
			seenFirst.add(prev);
		}
		require(seenFirst.size() >= 2, "repeated Tiki A -> Tiki B trips visit varied landing blocks");

		// 5. Pass 3 + 3b source wiring (live falling eye tracking, airborne platform fallback, hop deferral, pre-sneak, open-air check).
		try {
			String look = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "rotation", "LookControl.kt"));
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String probes = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiTerrainProbes.kt"));
			require(look.contains("WARP_POINT") && look.contains("fun lookAtWarpPoint("),
				"LookControl must expose live falling-eye WARP_POINT aim mode");
			require(runner.contains("lookAtWarpPoint(") && runner.contains("airAccept") && runner.contains("chainLastClickMs >= 45L"),
				"TikiCurveRunner must use lookAtWarpPoint, airAccept platform acceptance, and 45ms pre-sneak handoff");
			require(macro.contains("shouldBlockLobbyHop(") && macro.contains("recordTikiLanding("),
				"TikiMacro must gate low-density hops near live Tikis and record landing tiles");
			require(probes.contains("isOpenAirWaypoint(") && probes.contains("recordTikiLanding("),
				"TikiTerrainProbes must verify open-air AOTV waypoints and track landing variation");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki Pass 3 wiring sources", error);
		}
	}

	private static void checkPass4Fixes() {
		// 1. Etherwarp distance cap: <=30m normal/upward/cluttered, up to 44m downward from above or open flat terrain.
		require(TikiLivePlannerLogic.effectiveMaxEtherwarpDist(130.0, 140.0, false, 61.0) == 30.0,
			"upward/cluttered Etherwarp caps at 30 blocks");
		require(TikiLivePlannerLogic.effectiveMaxEtherwarpDist(135.0, 134.0, false, 61.0) == 30.0,
			"non-open terrain Etherwarp caps at 30 blocks");
		require(TikiLivePlannerLogic.effectiveMaxEtherwarpDist(150.0, 134.0, true, 61.0) == 44.0,
			"downward Etherwarp from above allows up to 44 blocks");
		require(TikiLivePlannerLogic.effectiveMaxEtherwarpDist(136.0, 135.0, true, 38.0) == 38.0,
			"flat open Etherwarp respects configured item reach below 44 blocks");

		// 2. Lobby hop guards: never warp back out immediately (<15s), with unseen Tikis, or with >= 2 live Tikis.
		require(TikiLivePlannerLogic.shouldBlockLobbyHop(0, 2, Double.POSITIVE_INFINITY, false, 5_000L, 0),
			"new lobby grace window (<15s) blocks instant warp back");
		require(TikiLivePlannerLogic.shouldBlockLobbyHop(1, 2, 100.0, false, 30_000L, 5),
			"unseen Tikis remaining blocks low-density lobby hop");
		require(TikiLivePlannerLogic.shouldBlockLobbyHop(2, 2, 100.0, false, 30_000L, 0),
			"2 live Tikis in lobby blocks hop even when hopMinTikis=2");
		require(TikiLivePlannerLogic.shouldBlockLobbyHop(1, 2, 25.0, true, 30_000L, 0),
			"reachable nearby live Tiki blocks low-density hop");
		require(!TikiLivePlannerLogic.shouldBlockLobbyHop(0, 2, Double.POSITIVE_INFINITY, false, 20_000L, 0),
			"empty explored lobby after 20s permits lobby hop");

		// 3. Standing range & island centroid for right-click center exploration.
		require(!TikiLivePlannerLogic.isGoodTikiStandDistance(0.85) && !TikiLivePlannerLogic.isGoodTikiStandDistance(4.1),
			"0.85m (cramped) and 4.1m (too far) are outside ideal Tiki standing range");
		require(TikiLivePlannerLogic.isGoodTikiStandDistance(2.35),
			"2.35m sits cleanly in ideal Tiki standing range");
		double tooCloseScore = TikiLivePlannerLogic.scoreTikiLanding(0, 0, 10, 10, 9.2, 10, 0, 3);
		double idealScore = TikiLivePlannerLogic.scoreTikiLanding(0, 0, 10, 10, 7.6, 10, 0, 3);
		double tooFarScore = TikiLivePlannerLogic.scoreTikiLanding(0, 0, 10, 10, 6.0, 10, 0, 3);
		require(idealScore < tooCloseScore && idealScore < tooFarScore,
			"scoreTikiLanding ranks 2.4m ideal front spot strictly ahead of <1.35m cramped or >3.35m far edge");

		TikiTransitGraph.Point3 center = TikiLivePlannerLogic.computeIslandCenter(
			List.of(new int[] { -700, 130, 180 }, new int[] { -600, 140, 260 }), 24.0);
		require(Math.abs(center.getX() + 649.5) < 1.0 && center.getY() >= 158.0 && Math.abs(center.getZ() - 220.5) < 1.0,
			"computeIslandCenter returns elevated Torrhus centroid");

		// 4. Route selector prefers open-air right-click AOTV over consecutive ew+ew chains.
		List<TikiTransitGraph.CurveSample> hops2 = List.of(
			new TikiTransitGraph.CurveSample(0, 142, 12, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 142, 24, 0f, 0f, 90L)
		);
		TikiLivePlannerLogic.PlanOption openCurve32 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.42,
			List.of(new TikiTransitGraph.Edge(-300, -1, -300, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 0.42,
				0, 0, 0, 0.0, 0.0, 0.0, hops2, 3.2, 0, 0)),
			new TikiTransitGraph.Point3(0, 0, 0), "curve-direct(2+land)", 32.0);
		TikiLivePlannerLogic.PlanOption doubleEw32 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_2, 1.15,
			List.of(
				dummyEdge(-20, TikiTransitGraph.EdgeKind.ETHERWARP, 0.55),
				dummyEdge(-21, TikiTransitGraph.EdgeKind.ETHERWARP, 0.60)),
			new TikiTransitGraph.Point3(0, 0, 0), "plan(ew+ew)", 32.0);
		require(TikiLivePlannerLogic.pickBest(List.of(doubleEw32, openCurve32), true) == openCurve32,
			"pickBest prefers open-air AOTV spam over chained ew+ew");

		// 5. Guided trainer prioritizes live available Tikis so training earns shards while recording.
		List<int[]> allSpots = List.of(
			new int[] { -700, 135, 200 },
			new int[] { -640, 138, 220 },
			new int[] { -590, 140, 260 }
		);
		List<int[]> liveSpots = List.of(new int[] { -640, 138, 220 }, new int[] { -590, 140, 260 });
		TikiRouteTrainerLogic.PickedTarget livePick = TikiRouteTrainerLogic.pickNextAvailableTarget(
			liveSpots, allSpots, new int[] { -700, 135, 200 }, -655.0, 138.0, 215.0, null, 42L);
		require(livePick != null && livePick.isLive() && livePick.getCoord()[0] == -640,
			"trainer picks nearest live Tiki first when available");
		TikiRouteTrainerLogic.PickedTarget scoutPick = TikiRouteTrainerLogic.pickNextAvailableTarget(
			List.of(), allSpots, new int[] { -700, 135, 200 }, -655.0, 138.0, 215.0, null, 42L);
		require(scoutPick != null && !scoutPick.isLive(),
			"trainer falls back cleanly to scouting when zero live Tikis are loaded");

		// 6. Pass 4 source wiring across probes, planner, runner, puzzle executor, macro, and trainer.
		try {
			String probes = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiTerrainProbes.kt"));
			String planner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLivePlanner.kt"));
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String walkCtrl = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiWalkController.kt"));
			String puzzle = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiPuzzleExecutor.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String trainer = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiRouteTrainer.kt"));

			require(probes.contains("hasComfortableEtherVisibility(") && !probes.contains("rayAim"),
				"TikiTerrainProbes must check angular visibility cone without 2-pixel rayAim edge bypasses");
			require(planner.contains("walkDist <= 1.15"),
				"TikiLivePlanner must include right-click center AOTV exploration and skip zero-distance walk tiles");
			require(!runner.contains("HopPlanner.planToward") && runner.contains("pickOpenAirAotvBounceAim") &&
					(runner.contains("walkStuckTicks") || walkCtrl.contains("walkStuckTicks")) && runner.contains("fallStartY"),
				"TikiCurveRunner must recover via AOTV bounce (no rescue EW), detect wall stalls, and stabilize fall onset");
			require(puzzle.contains("standAdjustTicks"),
				"TikiPuzzleExecutor must smoothly step closer/back without jumping when slightly far/cramped");
			require(macro.contains("activeWalkPathPoints()") && macro.contains("COLOR_EDGE_ETHER"),
				"TikiMacro must render color-coded committed path edges, curve waypoints, and active target marker");
			require(trainer.contains("pickNextAvailableTarget(") && trainer.contains("scanLoadedLiveCoords("),
				"TikiRouteTrainer must target live Tikis first during training");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki Pass 4 wiring sources", error);
		}
	}

	private static void checkPass5Fixes() {
		// 1. Explore pit-dive blocks deep canyon drops (e.g. y=102) even from low spawn y=123.
		require(TikiLivePlannerLogic.isExplorePitDive(123.0, 136.0, 102.0),
			"explore rejects diving to y=102 pit from spawn y=123 when goal ridge is y=136");

		// 2. Dynamic AOTV hop budget scales with total distance so full paths plan upfront.
		require(TikiLivePlannerLogic.computeMaxCurveHops(95.0, 12.0) >= 8,
			"95m open-air travel budgets >= 8 AOTV hops instead of cutting off at 48m");
		require(TikiLivePlannerLogic.computeMaxCurveHops(25.0, 12.0) <= 5,
			"25m travel keeps compact AOTV hop cap");

		// 3. Long-range 75m open-air 6-hop curve stays competitive over chained multi-hop Etherwarps, while 30m 5-hop detour still loses.
		List<TikiTransitGraph.CurveSample> sixHops = List.of(
			new TikiTransitGraph.CurveSample(0, 145, 12, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 152, 24, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 155, 36, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 153, 48, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 148, 60, 0f, 0f, 90L),
			new TikiTransitGraph.CurveSample(0, 143, 72, 0f, 0f, 90L)
		);
		TikiTransitGraph.Edge sixHopChain = new TikiTransitGraph.Edge(
			-300, -1, -300, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.0,
			0, 0, 0, 0.0, 0.0, 0.0, sixHops, 3.2, 0, 0);
		TikiLivePlannerLogic.PlanOption openCurve75 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 1.05,
			List.of(sixHopChain),
			new TikiTransitGraph.Point3(0, 0, 0), "curve-arch_high(6+land)", 75.0);
		TikiLivePlannerLogic.PlanOption tripleEw75 = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.MULTI_MODAL_GROUND, 2.25,
			List.of(
				dummyEdge(-20, TikiTransitGraph.EdgeKind.ETHERWARP, 0.70),
				dummyEdge(-21, TikiTransitGraph.EdgeKind.ETHERWARP, 0.75),
				dummyEdge(-22, TikiTransitGraph.EdgeKind.ETHERWARP, 0.80)),
			new TikiTransitGraph.Point3(0, 0, 0), "plan(ew+ew+ew)", 75.0);
		require(TikiLivePlannerLogic.pickBest(List.of(tripleEw75, openCurve75), true) == openCurve75,
			"75m open-air 6-hop curve beats 3-hop Etherwarp chain in open canyon");

		// 4. Tiered live-first training selection + anti-flip-flop pivot rules.
		List<int[]> all = List.of(
			new int[] { -700, 135, 200 },
			new int[] { -640, 138, 220 },
			new int[] { -590, 140, 260 }
		);
		TikiRouteTrainerLogic.PickedTarget rememberedLive = TikiRouteTrainerLogic.pickNextAvailableTarget(
			List.of(), List.of(new int[] { -590, 140, 260 }), List.of(new int[] { -700, 135, 200 }),
			all, null, -695.0, 135.0, 200.0, null, 42L);
		require(rememberedLive != null && rememberedLive.isLive() && rememberedLive.getCoord()[0] == -590,
			"trainer remembers loaded/seen LIVE Tikis across chunks instead of picking empty spots");

		TikiRouteTrainerLogic.PickedTarget unseenNext = TikiRouteTrainerLogic.pickNextAvailableTarget(
			List.of(), List.of(), List.of(new int[] { -640, 138, 220 }),
			all, null, -695.0, 135.0, 200.0, null, 42L);
		require(unseenNext != null && !unseenNext.isLive() && unseenNext.getCoord()[0] == -640,
			"trainer scouts unseen pedestals before revisiting known empty spots");

		require(!TikiRouteTrainerLogic.shouldPivotTarget(true, 5, 40.0, 3000L, true),
			"live trainer target ignores <10-tick chunk-load flicker");
		require(TikiRouteTrainerLogic.shouldPivotTarget(true, 10, 40.0, 3000L, true),
			"live trainer target pivots cleanly once confirmed missing >=10 ticks");
		require(!TikiRouteTrainerLogic.shouldPivotTarget(false, 0, 12.0, 3000L, true),
			"scout target stays locked when already within 18m");
		require(!TikiRouteTrainerLogic.shouldPivotTarget(false, 0, 45.0, 800L, true),
			"scout target stays locked during first 1.5s settle");
		require(TikiRouteTrainerLogic.shouldPivotTarget(false, 0, 45.0, 2000L, true),
			"scout target pivots to distant live Tiki once >=1.5s settled and >18m away");

		// 5. Tiki Helper tracer overrides cleanly to the training target while training is active.
		net.minecraft.core.BlockPos trainPos = new net.minecraft.core.BlockPos(-640, 138, 220);
		net.minecraft.core.BlockPos livePos = new net.minecraft.core.BlockPos(-700, 135, 200);
		require(trainPos.equals(geiler.addons.client.module.impl.TikiHelperModule.resolveTracerTarget(trainPos, livePos)),
			"TikiHelper tracer points to active training target while training");
		require(livePos.equals(geiler.addons.client.module.impl.TikiHelperModule.resolveTracerTarget(null, livePos)),
			"TikiHelper tracer falls back to closest live Tiki when not training");

		// 6. Pass 5 source wiring checks across probes, planner, runner, macro, trainer, and helper.
		try {
			String probes = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiTerrainProbes.kt"));
			String planner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLivePlanner.kt"));
			String navigator = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLiveNavigator.kt"));
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String trainer = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiRouteTrainer.kt"));
			String helper = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "module", "impl", "TikiHelperModule.kt"));

			require(probes.contains("isNotTrappedFloor(") && probes.contains("PathSearch.Status.RUNNING"),
				"TikiTerrainProbes must filter trapped pits and run sliced PathSearch to completion");
			require((planner.contains("computeMaxCurveHops(") || navigator.contains("computeMaxCurveHops(")) && planner.contains("bestGoalSuffix"),
				"TikiLivePlanner / TikiLiveNavigator must budget full-distance AOTV curves and bridge caves into open-air flights");
			require(runner.contains("activeChainIndex()") && runner.contains("edge.id > 0") && runner.contains("chainInFlight == 0"),
				"TikiCurveRunner must avoid ground append on synthetic chains and settle cleanly after final click");
			require(macro.contains("isTraining -> null"),
				"TikiMacro must hide recorded route lines during Tiki training");
			require(trainer.contains("TikiLobbyState") && trainer.contains("shouldPivotTarget("),
				"TikiRouteTrainer must persist lobby spot state and lock targets against flicker");
			require(helper.contains("TikiRouteTrainer.activeTarget()") && helper.contains("resolveTracerTarget("),
				"TikiHelperModule must override tracer target to the active training beacon");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki Pass 5 wiring sources", error);
		}
	}

	private static void checkPass6Fixes() {
		// 1. Overhang escape arc builder + probe simulation (Screenshot 4 mushroom cap: standing at y=130 under cap y=138..139, goal y=140).
		TikiTransitGraph.Point3 underStart = new TikiTransitGraph.Point3(0.5, 130.0, 0.5);
		TikiTransitGraph.Point3 roofGoal = new TikiTransitGraph.Point3(0.5, 140.0, 0.5);
		List<TikiLivePlannerLogic.ArcCandidate> escapeArcs = TikiLivePlannerLogic.buildOverhangEscapeArcs(underStart, roofGoal, 12.0);
		require(escapeArcs.size() >= 8, "overhang escape builder generates >= 8 directional out->up->in arcs");

		EtherwarpMath.Probe mushroomProbe = (x, y, z) -> {
			if (y < 129) return EtherwarpMath.SOLID;
			if (y >= 138 && y <= 139 && Math.abs(x) <= 2 && Math.abs(z) <= 2) return EtherwarpMath.SOLID;
			if (y <= 137 && x == 0 && z == 0 && y >= 130) return EtherwarpMath.PASSABLE;
			return EtherwarpMath.PASSABLE;
		};
		TikiLivePlannerLogic.CurveSimResult escapeSim = TikiLivePlannerLogic.simulateOverhangEscapeOverProbe(
			mushroomProbe, underStart, roofGoal, 12.0, true, 61.0);
		require(escapeSim != null && escapeSim.getHops().size() >= 2,
			"overhang escape sim finds multi-click open-air route around mushroom cap without ceiling phasing");
		require(escapeSim.getHops().get(0).getY() <= 137.0,
			"first overhang escape hop clears out from under the roof below ceiling height");

		// 2. 8-10 CPS AOTV pipeline depth scales cleanly by turn angle (3 on straight, 2 on moderate curve, 1 on sharp/final).
		List<TikiTransitGraph.CurveSample> straightCurve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 140.0, 12.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(0.0, 142.0, 24.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(0.0, 143.0, 36.0, 0f, 0f, 95L)
		);
		require(TikiCurveLogic.maxPipelineForSegment(straightCurve, 0, 0.0, 138.0, 0.0) == 3,
			"straight multi-hop open-air segment allows 3 in-flight pipelined clicks for 8-10 CPS");

		List<TikiTransitGraph.CurveSample> moderateCurve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 140.0, 12.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(8.0, 140.0, 22.0, 0f, 0f, 95L)
		);
		require(TikiCurveLogic.maxPipelineForSegment(moderateCurve, 0, 0.0, 138.0, 0.0) == 2,
			"moderate ~35 deg curve allows 2 in-flight pipelined clicks");

		List<TikiTransitGraph.CurveSample> sharpCurve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 140.0, 12.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(12.0, 140.0, 12.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(12.0, 140.0, 0.0, 0f, 0f, 95L)
		);
		require(TikiCurveLogic.maxPipelineForSegment(sharpCurve, 1, 0.0, 140.0, 12.0) == 1,
			"sharp 90 deg corner clamps pipeline to 1 in-flight");
		require(TikiCurveLogic.maxPipelineForSegment(straightCurve, 2, 0.0, 142.0, 24.0) == 1,
			"final hop clamps pipeline to 1 in-flight");

		// 3. Eye-height aim helper matches planner vector on ground and compensates falling velocity in air.
		TikiTransitGraph.Point3 groundAim = TikiCurveLogic.computeEyeAimTarget(10.0, 145.0, 20.0, 1.62, 0.0, false);
		require(Math.abs(groundAim.getY() - 146.62) < 1.0E-6,
			"grounded curve aim targets exact destination eye height (feet + 1.62) instead of 0.75/1.15 bias");
		TikiTransitGraph.Point3 fallingAim = TikiCurveLogic.computeEyeAimTarget(10.0, 145.0, 20.0, 1.62, -0.35, true);
		require(fallingAim.getY() > 146.62 && fallingAim.getY() <= 147.48,
			"falling curve aim smoothly compensates downward velocity");

		// 4. Pre-plan reusability rules (tightened 2.0m combat drift tolerance in v3).
		require(TikiLivePlannerLogic.isPrePlanReusable(100.0, 140.0, 200.0, 101.5, 140.0, 200.8, true, false, 3_500L),
			"pre-planned route within 2.0m for live uncontested Tiki is reusable");
		require(!TikiLivePlannerLogic.isPrePlanReusable(100.0, 140.0, 200.0, 102.5, 140.0, 200.0, true, false, 3_500L),
			"pre-planned route is invalidated if player moved > 2.0m away");
		require(!TikiLivePlannerLogic.isPrePlanReusable(100.0, 140.0, 200.0, 100.5, 140.0, 200.0, false, false, 1_500L),
			"pre-planned route is invalidated if target Tiki disappeared");
		require(!TikiLivePlannerLogic.isPrePlanReusable(100.0, 140.0, 200.0, 100.5, 140.0, 200.0, true, true, 1_500L),
			"pre-planned route is invalidated if target is on cooldown");

		// 5. Pass 6 source wiring across InstantTransmission, TikiPrePlanner, TikiLivePlanner, TikiTerrainProbes, TikiCurveRunner, and TikiMacro.
		try {
			String it = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "sim", "InstantTransmission.kt"));
			String pre = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiPrePlanner.kt"));
			String probes = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiTerrainProbes.kt"));
			String planner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLivePlanner.kt"));
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));

			require(it.contains("uy > 0.05") && it.contains("HEAD"),
				"InstantTransmission must block upward ceiling phasing and check head clearance");
			require(pre.contains("class TikiPrePlanner") && pre.contains("planOverhangEscapeAotv("),
				"TikiPrePlanner must provide multi-tick pre-planning and overhang escape routing");
			require(probes.contains("allowLateralBypass") && probes.contains("landStand.distanceTo(fromFeet) < 6.5"),
				"TikiTerrainProbes must support lateral pillar-bypass vantages and reject micro-AOTV hops");
			require(planner.contains("SearchBudget") && planner.contains("planOverhangEscapeAotv("),
				"TikiLivePlanner must share deep SearchBudget and overhang-escape fallback");
			require(runner.contains("chainPredictedPos") && runner.contains("tp-verify") && runner.contains("turnFirst("),
				"TikiCurveRunner must pipeline from predicted pos, log tp-verify telemetry, and use turnFirst on walks");
			require(macro.contains("prePlanner.step(") && macro.contains("recentTeleportVerifications()"),
				"TikiMacro must pre-plan during puzzle/combat and render tp-verify pathfinder debug markers");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Tiki Pass 6 wiring sources", error);
		}
	}

	/** WP1: look dead zone, close-range exact look, width-sweeping walk probes, freecam key ignoring. */
	private static void checkWp1LookWallFreecam() {
		require(!TikiCurveLogic.shouldRetargetLook(3.0, 1.0), "small yaw change at close range is ignored");
		require(!TikiCurveLogic.shouldRetargetLook(-5.9, 1.9), "negative small yaw change at close range is ignored");
		require(TikiCurveLogic.shouldRetargetLook(3.0, 2.5), "small yaw change beyond 2 blocks still retargets");
		require(TikiCurveLogic.shouldRetargetLook(8.0, 1.0), "large yaw change at close range retargets");
		require(TikiCurveLogic.shouldRetargetLook(6.0, 1.0), "6 degrees is not inside the dead zone");
		require(TikiCurveLogic.WALK_STUCK_FALLBACK_TICKS == 6, "first stuck detection is 6 ticks");

		double[] lanes = TikiCurveLogic.sweepLanes(0.0, 0.0, 4.0, 0.0, 0.3);
		require(lanes.length == 12, "three lanes of four values");
		require(Math.abs(lanes[1] + 0.3) < 1.0E-9 && Math.abs(lanes[5]) < 1.0E-9 && Math.abs(lanes[9] - 0.3) < 1.0E-9,
			"lanes sit at -0.3, 0 and +0.3 across the walk direction");
		require(lanes[0] == 0.0 && lanes[2] == 4.0 && lanes[10] == 4.0, "lanes run from start to end along the walk");
		double[] diag = TikiCurveLogic.sweepLanes(0.0, 0.0, 3.0, 3.0, 0.3);
		double width = Math.hypot(diag[8] - diag[0], diag[9] - diag[1]);
		require(Math.abs(width - 0.6) < 1.0E-9, "diagonal lanes are 0.6 apart");
		double[] still = TikiCurveLogic.sweepLanes(1.0, 2.0, 1.0, 2.0, 0.3);
		for (double v : still) require(!Double.isNaN(v), "zero-length sweep has no NaN");

		require(TikiCurveLogic.shouldIgnoreMovementKeys(true, true, false), "freecam ignores movement keys");
		require(TikiCurveLogic.shouldIgnoreMovementKeys(true, false, true), "freelook ignores movement keys");
		require(!TikiCurveLogic.shouldIgnoreMovementKeys(true, false, false), "no camera mode: movement keys count");
		require(!TikiCurveLogic.shouldIgnoreMovementKeys(false, true, true), "setting off: movement keys count");

		Set<String> atStart = new HashSet<>();
		require(geiler.addons.client.macros.dojo.DojoInputWatch.check(Set.of("key.back"), atStart, true) == null,
			"movement key is ignored under freecam");
		require(geiler.addons.client.macros.dojo.DojoInputWatch.check(Set.of("key.back"), atStart, false) == null,
			"a movement key held through freecam counts only after release");
		require("key.attack".equals(geiler.addons.client.macros.dojo.DojoInputWatch.check(Set.of("key.back", "key.attack"), atStart, true)),
			"attack still counts under freecam");
		require(geiler.addons.client.macros.dojo.DojoInputWatch.check(Set.of(), atStart, false) == null && atStart.isEmpty(), "release clears");
		require("key.back".equals(geiler.addons.client.macros.dojo.DojoInputWatch.check(Set.of("key.back"), atStart, false)),
			"movement key pressed again without freecam stops the macro");
	}

	/** WP2: recorded-route repair around a new blocker, route joining, explore chain rules, planner deadlines. */
	private static void checkWp2RouteRepairExploreDeadline() {
		// Blocked-hop rule and accept rule (BLOCK_SLACK = 2.5m).
		require(TikiRouteRepairLogic.isBlocked(5.0, 8.0), "travelled 3 short of planned is blocked");
		require(!TikiRouteRepairLogic.isBlocked(6.0, 8.0), "within 2.5 of planned is not blocked");
		require(TikiRouteRepairLogic.acceptsLanding(1.5) && !TikiRouteRepairLogic.acceptsLanding(1.6), "landing tolerance is 1.5");
		require(TikiRouteRepairLogic.hopCountOk(6, 7) && TikiRouteRepairLogic.hopCountOk(6, 5) && !TikiRouteRepairLogic.hopCountOk(6, 8),
			"hop count stays within one of the recorded count");

		// Offset order: lateral 2 both sides, up 2, lateral 4 both sides, up 4, lateral 6 both sides.
		List<TikiRouteRepairLogic.Offset> offs = TikiRouteRepairLogic.candidateOffsets();
		double[][] expect = {{2, 0}, {-2, 0}, {0, 2}, {4, 0}, {-4, 0}, {0, 4}, {6, 0}, {-6, 0}};
		require(offs.size() == expect.length, "eight repair offsets");
		for (int i = 0; i < expect.length; i++) {
			require(offs.get(i).getLateral() == expect[i][0] && offs.get(i).getUp() == expect[i][1], "offset order index " + i);
		}
		double[] sh = TikiRouteRepairLogic.shifted(20.0, 70.0, 0.0, 1.0, 0.0, new TikiRouteRepairLogic.Offset(4.0, 2.0));
		require(Math.abs(sh[0] - 20.0) < 1.0E-9 && Math.abs(sh[1] - 72.0) < 1.0E-9 && Math.abs(sh[2] - 4.0) < 1.0E-9,
			"shift is perpendicular to travel (+x travel -> +z lateral) and up");

		// A tree column at (15, 0) radius 1.5 blocks the straight 10 -> 20 hop; a +4 lateral shift clears it.
		TikiRouteRepairLogic.HopTracer tree = treeTracer(15.0, 0.0, 1.5);
		List<TikiTransitGraph.CurveSample> chain = List.of(
			new TikiTransitGraph.CurveSample(10.0, 70.0, 0.0, 0f, 0f, 100L),
			new TikiTransitGraph.CurveSample(20.0, 70.0, 0.0, 0f, 0f, 100L),
			new TikiTransitGraph.CurveSample(30.0, 70.0, 0.0, 0f, 0f, 100L));
		TikiRouteRepairLogic.Outcome fixed = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, tree);
		require(fixed.getSamples() != null && fixed.getRepairs().size() == 1, "one hop repaired");
		require(fixed.getRepairs().get(0).getHop() == 1 && fixed.getRepairs().get(0).getOffset().getLateral() == 4.0,
			"hop 1 repaired with the first offset that clears (lateral 4)");
		require(fixed.getSamples().size() == 3 && Math.abs(fixed.getSamples().get(1).getZ() - 4.0) < 1.0E-6, "repaired sample sits 4 to the side");
		require(Math.abs(fixed.getSamples().get(2).getX() - 30.0) < 1.0E-9, "later hops keep the recorded curve");

		TikiRouteRepairLogic.Outcome clean = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, treeTracer(15.0, 50.0, 1.5));
		require(clean.getSamples() == chain && clean.getRepairs().isEmpty(), "an unblocked chain is returned untouched");
		TikiRouteRepairLogic.Outcome wall = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, treeTracer(15.0, 0.0, 30.0));
		require(wall.getSamples() == null && wall.getFailedHop() == 0, "no offset clears a wide wall: the first blocked hop is reported");
		require(wall.getFailNote().startsWith("no_hop") || wall.getFailNote().contains("planned="), "a failed hop carries a note for the log");

		// A clean recording launched from its own start spot keeps its first hop ONLY if live clearance >= 6.0 m
		// (never blindly overrides a solid pillar hit < 6.0 m or null margin-blocked hop!).
		TikiRouteRepairLogic.HopTracer startPartialClear = (px, py, pz, airborne, ax, ay, az) -> {
			if (Math.abs(px) < 1.0E-9 && Math.abs(pz) < 1.0E-9) {
				// Stopped at 7.0 m (short of 10 m - 2.5 slack, so isBlocked=true, yet >= 6.0 m trust floor).
				return new TikiRouteRepairLogic.Hop(px, py, pz, px + 7.0, py, pz, 0f, 0f);
			}
			return new TikiRouteRepairLogic.Hop(px, py, pz, ax, ay, az, 0f, 0f);
		};
		TikiRouteRepairLogic.Outcome trusted = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, startPartialClear, true);
		require(trusted.getSamples() == chain && trusted.getTrustedHop() == 0, "trusted first hop with >= 6.0m clearance is kept");
		TikiRouteRepairLogic.HopTracer startPillarHit = (px, py, pz, airborne, ax, ay, az) -> {
			if (Math.abs(px) < 1.0E-9 && Math.abs(pz) < 1.0E-9) {
				return new TikiRouteRepairLogic.Hop(px, py, pz, px + 3.0, py, pz, 0f, 0f);
			}
			return new TikiRouteRepairLogic.Hop(px, py, pz, ax, ay, az, 0f, 0f);
		};
		TikiRouteRepairLogic.Outcome pillarBlocked = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, startPillarHit, true);
		require(pillarBlocked.getSamples() == null && pillarBlocked.getTrustedHop() == -1,
			"trustFirstHop must NEVER blindly override a < 6.0m solid pillar hit");
		TikiRouteRepairLogic.HopTracer startBlocked = (px, py, pz, airborne, ax, ay, az) -> {
			if (Math.abs(px) < 1.0E-9 && Math.abs(pz) < 1.0E-9) return null;
			return new TikiRouteRepairLogic.Hop(px, py, pz, ax, ay, az, 0f, 0f);
		};
		TikiRouteRepairLogic.Outcome nullTrusted = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, startBlocked, true);
		require(nullTrusted.getSamples() == null && nullTrusted.getTrustedHop() == -1,
			"trustFirstHop must NEVER override a null / margin-obstructed first hop");
		TikiRouteRepairLogic.Outcome distrusted = TikiRouteRepairLogic.repairChain(0.0, 70.0, 0.0, false, chain, 12.0, startBlocked, false);
		require(distrusted.getSamples() == null && distrusted.getFailedHop() == 0 && distrusted.getTrustedHop() == -1, "without trust the hop stays blocked");
		require(TikiRouteRepairLogic.trustsRecordedLaunch(2.2, 3, 0) && !TikiRouteRepairLogic.trustsRecordedLaunch(2.8, 3, 0)
			&& !TikiRouteRepairLogic.trustsRecordedLaunch(0.2, 3, 1) && !TikiRouteRepairLogic.trustsRecordedLaunch(0.2, 0, 0),
			"trust needs the recorded launch spot (2.5 blocks) and a route that worked and never failed");

		// Joining a recorded route part-way.
		require(TikiRouteRepairLogic.joinRouteAtNode(5, k -> k >= 2) == 2, "join at the first reachable node");
		require(TikiRouteRepairLogic.joinRouteAtNode(5, k -> true) == 0, "entry itself reachable: no edge dropped");
		require(TikiRouteRepairLogic.joinRouteAtNode(5, k -> false) == null, "nothing reachable: no join");
		require(TikiRouteRepairLogic.joinRouteAtNode(10, k -> k == 7) == null, "only the first six nodes are tried");

		// Reject cache: hop_blocked cools down 15 s so live planning takes over; entry_unreachable retries after 5 s; others 20 s.
		require(TikiPairRoutesLogic.rejectedUntil(1000L, "hop_blocked") == 16000L, "hop_blocked backs off 15 s");
		require(TikiPairRoutesLogic.rejectedUntil(1000L, "entry_unreachable") == 6000L, "entry_unreachable retries in 5 s");
		require(TikiPairRoutesLogic.rejectedUntil(1000L, "etherwarp_floor_blocked") == 21000L, "other reasons keep 20 s");

		// Long paths prefer big curves: within 0.4 s of the best, the widest bend wins; short paths keep the cheapest.
		require(TikiLivePlannerLogic.arcBend("curve-curve_wide_left(5)") == 28.0, "wide arc bend read from the plan label");
		require(TikiLivePlannerLogic.arcBend("curve_high_right") == 18.0, "high arc bend read from the arc label");
		require(TikiLivePlannerLogic.arcBend("curve-user(4)") == 0.0, "the user arc has no lateral bend");
		double[] costs = {2.0, 2.3, 2.35, 3.0};
		double[] bends = {0.0, 18.0, 28.0, 28.0};
		require(TikiLivePlannerLogic.pickPreferringBends(costs, bends, 30.0, 0) == 0, "short path: cheapest");
		require(TikiLivePlannerLogic.pickPreferringBends(costs, bends, 60.0, 0) == 2, "long path: widest bend within 0.4 s");
		require(TikiLivePlannerLogic.pickPreferringBends(new double[]{2.0, 2.2, 2.2}, new double[]{0.0, 28.0, 28.0}, 60.0, 1) == 2,
			"equal bends: the tie number picks the side");
		require(TikiLivePlannerLogic.pickPreferringBends(new double[]{2.0, 2.2, 2.2}, new double[]{0.0, 28.0, 28.0}, 60.0, -3) == 2,
			"a negative tie number still picks a valid side");

		// Hop cap and aim candidates.
		require(TikiRouteRepairLogic.exploreHopCap(5.0, 12.0) == 3 && TikiRouteRepairLogic.exploreHopCap(100.0, 12.0) == 10
			&& TikiRouteRepairLogic.exploreHopCap(900.0, 12.0) == 12, "hop cap is reach-based within 3..12");
		List<double[]> aims = TikiRouteRepairLogic.exploreAimCandidates(0.0, 100.0, 0.0, 100.0, 0.0, 160.0, 12.0);
		double[] a0 = aims.get(0);
		require(a0[0] > 8.0 && Math.abs(a0[2]) < 1.0E-9 && a0[1] > 104.0, "first aim climbs and points at the goal");
		require(Math.abs(Math.sqrt(a0[0] * a0[0] + (a0[1] - 100.0) * (a0[1] - 100.0)) - 10.8) < 1.0E-6, "hop length is 0.9 of reach");
		List<double[]> atGoal = TikiRouteRepairLogic.exploreAimCandidates(0.0, 160.0, 0.0, 3.0, 0.0, 160.0, 12.0);
		require(atGoal.get(0)[0] <= 3.0 + 1.0E-9, "a hop never overshoots the goal column");

		// Deadlines.
		require(!TikiRouteRepairLogic.expired(TikiRouteRepairLogic.NO_DEADLINE, Long.MAX_VALUE - 1), "no deadline never expires");
		require(TikiRouteRepairLogic.expired(5_000L, 5_000L) && !TikiRouteRepairLogic.expired(5_000L, 4_999L), "deadline expires at its instant");
		require(TikiRouteRepairLogic.capMs(28L, TikiRouteRepairLogic.NO_DEADLINE, 0L) == 28L, "no deadline keeps the cap");
		require(TikiRouteRepairLogic.capMs(28L, 10_000_000L, 0L) == 10L, "remaining time below the cap wins");
		require(TikiRouteRepairLogic.capMs(28L, 100_000_000L, 0L) == 28L, "cap below the remaining time wins");
		require(TikiRouteRepairLogic.capMs(28L, 0L, 5_000_000L) == 0L, "past deadline leaves zero");
		require(TikiRouteRepairLogic.deadlineAfterMs(3L, 7L) == 3_000_007L, "deadline is now plus the milliseconds");
	}

	/** Teleporting straight up: a near-vertical aim keeps the current yaw so the view does not spin. */
	private static void checkVerticalAimKeepsYaw() {
		geiler.addons.client.macros.rotation.SmoothRotation.LookAngles up =
			geiler.addons.client.macros.rotation.SmoothRotation.lookAtKeepingYaw(0.05, 12.0, -0.03, 123.0f);
		require(up.yaw() == 123.0f && up.pitch() < -85.0f, "straight up: yaw held, pitch up");
		geiler.addons.client.macros.rotation.SmoothRotation.LookAngles side =
			geiler.addons.client.macros.rotation.SmoothRotation.lookAtKeepingYaw(10.0, 0.0, 0.0, 123.0f);
		require(Math.abs(side.yaw() - (-90.0f)) < 1.0E-4 && Math.abs(side.pitch()) < 1.0E-4, "a level aim turns yaw as usual");
		geiler.addons.client.macros.rotation.SmoothRotation.LookAngles steep =
			geiler.addons.client.macros.rotation.SmoothRotation.lookAtKeepingYaw(1.0, 9.0, 0.0, 40.0f);
		require(steep.yaw() == 40.0f, "pitch beyond 82 degrees holds yaw even with a metre of offset");
		require(geiler.addons.client.macros.rotation.SmoothRotation.lookAtKeepingYaw(1.0, 9.0, 0.0, 40.0f, false).yaw() != 40.0f,
			"without the pitch rule (etherwarp) the exact yaw stays");
		require(geiler.addons.client.macros.rotation.SmoothRotation.holdYawNearVertical(10.0f, -88.0f, 55.0f) == 55.0f
			&& geiler.addons.client.macros.rotation.SmoothRotation.holdYawNearVertical(10.0f, -60.0f, 55.0f) == 10.0f,
			"bare angles: yaw is held only near vertical");
	}

	/** AOTV chain watchdog: every idle tick counts, an aimed tick double, an aimed tick into a wall or floor four times. */
	private static void checkChainStallWatchdog() {
		require(TikiCurveLogic.chainStallWeight(30.0, false) == 1, "still turning: counts once");
		// Click tolerance: the first hop from the ground needs a tight aim; later ground hops the setting; air 10 / 7.5.
		require(TikiCurveLogic.clickToleranceDeg(true, 0, 12.0, 3) == 5.0, "first ground click: 5 degrees");
		require(TikiCurveLogic.clickToleranceDeg(true, 0, 4.0, 3) == 4.0, "a tighter setting wins");
		require(TikiCurveLogic.clickToleranceDeg(true, 2, 12.0, 3) == 12.0, "later ground clicks: the setting");
		require(TikiCurveLogic.clickToleranceDeg(false, 2, 12.0, 3) == 10.0 && TikiCurveLogic.clickToleranceDeg(false, 2, 12.0, 1) == 7.5,
			"in the air: 10 with a pipeline, else 7.5");
		require(TikiCurveLogic.chainStallWeight(5.0, false) == 2, "aimed but not firing: counts double");
		require(TikiCurveLogic.chainStallWeight(5.0, true) == 4, "aimed into a wall or floor: counts four times");
		require(TikiCurveLogic.chainStallWeight(30.0, true) == 1, "a blocked trace while still turning is not judged yet");
		int s = 0;
		int ticks = 0;
		while (!TikiCurveLogic.chainStalled(s)) { s += TikiCurveLogic.chainStallWeight(5.0, true); ticks++; }
		require(ticks == 7, "aimed into the floor fails after 7 ticks (~0.35 s), was " + ticks);
		s = 0;
		ticks = 0;
		while (!TikiCurveLogic.chainStalled(s)) { s += TikiCurveLogic.chainStallWeight(40.0, false); ticks++; }
		require(ticks == 25, "never aimed fails after 25 ticks (~1.25 s), was " + ticks);
		require(TikiCurveLogic.shouldSprintBeforeLaunch(true, true, 2.0) && !TikiCurveLogic.shouldSprintBeforeLaunch(false, true, 2.0)
			&& !TikiCurveLogic.shouldSprintBeforeLaunch(true, false, 2.0) && !TikiCurveLogic.shouldSprintBeforeLaunch(true, true, 35.0),
			"sprint before the first hop only when the trace ahead is clear, the floor ahead level and the aim not steeply down");
	}

	/** WP3: plan budget cursor and back-off, nearby Tiki, off-route threshold, chat echo filter, simple route graph. */
	private static void checkWp3PlanBudgetNearbyEchoSimpleGraph() {
		// Nearby Tiki.
		require(TikiDecideLogic.pickNearbyTarget(List.of(12.0, 5.0, 3.0)) == 2, "nearest within 8 wins");
		require(TikiDecideLogic.pickNearbyTarget(List.of(9.0, 8.5)) == -1, "nothing within 8: no nearby pick");
		require(TikiDecideLogic.pickNearbyTarget(List.of(8.0)) == 0, "exactly 8 counts");
		require(TikiDecideLogic.pickNearbyTarget(List.of(5.0, 3.0, 6.0), 8.0, Set.of(1)) == 0, "a tried candidate is skipped");
		require(TikiDecideLogic.pickNearbyTarget(List.of(), 8.0, Set.of()) == -1, "empty list picks nothing");

		// Off-route threshold (3.0 m for EW, 4.0 m for AOTV rays).
		require(TikiDecideLogic.tpOffRoute(3.1) && !TikiDecideLogic.tpOffRoute(3.0) && !TikiDecideLogic.tpOffRoute(0.4), "off-route above 3.0 m");
		// Off-route by the click ray: flying further along it than the client trace said is still on route.
		require(!TikiDecideLogic.tpOffRay(0, 0, 0, 4.4, 0, 0, 11.5, 0.5, 0), "further along the same ray: on route");
		require(TikiDecideLogic.tpOffRay(0, 0, 0, 12, 0, 0, 5, 0, 0), "stopped well short of the prediction: off route");
		require(TikiDecideLogic.tpOffRay(0, 0, 0, 10, 0, 0, 10, 4.5, 0), "4.5 m to the side of the ray: off route");
		require(!TikiDecideLogic.tpOffRay(0, 0, 0, 10, 0, 0, 10, 3.5, 0), "3.5 m drift stays on route for AOTV");
		require(!TikiDecideLogic.tpOffRay(0, 0, 0, 10, 0, 0, 9.5, 1, 0), "close to the prediction: on route");

		// Chat echo filter.
		require(TikiDecideLogic.shouldEchoToChat("HUNT mode=x tiki=1,2,3", 0L, 1_000L), "HUNT is echoed");
		require(TikiDecideLogic.shouldEchoToChat("HUNT-DBG target=1,2,3", 0L, 1_000L), "HUNT-DBG is echoed");
		require(TikiDecideLogic.shouldEchoToChat("plan backoff ms=400 reason=no-plan", 0L, 1_000L), "back-off is echoed");
		require(TikiDecideLogic.shouldEchoToChat("commit target=1,2,3 via=hunt", 0L, 1_000L), "commit is echoed");
		require(TikiDecideLogic.shouldEchoToChat("opportunistic switch -> x", 0L, 1_000L), "switch is echoed");
		require(!TikiDecideLogic.shouldEchoToChat("tp-verify kind=EW err=0.1m", 0L, 1_000L), "tp-verify is noise");
		require(!TikiDecideLogic.shouldEchoToChat("aotv curve click 3/9", 0L, 1_000L), "aotv curve click is noise");
		require(!TikiDecideLogic.shouldEchoToChat("STATUS running=true", 0L, 1_000L), "STATUS is dropped");
		require(!TikiDecideLogic.shouldEchoToChat("HUNT x", 900L, 1_000L), "at most one line per 150 ms");
		require(TikiDecideLogic.shouldEchoToChat("HUNT x", 850L, 1_000L), "150 ms later is allowed");

		// Plan throttle: cursor.
		TikiPlanThrottle t = new TikiPlanThrottle();
		require(t.observe(5, 2, 0.0, 70.0, 0.0), "first observe sets the context");
		require(!t.observe(5, 2, 1.0, 70.0, 0.0), "same context keeps the cursor");
		require(t.startIndex(TikiPlanThrottle.PHASE_DIRECT) == 0, "fresh cursor starts at the first phase");
		t.save(TikiPlanThrottle.PHASE_MULTI, 3);
		require(t.startIndex(TikiPlanThrottle.PHASE_DIRECT) == -1, "finished phase is skipped");
		require(t.startIndex(TikiPlanThrottle.PHASE_MULTI) == 3, "the cut phase resumes at its index");
		require(t.startIndex(TikiPlanThrottle.PHASE_CLUSTER) == 0, "later phase starts fresh");
		require(!t.isStuck(TikiPlanThrottle.PHASE_MULTI, 3), "one cut-off is not stuck");
		t.save(TikiPlanThrottle.PHASE_MULTI, 3);
		t.save(TikiPlanThrottle.PHASE_MULTI, 3);
		require(t.isStuck(TikiPlanThrottle.PHASE_MULTI, 3), "three cut-offs in a row are stuck");
		require(t.deadlineFor(TikiPlanThrottle.PHASE_MULTI, 3, 7L) != 7L, "a stuck candidate gets its own budget");
		require(t.deadlineFor(TikiPlanThrottle.PHASE_MULTI, 4, 7L) == 7L, "others keep the shared deadline");
		require(t.observe(6, 2, 1.0, 70.0, 0.0) && t.startIndex(TikiPlanThrottle.PHASE_DIRECT) == 0, "loaded count change resets the cursor");
		t.save(TikiPlanThrottle.PHASE_APPROACH, 1);
		require(t.observe(6, 2, 6.0, 70.0, 0.0) && t.startIndex(TikiPlanThrottle.PHASE_DIRECT) == 0, "moving over 4 blocks resets the cursor");
		t.save(TikiPlanThrottle.PHASE_APPROACH, 1);
		require(t.observe(6, 3, 6.0, 70.0, 0.0) && t.startIndex(TikiPlanThrottle.PHASE_APPROACH) == 0, "unseen count change resets the cursor");

		// Plan throttle: back-off 400 -> 800 -> 1600 -> 2000.
		require(!t.backingOff(0L), "no back-off before a failed pass");
		require(t.noPlan(1_000L) == 400L && t.backingOff(1_399L) && !t.backingOff(1_400L), "first back-off is 400 ms");
		require(t.noPlan(2_000L) == 800L, "back-off doubles");
		require(t.noPlan(3_000L) == 1_600L, "back-off doubles again");
		require(t.noPlan(5_000L) == 2_000L && t.noPlan(8_000L) == 2_000L, "back-off caps at 2000 ms");
		t.observe(7, 3, 6.0, 70.0, 0.0);
		require(!t.backingOff(8_001L) && t.noPlan(9_000L) == 400L, "context change clears the back-off");
		t.planFound();
		require(!t.backingOff(9_001L) && t.noPlan(9_002L) == 400L, "a found plan clears the back-off");
		require(t.noPlan(10_000L, 400L) == 400L && t.noPlan(11_000L, 400L) == 400L, "while scouting is possible the back-off stays at 400 ms");

		// Lobby hop: with unseen spots left, scout for 25 s of no plan first.
		require(!TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 40_000L, true, 12, 19_000L), "unseen spots and 19 s without a hunt: keep scouting");
		require(TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 40_000L, true, 12, 21_000L), "21 s without a hunt with unseen spots: hop");
		require(TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 20_000L, true, 0, 0L), "nothing live, nothing unseen: hop");
		require(!TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 10_000L, true, 0, 0L), "the first 15 s in a lobby never hop");
		require(!TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 40_000L, false, 0, 19_000L), "live Tikis: same 20 s");
		require(TikiLivePlannerLogic.shouldLobbyHopEmpty(true, 40_000L, false, 0, 21_000L), "live Tikis nobody can reach for 21 s: hop");
		require(!TikiLivePlannerLogic.shouldLobbyHopEmpty(false, 99_000L, true, 0, 99_000L), "hopping off: never");

		// Plan throttle: failure cache (coord + 2-block cell, 3 s).
		t.observe(8, 3, 6.0, 70.0, 0.0);
		t.markFailed(42L, TikiPlanThrottle.PHASE_MULTI, 10_000L);
		require(t.isFailed(42L, TikiPlanThrottle.PHASE_MULTI, 12_999L) && !t.isFailed(42L, TikiPlanThrottle.PHASE_MULTI, 13_000L), "failure cached for 3 s");
		t.markFailed(43L, TikiPlanThrottle.PHASE_MULTI, 20_000L);
		require(!t.isFailed(43L, TikiPlanThrottle.PHASE_DIRECT, 20_001L), "failure is per phase");
		t.observe(8, 3, 8.5, 70.0, 0.0);
		require(!t.isFailed(43L, TikiPlanThrottle.PHASE_MULTI, 20_001L), "another 2-block cell is not cached");
		t.observe(9, 3, 8.5, 70.0, 0.0);
		t.observe(9, 3, 6.5, 70.0, 0.0);
		require(!t.isFailed(43L, TikiPlanThrottle.PHASE_MULTI, 20_001L), "count change clears the cache");

		// Simple route graph.
		List<double[]> straight = List.of(new double[] {0, 0, 0}, new double[] {1, 0.1, 0}, new double[] {2, 0, 0}, new double[] {3, 0.05, 0}, new double[] {4, 0, 0});
		List<double[]> flat = TikiSimpleGraph.simplifyPolyline(straight, 0.6);
		require(flat.size() == 2 && flat.get(0)[0] == 0.0 && flat.get(1)[0] == 4.0, "a straight line collapses to its two ends");
		List<double[]> corner = TikiSimpleGraph.simplifyPolyline(
			List.of(new double[] {0, 0, 0}, new double[] {2, 0, 0}, new double[] {4, 0, 0}, new double[] {4, 0, 2}, new double[] {4, 0, 4}), 0.6);
		require(corner.size() == 3 && corner.get(1)[0] == 4.0 && corner.get(1)[2] == 0.0, "a corner is kept");
		require(TikiSimpleGraph.simplifyPolyline(List.of(new double[] {1, 2, 3}), 0.6).size() == 1, "a single point stays");
		List<TikiSimpleGraph.Flat> chain = List.of(
			new TikiSimpleGraph.Flat(1, 2, List.of(new double[] {0, 0, 0}, new double[] {1, 0, 0})),
			new TikiSimpleGraph.Flat(3, 2, List.of(new double[] {2, 0, 0}, new double[] {1, 0, 0})),
			new TikiSimpleGraph.Flat(3, 4, List.of(new double[] {2, 0, 0}, new double[] {3, 0, 0})));
		List<List<double[]>> merged = TikiSimpleGraph.mergeChains(chain);
		require(merged.size() == 1 && merged.get(0).size() == 4 && merged.get(0).get(3)[0] == 3.0, "edges through degree-2 nodes join into one line");
		List<TikiSimpleGraph.Flat> fork = List.of(
			new TikiSimpleGraph.Flat(1, 2, List.of(new double[] {0, 0, 0}, new double[] {1, 0, 0})),
			new TikiSimpleGraph.Flat(2, 3, List.of(new double[] {1, 0, 0}, new double[] {2, 0, 0})),
			new TikiSimpleGraph.Flat(2, 4, List.of(new double[] {1, 0, 0}, new double[] {1, 0, 1})));
		require(TikiSimpleGraph.mergeChains(fork).size() == 3, "a node with three edges keeps its lines apart");
	}

	/** A world with one vertical column (all heights) at ({cx}, {cz}); hops stop 0.5 before it, up to reach 12. */
	private static TikiRouteRepairLogic.HopTracer treeTracer(double cx, double cz, double radius) {
		return (px, py, pz, airborne, ax, ay, az) -> {
			double dx = ax - px;
			double dy = ay - py;
			double dz = az - pz;
			double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (len < 1.0E-6) return null;
			double travel = Math.min(len, 12.0);
			double hit = travel;
			for (double t = 0.1; t <= travel; t += 0.1) {
				double x = px + dx / len * t;
				double z = pz + dz / len * t;
				if (Math.hypot(x - cx, z - cz) < radius) {
					hit = Math.max(0.0, t - 0.5);
					break;
				}
			}
			if (hit < 4.5) return null;
			return new TikiRouteRepairLogic.Hop(px, py, pz, px + dx / len * hit, py + dy / len * hit, pz + dz / len * hit, 0f, 0f);
		};
	}

	/** Humanization & behavioral parity overhaul: Black Hole solve, standing arrival LOS, terrain-hugging curves, pre-plan ordering. */
	private static void checkHumanParityOverhaul() {
		// 1. Black Hole puzzle mode uses blackHoleSlot for BOTH left and right clicks with NO sneaking, with graceful fallback.
		int[] bhLeft = TikiPuzzleExecutor.resolvePuzzleSlotAndSneak(TikiPuzzleExecutor.RightClickMode.BLACK_HOLE, false, 0, 2, 8);
		int[] bhRight = TikiPuzzleExecutor.resolvePuzzleSlotAndSneak(TikiPuzzleExecutor.RightClickMode.BLACK_HOLE, true, 0, 2, 8);
		require(bhLeft[0] == 2 && bhLeft[1] == 0, "BLACK_HOLE mode left-clicks with blackHoleSlot and no sneak");
		require(bhRight[0] == 2 && bhRight[1] == 0, "BLACK_HOLE mode right-clicks with blackHoleSlot and no sneak");
		int[] bhFallbackEmpty = TikiPuzzleExecutor.resolvePuzzleSlotAndSneak(TikiPuzzleExecutor.RightClickMode.BLACK_HOLE, true, 0, -1, 8);
		require(bhFallbackEmpty[0] == 8 && bhFallbackEmpty[1] == 0, "BLACK_HOLE mode falls back to safeEmptySlot when BH missing");
		int[] bhFallbackSneak = TikiPuzzleExecutor.resolvePuzzleSlotAndSneak(TikiPuzzleExecutor.RightClickMode.BLACK_HOLE, true, 0, -1, -1);
		require(bhFallbackSneak[0] == 0 && bhFallbackSneak[1] == 1, "BLACK_HOLE mode falls back to Huntaxe+Sneak when BH and empty missing");

		// 2. Standing-only skull arrival gate in Black Hole mode accepts visible active skull without crouch LOS.
		require(TikiLivePlannerLogic.acceptsSkullArrival(3, 2, 0, true, false),
			"non-sneak arrival enters SOLVE_PUZZLE when active skull is visible standing even if crouch LOS is 0");
		require(!TikiLivePlannerLogic.acceptsSkullArrival(3, 2, 0, true, true),
			"sneak-required mode still demands all skulls from both stand and crouch eye heights");
		require(TikiLivePlannerLogic.acceptsSkullArrival(3, 3, 3, false, true),
			"all skulls visible from stand+crouch satisfies sneak-required mode");
		require(!TikiLivePlannerLogic.acceptsSkullArrival(3, 1, 0, false, false),
			"non-sneak arrival rejects when active required skull is hidden");

		// 3. Terrain-hugging corridor profile never rockets to Y=181+ on normal canyon endpoints.
		List<TikiTransitGraph.CurveSample> lowArc = TikiLivePlannerLogic.buildUserProfileArc(
			new TikiTransitGraph.Point3(0, 138, 0), new TikiTransitGraph.Point3(90, 140, 0), 144.0).getSamples();
		double peakY = lowArc.stream().mapToDouble(TikiTransitGraph.CurveSample::getY).max().orElse(0.0);
		require(peakY <= 156.0 && peakY >= 148.0, "terrain-hugging corridor arc clears local 144m canopy without sky-rocketing, peakY=" + peakY);

		// 4. Source wiring: BLACK_HOLE default, pre-deployed BH skip, prePlanner before PHASE_DIRECT, no -90° vertical launch.
		try {
			String module = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "module", "TikiMacroModule.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String combat = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCombatExecutor.kt"));
			String recovery = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiRecovery.kt"));
			require(module.contains("RightClickMode.BLACK_HOLE.name"), "TikiMacroModule must default skull right-click mode to BLACK_HOLE");
			require(combat.contains("preDeployedBh") && combat.contains("hasBlackHoleNearCoord("),
				"TikiCombatExecutor must detect pre-deployed Black Hole and skip redundant deploy");
			int prePlanIdx = macro.indexOf("prePlanner.consumeReady(");
			int directIdx = macro.indexOf("planThrottle.startIndex(TikiPlanThrottle.PHASE_DIRECT)");
			require(prePlanIdx > 0 && directIdx > prePlanIdx, "TikiMacro must consume ready pre-plan before scanning PHASE_DIRECT");
			require(!recovery.contains("lookAlong(player.yRot, -90.0f"), "TikiUpLaunch must use diagonal escape instead of straight -90 vertical rocket");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read human parity overhaul wiring sources", error);
		}
	}

	/** v2 architectural rework: pre-swap invariants, detour guard & re-ranking, canopy clearance, void-safe overhang, explore climbs, wake BH. */
	private static void checkV2ArchitecturalRework() {
		// 1. P0-1: preSwapBlackHoleOnArrival hard invariant + fast blocked-EW bailout.
		require(!TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.ETHERWARP, true, false, false, false),
			"never pre-swap BH mid-Etherwarp before landing is confirmed");
		require(!TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.AOTV_HOP, true, false, false, false),
			"never pre-swap BH mid-AOTV_HOP while airborne");
		require(!TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.AOTV_CHAIN, true, false, false, false),
			"never pre-swap BH mid-AOTV_CHAIN while airborne");
		require(TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.ETHERWARP, true, false, true, false),
			"allow BH swap once Etherwarp landing is confirmed on last edge");
		require(!TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.ETHERWARP, false, true, true, true),
			"never pre-swap BH when another teleport edge remains");
		require(TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.WALK, true, false, false, true),
			"allow BH pre-swap on final WALK with no upcoming teleport");
		require(!TikiCurveLogic.canPreSwapBlackHoleOnEdge(TikiTransitGraph.EdgeKind.WALK, false, true, false, true),
			"never pre-swap BH on walk-out prefix before a teleport edge");
		require(!TikiCurveLogic.isEtherwarpBlockedOffTarget(true, 1.0, 3), "on-target EW is not blocked");
		require(TikiCurveLogic.isEtherwarpBlockedOffTarget(true, 4.2, 3), "EW landing >2.5m off target at tick 3 is blocked");
		require(TikiCurveLogic.isEtherwarpBlockedOffTarget(false, 0.0, 3), "invalid EW sim at tick 3 is blocked");
		require(!TikiCurveLogic.isEtherwarpBlockedOffTarget(false, 9.0, 2), "wait until tick 3 before flagging blocked");
		require(!TikiCurveLogic.shouldBailBlockedEtherwarp(3) && TikiCurveLogic.shouldBailBlockedEtherwarp(4),
			"blocked EW bails cleanly at 4 ticks (200 ms)");

		// 2. P0-4: Detour guard rejects stitched multi-island detours and re-ranking stops corridor -0.90 override.
		require(TikiPairRoutesLogic.isRecordedRouteDetour(73.0, 350.0, 8), "350m stitched loop for 73m pair is rejected");
		require(TikiPairRoutesLogic.isRecordedRouteDetour(15.0, 150.0, 3), "150m loop for 15m pair is rejected");
		require(TikiPairRoutesLogic.isRecordedRouteDetour(50.0, 60.0, 5), ">4 edges on <85m pair is rejected");
		require(!TikiPairRoutesLogic.isRecordedRouteDetour(73.0, 88.0, 2), "direct 88m 2-edge route for 73m pair is accepted");
		require(TikiPairRoutesLogic.isRecordedRouteDirect(50.0, 58.0) && !TikiPairRoutesLogic.isRecordedRouteDirect(50.0, 72.0),
			"direct tie-breaker applies only within 1.25x straight distance");

		TikiTransitGraph dg = new TikiTransitGraph("detour");
		TikiTransitGraph.Node da = dg.addOrMergeNode(0.0, 140.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[]{0, 139, 0}, 2.0);
		TikiTransitGraph.Node db = dg.addOrMergeNode(30.0, 140.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[]{30, 139, 0}, 2.0);
		TikiTransitGraph.Node farIsland = dg.addOrMergeNode(150.0, 140.0, 150.0, TikiTransitGraph.NodeKind.JUNCTION, null, 2.0);
		dg.addOrUpdateEdge(da.getId(), farIsland.getId(), TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.5, 0, 0, 0, 0.0, 0.0, 0.0,
			List.of(new TikiTransitGraph.CurveSample(75.0, 150.0, 75.0, 0f, 0f, 95L), new TikiTransitGraph.CurveSample(150.0, 140.0, 150.0, 0f, 0f, 95L)), 2.0);
		dg.addOrUpdateEdge(farIsland.getId(), db.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 0.8, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		double stitchedLen = TikiPairRoutesLogic.routePathLength(dg, da, dg.edges());
		require(stitchedLen > 350.0, "routePathLength sums actual 3D hop distances, got " + stitchedLen);
		require(TikiPairRoutesLogic.deriveRoute(dg, da.getId(), db.getId()) == null,
			"deriveRoute refuses to cache a 380m multi-island detour for a 30m pair");

		TikiLivePlannerLogic.PlanOption directEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.65, List.of(dummyEdge(-1, TikiTransitGraph.EdgeKind.ETHERWARP, 0.65)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 32.0);
		TikiLivePlannerLogic.PlanOption recordedCorridor = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.GUIDELINE_CORRIDOR, 0.95, List.of(dummyEdge(1, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 0.95)),
			new TikiTransitGraph.Point3(0, 0, 0), "corridor(1)", 32.0, 0.0, true);
		require(TikiLivePlannerLogic.pickBest(List.of(recordedCorridor, directEw)) == directEw,
			"clean 1-hop Etherwarp beats slower recorded corridor without -0.90 bias");

		// 3. P1-5: Canopy-width margin clearance, void-safe overhang escapes, walk-out prefix, and explore climb-over rays.
		EtherwarpMath.Probe sideLeafProbe = (x, y, z) -> (x == 5 && z == 1 && y >= 140 && y <= 142) ? EtherwarpMath.SOLID : EtherwarpMath.PASSABLE;
		require(!TikiLiveNavigatorLogic.isHopClearWithMargin(sideLeafProbe, 0.5, 140.0, 0.85, 1.0, 0.0, 0.0, 10.0, 0.35),
			"canopy margin rejects hop grazing a leaf block 0.15m off the centerline");
		require(TikiLiveNavigatorLogic.isHopClearWithMargin(sideLeafProbe, 0.5, 140.0, 0.25, 1.0, 0.0, 0.0, 10.0, 0.35),
			"canopy margin accepts hop with full lateral clearance");
		require(TikiLiveNavigatorLogic.parseEscapeAngleDeg("esc_180_roof") == 180.0
			&& TikiLiveNavigatorLogic.parseEscapeAngleDeg("esc_-45_high") == -45.0, "escape angle parser");
		require(!TikiLiveNavigatorLogic.isOverhangArcVoidSafe(180.0, 1), "esc_180_roof over void is rejected");
		require(!TikiLiveNavigatorLogic.isOverhangArcVoidSafe(45.0, 2), "2+ hops over empty void is rejected");
		require(TikiLiveNavigatorLogic.isOverhangArcVoidSafe(180.0, 0) && TikiLiveNavigatorLogic.isOverhangArcVoidSafe(45.0, 1),
			"inland / over-terrain overhang escapes remain allowed");
		require(TikiLiveNavigatorLogic.isWalkOutPrefix("walk-out+ew",
			List.of(dummyEdge(-340, TikiTransitGraph.EdgeKind.WALK, 0.9), dummyEdge(-341, TikiTransitGraph.EdgeKind.ETHERWARP, 0.6))),
			"short walk-out+ew prefix is recognized");
		List<double[]> exploreAims = TikiRouteRepairLogic.exploreAimCandidates(0.0, 140.0, 0.0, 80.0, 0.0, 150.0, 12.0);
		boolean hasSteepClimb = exploreAims.stream().anyMatch(a -> (a[1] - 140.0) >= 7.0);
		require(hasSteepClimb, "exploreAimCandidates includes climb-over rays when low corridor rays hit a hill");

		// 4. P2-6: Human green-skull burst cadence & off-totem wake Black Hole angle offsets.
		long burstGap = TikiPuzzleExecutor.nextHumanClickGapMs(85, 145, 0.5, 3, false, 0.5);
		long switchGap = TikiPuzzleExecutor.nextHumanClickGapMs(85, 145, 0.5, 0, true, 0.5);
		require(burstGap < switchGap, "multi-click burst cadence is snappier than a skull switch micro-pause");
		float[][] wakeOffsets = TikiCombatExecutor.wakeBlackHoleAngleOffsets(1.0f, true, false);
		require(Math.abs(wakeOffsets[0][0]) >= 10.0f, "green-skull wake BH aim starts >=10 deg off totem center on tick 0");
	}

	/** v3 redesign checks covering WP-1 through WP-7 (deadlock, high-ground recovery, rock walking, calm aim, pillar repair, pre-plan/ridge, explore budget). */
	private static void checkV3Redesign() {
		// WP-2: Plan-before-yield invariant + fast per-spot failure backoff.
		require(!TikiLivePlannerLogic.shouldYieldExploreLeg(true, true, false),
			"mid-air explore must NEVER yield without a verified replacement plan");
		require(TikiLivePlannerLogic.shouldYieldExploreLeg(true, true, true),
			"mid-air explore yields cleanly once a verified replacement plan exists");
		require(TikiLivePlannerLogic.shouldYieldExploreLeg(false, true, false),
			"grounded explore yields normally");
		require(!TikiLivePlannerLogic.shouldYieldExploreLeg(false, false, true),
			"does not yield when wantYield is false");
		require(!TikiLivePlannerLogic.shouldBackoffSpotAfterFailure(1)
			&& TikiLivePlannerLogic.shouldBackoffSpotAfterFailure(2)
			&& TikiLivePlannerLogic.SPOT_FAIL_BACKOFF_MS == 15_000L,
			"spot backs off for 15s after 2 total failures");

		// WP-3: Open-space landing pad scoring prefers open platforms over rock pockets.
		double openPad = TikiLivePlannerLogic.scoreTikiLanding(0, 0, 10, 0, 7.6, 0, 0, 3, 8);
		double rockPocket = TikiLivePlannerLogic.scoreTikiLanding(0, 0, 10, 0, 7.6, 0, 0, 3, 1);
		require(openPad < rockPocket - 2.0, "open platform (8 neighbors) beats cramped rock pocket (1 neighbor)");

		// WP-4: Calm human skull aim bounds, slow redraw cadence, critically-damped trajectory (zero rapid sign flips), and calm combat spot.
		double box = 0.5;
		double[] anchor = TikiPuzzleExecutor.pickCalmSkullAnchor(box, box, box, 1.0, 0.0, 0.75);
		require(Math.abs(anchor[0]) <= box * 0.20 + 1e-9 && Math.abs(anchor[1]) <= box * 0.20 + 1e-9
			&& Math.abs(anchor[2]) <= box * 0.20 + 1e-9, "skull anchor strictly inside inner 40% (+/-0.20*boxSize)");
		require(TikiPuzzleExecutor.nextSkullDriftDelayMs(0.0) == 950L && TikiPuzzleExecutor.nextSkullDriftDelayMs(1.0) == 1_600L,
			"skull micro-drift redraw cadence is 950..1600ms");
		double[] target = TikiPuzzleExecutor.pickCalmMicroTarget(anchor[0], anchor[1], anchor[2], box, box, box, 1.0, 0.0, 1.0);
		double lim = box * 0.24 + 1e-9;
		require(Math.abs(target[0]) <= lim && Math.abs(target[1]) <= lim && Math.abs(target[2]) <= lim,
			"skull micro-target strictly clamped inside +/-0.24*boxSize");
		double[] cur = new double[] {anchor[0], anchor[1], anchor[2]};
		double prevDx = 0.0;
		int signFlips = 0;
		for (int t = 0; t < 40; t++) {
			double[] next = TikiPuzzleExecutor.stepCalmSkullOffset(cur[0], cur[1], cur[2], target[0], target[1], target[2], box, box, box);
			double dx = next[0] - cur[0];
			if (prevDx != 0.0 && dx != 0.0 && Math.signum(dx) != Math.signum(prevDx)) signFlips++;
			if (dx != 0.0) prevDx = dx;
			require(Math.abs(next[0]) <= lim && Math.abs(next[1]) <= lim && Math.abs(next[2]) <= lim,
				"stepCalmSkullOffset stays strictly inside +/-0.24*boxSize");
			cur = next;
		}
		require(signFlips == 0, "critically-damped skull drift has zero rapid sign flips, got " + signFlips);
		require(TikiPuzzleExecutor.shouldHoldSteadyOnSkull(2.5) && !TikiPuzzleExecutor.shouldHoldSteadyOnSkull(6.0),
			"skull aim steady gate activates within 4.0 deg");
		double[] combatSpot = TikiCombatExecutor.pickCalmCombatSpot(0.5, 0.25, 0.75);
		require(combatSpot[0] >= 0.56 && combatSpot[0] <= 0.68 && Math.abs(combatSpot[1]) <= 0.08 && Math.abs(combatSpot[2]) <= 0.08,
			"combat aim holds calm upper-chest offset");

		// WP-5: Pillar clearance & trustFirstHop rules.
		require(!TikiRouteRepairLogic.canTrustFirstHop(null), "null hop never trusted");
		require(!TikiRouteRepairLogic.canTrustFirstHop(new TikiRouteRepairLogic.Hop(0, 140, 0, 5.5, 140, 0, 0f, 0f)),
			"< 6.0m live hit never trusted");
		require(TikiRouteRepairLogic.canTrustFirstHop(new TikiRouteRepairLogic.Hop(0, 140, 0, 6.5, 140, 0, 0f, 0f)),
			">= 6.0m live clearance allowed for trustFirstHop");

		// WP-6: Relaxed ridge-cruise Etherwarp altitude + tighter pre-plan hop-0 clearance.
		require(TikiLiveNavigatorLogic.canFinishRidgeCruiseWithEtherwarp(24.0, 5.0, 44.0)
			&& TikiLiveNavigatorLogic.canFinishRidgeCruiseWithEtherwarp(24.0, 0.0, 44.0)
			&& TikiLiveNavigatorLogic.canFinishRidgeCruiseWithEtherwarp(24.0, -2.5, 44.0)
			&& !TikiLiveNavigatorLogic.canFinishRidgeCruiseWithEtherwarp(24.0, -3.0, 44.0),
			"ridge cruise EW finish allows flat and up to 2.5m upward, rejects < -2.5m");
		require(TikiLiveNavigatorLogic.ridgeCruiseEtherAltitudePenalty(4.0) == 0.0
			&& TikiLiveNavigatorLogic.ridgeCruiseEtherAltitudePenalty(-2.0) > TikiLiveNavigatorLogic.ridgeCruiseEtherAltitudePenalty(1.0),
			"downward ridge EW finishes remain preferred over upward finishes");
		require(!TikiLiveNavigatorLogic.isPrePlanHopClear(0, 10.0, true, 5.5, true)
			&& !TikiLiveNavigatorLogic.isPrePlanHopClear(0, 10.0, true, 9.0, false)
			&& TikiLiveNavigatorLogic.isPrePlanHopClear(0, 10.0, true, 9.0, true),
			"pre-plan hop 0 requires >= 6.0m live clearance AND player-width margin");

		// Source wiring checks for WP-1..WP-7 runtime adapters.
		try {
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String walkCtrl = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiWalkController.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String puzzle = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiPuzzleExecutor.kt"));
			String combat = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCombatExecutor.kt"));
			String repair = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiRouteRepair.kt"));
			String planner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiLivePlanner.kt"));
			require(runner.contains("isBlockingAotvEntity(") && runner.contains("isZeroClickChainStalled(")
				&& runner.contains("maxChainDurationMs(") && runner.contains("chainStallTicks += 4"),
				"WP-1: TikiCurveRunner must filter non-interactive entities and enforce stall/zero-click watchdogs");
			require(runner.contains("etherBounceAim = null") && runner.contains("offRouteFailed = true"),
				"WP-2: etherBounceAim must set offRouteFailed = true for seamless mid-air replan");
			require(macro.contains("shouldYieldExploreLeg(") && macro.contains("recordSpotTravelFailure(")
				&& macro.contains("consumeRidgeClimbed("),
				"WP-2: TikiMacro must enforce plan-before-yield, ridge-climb recovery handoff, and fast spot failure memory");
			require(walkCtrl.contains("shouldLockWalkCameraOnTiki(") && walkCtrl.contains("isCrookedRockDetour(")
				&& walkCtrl.contains("LOCAL_WALK_STALL_TICKS"),
				"WP-3: TikiWalkController must enforce camera hysteresis and rock-avoidance hop-over escalation");
			require(!puzzle.contains("driftPhase") && puzzle.contains("pickCalmSkullAnchor(")
				&& puzzle.contains("look.lookAtExact(aimPoint, steady = true)"),
				"WP-4: TikiPuzzleExecutor must use calm micro-drift with steady=true and zero sine oscillation");
			require(combat.contains("lookAtMobCalmly(") && combat.contains("steady = true"),
				"WP-4: TikiCombatExecutor must hold calm steady chest aim during short 2-tap fight");
			require(repair.contains("isHopClearWithMargin(") && repair.contains("canTrustFirstHop("),
				"WP-5: TikiRouteRepair must enforce player-width pillar margin and block blind <6m trust");
			require(planner.contains("allowTrustFirstHop = dropped == 0") && planner.contains("EXPLORE_MULTI_MODAL_CAP_MS"),
				"WP-5/WP-7: TikiLivePlanner must disable trust on corridor join and cap planToExplore budget");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read v3 redesign wiring sources", error);
		}
	}

	/** v4 checks covering WP-1..WP-6: hop-0 unblended aim, walk-out bias, backoff isolation, cliff guards, capture defer, BH gate, cache, and tier short-circuits. */
	private static void checkV4HumanizationAndPerformance() {
		// WP-1: Hop 0 (clicksSent == 0) aims unblended at curve[0]; hop >= 1 blends toward curve[1].
		List<TikiTransitGraph.CurveSample> curve = List.of(
			new TikiTransitGraph.CurveSample(0.0, 145.0, 12.0, 0.0f, -30.0f, 140L),
			new TikiTransitGraph.CurveSample(10.0, 152.0, 22.0, -35.0f, -5.0f, 140L)
		);
		TikiTransitGraph.Point3 hop0Aim = TikiCurveLogic.lookaheadTarget(curve, 0, 0.0, 144.0, 8.5, 0);
		TikiTransitGraph.Point3 hop1Aim = TikiCurveLogic.lookaheadTarget(curve, 0, 0.0, 144.0, 8.5, 1);
		require(hop0Aim.getX() == 0.0 && hop0Aim.getY() == 145.0 && hop0Aim.getZ() == 12.0,
			"hop-0 lookahead must aim directly at curve[0] without blending into obstacle");
		require(hop1Aim.getX() > 0.5 && hop1Aim.getZ() > 12.5,
			"subsequent hops smoothly blend toward curve[1]");

		// WP-1: Forward walk-out tile toward Tiki beats backward canSeeSky detour.
		double fwdClear = TikiLiveNavigatorLogic.scoreWalkOutTile(0.0, 0.0, 4.0, 0.0, 30.0, 0.0, 4.0, 26.0, 30.0, false, true);
		double backSky = TikiLiveNavigatorLogic.scoreWalkOutTile(0.0, 0.0, -4.0, 0.0, 30.0, 0.0, 4.0, 34.0, 30.0, true, true);
		require(fwdClear + 6.0 < backSky, "forward walk-out clearing strongly beats backward sky detour");

		// WP-1: Backoff spot is skipped for 1.5s if any alternative live/explore target exists.
		require(TikiDecideLogic.selectActiveLoadedTargets(List.of(), List.of(), List.of("A"), true).isEmpty(),
			"just-backed-off spot is excluded while alternative live/explore targets exist");
		require(TikiDecideLogic.selectActiveLoadedTargets(List.of(), List.of(), List.of("A"), false).equals(List.of("A")),
			"falls back only when literally the sole spot in the lobby");
		require(TikiDecideLogic.selectActiveLoadedTargets(List.of(), List.of("B"), List.of("A", "B"), true).equals(List.of("B")),
			"prefers loaded spot past 1.5s hard-backoff over freshly backed-off spot");

		// WP-2: Arrival nudge skips when already in skull reach near a ledge drop or unsafe floor ahead.
		require(!TikiPuzzleExecutor.shouldRunArrivalNudge(0, 3.2, true, 0, false, 3.9, 4, true),
			"skip arrival nudge when eyeToSkull <= 4.15 on a narrow ledge (openNeighbors < 6)");
		require(!TikiPuzzleExecutor.shouldRunArrivalNudge(0, 3.2, true, 0, false, 3.9, 8, false),
			"skip arrival nudge when step-ahead ground drops >= 2 blocks");
		require(TikiPuzzleExecutor.shouldRunArrivalNudge(0, 3.2, true, 0, false, 3.9, 8, true),
			"allow arrival nudge only on continuous flat open platforms");

		// WP-3: Lobby-hop capture-wait gate holds up to 2.6s after early-release despawn.
		require(!TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(0L, 10_000L), "no pending capture does not defer");
		require(TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(10_000L, 11_500L), "pending capture < 2.6s defers lobby hop");
		require(!TikiLivePlannerLogic.shouldDeferLobbyHopForCapture(10_000L, 12_600L), "pending capture >= 2.6s releases lobby hop");

		// WP-4: Premature Black Hole walk pre-swap gate requires <= 4.2m, camera lock, and clear walk line.
		require(!TikiCurveLogic.canPreSwapBlackHoleDuringWalk(true, false, 6.0, true, true), "6.0m walk must not pre-swap BH");
		require(!TikiCurveLogic.canPreSwapBlackHoleDuringWalk(true, false, 3.8, false, true), "unlocked walk camera must not pre-swap BH");
		require(!TikiCurveLogic.canPreSwapBlackHoleDuringWalk(true, false, 3.8, true, false), "rock-obstructed walk must not pre-swap BH");
		require(!TikiCurveLogic.canPreSwapBlackHoleDuringWalk(true, true, 3.8, true, true), "walk before teleport must not pre-swap BH");
		require(TikiCurveLogic.canPreSwapBlackHoleDuringWalk(true, false, 3.8, true, true), "clear <=4.2m locked final walk allows BH pre-swap");

		// WP-5: Organic micro-drift tuning constants stay inside safe bounds.
		require(Math.abs(TikiPuzzleExecutor.SKULL_DRIFT_RADIUS - 0.085) < 1e-9
			&& Math.abs(TikiPuzzleExecutor.SKULL_DRIFT_LERP - 0.035) < 1e-9
			&& Math.abs(TikiPuzzleExecutor.SKULL_MAX_OFFSET_SPAN - 0.24) < 1e-9
			&& Math.abs(TikiPuzzleExecutor.SKULL_CLICK_RECOIL_MAX - 0.014) < 1e-9,
			"WP-5 drift constants match humanization tuning");

		// WP-6: BoundedFloorCache TTL, world change, nearby invalidation, capacity bound, and tier short-circuits.
		BoundedFloorCache<String> cache = new BoundedFloorCache<>(15_000L, 3);
		cache.put("k1", 1, 10, 140, 10, 1_000L, "v1");
		cache.put("k2", 1, 50, 140, 50, 1_000L, "v2");
		require("v1".equals(cache.get("k1", 1, 10_000L)), "cache hits within 15s TTL and same world");
		require(cache.get("k1", 2, 10_000L) == null, "world token change invalidates cached floor entry");
		cache.put("k1", 2, 10, 140, 10, 2_000L, "v1b");
		cache.put("k2", 2, 50, 140, 50, 2_500L, "v2b");
		cache.invalidateNear(12, 141, 12, 6);
		require(cache.get("k1", 2, 3_000L) == null && "v2b".equals(cache.get("k2", 2, 3_000L)),
			"invalidateNear clears nearby Tiki cache entry while keeping distant entries");
		require(cache.get("k2", 2, 17_600L) == null, "cache expires strictly after 15s TTL");
		cache.put("a", 3, 0, 0, 0, 100L, "1");
		cache.put("b", 3, 10, 0, 10, 200L, "2");
		cache.put("c", 3, 20, 0, 20, 300L, "3");
		cache.put("d", 3, 30, 0, 30, 400L, "4");
		require(cache.size() <= 3, "bounded floor cache never exceeds maxEntries");

		TikiLivePlannerLogic.PlanOption fastEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.62, List.of(dummyEdge(-1, TikiTransitGraph.EdgeKind.ETHERWARP, 0.62)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 32.0);
		TikiLivePlannerLogic.PlanOption longEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 0.62, List.of(dummyEdge(-2, TikiTransitGraph.EdgeKind.ETHERWARP, 0.62)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 48.0);
		TikiLivePlannerLogic.PlanOption fastCurve = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.LIVE_CURVE_AOTV, 0.85, List.of(dummyEdge(-3, TikiTransitGraph.EdgeKind.AOTV_CHAIN, 0.85)),
			new TikiTransitGraph.Point3(0, 0, 0), "curve", 48.0);
		TikiLivePlannerLogic.PlanOption slowEw = new TikiLivePlannerLogic.PlanOption(
			TikiLivePlannerLogic.PlanMode.DIRECT_ETHERWARP_1, 1.35, List.of(dummyEdge(-4, TikiTransitGraph.EdgeKind.ETHERWARP, 1.35)),
			new TikiTransitGraph.Point3(0, 0, 0), "direct-ew1", 12.0);
		require(TikiLivePlannerLogic.shouldSkipTwoHopTier(List.of(fastEw))
			&& TikiLivePlannerLogic.shouldSkipSlowerTiers(List.of(fastEw)),
			"<1.0s <=44m direct EW short-circuits slower TWO_HOP/ASTAR/CORRIDOR tiers");
		require(!TikiLivePlannerLogic.shouldSkipTwoHopTier(List.of(longEw))
			&& !TikiLivePlannerLogic.shouldSkipSlowerTiers(List.of(longEw)),
			">44m direct EW without fast curve still allows curve/fallback tiers");
		require(TikiLivePlannerLogic.shouldSkipSlowerTiers(List.of(fastCurve))
			&& !TikiLivePlannerLogic.shouldSkipSlowerTiers(List.of(slowEw)),
			"<1.0s curve skips ASTAR/CORRIDOR while >=1.0s options run full search");

		// Source wiring checks for WP-1..WP-6.
		try {
			String runner = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCurveRunner.kt"));
			String walkCtrl = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiWalkController.kt"));
			String puzzle = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiPuzzleExecutor.kt"));
			String combat = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiCombatExecutor.kt"));
			String macro = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			String pre = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiPrePlanner.kt"));
			String probes = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiTerrainProbes.kt"));
			require(runner.contains("hopAimOverride") && runner.contains("preferredUnblockSide("),
				"WP-1: TikiCurveRunner must latch hop-0 raised aim and pick monotonic unblock side");
			require(walkCtrl.contains("canPreSwapBlackHoleDuringWalk(") && walkCtrl.contains("walkCameraAhead("),
				"WP-1/WP-4: TikiWalkController must smooth short walk-out camera and gate BH pre-swap");
			require(puzzle.contains("isSafeGroundStep(") && combat.contains("isSafeGroundStep("),
				"WP-2: puzzle walk/nudge/sidestep and combat backstep must guard against cliff drops");
			require(macro.contains("shouldDeferLobbyHopForCapture(") && macro.contains("hardBackoffUntil")
				&& macro.contains("TikiFloorCache.clear("),
				"WP-1/WP-3/WP-6: TikiMacro must enforce backoff isolation, capture wait gate, and cache clear");
			require(pre.contains("consumeTimedOut(") && pre.contains("budgetMs: Long = 4L"),
				"WP-6: TikiPrePlanner must enforce resumable <=4ms tick slicing");
			require(probes.contains("TikiFloorCache.getTikiFloors(") && probes.contains("misses >= 2"),
				"WP-6: TikiTerrainProbes must use 15s floor cache and perturbation early-exit");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read v4 wiring sources", error);
		}
	}

	/** Failsafe Engine v2 (WP-2D & WP-7): Torrhus safety bounds, unresponsive puzzle skulls, and combat entity anomalies. */
	private static void checkFailsafeV2SanityAndBounds() {
		// WP-2D: Torrhus bounding box (±96m around TikiCoords) + hard Y floor/ceiling [85..225].
		List<int[]> sampleCoords = List.of(
			new int[] {-759, 125, 245},
			new int[] {-544, 139, 208},
			new int[] {-714, 135, 290},
			new int[] {-674, 143, 146}
		);
		require(TikiRecoveryRules.isWithinTorrhusBounds(-720.0, 94.0, 141.0, sampleCoords),
			"Torrhus spawn is inside bounds");
		require(TikiRecoveryRules.isWithinTorrhusBounds(-650.0, 150.0, 220.0, sampleCoords),
			"Torrhus canyon center is inside bounds");
		require(!TikiRecoveryRules.isWithinTorrhusBounds(-650.0, 84.9, 220.0, sampleCoords),
			"below Y=85 is out of bounds");
		require(!TikiRecoveryRules.isWithinTorrhusBounds(-650.0, 225.1, 220.0, sampleCoords),
			"above Y=225 is out of bounds");
		require(!TikiRecoveryRules.isWithinTorrhusBounds(-900.0, 140.0, 220.0, sampleCoords),
			"far outside X bounds is rejected");
		require(!TikiRecoveryRules.isWithinTorrhusBounds(-650.0, 140.0, 450.0, sampleCoords),
			"far outside Z bounds is rejected");
		require(TikiRecoveryRules.isWithinTorrhusBounds(-650.0, 140.0, 220.0, List.of()),
			"empty coord list falls back cleanly to default Torrhus bounds");

		// WP-7A: Puzzle unresponsive skull sanity guard.
		require(!TikiPuzzleExecutor.isUnresponsiveSkullAnomaly(9, 2_000L), "9 clicks below 10 threshold");
		require(!TikiPuzzleExecutor.isUnresponsiveSkullAnomaly(10, 1_000L), "10 clicks in <1.4s below elapsed threshold");
		require(TikiPuzzleExecutor.isUnresponsiveSkullAnomaly(10, 1_400L), "10 clicks over >=1.4s with zero change flags ANOMALY");

		// WP-7B: Combat entity sanity guards (zero-damage invincible mob, >12m 1-tick teleport, abnormal max HP).
		require(!TikiCombatExecutor.isZeroDamageAnomaly(5, 2_000L), "5 swings below 6 threshold");
		require(!TikiCombatExecutor.isZeroDamageAnomaly(6, 900L), "6 swings under 1.2s below elapsed threshold");
		require(TikiCombatExecutor.isZeroDamageAnomaly(6, 1_200L), "6 zero-damage swings over >=1.2s flags ANOMALY");

		require(!TikiCombatExecutor.isEntityTeleportAnomaly(12.0), "12.0m step is at boundary (not anomaly)");
		require(TikiCombatExecutor.isEntityTeleportAnomaly(12.1), ">12.0m 1-tick entity teleport flags ANOMALY");

		require(!TikiCombatExecutor.isAbnormalTikiMaxHp(50_000.0), "50,000 max HP is normal Tiki");
		require(!TikiCombatExecutor.isAbnormalTikiMaxHp(Double.NaN), "NaN unparsed HP does not false-flag");
		require(TikiCombatExecutor.isAbnormalTikiMaxHp(500.0), "<1,000 max HP flags ANOMALY");
		require(TikiCombatExecutor.isAbnormalTikiMaxHp(1_000_000.0), ">500,000 max HP flags ANOMALY");

		double parsedMax = geiler.addons.client.macros.killer.MobNames.maxHealthOf(
			List.of("[Lv71] Sneaky Tiki 25,000/50,000\u2764"));
		require(Math.abs(parsedMax - 50_000.0) < 0.01, "MobNames.maxHealthOf parses 50,000 from Tiki tag");
		double parsedMillions = geiler.addons.client.macros.killer.MobNames.maxHealthOf(
			List.of("[Lv99] Boss Tiki 1.5M/1.5M\u2764"));
		require(TikiCombatExecutor.isAbnormalTikiMaxHp(parsedMillions), "1.5M max HP flags abnormal Tiki HP");
	}

	private static TikiTransitGraph.Edge dummyEdge(int id, TikiTransitGraph.EdgeKind kind, double cost) {
		return new TikiTransitGraph.Edge(id, -1, -2, kind, cost, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0, 0, 0);
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
