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
		check(Math.abs(RareDropEffectRules.spin(0L, 1000L) - 1.0) < 1e-9 && Math.abs(RareDropEffectRules.spin(500L, 1000L) + 1.0) < 1e-9,
			"the icon spins once per period (width goes 1, -1, 1)");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("RareDropEffectChecks: " + message);
	}
}
