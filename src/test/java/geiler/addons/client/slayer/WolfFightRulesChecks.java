package geiler.addons.client.slayer;

import java.util.List;

/** Offline checks for the Tier V wolf rules: labels, timer text, phase, possession and early heading. */
public final class WolfFightRulesChecks {
	private WolfFightRulesChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	private static WolfFightRules.Pos pos(int id, double x, double y, double z) {
		return new WolfFightRules.Pos(id, x, y, z);
	}

	public static void run() {
		require(WolfFightRules.isBossLabel("[Lv512]  ☠ Packmaster Soul 39.6M/60M❤"), "boss label");
		require(!WolfFightRules.isBossLabel("[Lv512] ☠ Packmaster Soul 0❤"), "dead boss label");
		require(!WolfFightRules.isBossLabel("[Lv320] Follower Soul 3M/3M❤"), "miniboss is not the boss");
		require(WolfFightRules.chief("[Lv381]  ☠ Explosive Wolf 7.6M/8M❤") == WolfFightRules.Chief.EXPLOSIVE, "explosive chief");
		require(WolfFightRules.chief("[Lv353] ☠ Howling Wolf 6.9M/8M❤") == WolfFightRules.Chief.HOWLING, "howling chief");
		require(WolfFightRules.chief("[Lv356] ☠ Warrior Wolf 0/8M❤") == null, "a dead chief is not a chief");
		require(WolfFightRules.chief("Noah's SLAYER BOSS") == null, "owner stand is not a chief");

		WolfFightRules.Timer plain = WolfFightRules.timer("03:49");
		require(plain != null && plain.vulnerableSeconds == 0 && plain.protectedPercent == 0 && plain.stacks == 0, "plain timer");
		WolfFightRules.Timer vuln = WolfFightRules.timer("Vulnerable (5s) 03:53");
		require(vuln != null && vuln.vulnerableSeconds == 5 && vuln.stacks == 0, "vulnerable timer");
		WolfFightRules.Timer full = WolfFightRules.timer("Vulnerable (5s) Protected (80%) 5 03:41");
		require(full != null && full.vulnerableSeconds == 5 && full.protectedPercent == 80 && full.stacks == 5, "protected timer with stacks");
		WolfFightRules.Timer stacks = WolfFightRules.timer("5 03:42");
		require(stacks != null && stacks.stacks == 5 && stacks.vulnerableSeconds == 0, "stacks only");
		require(WolfFightRules.timer("Noah's SLAYER BOSS") == null, "not a timer");

		require(WolfFightRules.bossHealth("☠ Packmaster Soul 39.6M/60M❤") == 39_600_000.0, "health millions");
		require(WolfFightRules.bossHealth("Follower Soul 882.8k/3M❤") == 882_800.0, "health thousands");
		require(WolfFightRules.bossHealth("Warrior Wolf 0/8M❤") == 0.0, "health zero");
		require(WolfFightRules.bossMaxHealth("☠ Packmaster Soul 39.6M/60M❤") == 60_000_000.0, "max health");
		require(WolfFightRules.bossMaxHealth("no health here") == null, "no max");

		require(WolfFightRules.phase(true, 4, 0, null, 50e6) == WolfFightRules.Phase.POSSESSING, "invisible boss possesses");
		require(WolfFightRules.phase(false, 4, 0, vuln, 50e6) == WolfFightRules.Phase.VULNERABLE, "timer vulnerable");
		require(WolfFightRules.phase(false, 4, 4, plain, 50e6) == WolfFightRules.Phase.CHOOSING, "all chiefs hidden is choosing");
		require(WolfFightRules.phase(false, 0, 0, plain, 19.8e6) == WolfFightRules.Phase.POLTERAGE, "polterage at the floor");
		require(WolfFightRules.phase(false, 4, 0, plain, 50e6) == WolfFightRules.Phase.IDLE, "idle");

		// Possession: the nearest chief within a block, held through bunching, switched only after two clear ticks.
		List<WolfFightRules.Pos> chiefs = List.of(pos(1, -681.5, 74, 56.5), pos(2, -690, 74, 50), pos(3, -670, 74, 60), pos(4, -682, 74, 45));
		var tracker = new WolfFightRules.PossessionTracker();
		require(tracker.update(-682.7, 77, 51.3, chiefs) == -1, "boss far from every chief is a transition");
		require(tracker.update(-681.6, 74.2, 56.4, chiefs) == 1, "boss on the Ranger picks it at once");
		require(tracker.update(-681.9, 74.2, 56.0, chiefs) == 1, "held while still close");
		require(tracker.update(-681.9, 74.2, 55.0, chiefs) == 1, "held within the keep radius");
		tracker.reset();
		List<WolfFightRules.Pos> bunched = List.of(pos(1, 0, 64, 0), pos(2, 1.2, 64, 0));
		require(tracker.update(0.1, 64, 0, bunched) == 1, "bunched: nearest first");
		require(tracker.update(0.7, 64, 0, bunched) == 1, "bunched: a one-tick lean does not switch");
		require(tracker.update(1.1, 64, 0, bunched) == 1, "bunched: first closer tick is not enough");
		require(tracker.update(1.15, 64, 0, bunched) == 2, "bunched: two clear ticks switch");
		tracker.reset();
		require(tracker.update(5, 64, 5, List.of()) == -1, "no chiefs, no possession");

		// First-cycle heading: 0 to 9 degrees off for the target, 46+ for the rest in the recordings.
		List<WolfFightRules.Pos> ring = List.of(pos(1, 10, 64, 0), pos(2, 0, 64, 10), pos(3, -10, 64, 0), pos(4, 0, 64, -10));
		require(WolfFightRules.pickByHeading(0, 0, 1.0, 0.1, ring) == 1, "flying at chief 1");
		require(WolfFightRules.pickByHeading(0, 0, 0.0, 1.0, ring) == 2, "flying at chief 2");
		require(WolfFightRules.pickByHeading(0, 0, 0.1, 0.1, ring) == -1, "too little movement says nothing");
		require(WolfFightRules.pickByHeading(0, 0, 1.0, 1.0, ring) == -1, "between two chiefs says nothing");
		System.out.println("Wolf fight rules checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
