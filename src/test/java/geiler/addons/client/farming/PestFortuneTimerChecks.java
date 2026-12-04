package geiler.addons.client.farming;

import java.util.List;

/** Pest fortune timer: the Pesthunter menu items, the countdown and its end. */
public final class PestFortuneTimerChecks {
	private PestFortuneTimerChecks() { }

	public static void run() {
		var full = List.of("Empty your Vacuum Bag to receive", "bonus ☘ Farming Fortune while on", "your Garden over the next 60m!",
			"", "Vacuum Bag: 40 Pests", "You will receive +200☘ Farming", "Fortune from this exchange!");
		var handIn = PestFortuneTimer.handIn("Pesthunter", "Empty Vacuum Bag", full, 30);
		check(handIn != null && handIn.getFortune() == 200 && handIn.getMinutes() == 60, "fortune and duration come from the lore");
		var noTime = PestFortuneTimer.handIn("Pesthunter", "Empty Vacuum Bag", List.of("You will receive +15☘ Farming", "Fortune"), 30);
		check(noTime != null && noTime.getMinutes() == 30, "the fallback duration is used without a time in the lore");
		check(PestFortuneTimer.handIn("Pesthunter", "Empty Vacuum Bag", List.of("Vacuum Bag: 0 Pests", "You will receive +0☘ Farming Fortune"), 30) == null
			&& PestFortuneTimer.handIn("Pesthunter", "Empty Vacuum Bag", List.of("Vacuum Bag: 0 Pests"), 30) == null, "an empty bag starts nothing");
		check(PestFortuneTimer.handIn("Pesthunter's Wares", "Empty Vacuum Bag", full, 30) == null
			&& PestFortuneTimer.handIn("Pesthunter", "Pest Trap", full, 30) == null, "only that item in that menu");

		var timer = new PestFortuneTimer();
		check(timer.remainingMs(1_000L) == 0L && !timer.consumeExpired(1_000L), "nothing runs at first");
		timer.start(200, 30, 1_000L);
		check(timer.remainingMs(61_000L) == 29 * 60_000L && timer.getFortune() == 200, "it counts down");
		check(!timer.consumeExpired(61_000L), "not over yet");
		check(timer.consumeExpired(1_000L + 30 * 60_000L) && !timer.consumeExpired(2_000L + 30 * 60_000L), "it ends once");
		var restored = new PestFortuneTimer();
		restored.restore(10_000_000L, 55, 9_000_000L);
		check(restored.remainingMs(9_000_000L) == 1_000_000L, "a saved timer comes back");
		restored.restore(10_000_000L, 55, 20_000_000L);
		check(restored.remainingMs(20_000_000L) == 0L && !restored.consumeExpired(20_000_000L), "an old one is dropped without an alert");
		restored.restore(Long.MAX_VALUE, 55, 20_000_000L);
		check(restored.remainingMs(20_000_000L) == 0L, "an impossible saved time is dropped");
		check(PestFortuneTimer.isInactive("Pesthunter", "Pesthunter Bonus", List.of("gain temporary ☘ Farming Fortune", "INACTIVE")),
			"the bonus item says when nothing runs");
		timer.start(5, 30, 0L);
		timer.clear();
		check(timer.remainingMs(1L) == 0L, "clearing stops it");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
