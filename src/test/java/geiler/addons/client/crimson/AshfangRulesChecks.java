package geiler.addons.client.crimson;

/** Offline checks for Ashfang Helper: name tags, the freeze line, damage numbers, the reset clock and label colours. */
public final class AshfangRulesChecks {
	private AshfangRulesChecks() { }

	public static void run() {
		checkTags();
		checkLines();
		checkResetClock();
		checkColor();
	}

	private static void checkTags() {
		AshfangRules.Tag boss = AshfangRules.INSTANCE.tag("﴾ [Lv200] Ashfang 12.5M/50M❤ ﴿");
		require(boss != null && boss.getBlaze() == null && !boss.getFullHealth(), "boss tag");
		AshfangRules.Tag follower = AshfangRules.INSTANCE.tag("[Lv200] Ashfang Follower 200k/200k❤");
		require(follower != null && follower.getBlaze() == AshfangRules.Blaze.FOLLOWER && follower.getFullHealth(), "follower");
		require(AshfangRules.INSTANCE.tag("[Lv200] Ashfang Underling 5k❤").getBlaze() == AshfangRules.Blaze.UNDERLING, "underling");
		require(!AshfangRules.INSTANCE.tag("[Lv200] Ashfang Underling 5k❤").getFullHealth(), "no maximum is not full");
		require(AshfangRules.INSTANCE.tag("Ashfang Acolyte 1/2❤").getBlaze() == AshfangRules.Blaze.ACOLYTE, "acolyte");
		require(AshfangRules.INSTANCE.tag("Kill the Ashfang miniboss") == null, "text without health");
		require(AshfangRules.INSTANCE.tag("Blazing Soul") == null, "other stand");
	}

	private static void checkLines() {
		require(AshfangRules.INSTANCE.isFreeze("Ashfang Follower's Cryogenic Blast hit you for 1,234 damage!"), "freeze");
		require(!AshfangRules.INSTANCE.isFreeze("Party > x: Ashfang Follower's Cryogenic Blast hit you for 1 damage!"), "quoted");
		require(geiler.addons.client.combat.DamageSplash.matches("12,345"), "plain damage");
		require(geiler.addons.client.combat.DamageSplash.matches("✧1,234✧❤"), "crit damage");
		require(geiler.addons.client.combat.DamageSplash.matches("1.2M"), "compacted damage");
		require(!geiler.addons.client.combat.DamageSplash.matches("Ashfang Follower 1/2❤"), "name tag is not damage");
		require(!geiler.addons.client.combat.DamageSplash.matches(""), "empty");
	}

	private static void checkResetClock() {
		AshfangRules.ResetClock clock = new AshfangRules.ResetClock();
		require(clock.remainingMs(0) == null, "not started");
		clock.blazeSeen(1_000);
		clock.blazeSeen(5_000);
		require(clock.remainingMs(1_000) == 46_100L, "later blazes of the same wave keep the start");
		require(clock.remainingMs(100_000) == 0L, "overdue is zero");
		clock.blazeSeen(20_000);
		require(clock.remainingMs(20_000) == 46_100L, "a new wave restarts");
		clock.clear();
		require(clock.remainingMs(20_000) == null, "cleared");
	}

	private static void checkColor() {
		require(AshfangRules.INSTANCE.distanceColor(0) == 0xFF55FF55, "near is green");
		require(AshfangRules.INSTANCE.distanceColor(15) == 0xFFFF5555, "far is red");
		require(AshfangRules.INSTANCE.distanceColor(99) == 0xFFFF5555, "clamped");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Ashfang Helper: " + message);
	}
}
