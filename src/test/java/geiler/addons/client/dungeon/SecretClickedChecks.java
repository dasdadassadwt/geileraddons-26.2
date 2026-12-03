package geiler.addons.client.dungeon;

/** Offline checks for Secret Clicked (Odin port): which blocks, skulls, items and bat sounds count, and the gates. */
public final class SecretClickedChecks {
	private SecretClickedChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkBlocksAndSkulls();
		checkItemsAndBats();
		checkGates();
	}

	private static void checkBlocksAndSkulls() {
		require(SecretClickedRules.isSecretBlockId("chest") && SecretClickedRules.isSecretBlockId("trapped_chest")
			&& SecretClickedRules.isSecretBlockId("lever"), "chests, trapped chests and levers are secrets");
		require(!SecretClickedRules.isSecretBlockId("stone_button") && !SecretClickedRules.isSecretBlockId(null),
			"other blocks are not");
		require(SecretClickedRules.isSecretSkullId("2865274b-3097-394e-8149-ec629c72d850")
			&& SecretClickedRules.isSecretSkullId("e0f3e929-869e-3dca-9504-54c666ee6f23")
			&& SecretClickedRules.isSecretSkullId("FED95410-ABA1-39DF-9B95-1D4F361EB66E"),
			"both wither essence ids and the redstone key count, in any case");
		require(!SecretClickedRules.isSecretSkullId("00000000-0000-0000-0000-000000000000")
			&& !SecretClickedRules.isSecretSkullId(null), "decorative heads do not count");
		require(SecretClickedRules.skullInReach(23.0) && !SecretClickedRules.skullInReach(23.01), "skull reach is 23 squared");
	}

	private static void checkItemsAndBats() {
		require(SecretClickedRules.isDungeonItemDrop("Spirit Leap") && SecretClickedRules.isDungeonItemDrop("2x decoy")
			&& SecretClickedRules.isDungeonItemDrop("Healing VIII Splash Potion"), "secret items match by contains, any case");
		require(!SecretClickedRules.isDungeonItemDrop("Bonzo's Staff") && !SecretClickedRules.isDungeonItemDrop(null),
			"other items do not");
		require(SecretClickedRules.isBatSecretSound("minecraft:entity.bat.death", 0.1f)
			&& SecretClickedRules.isBatSecretSound("minecraft:entity.bat.hurt", 0.1f), "secret bat sounds count");
		require(!SecretClickedRules.isBatSecretSound("minecraft:entity.bat.death", 1.0f)
			&& !SecretClickedRules.isBatSecretSound("minecraft:entity.zombie.death", 0.1f), "other volumes and sounds do not");
	}

	private static void checkGates() {
		require(SecretClickedRules.chimeAllowed(true, false, false, 1_000L, 989L), "chime after more than 10 ms");
		require(!SecretClickedRules.chimeAllowed(true, false, false, 1_000L, 990L), "no double chime within 10 ms");
		require(!SecretClickedRules.chimeAllowed(true, true, false, 5_000L, 0L)
			&& SecretClickedRules.chimeAllowed(true, true, true, 5_000L, 0L), "boss chime needs Chime In Boss");
		require(SecretClickedRules.boxAllowed(true, false, false, false), "box in clear");
		require(!SecretClickedRules.boxAllowed(true, false, false, true), "no second box on the same block");
		require(!SecretClickedRules.boxAllowed(true, true, false, false)
			&& SecretClickedRules.boxAllowed(true, true, true, false), "boss box needs Box In Boss");
		require(!SecretClickedRules.boxAllowed(false, false, false, false), "boxes off draws nothing");
		// Q-06: both Click Confirmation settings are wired.
		require(SecretClickedRules.blockInteractCounts(false, false) && !SecretClickedRules.blockInteractCounts(true, false)
			&& SecretClickedRules.blockInteractCounts(true, true), "boss secret blocks count only with Track Secret Blocks in Boss");
		require(SecretClickedRules.repeatInWindow(1_500L, 1_000L, 1_000L) && !SecretClickedRules.repeatInWindow(2_000L, 1_000L, 1_000L)
			&& !SecretClickedRules.repeatInWindow(5L, Long.MIN_VALUE, 1_000L), "the same secret inside the Confirmation Window counts once");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
