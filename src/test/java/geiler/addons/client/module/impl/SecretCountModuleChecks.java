package geiler.addons.client.module.impl;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** End-of-run secret count: per-player difference, ordering and wording. */
public final class SecretCountModuleChecks {
	private SecretCountModuleChecks() { }

	public static void run() {
		Map<String, String> party = new LinkedHashMap<>();
		party.put("Low", "Mage");
		party.put("Lost", "Tank");
		party.put("High", "Berserk");
		party.put("NoStart", "Healer");

		List<SecretCountRules.Row> rows = SecretCountRules.rows(party,
			Map.of("Low", 100L, "Lost", 50L, "High", 200L),
			Map.of("Low", 105L, "High", 212L, "NoStart", 9L));

		check(rows.equals(List.of(
			new SecretCountRules.Row("High", "Berserk", 12L),
			new SecretCountRules.Row("Low", "Mage", 5L),
			new SecretCountRules.Row("Lost", "Tank", null),
			new SecretCountRules.Row("NoStart", "Healer", null))),
			"most secrets first; a missing start or end total is unknown and sorts last");
		check(SecretCountRules.rows(Map.of("A", "Mage"), Map.of("A", 10L), Map.of("A", 8L))
			.get(0).getSecrets() == 0L, "a total that went backwards counts as zero");
		check("12 secrets".equals(SecretCountRules.amount(12L))
			&& "1 secret".equals(SecretCountRules.amount(1L))
			&& "0 secrets".equals(SecretCountRules.amount(0L))
			&& "unknown".equals(SecretCountRules.amount(null)), "count wording");
		check(Long.valueOf(14L).equals(SecretCountRules.parseExtraStatsSecrets("   Secrets Found: 14"))
			&& SecretCountRules.parseExtraStatsSecrets("Deaths: 0") == null, "Extra Stats secrets line parses");
		check(SecretCountRules.rows(Map.of("Me", "Archer"), Map.of("Me", 100L), Map.of("Me", 100L), Map.of("Me", 14L))
			.get(0).getSecrets() == 14L, "exact Extra Stats override wins over stale API diff");
		check(!new SecretCountModule().isEnabled(), "Secret Count starts off");
	}

	private static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
	}
}
