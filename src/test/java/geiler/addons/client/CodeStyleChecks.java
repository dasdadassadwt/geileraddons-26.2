package geiler.addons.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Ratchets for the code rules in AGENTS.md ("Code rules"). Keeps the separate-screen allowlist tight so new module
 * settings live inline on the module page.
 */
public final class CodeStyleChecks {
	private static final Path ROOT = Path.of("src/client/kotlin");
	/** Separate screens that remain on purpose; new per-module hubs must be inline settings instead. */
	private static final Set<String> SCREEN_ALLOWLIST = Set.of(
		"BlockPickerScreen", "ClickGuiClassicScreen", "ClickGuiScreen", "ConfigResetScreen", "ConfigSyncFolderScreen", "ConfigTransferScreen", "CosmeticsScreen", "CustomCapeEditorScreen", "DianaEventsScreen", "DiscordChatScreen",
		"DungeonFloorPickerScreen", "DungeonGuideEditorScreen", "DungeonGuideStagesScreen", "FolderManagerScreen",
		"GuiColorPickerScreen", "InventoryButtonEditScreen", "InventoryButtonPickerScreen", "InventoryButtonTextScreen", "MacroShareScreen", "MoveUiScreen",
		"HuntingMethodsScreen", "HuntingShardsScreen", "PlayerSizeEditorScreen", "ProfileViewerScreen", "RenameScreen", "ScoreboardFontImportScreen", "ScratchMacroEditorScreen", "SearchPickerScreen", "ShardFusionScreen", "GamblingScreen",
		"TikiCoordManagerScreen");
	private static final Pattern SCREEN_SUBCLASS = Pattern.compile("class\\s+(\\w+)[^{]*?:\\s*Screen\\(", Pattern.DOTALL);

	/** {@code ClientLevel.hasChunk} and {@code hasChunkAt} always answer true, so an unloaded chunk reads as void air. */
	private static final Pattern CLIENT_CHUNK_CHECK = Pattern.compile("\\blevel(?:!!)?\\.hasChunks?(?:At)?\\(");
	/** Macro files still on the always-true check; open in docs/project/bugs.md ("Chunk checks"). Remove a file once switched. */
	private static final Set<String> CHUNK_CHECK_OPEN = Set.of(
		"PathfindMacro.kt", "PlayerConditionData.kt", "Terrain.kt");

	private CodeStyleChecks() { }

	public static void run() throws IOException {
		if (!Files.isDirectory(ROOT)) return;
		Set<String> screens = new TreeSet<>();
		try (Stream<Path> files = Files.walk(ROOT)) {
			for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".kt"))::iterator) {
				String text = Files.readString(file);
				var matcher = SCREEN_SUBCLASS.matcher(text);
				while (matcher.find()) screens.add(matcher.group(1));
			}
		}
		for (String screen : screens) {
			check(SCREEN_ALLOWLIST.contains(screen), "new separate screen " + screen + "; use inline module settings instead");
		}
		clientChunkChecks();
	}

	private static void clientChunkChecks() throws IOException {
		Set<String> found = new TreeSet<>();
		try (Stream<Path> files = Files.walk(Path.of("src/client"))) {
			for (Path file : (Iterable<Path>) files.filter(p -> p.toString().matches(".*\\.(kt|java)"))::iterator) {
				if (CLIENT_CHUNK_CHECK.matcher(Files.readString(file)).find()) found.add(file.getFileName().toString());
			}
		}
		check(found.equals(new TreeSet<>(CHUNK_CHECK_OPEN)),
			"level.hasChunk/hasChunkAt is always true on the client, use ClientChunks.isLoaded; expected only "
				+ new TreeSet<>(CHUNK_CHECK_OPEN) + ", found " + found);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
