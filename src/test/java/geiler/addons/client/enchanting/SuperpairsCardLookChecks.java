package geiler.addons.client.enchanting;

import geiler.addons.client.enchanting.SuperpairsBoard.CardState;

/** Superpairs cards are coloured by state: collected green, power-up blue, opened orange, current yellow. */
public final class SuperpairsCardLookChecks {
	private SuperpairsCardLookChecks() { }

	public static void run() {
		check(SuperpairsCardLook.of(CardState.RESOLVED, true, false, false, false) == SuperpairsCardLook.COLLECTED,
			"a resolved pair is collected");
		check(SuperpairsCardLook.of(CardState.MATCH, true, true, true, false) == SuperpairsCardLook.COLLECTED,
			"a pair left face-up by the server is collected");
		check(SuperpairsCardLook.of(CardState.SELECTED, true, true, true, false) == SuperpairsCardLook.COLLECTED,
			"the second card of a matched pair turns green at once");
		check(SuperpairsCardLook.of(CardState.SELECTED, false, false, false, false) == SuperpairsCardLook.CURRENT,
			"the card being clicked is yellow");
		check(SuperpairsCardLook.of(CardState.SELECTED, true, true, false, false) == SuperpairsCardLook.CURRENT,
			"a face-up card without its partner is still the current click");
		check(SuperpairsCardLook.of(CardState.MATCH, true, false, false, false) == SuperpairsCardLook.OPENED,
			"both cards known but not collected is orange");
		check(SuperpairsCardLook.of(CardState.KNOWN, true, false, false, false) == SuperpairsCardLook.OPENED,
			"a single opened card is orange");
		check(SuperpairsCardLook.of(CardState.UNKNOWN, true, true, false, false) == SuperpairsCardLook.OPENED,
			"a face-up card the solver has not learned yet is orange, not unknown");
		check(SuperpairsCardLook.of(CardState.KNOWN, true, false, false, true) == SuperpairsCardLook.POWER_UP,
			"an unused power-up is blue");
		check(SuperpairsCardLook.of(CardState.UNKNOWN, false, false, false, false) == SuperpairsCardLook.UNKNOWN,
			"an unopened card stays neutral");
		check(SuperpairsCardLook.isPowerUp("+3 Clicks") && SuperpairsCardLook.isPowerUp("Gained +1 Click")
			&& SuperpairsCardLook.isPowerUp("Instant Find") && !SuperpairsCardLook.isPowerUp("Enchanted Book")
			&& !SuperpairsCardLook.isPowerUp("Remaining Clicks: 26"), "power-up names are recognised");

		SuperpairsClickQueue queue = new SuperpairsClickQueue();
		long ms = 1_000_000L;
		check(queue.poll(false, 10, 0, 300 * ms) == SuperpairsClickQueue.Outcome.IDLE, "an empty queue is idle");
		queue.start(12, 0, 10, 0);
		check(queue.poll(false, 10, 200 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.WAIT, "waits for the delay");
		check(queue.poll(false, 10, 300 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.RETRY
			&& queue.getAttempts() == 2, "resends after the delay");
		check(queue.poll(false, 10, 400 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.WAIT,
			"the delay restarts after a resend");
		check(queue.poll(true, 10, 450 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.CONFIRMED && !queue.pending(),
			"an opened card confirms the click");
		queue.start(12, 0, 10, 0);
		check(queue.poll(false, 9, 50 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.CONFIRMED,
			"a dropped click budget confirms the click even if the card hid again");
		queue.start(12, 0, -1, 0);
		long now = 0;
		for (int i = 1; i < SuperpairsClickQueue.MAX_ATTEMPTS; i++) {
			now += 300 * ms;
			check(queue.poll(false, -1, now, 300 * ms) == SuperpairsClickQueue.Outcome.RETRY, "retries up to the cap");
		}
		check(queue.poll(false, -1, now + 300 * ms, 300 * ms) == SuperpairsClickQueue.Outcome.GAVE_UP
			&& !queue.pending(), "gives up at the cap");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
