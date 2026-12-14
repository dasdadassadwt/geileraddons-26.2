package geiler.addons.client.slayer;

import java.util.List;
import java.util.Set;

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
		require(SlayerPairingRules.pick(100, 120, List.of(near, far)) == 120,
			"a weak pairing sticks while its body is still a candidate");
		require(SlayerPairingRules.pick(100, 50, List.of(near, boss)) == 99,
			"a weak pairing gives way to the mob spawned just before the stand");
		require(SlayerPairingRules.pick(100, 99, List.of(near, far)) == 99,
			"a stand never leaves the mob spawned just before it for a bystander");
		require(SlayerPairingRules.pick(100, 99, List.of()) == 99, "nor when that mob is out of reach or dead");
		require(SlayerPairingRules.pick(100, 77, List.of(near, far)) == 50, "a gone body is released and re-paired");
		require(SlayerPairingRules.pick(100, -1, List.of(new SlayerPairingRules.Candidate(96, 3.0), near)) == 50,
			"an id more than three below the stand is not adjacent");
		require(SlayerPairingRules.pick(100, -1, List.of(new SlayerPairingRules.Candidate(97, 3.0),
			new SlayerPairingRules.Candidate(99, 3.0))) == 99, "the closest id below wins among adjacent ones");
		require(SlayerPairingRules.pick(100, -1, List.of(near, new SlayerPairingRules.Candidate(60, 3.0, 5.0))) == 60,
			"among mobs not spawned just before the stand the bigger hitbox wins");
		require(SlayerPairingRules.hidesNameTag(101, id -> id == 100, Set.of()), "a hidden mob takes its name tag with it");
		require(!SlayerPairingRules.hidesNameTag(101, id -> id == 100, Set.of(100)), "a visible mob keeps its name tag");
		require(SlayerPairingRules.hidesNameTag(103, id -> id == 100, Set.of()), "the third stand above a mob is still its own");
		require(!SlayerPairingRules.hidesNameTag(104, id -> id == 100, Set.of()), "a stand further up belongs to no mob");
		require(SlayerPairingRules.hidesNameTag(102, id -> id == 100 || id == 101, Set.of(100)),
			"the nearest mob below a stand owns it");
		require(SlayerPairingRules.keepsDrawn(true, false), "a Guardian draws its beam, so it is never hidden");
		require(SlayerPairingRules.keepsDrawn(false, true), "an invisible mob only draws its effects, so it is never hidden");
		require(!SlayerPairingRules.keepsDrawn(false, false), "an ordinary visible mob can be hidden");
		System.out.println("Slayer pairing checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
