package geiler.addons.client.module.impl;

import geiler.addons.client.dojo.DojoSession;
import geiler.addons.client.entity.Nameplates;
import geiler.addons.client.hunting.Critter;
import geiler.addons.client.hunting.CritterSpecies;
import geiler.addons.client.slayer.SlayerPairingRules;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Offline checks for bounded entity latching, pairing, and frame-cache reuse in Dojo, Safari, Sparkling, and Hideyho. */
public final class EntityLatchSafariDojoChecks {
	private EntityLatchSafariDojoChecks() {
	}

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		checkDojoZombieLatch();
		checkCritterLatchAndPairing();
		checkFrameMarkerCache();
		checkSparklingLatchAndAnnouncements();
		checkHideyhoLatch();
		System.out.println("Entity latch Safari & Dojo checks passed");
	}

	private static void checkDojoZombieLatch() {
		var latch = new DojoSession.ZombieTagLatch();
		require(!latch.latch(10, null) && !latch.latch(10, "   "),
			"Dojo latch ignores missing or blank nameplates until the tag arrives");
		require(latch.latch(10, "  -12  "), "Dojo latch stores trimmed tag once nameplate arrives");
		require("-12".equals(latch.tag(10)) && latch.contains(10), "latched Dojo tag is readable by entity id");
		require(!latch.latch(10, "+5"), "already latched Dojo zombie keeps its latched tag");

		require(latch.latch(11, "Iron"), "second Dojo zombie latches");
		require(latch.remove(10) && !latch.contains(10), "onEntityUnload prunes unloaded Dojo zombie");
		latch.pruneDead(id -> id == 11);
		require(latch.size() == 0, "dead Dojo zombies are pruned on tick");

		for (int i = 0; i < 300; i++) {
			latch.latch(1000 + i, "+" + i);
		}
		require(latch.size() == 256, "Dojo zombie latch is bounded at 256 entries, was " + latch.size());
		require(!latch.contains(1000) && latch.contains(1299), "Dojo zombie latch evicts oldest entries FIFO");

		latch.clear();
		require(latch.size() == 0, "world change / reset clears Dojo zombie latch");
	}

	private static void checkCritterLatchAndPairing() {
		Critter rockmite = CritterSpecies.byName("Rockmite");
		Critter bloodbat = CritterSpecies.byName("Bloodbat");
		require(rockmite != null && bloodbat != null, "expected Safari species fixtures");

		var latch = new CritterSafari.CritterLatch();
		UUID bodyUuid = UUID.randomUUID();
		latch.latch(100, bodyUuid, 101, rockmite, true);
		CritterSafari.LatchedCritter hit = latch.get(101);
		require(hit != null && hit.getBodyId() == 100 && bodyUuid.equals(hit.getBodyUuid())
			&& hit.getLabelId() == 101 && hit.getSpecies() == rockmite && hit.getSparkling(),
			"Critter latch retains (bodyId, bodyUuid, labelId, species, sparkling)");

		latch.prune(entry -> entry.getBodyId() == 100);
		require(latch.size() == 0, "Critter latch prunes dead/mismatched entries");

		for (int i = 0; i < 600; i++) {
			latch.latch(2000 + i, UUID.randomUUID(), 3000 + i, bloodbat, false);
		}
		require(latch.size() == 512, "Critter latch is bounded at 512 entries, was " + latch.size());
		require(latch.get(3000) == null && latch.get(3599) != null, "Critter latch evicts oldest entries FIFO");

		latch.clear();
		require(latch.size() == 0, "Critter latch clears on world change / reset");

		// Unlatched pairing via Nameplates.labelDistanceSqr + SlayerPairingRules.pick
		double labelX = 10.0;
		double labelY = 67.2;
		double labelZ = 10.0;
		double dAdjacent = Nameplates.labelDistanceSqr(10.0, 65.0, 10.0, 2.0, labelX, labelY, labelZ);
		double dCloserOther = Nameplates.labelDistanceSqr(10.0, 66.0, 10.0, 1.2, labelX, labelY, labelZ);
		require(dAdjacent <= 9.0 && dCloserOther <= 9.0, "both candidates are inside pairing radius");
		int picked = SlayerPairingRules.pick(101, -1, List.of(
			new SlayerPairingRules.Candidate(50, dCloserOther),
			new SlayerPairingRules.Candidate(100, dAdjacent)
		));
		require(picked == 100, "unlatched Safari critter pairs adjacent body over closer unrelated mob");
	}

	private static void checkFrameMarkerCache() {
		var cache = new CritterMarkersModule.FrameMarkerCache<String>();
		List<String> firstFrame = List.of("Snooper wall", "Bloodbat");
		cache.store(42L, 0.25f, firstFrame);

		require(cache.takeIfSameFrame(42L, 0.50f) == null, "different partial tick misses frame cache");
		require(cache.takeIfSameFrame(43L, 0.25f) == null, "different game tick misses frame cache");
		List<String> reused = cache.takeIfSameFrame(42L, 0.25f);
		require(reused == firstFrame, "renderHud reuses render's collected markers within the same frame");
		require(cache.takeIfSameFrame(42L, 0.25f) == null, "frame cache is consume-once so stale markers are never reused");

		cache.store(44L, 0.75f, List.of("Duplico"));
		cache.clear();
		require(cache.takeIfSameFrame(44L, 0.75f) == null, "clear drops cached markers");
	}

	private static void checkSparklingLatchAndAnnouncements() {
		var latch = new SparklingCritterModule.SparklingLatch();
		UUID bodyUuid = UUID.randomUUID();
		SparklingCritterModule.LatchedSparkling evictedNone = latch.latch(201, 200, bodyUuid, "Rockmite");
		require(evictedNone == null, "first sparkling latch does not evict");
		SparklingCritterModule.LatchedSparkling entry = latch.get(201);
		require(entry != null && entry.getBodyId() == 200 && bodyUuid.equals(entry.getBodyUuid())
			&& "Rockmite".equals(entry.getSpecies()), "Sparkling latch stores (bodyId, bodyUuid, species)");

		for (int i = 0; i < 300; i++) {
			SparklingCritterModule.LatchedSparkling evicted = latch.latch(1000 + i, 2000 + i, UUID.randomUUID(), "Foxtrot");
			if (i < 255) {
				require(evicted == null, "latch below capacity 256 does not evict");
			} else {
				require(evicted != null, "latch at capacity 256 returns evicted entry");
			}
		}
		require(latch.size() == 256, "Sparkling latch is bounded at 256 entries, was " + latch.size());

		var removed = latch.prune(e -> e.getBodyId() == 2299);
		require(removed.size() == 1 && latch.size() == 255, "Sparkling prune removes and returns dead entries");
		latch.clear();
		require(latch.size() == 0, "Sparkling latch clears on reset");

		// Announced keyed by body UUID (even if label UUID changes, the same body is not re-announced)
		Set<UUID> announced = new LinkedHashSet<>();
		UUID critterBodyUuid = UUID.randomUUID();
		UUID otherBodyUuid = UUID.randomUUID();
		require(SparklingCritterDecisions.recordAnnouncement(announced, critterBodyUuid, 2),
			"first announcement for body UUID succeeds");
		require(!SparklingCritterDecisions.recordAnnouncement(announced, critterBodyUuid, 2),
			"duplicate announcement for same body UUID is suppressed even for a new label");
		require(SparklingCritterDecisions.recordAnnouncement(announced, otherBodyUuid, 2),
			"distinct body UUID announces");
		require(SparklingCritterDecisions.recordAnnouncement(announced, UUID.randomUUID(), 2) && announced.size() == 2,
			"announced set respects bounded cap");
	}

	private static void checkHideyhoLatch() {
		var latch = new HideyhoFinderModule.HideyhoLatch();
		require(!latch.isLatched() && latch.shouldScan(), "Hideyho latch starts empty and allows scanning");

		UUID hideyhoUuid = UUID.randomUUID();
		latch.latch(505, hideyhoUuid);
		require(latch.isLatched() && !latch.shouldScan(), "latched Hideyho skips 128-block entity scans");
		require(latch.getEntityId() == 505 && hideyhoUuid.equals(latch.getUuid()), "latched (entityId, uuid) preserved");

		require(latch.validate(id -> id == 505 ? hideyhoUuid : null), "live matching entity keeps Hideyho latched");
		require(!latch.shouldScan(), "still skips scan while live latched Hideyho exists");

		require(!latch.validate(id -> UUID.randomUUID()), "UUID mismatch clears Hideyho latch");
		require(!latch.isLatched() && latch.shouldScan(), "scan resumes after UUID mismatch");

		latch.latch(606, hideyhoUuid);
		require(!latch.validate(id -> null), "dead or unloaded Hideyho clears latch");
		require(!latch.isLatched() && latch.shouldScan(), "scan resumes after Hideyho death/removal");

		latch.latch(707, hideyhoUuid);
		latch.clear();
		require(!latch.isLatched() && latch.getEntityId() == -1 && latch.getUuid() == null && latch.shouldScan(),
			"clear resets Hideyho latch");
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
