package geiler.addons.client.fishing;

import java.util.List;

/** Offline checks for Fishing Hook Display: stand matching, XZ/Y bounds, ping adjustment, and Auto Hook state machine. */
public final class FishingHookChecks {
	private FishingHookChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		checkHookTextAndGeometry();
		checkPingAdjuster();
		checkItemMatching();
		checkAutoHookStateMachine();
		System.out.println("Fishing hook checks passed");
	}

	private static void checkHookTextAndGeometry() {
		require(FishingHookRules.isHookText("2.4"), "a countdown in seconds is hook text");
		require(FishingHookRules.isHookText("10.0"), "two-digit countdown is hook text");
		require(FishingHookRules.isHookText("\u00a7e\u00a7l2.4"), "formatted countdown is hook text");
		require(FishingHookRules.isHookText(" 0.8 "), "surrounding spaces are ignored");
		require(FishingHookRules.isHookText("!!!"), "the bite marker is hook text");
		require(FishingHookRules.isHookText("\u00a7c\u00a7l!!!"), "formatted bite marker is hook text");
		require(FishingHookRules.isHookText("GO !!! NOW"), "the marker inside other text is hook text");
		require(!FishingHookRules.isHookText("12.45"), "a longer number is not the countdown");
		require(!FishingHookRules.isHookText("[Lv600] Lord Jawbus"), "a mob name is not hook text");
		require(!FishingHookRules.isHookText(""), "blank is not hook text");
		require(!FishingHookRules.isHookText(null), "null is not hook text");
		require(FishingHookRules.isBite("!!!") && FishingHookRules.isBite("\u00a7c\u00a7l!!!") && !FishingHookRules.isBite("2.4"), "only the marker is a bite");
		require(!FishingHookRules.isBite(null), "null is not a bite");
		require(FishingHookRules.withinHook(1.5) && !FishingHookRules.withinHook(1.6), "legacy 3D bound stays intact");
		require(FishingHookRules.withinHook(0.2, -2.0, 0.2), "tall invisible armor stand below bobber is matched");
		require(FishingHookRules.withinHook(2.8, 3.5, 0.0), "stand within XZ and Y bounds is matched");
		require(!FishingHookRules.withinHook(3.2, 0.0, 0.0), "stand outside XZ bound is ignored");
		require(!FishingHookRules.withinHook(0.0, 4.5, 0.0), "stand outside Y bound is ignored");
		require(
			FishingHookRules.candidateScore(0.1, -2.0, 0.1) < FishingHookRules.candidateScore(1.5, 0.0, 0.0),
			"horizontally aligned stand beats closer-Y distant stand"
		);
	}

	private static void checkPingAdjuster() {
		require(FishingHookRules.effectivePingMs(0, 115.0) == 115.0, "0ms configured delay uses live measured ping");
		require(FishingHookRules.effectivePingMs(150, 115.0) == 150.0, "manual ping delay overrides live ping");
		require("3.2".equals(FishingHookRules.adjustForPing("3.2", 100.0, false)), "disabled ping adjuster leaves countdown unchanged");
		require("3.1".equals(FishingHookRules.adjustForPing("3.2", 100.0, true)), "100ms ping subtracts 0.1s from 3.2");
		require("3.1".equals(FishingHookRules.adjustForPing("\u00a7e\u00a7l3.2", 100.0, true)), "formatted countdown is adjusted cleanly");
		require("!!!".equals(FishingHookRules.adjustForPing("0.1", 100.0, true)), "0.1 at 100ms ping flips to bite marker early");
		require("!!!".equals(FishingHookRules.adjustForPing("0.2", 250.0, true)), "negative adjusted timer flips to bite marker");
		require("!!!".equals(FishingHookRules.adjustForPing("!!!", 100.0, true)), "bite marker stays bite marker");
	}

	private static void checkItemMatching() {
		require(FishingHookRules.isHyperionItem("HYPERION", "Heroic Hyperion"), "Hyperion matched by id");
		require(FishingHookRules.isHyperionItem("", "\u00a76Withered Scylla"), "Wither blade matched by name");
		require(!FishingHookRules.isHyperionItem("ROD_OF_THE_SEA", "Rod of the Sea"), "fishing rod is not Hyperion");
		require(FishingHookRules.isFlamingFlayItem("FLAMING_FLAY", "Flaming Flay"), "Flaming Flay matched by id");
		require(FishingHookRules.isFlamingFlayItem("", "\u00a7dFlaming Flay"), "Flaming Flay matched by name");
		require(!FishingHookRules.isFlamingFlayItem("SOUL_WHIP", "Soul Whip"), "Soul Whip is not Flaming Flay");
	}

	private static void checkAutoHookStateMachine() {
		// 1. Pre-fire + Nothing + Auto Recast
		FishingAutoHookState state = new FishingAutoHookState();
		FishingAutoHookState.Config nothingRecast = new FishingAutoHookState.Config(
			true, 80L, 180L, FishingAutoHookState.AfterReelAction.NOTHING, List.of(), true, 250L
		);
		require(state.onBite(1000L, nothingRecast, 2, 0.5), "bite arms idle state");
		require(state.tick(1000L, nothingRecast, false) == FishingAutoHookState.StepAction.REEL_IN, "pre-fire reels immediately");
		require(state.tick(1249L, nothingRecast, false) == FishingAutoHookState.StepAction.NONE, "waits for recast delay");
		require(state.tick(1250L, nothingRecast, false) == FishingAutoHookState.StepAction.RECAST_ROD, "recasts after delay");
		require(!state.isBusy(), "returns to idle after recast");

		// 2. Reaction delay + Hyperion 3 clicks with individual delays + Auto Recast
		FishingAutoHookState.Config hypeConfig = new FishingAutoHookState.Config(
			false, 100L, 200L, FishingAutoHookState.AfterReelAction.HYPERION, List.of(120L, 150L, 200L), true, 300L
		);
		require(state.onBite(2000L, hypeConfig, 1, 0.5), "bite arms reaction timer");
		require(state.tick(2149L, hypeConfig, true) == FishingAutoHookState.StepAction.NONE, "waits for randomized reaction delay (150ms)");
		require(state.tick(2150L, hypeConfig, true) == FishingAutoHookState.StepAction.REEL_IN, "reels at reaction deadline");
		require(state.tick(2269L, hypeConfig, true) == FishingAutoHookState.StepAction.NONE, "waits for hype delay 1");
		require(state.tick(2270L, hypeConfig, true) == FishingAutoHookState.StepAction.USE_WEAPON, "hype click 1 fires");
		require(state.tick(2419L, hypeConfig, true) == FishingAutoHookState.StepAction.NONE, "waits for hype delay 2");
		require(state.tick(2420L, hypeConfig, true) == FishingAutoHookState.StepAction.USE_WEAPON, "hype click 2 fires");
		require(state.tick(2619L, hypeConfig, true) == FishingAutoHookState.StepAction.NONE, "waits for hype delay 3");
		require(state.tick(2620L, hypeConfig, true) == FishingAutoHookState.StepAction.USE_WEAPON, "hype click 3 fires");
		require(state.tick(2919L, hypeConfig, true) == FishingAutoHookState.StepAction.NONE, "waits for recast after hype");
		require(state.tick(2920L, hypeConfig, true) == FishingAutoHookState.StepAction.RECAST_ROD, "recasts after hype");
		require(!state.isBusy(), "idle after hype + recast");

		// 3. Flaming Flay twice without auto-recast restores rod slot
		FishingAutoHookState.Config flayConfig = new FishingAutoHookState.Config(
			true, 0L, 0L, FishingAutoHookState.AfterReelAction.FLAMING_FLAY, List.of(100L, 250L), false, 0L
		);
		require(state.onBite(5000L, flayConfig, 4, 0.0), "bite arms flay");
		require(state.tick(5000L, flayConfig, true) == FishingAutoHookState.StepAction.REEL_IN, "flay reels immediately");
		require(state.tick(5100L, flayConfig, true) == FishingAutoHookState.StepAction.USE_WEAPON, "flay hit 1 fires");
		require(state.tick(5350L, flayConfig, true) == FishingAutoHookState.StepAction.USE_WEAPON, "flay hit 2 fires");
		require(state.tick(5400L, flayConfig, true) == FishingAutoHookState.StepAction.RESTORE_ROD, "restores rod when autoRecast is off");
		require(!state.isBusy(), "idle after restore");

		// 4. Missing weapon skips straight to recast
		require(state.onBite(6000L, hypeConfig, 1, 0.0), "bite arms when weapon missing");
		require(state.tick(6100L, hypeConfig, false) == FishingAutoHookState.StepAction.REEL_IN, "reels even without weapon");
		require(state.tick(6400L, hypeConfig, false) == FishingAutoHookState.StepAction.RECAST_ROD, "skips weapon and recasts");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
