package geiler.addons.client.hunting;

/** Offline checks for the menu side panel's scroll window and row slots. */
public final class MenuSidePanelChecks {
	private MenuSidePanelChecks() { }

	public static void run() {
		var end = MenuSidePanel.window(30, 10, 99);
		check(end.getOffset() == 21 && end.getCount() == 9 && end.getMaxScroll() == 21, "a long list scrolls with one slot kept for the scroll note and clamps the offset");
		var few = MenuSidePanel.window(5, 10, 3);
		check(few.getOffset() == 0 && few.getCount() == 5 && few.getMaxScroll() == 0, "a short list shows everything and cannot scroll");
		var exact = MenuSidePanel.window(10, 10, 0);
		check(exact.getCount() == 10 && exact.getMaxScroll() == 0, "a list that exactly fits does not scroll");
		check(MenuSidePanel.window(11, 1, 5).getCount() == 1, "one slot still shows one row");
		var none = MenuSidePanel.window(0, 10, 0);
		check(none.getCount() == 0 && none.getOffset() == 0, "an empty page shows no rows and no negative count");
		var shrunk = MenuSidePanel.window(3, 10, 21);
		check(shrunk.getOffset() == 0 && shrunk.getCount() == 3, "a scroll offset kept from a longer page clamps to a shorter one");
		check(MenuSidePanel.slots(100, 120, 17) == 1, "a screen too short for the fixed parts still gets one slot");
		check(MenuSidePanel.slots(200, 20, 17) == 10, "slots are the free height divided by the row height");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("MenuSidePanelChecks: " + message);
	}
}
