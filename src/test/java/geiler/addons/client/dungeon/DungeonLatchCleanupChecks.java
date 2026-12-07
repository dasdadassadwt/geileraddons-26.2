package geiler.addons.client.dungeon;

import geiler.addons.client.dungeon.helpers.DungeonLividHighlight;
import geiler.addons.client.module.impl.DungeonBossEspModule;
import geiler.addons.client.module.impl.DungeonKeyPickupModule;
import geiler.addons.client.module.impl.TerminalEspModule;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure offline checks for entity latching, bounded room-orientation caching, scan throttling,
 * and boss-phase gating across Livid, Key Pickup, Wither Boss, Mimic Chest, and Terminal ESP.
 */
public final class DungeonLatchCleanupChecks {
	private DungeonLatchCleanupChecks() { }

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		checkLividAndWatcherLatchRules();
		checkKeyPickupThrottleAndDirtyRules();
		checkWitherBossLatchThrottle();
		checkMimicRoomCacheAndRefresh();
		checkTerminalBossGateSweepAndStandClassification();
	}

	private static void checkLividAndWatcherLatchRules() {
		check(DungeonLividHighlight.shouldUseLatchedTarget(true, true, false, true, false),
			"latched live Livid skips scan when Watcher tracking is off");
		check(DungeonLividHighlight.shouldUseLatchedTarget(true, true, true, true, false),
			"latched live Livid skips scan inside F5 boss room even if Watcher was not latched");
		check(!DungeonLividHighlight.shouldUseLatchedTarget(true, true, true, false, false),
			"outside Livid room with Watcher tracking enabled, an unlatched Watcher still requires scanning");
		check(DungeonLividHighlight.shouldUseLatchedTarget(true, true, true, false, true),
			"latched live Livid and latched live Watcher skip scan");
		check(!DungeonLividHighlight.shouldUseLatchedTarget(false, true, false, true, false),
			"missing selected target cannot skip scan");
		check(!DungeonLividHighlight.shouldUseLatchedTarget(true, false, false, true, false),
			"dead or mismatched Livid entity falls back to full scan");

		check(DungeonLividHighlight.shouldUseLatchedWatcher(false, true, true),
			"latched live Watcher skips 64-block scan during Clear/Blood when Run Splits is on");
		check(!DungeonLividHighlight.shouldUseLatchedWatcher(false, true, false),
			"unlatched Watcher does not skip scan");
		check(!DungeonLividHighlight.shouldUseLatchedWatcher(false, false, true),
			"disabled Watcher tracking does not claim Watcher latch bypass");
		check(!DungeonLividHighlight.shouldUseLatchedWatcher(true, true, true),
			"Watcher-only bypass does not override Livid room handling");
	}

	private static void checkKeyPickupThrottleAndDirtyRules() {
		check(DungeonKeyPickupModule.FALLBACK_SCAN_INTERVAL_TICKS == 10,
			"Key Pickup fallback scan interval remains 10 ticks");
		for (int tick = 0; tick < 25; tick++) {
			boolean expected = tick % 10 == 0;
			check(DungeonKeyPickupModule.shouldRunFallbackScan(tick, false) == expected,
				"fallback scan runs only every 10 ticks when already active (tick=" + tick + ")");
			check(DungeonKeyPickupModule.shouldRunFallbackScan(tick, true),
				"entering active state always seeds/scans immediately (tick=" + tick + ")");
		}

		check(!DungeonKeyPickupModule.shouldRebuildRenderTargets(false, true, true),
			"disabled highlight/tracer never rebuilds target snapshot");
		check(!DungeonKeyPickupModule.shouldRebuildRenderTargets(false, true, false),
			"disabled highlight/tracer skips snapshot rebuild");
		check(!DungeonKeyPickupModule.shouldRebuildRenderTargets(true, false, true),
			"clean trackedKeyStands skips List.copyOf rebuild");
		check(DungeonKeyPickupModule.shouldRebuildRenderTargets(true, true, true),
			"dirty trackedKeyStands triggers snapshot rebuild");
		check(DungeonKeyPickupModule.shouldRebuildRenderTargets(true, false, false),
			"re-enabling render collection forces snapshot rebuild even without map edits");
	}

	private static void checkWitherBossLatchThrottle() {
		check(DungeonBossEspModule.WITHER_FALLBACK_INTERVAL_TICKS == 10,
			"Wither fallback scan interval remains 10 ticks");
		for (int tick = 0; tick < 25; tick++) {
			check(!DungeonBossEspModule.shouldRunWitherFallbackScan(true, tick),
				"live latched Wither skips ClientEntitySnapshot.nearby on tick " + tick);
			boolean expected = tick % 10 == 0;
			check(DungeonBossEspModule.shouldRunWitherFallbackScan(false, tick) == expected,
				"unlatched Wither fallback scan throttles to every 10 ticks (tick=" + tick + ")");
		}
	}

	private static void checkMimicRoomCacheAndRefresh() {
		check(DungeonMimicChestDetector.ORIENTATION_REFRESH_TICKS == 20L,
			"Mimic orientation refresh interval remains 20 ticks");
		check(DungeonMimicChestDetector.MAX_CACHED_ROOMS == 64,
			"Mimic room cache stays bounded at 64 entries");
		check(DungeonMimicChestDetector.shouldResolveOrientation(false, false, true, 1L),
			"missing cached room requires full orientation resolution");
		check(DungeonMimicChestDetector.shouldResolveOrientation(true, true, true, 1L),
			"changing room requires full orientation resolution");
		check(DungeonMimicChestDetector.shouldResolveOrientation(true, false, false, 1L),
			"changing resolved room name requires re-resolution");
		check(!DungeonMimicChestDetector.shouldResolveOrientation(true, false, true, 19L),
			"same room within 20 ticks skips full orientation resolution");
		check(DungeonMimicChestDetector.shouldResolveOrientation(true, false, true, 20L),
			"same room at tick 20 refreshes full orientation resolution");
		check(DungeonMimicChestDetector.shouldResolveOrientation(true, false, true, -1L),
			"negative tick delta forces safe re-resolution");

		var cache = new DungeonMimicChestDetector.RoomCache<BlockPos>();
		Object levelA = new Object();
		Object levelB = new Object();
		BlockPos chest1 = new BlockPos(10, 70, 10);
		BlockPos chest2 = new BlockPos(14, 70, 12);
		Set<BlockPos> liveChests = new HashSet<>(List.of(chest1, chest2));
		AtomicInteger fullResolutions = new AtomicInteger();

		// Tick 1: initial room resolution caches both chests.
		List<BlockPos> result = cache.resolve(levelA, "1,1", "Library", () -> {
			fullResolutions.incrementAndGet();
			return List.of(chest1, chest2);
		}, liveChests::contains);
		check(fullResolutions.get() == 1 && result.equals(List.of(chest1, chest2)),
			"initial room entry resolves full orientation once");

		// Ticks 2..20: normal ticks verify cached blocks without re-resolving orientation.
		for (int t = 2; t <= 20; t++) {
			if (t == 5) liveChests.remove(chest1);
			List<BlockPos> cachedResult = cache.resolve(levelA, "1,1", "Library", () -> {
				fullResolutions.incrementAndGet();
				return List.of(chest1, chest2);
			}, liveChests::contains);
			check(fullResolutions.get() == 1, "normal tick " + t + " skips orientation re-resolution");
			List<BlockPos> expected = t < 5 ? List.of(chest1, chest2) : List.of(chest2);
			check(cachedResult.equals(expected),
				"normal tick " + t + " verifies live trapped chests against cache");
		}

		// Tick 21 (20 ticks after tick 1): triggers full re-resolution.
		List<BlockPos> refreshed = cache.resolve(levelA, "1,1", "Library", () -> {
			fullResolutions.incrementAndGet();
			return List.of(chest2);
		}, liveChests::contains);
		check(fullResolutions.get() == 2 && refreshed.equals(List.of(chest2)),
			"20th tick after resolution re-resolves full room orientation");

		// Room change triggers immediate orientation resolution.
		BlockPos room2Chest = new BlockPos(42, 70, 12);
		liveChests.add(room2Chest);
		List<BlockPos> nextRoom = cache.resolve(levelA, "2,1", "Crypt", () -> {
			fullResolutions.incrementAndGet();
			return List.of(room2Chest);
		}, liveChests::contains);
		check(fullResolutions.get() == 3 && nextRoom.equals(List.of(room2Chest)),
			"entering a new room cell key resolves orientation immediately");

		// Level change clears previous world's cached rooms even for the same roomCellKey.
		List<BlockPos> levelBResult = cache.resolve(levelB, "2,1", "Crypt", () -> {
			fullResolutions.incrementAndGet();
			return List.of();
		}, liveChests::contains);
		check(fullResolutions.get() == 4 && levelBResult.isEmpty() && cache.currentLevel() == levelB && cache.size() == 1,
			"switching ClientLevel clears old room cache entries");

		// Bounded capacity check: inserting more than MAX_CACHED_ROOMS evicts oldest.
		for (int i = 0; i < DungeonMimicChestDetector.MAX_CACHED_ROOMS + 10; i++) {
			cache.resolve(levelB, "cell-" + i, "Room-" + i, () -> List.of(chest2), liveChests::contains);
		}
		check(cache.size() == DungeonMimicChestDetector.MAX_CACHED_ROOMS,
			"Mimic room cache stays bounded at MAX_CACHED_ROOMS");
		cache.clear();
		check(cache.size() == 0 && cache.currentLevel() == null,
			"clear() empties Mimic room cache and drops level reference");
	}

	private static void checkTerminalBossGateSweepAndStandClassification() {
		check(!TerminalEspModule.isBossSweepPhase(false, true, false),
			"outside dungeon never sweeps terminal ArmorStands");
		check(!TerminalEspModule.isBossSweepPhase(true, false, false),
			"non-F7 floors never sweep terminal ArmorStands");
		check(!TerminalEspModule.isBossSweepPhase(true, true, true),
			"Clear/Blood phase (mobEspPhase=true) never sweeps terminal ArmorStands");
		check(TerminalEspModule.isBossSweepPhase(true, true, false),
			"F7 boss phase (mobEspPhase=false) enables terminal ArmorStand sweeps");

		check(TerminalEspModule.DISCOVERY_SWEEP_INTERVAL_TICKS == 5,
			"Terminal ESP discovery sweep interval remains 5 ticks");
		for (int tick = 0; tick < 15; tick++) {
			check(!TerminalEspModule.shouldRunDiscoverySweep(false, tick),
				"outside boss phase discovery sweep stays disabled on tick " + tick);
			boolean expected = tick % 5 == 0;
			check(TerminalEspModule.shouldRunDiscoverySweep(true, tick) == expected,
				"boss-phase discovery sweep runs every 5 ticks (tick=" + tick + ")");
		}

		check(TerminalEspModule.classifyLatchedStand(false, false, true, "Inactive Terminal", true)
				== TerminalEspModule.LatchedStandAction.DROP_UNLOADED,
			"missing stand drops latch without retiring terminal");
		check(TerminalEspModule.classifyLatchedStand(true, true, true, "Inactive Terminal", true)
				== TerminalEspModule.LatchedStandAction.DROP_UNLOADED,
			"removed stand drops latch without retiring terminal");
		check(TerminalEspModule.classifyLatchedStand(true, false, false, "Inactive Terminal", true)
				== TerminalEspModule.LatchedStandAction.RETIRE_RENAMED,
			"non-ArmorStand entity at latched id retires/clears latch");
		check(TerminalEspModule.classifyLatchedStand(true, false, true, "Inactive Terminal", true)
				== TerminalEspModule.LatchedStandAction.KEEP_ACTIVE,
			"still-inactive terminal stand stays latched in O(latched)");
		check(TerminalEspModule.classifyLatchedStand(true, false, true, "Terminal Active", true)
				== TerminalEspModule.LatchedStandAction.RETIRE_ACTIVE,
			"renamed Terminal Active stand retires terminal immediately in O(latched)");
		check(TerminalEspModule.classifyLatchedStand(true, false, true, "Terminal Active", false)
				== TerminalEspModule.LatchedStandAction.RETIRE_RENAMED,
			"Terminal Active before phaseThree retires via renamed path");
		check(TerminalEspModule.classifyLatchedStand(true, false, true, null, true)
				== TerminalEspModule.LatchedStandAction.RETIRE_RENAMED,
			"cleared custom name retires latched stand");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("DungeonLatchCleanupChecks: " + message);
	}
}
