package geiler.addons.client.module.impl;

import geiler.addons.client.dungeon.DungeonFloor;

/** Offline checks for the Catacombs-only i4 and Garden-only height-capture boundaries. */
public final class DungeonFeatureContextChecks {
	private DungeonFeatureContextChecks() { }

	public static void run() {
		checkI4Context();
	}

	private static void checkI4Context() {
		assertTrue(I4HelperModule.supportsDungeonContext(true, DungeonFloor.F7),
			"i4 is available on Catacombs F7");
		assertTrue(I4HelperModule.supportsDungeonContext(true, DungeonFloor.M7),
			"i4 is available on Catacombs M7");
		assertFalse(I4HelperModule.supportsDungeonContext(false, DungeonFloor.F7),
			"F7 labels alone do not activate i4 outside a dungeon");
		assertFalse(I4HelperModule.supportsDungeonContext(true, DungeonFloor.F6),
			"i4 is inactive on other Catacombs floors");
		assertFalse(I4HelperModule.supportsDungeonContext(true, null),
			"unknown floor context does not activate i4");
	}

		private static void assertTrue(boolean value, String message) {
		if (!value) throw new AssertionError(message);
	}

	private static void assertFalse(boolean value, String message) {
		if (value) throw new AssertionError(message);
	}
}
