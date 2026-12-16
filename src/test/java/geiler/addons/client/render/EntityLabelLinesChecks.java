package geiler.addons.client.render;

import java.util.ArrayList;
import java.util.List;
import kotlin.Unit;

/** Offline checks for the extra label lines other modules add to Damage Indicator's label. */
public final class EntityLabelLinesChecks {
	private EntityLabelLinesChecks() {
	}

	public static void run() {
		List<String> lines = new ArrayList<>();
		EntityLabelLines.Providers<String> p = new EntityLabelLines.Providers<>();
		p.add("a", (key, out) -> {
			out.add("A:" + key);
			return Unit.INSTANCE;
		});
		p.add("b", (key, out) -> {
			out.add("B");
			return Unit.INSTANCE;
		});
		p.collect("x", lines);
		require(lines.equals(List.of("A:x", "B")), "providers add lines in registration order");
		List<String> some = new java.util.ArrayList<>();
		p.collect("x", some, id -> id.equals("b"));
		require(some.equals(List.of("B")), "a provider left out by the filter adds nothing");
		boolean threw = false;
		try {
			p.add("a", (k, o) -> Unit.INSTANCE);
		} catch (IllegalArgumentException e) {
			threw = true;
		}
		require(threw, "a provider id can only be added once");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
