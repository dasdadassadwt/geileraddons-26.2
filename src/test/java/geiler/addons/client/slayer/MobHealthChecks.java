package geiler.addons.client.slayer;

import geiler.addons.client.entity.RareMob;
import geiler.addons.client.module.impl.MobHealthDisplayModule;

/** Mob Health Display: reading health and hit shields from name tags, the printed lines and the module declaration. */
public final class MobHealthChecks {
	private MobHealthChecks() { }

	public static void run() {
		var both = MobHealthText.read("[Lv500] Ashfang 25M/200M❤");
		check(both != null && both.getCurrent() == 25_000_000L && Long.valueOf(200_000_000L).equals(both.getMax()), "current and maximum health");
		var one = MobHealthText.read("☠ Voidgloom Seraph 12.5M❤");
		check(one != null && one.getCurrent() == 12_500_000L && one.getMax() == null, "a lone health has no maximum");
		check(MobHealthText.read("Zealot") == null && MobHealthText.read(null) == null, "no health token, nothing read");
		check(Integer.valueOf(44).equals(MobHealthText.hits("☠ Voidgloom Seraph 44 Hits"))
			&& MobHealthText.hits("☠ Voidgloom Seraph 12M❤") == null, "a hit shield shows hits");
		line("25M / 200M · 12%", "Total / Maximum", both, null, 1, true);
		line("25M / 200M", "Total / Maximum", both, null, 1, false);
		line("12.5M❤", "Total / Maximum", one, null, 1, true);
		line("25M❤", "Total", both, null, 6, false);
		line(null, "Off", both, null, 1, true);
		line("12.5M❤ · 25%", "Left In Phase", one, 50_000_000L, 1, true);

		// Voidgloom tier 4: six phases of 35M each.
		check(MobHealthText.phases(SlayerRules.Family.VOIDGLOOM, 4) == 6 && MobHealthText.phases(SlayerRules.Family.VOIDGLOOM, 3) == 3
			&& MobHealthText.phases(SlayerRules.Family.DEMONLORD, 2) == 2 && MobHealthText.phases(SlayerRules.Family.DEMONLORD, 4) == 3
			&& MobHealthText.phases(SlayerRules.Family.REVENANT, 5) == 1 && MobHealthText.phases(SlayerRules.Family.VOIDGLOOM, null) == 1, "phases per boss");
		phase("35M❤ · 100%", 210_000_000L, 210_000_000L, 6);
		phase("5M❤ · 14%", 180_000_000L, 210_000_000L, 6);
		phase("35M❤ · 100%", 175_000_000L, 210_000_000L, 6);
		phase("1M❤ · 2%", 1_000_000L, 210_000_000L, 6);
		phase("0❤ · 0%", 0L, 210_000_000L, 6);
		// A maximum that does not divide evenly must not open a fourth phase.
		phase("16.7M❤ · 100%", 50_000_000L, 50_000_000L, 3);

		check("Eman T4".equals(MobHealthText.shortName(SlayerRules.Family.VOIDGLOOM, 4)) && "Blaze".equals(MobHealthText.shortName(SlayerRules.Family.DEMONLORD, null))
			&& "Tara T5".equals(MobHealthText.shortName(SlayerRules.Family.TARANTULA, 6)), "short boss names with their tier");
		check("Atoned Horror".equals(SlayerRules.bossName("[Lv377] ☠ Atoned Horror 10M/10M❤")) && SlayerRules.bossName("Zealot") == null,
			"the boss name drops level, symbol and health");
		var atoned = MobHealthText.read("[Lv377] ☠ Atoned Horror 400k/10M❤");
		check(SlayerBossPhases.resolveTier(SlayerRules.Family.REVENANT, atoned.getMax()).getNumber() == 5, "the maximum on the tag gives the tier mid-fight");

		MobHealthDisplayModule module = MobHealthDisplayModule.INSTANCE;
		check("Mob Health Display".equals(module.name()) && !module.defaultEnabled(), "the module is off by default");
		check(module.booleanSettings().size() == 3 + 2 + 6 + 5 + RareMob.getEntries().size(), "text, bosses, minibosses, one switch per Slayer and per rare mob");
		var slayer = module.groups().stream().filter(g -> "Slayer".equals(g.name())).findFirst().orElseThrow();
		check(slayer.children().size() == 2 && slayer.children().stream().allMatch(g -> g.toggle() != null && g.collapsedByDefault()),
			"Slayer holds a switched Bosses and a switched Minibosses section");
		check(module.choiceSettings().stream().map(c -> c.value()).toList().equals(java.util.List.of("Short", "Left In Phase")), "default text");
		check(module.mobToggle(RareMob.ASHFANG).value() && !module.mobToggle(RareMob.ZEALOT).value(), "common mobs start unselected");
	}

	private static void phase(String expected, long health, long max, int phases) {
		line(expected, "Left In Phase", new MobHealthText.Reading(health, max), null, phases, true);
	}

	private static void line(String expected, String mode, MobHealthText.Reading reading, Long tableMax, int phases, boolean percent) {
		String actual = MobHealthText.healthLine(mode, reading, tableMax, phases, percent);
		check(java.util.Objects.equals(expected, actual), mode + ": expected " + expected + " but got " + actual);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
