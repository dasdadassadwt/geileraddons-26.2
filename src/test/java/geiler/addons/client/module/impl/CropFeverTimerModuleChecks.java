package geiler.addons.client.module.impl;

import geiler.addons.client.farming.CropFeverTimerState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Focused behavior and diagnostics checks for Crop Fever Timer. */
public final class CropFeverTimerModuleChecks {
	private static final String EXPECTED_START_MESSAGE = "WOAH! You caught a case of the CROP FEVER for 60 seconds!";
	private static final String EXPECTED_END_MESSAGE = "GONE! Your CROP FEVER has been cured!";

	private CropFeverTimerModuleChecks() { }

	public static void main(String[] args) throws IOException {
		run();
		System.out.println("Crop Fever Timer module checks passed.");
	}

	public static void run() throws IOException {
		String module = read("src", "client", "kotlin", "geiler", "addons", "client", "module", "impl",
			"CropFeverTimerModule.kt");
		String state = read("src", "client", "kotlin", "geiler", "addons", "client", "farming",
			"CropFeverTimerState.kt");

		checkStateBehavior();
		checkStateRules(state);
		checkModuleContract(module);
		checkAutomaticDiagnosticsAndClientThread(module);
	}

	private static void checkStateBehavior() {
		CropFeverTimerState timer = new CropFeverTimerState();
		long t0 = 10_000_000_000L;
		check(!timer.active(t0) && timer.remainingSeconds(t0) == 0.0,
			"timer starts inactive");
		check(timer.onChatMessage("\u00a7d\u00a7l" + EXPECTED_START_MESSAGE, t0) == CropFeverTimerState.Event.STARTED,
			"formatted start message starts the 60-second timer");
		check(timer.active(t0 + 15_000_000_000L)
				&& Math.abs(timer.remainingSeconds(t0 + 15_000_000_000L) - 45.0) < 1e-6,
			"timer counts down accurately");
		check(!timer.active(t0 + CropFeverTimerState.DURATION_NANOS)
				&& timer.remainingSeconds(t0 + CropFeverTimerState.DURATION_NANOS) == 0.0,
			"timer expires at the 60-second deadline");
		check(timer.onChatMessage(EXPECTED_END_MESSAGE, t0 + CropFeverTimerState.DURATION_NANOS)
				== CropFeverTimerState.Event.NONE,
			"cure message after expiry emits NONE");
		check(timer.onChatMessage(EXPECTED_START_MESSAGE, t0) == CropFeverTimerState.Event.STARTED
				&& timer.onChatMessage("\u00a7c" + EXPECTED_END_MESSAGE, t0 + 5_000_000_000L)
					== CropFeverTimerState.Event.ENDED
				&& !timer.active(t0 + 5_000_000_000L),
			"cure message while active emits ENDED and clears timer");
	}

	private static void checkStateRules(String state) {
		check(extractStringConstant(state, "START_MESSAGE").equals(EXPECTED_START_MESSAGE),
			"Crop Fever start chat text must stay exact");
		check(extractStringConstant(state, "END_MESSAGE").equals(EXPECTED_END_MESSAGE),
			"Crop Fever cure chat text must stay exact");
		check(state.contains("60_000_000_000L"),
			"Crop Fever duration must remain exactly 60 seconds");

		List<String> stateRules = List.of(
			"ChatText.stripForMatch(message)",
			"deadlineNanos = nowNanos + DURATION_NANOS",
			"val wasActive = active && deadlineNanos - nowNanos > 0L",
			"val remainingNanos = deadlineNanos - nowNanos",
			"if (!active || remainingNanos <= 0L)",
			"return remainingNanos / 1_000_000_000.0",
			"deadlineNanos = 0L",
			"active = false");
		for (String rule : stateRules) {
			check(state.contains(rule),
				"Crop Fever countdown semantics must stay intact: " + rule);
		}
	}

	private static void checkModuleContract(String module) {
		List<String> persistedBehavior = List.of(
			"Crop Fever Timer",
			"Counts down the remaining time on Crop Fever.",
			"Category.FARMING",
			"BooleanSetting(\"Background\", true)",
			"ColorSetting(\"Text Color\", 255, 85, 216, 255)",
			"ColorSetting(\"Background Color\", 20, 16, 28, 190)",
			"NumberSetting(\"Text Scale\", 0.75f, 2.0f, 1.0f)",
			"SettingGroup(\"Appearance\"",
			"CROP FEVER 42.00s",
			"%.2fs",
			"crop_fever_timer");
		for (String value : persistedBehavior) {
			check(module.contains(value),
				"Crop Fever module identity, settings, or display must stay intact: " + value);
		}
	}

	private static void checkAutomaticDiagnosticsAndClientThread(String module) {
		check(module.contains("GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.FARMING, name(), true)"),
			"module diagnostics must start automatically when Crop Fever Timer is enabled");
		check(module.contains("GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.FARMING, name(), false)"),
			"module diagnostics must stop when Crop Fever Timer is disabled");
		check(module.contains("if (diagnosticsEnabled) {\n            reportAutomaticStatus("),
			"enabled timer ticks must report automatic status");
		check(module.contains("DIAGNOSTIC_STATUS_MIN_INTERVAL_TICKS = 20L")
				&& module.contains("DIAGNOSTIC_STATUS_HEARTBEAT_TICKS = 100L")
				&& module.contains("MAX_DIAGNOSTIC_DETAILS_PER_TICK = 8")
				&& module.contains("MAX_DIAGNOSTIC_LINE_LENGTH = 480"),
			"automatic timer diagnostics must keep their cadence and output bounds");
		check(module.contains("if (!allowDisabled && !isEnabled()) return")
				&& module.contains("if (suppressedDiagnosticDetails <= 0) return"),
			"timer diagnostic events must remain gated and suppressed output must be bounded");

		check(!module.contains("isSameThread")
				&& module.contains("ClientThread.here { onChatMessage(rawMessage) }")
				&& module.contains("ClientThread.here { onWorldChanged() }"),
			"chat and world reset callbacks must marshal to the Minecraft client thread (the central tick already runs there)");
	}

	private static String extractStringConstant(String source, String name) {
		Matcher matcher = Pattern.compile("\\b" + name + "\\s*=\\s*\"([^\"]*)\"").matcher(source);
		if (!matcher.find()) throw new AssertionError("missing string constant: " + name);
		return matcher.group(1);
	}

	private static int occurrences(String source, String needle) {
		int count = 0;
		int index = 0;
		while ((index = source.indexOf(needle, index)) >= 0) {
			count++;
			index += needle.length();
		}
		return count;
	}

	private static String read(String... path) throws IOException {
		Path sourcePath = Path.of(path[0]);
		for (int index = 1; index < path.length; index++) sourcePath = sourcePath.resolve(path[index]);
		return Files.readString(sourcePath).replace("\r\n", "\n");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
