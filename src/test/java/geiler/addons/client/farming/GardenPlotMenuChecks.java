package geiler.addons.client.farming;

import java.util.List;

/** The one Configure Plots reader: slots, plot names and pest counts, shared by the pest core and the Garden Plots overlay. */
public final class GardenPlotMenuChecks {
	private GardenPlotMenuChecks() { }

	public static void run() {
		var barn = GardenPlotGrid.INSTANCE.plotById(0).get();
		var corner = GardenPlotGrid.INSTANCE.plotById(21).get();
		check(GardenPlotMenu.slotOf(GardenPlotsRules.INSTANCE.gridIndexOfPlot(barn.id())) == 22
			&& GardenPlotMenu.slotOf(GardenPlotsRules.INSTANCE.gridIndexOfPlot(corner.id())) == 2, "Configure Plots slots");
		for (int index = 0; index < 25; index++) {
			int slot = GardenPlotMenu.slotOf(index);
			check(index == GardenPlotsRules.BARN ? GardenPlotsRules.menuIndex(slot) == -1 : GardenPlotsRules.menuIndex(slot) == index,
				"the overlay's slot-to-cell rule is the inverse of the shared slot rule at cell " + index);
		}
		check("The Barn".equals(GardenPlotMenu.plotName("The Barn")) && "4".equals(GardenPlotMenu.plotName("Plot - 4"))
			&& "East Plot".equals(GardenPlotMenu.plotName("Plot - East Plot")), "plot names, the barn included");
		check(GardenPlotMenu.plotName("Locked") == null && GardenPlotMenu.plotName("Plot - a-b") == null, "other items are no plots");
		check(GardenPlotMenu.pests(List.of("This plot has 3 Pests!")) == 3 && GardenPlotMenu.pests(List.of("This plot has 1 Pest!")) == 1,
			"pest counts from the lore");
		check(GardenPlotMenu.pests(List.of("Click to teleport")) == 0, "a clean plot has none");
		check(GardenPlotMenu.pests(List.of("Cost: 10 Copper")) == null && GardenPlotMenu.pests(List.of("Cleanup: 12 Completed")) == null,
			"a locked or uncleaned plot has no known count");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
