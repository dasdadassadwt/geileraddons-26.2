package geiler.addons.client.macros.failsafe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Offline checks for Failsafe Engine v2 (WP-1 through WP-7 shared core):
 * - Zero-autocorrect server-packet-only snap-back & post-revert humanized resume pause
 * - Destination-verified expected teleports (Etherwarp & AOTV ray envelopes)
 * - Rubberband / mini-teleport storm detector
 * - Unexpected server velocity / knockback guard
 * - Packet-level screen / book / sign open stop
 * - Mana / soulflow dry-fire pause, auto-resume, and depletion stop
 * - Chat rules: Limbo/Evacuate/Reboot, Staff prefixes, DMs, All-Chat-only IGN mentions, keywords, and false-positive filters
 * - Upgraded Watcher / Stalker / Follower / Trajectory Shadowing / Sudden Pop-In / Hovering Observer with anvil alert sound
 * - Mixin & macro wiring verification
 */
public final class FailsafeEngineChecks {
	private FailsafeEngineChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkMicroRotationsIgnored();
		checkTransientRotationServerOnlySnapBackAndPostRevertPause();
		checkSustainedRotationStopsWithoutClientSelfRevert();
		checkTransientSlotSwapServerOnlyAndPause();
		checkSustainedSlotSwapStops();
		checkDestinationVerifiedTeleports();
		checkRubberbandStormDetector();
		checkUnexpectedVelocityGuard();
		checkPacketAndTickScreenStops();
		checkManaDryFireGuard();
		checkChatRulesAndFalsePositives();
		checkWatcherStaringVsGlanceAndAnvilSound();
		checkWatcherMultiSpotStalkerAndEscalation();
		checkWatcherShadowingPopInAndHover();
		checkDisabledMasterSuppressesAll();
		checkV2HookWiring();
	}

	private static FailsafeConfig defaultConfig() {
		FailsafeConfig cfg = new FailsafeConfig();
		cfg.enabled = true;
		cfg.rotationCheck = true;
		cfg.ignoreRotationDegrees = 3.5;
		cfg.bigRotationDegrees = 35.0;
		cfg.rotationRevertToleranceDegrees = 4.0;
		cfg.snapBackGraceMillis = 250L;
		cfg.postRevertResumeDelayMs = 250L;
		cfg.warnOnTransientRotation = true;
		cfg.slotSwapCheck = true;
		cfg.warnOnTransientSlotSwap = true;
		cfg.stopOnScreenOpen = true;
		cfg.packetScreenStop = true;
		cfg.unexpectedTeleportCheck = true;
		cfg.unexpectedTeleportBlocks = 3.0;
		cfg.verifyExpectedTeleport = true;
		cfg.expectedTeleportToleranceBlocks = 6.0;
		cfg.rubberbandCheck = true;
		cfg.rubberbandCount = 4;
		cfg.rubberbandWindowMillis = 4_000L;
		cfg.rubberbandStopsMacro = true;
		cfg.velocityCheck = true;
		cfg.velocityHorizontalThreshold = 0.55;
		cfg.velocityUpwardThreshold = 0.65;
		cfg.manaDryFireGuard = true;
		cfg.manaPauseBelow = 60;
		cfg.manaResumeAbove = 150;
		cfg.manaMaxPauseMillis = 8_000L;
		cfg.chatServerEventsCheck = true;
		cfg.chatStaffCheck = true;
		cfg.chatDmCheck = true;
		cfg.chatMentionCheck = true;
		cfg.chatKeywordCheck = true;
		cfg.chatKeywordStopsMacro = false;
		cfg.chatKeywords = FailsafeConfig.DEFAULT_CHAT_KEYWORDS;
		cfg.watcherAlert = true;
		cfg.watcherAnvilAlert = true;
		cfg.watcherRadius = 28.0;
		cfg.watcherConeDegrees = 18.0;
		cfg.watcherSeconds = 4.0;
		cfg.watcherStopSeconds = 0.0;
		cfg.watcherCooldownSeconds = 12.0;
		cfg.stalkerAlert = true;
		cfg.stalkerRadius = 24.0;
		cfg.stalkerSpotsToWarn = 2;
		cfg.stalkerSpotsToEscalate = 3;
		cfg.stalkerWindowSeconds = 90.0;
		cfg.stalkerEscalation = "WARN";
		cfg.shadowingAlert = true;
		cfg.popInAlert = true;
		cfg.hoverWatcherAlert = true;
		cfg.normalize();
		return cfg;
	}

	private static void checkMicroRotationsIgnored() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		require(tracker.onServerRotation(1000L, 45.0f, 10.0f, 45.1f, 10.0f, false, cfg) == null, "0.1 deg ignored");
		require(!tracker.isPendingHold(), "0.1 deg does not arm grace window");

		require(tracker.onServerRotation(1100L, 45.0f, 10.0f, 47.0f, 10.0f, false, cfg) == null, "2.0 deg ignored");
		require(!tracker.isPendingHold(), "2.0 deg does not arm grace window");

		require(tracker.onServerRotation(1200L, 179.0f, 0.0f, -178.5f, 1.0f, false, cfg) == null, "2.7 deg across wrap ignored");
		require(!tracker.isPendingHold(), "wrapped 2.7 deg does not arm grace window");

		require(tracker.tickPending(2000L, -178.5f, 1.0f, 0, cfg) == null, "no delayed event after micro rotations");
	}

	private static void checkTransientRotationServerOnlySnapBackAndPostRevertPause() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// 180-degree flip enters grace window, flags big rotation, holds clicks/look immediately.
		FailsafeEvent first = tracker.onServerRotation(1000L, 20.0f, 5.0f, -160.0f, 5.0f, false, cfg, 0.5);
		require(first == null && tracker.isPendingHold() && tracker.isBigRotationPending(),
			"180 deg flip arms pending grace check and marks big rotation");

		// Server flips right back via packet within 100ms -> WARN, clears pending rotation, arms post-revert pause!
		FailsafeEvent reverted = tracker.onServerRotation(1100L, -160.0f, 5.0f, 21.0f, 5.5f, false, cfg, 0.5);
		require(reverted != null && reverted.getVerdict() == FailsafeVerdict.WARN
			&& "transient_rotation".equals(reverted.getKind()), "server snap-back packet produces WARN");
		require(tracker.isPostRevertPause(1150L) && tracker.isPendingHold(1150L),
			"post-revert humanized resume pause stays active immediately after server snap-back");
		require(tracker.tickPending(1200L, 21.0f, 5.5f, 0, cfg) == null && tracker.isPendingHold(1200L),
			"still holding during post-revert pause");
		require(tracker.tickPending(1400L, 21.0f, 5.5f, 0, cfg) == null && !tracker.isPendingHold(1400L),
			"post-revert pause clears cleanly once elapsed");

		// Verify jitter range for 250 ms base -> [180, 340] ms.
		long lo = FailsafeTracker.computePostRevertDelayMs(250L, 0.0);
		long hi = FailsafeTracker.computePostRevertDelayMs(250L, 1.0);
		require(lo == 180L && hi == 340L, "post-revert jitter spans 180..340 ms, got " + lo + ".." + hi);
	}

	private static void checkSustainedRotationStopsWithoutClientSelfRevert() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// WP-1 core guarantee: even if client yaw/pitch moves back toward origYaw in tickPending, it MUST NOT self-revert!
		require(tracker.onServerRotation(1000L, 10.0f, 0.0f, 100.0f, 0.0f, false, cfg) == null, "90 deg starts grace");
		require(tracker.tickPending(1080L, 10.5f, 0.0f, 0, cfg) == null && tracker.isPendingHold(),
			"client-side yaw drift back to origYaw in tickPending MUST NOT clear pending rotation");
		require(tracker.tickPending(1150L, 10.0f, 0.0f, 0, cfg) == null, "still waiting inside grace window");

		FailsafeEvent expired = tracker.tickPending(1260L, 10.0f, 0.0f, 0, cfg);
		require(expired != null && expired.getVerdict() == FailsafeVerdict.STOP
			&& "server_rotation".equals(expired.getKind()), "unreverted rotation past grace window stops even if client yaw moved");
		require(!tracker.isPendingHold(), "pending cleared after stop");

		// Expected rotation (during warp/lobby hop) is ignored.
		require(tracker.onServerRotation(2000L, 10.0f, 0.0f, -170.0f, 20.0f, true, cfg) == null, "expected rotation ignored");
		require(!tracker.isPendingHold(), "expected rotation does not arm grace");
	}

	private static void checkTransientSlotSwapServerOnlyAndPause() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		require(tracker.onServerSlotSwap(1000L, 0, 7, false, cfg, 0.5) == null && tracker.isPendingHold(),
			"unexpected server slot swap arms grace window");
		// Client slot returning to 0 in tickPending does NOT revert a server-forced slot swap!
		require(tracker.tickPending(1050L, 0.0f, 0.0f, 0, cfg) == null && tracker.isPendingHold(),
			"client slot tick does not self-revert pending slot swap");

		FailsafeEvent back = tracker.onServerSlotSwap(1090L, 7, 0, false, cfg, 0.5);
		require(back != null && back.getVerdict() == FailsafeVerdict.WARN
			&& "transient_slot_swap".equals(back.getKind()), "server swap back packet warns and continues");
		require(tracker.isPostRevertPause(1150L), "slot swap revert also applies post-revert pause");
		require(tracker.tickPending(1400L, 0.0f, 0.0f, 0, cfg) == null && !tracker.isPendingHold(1400L),
			"post-revert pause clears after delay");
	}

	private static void checkSustainedSlotSwapStops() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		require(tracker.onServerSlotSwap(1000L, 0, 7, false, cfg) == null, "slot swap arms grace");
		require(tracker.tickPending(1100L, 0.0f, 0.0f, 7, cfg) == null, "still within grace");
		FailsafeEvent stopped = tracker.tickPending(1260L, 0.0f, 0.0f, 7, cfg);
		require(stopped != null && stopped.getVerdict() == FailsafeVerdict.STOP
			&& "server_slot_swap".equals(stopped.getKind()), "sustained unexpected slot swap stops");

		require(tracker.onServerSlotSwap(2000L, 0, 2, true, cfg) == null && !tracker.isPendingHold(),
			"expected slot swap ignored");
	}

	private static void checkDestinationVerifiedTeleports() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// 1. Valid Etherwarp within 6m tolerance -> accepted.
		ExpectedMove ew = new ExpectedMove("EW", 0.0, 100.0, 0.0, 25.0, 105.0, 0.0);
		require(tracker.onServerTeleport(1000L, 0.0, 100.0, 0.0, 26.5, 105.2, 0.5, true, ew, cfg) == null,
			"Etherwarp landing near predicted target is accepted");

		// 2. Admin teleports player to a check platform inside the 950ms Etherwarp window -> STOP mismatch!
		FailsafeEvent ewMismatch = tracker.onServerTeleport(1100L, 0.0, 100.0, 0.0, -40.0, 180.0, 80.0, true, ew, cfg);
		require(ewMismatch != null && ewMismatch.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_teleport_mismatch".equals(ewMismatch.getKind()),
			"unrelated teleport during expected EW window stops with mismatch");

		// 3. Valid AOTV along-ray forward overshoot (client traced 8m, server went 14m along +Z ray) -> accepted.
		ExpectedMove aotv = new ExpectedMove("AOTV", 0.0, 130.0, 0.0, 0.0, 130.0, 8.0, 0.0, 0.0, 1.0);
		require(tracker.onServerTeleport(1200L, 0.0, 130.0, 0.0, 0.8, 130.5, 14.5, true, aotv, cfg) == null,
			"AOTV forward along-ray overshoot is accepted");

		// 4. Sideways or backwards teleport during AOTV click window -> STOP mismatch!
		FailsafeEvent aotvSide = tracker.onServerTeleport(1300L, 0.0, 130.0, 0.0, 12.0, 130.0, 2.0, true, aotv, cfg);
		require(aotvSide != null && aotvSide.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_teleport_mismatch".equals(aotvSide.getKind()),
			"sideways teleport during AOTV window stops with mismatch");

		FailsafeEvent aotvBack = tracker.onServerTeleport(1400L, 0.0, 130.0, 0.0, 0.0, 130.0, -8.0, true, aotv, cfg);
		require(aotvBack != null && aotvBack.getVerdict() == FailsafeVerdict.STOP,
			"backwards teleport during AOTV window stops with mismatch");

		// 5. Unconditional warp (expected=true, anchor=null, e.g. LOBBY_HOP) -> accepted.
		require(tracker.onServerTeleport(1500L, 0.0, 100.0, 0.0, -720.0, 94.0, 141.0, true, null, cfg) == null,
			"unconditional warp without anchor is accepted");

		// 6. Unexpected large server teleport -> STOP.
		FailsafeEvent unexp = tracker.onServerTeleport(1600L, 12.0, false, cfg);
		require(unexp != null && unexp.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_teleport".equals(unexp.getKind()), "unexpected large server teleport stops");
	}

	private static void checkRubberbandStormDetector() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// Tiny jitter (< 0.35 m) never counts as rubberband.
		for (int i = 0; i < 6; i++) {
			require(tracker.onServerTeleport(1000L + i * 200L, 0.2, false, cfg) == null, "sub-0.35m micro move ignored");
		}

		// 1st and 2nd small lagbacks ignored; 3rd warns; 4th within 4s stops!
		require(tracker.onServerTeleport(5000L, 1.2, false, cfg) == null, "1st lagback silent");
		require(tracker.onServerTeleport(5600L, 1.8, false, cfg) == null, "2nd lagback silent");
		FailsafeEvent warn = tracker.onServerTeleport(6200L, 1.5, false, cfg);
		require(warn != null && warn.getVerdict() == FailsafeVerdict.WARN
			&& "rubberband_warning".equals(warn.getKind()), "3rd lagback warns");
		FailsafeEvent stop = tracker.onServerTeleport(7000L, 2.2, false, cfg);
		require(stop != null && stop.getVerdict() == FailsafeVerdict.STOP
			&& "rubberband_storm".equals(stop.getKind()), "4th lagback within 4s stops macro");

		// Expired window does not accumulate.
		require(tracker.onServerTeleport(20_000L, 1.0, false, cfg) == null, "fresh window hit 1");
		require(tracker.onServerTeleport(25_000L, 1.0, false, cfg) == null, "expired previous hit -> count 1");
		require(tracker.onServerTeleport(30_000L, 1.0, false, cfg) == null, "expired again -> count 1");

		// Optional WARN-only mode when rubberbandStopsMacro = false.
		cfg.rubberbandStopsMacro = false;
		tracker.reset();
		tracker.onServerTeleport(40_000L, 1.0, false, cfg);
		tracker.onServerTeleport(40_500L, 1.0, false, cfg);
		tracker.onServerTeleport(41_000L, 1.0, false, cfg);
		FailsafeEvent warnOnly = tracker.onServerTeleport(41_500L, 1.0, false, cfg);
		require(warnOnly != null && warnOnly.getVerdict() == FailsafeVerdict.WARN
			&& "rubberband_storm".equals(warnOnly.getKind()), "rubberbandStopsMacro=false emits WARN");
	}

	private static void checkUnexpectedVelocityGuard() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		// Zero / small velocity ignored.
		require(tracker.onServerVelocity(1000L, 0.0, 0.0, 0.0, false, cfg) == null, "zero velocity reset ignored");
		require(tracker.onServerVelocity(1100L, 0.25, 0.30, 0.20, false, cfg) == null, "small bump below thresholds ignored");

		// Expected velocity (combat / recent hurt / warp) ignored even if huge.
		require(tracker.onServerVelocity(1200L, 1.8, 1.2, -1.4, true, cfg) == null, "expected combat/hurt velocity ignored");

		// Unexpected horizontal knockback -> STOP.
		FailsafeEvent horiz = tracker.onServerVelocity(1300L, 0.50, 0.10, 0.45, false, cfg);
		require(horiz != null && horiz.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_velocity".equals(horiz.getKind()), "unexpected horizontal velocity stops");

		// Unexpected upward launch -> STOP.
		FailsafeEvent up = tracker.onServerVelocity(1400L, 0.05, 0.85, 0.05, false, cfg);
		require(up != null && up.getVerdict() == FailsafeVerdict.STOP
			&& "unexpected_velocity".equals(up.getKind()), "unexpected upward velocity stops");
	}

	private static void checkPacketAndTickScreenStops() {
		FailsafeConfig cfg = defaultConfig();
		FailsafeTracker tracker = new FailsafeTracker();

		FailsafeEvent menu = tracker.onScreenOpen("ContainerScreen", cfg);
		require(menu != null && menu.getVerdict() == FailsafeVerdict.STOP
			&& "screen_open".equals(menu.getKind()), "tick screen open stops");
		require(tracker.onScreenOpen(null, cfg) == null, "null screen does nothing");

		// Packet-level container / book / sign stop independently of stopOnScreenOpen!
		cfg.stopOnScreenOpen = false;
		FailsafeEvent pktChest = tracker.onPacketScreenOpen("container", "Captcha Verification", cfg);
		require(pktChest != null && pktChest.getVerdict() == FailsafeVerdict.STOP
			&& "server_screen_open".equals(pktChest.getKind()) && pktChest.getDetail().contains("Captcha Verification"),
			"packet container open stops immediately");
		FailsafeEvent pktBook = tracker.onPacketScreenOpen("book", "Written Book", cfg);
		require(pktBook != null && pktBook.getVerdict() == FailsafeVerdict.STOP, "packet book open stops immediately");
		FailsafeEvent pktSign = tracker.onPacketScreenOpen("sign", "Sign Editor", cfg);
		require(pktSign != null && pktSign.getVerdict() == FailsafeVerdict.STOP, "packet sign editor open stops immediately");
	}

	private static void checkManaDryFireGuard() {
		FailsafeConfig cfg = defaultConfig();
		ManaDryFireTracker mana = new ManaDryFireTracker();

		// Actionbar parsing with formatting codes, commas, and overflow mana.
		ManaDryFireTracker.ManaReading r1 = ManaDryFireTracker.parseActionBarMana("\u00a7c1,500/1,500\u2764     \u00a7a850\u2748 Defense     \u00a7b1,250/1,400\u270e Mana");
		require(r1 != null && r1.getCurrent() == 1250 && r1.getMax() == 1400, "parses standard Hypixel actionbar mana");
		ManaDryFireTracker.ManaReading r2 = ManaDryFireTracker.parseActionBarMana("\u00a7b45/1,400\u270e Mana \u00a73400\u02ac");
		require(r2 != null && r2.getCurrent() == 45 && r2.getMax() == 1400, "parses low mana with overflow");

		// Low mana while NOT using mana ability does not pause.
		mana.onActionBar(1000L, "\u00a7b45/1,400\u270e Mana", cfg);
		require(mana.tick(1050L, false, cfg) == null && !mana.isPaused(), "idle low mana does not pause");

		// Actively using mana ability with mana < 60 -> PAUSE!
		FailsafeEvent paused = mana.tick(1100L, true, cfg);
		require(paused != null && paused.getVerdict() == FailsafeVerdict.PAUSE
			&& "mana_dry_fire".equals(paused.getKind()) && mana.isPaused(), "low mana during AOTV triggers PAUSE");

		// Still below resume threshold -> stays paused.
		mana.onActionBar(2000L, "\u00a7b120/1,400\u270e Mana", cfg);
		require(mana.tick(2050L, true, cfg) == null && mana.isPaused(), "stays paused below 150 mana");

		// Recovers to >= 150 -> auto-resumes cleanly!
		mana.onActionBar(2500L, "\u00a7b180/1,400\u270e Mana", cfg);
		require(mana.tick(2550L, true, cfg) == null && !mana.isPaused(), "auto-resumes once mana >= 150");

		// Escalates to STOP if stuck empty for >= 8s.
		mana.onActionBar(10_000L, "\u00a7b20/1,400\u270e Mana", cfg);
		require(mana.tick(10_050L, true, cfg).getVerdict() == FailsafeVerdict.PAUSE, "pauses again when empty");
		mana.onActionBar(15_000L, "\u00a7b20/1,400\u270e Mana", cfg);
		require(mana.tick(15_050L, true, cfg) == null && mana.isPaused(), "still paused at 5s");
		mana.onActionBar(18_000L, "\u00a7b20/1,400\u270e Mana", cfg);
		FailsafeEvent stopped = mana.tick(18_100L, true, cfg);
		require(stopped != null && stopped.getVerdict() == FailsafeVerdict.STOP
			&& "mana_depleted".equals(stopped.getKind()) && !mana.isPaused(), "escalates to STOP after 8s depleted");

		// 2 soulflow refusals within 3s -> PAUSE, does NOT falsely resume from high mana, escalates to STOP after 8s!
		mana.reset();
		mana.onActionBar(30_000L, "\u00a7b1,400/1,400\u270e Mana", cfg);
		require(mana.onChat(30_000L, "\u00a7cNot enough soulflow!", cfg) == null, "single refusal does not pause");
		FailsafeEvent sfPause = mana.onChat(30_500L, "\u00a7cNot enough soulflow!", cfg);
		require(sfPause != null && sfPause.getVerdict() == FailsafeVerdict.PAUSE && mana.isPaused(),
			"2 soulflow refusals pause macro");
		require(mana.tick(31_000L, true, cfg) == null && mana.isPaused(),
			"soulflow pause does NOT prematurely resume just because actionbar mana is high");
		FailsafeEvent sfStop = mana.tick(38_600L, true, cfg);
		require(sfStop != null && sfStop.getVerdict() == FailsafeVerdict.STOP
			&& "mana_depleted".equals(sfStop.getKind()), "soulflow pause escalates to STOP after 8s");
	}

	private static void checkChatRulesAndFalsePositives() {
		FailsafeConfig cfg = defaultConfig();
		String ign = "TestPlayer";

		// 1. Server events -> STOP.
		require(FailsafeChatRules.evaluate("You were spawned in Limbo.", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "Limbo stops");
		require(FailsafeChatRules.evaluate("/limbo for more information.", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "/limbo stops");
		require(FailsafeChatRules.evaluate("A kick occurred in your connection, so you were put in the SkyBlock Lobby!", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "kick stops");
		require(FailsafeChatRules.evaluate("An exception occurred in your connection", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "exception stops");
		require(FailsafeChatRules.evaluate("Evacuating to Hub...", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "Evacuating stops");
		require(FailsafeChatRules.evaluate("Server closing in 10 seconds", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "Server closing stops");
		require(FailsafeChatRules.evaluate("Sending to server mini142A...", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "unexpected transfer stops");
		require(FailsafeChatRules.evaluate("Sending to server mini142A...", ign, true, cfg) == null, "expected lobby-hop transfer ignored");

		// 1b. Reboot / Game Update -> LOBBY_HOP!
		FailsafeEvent reboot1 = FailsafeChatRules.evaluate("[Important] This server will restart soon: Scheduled Reboot", ign, false, cfg);
		require(reboot1 != null && reboot1.getVerdict() == FailsafeVerdict.LOBBY_HOP, "Scheduled Reboot triggers LOBBY_HOP");
		FailsafeEvent reboot2 = FailsafeChatRules.evaluate("Important This server will restart soon: Game Update", ign, false, cfg);
		require(reboot2 != null && reboot2.getVerdict() == FailsafeVerdict.LOBBY_HOP, "Game Update triggers LOBBY_HOP");

		// 2. Staff prefixes -> STOP.
		require(FailsafeChatRules.evaluate("[ADMIN] Plancke: hello", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "[ADMIN] stops");
		require(FailsafeChatRules.evaluate("[200] [GM] StaffUser: check", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "[GM] stops");
		require(FailsafeChatRules.evaluate("[MOD] ModGuy: hi", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "[MOD] stops");
		require(FailsafeChatRules.evaluate("[HELPER] HelperGuy: hi", ign, false, cfg).getVerdict() == FailsafeVerdict.STOP, "[HELPER] stops");

		// 3. Direct messages -> STOP (outgoing To ...: ignored).
		FailsafeEvent dm = FailsafeChatRules.evaluate("From [MVP+] Stranger: hey you there?", ign, false, cfg);
		require(dm != null && dm.getVerdict() == FailsafeVerdict.STOP && "chat_dm".equals(dm.getKind()), "incoming DM stops");
		require(FailsafeChatRules.evaluate("To [MVP+] Friend: hey TestPlayer", ign, false, cfg) == null, "outgoing DM ignored");

		// 4. All-Chat IGN mention -> STOP; Party/Guild/Co-op/Officer -> IGNORED!
		FailsafeEvent mention = FailsafeChatRules.evaluate("[245] [MVP+] Alice: hey testplayer!", ign, false, cfg);
		require(mention != null && mention.getVerdict() == FailsafeVerdict.STOP && "chat_mention".equals(mention.getKind()),
			"All Chat IGN mention stops (case-insensitive)");
		FailsafeEvent emblemMention = FailsafeChatRules.evaluate("[245] \u2756 [MVP++] Bob: TestPlayer", ign, false, cfg);
		require(emblemMention != null && emblemMention.getVerdict() == FailsafeVerdict.STOP, "All Chat with emblem stops");

		require(FailsafeChatRules.evaluate("Party > [MVP+] Friend: hey TestPlayer", ign, false, cfg) == null, "Party chat IGN ignored");
		require(FailsafeChatRules.evaluate("Guild > [VIP] Buddy [Officer]: TestPlayer come", ign, false, cfg) == null, "Guild chat IGN ignored");
		require(FailsafeChatRules.evaluate("Co-op > [MVP+] Mate: TestPlayer", ign, false, cfg) == null, "Co-op chat IGN ignored");
		require(FailsafeChatRules.evaluate("Officer > [MVP+] Lead: TestPlayer", ign, false, cfg) == null, "Officer chat IGN ignored");

		// False-positive filters (own chat, partial username, system/loot/NPC/mod lines).
		require(FailsafeChatRules.evaluate("[245] [MVP+] TestPlayer: TestPlayer macro check", ign, false, cfg) == null, "own chat ignored");
		require(FailsafeChatRules.evaluate("[245] [MVP+] Alice: hey TestPlayer123", ign, false, cfg) == null, "partial IGN substring ignored");
		require(FailsafeChatRules.evaluate("Spawned by: TestPlayer", ign, false, cfg) == null, "Spawned by system line ignored");
		require(FailsafeChatRules.evaluate("CAPTURE! You caught a Sneaky Tiki Shard! (TestPlayer)", ign, false, cfg) == null, "capture line ignored");
		require(FailsafeChatRules.evaluate("[NPC] Elle: Welcome back TestPlayer!", ign, false, cfg) == null, "NPC dialogue ignored");
		require(FailsafeChatRules.evaluate("[Tiki Macro] TestPlayer macro check [ADMIN]", ign, false, cfg) == null, "[Tiki Macro] echo ignored");
		require(FailsafeChatRules.evaluate("[GeilerAddons] TestPlayer check", ign, false, cfg) == null, "[GeilerAddons] echo ignored");

		// 5. Suspicious keywords on player All Chat (WARN by default, STOP if toggled; never on system lines).
		FailsafeEvent kwWarn = FailsafeChatRules.evaluate("[180] [VIP] Curious: are you using a macro?", ign, false, cfg);
		require(kwWarn != null && kwWarn.getVerdict() == FailsafeVerdict.WARN && "chat_keyword".equals(kwWarn.getKind()),
			"suspicious keyword warns by default");
		require(FailsafeChatRules.evaluate("[180] [VIP] Curious: nice robot skin", ign, false, cfg) == null,
			"word-boundary keyword 'bot' does not match 'robot'");
		cfg.chatKeywordStopsMacro = true;
		FailsafeEvent kwStop = FailsafeChatRules.evaluate("Bob: hello?", ign, false, cfg);
		require(kwStop != null && kwStop.getVerdict() == FailsafeVerdict.STOP, "keyword stops when chatKeywordStopsMacro=true");
	}

	private static void checkWatcherStaringVsGlanceAndAnvilSound() {
		FailsafeConfig cfg = defaultConfig();
		WatcherTracker watcher = new WatcherTracker();

		// Brief glance (2s) then looks away -> must NOT alert.
		WatcherSample glance = new WatcherSample("p1", "ObserverA", 14.0, 6.0, true);
		require(watcher.sample(1000L, List.of(glance), cfg) == null, "glance start does not alert");
		require(watcher.sample(3000L, List.of(glance), cfg) == null, "2s glance still below 4s");
		WatcherSample lookedAway = new WatcherSample("p1", "ObserverA", 14.0, 45.0, true);
		require(watcher.sample(3500L, List.of(lookedAway), cfg) == null, "looking away resets stare timer");

		// Sustained stare for 4.1s -> WARN with ANVIL sound override!
		require(watcher.sample(4000L, List.of(glance), cfg) == null, "fresh stare starts at 4000ms");
		require(watcher.sample(7500L, List.of(glance), cfg) == null, "3.5s stare still below 4s");
		FailsafeEvent alert = watcher.sample(8100L, List.of(glance), cfg);
		require(alert != null && alert.getVerdict() == FailsafeVerdict.WARN
			&& "player_watching".equals(alert.getKind())
			&& FailsafeConfig.WATCHER_ANVIL_SOUND.equals(alert.getSoundOverride()),
			"sustained stare triggers WARN with anvil sound override");

		// Cooldown prevents spamming every tick; repeats after 12s.
		require(watcher.sample(9000L, List.of(glance), cfg) == null, "alert respects cooldown");
		FailsafeEvent repeat = watcher.sample(20200L, List.of(glance), cfg);
		require(repeat != null && repeat.getVerdict() == FailsafeVerdict.WARN, "alerts again after cooldown");

		// Optional prolonged stare escalation (watcherStopSeconds = 10s).
		cfg.watcherStopSeconds = 10.0;
		FailsafeEvent escalated = watcher.sample(25000L, List.of(glance), cfg);
		require(escalated != null && escalated.getVerdict() == FailsafeVerdict.STOP
			&& "player_watching_prolonged".equals(escalated.getKind()), "prolonged stare escalates when configured");

		// Out of radius or without LOS never alerts.
		cfg.watcherStopSeconds = 0.0;
		WatcherSample far = new WatcherSample("p2", "FarPlayer", 40.0, 2.0, true);
		WatcherSample blocked = new WatcherSample("p3", "BehindWall", 10.0, 2.0, false);
		require(watcher.sample(31000L, List.of(far, blocked), cfg) == null, "far or occluded players do not start stare");
		require(watcher.sample(40000L, List.of(far, blocked), cfg) == null, "far or occluded players never alert");
	}

	private static void checkWatcherMultiSpotStalkerAndEscalation() {
		FailsafeConfig cfg = defaultConfig();
		WatcherTracker watcher = new WatcherTracker();
		watcher.reset(0L);

		// Spot 1: (0, 130, 0) -> no follower alert yet.
		WatcherSample spot1 = new WatcherSample("s1", "StalkerBob", 14.0, 60.0, true, 0.0, 130.0, 0.0, 14.0, 130.0, 0.0, true, 0.0, 0.0, 1L, false);
		require(watcher.sample(10_000L, List.of(spot1), cfg) == null, "1st spot does not trigger follower alert");

		// Spot 2: 25 m away -> 2 distinct spots >= 18m -> WARN with anvil sound!
		WatcherSample spot2 = new WatcherSample("s1", "StalkerBob", 14.0, 60.0, true, 25.0, 130.0, 0.0, 39.0, 130.0, 0.0, true, 0.0, 0.0, 2L, false);
		FailsafeEvent followWarn = watcher.sample(20_000L, List.of(spot2), cfg);
		require(followWarn != null && followWarn.getVerdict() == FailsafeVerdict.WARN
			&& "player_following".equals(followWarn.getKind())
			&& FailsafeConfig.WATCHER_ANVIL_SOUND.equals(followWarn.getSoundOverride()),
			"2 distinct spots emits WARN with anvil sound");

		// Spot 3: 55 m away -> 3 distinct spots -> escalates per stalkerEscalation (LOBBY_HOP here)!
		cfg.stalkerEscalation = "LOBBY_HOP";
		WatcherSample spot3 = new WatcherSample("s1", "StalkerBob", 14.0, 60.0, true, 55.0, 130.0, 0.0, 69.0, 130.0, 0.0, true, 0.0, 0.0, 3L, false);
		FailsafeEvent hop = watcher.sample(35_000L, List.of(spot3), cfg);
		require(hop != null && hop.getVerdict() == FailsafeVerdict.LOBBY_HOP
			&& "player_stalking".equals(hop.getKind()), "3 spots escalates to LOBBY_HOP when configured");
	}

	private static void checkWatcherShadowingPopInAndHover() {
		FailsafeConfig cfg = defaultConfig();
		cfg.stalkerAlert = false; // isolate shadowing / pop-in / hover tests
		WatcherTracker watcher = new WatcherTracker();
		watcher.reset(0L);

		// Initial scan at t=10s seeds empty world (exits firstScan).
		require(watcher.sample(10_000L, List.of(), cfg) == null, "empty initial scan");

		// 1. Natural approach: 20m -> 13m -> 7m must NOT fire pop-in!
		WatcherSample app1 = new WatcherSample("n1", "Passerby", 20.0, 80.0, true, 0.0, 130.0, 0.0, 20.0, 130.0, 0.0, true, 0.0, 0.0, 0L, false);
		WatcherSample app2 = new WatcherSample("n1", "Passerby", 13.0, 80.0, true, 0.0, 130.0, 0.0, 13.0, 130.0, 0.0, true, 0.0, 0.0, 0L, false);
		WatcherSample app3 = new WatcherSample("n1", "Passerby", 7.0, 80.0, true, 0.0, 130.0, 0.0, 7.0, 130.0, 0.0, true, 0.0, 0.0, 0L, false);
		require(watcher.sample(11_000L, List.of(app1), cfg) == null, "approach 20m silent");
		require(watcher.sample(11_500L, List.of(app2), cfg) == null, "approach 13m silent");
		require(watcher.sample(12_000L, List.of(app3), cfg) == null, "approach 7m after 13m silent (not a pop-in)");

		// 2. Sudden pop-in at 5m (never seen before, outside spawn & world-load grace) -> WARN + anvil!
		WatcherSample popIn = new WatcherSample("u1", "UnvanishMod", 5.0, 90.0, true, 0.0, 130.0, 0.0, 5.0, 130.0, 0.0, true, 0.0, 0.0, 0L, false);
		FailsafeEvent popEv = watcher.sample(13_000L, List.of(popIn), cfg);
		require(popEv != null && popEv.getVerdict() == FailsafeVerdict.WARN
			&& "player_pop_in".equals(popEv.getKind())
			&& FailsafeConfig.WATCHER_ANVIL_SOUND.equals(popEv.getSoundOverride()),
			"sudden pop-in < 10m warns with anvil sound");

		// 2b. Pop-in inside spawn box is ignored!
		WatcherSample spawnPop = new WatcherSample("u2", "SpawnPlayer", 4.0, 90.0, true, -720.0, 94.0, 141.0, -716.0, 94.0, 141.0, true, 0.0, 0.0, 0L, true);
		require(watcher.sample(14_000L, List.of(spawnPop), cfg) == null, "pop-in inside spawn box ignored");

		// 3. Trajectory shadowing: player travels >= 25m over >= 12s while observer stays within 20m -> WARN + anvil!
		watcher.reset(0L);
		watcher.sample(10_000L, List.of(), cfg);
		for (int i = 0; i <= 13; i++) {
			double px = i * 2.5; // 32.5m total over 13s
			WatcherSample sh = new WatcherSample("sh1", "ShadowGuy", 15.0, 70.0, true, px, 130.0, 0.0, px + 15.0, 130.0, 0.0, true, 0.0, 0.0, 0L, false);
			FailsafeEvent ev = watcher.sample(11_000L + i * 1_000L, List.of(sh), cfg);
			if (i < 12) {
				require(ev == null, "shadowing does not trigger before 12s (i=" + i + ")");
			} else if (i == 12) {
				require(ev != null && ev.getVerdict() == FailsafeVerdict.WARN
					&& "player_shadowing".equals(ev.getKind())
					&& FailsafeConfig.WATCHER_ANVIL_SOUND.equals(ev.getSoundOverride()),
					"trajectory shadowing triggers WARN with anvil sound at 12s and >= 25m travel");
			}
		}

		// AFK bystander: player does NOT move (0m travel) -> never triggers shadowing!
		watcher.reset(0L);
		watcher.sample(10_000L, List.of(), cfg);
		WatcherSample afk = new WatcherSample("afk1", "AfkGuy", 15.0, 70.0, true, 10.0, 130.0, 10.0, 25.0, 130.0, 10.0, true, 0.0, 0.0, 0L, false);
		for (int i = 0; i <= 20; i++) {
			require(watcher.sample(11_000L + i * 1_000L, List.of(afk), cfg) == null, "AFK stationary player never triggers shadowing");
		}

		// 4. Hovering observer (!onGround, |vy| < 0.08, height >= 2.5m for >= 3s) -> WARN + anvil!
		watcher.reset(0L);
		watcher.sample(10_000L, List.of(), cfg);
		WatcherSample hover = new WatcherSample("h1", "FlyingAdmin", 16.0, 80.0, true, 0.0, 130.0, 0.0, 16.0, 135.0, 0.0, false, 0.01, 5.0, 0L, false);
		require(watcher.sample(11_000L, List.of(hover), cfg) == null, "hover starts");
		require(watcher.sample(13_500L, List.of(hover), cfg) == null, "2.5s hover below 3s");
		FailsafeEvent hoverEv = watcher.sample(14_100L, List.of(hover), cfg);
		require(hoverEv != null && hoverEv.getVerdict() == FailsafeVerdict.WARN
			&& "hovering_observer".equals(hoverEv.getKind())
			&& FailsafeConfig.WATCHER_ANVIL_SOUND.equals(hoverEv.getSoundOverride()),
			"3s hovering observer triggers WARN with anvil sound");
	}

	private static void checkDisabledMasterSuppressesAll() {
		FailsafeConfig cfg = defaultConfig();
		cfg.enabled = false;
		FailsafeTracker tracker = new FailsafeTracker();
		WatcherTracker watcher = new WatcherTracker();
		ManaDryFireTracker mana = new ManaDryFireTracker();
		require(tracker.onServerRotation(1000L, 0.0f, 0.0f, 180.0f, 0.0f, false, cfg) == null, "disabled ignores rotation");
		require(tracker.onServerSlotSwap(1000L, 0, 8, false, cfg) == null, "disabled ignores slot swap");
		require(tracker.onScreenOpen("ChestScreen", cfg) == null, "disabled ignores screen");
		require(tracker.onPacketScreenOpen("container", "Chest", cfg) == null, "disabled ignores packet screen");
		require(tracker.onServerTeleport(1000L, 50.0, false, cfg) == null, "disabled ignores teleport");
		require(tracker.onServerVelocity(1000L, 2.0, 2.0, 2.0, false, cfg) == null, "disabled ignores velocity");
		require(mana.onChat(1000L, "Not enough mana!", cfg) == null, "disabled ignores mana chat");
		require(FailsafeChatRules.evaluate("[ADMIN] Plancke: hi", "TestPlayer", false, cfg) == null, "disabled ignores chat rules");
		require(watcher.sample(1000L, List.of(new WatcherSample("p1", "Bob", 5.0, 1.0, true)), cfg) == null, "disabled ignores watcher");
		require(watcher.sample(10000L, List.of(new WatcherSample("p1", "Bob", 5.0, 1.0, true)), cfg) == null, "disabled never alerts watcher");
	}

	private static void checkV2HookWiring() {
		try {
			String mixin = Files.readString(Path.of("src", "client", "java", "geiler", "addons", "client", "mixin", "ClientPacketListenerMixin.java"));
			String client = Files.readString(Path.of("src", "client", "kotlin", "geiler", "addons", "client", "GeilerAddonsClient.kt"));
			String macro = Files.readString(Path.of("src", "client", "kotlin", "geiler", "addons", "client", "macros", "tiki", "TikiMacro.kt"));
			require(mixin.contains("handleLookAt") && mixin.contains("beforeServerLookAt()") && mixin.contains("afterServerLookAt()"),
				"Mixin must hook ClientboundPlayerLookAtPacket");
			require(mixin.contains("handleSetEntityMotion") && mixin.contains("onServerVelocity(packet.id(), packet.movement())"),
				"Mixin must hook ClientboundSetEntityMotionPacket with 26.2 id()/movement()");
			require(mixin.contains("handleOpenScreen") && mixin.contains("handleOpenBook") && mixin.contains("handleOpenSignEditor")
				&& mixin.contains("onPacketScreenOpen("),
				"Mixin must hook packet-level container/book/sign opens");
			require(client.contains("MacroFailsafeHub.onActionBar(content)") && client.contains("MacroFailsafeHub.onChatMessage(content)"),
				"GeilerAddonsClient must dispatch ALLOW_GAME actionbar & chat to MacroFailsafeHub");
			require(macro.contains("override fun onFailsafeFreeze(") && macro.contains("override fun expectedMoveAnchor(")
				&& macro.contains("override fun isExpectingVelocity(") && macro.contains("override fun isUsingManaAbility("),
				"TikiMacro must implement all v2 MacroFailsafeHub.Listener hooks");
		} catch (java.io.IOException error) {
			throw new AssertionError("Could not read Failsafe v2 wiring sources", error);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
