package geiler.addons.client.gui;

/** Offline checks for which player-menu slots the theme's hide toggles remove. */
public final class InventoryThemeChecks {
	private InventoryThemeChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		for (int index = 0; index <= 4; index++) {
			require(InventoryTheme.hiddenSlotIndex(index, false, true), "crafting slot " + index + " hides with the grid");
			require(!InventoryTheme.hiddenSlotIndex(index, true, false), "crafting slot " + index + " stays with only offhand hidden");
		}
		require(InventoryTheme.hiddenSlotIndex(45, true, false), "the offhand hides with its toggle");
		require(!InventoryTheme.hiddenSlotIndex(45, false, true), "the offhand stays with only the grid hidden");
		require(!InventoryTheme.hiddenSlotIndex(5, true, true), "armor slots never hide");
		require(!InventoryTheme.hiddenSlotIndex(36, true, true), "hotbar slots never hide");
		System.out.println("Inventory theme checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
