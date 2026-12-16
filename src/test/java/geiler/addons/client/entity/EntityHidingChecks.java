package geiler.addons.client.entity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Offline checks for the one entity hiding registry the render filter asks. */
public final class EntityHidingChecks {
	private EntityHidingChecks() {
	}

	public static void run() throws Exception {
		EntityHiding.RuleList<String> list = new EntityHiding.RuleList<>();
		List<String> calls = new ArrayList<>();
		list.add("a", s -> {
			calls.add("a");
			return s.equals("x");
		});
		list.add("b", s -> {
			calls.add("b");
			return true;
		});
		require(list.hides("x") && calls.equals(List.of("a")), "the first rule that hides stops the rest");
		calls.clear();
		require(list.hides("y") && calls.equals(List.of("a", "b")), "rules run in the order they were added");
		boolean threw = false;
		try {
			list.add("a", s -> false);
		} catch (IllegalArgumentException e) {
			threw = true;
		}
		require(threw, "an id can only be added once");
		require(!new EntityHiding.RuleList<String>().hides("x"), "no rules hide nothing");
		require(EntityHiding.INSTANCE.ids().subList(0, 5).equals(List.of("noRender", "hidePlayers", "ashfang", "damageIndicator", "hideDamageSplash")),
			"the built-in rules keep today's order (Ashfang before Damage Indicator's Dummy counting)");
		String mixin = Files.readString(Path.of("src/client/java/geiler/addons/client/mixin/LevelExtractorNoRenderMixin.java"));
		require(mixin.contains("EntityHiding.hides(entity)") && !mixin.contains("shouldHide(") && !mixin.contains("shouldCancelRender("),
			"the mixin asks the registry only");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
