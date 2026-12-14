package geiler.addons.client.module.impl;

import geiler.addons.client.entity.Nameplates;
import geiler.addons.client.location.Island;
import geiler.addons.client.slayer.SlayerPairingRules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline checks for bounded entity latching, nameplate-blip resilience, and rescan caches. */
public final class EntityLatchWorldChecks {
	private EntityLatchWorldChecks() {
	}

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		checkLabeledMobTrackerLatch();
		checkAshfangLatchesAndCaches();
		checkMobHighlightLatchAndRuleEdits();
		checkGoblinLatchAndRealPlayerFilter();
		checkMatriarchPearlCacheAndRouteGate();
	}

	private static void checkLabeledMobTrackerLatch() {
		LabeledMobTracker.LatchState<String> state = new LabeledMobTracker.LatchState<>(LabeledMobTracker.MAX_LATCHED);
		UUID bodyUuid = UUID.nameUUIDFromBytes("vanquisher-100".getBytes());
		UUID wrongUuid = UUID.nameUUIDFromBytes("other-100".getBytes());

		// Tall mob (Vanquisher height 3.5) with label above its head pairs cleanly via Nameplates.labelDistanceSqr + SlayerPairingRules.
		double tallDistSq = Nameplates.labelDistanceSqr(0, 70, 0, 3.5, 0, 74.2, 0);
		double bystanderDistSq = Nameplates.labelDistanceSqr(2.0, 70, 0, 1.8, 0, 74.2, 0);
		int picked = state.pickBody(101, List.of(
			new SlayerPairingRules.Candidate(50, bystanderDistSq),
			new SlayerPairingRules.Candidate(100, tallDistSq)
		), Set.of());
		require(picked == 100, "adjacent tall mob body pairs via labelDistanceSqr + SlayerPairingRules.pick");

		state.put(100, bodyUuid, 101, "ALERT");
		require(state.size() == 1 && state.contains(100), "latched body is stored");

		// Already-latched body 100 is not stolen by a second unlatched label; bystander 50 is picked instead.
		int secondPick = state.pickBody(202, List.of(
			new SlayerPairingRules.Candidate(100, 0.1),
			new SlayerPairingRules.Candidate(50, 2.0)
		), Set.of());
		require(secondPick == 50, "unlatched label skips already-latched body 100");

		// Dynamic tag refresh while label is live; keeps existing tag when label blips.
		state.get(100).setTag("SAFE");
		require("SAFE".equals(state.get(100).getTag()), "dynamic tag refreshes on live label");

		// Label-orphaned body can re-associate when its label entity ID is replaced.
		int reassociated = state.pickBody(303, List.of(
			new SlayerPairingRules.Candidate(100, 0.2),
			new SlayerPairingRules.Candidate(50, 1.5)
		), Set.of(100));
		require(reassociated == 100, "label-orphaned body may re-pair with replacement label");

		// Prune drops UUID-mismatched / dead bodies, keeps live UUID-matched ones.
		state.put(200, UUID.randomUUID(), 201, "KEEP");
		state.prune((id, entry) -> (id == 100 && entry.getBodyUuid().equals(wrongUuid))
			|| (id == 200 && !entry.getBodyUuid().equals(wrongUuid)));
		require(!state.contains(100) && state.contains(200), "UUID mismatch prunes body 100 while keeping body 200");

		// Bounded cap 512 evicts eldest on overflow, and clear() empties all latches.
		state.clear();
		require(state.size() == 0, "clear empties tracker latches");
		for (int i = 0; i < LabeledMobTracker.MAX_LATCHED + 25; i++) {
			state.put(i, UUID.randomUUID(), i + 1000, "TAG");
		}
		require(state.size() == LabeledMobTracker.MAX_LATCHED, "tracker latch is bounded at 512");
		require(!state.contains(0) && state.contains(LabeledMobTracker.MAX_LATCHED + 24), "oldest latch evicted first");
		state.clear();
		require(state.size() == 0, "clear resets bounded tracker latch");
	}

	private static void checkAshfangLatchesAndCaches() {
		// Boss latch: holds across label miss while alive with matching UUID, drops on dead/mismatch/clear.
		AshfangHelperModule.BossLatch bossLatch = new AshfangHelperModule.BossLatch();
		UUID bossUuid = UUID.randomUUID();
		UUID otherUuid = UUID.randomUUID();
		bossLatch.latch(77, bossUuid);
		Object liveBoss = new Object();
		require(bossLatch.resolve((id, uuid) -> id == 77 && uuid.equals(bossUuid) ? liveBoss : null) == liveBoss,
			"boss stays latched when live and UUID matches");
		require(bossLatch.resolve((id, uuid) -> id == 77 && uuid.equals(otherUuid) ? liveBoss : null) == null
			&& bossLatch.getEntityId() == -1 && bossLatch.getEntityUuid() == null,
			"UUID mismatch or dead boss drops boss latch");
		bossLatch.latch(88, bossUuid);
		bossLatch.clear();
		require(bossLatch.getEntityId() == -1 && bossLatch.getEntityUuid() == null, "boss latch clears on reset");

		// Stand head cache (cap 512): caches ORB/SOUL/NONE and invalidates on headRef or UUID change.
		AshfangHelperModule.StandHeadCache standCache = new AshfangHelperModule.StandHeadCache(AshfangHelperModule.MAX_SEEN);
		UUID standUuid = UUID.randomUUID();
		Object emptyHead = new Object();
		Object orbHead = new Object();
		AtomicInteger headDecodes = new AtomicInteger();

		require(standCache.classify(1, standUuid, emptyHead, () -> {
			headDecodes.incrementAndGet();
			return AshfangHelperModule.StandHeadCache.Kind.NONE;
		}) == AshfangHelperModule.StandHeadCache.Kind.NONE, "non-matching stand negative-cached");
		require(standCache.classify(1, standUuid, emptyHead, () -> {
			headDecodes.incrementAndGet();
			return AshfangHelperModule.StandHeadCache.Kind.ORB;
		}) == AshfangHelperModule.StandHeadCache.Kind.NONE, "unchanged headRef hits negative cache without decoding");
		require(headDecodes.get() == 1, "negative cache avoids repeat head decode");

		require(standCache.classify(1, standUuid, orbHead, () -> {
			headDecodes.incrementAndGet();
			return AshfangHelperModule.StandHeadCache.Kind.ORB;
		}) == AshfangHelperModule.StandHeadCache.Kind.ORB, "changed headRef invalidates negative cache");
		require(headDecodes.get() == 2, "headRef change triggers one re-decode");

		require(standCache.classify(1, UUID.randomUUID(), orbHead, () -> {
			headDecodes.incrementAndGet();
			return AshfangHelperModule.StandHeadCache.Kind.SOUL;
		}) == AshfangHelperModule.StandHeadCache.Kind.SOUL, "UUID change invalidates stand cache");

		for (int i = 0; i < AshfangHelperModule.MAX_SEEN + 40; i++) {
			standCache.classify(1000 + i, UUID.randomUUID(), emptyHead, () -> AshfangHelperModule.StandHeadCache.Kind.NONE);
		}
		require(standCache.size() == AshfangHelperModule.MAX_SEEN, "stand cache is bounded at 512");
		standCache.clear();
		require(standCache.size() == 0, "stand cache clears on reset");

		// shouldHide cache (cap 1024): keys on (entityId, uuid, nameRef, headRef, fullName, settingsMask).
		AshfangHelperModule.HideDecisionCache hideCache = new AshfangHelperModule.HideDecisionCache(AshfangHelperModule.MAX_HIDE_CACHE);
		Object nameRef = new Object();
		Object newNameRef = new Object();
		AtomicInteger hideEvals = new AtomicInteger();
		require(hideCache.getOrCompute(10, standUuid, nameRef, emptyHead, false, 0b111, () -> {
			hideEvals.incrementAndGet();
			return true;
		}), "first shouldHide computes and caches");
		require(hideCache.getOrCompute(10, standUuid, nameRef, emptyHead, false, 0b111, () -> {
			hideEvals.incrementAndGet();
			return false;
		}), "unchanged refs hit shouldHide cache");
		require(hideEvals.get() == 1, "shouldHide cache prevents re-evaluation when unchanged");

		require(!hideCache.getOrCompute(10, standUuid, newNameRef, emptyHead, false, 0b111, () -> {
			hideEvals.incrementAndGet();
			return false;
		}), "changed nameRef invalidates shouldHide cache");
		require(hideCache.getOrCompute(10, standUuid, newNameRef, orbHead, false, 0b111, () -> {
			hideEvals.incrementAndGet();
			return true;
		}), "changed headRef invalidates shouldHide cache");
		require(!hideCache.getOrCompute(10, standUuid, newNameRef, orbHead, true, 0b010, () -> {
			hideEvals.incrementAndGet();
			return false;
		}), "changed settingsMask/fullName invalidates shouldHide cache");
		require(hideEvals.get() == 4, "each key component change recomputes once");

		for (int i = 0; i < AshfangHelperModule.MAX_HIDE_CACHE + 50; i++) {
			hideCache.getOrCompute(2000 + i, UUID.randomUUID(), nameRef, emptyHead, false, 0b111, () -> false);
		}
		require(hideCache.size() == AshfangHelperModule.MAX_HIDE_CACHE, "shouldHide cache is bounded at 1024");
		hideCache.clear();
		require(hideCache.size() == 0, "shouldHide cache clears on disable/world change");
	}

	private static void checkMobHighlightLatchAndRuleEdits() {
		MobHighlight rule = new MobHighlight(99);
		rule.matchText().setValue("Zealot");
		rule.islands().get(Island.THE_END).setValue(true);
		require(!rule.syncRuleConfig(), "initial rule config establishes baseline without clearing");

		UUID zealotUuid = UUID.randomUUID();
		rule.latchBody(10, zealotUuid, 11);
		require(rule.isLatchedBody(10, zealotUuid), "matched body is latched by ID and UUID");
		require(rule.isLatchedLabel(11), "matched label is tracked to skip re-pairing");
		require(!rule.isLatchedBody(10, UUID.randomUUID()), "UUID mismatch does not match latch");

		// Prune removes dead/UUID-mismatched bodies while keeping live ones.
		UUID secondUuid = UUID.randomUUID();
		rule.latchBody(20, secondUuid, 21);
		rule.pruneLatchedBodies((id, uuid) -> id == 10 && uuid.equals(zealotUuid));
		require(rule.latchedCount() == 1 && rule.isLatchedBody(10, zealotUuid) && !rule.isLatchedBody(20, secondUuid),
			"pruning drops dead body 20 and retains live body 10");

		// Editing matchText clears latched bodies.
		rule.matchText().setValue("Enderman");
		require(rule.syncRuleConfig() && rule.latchedCount() == 0 && !rule.isLatchedLabel(11),
			"editing matchText invalidates latched bodies");

		// Editing matchName clears latched bodies.
		rule.latchBody(10, zealotUuid, 11);
		rule.matchName().setValue(false);
		require(rule.syncRuleConfig() && rule.latchedCount() == 0, "editing matchName invalidates latched bodies");

		// Toggling an island clears latched bodies.
		rule.latchBody(10, zealotUuid, 11);
		rule.islands().get(Island.HUB).setValue(true);
		require(rule.syncRuleConfig() && rule.latchedCount() == 0, "toggling island invalidates latched bodies");

		// Cap 512 and clearMatches().
		for (int i = 0; i < MobHighlight.MAX_LATCHED + 30; i++) {
			rule.latchBody(100 + i, UUID.randomUUID(), -1);
		}
		require(rule.latchedCount() == MobHighlight.MAX_LATCHED, "MobHighlight latch is bounded at 512");
		rule.clearMatches();
		require(rule.latchedCount() == 0, "clearMatches resets MobHighlight latches");
	}

	private static void checkGoblinLatchAndRealPlayerFilter() {
		// Real player (v4 UUID Player) is excluded; NPC goblin (non-v4 Player) and Iron Golem Superprotectron (v4 non-Player) are eligible.
		UUID realPlayerV4 = UUID.randomUUID(); // version 4
		UUID npcGoblinV2 = new UUID(0x1234567890ABL, 0x2000L << 48); // version 0/2 != 4
		require(!GoblinHighlighterModule.isEligibleBody(false, false, true, realPlayerV4, false),
			"real player nearby cannot steal goblin highlight");
		require(GoblinHighlighterModule.isEligibleBody(false, false, true, npcGoblinV2, false),
			"Hypixel NPC goblin player model is eligible");
		require(GoblinHighlighterModule.isEligibleBody(false, false, false, realPlayerV4, false),
			"non-player mob (Superprotectron Iron Golem) is eligible even with v4 UUID");
		require(!GoblinHighlighterModule.isEligibleBody(false, false, true, npcGoblinV2, true),
			"already-latched goblin body is excluded from re-pairing");
		require(!GoblinHighlighterModule.isEligibleBody(true, false, false, npcGoblinV2, false),
			"armor stand is excluded as body");
		require(!GoblinHighlighterModule.isEligibleBody(false, true, true, npcGoblinV2, false),
			"local player is excluded as body");
		require(GoblinHighlighterModule.isUnderLabel(0.2, 2.2, -0.3), "a body right under its label is paired");
		require(!GoblinHighlighterModule.isUnderLabel(2.0, 2.2, 0.0), "a neighbour two blocks to the side is not paired");
		require(!GoblinHighlighterModule.isUnderLabel(0.0, -1.0, 0.0), "a mob above the label is not paired");

		GoblinHighlighterModule.GoblinLatch latch = new GoblinHighlighterModule.GoblinLatch(GoblinHighlighterModule.MAX_LATCHED);
		latch.latch(55, npcGoblinV2, 56, false);
		latch.latch(65, realPlayerV4, 66, true);
		require(latch.size() == 2 && latch.containsBody(55) && latch.containsBody(65), "goblin and raid bodies latched");
		latch.prune((id, entry) -> id == 55 && entry.getBodyUuid().equals(npcGoblinV2));
		require(latch.size() == 1 && latch.containsBody(55) && !latch.containsBody(65),
			"goblin latch drops dead/removed bodies and keeps live UUID-matched ones");
		latch.clear();
		require(latch.size() == 0, "reset clears goblin latches");
	}

	private static void checkMatriarchPearlCacheAndRouteGate() {
		MatriarchHelperModule.PearlLatchCache cache = new MatriarchHelperModule.PearlLatchCache(MatriarchHelperModule.MAX_CACHE);
		UUID standUuid = UUID.randomUUID();
		UUID slimeUuid = UUID.randomUUID();
		Object nonPearlHead = new Object();
		Object pearlHead = new Object();
		AtomicInteger headChecks = new AtomicInteger();

		// Non-pearl stand is negative-cached on unchanged (uuid, headRef).
		require(!cache.needsSlimeCheck(1, standUuid, nonPearlHead, () -> {
			headChecks.incrementAndGet();
			return false;
		}), "non-pearl stand needs no slime check");
		require(!cache.needsSlimeCheck(1, standUuid, nonPearlHead, () -> {
			headChecks.incrementAndGet();
			return true;
		}), "unchanged non-pearl stand hits negative cache");
		require(headChecks.get() == 1, "negative-cached stand does not re-decode skull texture");

		// Changing headRef to pearlHead invalidates negative cache and allows linking slime.
		require(cache.needsSlimeCheck(1, standUuid, pearlHead, () -> {
			headChecks.incrementAndGet();
			return true;
		}), "pearl-headed stand checks for slime");
		cache.linkSlime(1, 500, slimeUuid);
		require(cache.pearlCount() == 1, "Heavy Pearl slime is latched");
		require(!cache.needsSlimeCheck(1, standUuid, pearlHead, () -> {
			headChecks.incrementAndGet();
			return true;
		}), "already-linked pearl stand skips repeat slime bounding-box check");

		// Prune removes dead slime, causing stand to require slime check again if still present.
		cache.prunePearls((id, uuid) -> false);
		require(cache.pearlCount() == 0, "dead slime is pruned");
		require(cache.needsSlimeCheck(1, standUuid, pearlHead, () -> true), "unlinked pearl stand can re-check");

		// Bounded cap 512 on negative cache.
		for (int i = 0; i < MatriarchHelperModule.MAX_CACHE + 25; i++) {
			cache.needsSlimeCheck(100 + i, UUID.randomUUID(), nonPearlHead, () -> false);
		}
		require(cache.standCacheCount() == MatriarchHelperModule.MAX_CACHE, "stand negative cache is bounded at 512");
		cache.clear();
		require(cache.standCacheCount() == 0 && cache.pearlCount() == 0, "reset clears Matriarch caches");

		// RouteGate: only recompute when latched pearl set changes or player moves > 1.5 blocks.
		MatriarchHelperModule.RouteGate gate = new MatriarchHelperModule.RouteGate();
		Object graph = new Object();
		Map<Integer, UUID> pearls = new HashMap<>();
		pearls.put(500, slimeUuid);
		require(gate.needsRecompute(pearls, 10.0, 64.0, 20.0, 0, graph), "initial scan computes route");
		gate.record(pearls, 10.0, 64.0, 20.0, 0, graph);

		require(!gate.needsRecompute(Map.of(500, slimeUuid), 11.0, 64.0, 20.5, 0, graph),
			"movement <= 1.5 blocks (dist ~1.12) skips route recomputation");
		require(gate.needsRecompute(Map.of(500, slimeUuid), 11.6, 64.0, 20.0, 0, graph),
			"movement > 1.5 blocks triggers route recomputation");

		pearls.put(501, UUID.randomUUID());
		require(gate.needsRecompute(pearls, 10.0, 64.0, 20.0, 0, graph),
			"changed pearl set triggers route recomputation even at same position");
		gate.clear();
		require(gate.needsRecompute(Map.of(500, slimeUuid), 10.0, 64.0, 20.0, 0, graph),
			"cleared route gate recomputes on next scan");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("EntityLatchWorldChecks: " + message);
	}
}
