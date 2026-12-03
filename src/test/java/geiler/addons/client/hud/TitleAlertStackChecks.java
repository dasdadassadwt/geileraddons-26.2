package geiler.addons.client.hud;

/** Checks source-scoped title ownership without booting Minecraft (the HUD calls are skipped headless). */
public final class TitleAlertStackChecks {
	private TitleAlertStackChecks() { }

	public static void run() {
		TitleAlertStack stack = TitleAlertStack.INSTANCE;
		// Blank text never claims the line.
		stack.submit("room.clear", " ", 40, 0xFFFFFFFF);
		stack.submitCountdown("invincibility", " ", "4.0s", 4, 0xFFFFFFFF);
		check(stack.getOwner() == null, "blank submits must not claim the title line");

		stack.claim("invincibility");
		check(!stack.clearSource("room.clear"), "another source must not clear the invincibility title");
		check("invincibility".equals(stack.getOwner()), "foreign clear must keep the owner");
		check(!stack.clearSource(null), "a null source clears nothing");
		check(stack.clearSource("invincibility"), "the owning source clears its own title");
		check(stack.getOwner() == null, "clearing releases ownership");
		check(!stack.clearSource("invincibility"), "a second clear is a no-op");

		stack.claim("score.titles");
		stack.claim(null);
		check(!stack.clearSource("score.titles"), "an untracked title replaces the previous owner");

		stack.claim("lasso");
		stack.clear();
		check(stack.getOwner() == null, "clear() releases every owner");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
