package geiler.addons.client.voice;

import java.util.List;

/** Offline checks for Voice Input: the whisper.cpp command and turning its output into one chat line. */
public final class VoiceRulesChecks {
	private VoiceRulesChecks() { }

	public static void run() {
		List<String> command = VoiceRules.INSTANCE.command("whisper-cli", "C:/my models/ggml-base.bin", "C:/t/a.wav", "de");
		require(command.get(command.indexOf("-m") + 1).equals("C:/my models/ggml-base.bin"), "model is one argument");
		require(command.get(command.indexOf("-f") + 1).equals("C:/t/a.wav") && command.get(command.indexOf("-l") + 1).equals("de"), "file and language");
		require(command.contains("-nt") && command.contains("-np"), "only the text is printed");
		require(VoiceRules.INSTANCE.language(" EN ").equals("en") && VoiceRules.INSTANCE.language("").equals("auto")
			&& VoiceRules.INSTANCE.language("--help").equals("auto"), "language is cleaned");
		require(VoiceRules.INSTANCE.text("\n Hello there.\n How are you?\n").equals("Hello there. How are you?"), "lines are joined");
		require(VoiceRules.INSTANCE.text(" [BLANK_AUDIO]\n (wind blowing)\n").isEmpty(), "noise markers are dropped");
		require(VoiceRules.INSTANCE.text("I said (quietly) hi").equals("I said (quietly) hi"), "brackets inside speech stay");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Voice Input: " + message);
	}
}
