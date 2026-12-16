package geiler.addons.client.profit;

import java.util.List;
import java.util.Set;

/** Offline checks for the Diana Profit Tracker: chat lines, since counters, mayor terms, lootshare rows and comparisons. */
public final class DianaTrackerChecks {
	private static final long YEAR_MS = 446_400_000L;
	private static final long EPOCH_MS = 1_560_275_700_000L;

	private DianaTrackerChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkChat();
		checkSince();
		checkLedgerTerm();
		checkRollover();
		checkLootshare();
		checkExcluded();
		checkCreatures();
		checkStats();
	}

	private static void checkChat() {
		require("Minos Inquisitor".equals(DianaRules.dugMob("Oi! You dug out a Minos Inquisitor!")), "a rare mob dug out");
		require("Siamese Lynxes".equals(DianaRules.dugMob("Uh oh! You dug out Siamese Lynxes!")), "a mob without an article");
		require("Cretan Bull".equals(DianaRules.dugMob("Good Grief! You dug out a Cretan Bull!")), "two-word prefix");
		require(DianaRules.dugMob("You dug out a Griffin Burrow!") == null, "a burrow is not a mob");
		require(DianaRules.isLootShare("LOOT SHARE You received loot for assisting Steve!"), "lootshare line");
		require(!DianaRules.isLootShare("RARE DROP! Enchanted Book (Chimera I)"), "a drop is not a lootshare");
	}

	private static void checkSince() {
		List<kotlin.Pair<String, Boolean>> inq = DianaRules.sinceOnMob("Minos Inquisitor");
		require(inq.contains(new kotlin.Pair<>("mobsSinceInq", false)), "an Inquisitor restarts mobs since Inquisitor");
		require(inq.contains(new kotlin.Pair<>("inqsSinceChim", true)), "an Inquisitor counts toward Chimera");
		require(inq.contains(new kotlin.Pair<>("mobsSinceKing", true)), "an Inquisitor is a mob since King");
		require(!inq.contains(new kotlin.Pair<>("minotaursSinceStick", true)), "an Inquisitor is no Minotaur");
		List<kotlin.Pair<String, Boolean>> minotaur = DianaRules.sinceOnMob("Minotaur");
		require(minotaur.contains(new kotlin.Pair<>("minotaursSinceStick", true)) && minotaur.contains(new kotlin.Pair<>("mobsSinceInq", true)), "a Minotaur");
		require(DianaRules.sinceOnDrop("ULTIMATE_CHIMERA;1").equals(List.of("inqsSinceChim")), "Chimera restarts Inquisitors since Chimera");
		require(DianaRules.sinceOnDrop("DAEDALUS_STICK").equals(List.of("minotaursSinceStick")), "Stick");
		require(DianaRules.sinceOnDrop("GRIFFIN_FEATHER").isEmpty(), "a feather restarts nothing");
		require(DianaRules.SINCE.size() == 12, "the twelve since stats");
	}

	private static void checkLedgerTerm() {
		ProfitRules.Ledger ledger = new ProfitRules.Ledger(new ProfitRules.Data());
		require(ledger.view(ProfitRules.MAYOR).getBuckets().isEmpty(), "no term: an empty mayor view");
		ProfitRules.Data term = new ProfitRules.Data();
		ledger.setTerm(term);
		ledger.count("diana", "Diana", "burrows", 1.0, 1_000L);
		ledger.item("diana", "Diana", "GRIFFIN_FEATHER", 2L, 2_000L, false);
		require(ledger.view(ProfitRules.MAYOR).getBuckets().get("diana").counter("burrows") == 1.0, "counts reach the term");
		require(term.getBuckets().get("diana").getItems().get("GRIFFIN_FEATHER") == 2L, "items reach the term");
		ledger.zero("diana", "burrows");
		require(term.getBuckets().get("diana").counter("burrows") == 0.0, "zero reaches the term");
		ledger.resetAllSessions();
		ledger.resetTotal();
		require(term.getBuckets().get("diana").getItems().get("GRIFFIN_FEATHER") == 2L, "session and total resets keep the term");
	}

	private static void checkRollover() {
		long inYear5 = EPOCH_MS + 4 * YEAR_MS + YEAR_MS / 2;
		DianaRules.Events events = new DianaRules.Events();
		require(DianaRules.rollover(events, inYear5) && events.getCurrent() != null, "the first term starts");
		int year = events.getCurrent().getYear();
		require(!DianaRules.rollover(events, inYear5 + 1_000L), "same term");
		events.getCurrent().getData().bucket("diana", "Diana").getCounters().put("burrows", 3.0);
		require(!DianaRules.rollover(events, inYear5 - YEAR_MS), "a clock behind the term keeps it");
		require(DianaRules.rollover(events, inYear5 + YEAR_MS), "the next election ends the term");
		require(events.getPast().size() == 1 && events.getPast().get(0).getYear() == year, "the old term goes to past events");
		require(events.getCurrent().getYear() == year + 1 && events.getCurrent().getData().getBuckets().isEmpty(), "a fresh term");
		require(DianaRules.rollover(events, inYear5 + 2 * YEAR_MS) && events.getPast().size() == 1, "an empty term is not kept");
	}

	private static void checkLootshare() {
		ProfitRules.Bucket bucket = new ProfitRules.Bucket();
		bucket.getItems().put("ULTIMATE_CHIMERA;1", 3L);
		bucket.getItems().put("GRIFFIN_FEATHER", 5L);
		bucket.getCounters().put(DianaRules.LOOTSHARE + "ULTIMATE_CHIMERA;1", 1.0);
		ProfitRules.Bucket split = DianaRules.lootshareRows(bucket, false);
		require(split.getItems().get("ULTIMATE_CHIMERA;1") == 2L && split.getItems().get("ULTIMATE_CHIMERA;1" + ProfitRules.LOOTSHARE_SUFFIX) == 1L, "lootshares on their own line");
		require(split.getItems().get("GRIFFIN_FEATHER") == 5L && bucket.getItems().get("ULTIMATE_CHIMERA;1") == 3L, "other rows and the saved bucket stay");
		require(DianaRules.lootshareRows(bucket, true) == bucket, "merged: the bucket as it is");
		require(DianaRules.isLootshareItem("MANTI_CORE") && !DianaRules.isLootshareItem("GRIFFIN_FEATHER"), "lootshare items");
	}

	private static void checkExcluded() {
		String list = "CROWN_OF_AVARICE, Enchanted Gold";
		require(DianaRules.excluded("CROWN_OF_AVARICE", list), "an excluded id");
		require(DianaRules.excluded("ENCHANTED_GOLD", list), "an excluded name");
		require(!DianaRules.excluded("GRIFFIN_FEATHER", list) && !DianaRules.excluded("GRIFFIN_FEATHER", ""), "not excluded");
	}

	private static void checkCreatures() {
		ProfitRules.Bucket bucket = new ProfitRules.Bucket();
		bucket.getCounters().put(DianaRules.MOB + "Minotaur", 3.0);
		bucket.getCounters().put(DianaRules.MOB + "Minos Inquisitor", 1.0);
		bucket.getCounters().put("burrows", 10.0);
		List<DianaRules.Share> shares = DianaRules.creatures(bucket);
		require(shares.size() == 2 && shares.get(0).getName().equals("Minotaur") && shares.get(0).getCount() == 3L, "most first");
		require(shares.get(0).getPercent() == 75.0 && shares.get(1).getPercent() == 25.0, "percent of all mobs");
		require(DianaRules.creatures(null).isEmpty(), "nothing dug");
	}

	private static void checkStats() {
		DianaRules.Term a = new DianaRules.Term(400);
		ProfitRules.Bucket bucket = a.getData().bucket("diana", "Diana");
		bucket.getCounters().put("burrows", 10.0);
		bucket.getCounters().put(DianaRules.MOB + "Minotaur", 4.0);
		bucket.getItems().put("GRIFFIN_FEATHER", 2L);
		bucket.getItems().put("HIDDEN_THING", 1L);
		bucket.setActiveMs(3_600_000L);
		DianaRules.TermStats stats = DianaRules.stats(a, Set.of("HIDDEN_THING"), id -> 500.0);
		require(stats.getProfit() == 1_000.0 && stats.getBurrowsPerHour() == 10.0 && stats.getMobs() == 4.0, "term stats");
		DianaRules.Term b = new DianaRules.Term(401);
		b.getData().bucket("diana", "Diana").getCounters().put("burrows", 20.0);
		List<DianaRules.Compared> rows = DianaRules.compare(stats, DianaRules.stats(b, Set.of(), id -> null));
		require(rows.stream().anyMatch(r -> r.getLabel().equals("Burrows") && r.getA() == 10.0 && r.getB() == 20.0), "burrows compared");
		require(rows.stream().anyMatch(r -> r.getLabel().equals("Minotaur") && r.getA() == 4.0 && r.getB() == 0.0), "creatures compared");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("DianaTrackerChecks: " + message);
	}
}
