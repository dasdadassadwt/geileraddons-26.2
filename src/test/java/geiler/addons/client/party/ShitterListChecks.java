package geiler.addons.client.party;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Offline checks for Shitter List normalization, one-entry-per-reporter overwrite, pagination, and JSON sync. */
public final class ShitterListChecks {
	private ShitterListChecks() { }

	public static void run() {
		checkOneEntryPerReporterAndOverwrite();
		checkPaginationMaxFive();
		checkMergeAndRemove();
		checkChatAndJsonParsing();
	}

	private static void checkOneEntryPerReporterAndOverwrite() {
		Map<String, ShitterListRules.PlayerRecord> map = new LinkedHashMap<>();
		String targetUuid = "0123456789abcdef0123456789abcdef";
		String reporterA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
		String reporterB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

		boolean overwrote1 = ShitterListRules.upsert(map, targetUuid, "BadPlayer", reporterA, "Alice", "threw pad", 1_000L);
		require(!overwrote1, "first entry is not an overwrite");
		boolean overwrote2 = ShitterListRules.upsert(map, targetUuid, "BadPlayer", reporterA, "Alice", "threw terminals too", 2_000L);
		require(overwrote2, "same reporter overwrites previous entry");
		boolean overwrote3 = ShitterListRules.upsert(map, targetUuid, "BadPlayer", reporterB, "Bob", "died 4 times", 3_000L);
		require(!overwrote3, "different reporter adds separate entry");

		ShitterListRules.PlayerRecord rec = map.get(targetUuid);
		require(rec != null && rec.entries.size() == 2, "exactly two entries (one per reporter)");
		List<ShitterListRules.Entry> sorted = rec.sortedEntries();
		require("Bob".equals(sorted.get(0).reporterName) && "died 4 times".equals(sorted.get(0).reason), "newest entry first");
		require("Alice".equals(sorted.get(1).reporterName) && "threw terminals too".equals(sorted.get(1).reason), "Alice's entry overwritten");
	}

	private static void checkPaginationMaxFive() {
		List<Integer> items = new ArrayList<>();
		for (int i = 1; i <= 12; i++) items.add(i);

		ShitterListRules.Page<Integer> p1 = ShitterListRules.paginate(items, 1);
		require(p1.getItems().size() == 5 && p1.getPage() == 1 && p1.getTotalPages() == 3 && !p1.hasPrev() && p1.hasNext(),
			"page 1 has 5 items and Next");
		ShitterListRules.Page<Integer> p2 = ShitterListRules.paginate(items, 2);
		require(p2.getItems().size() == 5 && p2.getPage() == 2 && p2.hasPrev() && p2.hasNext(),
			"page 2 has 5 items with Prev and Next");
		ShitterListRules.Page<Integer> p3 = ShitterListRules.paginate(items, 99);
		require(p3.getItems().size() == 2 && p3.getPage() == 3 && p3.hasPrev() && !p3.hasNext(),
			"out-of-range page clamps to last page with remaining 2 items");
	}

	private static void checkMergeAndRemove() {
		ShitterListRules.StoreData store = new ShitterListRules.StoreData();
		String targetUuid = "11111111111111111111111111111111";
		String reporterA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
		String reporterB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

		ShitterListRules.upsert(store.shared, targetUuid, "Thrower", reporterA, "Alice", "old reason", 1_000L);
		ShitterListRules.upsert(store.shared, targetUuid, "Thrower", reporterB, "Bob", "left mid run", 1_500L);
		ShitterListRules.upsert(store.local, targetUuid, "Thrower", reporterA, "Alice", "updated reason", 2_000L);

		ShitterListRules.PlayerRecord merged = ShitterListRules.mergedRecord(store, targetUuid, "Thrower");
		require(merged != null && merged.entries.size() == 2, "merged has both reporters");
		require("updated reason".equals(merged.entries.get(reporterA).reason), "newer local edit wins over older shared");

		boolean removed = ShitterListRules.removeReporterEntry(store.shared, targetUuid, "Thrower", reporterA, "Alice");
		require(removed && store.shared.get(targetUuid).entries.size() == 1, "removing Alice keeps Bob's entry");
	}

	private static void checkChatAndJsonParsing() {
		require("BadMage".equals(ShitterListRules.joinedPlayerFromChat(
			"Party Finder > [MVP+] BadMage joined the dungeon group! (Mage Level 32)")), "PF join parsed");
		require("BadMage".equals(ShitterListRules.joinedPlayerFromChat(
			"[VIP] BadMage joined the party.")), "regular party join parsed");
		require(ShitterListRules.joinedPlayerFromChat("Party > BadMage: hello") == null, "party chat is not a join");

		require("https://geiler-shitter-list.example.workers.dev".equals(
			ShitterListRules.parseRemoteConfigUrl("{\"apiUrl\":\"https://geiler-shitter-list.example.workers.dev/\"}")),
			"valid https GitHub config URL parsed");
		require(ShitterListRules.parseRemoteConfigUrl("{\"apiUrl\":\"http://insecure.example\"}") == null,
			"non-https URL rejected");

		String sampleRemote = "{\"version\":1,\"updatedAt\":5000,\"players\":{" +
			"\"0123456789abcdef0123456789abcdef\":{\"name\":\"Thrower\",\"entries\":[" +
			"{\"reporterUuid\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"reporterName\":\"Alice\",\"reason\":\"threw boss\",\"updatedAt\":4000}" +
			"]}}}";
		LinkedHashMap<String, ShitterListRules.PlayerRecord> parsed = ShitterListRules.parseRemoteList(sampleRemote);
		require(parsed != null && parsed.size() == 1, "remote list parsed");
		require("threw boss".equals(parsed.get("0123456789abcdef0123456789abcdef").sortedEntries().get(0).reason),
			"remote entry reason intact");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("ShitterListChecks failed: " + message);
	}
}
