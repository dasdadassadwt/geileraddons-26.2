package geiler.addons.client.crimson;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;

/** Offline checks for Reputation Helper: tab rows, quest kinds, progress, chat and menu lines and the rescue course. */
public final class ReputationRulesChecks {
	private ReputationRulesChecks() { }

	private static final JsonObject DATA = JsonParser.parseString("{\"MINIBOSS\":{\"Ashfang\":{\"location\":[-484,136,-1015]}},"
		+ "\"KUUDRA\":{\"Basic\":{\"location\":[1,2,3]},\"Hot\":{\"location\":[1,2,3]}},\"DOJO\":{\"Force\":{\"location\":[-235,109,-597]}},"
		+ "\"FETCH\":{\"Magmag\":{\"location\":[]}},\"FISHING\":{\"Slugfish\":{\"location\":[]}},\"RESCUE\":{\"Rescue Mission\":{\"location\":[]}}}")
		.getAsJsonObject();

	public static void run() {
		checkTab();
		checkKinds();
		checkProgress();
		checkLines();
		checkCourse();
	}

	private static void checkTab() {
		ReputationRules.TabQuest row = ReputationRules.INSTANCE.tabQuest(" ✖ Digested Mushrooms x20");
		require(row != null && !row.getDone() && row.getName().equals("Digested Mushrooms") && row.getAmount() == 20, "amount row");
		ReputationRules.TabQuest done = ReputationRules.INSTANCE.tabQuest("✔ Rescue Mission");
		require(done != null && done.getDone() && done.getAmount() == 1, "done row");
		require(ReputationRules.INSTANCE.tabQuest("Faction Quests:") == null, "header is not a quest");
		require("Mage".equals(ReputationRules.INSTANCE.faction("Mage Reputation:")), "faction header");
		require(ReputationRules.INSTANCE.faction("Reputation") == null, "no faction");
	}

	private static void checkKinds() {
		require(ReputationRules.INSTANCE.describe("Ashfang", DATA).getKind() == ReputationRules.Kind.MINIBOSS, "miniboss");
		require(ReputationRules.INSTANCE.describe("Ashfang", DATA).getLocation()[0] == -485, "location is shifted by one block");
		ReputationRules.Info kuudra = ReputationRules.INSTANCE.describe("Kill Kuudra Hot Tier", DATA);
		require(kuudra.getKind() == ReputationRules.Kind.KUUDRA && kuudra.getDisplay().equals("Tier 2 (Hot)"), "kuudra");
		ReputationRules.Info dojo = ReputationRules.INSTANCE.describe("Force Rank A", DATA);
		require(dojo.getKind() == ReputationRules.Kind.DOJO && "Force".equals(dojo.getDojo()) && dojo.getDisplay().contains("800"), "dojo");
		require(ReputationRules.INSTANCE.describe("Magmag", DATA).getKind() == ReputationRules.Kind.FETCH, "fetch");
		require(ReputationRules.INSTANCE.describe("Slugfish", DATA).getKind() == ReputationRules.Kind.FISHING, "fishing");
		require(ReputationRules.INSTANCE.describe("Rescue Mission", DATA).getKind() == ReputationRules.Kind.RESCUE, "rescue");
		require(ReputationRules.INSTANCE.describe("Something New", DATA).getKind() == ReputationRules.Kind.UNKNOWN, "unknown");
		require(ReputationRules.INSTANCE.describe("Ashfang", null).getKind() == ReputationRules.Kind.UNKNOWN, "no data yet");
	}

	private static void checkProgress() {
		List<ReputationRules.Quest> quests = new ArrayList<>();
		require(!ReputationRules.INSTANCE.accept(quests, new ReputationRules.TabQuest(false, "Magmag", 10)), "no rollover");
		ReputationRules.Quest quest = quests.get(0);
		require(ReputationRules.INSTANCE.progress(quest, 4) && quest.getHave() == 4 && quest.getState() == ReputationRules.State.ACCEPTED, "partial");
		require(!ReputationRules.INSTANCE.progress(quest, 4), "unchanged");
		require(ReputationRules.INSTANCE.progress(quest, 30) && quest.getHave() == 10 && quest.getState() == ReputationRules.State.READY, "full");
		quest.setState(ReputationRules.State.COLLECTED);
		require(!ReputationRules.INSTANCE.progress(quest, 1), "collected stays");
		ReputationRules.INSTANCE.accept(quests, new ReputationRules.TabQuest(true, "Magmag", 10));
		require(quest.getState() == ReputationRules.State.COLLECTED && quests.size() == 1, "a tab tick keeps collected");
		for (String name : new String[] {"a", "b", "c", "d"}) ReputationRules.INSTANCE.accept(quests, new ReputationRules.TabQuest(false, name, 1));
		require(ReputationRules.INSTANCE.accept(quests, new ReputationRules.TabQuest(false, "e", 1)) && quests.isEmpty(), "a sixth quest is a new day");
	}

	private static void checkLines() {
		require("dojo".equals(ReputationRules.INSTANCE.completedKind("You completed your Dojo quest! Visit the Town Board to claim the rewards.")), "dojo done");
		require("rescue".equals(ReputationRules.INSTANCE.completedKind("You completed your rescue quest! Visit the Town Board to claim the rewards,")), "rescue done");
		require("Mage Outlaw".equals(ReputationRules.INSTANCE.downedBoss("                  MAGE OUTLAW DOWN!", List.of("Ashfang", "Mage Outlaw"))), "boss down");
		require(ReputationRules.INSTANCE.downedBoss("Party > x: ASHFANG DOWN!", List.of("Ashfang")) == null, "quoted");
		require("Slugfish".equals(ReputationRules.INSTANCE.trophy("♔ TROPHY FISH! You caught a Slugfish BRONZE.")), "trophy");
		require("Steaming-Hot Flounder".equals(ReputationRules.INSTANCE.trophy("TROPHY FISH! You caught a Steaming-Hot Flounder GOLD.")), "hyphen");
		require(ReputationRules.INSTANCE.minibossAmount("Kill the Ashfang miniboss 2 times!") == 2, "amount");
		require(ReputationRules.INSTANCE.minibossAmount("miniboss 1 time!") == 1, "wrapped amount");
		require("A".equals(ReputationRules.INSTANCE.rescueTier("Ⓐ Rescue Mission")), "tier");
		require(ReputationRules.INSTANCE.rescueTier("Rescue Mission") == null, "no tier");
		require("S2".equals(ReputationRules.INSTANCE.courseKey("S", "Barbarian", "2")), "barbarian S variant");
		require(ReputationRules.INSTANCE.courseKey("S", "Mage", "1") == null, "no mage S course");
		require("B".equals(ReputationRules.INSTANCE.courseKey("B", "Mage", "2")), "other tiers");
	}

	private static void checkCourse() {
		ReputationRules.Course course = new ReputationRules.Course(ReputationRules.INSTANCE.points(
			JsonParser.parseString("[\"0:0:0\",\"10:0:0\",\"20:0:0\"]").getAsJsonArray()));
		require(!course.update(30, 1, 0.5, true) && course.getCurrent() == -1, "far from the start");
		require(!course.update(0.5, 1, 0.5, true) && course.getCurrent() == 0, "at the start");
		require(!course.update(10.5, 1, 0.5, false) && course.getCurrent() == 0, "in the air does not advance");
		require(!course.update(10.5, 1, 0.5, true) && course.getCurrent() == 1, "advances on ground");
		require(course.update(20.5, 1, 0.5, true), "end reached");
		course.reset();
		require(course.getCurrent() == -1, "reset");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Reputation Helper: " + message);
	}
}
