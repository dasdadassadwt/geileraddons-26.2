package geiler.addons.client.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The one sound hook path: id choice, and that the sound mixins hold no per-module logic and no module extracts an id itself. */
public final class SoundHooksChecks {
	private SoundHooksChecks() { }

	public static void run() throws IOException {
		check("minecraft:entity.wither.shoot".equals(SoundHooks.pick("minecraft:entity.wither.shoot", "minecraft:other")), "the registry id wins");
		check("minecraft:entity.wither.shoot".equals(SoundHooks.pick(null, "minecraft:entity.wither.shoot")), "a direct holder falls back to its location");

		String engine = Files.readString(Path.of("src/client/java/geiler/addons/client/mixin/SoundEngineMuteMixin.java"));
		check(engine.contains("SoundHooks.cancelsPlay") && engine.contains("SoundHooks.scaledVolume")
			&& !engine.contains("MuteEndermanSoundsModule") && !engine.contains("SoundHiderModule"), "the engine mixin only calls SoundHooks");
		String packets = Files.readString(Path.of("src/client/java/geiler/addons/client/mixin/ClientPacketListenerMixin.java"));
		check(packets.contains("SoundHooks.cancelsPacket") && !packets.contains("HideF7BossSoundsModule")
			&& !packets.contains("MuteVacuumModule") && !packets.contains("shouldCancelPling") && !packets.contains("unwrapKey"),
			"the packet mixin cancels through SoundHooks and extracts no id itself");
		for (String module : new String[] {"HideF7BossSoundsModule", "HeatAndColdModule", "PestModules", "TerminalSolverModule", "TikiHelperModule"}) {
			String text = Files.readString(Path.of("src/client/kotlin/geiler/addons/client/module/impl/" + module + ".kt"));
			check(!text.contains(".sound.value().location()") && !text.contains("unwrapKey"), module + " does not extract a sound id itself");
		}
		System.out.println("SoundHooksChecks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
