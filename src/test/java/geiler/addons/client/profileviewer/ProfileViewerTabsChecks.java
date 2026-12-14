package geiler.addons.client.profileviewer;

import geiler.addons.client.module.impl.ProfileViewerModule;
import java.util.List;

/** The saved Profile Viewer tab order ignores stale ids, appends new tabs and never leaves the bar empty. */
public final class ProfileViewerTabsChecks {
	private ProfileViewerTabsChecks() { }

	public static void run() {
		List<String> all = List.of("A", "B", "C", "D");
		check(ProfileViewerTabs.ordered("", all).equals(all), "an empty saved order keeps the default order");
		check(ProfileViewerTabs.ordered("C, A, GONE, C", all).equals(List.of("C", "A", "B", "D")),
			"unknown and repeated ids are ignored and unlisted tabs are appended");
		check(ProfileViewerTabs.shown(all, id -> !id.equals("B")).equals(List.of("A", "C", "D")), "switched-off tabs are hidden");
		check(ProfileViewerTabs.shown(all, id -> false).equals(all), "every tab off still shows all tabs");
		check(ProfileViewerTabs.moved(all, "C", -1, id -> true).equals(List.of("A", "C", "B", "D")), "a tab moves left");
		check(ProfileViewerTabs.moved(all, "A", -1, id -> true).equals(all), "the first tab cannot move left");
		check(ProfileViewerTabs.moved(all, "C", -1, id -> !id.equals("B")).equals(List.of("C", "B", "A", "D")),
			"a move skips hidden tabs");
		ProfileViewerModule module = ProfileViewerModule.INSTANCE;
		List<String> pages = List.of("BASIC", "DUNGEONS", "INVENTORIES", "WARDROBE", "COLLECTIONS", "PETS", "MINING",
			"FORAGING", "HUNTING", "FARMING", "FISHING", "CRIMSON", "RIFT", "EXTRA", "BESTIARY", "MINIONS",
			"ACCESSORIES", "MUSEUM", "MISC");
		check(module.tabsShown(pages).equals(pages) && "BASIC".equals(module.startTab(pages)),
			"by default every tab shows in the original order and Basic Info opens first");
		check(module.booleanSettings().stream().filter(s -> s.name().startsWith("Tab ")).count() == pages.size(),
			"every viewer tab has a switch");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
