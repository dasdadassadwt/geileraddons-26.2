package geiler.addons.client.farming;

import geiler.addons.client.farming.CropMilestones.Crop;
import java.util.List;
import java.util.Map;

/** Offline checks for the Crop Milestones math and the Composter empty-time estimate. */
public final class GardenDisplaysChecks {
	private GardenDisplaysChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		checkMilestones();
		checkComposter();
		System.out.println("Garden displays checks passed");
	}

	private static void checkMilestones() {
		require(CropMilestones.maxTier() == 46, "46 tiers");
		require(CropMilestones.maxedAmount(Crop.WHEAT) == 20_218_410L, "wheat maxed amount from the repo table");
		require(CropMilestones.tierFromCount(Crop.WHEAT, 0) == 0 && CropMilestones.tierFromCount(Crop.WHEAT, 31) == 1
			&& CropMilestones.tierFromCount(Crop.WHEAT, 81) == 2, "tiers from counts (30, 50 first)");
		require(CropMilestones.tierFromCount(Crop.WHEAT, 20_218_410L + 800_000L * 3) == 49, "overflow tiers repeat the last size");
		require(CropMilestones.totalForTier(Crop.WHEAT, 2) == 80 && CropMilestones.tierAmount(Crop.WHEAT, 2) == 50, "tier totals");

		var p = CropMilestones.progress(Crop.WHEAT, 55, false, false);
		require(p.getTier() == 1 && p.getNextTier() == 2 && p.getHave() == 25 && p.getNeed() == 50 && !p.getMaxed(), "progress into the next tier");
		var toMax = CropMilestones.progress(Crop.WHEAT, 55, true, false);
		require(toMax.getNextTier() == 46 && toMax.getHave() == 55 && toMax.getNeed() == 20_218_410L, "Maxed Milestone counts to 46");
		require(CropMilestones.progress(Crop.WHEAT, 30_000_000L, false, false).getMaxed(), "maxed without overflow");
		require(!CropMilestones.progress(Crop.WHEAT, 30_000_000L, false, true).getMaxed(), "overflow keeps counting");

		var entry = CropMilestones.menuEntry(List.of("§7Harvest §fCocoa Beans §7on your Garden to", "§7Total: §a36,967,397"));
		require(entry != null && entry.getFirst() == Crop.COCOA_BEANS && entry.getSecond() == 36_967_397L, "Crop Milestones menu item");
		require(CropMilestones.menuEntry(List.of("§7Total: §a5")) == null, "no crop, no entry");
		require(Crop.byTool("THEORETICAL_HOE_WARTS_3") == Crop.NETHER_WART && Crop.byTool("MELON_DICER_2") == Crop.MELON && Crop.byTool("ASPECT_OF_THE_END") == null,
			"crop by tool");
		require(Crop.byBlock("minecraft:nether_wart") == Crop.NETHER_WART && Crop.byBlock("minecraft:stone") == null, "crop by block");
		require("1h 30m".equals(CropMilestones.formatTime(5400, "Year")) && "90m".equals(CropMilestones.formatTime(5400, "Minute"))
			&& "5400s".equals(CropMilestones.formatTime(5400, "Second")), "time format with a largest unit");
		require("12,345".equals(CropMilestones.separators(12_345)), "separators");
	}

	private static void checkComposter() {
		var full = new ComposterRules.Data(40_000L, 100_000L, "5m", "1");
		require(ComposterRules.emptySeconds(full, Map.of()) == null, "no upgrades known, no estimate");
		// No upgrades bought (all level 0): 10 minutes and 4,000 matter per compost; 40,000 matter after the running half.
		Long seconds = ComposterRules.emptySeconds(full, Map.of("Composter Speed", 0));
		require(seconds != null && seconds == 300 + 9 * 600, "half a compost left plus nine whole ones: " + seconds);
		var fast = ComposterRules.emptySeconds(new ComposterRules.Data(40_000L, 100_000L, "INACTIVE", "1"), Map.of("Composter Speed", 5));
		require(fast != null && fast == 10 * 300, "speed V halves the compost time: " + fast);
		require(ComposterRules.upgrade("Composter Speed II").getSecond() == 2 && ComposterRules.upgrade("Cost Reduction").getSecond() == 0
			&& ComposterRules.upgrade("Organic Matter Cap XV").getSecond() == 15 && ComposterRules.upgrade("Go Back") == null, "upgrade names and levels");
		require(Long.valueOf(3723).equals(ComposterRules.seconds("1h 2m 3s")) && ComposterRules.seconds("INACTIVE") == null, "durations");
		require("1h 2m 3s".equals(ComposterRules.format(3723, 0)) && "1d 1h".equals(ComposterRules.format(90_061, 2)), "duration text");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
