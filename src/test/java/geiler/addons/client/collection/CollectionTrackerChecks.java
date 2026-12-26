package geiler.addons.client.collection;

import geiler.addons.client.collections.FolderTree;
import geiler.addons.client.location.Island;
import java.util.List;
import java.util.Map;
import geiler.addons.client.utility.CoinFormat;
import geiler.addons.client.utility.DurationText;

/** Offline checks for the Collection Tracker: sack parsing, inventory gains, the ledger and persistence. */
public final class CollectionTrackerChecks {
	private CollectionTrackerChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkSackParsing();
		checkInventoryGains();
		checkLedger();
		checkTrackerAndStore();
		checkOldFile();
	}

	private static void checkSackParsing() {
		require(SackChangeParser.isSackMessage("[Sacks] +128 items. (Last 30s.)"), "the sack summary is recognised");
		require(SackChangeParser.isSackMessage("[Sacks] +1 item, -12 items. (Last 30s.)"), "mixed add/remove summaries are recognised");
		require(!SackChangeParser.isSackMessage("[Sacks] hello"), "other sack lines are not summaries");
		SackChangeParser.Result result = SackChangeParser.parseHover(String.join("\n",
			"Added items:",
			"  +1,024 Enchanted Hay Bale (Farming Sack)",
			"  +3 Hearthstone (Gemstone Sack, Mining Sack)",
			"Removed items:",
			"  -12 Wheat (Farming Sack)",
			"and 4 other items."));
		require(result.getChanges().size() == 3, "every item row is read");
		require(result.getChanges().get(0).getDelta() == 1024 && "Enchanted Hay Bale".equals(result.getChanges().get(0).getItemName()),
			"thousands separators and the sack names are handled");
		require(result.getChanges().get(2).getDelta() == -12, "removals stay negative");
		require(result.getTruncated(), "the 'other items' tail is reported as truncated");
		SackChangeParser.Result raw = SackChangeParser.parseHover(SackChangeParser.plainLines("\u00a77Added items:\n\u00a7a  +4,852\u00a0\u00a7rFig Log \u00a78(Foraging Sack)"));
		require(raw.getChanges().size() == 1 && "Fig Log".equals(raw.getChanges().get(0).getItemName()), "colour codes and odd spaces go, line breaks stay");
		String hover = "Added items:\n  +3 Wheat (Farming Sack)";
		require(SackChangeParser.parseHover(SackChangeParser.joinHover(List.of(hover, hover))).getChanges().size() == 1,
			"the same hover on two parts of the line counts once");
	}

	private static void checkInventoryGains() {
		InventoryGains gains = new InventoryGains();
		require(gains.observe(Map.of("WHEAT", 10L), 0L).isEmpty(), "the first snapshot is only a baseline");
		require(gains.observe(Map.of("WHEAT", 15L), 100L).equals(Map.of("WHEAT", 5L)), "an increase counts");
		require(gains.observe(Map.of("WHEAT", 3L), 200L).isEmpty(), "a decrease does not count");
		gains.suppress(300L, 1_000L);
		require(gains.observe(Map.of("WHEAT", 64L), 400L).isEmpty(), "items taken out of a container do not count");
		require(gains.observe(Map.of("WHEAT", 128L), 900L).isEmpty(), "nothing counts during the grace after a container closes");
		require(gains.observe(Map.of("WHEAT", 130L), 1_400L).equals(Map.of("WHEAT", 2L)), "counting resumes from the post-container baseline");
	}

	private static void checkLedger() {
		CollectionTracker tracker = new CollectionTracker(1, "Wheat");
		tracker.getItems().add("WHEAT");
		require(!tracker.shown(Island.HUB, 1_000L), "like the profit trackers, no panel before the first gain");
		require(tracker.record("WHEAT", 600L, 1_000L, false) && tracker.record("WHEAT", 1L, 31_000L, false), "gains are recorded");
		require(tracker.bucket("Session").getItems().get("WHEAT") == 601L && tracker.bucket("Total").getItems().get("WHEAT") == 601L,
			"a gain goes to the session and the total");
		require(tracker.activeMs("Session", 31_000L) == 30_000L, "active time is the gap between gains");
		require(tracker.shown(Island.HUB, 150_999L) && !tracker.shown(Island.HUB, 151_000L), "the panel hides after the idle time");
		require(!tracker.shown(Island.NONE, 31_000L), "no panel off SkyBlock");
		tracker.getLedger().pause(32_000L);
		require(tracker.shown(Island.HUB, 900_000L), "a paused panel stays");
		tracker.getLedger().resetSession();
		require(tracker.bucket("Session").getItems().isEmpty() && tracker.bucket("Total").getItems().get("WHEAT") == 601L,
			"a session reset keeps totals");
		tracker.getItems().clear();
		require(tracker.bucket("Total").getItems().isEmpty(), "an unticked item has no row");
		tracker.getItems().add("WHEAT");
		require(tracker.bucket("Total").getItems().get("WHEAT") == 601L, "and its count comes back when ticked again");
		require("1.5k".equals(CoinFormat.coins(1_500)) && "3.40M".equals(CoinFormat.coins(3_400_000)), "coin text is short");
		require("1h 05m".equals(DurationText.padded(3_900_000L)) && "45s".equals(DurationText.padded(45_000L)),
			"durations read naturally");
	}

	private static void checkTrackerAndStore() {
		CollectionTracker tracker = new CollectionTracker(3, "Crimson");
		tracker.getItems().add("HEARTHSTONE");
		require(tracker.allowedOn(Island.HUB), "no island filter allows every island");
		tracker.getIslandFilter().setValue(true);
		tracker.getIslands().get(Island.CRIMSON_ISLE).setValue(true);
		require(tracker.allowedOn(Island.CRIMSON_ISLE) && !tracker.allowedOn(Island.HUB) && !tracker.allowedOn(Island.NONE),
			"the filter allows only ticked islands and never an unknown one");
		tracker.getCommon().getPrice().setValue("NPC");
		tracker.getCommon().getView().setValue("Total");
		tracker.record("HEARTHSTONE", 4L, 1_000L, false);
		tracker.getLedger().toggleHidden("HEARTHSTONE");

		FolderTree folders = new FolderTree();
		FolderTree.Folder folder = folders.create("Nether", null);
		tracker.setFolderId(folder.id());
		String json = CollectionTrackerStore.json(CollectionTrackerStore.toSaved(List.of(tracker), folders));
		CollectionTrackerStore.Saved reread = parse(json);
		CollectionTracker back = CollectionTrackerStore.fromSaved(reread.trackers.get(0));
		require(back.getId() == 3 && "Crimson".equals(back.getName().value()) && folder.id().equals(back.getFolderId()),
			"name and folder survive a save");
		require(back.getItems().equals(List.of("HEARTHSTONE")) && back.getIslandFilter().value()
			&& back.getIslands().get(Island.CRIMSON_ISLE).value(), "items and islands survive a save");
		require("NPC".equals(back.getCommon().getPrice().value()) && "Total".equals(back.getCommon().getView().value()),
			"price and view survive a save");
		require(back.bucket("Total").getItems().get("HEARTHSTONE") == 4L && back.bucket("Session").getItems().isEmpty()
			&& back.getLedger().getTotal().getHidden().contains("HEARTHSTONE"), "totals and hidden rows persist, the session starts empty");
		require(reread.folders.size() == 1 && "Nether".equals(reread.folders.get(0).name()), "folders persist");
	}

	private static void checkOldFile() {
		CollectionTracker old = CollectionTrackerStore.fromSaved(parse("{\"trackers\":[{\"id\":1,\"items\":[\"WHEAT\"],"
			+ "\"priceMode\":\"Lowest BIN\",\"showTotals\":true,\"idleSeconds\":300.0,"
			+ "\"totalCounts\":{\"WHEAT\":5,\"BAD\":-1},\"totalActiveMs\":7}]}").trackers.get(0));
		require("Insta Sell".equals(old.getCommon().getPrice().value()) && "Total".equals(old.getCommon().getView().value())
			&& old.getCommon().getHide().intValue() == 300, "old price mode, Show Totals and Idle Hide carry over");
		require(old.bucket("Total").getItems().get("WHEAT") == 5L && old.bucket("Total").getActiveMs() == 7L
			&& !old.getLedger().getTotal().getBuckets().get("items").getItems().containsKey("BAD"),
			"old totals carry over without negative counts");
	}

	private static CollectionTrackerStore.Saved parse(String json) {
		return geiler.addons.client.utility.ClientJsonFile.GSON.fromJson(json, CollectionTrackerStore.Saved.class);
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
