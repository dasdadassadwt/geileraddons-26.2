package geiler.addons.client.diana;

import java.util.ArrayList;
import java.util.List;

/** Offline checks for the spade trail solver: a trail made from a known burrow and look gives that block back. */
public final class SpadeGuessChecks {
	private SpadeGuessChecks() {
	}

	public static void run() {
		double[] eye = {10.3, 72.62, -40.8};
		double[] look = normalize(0.6, -0.1, 0.79);
		int[] burrow = {74, 69, 51};
		List<double[]> trail = trail(eye, look, burrow);
		require(trail.size() >= 10, "the test trail is long enough");

		SpadeCurve curve = new SpadeCurve(trail.get(0), look);
		int[] two = curve.solve(trail.subList(0, 2), (x, y, z) -> true);
		require(same(two, burrow), "two particles give the exact block, got " + str(two));
		int[] five = curve.solve(trail.subList(0, 5), (x, y, z) -> true);
		require(same(five, burrow), "five particles give the same block");
		int[] gated = curve.solve(trail.subList(0, 3), (x, y, z) -> !(x == 74 && y == 69 && z == 51));
		require(same(gated, burrow), "an exact fit wins even on a block the spot list does not hold");

		SpadeGuess guess = new SpadeGuess();
		guess.onUse(eye[0], eye[1], eye[2], look[0], look[1], look[2], 0);
		for (int i = 0; i < 3; i++) guess.onTrailParticle(trail.get(i)[0], trail.get(i)[1], trail.get(i)[2], 50L + i * 100, (x, y, z) -> true);
		require(same(guess.getGuess(), burrow) && guess.getExact(), "the spade guess follows the trail and fits exactly");
		require(guess.onTrailParticle(500, 500, 500, 400, (x, y, z) -> true) == null, "a particle far off the trail is ignored");

		SpadeGuess late = new SpadeGuess();
		late.onUse(eye[0], eye[1], eye[2], look[0], look[1], look[2], 0);
		require(late.onTrailParticle(trail.get(0)[0], trail.get(0)[1], trail.get(0)[2], 3_500, (x, y, z) -> true) == null,
			"a trail more than 3 s after the use is not this use's");
		SpadeGuess none = new SpadeGuess();
		require(none.onTrailParticle(trail.get(0)[0], trail.get(0)[1], trail.get(0)[2], 10, (x, y, z) -> true) == null,
			"no trail without a spade use");

		SpadeGuess nowhere = new SpadeGuess();
		nowhere.onUse(eye[0], eye[1], eye[2], look[0], look[1], look[2], 0);
		for (int i = 0; i < trail.size(); i++) {
			double[] p = trail.get(i);
			nowhere.onTrailParticle(p[0], p[1] + (i % 2 == 0 ? 0 : 0.05), p[2], 50L + i * 100, (x, y, z) -> false);
		}
		require(nowhere.getGuess() == null, "with no block that can hold a burrow there is no guess, got " + str(nowhere.getGuess()));
	}

	/** Particle i of n on the spade's Bezier curve, as the game spaces them (step length 1.8875). */
	private static List<double[]> trail(double[] eye, double[] look, int[] b) {
		double[] p0 = {eye[0] + look[0], eye[1] + look[1], eye[2] + look[2]};
		double[] p3 = {b[0] + 0.5, b[1] + 1, b[2] + 0.5};
		double[] p1 = {p0[0] + 4 * look[0], p0[1] + 4 * look[1] + 3, p0[2] + 4 * look[2]};
		double[] p2 = {p3[0], p3[1] + 3, p3[2]};
		double length = 0;
		double[] last = at(p0, p1, p2, p3, 0);
		for (int i = 1; i <= 19; i++) {
			double[] now = at(p0, p1, p2, p3, i * 0.05);
			length += Math.sqrt(sq(now[0] - last[0]) + sq(now[1] - last[1]) + sq(now[2] - last[2]));
			last = now;
		}
		double n = length / 1.8875;
		List<double[]> out = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			double[] p = at(p0, p1, p2, p3, i / n);
			out.add(new double[] {(float) p[0], (float) p[1], (float) p[2]});
		}
		return out;
	}

	private static double[] at(double[] p0, double[] p1, double[] p2, double[] p3, double t) {
		double u = 1 - t;
		double a = u * u * u, b = 3 * u * u * t, c = 3 * u * t * t, d = t * t * t;
		return new double[] {
			a * p0[0] + b * p1[0] + c * p2[0] + d * p3[0],
			a * p0[1] + b * p1[1] + c * p2[1] + d * p3[1],
			a * p0[2] + b * p1[2] + c * p2[2] + d * p3[2],
		};
	}

	private static double sq(double v) {
		return v * v;
	}

	private static double[] normalize(double x, double y, double z) {
		double l = Math.sqrt(x * x + y * y + z * z);
		return new double[] {x / l, y / l, z / l};
	}

	private static boolean same(int[] a, int[] b) {
		return a != null && a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
	}

	private static String str(int[] a) {
		return a == null ? "null" : a[0] + "," + a[1] + "," + a[2];
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
