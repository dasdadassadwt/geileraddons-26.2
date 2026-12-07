package geiler.addons.client.gui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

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
		System.out.println("SearchPickerChecks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
