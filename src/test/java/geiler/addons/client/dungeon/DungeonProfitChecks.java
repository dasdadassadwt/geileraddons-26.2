package geiler.addons.client.dungeon;

import geiler.addons.client.profit.ProfitRules;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/** Offline checks for Dungeon Profit Tracker rules and chunked log import. */
public final class DungeonProfitChecks {
	private DungeonProfitChecks() { }

	public static void run() throws IOException {
		checkCroesusVisibility();
		checkRealLogChestParsing();
		checkFloorDetectionAndCosts();
		checkLogImporterAndDedup();
		checkCroesusRunMatching();
		checkFilterAggregation();
	}

	private static void checkCroesusVisibility() {
		require(DungeonProfitRules.isNearCroesus(-27.5, 119.0, 35.5, 5.0), "exact Croesus coords are inside radius");
		require(DungeonProfitRules.isNearCroesus(-22.5, 119.0, 35.5, 5.0), "5 blocks away is inside default 5-block radius");
		require(!DungeonProfitRules.isNearCroesus(-22.4, 119.0, 35.5, 5.0), "5.1 blocks away is outside 5-block radius");
		require(DungeonProfitRules.shouldShow(true, true, false, false, false), "shows in dungeon");
		require(DungeonProfitRules.shouldShow(true, false, true, true, false), "shows near Croesus in Dungeon Hub");
		require(!DungeonProfitRules.shouldShow(true, false, true, false, false), "hidden in Dungeon Hub away from Croesus");
		require(!DungeonProfitRules.shouldShow(true, false, false, true, false), "near coords outside Dungeon Hub stays hidden");
		require(DungeonProfitRules.shouldShow(true, false, false, false, true), "shows while in dungeon chest menu");
		require(!DungeonProfitRules.shouldShow(false, true, true, true, true), "never shows when disabled");
	}

	private static void checkRealLogChestParsing() {
		DungeonProfitRules.ChestBlock block = new DungeonProfitRules.ChestBlock();
		require(block.offer("  OBSIDIAN CHEST REWARDS") == null, "header opens block");
		require(block.offer("    RARE REWARD! Recombobulator 3000") == null, "rare reward collected");
		require(block.offer("    Enchanted Book (Rejuvenate I)") == null, "book collected");
		require(block.offer("    Scarf Shard") == null, "shard collected");
		require(block.offer("    Wither Essence x52") == null, "wither essence collected");
		require(block.offer("    Undead Essence x73") == null, "undead essence collected");
		DungeonProfitRules.ParsedChest parsed = block.offer("");
		require(parsed != null, "blank line closes chest block");
		require("OBSIDIAN".equals(parsed.getTier()), "tier is OBSIDIAN");
		require(parsed.getItems().size() == 5, "five reward items parsed");
		require("Recombobulator 3000".equals(parsed.getItems().get(0).getDisplayName()) && parsed.getItems().get(0).isRare(),
			"rare prefix stripped and flagged");
		require("RECOMBOBULATOR_3000".equals(DungeonProfitRules.fallbackItemId("Recombobulator 3000")), "recomb id");
		require("REJUVENATE;1".equals(DungeonProfitRules.fallbackItemId("Rejuvenate I")), "rejuvenate book id");
		require("ULTIMATE_WISE;1".equals(DungeonProfitRules.fallbackItemId("Ultimate Wise I")), "ultimate wise book id");
		require("ULTIMATE_BANK;1".equals(DungeonProfitRules.fallbackItemId("Bank I")), "bank ultimate book id");
		require("SHARD_SCARF".equals(DungeonProfitRules.fallbackItemId("Scarf Shard")), "scarf shard id");
		require("ESSENCE_WITHER".equals(DungeonProfitRules.fallbackItemId("Wither Essence")), "wither essence id");
		require(DungeonProfitRules.isKismetLine("You used a Kismet Feather!"), "kismet line recognized");
	}

	private static void checkFloorDetectionAndCosts() {
		require(DungeonProfitRules.parseFloorBanner("                Master Mode The Catacombs - Floor II") == DungeonFloor.M2,
			"M2 run banner");
		require(DungeonProfitRules.parseFloorBanner("                The Catacombs - Floor VII") == DungeonFloor.F7,
			"F7 run banner");
		require(DungeonProfitRules.parseRngMeterFloor(
			"RNG METER! Reselected the Recombobulator 3000 for Catacombs - Floor 2 (Master Mode)! CLICK HERE to select a new drop!"
		) == DungeonFloor.M2, "RNG meter M2 floor");
		require(DungeonProfitRules.floorFromPreviewTitle("Master Catacombs - Floor VII") == DungeonFloor.M7,
			"Croesus preview M7 title");
		require(DungeonProfitRules.inferFloorFromItems(
			List.of(new DungeonProfitRules.RewardItem("Fifth Master Star", 1L, true, false)), false
		) == DungeonFloor.M7, "Fifth Master Star implies M7");
		long recombObsidianCost = DungeonProfitRules.estimateChestCost(
			DungeonFloor.M2,
			"OBSIDIAN",
			List.of(new DungeonProfitRules.RewardItem("Recombobulator 3000", 1L, true, false))
		);
		require(recombObsidianCost == 6_000_000L, "M2 Obsidian + Recomb estimated at 6M, got " + recombObsidianCost);
		require(DungeonProfitRules.parseCostFromLore(List.of("\u00a77Cost", "\u00a766,000,000 Coins")) == 6_000_000L, "lore cost");
		require(DungeonProfitRules.usesKeyFromLore(List.of("\u00a77Cost", "\u00a75Dungeon Chest Key")), "lore key check");
	}

	private static void checkLogImporterAndDedup() throws IOException {
		String sampleLog = String.join("\n",
			"[20:45:03] [Render thread/INFO]: [System] [CHAT]                 Master Mode The Catacombs - Floor II",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT] \u00a7d\u00a7lRNG METER! \u00a7r\u00a7aReselected the \u00a76Recombobulator 3000 \u00a7afor \u00a7cCatacombs - Floor 2 (Master Mode)\u00a7a! \u00a7e\u00a7lCLICK HERE \u00a7r\u00a7ato select a new drop!",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]   OBSIDIAN CHEST REWARDS",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]     RARE REWARD! Recombobulator 3000",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]     Enchanted Book (Rejuvenate I)",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]     Scarf Shard",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]     Wither Essence x52",
			"[21:08:55] [Render thread/INFO]: [System] [CHAT]",
			"[21:08:56] [Render thread/INFO]: [System] [CHAT] You used a Kismet Feather!"
		);
		Path tmpDir = Files.createTempDirectory("ga-dungeon-log-check");
		Path gz = tmpDir.resolve("2026-12-14-1.log.gz");
		try {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			try (GZIPOutputStream out = new GZIPOutputStream(baos)) {
				out.write(sampleLog.getBytes(StandardCharsets.UTF_8));
			}
			Files.write(gz, baos.toByteArray());

			Set<String> seen = new LinkedHashSet<>();
			Map<String, ProfitRules.Bucket> buckets = new LinkedHashMap<>();
			int[] first = DungeonLogImporter.scanFile(
				gz, true, true, seen, DungeonProfitRules::fallbackItemId, buckets, false
			);
			require(first[0] == 1 && first[1] == 1, "imported 1 chest and 1 kismet from .log.gz");
			ProfitRules.Bucket m2 = buckets.get("M2");
			require(m2 != null, "routed into M2 bucket");
			require(Long.valueOf(1L).equals(m2.getItems().get("RECOMBOBULATOR_3000")), "recomb counted");
			require(Long.valueOf(52L).equals(m2.getItems().get("ESSENCE_WITHER")), "wither essence counted");
			require(Long.valueOf(1L).equals(m2.getUsed().get("KISMET_FEATHER")), "kismet counted as cost");
			require(m2.getSpent() == 6_000_000L, "estimated chest cost recorded");

			// Re-scanning the same file with the same seen set must not double-count.
			int[] second = DungeonLogImporter.scanFile(
				gz, true, true, seen, DungeonProfitRules::fallbackItemId, buckets, false
			);
			require(second[0] == 0 && second[1] == 0, "re-scan deduplicates already imported chests/kismets");
		} finally {
			Files.deleteIfExists(gz);
			Files.deleteIfExists(tmpDir);
		}
	}

	private static void checkCroesusRunMatching() {
		require(Long.valueOf(342_000L).equals(DungeonProfitRules.parseBossDefeatDurationMs("☠ Defeated Wither King in 05m 42s")),
			"boss defeat time parsed in ms");
		require(Long.valueOf(48_000L).equals(DungeonProfitRules.parseBossDefeatDurationMs("Defeated Bonzo in 48s")),
			"seconds-only boss defeat time parsed");
		require(Long.valueOf(840_000L).equals(DungeonProfitRules.parseRelativeAgeMs("14 minutes ago")), "14m age");
		require(Long.valueOf(7_200_000L).equals(DungeonProfitRules.parseRelativeAgeMs("2 hours ago")), "2h age");
		require(Long.valueOf(8_100_000L).equals(DungeonProfitRules.parseRelativeAgeMs("2h 15m ago")), "compound age");

		DungeonProfitRules.CroesusRunMeta freshM7 = DungeonProfitRules.parseCroesusRunHead(
			"\u00a7aMaster Mode The Catacombs",
			List.of("\u00a78Floor VII", "", "\u00a77Completed: \u00a7e15 minutes ago", "\u00a7aNo chests opened yet!")
		);
		require(freshM7 != null && freshM7.getFloor() == DungeonFloor.M7, "Croesus head parsed M7");
		require(Long.valueOf(900_000L).equals(freshM7.getApproxAgeMs()) && !freshM7.getAlreadyOpened(), "Croesus head age & fresh state");

		DungeonProfitRules.CroesusRunMeta openedF7 = DungeonProfitRules.parseCroesusRunHead(
			"The Catacombs",
			List.of("Floor VII", "Completed: 1 hour ago", "Opened Chest: Bedrock")
		);
		require(openedF7 != null && openedF7.getFloor() == DungeonFloor.F7 && openedF7.getAlreadyOpened(),
			"Croesus already-opened head flagged so 2nd key chest does not double-count time");

		long now = 1_700_000_000_000L;
		List<DungeonProfitRules.RunRecord> runs = new ArrayList<>();
		runs.add(new DungeonProfitRules.RunRecord("old", "M7", now - 49L * 3_600_000L, 350_000L, false));
		runs.add(new DungeonProfitRules.RunRecord("m7_a", "M7", now - 30L * 60_000L, 360_000L, false));
		runs.add(new DungeonProfitRules.RunRecord("m7_b", "M7", now - 14L * 60_000L, 330_000L, false));
		runs.add(new DungeonProfitRules.RunRecord("f7_a", "F7", now - 15L * 60_000L, 420_000L, false));
		DungeonProfitRules.pruneRuns(runs, now);
		require(runs.size() == 3, "run older than 48h pruned");

		DungeonProfitRules.RunRecord picked = DungeonProfitRules.matchRun(runs, DungeonFloor.M7, now - 15L * 60_000L);
		require(picked != null && "m7_b".equals(picked.getId()), "matched closest M7 run by timestamp");
		picked.setMatched(true);

		DungeonProfitRules.RunRecord secondPick = DungeonProfitRules.matchRun(runs, DungeonFloor.M7, now - 15L * 60_000L);
		require(secondPick != null && "m7_a".equals(secondPick.getId()), "already-matched run skipped on next match");
		secondPick.setMatched(true);
		require(DungeonProfitRules.matchRun(runs, DungeonFloor.M7, now - 15L * 60_000L) == null,
			"no more unmatched M7 runs returns null");
	}

	private static void checkFilterAggregation() {
		ProfitRules.Data data = new ProfitRules.Data();
		ProfitRules.Bucket m7 = data.bucket("M7", "M7 Dungeons");
		m7.getItems().put("RECOMBOBULATOR_3000", 2L);
		m7.setSpent(10_000_000L);
		m7.getCounters().put(DungeonProfitRules.COUNTER_RUNS, 2.0);
		m7.getCounters().put(DungeonProfitRules.COUNTER_CHESTS, 3.0);
		m7.getCounters().put(DungeonProfitRules.COUNTER_RUN_MS, 600_000.0); // 10m

		ProfitRules.Bucket f7 = data.bucket("F7", "F7 Dungeons");
		f7.getItems().put("RECOMBOBULATOR_3000", 1L);
		f7.getItems().put("FUMING_POTATO_BOOK", 4L);
		f7.setSpent(5_000_000L);
		f7.getCounters().put(DungeonProfitRules.COUNTER_RUNS, 1.0);
		f7.getCounters().put(DungeonProfitRules.COUNTER_CHESTS, 1.0);
		f7.getCounters().put(DungeonProfitRules.COUNTER_RUN_MS, 300_000.0); // 5m

		ProfitRules.Bucket m5 = data.bucket("M5", "M5 Dungeons");
		m5.getItems().put("SHADOW_FURY", 1L);
		m5.setSpent(15_000_000L);
		m5.getCounters().put(DungeonProfitRules.COUNTER_RUNS, 1.0);
		m5.getCounters().put(DungeonProfitRules.COUNTER_CHESTS, 1.0);
		m5.getCounters().put(DungeonProfitRules.COUNTER_RUN_MS, 180_000.0); // 3m

		// All + All sums all floors into simple item counts + total run time.
		ProfitRules.Bucket all = DungeonProfitRules.aggregateBuckets(data, DungeonProfitRules.MODE_ALL, DungeonProfitRules.FLOOR_ALL, DungeonFloor.M7);
		require("All Dungeons".equals(all.getName()), "All Dungeons title");
		require(Long.valueOf(3L).equals(all.getItems().get("RECOMBOBULATOR_3000")), "recomb counts summed across floors");
		require(all.getSpent() == 30_000_000L, "costs summed across floors");
		require(all.counter(DungeonProfitRules.COUNTER_RUN_MS) == 1_080_000.0, "run time summed across all floors");
		require(all.counter(DungeonProfitRules.COUNTER_RUNS) == 4.0, "runs summed across all floors");

		// Master + All sums M7 + M5 only.
		ProfitRules.Bucket masterAll = DungeonProfitRules.aggregateBuckets(data, DungeonProfitRules.MODE_MASTER, DungeonProfitRules.FLOOR_ALL, DungeonFloor.F7);
		require("Master Dungeons".equals(masterAll.getName()), "Master Dungeons title");
		require(Long.valueOf(2L).equals(masterAll.getItems().get("RECOMBOBULATOR_3000")), "master-only recombs");
		require(!masterAll.getItems().containsKey("FUMING_POTATO_BOOK"), "normal F7 drops excluded from Master filter");
		require(masterAll.counter(DungeonProfitRules.COUNTER_RUN_MS) == 780_000.0, "M7 + M5 run time");

		// Master + 7 isolates M7 only.
		ProfitRules.Bucket m7Only = DungeonProfitRules.aggregateBuckets(data, DungeonProfitRules.MODE_MASTER, "7", DungeonFloor.F7);
		require("M7 Dungeons".equals(m7Only.getName()), "M7 title");
		require(m7Only.getSpent() == 10_000_000L && m7Only.counter(DungeonProfitRules.COUNTER_RUN_MS) == 600_000.0, "M7-only totals");
		require("5m 00s".equals(DungeonProfitRules.formatAvgRunTime(600_000L, 2L)), "avg run time formatted");

		// All + 7 combines F7 + M7.
		ProfitRules.Bucket both7 = DungeonProfitRules.aggregateBuckets(data, DungeonProfitRules.MODE_ALL, "7", null);
		require("F7 + M7 Dungeons".equals(both7.getName()), "F7 + M7 title");
		require(both7.counter(DungeonProfitRules.COUNTER_RUN_MS) == 900_000.0, "F7 + M7 run time combined");
		double perHour = ProfitRules.perHour(15_000_000.0, (long) both7.counter(DungeonProfitRules.COUNTER_RUN_MS));
		require(Math.abs(perHour - 60_000_000.0) < 1.0, "15M in 15m = 60M/h");

		// Auto follows active floor.
		ProfitRules.Bucket autoF7 = DungeonProfitRules.aggregateBuckets(data, DungeonProfitRules.MODE_ALL, DungeonProfitRules.FLOOR_AUTO, DungeonFloor.F7);
		require("F7 Dungeons".equals(autoF7.getName()) && autoF7.getSpent() == 5_000_000L, "Auto filter follows active floor");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("DungeonProfitChecks failed: " + message);
	}
}
