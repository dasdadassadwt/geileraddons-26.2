package geiler.addons.client.module.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline checks for Fast Skyblock's pack cache decisions, file naming and cleanup, and lobby detection. */
public final class FastSkyblockChecks {
	private FastSkyblockChecks() { }

	private static final String A = "a".repeat(40);
	private static final String B = "b".repeat(40);

	public static void run() throws IOException {
		check(FastSkyblockPack.packId(A).equals("file/Hypixel SkyBlock " + A + ".zip"), "pack id is the file entry name");
		check(A.equals(FastSkyblockPack.hashOf(FastSkyblockPack.packId(A))) && A.equals(FastSkyblockPack.hashOf(FastSkyblockPack.fileName(A))),
			"the hash is read back from id and file name");
		check(FastSkyblockPack.hashOf("file/Other.zip") == null && FastSkyblockPack.hashOf("vanilla") == null, "other packs are not ours");
		check(FastSkyblockPack.normalizedHash(" " + A.toUpperCase(java.util.Locale.ROOT) + " ").equals(A), "hash is trimmed and lowercased");
		check(FastSkyblockPack.normalizedHash("../x") == null && FastSkyblockPack.normalizedHash("") == null, "bad hashes are refused");

		check(FastSkyblockPack.decide(A, List.of("vanilla", FastSkyblockPack.packId(A))) == FastSkyblockPack.Decision.SKIP_SAME,
			"same hash and selected skips download and reload");
		check(FastSkyblockPack.decide(B, List.of(FastSkyblockPack.packId(A))) == FastSkyblockPack.Decision.SWAP_IN_BACKGROUND,
			"a changed hash swaps in the background");
		check(FastSkyblockPack.decide(A, List.of("vanilla")) == FastSkyblockPack.Decision.VANILLA_AND_CACHE,
			"no cache lets the game load the pack and caches a copy");
		check(FastSkyblockPack.decide(A, List.of("vanilla")) == FastSkyblockPack.Decision.VANILLA_AND_CACHE,
			"a cached but unselected pack is never swallowed");
		check(FastSkyblockPack.decide("", List.of(FastSkyblockPack.packId(A))) == FastSkyblockPack.Decision.VANILLA,
			"a push without a hash is left to the game");
		check(FastSkyblockPack.Decision.SKIP_SAME.swallowsPush && !FastSkyblockPack.Decision.SKIP_SAME.downloads
			&& FastSkyblockPack.Decision.SWAP_IN_BACKGROUND.swallowsPush && FastSkyblockPack.Decision.SWAP_IN_BACKGROUND.downloads
			&& !FastSkyblockPack.Decision.VANILLA_AND_CACHE.swallowsPush && FastSkyblockPack.Decision.VANILLA_AND_CACHE.downloads,
			"decision flags");

		Path dir = Files.createTempDirectory("fastsky");
		try {
			Files.writeString(dir.resolve(FastSkyblockPack.fileName(A)), "x");
			Files.writeString(dir.resolve(FastSkyblockPack.fileName(B)), "y");
			Files.writeString(dir.resolve("Someone Else.zip"), "z");
			check(FastSkyblockPack.cachedHashes(dir).size() == 2, "both cached packs are listed");
			FastSkyblockPack.deleteExcept(dir, B);
			check(!Files.exists(dir.resolve(FastSkyblockPack.fileName(A))) && Files.exists(dir.resolve(FastSkyblockPack.fileName(B)))
				&& Files.exists(dir.resolve("Someone Else.zip")), "cleanup keeps the new pack and foreign packs");
		} finally {
			try (var files = Files.list(dir)) {
				for (Path file : files.toList()) Files.deleteIfExists(file);
			}
			Files.deleteIfExists(dir);
		}

		check(FastSkyblockModule.isLobby("lobby12") && FastSkyblockModule.isLobby(" Lobby3") && !FastSkyblockModule.isLobby("mini55A")
			&& !FastSkyblockModule.isLobby(""), "lobby servers are named lobbyNN");
		check(FastSkyblockModule.isLobby("dynamiclobby22G") && FastSkyblockModule.isLobby("dynamiclobby14C"),
			"Hypixel's current lobbies are named dynamiclobbyNNX (real player log)");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("FastSkyblockChecks: " + message);
	}
}
