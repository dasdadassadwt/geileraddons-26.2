package geiler.addons.client.module.impl;

import java.util.List;

public final class RareDropEffectChecks {
	private RareDropEffectChecks() { }

	public static void run() {
		var list = RareDropEffectRules.parseList(" Judgement Core, Necron's Handle,, Wither Shield ");
		check(list.equals(List.of("Judgement Core", "Necron's Handle", "Wither Shield")), "the drop list splits on commas and drops blanks");
		check("Judgement Core".equals(RareDropEffectRules.match("CRAZY RARE DROP! Judgement Core (+250% ✯ Magic Find)", list)),
			"a listed drop in a rare drop line shows its name without the magic find part");
		check("Shiny Necron's Handle".equals(RareDropEffectRules.match("RARE DROP! Shiny Necron's Handle", list)),
			"a shiny copy still matches and keeps its full name");
		check(RareDropEffectRules.match("RARE DROP! Enchanted Diamond", list) == null
			&& RareDropEffectRules.match("Judgement Core", list) == null,
			"unlisted drops and lines without a drop prefix are ignored");
		check(RareDropEffectRules.match("rare drop! judgement core", list) == null,
			"the drop prefix must be Hypixel's exact capitals");
		var texts = new java.util.HashMap<String, String>();
		var key = RareDropEffectModule.INSTANCE.configName() + ".Drops";
		texts.put(key, RareDropEffectRules.LEGACY_DEFAULT_LIST);
		check(geiler.addons.client.config.ModConfigMigrations.migrateRareDropEffectList(texts)
			&& RareDropEffectRules.DEFAULT_LIST.equals(texts.get(key)), "a saved old default list moves to the new default");
		texts.put(key, "Judgement Core, My Item");
		check(!geiler.addons.client.config.ModConfigMigrations.migrateRareDropEffectList(texts)
			&& "Judgement Core, My Item".equals(texts.get(key)), "an edited list is kept");
		var all = RareDropEffectRules.parseList(RareDropEffectRules.DEFAULT_LIST);
		check(all.size() == new java.util.HashSet<>(all).size(), "the default list has no duplicates");
		check(RareDropEffectModule.INSTANCE.textSettings().stream().anyMatch(t -> t.name().equals("Drops")
			&& t.value().equals(RareDropEffectRules.DEFAULT_LIST)), "the Drops setting default equals the full default list (not cut by its max length)");
		check(Math.abs(RareDropEffectRules.spin(0L, 1000L) - 1.0) < 1e-9 && Math.abs(RareDropEffectRules.spin(500L, 1000L) + 1.0) < 1e-9,
			"the icon spins once per period (width goes 1, -1, 1)");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("RareDropEffectChecks: " + message);
	}
}
