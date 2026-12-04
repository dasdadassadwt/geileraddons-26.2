package geiler.addons.client.gui;

import geiler.addons.client.pricing.PetCandy;
import java.util.List;

/** Enter-confirms-sign detection and the pet candy count read from petInfo (pure). */
public final class ScreenShortcutChecks {
	private ScreenShortcutChecks() { }

	public static void run() {
		check(SignPrompt.isInput(List.of("", "^^^^^^^^^^^^^^^", "Enter amount", "to buy")), "a caret marker line is a Hypixel input prompt");
		check(SignPrompt.isInput(List.of("64", "", "Enter query", "")), "the auction search prompt has no caret line and still counts");
		check(!SignPrompt.isInput(List.of("Hello", "world", "", "")), "an ordinary sign keeps vanilla Enter");
		check(!SignPrompt.isInput(List.of("^^^^", "", "", "")), "carets typed on the first line are the player's own text");

		check(PetCandy.used("{\"type\":\"BEE\",\"candyUsed\":7}") == 7, "candy used is read from petInfo");
		check(PetCandy.used("{\"type\":\"BEE\"}") == 0 && PetCandy.used("") == 0 && PetCandy.used("not json") == 0
			&& PetCandy.used("{\"candyUsed\":-1}") == 0, "no candy, no text or broken text shows nothing");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
