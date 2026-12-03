package geiler.addons.client.utility;

import geiler.addons.client.inventory.PlayerInventoryControlsData;
import geiler.addons.client.tiki.TikiPlanTracker;
import geiler.addons.client.tiki.TikiSolver;

import java.util.List;
import java.util.Set;

/** Audit 2026-12-01 deferred-items sweep: behavior checks for what the sweep merged, normalized or counted differently. */
public final class AuditSweepChecks {
	private AuditSweepChecks() {
	}

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		checkPlanTrackerCountsOnlyCommittedPlans();
		checkInventoryControlsValueTypesNormalize();
		checkPurpleNoticePrefix();
	}

	/** An already solved or unsolvable read commits no plan, so the diagnostics counter must not climb every tick. */
	private static void checkPlanTrackerCountsOnlyCommittedPlans() {
		TikiPlanTracker tracker = new TikiPlanTracker();
		int[] solved = {0, 0, 0};
		for (int read = 0; read < 4; read++) tracker.update(solved, TikiSolver.Rule.OBSERVED);
		require(tracker.getSolves() == 0, "reading an already solved tiki does not count as a solve");
		tracker.update(new int[] {10, 2, 0}, TikiSolver.Rule.OBSERVED);
		require(tracker.getSolves() == 1, "the first plan that needs clicks is counted once");
	}

	/** The private-constructor value types still normalize through their factories and compare by value. */
	private static void checkInventoryControlsValueTypesNormalize() {
		PlayerInventoryControlsData.Binding unbound = PlayerInventoryControlsData.Binding.of(null, 3);
		require(unbound.equals(PlayerInventoryControlsData.Binding.UNBOUND) && unbound.modifiers() == 0,
			"a null key becomes the unbound binding and drops its modifiers");
		require(PlayerInventoryControlsData.SlotLink.of(18, 1).equals(PlayerInventoryControlsData.SlotLink.of(18, 1, 0, 0)),
			"the short SlotLink factory equals the full one with zero priorities");
		PlayerInventoryControlsData data = PlayerInventoryControlsData.of(Set.of(-1, 3, 41), List.of());
		require(data.lockedSlots().equals(Set.of(3)) && data.hotbarBindings().size() == PlayerInventoryControlsData.HOTBAR_SLOT_COUNT
				&& data.selectedProfile().equals("Default"),
			"locked slots, hotbar bindings and the selected profile are normalized by the factory");
		require(data.equals(PlayerInventoryControlsData.of(Set.of(3), List.of())), "equal inputs give equal data");
	}

	private static void checkPurpleNoticePrefix() {
		require(ChatNotice.purplePrefixed("x").equals("\u00a7d[GeilerAddons] \u00a7rx"),
			"the F7 helper prefix keeps its purple look");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("AuditSweepChecks: " + message);
	}
}
