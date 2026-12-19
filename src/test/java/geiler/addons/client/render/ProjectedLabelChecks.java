package geiler.addons.client.render;

import java.util.Arrays;

/** Offline checks for projected labels: a pinned label sits centred on its point and never picks another row. */
public final class ProjectedLabelChecks {
	private ProjectedLabelChecks() { }

	public static void run() {
		require(ProjectedLabelRenderer.centeredTop(100f, 10f) == 95f, "a label's top is half its height above the point");
		require(ProjectedLabelRenderer.centeredTop(0f, 9f) == -4.5f, "centring keeps the sub-pixel fraction");
		// The row-hopping slot search made clumped labels jump above and below their target; it must not come back.
		require(Arrays.stream(ProjectedLabelRenderer.class.getDeclaredMethods()).noneMatch(m -> m.getName().equals("pickOffset")),
			"labels have no slot search");
		System.out.println("Projected label checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
