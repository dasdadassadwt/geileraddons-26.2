package geiler.addons.client.gui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import geiler.addons.client.module.TextSetting;
import geiler.addons.client.utility.CustomSounds;

/** The one searchable picker: the item, mob and sound pickers are built on it and carry no copy of its layout code. */
public final class SearchPickerChecks {
	private SearchPickerChecks() { }

	public static void run() throws IOException {
		Path gui = Path.of("src/client/kotlin/geiler/addons/client/gui");
		String base = Files.readString(gui.resolve("SearchPickerScreen.kt"));
		check(base.contains("EditBox(") && base.contains("mouseScrolled") && base.contains("enableScissor"), "the base owns the search box, scrolling and the clipped list");
		for (String picker : new String[] {"ItemPickerScreen", "MobPickerScreen", "SoundPickerScreen"}) {
			String text = Files.readString(gui.resolve(picker + ".kt"));
			check(text.contains(": SearchPickerScreen<"), picker + " extends SearchPickerScreen");
			check(!text.contains("EditBox(") && !text.contains("mouseScrolled") && !text.contains("enableScissor") && !text.contains("GuiRect("),
				picker + " has no copy of the picker layout");
		}
		check(Files.readString(gui.resolve("SoundPickerScreen.kt")).contains("\"Recent\"")
			&& Files.readString(gui.resolve("SoundPickerScreen.kt")).contains("\"All sounds\""), "the sound picker keeps its Recent section headings");
		var rows = SoundPickerScreen.rowsFor("", List.of("custom:Ding.wav"), List.of("minecraft:a", "geileraddons:x"), List.of("minecraft:a"));
		check(labels(rows).equals(List.of("Custom", "Ding.wav", "Recent", "minecraft:a", "geileraddons:x", "All sounds", "minecraft:a")), "section order: " + labels(rows));
		check("custom:Ding.wav".equals(rows.get(1).getId()), "a custom row picks the full id");
		check(labels(SoundPickerScreen.rowsFor("ding", List.of("custom:Ding.wav"), List.of(), List.of("minecraft:a")))
			.equals(List.of("Custom", "Ding.wav")), "search ignores case; no empty headings");
		check(labels(SoundPickerScreen.rowsFor("", List.of(), List.of(), List.of("minecraft:a")))
			.equals(List.of("minecraft:a")), "no headings without sections");
		check(new TextSetting("s", "", 64).asSound().maxLength() == CustomSounds.MAX_ID_LENGTH, "long file names fit");
		check(Files.readString(Path.of("src/client/kotlin/geiler/addons/client/macros/module/EtherwarpModule.kt"))
			.contains("CustomSoundPlayback.play(file, c.volume.value(), c.pitch.value(), SoundSource.PLAYERS)"),
			"a custom etherwarp sound follows the Players slider like the built-in one");
		System.out.println("SearchPickerChecks passed");
	}

	private static List<String> labels(List<SoundPickerScreen.Row> rows) {
		return rows.stream().map(SoundPickerScreen.Row::getLabel).toList();
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
