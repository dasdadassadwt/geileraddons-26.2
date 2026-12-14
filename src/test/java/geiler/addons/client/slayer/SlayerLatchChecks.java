package geiler.addons.client.slayer;

import geiler.addons.client.module.impl.CocoonAlertModule;
import geiler.addons.client.slayer.SlayerBossTracker.BossLatchCache;
import geiler.addons.client.slayer.SlayerBossTracker.LatchedBoss;
import geiler.addons.client.slayer.SlayerBossTracker.LatchedMini;
import geiler.addons.client.slayer.SlayerBossTracker.MiniLatchCache;
import geiler.addons.client.slayer.SlayerBossTracker.PairCache;
import geiler.addons.client.slayer.SlayerBossTracker.StandKind;
import geiler.addons.client.slayer.SlayerBossTracker.StandKindCache;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Offline checks for Slayer body latching, stand-kind identity caching, pair pruning and Cocoon stand caching. */
public final class SlayerLatchChecks {
	private SlayerLatchChecks() {
	}

	public static void main(String[] arguments) throws IOException {
		run();
	}

	public static void run() throws IOException {
		checkBossLatching();
		checkMiniLatching();
		checkStandKindCache();
		checkPairCache();
		checkCocoonStandCache();
		checkLifecycleContracts();
		System.out.println("Slayer latch checks passed");
	}

	private static void checkBossLatching() {
		BossLatchCache bosses = new BossLatchCache(SlayerBossTracker.MAX_LATCHED_BOSSES);
		UUID bossUuid = UUID.randomUUID();

		LatchedBoss first = bosses.latch(10, bossUuid, SlayerRules.Family.VOIDGLOOM, false, 11);
		require(!first.getOwn() && first.getFamily() == SlayerRules.Family.VOIDGLOOM && first.getLabelId() == 11,
			"initial boss latch records family, own=false and labelId");

		LatchedBoss promoted = bosses.latch(10, bossUuid, SlayerRules.Family.VOIDGLOOM, true, 12);
		require(promoted.getOwn() && promoted.getLabelId() == 12,
			"seeing an owner label upgrades latched boss own monotonically");

		// Teleport or transient Spawned-by separation yields own=false in a later scan: latched own must stick.
		LatchedBoss kept = bosses.latch(10, bossUuid, SlayerRules.Family.DEMONLORD, false, 13);
		require(kept.getOwn() && kept.getFamily() == SlayerRules.Family.VOIDGLOOM && kept.getLabelId() == 13,
			"latched own=true and family survive transient owner separation on the same UUID");

		// Reusing the entity ID for a different UUID replaces the entry cleanly without inheriting own or family.
		UUID otherUuid = UUID.randomUUID();
		LatchedBoss replaced = bosses.latch(10, otherUuid, SlayerRules.Family.REVENANT, false, 20);
		require(replaced.getUuid().equals(otherUuid) && !replaced.getOwn()
				&& replaced.getFamily() == SlayerRules.Family.REVENANT && replaced.getLabelId() == 20,
			"UUID mismatch on a reused entity ID drops prior own and family state");

		// Prune removes dead/missing/mismatched bodies and keeps live ones even if label stand dropped.
		bosses.latch(11, bossUuid, SlayerRules.Family.VOIDGLOOM, true, 21);
		Set<Integer> liveIds = Set.of(11);
		bosses.prune((id, entry) -> liveIds.contains(id) && entry.getUuid().equals(bossUuid));
		require(bosses.size() == 1 && bosses.contains(11) && !bosses.contains(10),
			"prune keeps live matching boss and evicts dead or mismatched ones");

		bosses.latch(12, UUID.randomUUID(), SlayerRules.Family.VOIDGLOOM, false, 21);
		require(bosses.contains(12) && !bosses.contains(11), "a name stand that moves to another body releases the old one");

		// Bounded capacity 64.
		bosses.clear();
		require(bosses.size() == 0, "clear empties boss latches");
		for (int i = 0; i < SlayerBossTracker.MAX_LATCHED_BOSSES + 10; i++) {
			bosses.latch(100 + i, UUID.randomUUID(), SlayerRules.Family.VOIDGLOOM, false, 1000 + i);
		}
		require(bosses.size() == SlayerBossTracker.MAX_LATCHED_BOSSES,
			"boss latch cache is bounded to " + SlayerBossTracker.MAX_LATCHED_BOSSES);
		require(!bosses.contains(100), "oldest boss entry is evicted when capacity is exceeded");
	}

	private static void checkMiniLatching() {
		MiniLatchCache minis = new MiniLatchCache(SlayerBossTracker.MAX_LATCHED_MINIS);
		UUID miniUuid = UUID.randomUUID();

		LatchedMini first = minis.latch(30, miniUuid, "Voidling Devotee 12M❤", 31);
		require("Voidling Devotee 12M❤".equals(first.getName()) && first.getLabelId() == 31,
			"miniboss latches onto its body ID and UUID");

		// Empty name update keeps previous name; UUID mismatch resets cleanly.
		LatchedMini keptName = minis.latch(30, miniUuid, "", 32);
		require("Voidling Devotee 12M❤".equals(keptName.getName()) && keptName.getLabelId() == 32,
			"latched miniboss retains name when replacement text is empty");

		UUID newUuid = UUID.randomUUID();
		LatchedMini replaced = minis.latch(30, newUuid, "Voidcrazed Maniac 50M❤", 33);
		require(replaced.getUuid().equals(newUuid) && "Voidcrazed Maniac 50M❤".equals(replaced.getName()),
			"UUID mismatch replaces latched miniboss cleanly");
		minis.latch(34, newUuid, "Voidcrazed Maniac 50M❤", 33);
		require(minis.contains(34) && !minis.contains(30), "a miniboss name stand that moves releases its old body");

		minis.prune((id, entry) -> false);
		require(minis.size() == 0, "prune removes dead or missing minibosses");

		for (int i = 0; i < SlayerBossTracker.MAX_LATCHED_MINIS + 10; i++) {
			minis.latch(200 + i, UUID.randomUUID(), "Mini " + i, 2000 + i);
		}
		require(minis.size() == SlayerBossTracker.MAX_LATCHED_MINIS,
			"miniboss latch cache is bounded to " + SlayerBossTracker.MAX_LATCHED_MINIS);
		minis.clear();
		require(minis.size() == 0, "clear empties miniboss latches");
	}

	private static void checkStandKindCache() {
		StandKindCache cache = new StandKindCache(SlayerBossTracker.MAX_STAND_KINDS);
		int[] calls = {0};

		Object skullRef = new Object();
		Object noneRef = new Object();

		StandKind k1 = cache.getOrCompute(1, skullRef, () -> {
			calls[0]++;
			return StandKind.NUKEKUBI;
		});
		StandKind k2 = cache.getOrCompute(1, skullRef, () -> {
			calls[0]++;
			return StandKind.NONE;
		});
		require(k1 == StandKind.NUKEKUBI && k2 == StandKind.NUKEKUBI && calls[0] == 1,
			"identical headRef skips re-classifying Nukekubi stands");

		// Negative entries (StandKind.NONE) are cached as well.
		StandKind n1 = cache.getOrCompute(2, noneRef, () -> {
			calls[0]++;
			return StandKind.NONE;
		});
		StandKind n2 = cache.getOrCompute(2, noneRef, () -> {
			calls[0]++;
			return StandKind.BLOOD_ICHOR;
		});
		require(n1 == StandKind.NONE && n2 == StandKind.NONE && calls[0] == 2,
			"identical headRef caches StandKind.NONE without re-running headTexture");

		// New headRef object identity forces re-classification (even for equal String values).
		String refA = new String("head");
		String refB = new String("head");
		cache.getOrCompute(3, refA, () -> {
			calls[0]++;
			return StandKind.BLOOD_ICHOR;
		});
		StandKind updated = cache.getOrCompute(3, refB, () -> {
			calls[0]++;
			return StandKind.KILLER_SPRING;
		});
		require(updated == StandKind.KILLER_SPRING && calls[0] == 4,
			"new headRef instance invalidates cached stand kind by object identity");

		// Bounded capacity 512.
		cache.clear();
		require(cache.size() == 0, "clear empties stand kind cache");
		for (int i = 0; i < SlayerBossTracker.MAX_STAND_KINDS + 25; i++) {
			final int idx = i;
			cache.getOrCompute(idx, new Object(), () -> StandKind.NONE);
		}
		require(cache.size() == SlayerBossTracker.MAX_STAND_KINDS,
			"stand kind cache is bounded to " + SlayerBossTracker.MAX_STAND_KINDS);
	}

	private static void checkPairCache() {
		PairCache pairs = new PairCache(SlayerBossTracker.MAX_PAIRS);
		pairs.put(100, 99);
		pairs.put(200, 199);
		pairs.put(300, 299);

		// A missed scan keeps pairs; only a gone stand drops one, so a dead body's stand cannot move to a bystander.
		Set<Integer> aliveLabels = new HashSet<>(Set.of(100, 200));
		pairs.prune(aliveLabels::contains);

		require(pairs.get(100) == 99, "live label keeps sticky pair across missed scans");
		require(pairs.get(200) == 199, "a dead or missing body keeps its pair while the label lives");
		require(pairs.get(300) == -1, "removed or missing label prunes pair");

		for (int i = 0; i < SlayerBossTracker.MAX_PAIRS + 20; i++) {
			pairs.put(1000 + i, 2000 + i);
		}
		require(pairs.size() == SlayerBossTracker.MAX_PAIRS,
			"pair cache is bounded to " + SlayerBossTracker.MAX_PAIRS);
		pairs.clear();
		require(pairs.size() == 0 && pairs.get(100) == -1, "clear empties pair cache");
	}

	private static void checkCocoonStandCache() {
		CocoonAlertModule.StandCache cache = new CocoonAlertModule.StandCache(CocoonAlertModule.MAX_STAND_CACHE);
		int[] cocoonCalls = {0};
		int[] nameCalls = {0};

		Object head1 = new Object();
		Object name1 = new Object();

		CocoonAlertModule.CachedStand first = cache.getOrCompute(1, head1, name1, () -> {
			cocoonCalls[0]++;
			return true;
		}, () -> {
			nameCalls[0]++;
			return "[Lv600] Lord Jawbus 100M/100M❤";
		});
		require(first.isCocoon() && "[Lv600] Lord Jawbus 100M/100M❤".equals(first.getPlainName())
				&& cocoonCalls[0] == 1 && nameCalls[0] == 1,
			"new stand evaluates head and name once");

		// Same references -> neither textureHash nor plain text runs.
		CocoonAlertModule.CachedStand hit = cache.getOrCompute(1, head1, name1, () -> {
			cocoonCalls[0]++;
			return false;
		}, () -> {
			nameCalls[0]++;
			return "changed";
		});
		require(hit == first && hit.isCocoon() && cocoonCalls[0] == 1 && nameCalls[0] == 1,
			"unchanged headRef and nameRef reuse cached stand entry without recomputation");

		// Only nameRef changed -> only resolveName runs.
		Object name2 = new Object();
		CocoonAlertModule.CachedStand nameChanged = cache.getOrCompute(1, head1, name2, () -> {
			cocoonCalls[0]++;
			return false;
		}, () -> {
			nameCalls[0]++;
			return "[Lv600] Lord Jawbus 50M/100M❤";
		});
		require(nameChanged.isCocoon() && "[Lv600] Lord Jawbus 50M/100M❤".equals(nameChanged.getPlainName())
				&& cocoonCalls[0] == 1 && nameCalls[0] == 2,
			"changing only nameRef re-parses name without re-hashing head");

		// Only headRef changed -> only resolveCocoon runs.
		Object head2 = new Object();
		CocoonAlertModule.CachedStand headChanged = cache.getOrCompute(1, head2, name2, () -> {
			cocoonCalls[0]++;
			return false;
		}, () -> {
			nameCalls[0]++;
			return "should not run";
		});
		require(!headChanged.isCocoon() && "[Lv600] Lord Jawbus 50M/100M❤".equals(headChanged.getPlainName())
				&& cocoonCalls[0] == 2 && nameCalls[0] == 2,
			"changing only headRef re-hashes head without re-parsing name");

		// Null nameRef skips resolveName and caches negative cocoon stand.
		CocoonAlertModule.CachedStand noName = cache.getOrCompute(2, head2, null, () -> {
			cocoonCalls[0]++;
			return false;
		}, () -> {
			nameCalls[0]++;
			return "never";
		});
		require(!noName.isCocoon() && noName.getPlainName() == null && cocoonCalls[0] == 3 && nameCalls[0] == 2,
			"null nameRef skips name parsing and caches negative stand");

		// Bounded capacity 1024.
		cache.clear();
		require(cache.size() == 0, "clear empties cocoon stand cache");
		for (int i = 0; i < CocoonAlertModule.MAX_STAND_CACHE + 25; i++) {
			cache.getOrCompute(100 + i, new Object(), null, () -> false, () -> null);
		}
		require(cache.size() == CocoonAlertModule.MAX_STAND_CACHE,
			"cocoon stand cache is bounded to " + CocoonAlertModule.MAX_STAND_CACHE);
	}

	private static void checkLifecycleContracts() throws IOException {
		Path trackerPath = Path.of("src/client/kotlin/geiler/addons/client/slayer/SlayerBossTracker.kt");
		if (Files.isRegularFile(trackerPath)) {
			String tracker = Files.readString(trackerPath).replace("\r\n", "\n");
			require(tracker.contains("pairs.clear()") && tracker.contains("latchedBosses.clear()")
					&& tracker.contains("latchedMinis.clear()") && tracker.contains("latchedStandKinds.clear()"),
				"SlayerBossTracker.reset() clears all latching and stand caches");
			require(tracker.contains("if (level !== lastLevel)") && tracker.contains("if (snapshot !== EMPTY || hasLatchedState()) reset()"),
				"SlayerBossTracker clears latched state on world change and out-of-world");
		}
		Path cocoonPath = Path.of("src/client/kotlin/geiler/addons/client/module/impl/CocoonAlertModule.kt");
		if (Files.isRegularFile(cocoonPath)) {
			String cocoon = Files.readString(cocoonPath).replace("\r\n", "\n");
			require(cocoon.contains("standCache.clear()") && cocoon.contains("override fun onWorldChanged()")
					&& cocoon.contains("override fun onDisable()"),
				"CocoonAlertModule clears standCache on disable, world change and inactive state");
		}
		require(SlayerBossTracker.MAX_RANGE == 64.0, "SlayerBossTracker.MAX_RANGE preserved");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
