package geiler.addons.client.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The custom sound folder: which files are offered, and which stored ids may resolve to a file. */
public final class CustomSoundsChecks {
	private CustomSoundsChecks() { }

	public static void run() throws IOException {
		Path dir = Files.createTempDirectory("geileraddons-sounds");
		String umlaut = "A Ding ü.WAV";
		for (String name : new String[] {"b.ogg", umlaut, "c.mp3", "notes.txt", "x".repeat(130) + ".ogg"}) Files.createFile(dir.resolve(name));
		Files.createDirectory(dir.resolve("d.ogg"));

		check(CustomSounds.list(dir).equals(List.of("custom:" + umlaut, "custom:b.ogg")), "usable files only, sorted: " + CustomSounds.list(dir));
		check(CustomSounds.list(dir.resolve("missing")).isEmpty(), "missing folder");
		check(dir.resolve(umlaut).equals(CustomSounds.file("custom:" + umlaut, dir)), "resolves");
		for (String bad : List.of("custom:../b.ogg", "custom:sub/b.ogg", "custom:C:\\b.ogg", "custom:", "custom:gone.ogg",
				"custom:d.ogg", "custom:c.mp3", "b.ogg"))
			check(CustomSounds.file(bad, dir) == null, "rejected " + bad);
		check(CustomSounds.isCustom("custom:b.ogg") && !CustomSounds.isCustom("minecraft:block.anvil.land") && !CustomSounds.isCustom(null), "prefix");
		check(CustomSounds.name("custom:b.ogg").equals("b.ogg"), "name");
		System.out.println("CustomSoundsChecks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
