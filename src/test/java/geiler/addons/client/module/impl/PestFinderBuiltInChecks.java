package geiler.addons.client.module.impl;

import geiler.addons.client.config.ModConfigMigrations;
import geiler.addons.client.farming.PestApi;

import java.util.HashMap;
import java.util.Map;

/** Pest Finder absorbing Pest Waypoint and Infested plot: the saved-config migration and the pest core's new chat lines. */
public final class PestFinderBuiltInChecks {
	private PestFinderBuiltInChecks() { }

	public static void run() {
		PestFinderModule finder = PestFinderModule.INSTANCE;
		check(finder.booleanSettings().stream().anyMatch(s -> s.name().equals("Pest Waypoint") && !s.value()),
			"Pest Waypoint is a Pest Finder switch, off by default");
		check(finder.choiceSettings().stream().anyMatch(s -> s.name().equals("When to Show") && s.value().equals("Always")),
			"infested plots show everywhere by default");

		Map<String, Boolean> enabled = new HashMap<>();
		Map<String, Boolean> toggles = new HashMap<>();
		Map<String, String> choices = new HashMap<>();
		Map<String, Float> numbers = new HashMap<>();
		enabled.put("Pest Waypoint", true);
		toggles.put("Pest Waypoint.Draw Line", false);
		numbers.put("Pest Waypoint.Show For Seconds", 9f);
		enabled.put("Garden Plot Borders", true);
		check(ModConfigMigrations.migratePestFinderBuiltIns(enabled, toggles, choices, numbers), "old modules migrate");
		check(!enabled.containsKey("Pest Waypoint") && !enabled.containsKey("Garden Plot Borders"), "old module keys are removed");
		check(Boolean.TRUE.equals(enabled.get("Pest Finder")), "Pest Finder turns on");
		check(Boolean.TRUE.equals(toggles.get("Pest Finder.Pest Waypoint")), "the waypoint keeps its on state");
		check(Boolean.FALSE.equals(toggles.get("Pest Finder.Draw Line")) && !toggles.containsKey("Pest Waypoint.Draw Line"),
			"waypoint switches move");
		check(Float.valueOf(9f).equals(numbers.get("Pest Finder.Show For Seconds")), "waypoint seconds move");
		check("Always".equals(choices.get("Pest Finder.When to Show")), "Infested plot users see plots always");
		check(!ModConfigMigrations.migratePestFinderBuiltIns(enabled, toggles, choices, numbers), "runs once");

		Map<String, Boolean> off = new HashMap<>();
		off.put("Pest Waypoint", false);
		off.put("Garden Plot Borders", false);
		Map<String, Boolean> offToggles = new HashMap<>();
		Map<String, String> offChoices = new HashMap<>();
		check(ModConfigMigrations.migratePestFinderBuiltIns(off, offToggles, offChoices, new HashMap<>()), "off modules migrate");
		check(!off.containsKey("Pest Finder") && Boolean.FALSE.equals(offToggles.get("Pest Finder.Pest Waypoint"))
			&& offChoices.isEmpty(), "off modules leave Pest Finder off");

		check(PestApi.isTrapRelease("You released all Pests from Trap #3!"), "trap release line");
		check(!PestApi.isTrapRelease("You released all Pests from Trap!"), "trap number required");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
