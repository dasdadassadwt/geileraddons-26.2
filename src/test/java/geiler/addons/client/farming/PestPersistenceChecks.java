package geiler.addons.client.farming;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The old pest lifetime total, read once by the Farming Profit Tracker. */
public final class PestPersistenceChecks {
	private PestPersistenceChecks() { }

	public static void run() {
		Path configDir = FabricLoader.getInstance().getConfigDir().toAbsolutePath().normalize();
		Path tempDir = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
		if (!configDir.startsWith(tempDir)) {
			throw new AssertionError("Pest persistence checks require the isolated temporary config directory.");
		}

		Path root = configDir.resolve("geileraddons");
		Path pestFile = root.resolve("pest-hourly-stats.json");
		if (Files.exists(pestFile)) {
			throw new AssertionError("Pest persistence checks refuse to overwrite an existing fixture.");
		}

		try {
			Files.createDirectories(root);
			Files.writeString(pestFile, "{\"kills\":7,\"activeNanos\":1234}");
			PersistentHourlyStatsStore.Snapshot pestSnapshot = PersistentHourlyStatsStore.loadPests();
			check(pestSnapshot.kills == 7 && pestSnapshot.activeNanos == 1234L, "old pest totals still load for the import");
			Files.writeString(pestFile, "{\"kills\":-9,\"activeNanos\":-13}");
			PersistentHourlyStatsStore.Snapshot sanitized = PersistentHourlyStatsStore.loadPests();
			check(sanitized.kills == 0 && sanitized.activeNanos == 0L, "legacy negative stored values remain sanitized on load");
		} catch (IOException error) {
			throw new AssertionError("Could not verify isolated pest persistence", error);
		} finally {
			try {
				Files.deleteIfExists(pestFile);
				Files.deleteIfExists(root);
			} catch (IOException error) {
				throw new AssertionError("Could not clean isolated pest persistence fixture", error);
			}
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
