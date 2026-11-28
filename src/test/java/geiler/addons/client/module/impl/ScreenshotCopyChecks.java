package geiler.addons.client.module.impl;

import java.util.List;

public final class ScreenshotCopyChecks {
	private ScreenshotCopyChecks() { }

	public static void run() {
		long now = 1_000_000L;
		var old = new ScreenshotCopyRules.Entry("2026-11-27_10.00.00.png", now - 60_000L);
		var fresh = new ScreenshotCopyRules.Entry("2026-11-28_12.00.00.png", now + 300L);
		var newer = new ScreenshotCopyRules.Entry("2026-11-28_12.00.01_1.png", now + 900L);
		var text = new ScreenshotCopyRules.Entry("notes.txt", now + 2_000L);
		check(ScreenshotCopyRules.pick(List.of(old, fresh, newer, text), now) == newer, "the newest png written after the request is picked; other files are ignored");
		check(ScreenshotCopyRules.pick(List.of(old, text), now) == null, "an old screenshot is never copied as the new one");
		var lagging = new ScreenshotCopyRules.Entry("lag.png", now - 1_500L);
		check(ScreenshotCopyRules.pick(List.of(lagging), now) == lagging, "a file time that lags the request by under two seconds still counts");
		check(ScreenshotCopyRules.windowsScript("C:\\a'b\\x.png").contains("'C:\\a''b\\x.png'"), "single quotes in the path are doubled for PowerShell");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("ScreenshotCopyChecks: " + message);
	}
}
