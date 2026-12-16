package geiler.addons.client.render;

/** Offline checks for the shared entity glow outline colours. */
public final class EntityGlowChecks {
	private EntityGlowChecks() {
	}

	public static void run() {
		EntityGlow.INSTANCE.beginTick();
		EntityGlow.INSTANCE.submit(5, 0xFFFF0000);
		require(EntityGlow.colorOf(5) == 0xFFFF0000 && EntityGlow.colorOf(6) == 0, "submitted ids glow, others do not");
		EntityGlow.INSTANCE.submit(5, 0xFF00FF00);
		require(EntityGlow.colorOf(5) == 0xFF00FF00, "the later submit in a tick wins");
		EntityGlow.INSTANCE.beginTick();
		require(EntityGlow.colorOf(5) == 0, "colours do not carry into the next tick (a reused id never inherits a glow)");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
