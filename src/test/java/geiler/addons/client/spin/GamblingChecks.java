package geiler.addons.client.spin;

import java.util.ArrayList;
import java.util.List;

/** Offline checks for the coin, plinko and roulette rules. */
public final class GamblingChecks {
	private GamblingChecks() { }

	private static List<SpinEntry> entries(double... chances) {
		List<SpinEntry> list = new ArrayList<>();
		for (int i = 0; i < chances.length; i++) list.add(new SpinEntry("E" + i, chances[i]));
		return list;
	}

	public static void run() {
		roulette();
		List<SpinEntry> three = entries(50, 30, 20);
		check(GamblingRules.choose(three, 2, 0.01) == 2, "an armed entry wins whatever the roll");
		check(GamblingRules.choose(three, -1, 0.01) == 0 && GamblingRules.choose(three, 7, 0.9) == 2, "no or bad arming falls back to the roll");
		check(GamblingRules.choose(entries(100, 0), 1, 0.2) == 0, "an entry that cannot win is never armed");

		check(GamblingRules.coinFaces(three).size() == 2 && GamblingRules.coinFaces(entries(100)).size() == 1, "a coin takes the first two entries");
		check(GamblingRules.coinPick(entries(100), 0.5) == -1, "a single entry cannot be flipped");
		check(GamblingRules.coinPick(entries(50, 50), 0.2) == 0 && GamblingRules.coinPick(entries(50, 50), 0.8) == 1, "even coin");
		check(GamblingRules.coinPick(entries(80, 20, 0), 0.7) == 0 && GamblingRules.coinPick(entries(80, 20, 0), 0.9) == 1, "weighted coin");
		check(GamblingRules.visibleFace(0) == 0 && GamblingRules.visibleFace(100) == 1 && GamblingRules.visibleFace(-100) == 1
			&& GamblingRules.visibleFace(360) == 0, "the face flips every half turn");
		for (int face = 0; face < 2; face++) {
			check(GamblingRules.visibleFace(GamblingRules.coinAngle(face, 5)) == face, "the toss lands on face " + face);
		}

		List<SpinEntry> buckets = entries(10, 40, 50);
		for (int winner = 0; winner < 3; winner++) {
			for (double inside : new double[] {0, 0.5, 1}) {
				double target = GamblingRules.bucketTarget(buckets, winner, inside);
				check(SpinWheelRules.pick(buckets, target) == winner, "target " + target + " lies in bucket " + winner);
				double[] path = GamblingRules.plinkoPath(target, GamblingRules.PLINKO_ROWS, new double[] {1, -1, 1, -1, 1, -1, 1, -1, 1});
				check(path.length == GamblingRules.PLINKO_ROWS + 1 && path[0] == 0.5 && path[GamblingRules.PLINKO_ROWS] == target,
					"path starts at the drop and ends on the target");
				for (double x : path) check(x >= 0 && x <= 1, "the ball stays on the board");
				double[] end = GamblingRules.plinkoBall(path, 1.0);
				check(Math.abs(end[0] - target) < 1e-9 && Math.abs(end[1] - 1.0) < 1e-9, "the ball ends on the target at the bottom");
				double[] start = GamblingRules.plinkoBall(path, 0.0);
				check(start[0] == 0.5 && start[1] == 0.0, "the ball starts at the drop");
			}
		}
		int pegs = 0;
		double last = 0;
		for (int step = 1; step <= 50; step++) {
			double now = step / 50.0;
			pegs += GamblingRules.pegsPassed(GamblingRules.PLINKO_ROWS, last, now);
			last = now;
		}
		check(pegs == GamblingRules.PLINKO_ROWS, "every row is counted once: " + pegs);

		for (int winner = 0; winner < 3; winner++) {
			double center = GamblingRules.pocketCenter(three, winner);
			for (double rotation : new double[] {0, 123.4, 700}) {
				double ball = GamblingRules.rouletteBallAngle(rotation, center, 1.0, 5);
				check(SpinWheelRules.entryAtPointer(three, rotation, ball) == winner, "the ball rests in pocket " + winner);
			}
		}
		java.util.Map<String, Boolean> enabled = new java.util.HashMap<>(java.util.Map.of("Spin Wheel", true));
		java.util.Map<String, Boolean> toggles = new java.util.HashMap<>(java.util.Map.of("Spin Wheel.confetti", false, "Other.x", true));
		check(geiler.addons.client.config.ModConfigMigrations.migrateSpinWheelToGambling(enabled, toggles), "the old module name migrates");
		check(Boolean.TRUE.equals(enabled.get("Gambling")) && !enabled.containsKey("Spin Wheel")
			&& Boolean.FALSE.equals(toggles.get("Gambling.confetti")) && !toggles.containsKey("Spin Wheel.confetti")
			&& Boolean.TRUE.equals(toggles.get("Other.x")), "enabled state and switches move to Gambling");
		check(!geiler.addons.client.config.ModConfigMigrations.migrateSpinWheelToGambling(enabled, toggles), "the migration runs once");

		check(GamblingRules.rouletteBallAngle(0, 10, 0.0, 5) < GamblingRules.rouletteBallAngle(0, 10, 1.0, 5), "the ball slows toward its pocket");
	}

	/** A standard European wheel: 37 pockets in the real order, 18 red, 18 black, one green zero. */
	private static void roulette() {
		List<SpinEntry> pockets = GamblingRules.roulettePockets();
		check(pockets.size() == 37 && pockets.get(0).name.equals("0") && pockets.get(1).name.equals("32") && pockets.get(36).name.equals("26"),
			"37 pockets in wheel order, 0 then 32 ... 26");
		check(pockets.stream().map(p -> p.name).distinct().count() == 37, "every number once");
		check(Math.abs(pockets.stream().mapToDouble(SpinEntry::getChance).sum() - 100.0) < 1e-6, "equal chances that add up to 100");
		long red = pockets.stream().filter(p -> GamblingRules.rouletteColor(Integer.parseInt(p.name)) == GamblingRules.RouletteColor.RED).count();
		check(red == 18 && GamblingRules.rouletteColor(0) == GamblingRules.RouletteColor.GREEN, "18 red and a green zero");
		for (int i = 1; i < 37; i++) {
			int a = Integer.parseInt(pockets.get(i).name), b = Integer.parseInt(pockets.get((i % 36) + 1).name);
			if (i < 36) check(GamblingRules.rouletteColor(a) != GamblingRules.rouletteColor(b), "red and black alternate around the wheel");
		}
		check(GamblingRules.rouletteBets(17).equals("Black \u00b7 Odd \u00b7 1-18 \u00b7 2nd dozen \u00b7 2nd column"), "17 bets");
		check(GamblingRules.rouletteBets(36).equals("Red \u00b7 Even \u00b7 19-36 \u00b7 3rd dozen \u00b7 3rd column"), "36 bets");
		check(GamblingRules.rouletteBets(0).equals("Green"), "zero wins no outside bet");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("GamblingChecks: " + message);
	}
}
