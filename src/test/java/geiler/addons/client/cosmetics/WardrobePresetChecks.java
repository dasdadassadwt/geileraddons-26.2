package geiler.addons.client.cosmetics;

import geiler.addons.client.module.BooleanSetting;
import geiler.addons.client.module.ChoiceSetting;
import geiler.addons.client.module.ColorSetting;
import geiler.addons.client.module.NumberSetting;
import geiler.addons.client.module.Setting;
import java.util.List;
import java.util.Map;

public final class WardrobePresetChecks {
	private WardrobePresetChecks() { }

	public static void run() {
		ChoiceSetting style = new ChoiceSetting("Wings Style", "none", "none", "angel", "dragon");
		BooleanSetting styleColors = new BooleanSetting("Wings Style Colors", true);
		ColorSetting color = new ColorSetting("Wings Color", "Color", 255, 255, 255);
		NumberSetting size = new NumberSetting("Wings Size", 0.25f, 2.0f, 1.0f, false);
		List<Setting> settings = List.of(style, styleColors, color, size);

		style.setValue("dragon");
		styleColors.setValue(false);
		color.set(10, 20, 30, 255);
		size.setValue(1.5f);
		Map<String, String> saved = WardrobeRules.capture(settings);
		check(saved.size() == 4, "every setting captured");

		style.setValue("angel");
		styleColors.setValue(true);
		color.set(1, 2, 3, 255);
		size.setValue(0.5f);
		check(WardrobeRules.apply(settings, saved) == 4, "all four applied");
		check("dragon".equals(style.value()) && !styleColors.rawValue() && size.value() == 1.5f, "values restored");
		check(color.red() == 10 && color.green() == 20 && color.blue() == 30, "color restored");

		Map<String, String> stale = new java.util.HashMap<>(saved);
		stale.put("Wings Style", "removed_style");
		stale.put("Wings Size", "NaN");
		stale.put("Unknown Setting", "x");
		style.setValue("angel");
		check(WardrobeRules.apply(settings, stale) == 2, "unknown style and bad number skipped");
		check("angel".equals(style.value()) && size.value() == 1.5f, "skipped settings unchanged");

		check(WardrobeRules.cleanName("  Party\nfit  ").equals("Partyfit"), "name cleaned");
		check(WardrobeRules.cleanName("x".repeat(80)).length() == WardrobeRules.MAX_NAME, "name capped");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
