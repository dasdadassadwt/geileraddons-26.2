package geiler.addons.client.farming;

import geiler.addons.client.farming.HeldTools.Group;

/** The one held-tool classifier: category line, SkyBlock id and (on request) display name, and the HUD filter on top. */
public final class HeldToolsChecks {
	private HeldToolsChecks() { }

	public static void run() {
		check(HeldTools.group("SKYMART_VACUUM", null, null) == Group.VACUUM, "a vacuum id");
		check(HeldTools.group(null, "§6§lLEGENDARY VACUUM", null) == Group.VACUUM, "the category line names the vacuum");
		check(HeldTools.group(null, "§5§lEPIC LASSO", null) == Group.LASSO, "the category line names the lasso");
		check(HeldTools.group("THEORETICAL_HOE_WHEAT_3", "§5§lEPIC HOE", null) == Group.FARMING_TOOL, "a hoe");
		check(HeldTools.group("COCO_CHOPPER") == Group.FARMING_TOOL && HeldTools.group("CACTUS_KNIFE") == Group.FARMING_TOOL
			&& HeldTools.group("FUNGI_CUTTER") == Group.FARMING_TOOL && HeldTools.group("PUMPKIN_DICER_2") == Group.FARMING_TOOL
			&& HeldTools.group("SQUEAKY_MOUSEMAT") == Group.FARMING_TOOL, "dicers, choppers, knives, cutters and the mousemat");
		check(HeldTools.group("DIAMOND_SWORD") == Group.OTHER && HeldTools.group("SHOE_OF_LUCK") == Group.OTHER
			&& HeldTools.group(null) == Group.OTHER, "a sword, a word merely containing HOE and no item are no tools");
		check(HeldTools.isFarmingTool("THEORETICAL_HOE_WHEAT_3") && HeldTools.isFarmingTool("SKYMART_VACUUM")
			&& !HeldTools.isFarmingTool("DIAMOND_SWORD") && !HeldTools.isFarmingTool(null), "the id-only check counts a vacuum as a farming tool");

		check(HeldTools.group(null, null, "Euclid's Wheat Hoe") == Group.FARMING_TOOL, "a hoe by name");
		check(HeldTools.group(null, null, "Pest Vacuum") == Group.VACUUM && HeldTools.group(null, null, "§aPest Lasso") == Group.LASSO, "a vacuum and a lasso by name");
		check(HeldTools.group(null, null, "Empty") == Group.OTHER && HeldTools.group(null, null, "") == Group.OTHER, "other names are no tools");
		check(HeldTools.group("SKYMART_VACUUM", null, "Pest Lasso") == Group.VACUUM, "the id wins over the name");

		Group hoe = Group.FARMING_TOOL;
		Group vacuum = Group.VACUUM;
		Group lasso = Group.LASSO;
		check(HeldTools.shouldShow(true, true, false, false, hoe, Group.OTHER), "farming tool filter");
		check(HeldTools.shouldShow(true, false, true, false, vacuum, Group.OTHER), "vacuum filter");
		check(!HeldTools.shouldShow(true, true, false, false, lasso, Group.OTHER), "unselected tool group is hidden");
		check(HeldTools.shouldShow(true, false, false, true, Group.OTHER, lasso), "the off hand counts too");
		check(HeldTools.shouldShow(false, false, false, false, Group.OTHER, Group.OTHER), "disabled filter leaves HUD visible");
		check(HeldTools.isPestTool(vacuum) && HeldTools.isPestTool(lasso) && !HeldTools.isPestTool(hoe), "pest tools are the vacuum and the lasso");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
