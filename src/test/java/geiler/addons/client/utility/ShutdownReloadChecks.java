package geiler.addons.client.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Quitting on a server must not start a resource reload: its font threads outlive FreeType and crash the JVM. */
public final class ShutdownReloadChecks {
	private ShutdownReloadChecks() { }

	public static void run() throws IOException {
		String mixin = Files.readString(Path.of("src/client/java/geiler/addons/client/mixin/MinecraftMixin.java"));
		check(mixin.contains("method = \"reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;\"")
			&& mixin.contains("isRunning()") && mixin.contains("CompletableFuture.completedFuture(null)"),
			"a reload requested during shutdown is skipped");
		System.out.println("ShutdownReloadChecks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
