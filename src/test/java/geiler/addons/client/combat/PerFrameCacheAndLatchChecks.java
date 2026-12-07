package geiler.addons.client.combat;

import geiler.addons.client.macros.killer.MobNames;
import geiler.addons.client.module.impl.EntityRefCache;
import geiler.addons.client.module.impl.IgnoredBodyCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Offline checks for per-frame entity-ref verdict caches, negative body scan latching,
 * padded-name TTL caching, and world-change/disable cleanup invariants.
 */
public final class PerFrameCacheAndLatchChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private PerFrameCacheAndLatchChecks() { }

	public static void main(String[] arguments) throws Exception {
		run();
	}

	public static void run() throws Exception {
		checkEntityRefCache();
		checkIgnoredBodyCache();
		checkPaddedNameCache();
		checkSourceContracts();
		System.out.println("PerFrameCacheAndLatchChecks passed");
	}

	private static void checkEntityRefCache() {
		EntityRefCache<Boolean> cache = new EntityRefCache<>(1024);
		Object worldA = new Object();
		Object worldB = new Object();
		AtomicInteger calls = new AtomicInteger();

		String ref1 = new String("86,761");
		String ref1EqualDifferentInstance = new String("86,761");

		require(cache.getOrCompute(worldA, 42, ref1, () -> {
			calls.incrementAndGet();
			return true;
		}), "first lookup computes and returns true");
		require(cache.getOrCompute(worldA, 42, ref1, () -> {
			calls.incrementAndGet();
			return false;
		}), "same world, id, and ref hits cache without recomputing");
		require(calls.get() == 1, "cache hit avoids repeating compute");

		require(!cache.getOrCompute(worldA, 42, ref1EqualDifferentInstance, () -> {
			calls.incrementAndGet();
			return false;
		}), "different object ref instance triggers recomputation even when equal()");
		require(calls.get() == 2, "ref change recomputes once");

		require(cache.getOrCompute(worldA, 43, null, () -> {
			calls.incrementAndGet();
			return true;
		}), "null ref can be cached");
		require(cache.getOrCompute(worldA, 43, null, () -> {
			calls.incrementAndGet();
			return false;
		}), "repeated null ref hits cache");
		require(calls.get() == 3, "null ref hit avoids recomputing");

		// World change clears cached verdicts even for the same entity id and ref.
		cache.getOrCompute(worldB, 42, ref1EqualDifferentInstance, () -> {
			calls.incrementAndGet();
			return true;
		});
		require(calls.get() == 4 && cache.size() == 1, "changing world clears prior entries");

		cache.clear();
		require(cache.size() == 0, "clear() empties EntityRefCache");
		cache.getOrCompute(worldB, 42, ref1EqualDifferentInstance, () -> {
			calls.incrementAndGet();
			return false;
		});
		require(calls.get() == 5, "clear() forces recomputation on next lookup");

		// Capacity bound: default 1024 cap evicts oldest entries.
		EntityRefCache<Integer> bounded = new EntityRefCache<>(1024);
		for (int i = 0; i < 1100; i++) {
			final int id = i;
			bounded.getOrCompute(worldA, id, ref1, () -> id);
		}
		require(bounded.size() == 1024, "EntityRefCache stays bounded at 1024 entries (got " + bounded.size() + ")");

		// LRU behavior: accessing an early entry keeps it while unaccessed early entries evict.
		EntityRefCache<Integer> lru = new EntityRefCache<>(2);
		AtomicInteger lruCalls = new AtomicInteger();
		lru.getOrCompute(worldA, 1, ref1, () -> { lruCalls.incrementAndGet(); return 1; });
		lru.getOrCompute(worldA, 2, ref1, () -> { lruCalls.incrementAndGet(); return 2; });
		lru.getOrCompute(worldA, 1, ref1, () -> { lruCalls.incrementAndGet(); return 99; }); // touch 1
		lru.getOrCompute(worldA, 3, ref1, () -> { lruCalls.incrementAndGet(); return 3; }); // evicts 2
		require(lru.size() == 2, "small LRU cache keeps capacity 2");
		lru.getOrCompute(worldA, 1, ref1, () -> { lruCalls.incrementAndGet(); return 99; }); // still cached
		require(lruCalls.get() == 3, "recently accessed entry stays cached across eviction");
		lru.getOrCompute(worldA, 2, ref1, () -> { lruCalls.incrementAndGet(); return 2; }); // evicted, recomputes
		require(lruCalls.get() == 4, "least-recently-used entry was evicted");
	}

	private static void checkIgnoredBodyCache() {
		IgnoredBodyCache cache = new IgnoredBodyCache(512, 40L);
		require(!cache.isIgnored(10, 0L), "unseen body is not ignored");

		cache.ignore(10, 100L);
		require(cache.isIgnored(10, 100L), "ignored immediately at ignore tick");
		require(cache.isIgnored(10, 139L), "still ignored at tick + 39");
		require(!cache.isIgnored(10, 140L), "expires for recheck after 40 ticks");
		require(!cache.isIgnored(10, 141L) && cache.size() == 0, "expired entry is removed on expiration check");

		cache.ignore(20, 200L);
		cache.remove(20);
		require(!cache.isIgnored(20, 205L), "remove() clears ignored body immediately");

		for (int i = 0; i < 600; i++) {
			cache.ignore(i, 300L);
		}
		require(cache.size() == 512, "IgnoredBodyCache stays bounded at 512 entries (got " + cache.size() + ")");

		cache.clear();
		require(cache.size() == 0 && !cache.isIgnored(599, 305L), "clear() drops all ignored bodies");
	}

	private static void checkPaddedNameCache() {
		MobNames.PaddedNameCache cache = new MobNames.PaddedNameCache(512, 10L, 200L);
		Object worldA = new Object();
		Object worldB = new Object();
		UUID uuidA = UUID.randomUUID();
		UUID uuidB = UUID.randomUUID();
		Object customName1 = new Object();
		Object customName2 = new Object();
		AtomicInteger loads = new AtomicInteger();

		// Unnamed mob uses short 10-tick TTL while awaiting floating stand.
		List<String> unnamed = cache.getOrCompute(worldA, 7, uuidA, null, 100L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(false, List.of(" zombie "));
		});
		require(unnamed.equals(List.of(" zombie ")), "returns loaded padded names");
		cache.getOrCompute(worldA, 7, uuidA, null, 109L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(false, List.of(" unexpected "));
		});
		require(loads.get() == 1, "unnamed mob hits cache within 10-tick TTL");

		// Mutating returned list is forbidden.
		boolean immutable = false;
		try {
			unnamed.clear();
		} catch (UnsupportedOperationException expected) {
			immutable = true;
		}
		require(immutable, "cached padded names list is immutable");

		// At tick 110 (100 + 10), unnamed entry expires and sees newly spawned stand (named = true).
		List<String> named = cache.getOrCompute(worldA, 7, uuidA, null, 110L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" treasure hoarder ", " player "));
		});
		require(loads.get() == 2 && named.equals(List.of(" treasure hoarder ", " player ")),
			"unnamed entry refreshes after 10 ticks");

		// Named mob stays cached for long retention (200 ticks: 110..309).
		cache.getOrCompute(worldA, 7, uuidA, null, 309L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" unexpected "));
		});
		require(loads.get() == 2, "named mob stays cached across 199 ticks");

		cache.getOrCompute(worldA, 7, uuidA, null, 310L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" treasure hoarder ", " player "));
		});
		require(loads.get() == 3, "named mob refreshes after 200 ticks");

		// Custom name reference change invalidates immediately.
		cache.getOrCompute(worldA, 7, uuidA, customName1, 311L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" custom one "));
		});
		require(loads.get() == 4, "customName ref change invalidates cache");
		cache.getOrCompute(worldA, 7, uuidA, customName1, 312L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" unexpected "));
		});
		require(loads.get() == 4, "same customName ref hits cache");
		cache.getOrCompute(worldA, 7, uuidA, customName2, 312L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" custom two "));
		});
		require(loads.get() == 5, "different customName ref invalidates cache");

		// Different UUID on same entityId invalidates immediately.
		cache.getOrCompute(worldA, 7, uuidB, customName2, 313L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" replacement mob "));
		});
		require(loads.get() == 6, "UUID mismatch on reused entity id invalidates cache");

		// World change clears cache.
		cache.getOrCompute(worldB, 7, uuidB, customName2, 314L, () -> {
			loads.incrementAndGet();
			return new MobNames.CacheResult(true, List.of(" world b "));
		});
		require(loads.get() == 7 && cache.size() == 1, "level change clears prior entries");

		// Capacity bound: 512 entries.
		for (int i = 0; i < 600; i++) {
			final int id = i;
			cache.getOrCompute(worldB, id, UUID.randomUUID(), null, 400L,
				() -> new MobNames.CacheResult(true, List.of(" mob " + id + " ")));
		}
		require(cache.size() == 512, "PaddedNameCache stays bounded at 512 entries (got " + cache.size() + ")");

		cache.clear();
		require(cache.size() == 0, "clear() empties PaddedNameCache");
	}

	private static void checkSourceContracts() throws IOException {
		if (!Files.isDirectory(Path.of(KT))) return;

		String hideSplash = read(KT + "module/impl/HideDamageSplashModule.kt");
		require(hideSplash.contains("EntityRefCache<Boolean>(MAX_VERDICT_CACHE)")
			&& hideSplash.contains("MAX_VERDICT_CACHE = 1024")
			&& hideSplash.contains("DamageSplash.matches(")
			&& hideSplash.contains("override fun onWorldChanged()")
			&& hideSplash.contains("splashVerdicts.clear()"),
			"HideDamageSplashModule caches verdicts up to 1024 and clears on disable/world change");

		String noRender = read(KT + "module/impl/NoRenderModule.kt");
		require(noRender.contains("soulWeaverCache = EntityRefCache<Boolean>(MAX_ENTITY_CACHE)")
			&& noRender.contains("bonePlatingCache = EntityRefCache<Boolean>(MAX_ENTITY_CACHE)")
			&& noRender.contains("MAX_ENTITY_CACHE = 1024")
			&& noRender.contains("override fun onWorldChanged()")
			&& noRender.contains("clearEntityCaches()"),
			"NoRenderModule caches soulWeaver and bonePlating up to 1024 and clears on disable/world change");

		String dmg = read(KT + "module/impl/DamageIndicatorModule.kt");
		require(dmg.contains("ClientEntitySnapshot.nearby(level, player, SCAN_RANGE)")
			&& dmg.contains("IgnoredBodyCache(MAX_IGNORED_BODIES, IGNORED_RECHECK_TICKS)")
			&& dmg.contains("MAX_IGNORED_BODIES = 512")
			&& dmg.contains("IGNORED_RECHECK_TICKS = 40L")
			&& dmg.contains("EntityRefCache<SplashVerdict>(MAX_SPLASH_CACHE)")
			&& dmg.contains("MAX_SPLASH_CACHE = 1024")
			&& dmg.contains("hellionTag(level, d.body)")
			&& dmg.contains("DamageSplash.matches(plain)")
			&& dmg.contains("Nameplates.labelDistanceSqr(")
			&& dmg.contains("SlayerBossTracker.snapshot.bosses")
			&& dmg.contains("override fun onWorldChanged()"),
			"DamageIndicatorModule uses ClientEntitySnapshot, negative cache, collapsed blaze query, splash cache, and preserves uncommitted pairing");

		String mobNames = read(KT + "macros/killer/MobNames.kt");
		require(mobNames.contains("MAX_CACHE_ENTRIES = 512")
			&& mobNames.contains("UNNAMED_TTL_TICKS = 10L")
			&& mobNames.contains("PaddedNameCache")
			&& !mobNames.contains("split(Regex("),
			"MobNames caches paddedNames bounded at 512 with short unnamed TTL");
	}

	private static String read(String relative) throws IOException {
		return Files.readString(Path.of(relative)).replace("\r\n", "\n");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
