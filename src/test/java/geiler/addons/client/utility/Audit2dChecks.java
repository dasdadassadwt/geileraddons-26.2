package geiler.addons.client.utility;

import geiler.addons.client.kuudra.KuudraRules;
import geiler.addons.client.profileviewer.PvLevels;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Audit 2026-12-01 batch 2D: standalone Medium bugs M-32..M-62 (M-47 was done in 1C) and the decisions Q-06, Q-07,
 * Q-11, Q-12, Q-13, Q-16. Pure rules are checked by behavior here or in their own *Checks (Mineshaft, AutoCroesus,
 * Price, DeviceSim, TermSim, SecretClicked, ContainerKeybind); client-only fixes are pinned by source.
 */
public final class Audit2dChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private Audit2dChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkRules();
		checkSourcePins();
	}

	private static void checkRules() {
		// M-55: xp below the first tier (or negative) is no tier, not an index of -1
		require(PvLevels.treeProgress(-5L, false) == 0.0 && PvLevels.treeProgress(-5L, true) == 0.0, "tree progress below tier 1 is 0");
		// Q-07: party "No ...!" calls and pre-spot filtering
		require(Integer.valueOf(5).equals(KuudraRules.missingPre("Party > [MVP+] Someone: No Equals!"))
			&& Integer.valueOf(2).equals(KuudraRules.missingPre("Party > Someone: NoxCannon!"))
			&& Integer.valueOf(3).equals(KuudraRules.missingPre("Party > [VIP] A_b: No Square!")), "no-pre calls map to pre numbers");
		require(KuudraRules.missingPre("Guild > Someone: No Equals!") == null && KuudraRules.missingPre("Party > Someone: no equals") == null,
			"other lines are no call");
		require(KuudraRules.pearlSpotShown(null, null, null) && KuudraRules.pearlSpotShown(null, 3, null)
			&& !KuudraRules.pearlSpotShown(null, 3, 3) && KuudraRules.pearlSpotShown(null, 3, 5), "hideForPre hides only for that pre");
		require(!KuudraRules.pearlSpotShown(6, null, null) && KuudraRules.pearlSpotShown(6, null, 6) && !KuudraRules.pearlSpotShown(6, null, 1),
			"a pre spot shows only when that pre is missing");
	}

	private static void checkSourcePins() throws IOException {
		require(read(KT + "macros/pathing/Terrain.kt").contains("if (!expectedY.isFinite()) return Double.NaN"), "M-32 surfaceUnder guards NaN");
		require(read(KT + "macros/pathing/Path.kt").contains("if (y.isFinite()) terrain.sideRoom("), "M-32 lead-in room skips NaN floors");
		require(read(KT + "module/ModuleKeybindManager.kt").contains("for (script in macro.scripts())"), "M-34 conflicts check every macro script");
		require(read(KT + "module/impl/CarnivalModule.kt").contains("if (CarnivalStore.mayorFetching()) return"), "M-36 reminder waits for the mayor fetch");
		String critter = read(KT + "module/impl/CritterAlertsModule.kt");
		require(critter.indexOf("!s.tradeOffer.value()) return") != critter.lastIndexOf("!s.tradeOffer.value()) return"),
			"M-37 both trade alerts follow Hunter Trade Alert");
		require(read(KT + "module/impl/CroesusModule.kt").contains("&& !wasOver) PlayerAlerts.alert("), "M-38 chest limit warns once");
		String esp = read(KT + "module/impl/DungeonMobEspModule.kt");
		require(!esp.contains("player!!.distanceToSqr"), "M-39 no player!! in the HUD path");
		require(read(KT + "module/impl/ForagingHighlightsModule.kt").contains("if (!state.`is`(block)) continue"), "M-41 harvested blocks draw no box");
		require(read(KT + "module/impl/KingRelicModule.kt").contains("if (current == null) placeTick = -1"), "M-42 relic timing re-arms");
		require(read(KT + "module/impl/MiningSolversModule.kt").contains("override fun hudIslands(): Set<Island> = DWARVEN_ONLY"), "M-43 Dwarven Mines only");
		require(read(KT + "module/impl/MineshaftTimerModule.kt").contains("timer.abort()"), "M-44 disconnect aborts the visit");
		require(read(KT + "module/impl/PartyFinderStatsModule.kt").contains("if (AutoKickModule.INSTANCE.wantsData()) return"), "M-45 Auto Kick keeps the scan");
		require(read(KT + "module/impl/PartyCommandsModule.kt").contains("form.block.setValue(stored)"), "M-46 Blocklist switch follows the store");
		String pov = read(KT + "module/impl/SpiritLeapPovRenderer.kt") + read(KT + "module/impl/SpiritLeapPovFeedRender.kt")
			+ read(KT + "module/impl/SpiritLeapPovProfile.kt");
		require(pov.contains("gameRenderState.optionsRenderState.bobView = false") && pov.contains("gameRenderState.optionsRenderState.bobView = previousBobView"),
			"Q-13 view bob is off during the POV pass and restored after");
		require(pov.contains("if (sodiumTargetAdapterVerified) {") && pov.contains("clearFeedSelection(candidateFeed)"), "M-48 verified Sodium check frees its targets");
		String terminal = read(KT + "module/impl/TerminalSolverModule.kt");
		require(!terminal.contains("slot == 43") && terminal.contains("SOLVED_BY_SERVER_UPDATE"), "M-49 solves are detected without prediction");
		require(read(KT + "module/impl/VampireSlayerModule.kt").contains("iceShown = iceDue && (iceShown || iceTitled)"), "M-50 ice is only shown once really titled");
		require(read(KT + "module/impl/StorageOverlayModule.kt").contains("livePage(card.stacks).matches(filter)"), "M-51 open page searches live slots");
		require(read(KT + "module/impl/ThirdPersonCameraModule.kt").contains("Math.min(90.0f - vanillaPitch,"), "M-52 free-look clamps the sum");
		require(read(KT + "presentation/PlayerNameGradientRenderState.kt").contains("(MARKER_PREFIX shl 16) or"), "M-53 markers stay in their block");
		require(read(KT + "profileviewer/ProfileViewerScreen.kt").contains("loadingName == null &&"), "M-56 resize does not refire the lookup");
		String rename = read(KT + "rename/RenameScreen.kt");
		require(rename.contains("working.icon, MAX_LONG_FIELD)") && rename.contains("lore.setCharacterLimit(MAX_LONG_FIELD)"), "M-57 lore and icon take 4096 characters");
		require(read(KT + "slayer/SlayerBossTracker.kt").contains("nearby.sortedBy { it.distanceToSqr(player) }"), "M-59 nearest entities first");
		require(read(KT + "scoreboard/ScoreboardHudElement.kt").contains("override fun previewWidth("), "M-60 live and preview sizes differ");
		String textPanel = read(KT + "hud/TextLinesPanel.kt");
		require(textPanel.contains("widthOf(font!!, previewRows())") && textPanel.contains("heightOf(font!!, previewRows())")
			&& textPanel.contains("draw(graphics, font, x, y, previewRows())"), "Move Elements box matches the rows drawn in it");
		require(read(KT + "module/impl/BazaarModule.kt").contains("fixedCorner = true"), "Bazaar panel stays put as orders change");
		String panorama = read(KT + "render/PanoramaRenderer.kt");
		require(panorama.contains("if (desertFailure != null) return false") && panorama.contains("if (fluidFailure != null) return false"), "M-61 per-scene failures");
		require(read(KT + "dungeon/SecretClickedFeedback.kt").contains("SecretClickedModule.feedbackWindowMillis.value()")
			&& read(KT + "dungeon/SecretClickedFeedback.kt").contains("SecretClickedModule.allowSecretBlocksInBoss.value()"), "Q-06 settings are read");
		require(read(KT + "module/impl/KuudraModules.kt").contains("KuudraRules.pearlSpotShown(spot.pre, spot.hideForPre, missing)"), "Q-07 pearl spots filter by pre");
	}

	private static String read(String path) throws IOException {
		return Files.readString(Path.of(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
