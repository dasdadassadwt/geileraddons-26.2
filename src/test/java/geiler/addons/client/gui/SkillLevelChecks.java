package geiler.addons.client.gui;

/** Skill Level Number: which item names in the Your Skills menu carry a level. */
public final class SkillLevelChecks {
	private SkillLevelChecks() { }

	public static void run() {
		check(SkillLevelRules.level("Farming XLII") == 42, "a Roman level is read");
		check(SkillLevelRules.level("§aMining 60") == 60, "a number level with a color code is read");
		check(SkillLevelRules.level("Dungeoneering VII") == 7 && SkillLevelRules.level("Hunting L") == 50, "all skills count");
		check(SkillLevelRules.level("Farming") == 0 && SkillLevelRules.level("Farming 0") == 0, "no level, no number");
		check(SkillLevelRules.level("Crown of Greed X") == 0 && SkillLevelRules.level("Farming Minion XI") == 0
			&& SkillLevelRules.level("Farming MMMM") == 0 && SkillLevelRules.level("Go Back") == 0, "other items are left alone");
		check(SkillLevelRules.isSkillsMenu("Your Skills") && !SkillLevelRules.isSkillsMenu("Farming Skill"), "only the skills menu");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
