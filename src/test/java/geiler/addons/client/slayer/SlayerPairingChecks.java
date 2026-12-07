package geiler.addons.client.slayer;

import java.util.List;

/** Offline checks for the label-to-body pairing every Slayer module shares (boss box, attunement, damage indicator). */
public final class SlayerPairingChecks {
	private SlayerPairingChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		var near = new SlayerPairingRules.Candidate(50, 0.5);
		var boss = new SlayerPairingRules.Candidate(99, 2.0);
		var far = new SlayerPairingRules.Candidate(120, 6.0);
		require(SlayerPairingRules.pick(100, -1, List.of()) == -1, "no candidate pairs nothing");
		require(SlayerPairingRules.pick(100, -1, List.of(near, far)) == 50, "without an id match the nearest wins");
		require(SlayerPairingRules.pick(100, -1, List.of(near, boss, far)) == 99,
			"the mob spawned just before its name stand wins over a nearer mob");
		require(SlayerPairingRules.pick(100, 120, List.of(near, boss, far)) == 120,
			"a pairing from the last scan sticks while its body is still a candidate");
		require(SlayerPairingRules.pick(100, 77, List.of(near, far)) == 50, "a gone body is released and re-paired");
		require(SlayerPairingRules.pick(100, -1, List.of(new SlayerPairingRules.Candidate(96, 3.0), near)) == 50,
			"an id more than three below the stand is not adjacent");
		require(SlayerPairingRules.pick(100, -1, List.of(new SlayerPairingRules.Candidate(97, 3.0),
			new SlayerPairingRules.Candidate(99, 3.0))) == 99, "the closest id below wins among adjacent ones");
		System.out.println("Slayer pairing checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
