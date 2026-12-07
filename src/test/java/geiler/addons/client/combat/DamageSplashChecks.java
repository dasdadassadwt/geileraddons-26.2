package geiler.addons.client.combat;

/** The one damage-splash pattern that Damage Indicator, Hide Damage Splash, Ashfang Helper and Compact Damage share. */
public final class DamageSplashChecks {
	private DamageSplashChecks() { }

	public static void run() {
		for (String splash : new String[] {"86761", "86,761", "✧3470472✧", "✧1,234✧❤", "1.2M", "12k", "133,972⚔", "✯5,000✯", "4,200✷"}) {
			check(DamageSplash.matches(splash), "damage name: " + splash);
		}
		for (String other : new String[] {"", "Zealot", "Ashfang Follower 1/2❤", "[Lv300] Arachne 20M❤", "1/2", "12 Hits", "✧✧", ","}) {
			check(!DamageSplash.matches(other), "not a damage name: " + other);
		}
		check(!DamageSplash.matches(null), "null is no damage name");

		DamageSplash.Parts crit = DamageSplash.parse("✧7,214✧");
		check(crit != null && "✧".equals(crit.getCrit()) && "7,214".equals(crit.getNumber()) && crit.getTrailing().isEmpty()
			&& crit.getInteger(), "a crit splash keeps its symbol and digits");
		DamageSplash.Parts symbol = DamageSplash.parse("133,972⚔");
		check(symbol != null && symbol.getCrit().isEmpty() && "⚔".equals(symbol.getTrailing()), "a trailing symbol is split off");
		DamageSplash.Parts compacted = DamageSplash.parse("1.2M");
		check(compacted != null && !compacted.getInteger(), "a compacted number cannot be shortened again");
		System.out.println("DamageSplashChecks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
