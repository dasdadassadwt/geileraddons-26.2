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
		keys();
		platformArms();
		staminaRim();
		dodging();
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
		require(ForcePlanner.choose(g, 0.5, 0.5, pair).getId() == 2, "without a current target the better one wins");
		ForcePlanner.Target first = ForcePlanner.choose(g, 0.5, 0.5, pair.subList(0, 1));
		require(ForcePlanner.choose(g, 0.5, 0.5, pair, first).getId() == 1, "a slightly better one does not steal the current target");
		pair.add(new ForcePlanner.Zombie(3, 4.5, 2.5, 40));
		require(ForcePlanner.choose(g, 0.5, 0.5, pair, first).getId() == 3, "a much better one does");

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
		// Something else at the floor's height beside the arena is not part of it.
		double[] middle = g.center().clone();
		int size = g.size();
		for (int x = 15; x < 25; x++) g.add(x, 3);
		g.keepPieceAt(0, 0);
		require(g.size() == size && g.center()[0] == middle[0], "only the piece of floor the player stands on is kept");
		g.keepPieceAt(40, 40);
		require(g.size() == size, "with no floor under the player nothing is dropped");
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
		// Feet over the far edge of block 0: still a two-block gap to block 3, and the jump is due now.
		ParkourPlanner.Move over = ParkourPlanner.plan(1.1, 0.5, 64.0, true, 3, 63, 0, 0, 0);
		require(over.getJump() && over.getSprint(), "with the feet over the edge it jumps instead of walking off");
	}

	private static void tenacity() {
		DojoGrid g = disc(8);
		double ring = TenacityPlanner.ringRadius(g, 0.5, 0.5, 1.0);
		require(ring >= 5.0 && ring <= 7.0, "the ring sits inside the rim by the margin");
		require(TenacityPlanner.ringAlive(g, 0.5, 0.5, ring) > 0.5, "a whole ring is alive");
		require(TenacityPlanner.ringAlive(disc(2), 0.0, 0.0, 6.0) < 0.5, "a missing ring reads as dead");
		require(TenacityPlanner.shrink(disc(5), 0.5, 0.5, 8.0) == 7.0 && TenacityPlanner.shrink(disc(2), 0.5, 0.5, 4.0) == 4.0,
			"a dead ring shrinks, but never to standing in the middle");
		// Nothing in the air: round the ring in the same direction.
		TenacityPlanner.Steer calm = steer(g, ring, ring, 0.5, new ArrayList<>(), Float.NaN, 1);
		require(!Float.isNaN(calm.getYaw()) && calm.getDirection() == 1 && Math.abs(calm.getYaw()) < 60f, "it runs on round the ring (+z first)");
		// A fireball landing on the way in half a second: it does not run into it.
		List<TenacityPlanner.Fireball> ahead = new ArrayList<>();
		ahead.add(new TenacityPlanner.Fireball(ring, 69.0, 3.0, 0.0, -0.5, 0.0, 10.0));
		TenacityPlanner.Steer away = steer(g, ring, ring, 0.5, ahead, Float.NaN, 1);
		require(away.getNearest() > 1.9, "it keeps off the landing spot (nearest " + away.getNearest() + ")");
	}

	private static TenacityPlanner.Steer steer(DojoGrid g, double ring, double x, double z, List<TenacityPlanner.Fireball> fireballs, float yaw, int way) {
		return TenacityPlanner.steer(g, 0.5, 0.5, ring, 1.0, x, 64.0, z, 0.0, 0.0, 0.13, fireballs, 3.0, yaw, way);
	}

	/** Keys stay pressed for a heading between two key directions, and give way only at the floor's edge. */
	private static void keys() {
		int held = DojoKeys.NONE;
		int changes = 0;
		Random random = new Random(11);
		for (int i = 0; i < 100; i++) {
			int next = DojoKeys.pick(67.0 + random.nextDouble() * 10.0 - 5.0, held, 90.0, s -> true);
			if (held != DojoKeys.NONE && next != held) changes++;
			held = next;
		}
		require(changes == 0, "a heading between D and W+D keeps one of them, not both in turns (changed " + changes + " times)");
		require(DojoKeys.pick(10.0, 2, 90.0, s -> true) == 0, "a held direction that is clearly wrong is let go");
		require(DojoKeys.pick(-170.0, 4, 90.0, s -> true) == 4, "S is kept across the wrap");
		require(DojoKeys.pick(5.0, 0, 90.0, s -> s != 0) == 1, "at an edge ahead it goes along it");
		require(DojoKeys.pick(0.0, 0, 90.0, s -> s == 4) == DojoKeys.NONE, "never the other way to keep moving");
		require(DojoKeys.forward(7) && !DojoKeys.forward(2), "sprint goes with W");
	}

	/** Force on a round platform with an arm each way: zombies on the arms and in the middle are targets too. */
	private static void platformArms() {
		for (int half = 0; half <= 1; half++) {
			DojoGrid g = disc(11);
			for (int d = 11; d <= 16; d++) for (int w = -half; w <= half; w++) {
				g.add(d, w);
				g.add(-d, w);
				g.add(w, d);
				g.add(w, -d);
			}
			double[][] out = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
			for (double[] o : out) {
				List<ForcePlanner.Zombie> one = new ArrayList<>();
				one.add(new ForcePlanner.Zombie(1, 0.5 + o[0] * 15.0, 0.5 + o[1] * 15.0, 10));
				ForcePlanner.Target t = ForcePlanner.choose(g, 0.5, 0.5, one);
				require(t != null, "a zombie out on an arm is a target (half width " + half + ")");
				require(t.getPushX() * o[0] + t.getPushZ() * o[1] > 0.9, "and is pushed out along the arm");
				require(g.safe(t.getStandX(), t.getStandZ(), 0.3) && t.getStandX() * o[0] + t.getStandZ() * o[1] > 12.0, "from a spot on the arm itself");
			}
			List<ForcePlanner.Zombie> middle = new ArrayList<>();
			middle.add(new ForcePlanner.Zombie(2, 0.5, 0.5, 10));
			require(ForcePlanner.choose(g, 5.5, 0.5, middle) != null, "a zombie in the middle, far from every edge, is a target");
		}
	}

	private static void staminaRim() {
		// The spot it lines up at fits the body even when the walk stops 0.15 short.
		List<StaminaPlanner.Hole> holes = new ArrayList<>();
		holes.add(new StaminaPlanner.Hole(0, 64, 2, 1, 66, 4, 1, 0));
		StaminaPlanner.Plan low = StaminaPlanner.plan(10.0, 0.5, 64.0, holes, 0.12, 0.2);
		require(!low.getRetreat() && low.getTargetZ() - 0.15 - 0.3 >= 2.0, "the body clears the hole's near side");
		// Wall too near to reach the hole: away from it and toward the hole at once.
		List<StaminaPlanner.Hole> near = new ArrayList<>();
		near.add(new StaminaPlanner.Hole(8, 64, 6, 9, 66, 8, 1, 0));
		StaminaPlanner.Plan back = StaminaPlanner.plan(10.0, 1.0, 64.0, near, 0.2, 0.2);
		require(back.getRetreat() && back.getTargetX() > 10.0 && back.getTargetZ() > 1.5, "a retreat also closes in on the hole");
	}

	/**
	 * A minute of Tenacity: ghasts round the arena shoot at where the player is, each fireball breaks the floor it lands on, the keys
	 * and the turning view move the player as in the game. It is hardly ever hit, stays on and does not jerk about.
	 */
	private static void dodging() {
		int hits = 0;
		int runs = 0;
		double turned = 0.0;
		int ticks = 0;
		for (int seed = 1; seed <= 6; seed++) for (double speed : new double[] { 0.5, 0.9 }) {
			runs++;
			Random random = new Random(seed);
			DojoGrid g = disc(11);
			double ring = TenacityPlanner.ringRadius(g, 0.5, 0.5, 1.0);
			double x = 0.5, z = 0.5, vx = 0.0, vz = 0.0;
			float view = 0f;
			float yaw = Float.NaN;
			int way = 1;
			int held = DojoKeys.NONE;
			List<double[]> balls = new ArrayList<>();
			for (int t = 0; t < 1200; t++) {
				if (t % 40 == 0) for (int n = 0; n <= t / 400; n++) {
					double a = random.nextDouble() * Math.PI * 2;
					double bx = 0.5 + Math.cos(a) * 22.0, by = 70.0, bz = 0.5 + Math.sin(a) * 22.0;
					double dx = x - bx, dy = 64.0 - by, dz = z - bz, len = Math.sqrt(dx * dx + dy * dy + dz * dz);
					balls.add(new double[] { bx, by, bz, dx / len * speed, dy / len * speed, dz / len * speed });
				}
				List<TenacityPlanner.Fireball> seen = new ArrayList<>();
				for (double[] b : balls) seen.add(new TenacityPlanner.Fireball(b[0], b[1], b[2], b[3], b[4], b[5], (b[1] - 64.0) / -b[4]));
				ring = TenacityPlanner.shrink(g, 0.5, 0.5, ring);
				TenacityPlanner.Steer s = TenacityPlanner.steer(g, 0.5, 0.5, ring, 1.0, x, 64.0, z, vx, vz, 0.13, seen, 3.0, yaw, way);
				way = s.getDirection();
				yaw = s.getYaw();
				if (!Float.isNaN(yaw)) {
					float off = net.minecraft.util.Mth.wrapDegrees(yaw - view);
					double fx = x, fz = z, mx = vx, mz = vz;
					float from = view;
					java.util.function.IntPredicate stays = k -> {
						double a = Math.toRadians(from + k * 45f);
						return g.slideStays(fx, fz, mx - Math.sin(a) * 0.13, mz + Math.cos(a) * 0.13);
					};
					held = DojoKeys.pick(off, held, 90.0, stays);
					if (held == DojoKeys.NONE && !g.slideStays(x, z, vx, vz)) held = DojoKeys.pick(off, DojoKeys.NONE, 180.0, stays);
					if (held != DojoKeys.NONE) {
						double r = Math.toRadians(view + held * 45f);
						double push = DojoKeys.forward(held) ? 0.13 : 0.1;
						vx -= Math.sin(r) * push;
						vz += Math.cos(r) * push;
					}
					float turn = Math.max(-18f, Math.min(18f, off));
					view += turn;
					turned += Math.abs(turn);
				} else held = DojoKeys.NONE;
				x += vx;
				z += vz;
				vx *= 0.546;
				vz *= 0.546;
				ticks++;
				require(g.holdsBody(x, z), "it stays on the floor (seed " + seed + " tick " + t + " speed " + speed + ")");
				for (java.util.Iterator<double[]> it = balls.iterator(); it.hasNext(); ) {
					double[] b = it.next();
					for (int i = 0; i < 3; i++) b[i] += b[i + 3];
					if (Math.sqrt((b[0] - x) * (b[0] - x) + (b[1] - 64.9) * (b[1] - 64.9) + (b[2] - z) * (b[2] - z)) < 1.3) {
						hits++;
						System.out.println("dojo dodging: hit seed=" + seed + " speed=" + speed + " tick=" + t + " cells=" + g.size() + " ring=" + ring + " nearest=" + s.getNearest() + " cost=" + s.getCost() + " yaw=" + yaw + " view=" + view + " keys=" + held + " at=" + x + "," + z);
						it.remove();
					} else if (b[1] <= 64.0) {
						g.remove((int) Math.floor(b[0]), (int) Math.floor(b[2]));
						it.remove();
					}
				}
			}
		}
		System.out.println("dojo dodging: runs=" + runs + " hits=" + hits + " turnPerTick=" + turned / ticks);
		// Three ghasts at once late in a run can leave no way out, so one hit in all the runs is let through.
		require(hits <= 1, "it is hardly ever hit in " + runs + " simulated minutes (hits " + hits + ")");
		require(turned / ticks < 6.0, "the view bends, it does not jerk (" + turned / ticks + " degrees a tick)");
	}

	private static void force() {
		DojoGrid g = disc(6);
		List<ForcePlanner.Zombie> zombies = new ArrayList<>();
		zombies.add(new ForcePlanner.Zombie(1, 4.5, 0.5, -20));
		zombies.add(new ForcePlanner.Zombie(2, 0.5, 4.5, 10));
		zombies.add(new ForcePlanner.Zombie(3, -4.5, 0.5, 30));
		ForcePlanner.Target t = ForcePlanner.choose(g, 0.5, 0.5, zombies);
		require(t != null && t.getId() != 1, "a negative zombie is never a target");
		require(t.getId() == 3, "more points for the same work wins");
		// The stand point is on the far side of the zombie from the lava edge.
		require(t.getStandX() > -4.5, "the stand pushes the zombie toward the edge");
		List<ForcePlanner.Zombie> onlyNegative = new ArrayList<>();
		onlyNegative.add(new ForcePlanner.Zombie(4, 3.5, 0.5, -10));
		require(ForcePlanner.choose(g, 0.5, 0.5, onlyNegative) == null, "only negatives: nothing to hit");
		// A negative standing on the hit line blocks that target.
		List<ForcePlanner.Zombie> blocked = new ArrayList<>();
		blocked.add(new ForcePlanner.Zombie(5, -4.5, 0.5, 30));
		blocked.add(new ForcePlanner.Zombie(6, -3.6, 0.5, -30));
		require(ForcePlanner.choose(g, 0.5, 0.5, blocked) == null, "a negative in front of the target blocks it");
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
		// CHALLENGE FAILED, then the teleport out: the test is over, the module must stay on for the next one.
		require(DojoFailsafe.applies(DojoRules.Test.FORCE, DojoRules.Test.FORCE, true), "a server move during the test counts");
		require(!DojoFailsafe.applies(DojoRules.Test.FORCE, DojoRules.Test.NONE, false), "the teleport after the test ended does not");
		require(DojoFailsafe.switchesOff("player input key=key.forward") && DojoFailsafe.switchesOff("player input: screen InventoryScreen")
			&& DojoFailsafe.switchesOff("failsafe: server teleport"), "the player taking over or a failsafe switches the module off");
		require(!DojoFailsafe.switchesOff("test over") && !DojoFailsafe.switchesOff("test changed"), "the end of a test does not");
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
