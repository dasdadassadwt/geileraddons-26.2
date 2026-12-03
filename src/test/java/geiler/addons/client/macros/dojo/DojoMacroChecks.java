package geiler.addons.client.macros.dojo;

import geiler.addons.client.dojo.DojoRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.world.phys.Vec3;

/** Offline checks for the Dojo Macro's pure planners: grid, parkour, Tenacity, Force, Mastery, Stamina, aim and failsafe. */
public final class DojoMacroChecks {
	private DojoMacroChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		grid();
		parkour();
		tenacity();
		force();
		mastery();
		ballistics();
		stamina();
		aim();
		failsafe();
		rules();
		view();
		input();
		roundTwo();
	}

	private static void input() {
		java.util.Set<String> atStart = new java.util.HashSet<>(java.util.List.of("key.forward"));
		require(DojoInputWatch.check(java.util.Set.of("key.forward"), atStart) == null, "a key held at the start does not stop it");
		require(DojoInputWatch.check(java.util.Set.of(), atStart) == null && atStart.isEmpty(), "letting go clears it");
		require("key.forward".equals(DojoInputWatch.check(java.util.Set.of("key.forward"), atStart)), "pressed again, it stops");
		require("key.attack".equals(DojoInputWatch.check(java.util.Set.of("key.attack"), new java.util.HashSet<>())), "a new key stops it");
		try {
			String dojo = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "dojo", "DojoMacro.kt"));
			String killer = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "killer", "AreaKillerTrace.kt"));
			String pathfind = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "navigation", "PathfindMacro.kt"));
			String swap = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "input", "InputSwap.kt"));
			require(dojo.contains("AreaKillerMacro.stop(") && dojo.contains("PathfindMacro.stop("),
				"DojoMacro must stop AreaKillerMacro and PathfindMacro before taking input");
			require(killer.contains("DojoMacro.stop(") && pathfind.contains("DojoMacro.stop("),
				"AreaKillerMacro and PathfindMacro must stop DojoMacro before taking input");
			require(swap.contains("activeOwner"),
				"InputSwap must track a single active owner so overlapping attaches cannot lose real KeyboardInput");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read macro input ownership sources", error);
		}
	}

	/** Second live run: Force keeps its target, Stamina predicts the jump, Tenacity walks a circle off the flight lines, Control dodges arrows. */
	private static void roundTwo() {
		// Force: two equal zombies; the current one is kept unless another is clearly better.
		DojoGrid g = disc(6);
		List<ForcePlanner.Zombie> pair = new ArrayList<>();
		pair.add(new ForcePlanner.Zombie(1, -4.5, 0.5, 10));
		pair.add(new ForcePlanner.Zombie(2, 4.5, 0.5, 11));
		require(ForcePlanner.choose(g, 0.5, 0.5, pair, 1.0).getId() == 2, "without a current target the better one wins");
		require(ForcePlanner.choose(g, 0.5, 0.5, pair, 1.0, 1).getId() == 1, "a slightly better one does not steal the current target");
		pair.add(new ForcePlanner.Zombie(3, 4.5, 2.5, 40));
		require(ForcePlanner.choose(g, 0.5, 0.5, pair, 1.0, 1).getId() == 3, "a much better one does");

		// Stamina: a raised hole (65..67) 3 blocks off in x, wall moving +x at 0.25 a tick: no jump yet far off, a jump as it nears.
		List<StaminaPlanner.Hole> raised = new ArrayList<>();
		raised.add(new StaminaPlanner.Hole(7, 65, 2, 7.4, 67, 4, 1, 0));
		require(!StaminaPlanner.plan(10.0, 3.0, 64.0, raised, 0.25, 0.2).getJump(), "far off it waits to jump");
		double jumpAt = Double.NaN;
		for (double x = 10.0; x > 7.4; x -= 0.05) {
			if (StaminaPlanner.plan(x, 3.0, 64.0, raised, 0.25, 0.2).getJump()) { jumpAt = x; break; }
		}
		require(!Double.isNaN(jumpAt), "it jumps before the wall arrives");
		StaminaPlanner.Hole hole = raised.get(0);
		require(StaminaPlanner.passes(hole, jumpAt, 3.0, 64.0, 0.0, -1, 0.25, 0.0, 0), "the jump it takes clears the hole's bottom");
		double lagged = Double.NaN;
		for (double x = 10.0; x > 7.4; x -= 0.05) {
			if (StaminaPlanner.plan(x, 3.0, 64.0, raised, 0.25, 0.2, -1, 0.0, 4.0).getJump()) { lagged = x; break; }
		}
		require(!Double.isNaN(lagged) && lagged > jumpAt, "with lag it jumps earlier");
		List<StaminaPlanner.Hole> high = new ArrayList<>();
		high.add(new StaminaPlanner.Hole(7, 65.6, 2, 7.4, 68, 4, 1, 0));
		boolean plain = false;
		boolean boosted = false;
		for (double x = 10.0; x > 7.4; x -= 0.05) {
			plain |= StaminaPlanner.plan(x, 3.0, 64.0, high, 0.25, 0.2, -1).getJump();
			boosted |= StaminaPlanner.plan(x, 3.0, 64.0, high, 0.25, 0.2, 1).getJump();
		}
		require(!plain && boosted, "a hole 1.6 up is jumped only with Jump Boost II");

		// Tenacity: the ring point lies on the ring, ahead in the walking direction.
		double[] p = TenacityPlanner.ringPoint(0.0, 0.0, 5.0, 5.0, 0.0, 1, 0.6);
		require(Math.abs(Math.hypot(p[0], p[1]) - 5.0) < 1e-9 && p[1] > 0.0, "the ring point is on the ring, ahead counter-clockwise");
		List<double[]> line = new ArrayList<>();
		line.add(new double[] { -10.0, 0.5, 8.0, 0.5 });
		require(!TenacityPlanner.pathClear(0.5, 4.0, 0.5, -4.0, line), "a walk across a flight line is not clear");
		require(TenacityPlanner.pathClear(0.5, 4.0, 3.5, 5.0, line), "a walk beside it is");
		require(TenacityPlanner.pathClear(0.5, 1.0, 0.5, 5.0, line), "walking off a line is clear");
		require(!TenacityPlanner.pathClear(0.5, 2.0, 0.5, 0.0, line), "walking further onto it is not");
		require(!TenacityPlanner.clear(0.5, 2.6, line), "the flight line keeps a wide berth");

		// Discipline: the approach stops at the floor's edge on the way to a zombie past it.
		double[] spot = g.safeAlong(0.5, 0.5, 9.5, 0.5, 0.3);
		require(spot != null && spot[0] > 5.0 && g.safe(spot[0], spot[1], 0.3), "the approach walks as far as the floor allows");

		// Control: an arrow flying at the player comes close, one flying past does not.
		Vec3 player = new Vec3(0, 64, 0);
		require(DojoAim.closestApproach(new Vec3(10, 65, 0), new Vec3(-1.5, 0, 0), player, 20) < 1.0, "an arrow at the player is a threat");
		require(DojoAim.closestApproach(new Vec3(10, 65, 5), new Vec3(-1.5, 0, 0), player, 20) > 3.0, "one flying past is not");
		require(DojoAim.closestApproach(new Vec3(10, 65, 0), new Vec3(1.5, 0, 0), player, 20) > 9.0, "one flying away is not");
		Vec3 eased = DojoAim.smooth(new Vec3(0, 0, 0), new Vec3(4, 0, 0), 50L, 120.0);
		require(eased.x > 0.5 && eased.x < 2.0, "a late jump in the aim eases in instead of a flick");
		require(DojoAim.smooth(null, new Vec3(4, 0, 0), 50L, 120.0).x == 4.0, "with nothing before, it aims straight there");

		// The resting view wanders sideways a little, never far.
		Random random = new Random(5);
		for (int i = 0; i < 100; i++) require(Math.abs(DojoView.yawWander(random)) <= DojoView.YAW_WANDER, "the yaw wander stays small");
	}

	/** A filled disc of radius [r] round 0,0. */
	private static DojoGrid disc(int r) {
		DojoGrid grid = new DojoGrid();
		for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) if (x * x + z * z <= r * r) grid.add(x, z);
		return grid;
	}

	private static void grid() {
		DojoGrid g = disc(6);
		require(g.has(0, 0) && !g.has(7, 0), "the disc has its middle and not past its rim");
		require(g.edgeDistance(0, 0) > g.edgeDistance(5, 0) && g.edgeDistance(6, 0) == 1 && g.edgeDistance(9, 9) == 0,
			"edge distance grows inward, the rim is 1, outside is 0");
		require(g.safe(0.5, 0.5, 1.0) && !g.safe(6.9, 0.5, 0.5) && !g.safe(20.5, 0.5, 0.0),
			"a point is safe only with ground for the margin all round it");
		List<int[]> route = g.route(-3, 0, 3, 0, 1);
		require(route != null && route.get(route.size() - 1)[0] == 3, "a route crosses the disc");
		for (int x = -6; x <= 6; x++) g.remove(x, 0);
		require(g.route(0, -3, 0, 3, 1) == null, "a cut across the disc leaves no route");
		require(g.largestComponentSize() < disc(6).size(), "the cut splits the disc");
	}

	private static void parkour() {
		// Standing in the middle of block 0,0; next block right beside it at 1,0 on the same level.
		ParkourPlanner.Move step = ParkourPlanner.plan(0.5, 0.5, 64.0, true, 1, 63, 0);
		require(!step.getSprint() && !step.getJump() && Float.isNaN(step.getFaceYaw()), "a plain step walks, no sprint, no jump, no turn");
		require(Math.abs(step.getYaw() - (-90f)) < 1e-3, "east is yaw -90");
		ParkourPlanner.Move diagonal = ParkourPlanner.plan(0.5, 0.5, 64.0, true, 1, 63, 1);
		require(Math.abs(diagonal.getYaw() - (-45f)) < 1e-3 && !diagonal.getJump(), "a diagonal neighbour is a diagonal walk");
		// Two air blocks in between: turn, sprint, and jump only at the edge.
		ParkourPlanner.Move far = ParkourPlanner.plan(0.5, 0.5, 64.0, true, 3, 63, 0);
		require(far.getSprint() && !far.getJump() && !Float.isNaN(far.getFaceYaw()), "a two-block gap turns and sprints, no jump yet");
		ParkourPlanner.Move atEdge = ParkourPlanner.plan(0.85, 0.5, 64.0, true, 3, 63, 0);
		require(atEdge.getJump() && atEdge.getSprint(), "at the edge a two-block gap jumps");
		ParkourPlanner.Move oneGap = ParkourPlanner.plan(0.85, 0.5, 64.0, true, 2, 63, 0);
		require(oneGap.getJump() && !oneGap.getSprint(), "a one-block gap jumps from the edge without sprint");
		ParkourPlanner.Move air = ParkourPlanner.plan(0.85, 0.5, 64.0, false, 3, 63, 0);
		require(!air.getJump(), "no jump while in the air");
		ParkourPlanner.Move up = ParkourPlanner.plan(0.7, 0.5, 64.0, true, 1, 64, 0);
		require(up.getJump(), "a block one higher is jumped onto");
		require(ParkourPlanner.plan(1.5, 0.5, 64.0, true, 1, 63, 0).getStand(), "on the target's middle it stands");
	}

	private static void tenacity() {
		DojoGrid g = disc(8);
		double ring = TenacityPlanner.ringRadius(g, 0.0, 0.0, 1.0);
		require(ring >= 5.0 && ring <= 7.0, "the ring sits inside the rim by the margin");
		List<double[]> impacts = new ArrayList<>();
		impacts.add(new double[] { 6.5, 1.5 });
		int[] cell = TenacityPlanner.choose(g, 6.5, 0.5, impacts, ring, 1.0, 1);
		require(cell != null, "a cell is chosen");
		require(Math.hypot(cell[0] + 0.5 - 6.5, cell[1] + 0.5 - 1.5) >= 1.5, "never a cell within 1.5 blocks of an impact");
		require(g.edgeDistance(cell[0], cell[1]) >= 2 && g.safe(cell[0] + 0.5, cell[1] + 0.5, 1.0), "never an edge cell");
		// Ring gone: only a small middle is left; the fallback picks it.
		DojoGrid small = disc(2);
		int[] fallback = TenacityPlanner.choose(small, 0.5, 0.5, new ArrayList<>(), 6.0, 1.0, 1);
		require(fallback != null && Math.abs(fallback[0]) <= 1 && Math.abs(fallback[1]) <= 1, "with no ring left it holds the middle");
		require(TenacityPlanner.ringAlive(small, 0.0, 0.0, 6.0) < 0.5, "a missing ring reads as dead");
		// A fireball flying from x=-10 to an impact at x=8 along z=0.5 crosses the whole disc: no cell near that line, only its end.
		List<double[]> line = new ArrayList<>();
		line.add(new double[] { -10.0, 0.5, 8.0, 0.5 });
		for (int i = 0; i < 20; i++) {
			int[] c = TenacityPlanner.choose(g, 0.5 + (i % 5), 3.5, line, ring, 1.0, i % 2 == 0 ? 1 : -1);
			require(c != null && Math.abs(c[1] + 0.5 - 0.5) >= TenacityPlanner.PATH_CLEARANCE, "never a cell on a fireball's path");
		}
		require(!TenacityPlanner.clear(0.5, 0.5, line) && TenacityPlanner.clear(0.5, 4.0, line), "on the path is not clear, off it is");
	}

	private static void force() {
		DojoGrid g = disc(6);
		List<ForcePlanner.Zombie> zombies = new ArrayList<>();
		zombies.add(new ForcePlanner.Zombie(1, 4.5, 0.5, -20));
		zombies.add(new ForcePlanner.Zombie(2, 0.5, 4.5, 10));
		zombies.add(new ForcePlanner.Zombie(3, -4.5, 0.5, 30));
		ForcePlanner.Target t = ForcePlanner.choose(g, 0.5, 0.5, zombies, 1.0);
		require(t != null && t.getId() != 1, "a negative zombie is never a target");
		require(t.getId() == 3, "more points for the same work wins");
		// The stand point is on the far side of the zombie from the lava edge.
		require(t.getStandX() > -4.5, "the stand pushes the zombie toward the edge");
		List<ForcePlanner.Zombie> onlyNegative = new ArrayList<>();
		onlyNegative.add(new ForcePlanner.Zombie(4, 3.5, 0.5, -10));
		require(ForcePlanner.choose(g, 0.5, 0.5, onlyNegative, 1.0) == null, "only negatives: nothing to hit");
		// A negative standing on the hit line blocks that target.
		List<ForcePlanner.Zombie> blocked = new ArrayList<>();
		blocked.add(new ForcePlanner.Zombie(5, -4.5, 0.5, 30));
		blocked.add(new ForcePlanner.Zombie(6, -3.6, 0.5, -30));
		require(ForcePlanner.choose(g, 0.5, 0.5, blocked, 1.0) == null, "a negative in front of the target blocks it");
	}

	private static void mastery() {
		List<MasteryScheduler.Target> targets = new ArrayList<>();
		targets.add(new MasteryScheduler.Target(1, 2_000L));
		targets.add(new MasteryScheduler.Target(2, 2_300L));
		List<MasteryScheduler.Shot> plan = MasteryScheduler.plan(0L, 0L, targets, 1_000L);
		int total = 0;
		for (MasteryScheduler.Shot s : plan) total += s.getPoints();
		require(total == 48, "two colliding reds: one at yellow, one at red beats red alone (got " + total + ")");
		require(MasteryScheduler.points(2_000L, 2_000L) == 32 && MasteryScheduler.points(1_500L, 2_000L) == 16
			&& MasteryScheduler.points(-2_000L, 2_000L) == 8 && MasteryScheduler.points(9_000L, 2_000L) == 0, "points by color");
		List<MasteryScheduler.Target> one = new ArrayList<>();
		one.add(new MasteryScheduler.Target(7, 5_000L));
		List<MasteryScheduler.Shot> single = MasteryScheduler.plan(0L, 0L, one, 1_000L);
		require(single.size() == 1 && single.get(0).getReleaseMs() == 5_000L, "a lone target is released exactly at red");
		// Two reds at once: one behind (yaw 180), one ahead (yaw 10); the view is at 0. Same points either order: no turn round first.
		List<MasteryScheduler.Target> spread = new ArrayList<>();
		spread.add(new MasteryScheduler.Target(1, 4_000L, 180f));
		spread.add(new MasteryScheduler.Target(3, 4_000L, 10f));
		List<MasteryScheduler.Shot> turned = MasteryScheduler.plan(0L, 0L, spread, 1_000L, 0f);
		require(!turned.isEmpty() && turned.get(0).getId() == 3, "with equal points the target in front goes first, not the one behind");
	}

	private static void ballistics() {
		double pitch = BowBallistics.pitchFor(20.0, 0.0);
		require(pitch < 0.0 && pitch > -10.0, "a level shot at 20 blocks aims a little up");
		require(Math.abs(BowBallistics.heightAt(20.0, pitch)) < 0.1, "and lands at the target height");
		require(BowBallistics.pitchFor(10.0, 5.0) < BowBallistics.pitchFor(10.0, 0.0), "a higher target aims higher");
	}

	private static void stamina() {
		// Wall moving +x toward a player at x=10; two holes: z 2..3 (near) and z 8..9 (far).
		List<StaminaPlanner.Hole> holes = new ArrayList<>();
		holes.add(new StaminaPlanner.Hole(4, 64, 2, 5, 66, 4, 1, 0));
		holes.add(new StaminaPlanner.Hole(4, 64, 8, 5, 66, 10, 1, 0));
		StaminaPlanner.Plan p = StaminaPlanner.plan(10.0, 3.0, 64.0, holes, 0.25, 0.2);
		require(!p.getRetreat() && p.getTargetZ() >= 2.3 && p.getTargetZ() <= 3.7, "the reachable hole is chosen");
		require(!p.getJump(), "a floor hole is not jumped");
		List<StaminaPlanner.Hole> farOff = new ArrayList<>();
		farOff.add(new StaminaPlanner.Hole(9, 64, 30, 9.4, 66, 31, 1, 0));
		StaminaPlanner.Plan none = StaminaPlanner.plan(10.0, 3.0, 64.0, farOff, 0.25, 0.2);
		require(none.getRetreat() && none.getTargetX() > 10.0, "no reachable hole: back away along the wall's motion");
		// Jump Boost: plain jumps rise about 1.25, Jump Boost II about 2.
		require(Math.abs(StaminaPlanner.jumpHeight(-1) - 1.25) < 0.05, "a plain jump rises 1.25 (got " + StaminaPlanner.jumpHeight(-1) + ")");
		require(StaminaPlanner.jumpHeight(1) > 1.9, "Jump Boost II rises higher");
		List<StaminaPlanner.Hole> high = new ArrayList<>();
		high.add(new StaminaPlanner.Hole(9, 65.6, 2, 9.4, 68, 4, 1, 0));
		require(StaminaPlanner.plan(10.0, 3.0, 64.0, high, 0.25, 0.2, -1).getRetreat(),
			"a hole 1.6 up cannot be reached without Jump Boost");
		StaminaPlanner.Plan boosted = StaminaPlanner.plan(10.0, 3.0, 64.0, high, 0.25, 0.2, 1);
		require(!boosted.getRetreat(), "with Jump Boost II it is a way through");
		require(StaminaPlanner.riseTicks(1.0, -1) >= 3 && StaminaPlanner.riseTicks(1.0, -1) <= 6, "a jump reaches one block in a few ticks");
	}

	private static void aim() {
		Random random = new Random(7);
		for (int i = 0; i < 50; i++) {
			Vec3 p = DojoAim.pointIn(0, 0, 0, 1, 1, 1, 0.2, random);
			require(p.x >= 0.2 && p.x <= 0.8 && p.y >= 0.2 && p.y <= 0.8, "aim points stay inside the shrunk box");
		}
		Vec3 prev = new Vec3(0, 0, 0);
		Vec3 cur = new Vec3(0.3, 0.1, 0);
		require(DojoAim.predict(prev, cur, 0.15, 0.0).equals(cur), "zero lead aims at the skeleton itself");
		Vec3 ahead = DojoAim.predict(prev, cur, 0.15, 0.5);
		require(Math.abs(ahead.x - (0.3 + 2.0 * 0.5)) < 1e-9 && Math.abs(ahead.y - (0.1 + 0.1 * (0.1 / 0.15) * 0.5)) < 1e-9,
			"500 ms leads along the motion, vertical damped");
		require(DojoAim.leadSeconds(true, 400, 80L) == 0.23 && DojoAim.leadSeconds(false, 400, 80L) == 0.4, "auto is 150 ms + ping");
	}

	private static void failsafe() {
		Vec3 a = new Vec3(0, 64, 0);
		require(DojoFailsafe.trip(a, a, 10f, 10f, 5f, 5f, false) == null, "nothing changed: no trip");
		require("teleport".equals(DojoFailsafe.trip(a, new Vec3(3, 64, 0), 10f, 10f, 5f, 5f, false)), "a server move trips");
		require("rotation".equals(DojoFailsafe.trip(a, a, 10f, 50f, 5f, 5f, false)), "a server turn trips");
		require(DojoFailsafe.trip(a, new Vec3(3, 64, 0), 10f, 50f, 5f, 5f, true) == null, "the test start grace ignores it");
	}

	private static void rules() {
		require(DojoRules.forcePoints("+30") == 30 && DojoRules.forcePoints("-20 points") == -20 && DojoRules.forcePoints("zombie") == 0,
			"Force tags read as signed points");
		require("GOLD_SWORD".equals(DojoRules.disciplineSword(" Gold")) && DojoRules.disciplineSword("Nope Nope Nope") == null,
			"Discipline tags name the sword they need");
	}

	private static void view() {
		Random random = new Random(3);
		for (int i = 0; i < 200; i++) {
			float pitch = DojoView.idlePitch(random);
			require(pitch >= DojoView.IDLE_PITCH_MIN && pitch <= DojoView.IDLE_PITCH_MAX && DojoView.IDLE_PITCH_MAX <= 18f,
				"the idle view looks ahead, not down");
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
