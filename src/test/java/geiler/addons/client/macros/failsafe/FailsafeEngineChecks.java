package geiler.addons.client.macros.failsafe;

import java.util.List;

/**
 * Offline checks for the shared Failsafe Engine: micro-rotation ignore, transient snap-back rotation and
 * hotbar-slot revert warnings vs sustained hard stops, menu open, unexpected teleport, and sustained watcher stares.
 */
public final class FailsafeEngineChecks {
	private FailsafeEngineChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkMicroRotationsIgnored();
		checkTransientRotationSnapBackWarns();
		checkSustainedRotationStops();
		checkTransientSlotSwapWarns();
		checkSustainedSlotSwapStops();
		checkScreenAndTeleportStops();
		checkWatcherStaringVsGlance();
		checkDisabledMasterSuppressesAll();
	}

	private static FailsafeConfig defaultConfig() {
		FailsafeConfig cfg = new FailsafeConfig();
		cfg.enabled = true;
		cfg.rotationCheck = true;
		cfg.ignoreRotationDegrees = 3.5;
		cfg.rotationRevertToleranceDegrees = 4.0;
		cfg.snapBackGraceMillis = 250L;
		cfg.warnOnTransientRotation = true;
		cfg.slotSwapCheck = true;
		cfg.warnOnTransientSlotSwap = true;
		cfg.stopOnScreenOpen = true;
		cfg.unexpectedTeleportCheck = true;
		cfg.unexpectedTeleportBlocks = 3.0;
		cfg.watcherAlert = true;
		cfg.watcherRadius = 28.0;
		cfg.watcherConeDegrees = 18.0;
		cfg.watcherSeconds = 4.0;
		cfg.watcherCooldownSeconds = 12.0;
		return cfg;
	}

	private static void checkMicroRotationsIgnored() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// 0.1 deg, 2 deg, 3 deg must be completely ignored (neither warn nor pending stop).
		require(tracker.onServerRotation(1000L, 45.0f, 10.0f, 45.1f, 10.0f, false, cfg) == null, "0.1 deg ignored");
		require(!tracker.isPendingHold(), "0.1 deg does not arm grace window");

		require(tracker.onServerRotation(1100L, 45.0f, 10.0f, 47.0f, 10.0f, false, cfg) == null, "2.0 deg ignored");
		require(!tracker.isPendingHold(), "2.0 deg does not arm grace window");

		require(tracker.onServerRotation(1200L, 179.0f, 0.0f, -178.5f, 1.0f, false, cfg) == null, "2.7 deg across wrap ignored");
		require(!tracker.isPendingHold(), "wrapped 2.7 deg does not arm grace window");

		require(tracker.tickPending(2000L, -178.5f, 1.0f, 0, cfg) == null, "no delayed event after micro rotations");
	}

	private static void checkTransientRotationSnapBackWarns() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// 180-degree flip enters grace window, holds clicks, does not immediately stop.
		FailsafeEvent first = tracker.onServerRotation(1000L, 20.0f, 5.0f, -160.0f, 5.0f, false, cfg);
		require(first == null && tracker.isPendingHold(), "180 deg flip arms pending grace check");

		// Server flips right back within 100ms -> WARN, not STOP, and clears pending hold.
		FailsafeEvent reverted = tracker.onServerRotation(1100L, -160.0f, 5.0f, 21.0f, 5.5f, false, cfg);
		require(reverted != null && reverted.getVerdict() == FailsafeVerdict.WARN
			&& "transient_rotation".equals(reverted.getKind()), "instant revert produces WARN");
		require(!tracker.isPendingHold(), "revert clears pending hold");
		require(tracker.tickPending(1500L, 21.0f, 5.5f, 0, cfg) == null, "nothing fires after revert");

		// Same check for 90-degree flip reverted via tick observation.
		require(tracker.onServerRotation(2000L, 0.0f, 0.0f, 90.0f, 0.0f, false, cfg) == null, "90 deg arms grace");
		FailsafeEvent tickRevert = tracker.tickPending(2080L, 1.5f, -0.5f, 0, cfg);
		require(tickRevert != null && tickRevert.getVerdict() == FailsafeVerdict.WARN, "tick revert also warns");
	}

	private static void checkSustainedRotationStops() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		require(tracker.onServerRotation(1000L, 10.0f, 0.0f, 100.0f, 0.0f, false, cfg) == null, "90 deg starts grace");
		require(tracker.tickPending(1150L, 100.0f, 0.0f, 0, cfg) == null, "still waiting inside grace window");

		FailsafeEvent expired = tracker.tickPending(1260L, 100.0f, 0.0f, 0, cfg);
		require(expired != null && expired.getVerdict() == FailsafeVerdict.STOP
			&& "server_rotation".equals(expired.getKind()), "unreverted rotation past grace window stops");
		require(!tracker.isPendingHold(), "pending cleared after stop");

		// Expected rotation (during warp/lobby hop) is ignored.
		require(tracker.onServerRotation(2000L, 10.0f, 0.0f, -170.0f, 20.0f, true, cfg) == null, "expected rotation ignored");
		require(!tracker.isPendingHold(), "expected rotation does not arm grace");
	}

	private static void checkTransientSlotSwapWarns() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// Slot 0 (hotbar 1) -> Slot 7 (hotbar 8) -> Slot 0 instantly: WARN only.
		require(tracker.onServerSlotSwap(1000L, 0, 7, false, cfg) == null && tracker.isPendingHold(),
			"unexpected server slot swap arms grace window");
		FailsafeEvent back = tracker.onServerSlotSwap(1090L, 7, 0, false, cfg);
		require(back != null && back.getVerdict() == FailsafeVerdict.WARN
			&& "transient_slot_swap".equals(back.getKind()), "instant swap back warns and continues");
		require(!tracker.isPendingHold(), "swap back clears pending hold");
	}

	private static void checkSustainedSlotSwapStops() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		require(tracker.onServerSlotSwap(1000L, 0, 7, false, cfg) == null, "slot swap arms grace");
		require(tracker.tickPending(1100L, 0.0f, 0.0f, 7, cfg) == null, "still within grace");
		FailsafeEvent stopped = tracker.tickPending(1260L, 0.0f, 0.0f, 7, cfg);
		require(stopped != null && stopped.getVerdict() == FailsafeVerdict.STOP
			&& "server_slot_swap".equals(stopped.getKind()), "sustained unexpected slot swap stops");

		// Expected slot swap does nothing.
		require(tracker.onServerSlotSwap(2000L, 0, 2, true, cfg) == null && !tracker.isPendingHold(),
			"expected slot swap ignored");
	}

	private static void checkScreenAndTeleportStops() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		FailsafeEvent menu = tracker.onScreenOpen("ContainerScreen", cfg);
		require(menu != null && menu.getVerdict() == FailsafeVerdict.STOP
			&& "screen_open".equals(menu.getKind()), "opening a menu stops immediately");
		require(tracker.onScreenOpen(null, cfg) == null, "null screen does nothing");

		require(tracker.onServerTeleport(1000L, 1.5, false, cfg) == null, "small lagback under threshold ignored");
		require(tracker.onServerTeleport(1100L, 45.0, true, cfg) == null, "expected etherwarp/AOTV ignored");
		FailsafeEvent tp = tracker.onServerTeleport(1200L, 12.0, false, cfg);
		require(tp != null && tp.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_teleport".equals(tp.getKind()), "unexpected large server teleport stops");
	}

	private static void checkWatcherStaringVsGlance() {
		FailsafeConfig cfg = defaultConfig();
		WatcherTracker watcher = new WatcherTracker();

		// Brief glance (2s) then looks away -> must NOT alert.
		WatcherSample glance = new WatcherSample("p1", "ObserverA", 14.0, 6.0, true);
		require(watcher.sample(1000L, List.of(glance), cfg) == null, "glance start does not alert");
		require(watcher.sample(3000L, List.of(glance), cfg) == null, "2s glance still below 4s");
		WatcherSample lookedAway = new WatcherSample("p1", "ObserverA", 14.0, 45.0, true);
		require(watcher.sample(3500L, List.of(lookedAway), cfg) == null, "looking away resets stare timer");

		// Sustained stare for 4.1s -> WARN alert (not STOP!).
		require(watcher.sample(4000L, List.of(glance), cfg) == null, "fresh stare starts at 4000ms");
		require(watcher.sample(7500L, List.of(glance), cfg) == null, "3.5s stare still below 4s");
		FailsafeEvent alert = watcher.sample(8100L, List.of(glance), cfg);
		require(alert != null && alert.getVerdict() == FailsafeVerdict.WARN
			&& "player_watching".equals(alert.getKind()), "sustained stare triggers WARN alert");

		// Cooldown prevents spamming every tick.
		require(watcher.sample(9000L, List.of(glance), cfg) == null, "alert respects cooldown");
		// After 12s cooldown, alerts again if still staring.
		FailsafeEvent repeat = watcher.sample(20200L, List.of(glance), cfg);
		require(repeat != null && repeat.getVerdict() == FailsafeVerdict.WARN, "alerts again after cooldown");

		// Out of radius or without LOS never alerts.
		WatcherSample far = new WatcherSample("p2", "FarPlayer", 40.0, 2.0, true);
		WatcherSample blocked = new WatcherSample("p3", "BehindWall", 10.0, 2.0, false);
		require(watcher.sample(21000L, List.of(far, blocked), cfg) == null, "far or occluded players do not start stare");
		require(watcher.sample(30000L, List.of(far, blocked), cfg) == null, "far or occluded players never alert");
	}

	private static void checkDisabledMasterSuppressesAll() {
		FailsafeConfig cfg = defaultConfig();
		cfg.enabled = false;
		FailsafeTracker tracker = new FailsafeTracker();
		WatcherTracker watcher = new WatcherTracker();
		require(tracker.onServerRotation(1000L, 0.0f, 0.0f, 180.0f, 0.0f, false, cfg) == null, "disabled ignores rotation");
		require(tracker.onServerSlotSwap(1000L, 0, 8, false, cfg) == null, "disabled ignores slot swap");
		require(tracker.onScreenOpen("ChestScreen", cfg) == null, "disabled ignores screen");
		require(tracker.onServerTeleport(1000L, 50.0, false, cfg) == null, "disabled ignores teleport");
		require(watcher.sample(1000L, List.of(new WatcherSample("p1", "Bob", 5.0, 1.0, true)), cfg) == null, "disabled ignores watcher");
		require(watcher.sample(10000L, List.of(new WatcherSample("p1", "Bob", 5.0, 1.0, true)), cfg) == null, "disabled never alerts watcher");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
