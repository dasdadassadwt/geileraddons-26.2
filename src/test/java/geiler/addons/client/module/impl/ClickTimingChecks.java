package geiler.addons.client.module.impl;

import java.util.Random;

public final class ClickTimingChecks {
	private ClickTimingChecks() { }

	public static void run() {
		Random rnd = new Random(42L);
		long sum = 0;
		long low = Long.MAX_VALUE;
		long high = 0;
		int n = 20_000;
		java.util.HashSet<Long> distinct = new java.util.HashSet<>();
		for (int i = 0; i < n; i++) {
			long gap = ClickTimingRules.gap(9.0, 12.0, rnd);
			sum += gap;
			low = Math.min(low, gap);
			high = Math.max(high, gap);
			distinct.add(gap);
		}
		double cps = 1000.0 * n / sum;
		check(cps > 8.5 && cps < 12.0, "average CPS stays near the 9 to 12 range: " + cps);
		check(low >= 1000.0 / (12 * 1.2) - 1 && low >= ClickTimingRules.MIN_GAP_MS, "no gap is shorter than the clamp: " + low);
		check(high <= 1000.0 / (9 * 0.8) + 181, "no gap is longer than the clamp plus one pause: " + high);
		check(distinct.size() > 20, "gaps vary instead of keeping a fixed beat");
		check(ClickTimingRules.gap(12.0, 9.0, new Random(1L)) > 0, "a reversed range still works");
		check(ClickTimingRules.gap(200.0, 500.0, new Random(1L)) >= ClickTimingRules.MIN_GAP_MS, "absurd CPS is capped");

		for (int i = 0; i < 1000; i++) {
			long r = ClickTimingRules.between(120L, 220L, rnd);
			check(r >= 120L && r <= 220L, "reaction delay stays inside its range: " + r);
		}

		var schedule = new ClickTimingRules.Schedule();
		check(schedule.due(0L, () -> 50L) == 0, "a stopped schedule sends nothing");
		schedule.start(1000L, 0L);
		check(schedule.due(1000L, () -> 50L) == 1, "the first click falls due at once");
		check(schedule.due(1049L, () -> 50L) == 0 && schedule.due(1050L, () -> 50L) == 1, "the next click waits its gap");
		check(schedule.due(1160L, () -> 50L) == 2, "clicks due between ticks are sent together");
		check(schedule.due(5000L, () -> 50L) == ClickTimingRules.MAX_CLICKS_PER_TICK, "a stall sends at most the per-tick cap");
		check(schedule.due(5000L, () -> 50L) == 0, "after a stall the beat restarts from now");

		check(TriggerBotRules.isTarget(TriggerBotRules.Kind.MOB), "a living mob is a target");
		for (var kind : TriggerBotRules.Kind.values()) {
			if (kind != TriggerBotRules.Kind.MOB) check(!TriggerBotRules.isTarget(kind), "never a target: " + kind);
		}

		// classify(self, realPlayer, armorStand, living, dead)
		// A Skyblock creature is a player entity that is not a real account: classify sees it as a living, non-real one.
		check(TriggerBotRules.classify(false, false, false, true, false) == TriggerBotRules.Kind.MOB,
			"a Skyblock creature built from a player entity is a mob, not a player");
		check(TriggerBotRules.classify(false, true, false, true, false) == TriggerBotRules.Kind.PLAYER,
			"a real player is never a target");
		check(TriggerBotRules.classify(true, false, false, true, false) == TriggerBotRules.Kind.SELF,
			"yourself is never a target");
		check(TriggerBotRules.classify(false, false, true, true, false) == TriggerBotRules.Kind.ARMOR_STAND,
			"an armor stand is never a target");
		check(TriggerBotRules.classify(false, false, false, false, false) == TriggerBotRules.Kind.OTHER,
			"a non-living entity is never a target");
		check(TriggerBotRules.classify(false, false, false, true, true) == TriggerBotRules.Kind.DEAD,
			"a dead mob is never a target");
		// Skyblock mobs are often an invisible base entity under a visible model; invisibility must not block them.
		check(TriggerBotRules.allowedType(java.util.List.of(), "minecraft:zombie"), "an empty mob list allows every mob");
		check(TriggerBotRules.allowedType(java.util.List.of("minecraft:zombie"), "minecraft:zombie"), "a listed mob is allowed");
		check(!TriggerBotRules.allowedType(java.util.List.of("minecraft:zombie"), "minecraft:skeleton"), "an unlisted mob is skipped");
		check(TriggerBotRules.parseMobs(" zombie, minecraft:Blaze ,,").equals(java.util.List.of("minecraft:zombie", "minecraft:blaze")),
			"the stored mob list is trimmed, namespaced and lower case");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("ClickTimingChecks: " + message);
	}
}
