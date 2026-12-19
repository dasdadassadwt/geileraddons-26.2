package geiler.addons.client.hud;

import java.util.List;

/** Offline checks for the shared panel layout; the golden numbers are hand-computed from the old ProfitHud formulas. */
public final class PanelStyleChecks {
	private PanelStyleChecks() {
	}

	private static PanelStyle.Row row(String amount, String name, String value) {
		return new PanelStyle.Row("", amount, name, 0, value, false, null);
	}

	private static PanelStyle.Layout layout(List<PanelStyle.Row> rows, String title, String others, int extraMinWidth, int controlLines) {
		return PanelStyle.layout(rows, title, others, List.of("Profit: 5.96M", "Session: 40m"), extraMinWidth, controlLines, s -> s.length() * 6);
	}

	public static void run() {
		List<PanelStyle.Row> rows = List.of(row("1x", "Mythic Drop", "3.20M"), row("1,240x", "Enchanted Item", "2.40M"), row("5,310x", "Common Item", "190.0k"));

		PanelStyle.Layout closed = layout(rows, "Hunting", "", 0, 0);
		require(closed.getNameX() == 40, "names start after the widest amount plus the gap");
		require(closed.getValueRight() == 168, "the value column sits after the longest name");
		require(closed.getFooterY() == 53 && closed.getControlsY() == 75, "footer and controls follow the rows");
		require(closed.getWidth() == 170 && closed.getHeight() == 75, "a closed panel is packed to its content");
		require(layout(rows, "Hunting", "", 0, 2).getHeight() == 95, "each control line adds one line height");

		PanelStyle.Layout others = layout(rows, "Hunting", "+3 others", 0, 0);
		require(others.getFooterY() == 63 && others.getControlsY() == 85, "an others line pushes the footer down one row");

		PanelStyle.Layout empty = layout(List.of(), "Hunting", "", 0, 0);
		require(empty.getNameX() == 4 && empty.getValueRight() == 0 && empty.getFooterY() == 23, "no rows leaves only the gap and the title block");
		require(empty.getWidth() == 80, "with no rows the footer and title decide the width");

		PanelStyle.Layout longName = layout(List.of(row("1x", "x".repeat(40), "1")), "Hunting", "", 0, 0);
		require(longName.getValueRight() == 12 + 4 + 170 + 8 + 6, "a long name is capped at 170 pixels");

		require(layout(rows, "t".repeat(60), "", 0, 0).getWidth() == 546, "a title wider than every row sets the width");
		require(layout(rows, "Hunting", "", 300, 0).getWidth() == 302, "the open controls can widen the panel");

		net.minecraft.SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND);
		List<PanelStyle.Row> compact = List.of(new PanelStyle.Row("", "1x", "Diamond", 0, "1", false, stack, true));
		PanelStyle.Layout icons = layout(compact, "Hunting", "", 0, 0);
		require(icons.getRowH() == PanelStyle.LINE && icons.getIconW() == PanelStyle.COMPACT_ICON,
			"a compact icon keeps the row height and only shifts the name right");
		List<PanelStyle.Row> big = List.of(new PanelStyle.Row("", "1x", "Diamond", 0, "1", false, stack, false));
		require(layout(big, "Hunting", "", 0, 0).getRowH() == PanelStyle.ICON_ROW, "a full-size icon still makes a tall row");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("PanelStyleChecks: " + message);
	}
}
