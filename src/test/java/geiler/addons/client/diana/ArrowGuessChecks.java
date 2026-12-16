package geiler.addons.client.diana;

import java.util.List;

/** Offline checks for the dust arrow: finding it among particles and the burrows it can point at. */
public final class ArrowGuessChecks {
	private ArrowGuessChecks() {
	}

	public static void run() {
		require(ArrowGuess.band(0f, 128f, 0f)[1] == 117, "yellow is 0 to 117 blocks");
		require(ArrowGuess.band(255f, 255f, 0f)[0] == 112, "red starts at 112 blocks");
		require(ArrowGuess.band(255f, 0f, 0f)[1] == 600, "black reaches 600 blocks");
		require(ArrowGuess.band(1f, 2f, 3f) == null, "other colours are no arrow");

		int[] dug = {0, 70, 0};
		int[] target = {90, 72, 40};
		double ox = dug[0] + 0.5, oy = dug[1] + 0.5, oz = dug[2] + 0.5;
		double dx = target[0] + 0.5 - ox, dy = target[1] + 0.5 - oy, dz = target[2] + 0.5 - oz;
		double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
		dx /= len; dy /= len; dz /= len;

		ArrowGuess arrow = new ArrowGuess();
		arrow.onClickedBlock(dug[0], dug[1], dug[2], 0);
		ArrowGuess.Ray ray = null;
		double sx = ox, sy = oy + 1.5, sz = oz;
		for (int i = 0; i < 20; i++) {
			ArrowGuess.Ray r = arrow.onDust(sx + dx * 0.1 * i, sy + dy * 0.1 * i, sz + dz * 0.1 * i, 100);
			if (r != null) ray = r;
		}
		require(ray == null, "a shaft without a head is no arrow yet");
		// Two head particles 0.08 from the neck, off to the sides.
		double nx = sx + dx * 1.8, ny = sy + dy * 1.8, nz = sz + dz * 1.8;
		arrow.onDust(nx + 0.08 * -dz / Math.hypot(dx, dz), ny, nz + 0.08 * dx / Math.hypot(dx, dz), 100);
		ray = arrow.onDust(nx - 0.08 * -dz / Math.hypot(dx, dz), ny, nz - 0.08 * dx / Math.hypot(dx, dz), 100);
		require(ray != null, "a shaft with two head particles is an arrow");
		require(Math.abs(ray.getDx() - dx) < 1e-6 && Math.abs(ray.getOy() - oy) < 1e-9, "the arrow starts at the dug block's centre and points along the shaft");

		List<int[]> hits = ArrowGuess.solve(ray, new int[] {0, 117},
			(x, y, z) -> (x == target[0] && y == target[1] && z == target[2]));
		require(hits.size() == 1 && same(hits.get(0), target), "the block on the arrow inside the band is the guess");
		require(ArrowGuess.solve(ray, new int[] {281, 600}, (x, y, z) -> x == target[0] && y == target[1] && z == target[2]).isEmpty(),
			"a block outside the colour's band is not a guess");
		require(ArrowGuess.solve(ray, new int[] {0, 117}, (x, y, z) -> x == target[0] + 1 && y == target[1] && z == target[2]).isEmpty(),
			"a block next to the arrow is not on it");

		ArrowGuess late = new ArrowGuess();
		late.onClickedBlock(dug[0], dug[1], dug[2], 0);
		ArrowGuess.Ray none = null;
		for (int i = 0; i < 20; i++) none = late.onDust(sx + dx * 0.1 * i, sy + dy * 0.1 * i, sz + dz * 0.1 * i, 5_000);
		require(none == null, "particles more than 4 s after the click belong to no arrow");
	}

	private static boolean same(int[] a, int[] b) {
		return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
