package geiler.addons.client.macros.tiki;

import java.util.ArrayList;
import java.util.List;

import geiler.addons.client.tiki.TikiLobbyState;

/** Braking, walk-versus-teleport, spawn launch, blocked hops, the scout tour and the lost-position ladder. */
public final class TikiMoveChecks {
	private TikiMoveChecks() { }

	public static void run() {
		checkBraking();
		checkWalkRules();
		checkSpawnLaunch();
		checkBlockedHopAims();
		checkScoutTour();
		checkScoutCommitment();
		checkRecoveryLadder();
		checkNeverSeen();
		checkEtherwarpStyle();
		checkEtherHandoffHold();
		checkHopLanding();
		checkLookNeverBehind();
		checkWallStall();
		checkHumanTiming();
		checkStuckLimit();
		checkPlanJobResumes();
		checkPairCompetes();
		checkUpEtherScales();
		checkSneakHold();
		checkEtherDwell();
		checkEtherRotationCalmer();
	}

	/** 13:22:48 run: one Tiki cut at the deadline 26 times in a row held the macro still for 13 s. */
	private static void checkStuckLimit() {
		TikiPlanThrottle t = new TikiPlanThrottle();
		for (int i = 0; i < 3; i++) t.save(TikiPlanThrottle.PHASE_MULTI, 0);
		require(!t.overStuckLimit(TikiPlanThrottle.PHASE_MULTI, 0), "three cut-offs still retry");
		t.save(TikiPlanThrottle.PHASE_MULTI, 0);
		require(t.overStuckLimit(TikiPlanThrottle.PHASE_MULTI, 0), "the fourth cut-off drops the candidate");
		require(!t.overStuckLimit(TikiPlanThrottle.PHASE_MULTI, 1), "only that candidate");
	}

	private static void checkPlanJobResumes() {
		TikiPlanJob<String> job = new TikiPlanJob<>(4, 0L);
		require(job.shouldRun(0) && job.shouldRun(1), "fresh job runs every tier");
		job.finished(0, "direct");
		require(!job.shouldRun(0), "a finished tier is not run again");
		require(job.getOptions().size() == 1, "its option is kept");
		require(!job.overran(1, false), "a tier started late is not a strike");
		require(!job.overran(1, true), "one overrun on a fresh budget is a strike");
		require(job.overran(1, true) && !job.shouldRun(1), "two strikes skip the tier");
		job.finished(2, null);
		require(!job.allDone(), "tier 3 still open");
		job.finished(3, "curve");
		require(job.allDone() && job.getOptions().size() == 2, "all tiers settled with both options");
		TikiPlanJobs<String> jobs = new TikiPlanJobs<>(4);
		TikiPlanJob<String> a = jobs.get(7L, 1000L);
		require(jobs.get(7L, 1500L) == a, "the same key resumes the same job");
		require(jobs.get(7L, 1000L + TikiPlanJobs.TTL_MS + 1L) != a, "an old job starts over");
	}

	/** 13:24:04: a 6-edge walk-around pair (7.0 s, 67 m) beat a 1.4 s curve because pairs returned at once. */
	private static void checkPairCompetes() {
		double est = TikiMoveRules.flightEstimateSeconds(67.0, 12.0);
		require(est > 0.8 && est < 2.5, "a 67 m flight is about six hops and a warp, got " + est);
		require(!TikiMoveRules.pairShortCircuits(7.0, 67.0, 12.0), "a 7 s pair must compete");
		require(TikiMoveRules.pairShortCircuits(1.6, 67.0, 12.0), "a pair near the flight cost is taken at once");
	}

	private static void checkUpEtherScales() {
		double up5 = TikiMoveRules.etherwarpStylePenalty(130.0, 135.0, 15.0, true, 135.0);
		double up30 = TikiMoveRules.etherwarpStylePenalty(130.0, 160.0, 32.0, true, 160.0);
		require(up5 >= 1.0, "a small upward warp still costs extra");
		require(up30 > up5 + 1.0, "a 30 block warp up costs much more than climbing curves, got " + up30);
		require(up30 <= 3.2, "capped, so it still wins when nothing else works");
	}

	/** Sneak flickers on and off for one tick; a player holds the key. */
	private static void checkSneakHold() {
		boolean[] want = {true, false, true, false, false, true, true, false, true, false, false, false, false, false, false, false};
		boolean held = false;
		int run = 0;
		int heldTicks = 0;
		int releasedTicks = 99;
		List<Integer> runs = new ArrayList<>();
		for (boolean w : want) {
			boolean next = TikiMoveRules.sneakHold(held, w, heldTicks, releasedTicks);
			if (next != held && run > 0) {
				runs.add(run);
				run = 0;
			}
			run++;
			if (next) {
				heldTicks = held ? heldTicks + 1 : 1;
				releasedTicks = 0;
			} else {
				releasedTicks = held ? 1 : releasedTicks + 1;
				heldTicks = 0;
			}
			held = next;
		}
		for (int r : runs) require(r >= 2, "no one-tick press or release, runs=" + runs);
		require(!TikiMoveRules.sneakHold(true, false, 9, 0), "a long hold may let go");
	}

	private static void checkEtherDwell() {
		require(TikiMoveRules.etherClickDwellMs(0.0, false, 12) >= 90L, "a ground warp settles at least 90 ms");
		require(TikiMoveRules.etherClickDwellMs(0.999, false, 12) <= 170L, "but not much longer");
		require(TikiMoveRules.etherClickDwellMs(0.999, true, 6) <= 6 * 50L / 3 + 1, "a falling warp fits in the fall window");
		require(TikiMoveRules.etherClickDwellMs(0.0, true, 6) >= 50L, "a falling warp still waits a tick");
	}

	private static void checkEtherRotationCalmer() {
		geiler.addons.client.macros.rotation.RotationConfig.Settings base = new geiler.addons.client.macros.rotation.RotationConfig.Settings();
		geiler.addons.client.macros.rotation.RotationConfig.Settings ether = TikiCurveLogic.etherAerialRotationSettings(base);
		geiler.addons.client.macros.rotation.RotationConfig.Settings chain = TikiCurveLogic.aerialRotationSettings(base);
		require(ether.paceMax < chain.paceMax, "an Etherwarp turn is calmer than an AOTV flick");
		require(ether.timeMinMs >= 110.0, "an Etherwarp turn takes at least 110 ms");
		require(ether.reactionMaxMs > 0.0, "an Etherwarp turn has a reaction time");
	}

	/** Recorded routes: 8 of 364 Etherwarps go up, 31 are under 10 m, 10 dip to a non-Tiki spot and climb again. */
	private static void checkEtherwarpStyle() {
		double level = TikiMoveRules.etherwarpStylePenalty(140.0, 138.0, 22.0, true, 138.0);
		require(level == 0.0, "a normal Etherwarp onto a Tiki costs nothing extra, got " + level);
		require(TikiMoveRules.etherwarpStylePenalty(130.0, 140.0, 15.0, true, 140.0) >= 1.0, "an upward Etherwarp loses to climbing");
		require(TikiMoveRules.etherwarpStylePenalty(150.0, 135.0, 18.0, false, 150.0) >= 0.8, "dip down then climb again");
		require(TikiMoveRules.etherwarpStylePenalty(150.0, 135.0, 18.0, true, 135.0) == 0.0, "down onto the Tiki itself is fine");
		require(TikiMoveRules.etherwarpStylePenalty(140.0, 140.0, 4.0, true, 140.0) >= 1.0, "a 4 m Etherwarp is never worth it");
		double ew9 = TikiLivePlannerLogic.etherwarpEffectiveCost(9.0, 0.62) + TikiMoveRules.etherwarpStylePenalty(140.0, 140.0, 9.0, true, 140.0);
		require(ew9 > 2 * 0.55, "two right-clicks beat a 9 m Etherwarp, ew=" + ew9);
	}

	private static void checkEtherHandoffHold() {
		require(TikiMoveRules.etherHandoffHoldTicks(10.0, true) >= 6, "sneak plus a small turn still needs the fall window");
		require(TikiMoveRules.etherHandoffHoldTicks(90.0, false) > TikiMoveRules.etherHandoffHoldTicks(10.0, true),
			"a slot switch and a big turn need more");
		require(TikiMoveRules.etherHandoffHoldTicks(180.0, false) <= 12, "capped");
	}

	private static void checkHopLanding() {
		require(TikiCurveLogic.isHopLanding(11.0, 1), "a hop in flight that moved counts");
		require(!TikiCurveLogic.isHopLanding(2.5, 0), "falling with nothing in flight is not a hop");
		require(TikiCurveLogic.isHopLanding(10.0, 0), "a late teleport after the lag release still counts");
	}

	private static void checkLookNeverBehind() {
		List<TikiTransitGraph.CurveSample> curve = List.of(
			new TikiTransitGraph.CurveSample(10.0, 140.0, 0.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(20.0, 140.0, 0.0, 0f, 0f, 95L),
			new TikiTransitGraph.CurveSample(30.0, 140.0, 0.0, 0f, 0f, 95L));
		require(TikiCurveLogic.forwardIndex(curve, 0, 0.0, 0.0) == 0, "point ahead is kept");
		require(TikiCurveLogic.forwardIndex(curve, 0, 14.0, 0.0) == 1, "a passed point is skipped");
		require(TikiCurveLogic.forwardIndex(curve, 0, 35.0, 0.0) == 2, "never past the last point");
	}

	private static void checkWallStall() {
		require(TikiCurveLogic.chainStallWeight(5.0, true, true) > TikiCurveLogic.chainStallWeight(5.0, true),
			"aimed straight into a wall stalls faster");
		require(TikiCurveLogic.chainStallWeight(30.0, true, true) == 1, "still turning is not judged");
	}

	private static void checkHumanTiming() {
		require(TikiMoveRules.reactionPauseMs(0.0) >= 80L && TikiMoveRules.reactionPauseMs(0.999) <= 230L, "short reaction pause");
		for (double bias : new double[] {0.0, 0.5, 1.0}) {
			for (double r : new double[] {0.0, 0.5, 0.999}) {
				long gap = TikiMoveRules.spamGapMs(90, 140, bias, r);
				require(gap >= 90 && gap <= 140, "gap stays in the configured range, got " + gap);
			}
		}
		require(TikiMoveRules.spamGapMs(90, 140, 1.0, 0.5) > TikiMoveRules.spamGapMs(90, 140, 0.0, 0.5), "a slow leg clicks slower");
	}

	/** Ground physics: speed decays by 0.546 a tick, walking adds 0.098, creeping 0.03. */
	private static void checkBraking() {
		for (double start : new double[] {3.6, 4.4, 6.0, 8.0, 15.0}) {
			double dist = start;
			double speed = 0.0;
			boolean moving = false;
			boolean stopped = false;
			for (int tick = 0; tick < 200; tick++) {
				TikiMoveRules.Step step = TikiMoveRules.step(dist, speed, 1.5, 2.95, moving);
				require(!(stopped && step != TikiMoveRules.Step.STOP), "stopped, then moved again (start " + start + ")");
				moving = step != TikiMoveRules.Step.STOP;
				if (!moving && tick > 0) stopped = true;
				speed = speed * 0.546 + (step == TikiMoveRules.Step.WALK ? 0.098 : step == TikiMoveRules.Step.CREEP ? 0.03 : 0.0);
				dist -= speed;
			}
			require(dist >= 1.5 && dist <= 2.95, "approach from " + start + " settles inside the band, got " + dist);
		}
		require(TikiMoveRules.step(3.1, 0.0, 1.5, 2.95, false) == TikiMoveRules.Step.STOP, "just outside the band while standing: stay");
		require(TikiMoveRules.step(5.0, 0.0, 1.5, 2.95, false) == TikiMoveRules.Step.WALK, "clearly out of the band: walk");
	}

	private static void checkWalkRules() {
		require(TikiMoveRules.walkInsteadOfTeleport(true, 3.4, 0.0, true), "a 3.4 block warp on flat ground is walked");
		require(!TikiMoveRules.walkInsteadOfTeleport(true, 9.0, 0.0, true), "9 blocks may teleport");
		require(!TikiMoveRules.walkInsteadOfTeleport(true, 3.0, 2.0, true), "two up cannot be walked");
		require(!TikiMoveRules.walkInsteadOfTeleport(false, 3.0, 0.0, true), "mid-air keeps the planned move");
		require(!TikiMoveRules.walkInsteadOfTeleport(true, 3.0, 0.0, false), "no clear ground line keeps the planned move");
		require(TikiMoveRules.lockOnTarget(11.0, true), "a visible Tiki within 12 blocks holds the camera");
		require(!TikiMoveRules.lockOnTarget(11.0, false) && !TikiMoveRules.lockOnTarget(13.0, true), "hidden or far: no lock");
	}

	private static void checkSpawnLaunch() {
		require(TikiRecoveryRules.inSpawnBox(-719.5, 94.0, 141.5, -720.0, 94.0, 141.0), "standing on spawn");
		require(!TikiRecoveryRules.inSpawnBox(-710.0, 94.0, 141.0, -720.0, 94.0, 141.0), "10 blocks off is not spawn");
		require(!TikiRecoveryRules.inSpawnBox(-720.0, 111.0, 141.0, -720.0, 94.0, 141.0), "17 blocks up is not spawn");
		require(TikiRecoveryRules.launchClick(0, 12.0), "clear sky: click");
		require(TikiRecoveryRules.launchClick(2, 6.0), "third click still allowed");
		require(!TikiRecoveryRules.launchClick(3, 12.0), "three clicks are enough");
		require(!TikiRecoveryRules.launchClick(0, 2.0), "a ceiling stops the launch");
	}

	private static void checkBlockedHopAims() {
		List<double[]> aims = TikiCurveLogic.unblockAims(0.0, 0.0, 10.0, 100.0, 0.0);
		require(aims.size() == 5, "three raised and two yawed aims");
		require(aims.get(0)[1] == 101.0 && aims.get(1)[1] == 102.0 && aims.get(2)[1] == 103.0, "raised aims come first");
		for (int i = 3; i < 5; i++) {
			double[] a = aims.get(i);
			require(Math.abs(Math.hypot(a[0], a[2]) - 10.0) < 1.0E-6 && a[1] == 100.0, "a yawed aim keeps distance and height");
			require(Math.abs(Math.abs(Math.toDegrees(Math.atan2(a[2], a[0]))) - 15.0) < 1.0E-6, "yawed by 15 degrees");
		}
		require(Math.signum(aims.get(3)[2]) != Math.signum(aims.get(4)[2]), "one to each side");
	}

	private static final int[][] SPOTS = {
		{-731, 134, 153}, {-731, 130, 172}, {-729, 143, 179}, {-742, 136, 231}, {-759, 125, 245}, {-735, 128, 268},
		{-714, 135, 290}, {-700, 132, 288}, {-667, 133, 263}, {-661, 125, 245}, {-625, 133, 283}, {-614, 124, 281},
		{-596, 128, 284}, {-687, 131, 219}, {-637, 142, 161}, {-615, 143, 187}, {-591, 139, 175}, {-573, 136, 184},
		{-560, 144, 191}, {-544, 139, 208}, {-545, 131, 213}, {-600, 137, 235}, {-587, 152, 239}, {-603, 172, 231},
		{-674, 143, 146}, {-678, 163, 174},
	};

	private static List<int[]> spots() {
		return new ArrayList<>(List.of(SPOTS));
	}

	/** Standing at a goal loads the spots within 32 blocks; the tour must empty the list without going back and forth. */
	private static void checkScoutTour() {
		TikiScout scout = new TikiScout();
		List<int[]> unseen = spots();
		double x = -720.0;
		double z = 141.0;
		double length = 0.0;
		List<String> visited = new ArrayList<>();
		for (int leg = 0; leg < 26 && !unseen.isEmpty(); leg++) {
			TikiScout.Goal goal = scout.goal(x, z, unseen);
			require(goal != null, "unseen spots always give a goal");
			String key = Math.round(goal.getX()) + "," + Math.round(goal.getZ());
			require(!visited.contains(key), "a group is visited once: " + key);
			visited.add(key);
			length += Math.hypot(goal.getX() - x, goal.getZ() - z);
			x = goal.getX();
			z = goal.getZ();
			double px = x;
			double pz = z;
			unseen.removeIf(s -> Math.hypot(s[0] + 0.5 - px, s[2] + 0.5 - pz) <= 32.0);
		}
		require(unseen.isEmpty(), "the tour sees every spot, left " + unseen.size());
		require(length < 800.0, "the tour is not a ping-pong, length " + Math.round(length));
		require(scout.goal(x, z, unseen) == null, "nothing unseen: no goal");
	}

	private static void checkScoutCommitment() {
		TikiScout scout = new TikiScout();
		List<int[]> unseen = spots();
		TikiScout.Goal first = scout.goal(-720.0, 141.0, unseen);
		TikiScout.Goal later = scout.goal(-560.0, 200.0, unseen);
		require(first.getX() == later.getX() && first.getZ() == later.getZ(), "the goal is kept while its spots are unseen");
		scout.legFailed();
		require(scout.goal(-720.0, 141.0, unseen).getX() == first.getX(), "one failed leg keeps the goal");
		scout.legFailed();
		TikiScout.Goal second = scout.goal(-720.0, 141.0, unseen);
		require(second.getX() != first.getX() || second.getZ() != first.getZ(), "two failed legs skip the goal");
		scout.reached();
		TikiScout.Goal third = scout.goal(-720.0, 141.0, unseen);
		require(third.getX() != second.getX() || third.getZ() != second.getZ(), "reached and still unseen: skip");
	}

	private static void checkRecoveryLadder() {
		require(next(false, 500L, 12.0, true, false, 0L, false) == TikiRecoveryRules.Action.NONE, "nothing to reach: do nothing");
		require(next(true, 500L, 8.0, true, false, 0L, false) == TikiRecoveryRules.Action.LAUNCH_UP, "first: straight up");
		require(next(true, 500L, 2.0, true, false, 0L, false) == TikiRecoveryRules.Action.GO_KNOWN, "ceiling: go to a known spot");
		require(next(true, 2_000L, 2.0, false, false, 0L, false) == TikiRecoveryRules.Action.NONE, "nothing to try yet: wait");
		require(next(true, 8_500L, 8.0, true, false, 0L, false) == TikiRecoveryRules.Action.WARP, "after 8 s: warp");
		require(next(true, 9_000L, 8.0, true, true, 1_000L, false) == TikiRecoveryRules.Action.NONE, "wait for the warp");
		require(next(true, 12_000L, 8.0, true, true, 3_100L, false) == TikiRecoveryRules.Action.LOBBY_HOP, "warp did nothing: hop");
		require(next(true, 9_000L, 8.0, true, true, 1_000L, true) == TikiRecoveryRules.Action.LAUNCH_UP, "back at spawn: up again");
		require(next(true, 17_000L, 8.0, true, true, 9_000L, true) == TikiRecoveryRules.Action.LOBBY_HOP, "still stuck after the warp: hop");
	}

	private static TikiRecoveryRules.Action next(boolean spotsLeft, long stuckMs, double gain, boolean known, boolean warped,
		long sinceWarpMs, boolean moved) {
		return TikiRecoveryRules.next(spotsLeft, stuckMs, gain, known, warped, sinceWarpMs, moved);
	}

	private static void checkNeverSeen() {
		TikiLobbyState lobby = new TikiLobbyState();
		lobby.reset(List.of(new int[] {1, 1, 1}, new int[] {2, 2, 2}));
		lobby.observe(1, 1, 1, false, 1_000L);
		lobby.expire(200_000L, 120_000L);
		require(lobby.unseenSpots().size() == 2, "an old empty spot is due for a recheck");
		require(lobby.neverSeenSpots().size() == 1 && lobby.neverSeenSpots().get(0)[0] == 2, "but it has been seen");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
