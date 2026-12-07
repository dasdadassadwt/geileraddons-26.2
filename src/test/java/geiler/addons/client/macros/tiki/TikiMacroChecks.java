package geiler.addons.client.macros.tiki;

import geiler.addons.client.macros.rotation.RotationConfig;
import geiler.addons.client.macros.sim.EtherwarpMath;
import geiler.addons.client.tiki.TikiLobbyState;
import geiler.addons.client.tiki.TikiTargetRules;

import java.util.List;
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
		checkExplorerVsHunting();
		checkLobbyHopRules();
		checkMutualExclusionWiring();
	}

	private static void checkTargetRules() {
		// Exact nameplate observed in game: "[Lv71] <icon> Sneaky Tiki 50,000/50,000❤"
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
		require(fast.paceMin >= 2.0 && fast.paceMax >= fast.paceMin && fast.paceMax <= RotationConfig.SPEED_HIGH,
			"aerial rotation boosts pace within valid RotationConfig bounds");
		require(fast.timeMaxMs <= 180.0 && fast.reactionMaxMs == 0.0 && fast.overshootChance == 0.0 && fast.pausesPerSecond == 0.0,
			"aerial rotation eliminates pauses, reaction delay and overshoot for crisp mid-air catches");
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

	private static void checkExplorerVsHunting() {
		TikiTransitGraph graph = new TikiTransitGraph("torrhus");
		TikiTransitGraph.Node n0 = graph.addOrMergeNode(0.0, 130.0, 0.0, TikiTransitGraph.NodeKind.SPAWN, null, 2.0);
		TikiTransitGraph.Node n1 = graph.addOrMergeNode(30.0, 130.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {30, 129, 0}, 2.0);
		TikiTransitGraph.Node n2 = graph.addOrMergeNode(120.0, 140.0, 0.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {120, 139, 0}, 2.0);
		TikiTransitGraph.Node n3 = graph.addOrMergeNode(130.0, 140.0, 10.0, TikiTransitGraph.NodeKind.TIKI_SPOT, new int[] {130, 139, 10}, 2.0);
		graph.addOrUpdateEdge(n0.getId(), n1.getId(), TikiTransitGraph.EdgeKind.ETHERWARP, 0.6, 30, 129, 0, 30.5, 130.0, 0.5, List.of(), 2.0);
		graph.addOrUpdateEdge(n1.getId(), n2.getId(), TikiTransitGraph.EdgeKind.AOTV_CHAIN, 1.5, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);
		graph.addOrUpdateEdge(n2.getId(), n3.getId(), TikiTransitGraph.EdgeKind.WALK, 1.2, 0, 0, 0, 0.0, 0.0, 0.0, List.of(), 2.0);

		TikiLobbyState lobby = new TikiLobbyState();
		lobby.reset(List.of(new int[] {30, 129, 0}, new int[] {120, 139, 0}, new int[] {130, 139, 10}));

		// Case 1: n1 is LIVE -> HUNT_NEXT_TIKI (not explore!).
		lobby.observe(30, 129, 0, true, 1000L);
		TikiExplorer.Decision hunt = TikiExplorer.decide(lobby, graph, n0.getId(), 1, true, true, false);
		require(hunt instanceof TikiExplorer.Decision.Hunt h && h.getTargetNode().getId() == n1.getId(),
			"known live Tiki chooses HUNT mode");

		// Case 2: n1 becomes empty, n2 & n3 are UNSEEN -> EXPLORE_MAP toward unseen cluster!
		lobby.observe(30, 129, 0, false, 2000L);
		TikiExplorer.Decision explore = TikiExplorer.decide(lobby, graph, n1.getId(), 1, true, true, false);
		require(explore instanceof TikiExplorer.Decision.Explore e && e.getTargetNode().getId() == n2.getId(),
			"no known live Tikis with unseen spots triggers separated EXPLORE mode");

		// Case 3: all explored and live <= hopMinTikis -> LOBBY_HOP!
		lobby.observe(120, 139, 0, false, 3000L);
		lobby.observe(130, 139, 10, true, 3000L);
		// Live = 1, unseen = 0, hopMinTikis = 1 -> density too low -> LOBBY_HOP!
		TikiExplorer.Decision hop = TikiExplorer.decide(lobby, graph, n2.getId(), 1, true, true, false);
		require(hop instanceof TikiExplorer.Decision.LobbyHop,
			"explored lobby at/below minimum live Tiki threshold triggers LOBBY_HOP");

		// Case 4: repeated player contention forces LOBBY_HOP even if live spots exist.
		TikiContentionTracker contention = new TikiContentionTracker();
		require(!contention.record(1000L, 120_000L, 3), "1st contention does not hop yet");
		require(!contention.record(20_000L, 120_000L, 3), "2nd contention does not hop yet");
		require(contention.record(40_000L, 120_000L, 3), "3rd contention in window triggers lobby hop");
		TikiExplorer.Decision forcedHop = TikiExplorer.decide(lobby, graph, n2.getId(), 0, true, true, true);
		require(forcedHop instanceof TikiExplorer.Decision.LobbyHop, "repeated contention triggers LOBBY_HOP");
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

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
