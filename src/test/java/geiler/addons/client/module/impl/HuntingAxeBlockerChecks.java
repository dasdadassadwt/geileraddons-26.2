package geiler.addons.client.module.impl;

public final class HuntingAxeBlockerChecks {
	private HuntingAxeBlockerChecks() { }

	public static void run() {
		check(HuntingAxeBlockerRules.isHuntaxe("Huntaxe"), "the plain name matches");
		check(HuntingAxeBlockerRules.isHuntaxe("Heroic Fine Huntaxe"), "a prefixed name matches");
		check(HuntingAxeBlockerRules.isHuntaxe("HUNTAXE of doom"), "case is ignored");
		check(!HuntingAxeBlockerRules.isHuntaxe("Hunting Axe"), "only the word Huntaxe counts");
		check(!HuntingAxeBlockerRules.isHuntaxe("Diamond Axe"), "another axe does not match");
		check(!HuntingAxeBlockerRules.isHuntaxe(null), "no name never matches");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HuntingAxeBlockerChecks: " + message);
	}
}
