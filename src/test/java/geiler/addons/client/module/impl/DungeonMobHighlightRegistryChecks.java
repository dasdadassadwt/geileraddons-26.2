package geiler.addons.client.module.impl;

import geiler.addons.client.module.impl.DungeonMobHighlightRegistry.Entry;
import geiler.addons.client.module.impl.DungeonMobHighlightRegistry.Kind;
import geiler.addons.client.module.impl.DungeonMobHighlightRegistry.LiveStatus;
import geiler.addons.client.module.impl.DungeonMobHighlightRegistry.RenderGroup;

import java.util.List;
import java.util.UUID;

/** Offline checks for latched dungeon mob highlights, nameplate survival, tall-mob pairing, and single-group rendering. */
public final class DungeonMobHighlightRegistryChecks {
	private DungeonMobHighlightRegistryChecks() { }

	public static void run() {
		checkLatchedSurvivalAndPromotions();
		checkUuidReentryAndDeathEviction();
		checkEntityIdReuseAndBounds();
		checkSingleRenderGroupPrecedence();
		checkTallMobSpatialPairingAndCaching();
	}

	private static void checkLatchedSurvivalAndPromotions() {
		DungeonMobHighlightRegistry registry = new DungeonMobHighlightRegistry();
		UUID mobId = UUID.randomUUID();
		Entry first = registry.latch(100, mobId, Kind.STARRED, true, "Starred Mob");
		check(first != null && registry.isLatched(100) && first.kind() == Kind.STARRED && first.starred(),
			"a newly confirmed starred mob latches onto its body entity ID and UUID");

		// A later higher-priority classification (miniboss) upgrades without losing star state.
		Entry promoted = registry.latch(100, mobId, Kind.MINIBOSS, false, "Lost Adventurer");
		check(promoted != null && promoted.kind() == Kind.MINIBOSS && promoted.starred()
			&& "Lost Adventurer".equals(promoted.label()),
			"miniboss promotion upgrades the kind while keeping previously observed star evidence");

		// A lower-priority or unstarred update never downgrades a latched mob.
		Entry kept = registry.latch(100, mobId, Kind.STARRED, false, "Starred Mob");
		check(kept != null && kept.kind() == Kind.MINIBOSS && kept.starred()
			&& "Lost Adventurer".equals(kept.label()),
			"lower-priority updates never downgrade a latched miniboss or drop its star flag");

		// Ignoring an ArmorStand nameplate removal leaves the living mob untouched.
		registry.recordNameplateRemovalIgnored();
		check(registry.isLatched(100) && registry.liveCount() == 1
			&& registry.diagnostics().contains("ignoredStandRemovals=1"),
			"nameplate removal does not evict a living latched mob");
	}

	private static void checkUuidReentryAndDeathEviction() {
		DungeonMobHighlightRegistry registry = new DungeonMobHighlightRegistry();
		UUID trackingMob = UUID.randomUUID();
		registry.latch(200, trackingMob, Kind.STARRED, true, "Skeleton Master");

		// Entity leaves Hypixel tracking range while alive: hide live box, keep UUID for re-entry.
		check(registry.onBodyRemoved(200, false) && !registry.isLatched(200) && registry.knownUuidCount() == 1,
			"non-dead removal drops the live highlight but keeps the UUID for re-entry");

		// Entity re-enters tracking range (even with a different entity ID): immediately re-latches.
		Entry reentered = registry.onEntitySpawn(255, trackingMob);
		check(reentered != null && reentered.entityId() == 255 && reentered.uuid().equals(trackingMob)
			&& reentered.kind() == Kind.STARRED && reentered.starred()
			&& registry.isLatched(255) && registry.diagnostics().contains("reentries=1"),
			"re-entering tracking range immediately re-latches by UUID without waiting for a nameplate");

		// Confirmed death clears both live state and UUID memory.
		registry.prune(entry -> entry.entityId() == 255 ? LiveStatus.DEAD : LiveStatus.ALIVE);
		check(!registry.isLatched(255) && registry.liveCount() == 0 && registry.knownUuidCount() == 0
			&& registry.onEntitySpawn(260, trackingMob) == null,
			"a dead mob is purged from both live tracking and UUID re-entry memory");
	}

	private static void checkEntityIdReuseAndBounds() {
		DungeonMobHighlightRegistry registry = new DungeonMobHighlightRegistry();
		UUID oldMob = UUID.randomUUID();
		UUID newMob = UUID.randomUUID();
		registry.latch(300, oldMob, Kind.SHADOW_ASSASSIN, false, "Shadow Assassin");

		// Server reuses entity ID 300 for a different mob UUID: stale SA identity is replaced cleanly.
		Entry replaced = registry.latch(300, newMob, Kind.STARRED, true, "Crypt Dreadlord");
		check(replaced != null && replaced.uuid().equals(newMob) && replaced.kind() == Kind.STARRED
			&& !replaced.fullShadowAssassin() && registry.liveCount() == 1,
			"reusing an entity ID for a different UUID never leaks the previous mob's highlight class");

		// Prune drops missing/mismatched live entries without crashing.
		registry.prune(entry -> LiveStatus.MISSING_OR_MISMATCH);
		check(registry.liveCount() == 0 && registry.knownUuidCount() == 2,
			"missing or UUID-mismatched entries drop from live rendering safely");

		// Respect bounded cap.
		registry.clear();
		for (int i = 0; i < DungeonMobHighlightRegistry.MAX_LIVE + 32; i++) {
			registry.latch(1000 + i, UUID.randomUUID(), Kind.STARRED, true, "Mob");
		}
		check(registry.liveCount() == DungeonMobHighlightRegistry.MAX_LIVE
			&& registry.knownUuidCount() == DungeonMobHighlightRegistry.MAX_KNOWN_UUIDS,
			"live and UUID maps stay bounded at 512 entries");
	}

	private static void checkSingleRenderGroupPrecedence() {
		// Starred minibosses draw only as MINIBOSS when Minibosses are enabled (never double-drawn as STARRED).
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.MINIBOSS, true, true, true, false, true, true)
			== RenderGroup.MINIBOSS,
			"starred miniboss renders in MINIBOSS group only when Minibosses are enabled");
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.MINIBOSS, true, true, true, true, true, true)
			== RenderGroup.MINIBOSS,
			"starred miniboss passes Only Starred Minibosses filter");
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.MINIBOSS, false, true, true, true, true, true) == null,
			"unstarred ordinary miniboss is filtered out when Only Starred Minibosses is on");
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.MINIBOSS, true, true, false, false, true, true)
			== RenderGroup.STARRED,
			"starred miniboss falls back to STARRED when Minibosses are turned off");

		// Shadow Assassin stays exempt from Only Starred Minibosses and never falls back to STARRED.
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.SHADOW_ASSASSIN, false, true, true, true, true, true)
			== RenderGroup.MINIBOSS,
			"unstarred Shadow Assassin stays visible in MINIBOSS even with Only Starred Minibosses enabled");
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.SHADOW_ASSASSIN, true, true, false, false, true, true) == null,
			"Shadow Assassin is hidden when Minibosses are disabled");

		// Fels render only in FEL group when starred and enabled.
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.FEL, true, true, true, false, true, true) == RenderGroup.FEL
			&& DungeonMobHighlightRegistry.resolveRenderGroup(Kind.FEL, false, true, true, false, true, true) == null
			&& DungeonMobHighlightRegistry.resolveRenderGroup(Kind.FEL, true, true, true, false, false, true) == null,
			"starred Fels render exclusively in the FEL group and respect toggles");

		// Ordinary starred mobs render in STARRED only.
		check(DungeonMobHighlightRegistry.resolveRenderGroup(Kind.STARRED, true, true, true, false, true, true)
			== RenderGroup.STARRED
			&& DungeonMobHighlightRegistry.resolveRenderGroup(Kind.STARRED, true, false, true, false, true, true) == null,
			"ordinary starred mobs follow the Starred Group toggle");
	}

	private static void checkTallMobSpatialPairingAndCaching() {
		// Enderman / Fel is 2.9 blocks tall; its nameplate sits ~3.1 blocks above feet (dy^2 = 9.61 > 9.0!).
		// Using full vertical hitbox span (labelDistanceSqr) resolves it cleanly.
		var tallFelLabel = new DungeonStarredMobTracker.LabelPosition(10.0, 73.1, 10.0);
		var tallFel = new DungeonStarredMobTracker.BodyCandidate(700, 10.0, 70.0, 10.0);
		var resolvedTall = DungeonStarredMobTracker.resolveSpatialBodyId(tallFelLabel, List.of(tallFel), id -> 2.9);
		check(resolvedTall.bodyId() == 700 && !resolvedTall.ambiguous(),
			"tall 2.9-block Fel resolves spatially when distance uses its vertical hitbox span");

		// Once spatially paired, the tracker caches the resolved bodyId so a passerby on a later tick
		// does not cause ambiguity flicker on the stationary mob!
		Object world = new Object();
		DungeonStarredMobTracker tracker = new DungeonStarredMobTracker();
		tracker.onNameplateMetadata(world, 62, "[Lv 100] ✯ Skeleton Master 80,000❤");
		var firstPass = tracker.resolveLoadedBodies(
			id -> id == 700 || id == 701,
			id -> id == 62 ? new DungeonStarredMobTracker.LabelPosition(10.0, 72.2, 10.0) : null,
			List.of(new DungeonStarredMobTracker.BodyCandidate(700, 10.0, 70.0, 10.0)),
			id -> 2.0);
		check(firstPass.size() == 1 && firstPass.getFirst().bodyId() == 700,
			"initial spatial fallback pairs the stationary mob");

		// On the next tick, another mob walks right beside it (previously caused ambiguity rejection & flicker).
		var withPasserby = tracker.resolveLoadedBodies(
			id -> id == 700 || id == 701,
			id -> id == 62 ? new DungeonStarredMobTracker.LabelPosition(10.0, 72.2, 10.0) : null,
			List.of(
				new DungeonStarredMobTracker.BodyCandidate(700, 10.0, 70.0, 10.0),
				new DungeonStarredMobTracker.BodyCandidate(701, 10.1, 70.0, 10.0)),
			id -> 2.0);
		check(withPasserby.size() == 1 && withPasserby.getFirst().bodyId() == 700,
			"cached spatial pairing stays locked onto the stationary mob when another mob walks beside it");

		// Removing the nameplate no longer tells the caller to evict the living mob body.
		check(tracker.onEntityRemoved(62).isEmpty() && tracker.trackedNameplates() == 0,
			"removing an ArmorStand nameplate clears only the nameplate entry and leaves the living mob intact");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException(message);
	}
}
