package geiler.addons.client.utility;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import geiler.addons.client.FabricCheckEnvironment;
import geiler.addons.client.module.Category;
import geiler.addons.client.module.Module;
import geiler.addons.client.module.impl.ModuleDiagnostics;
import geiler.addons.client.module.impl.ModuleSounds;
import geiler.addons.client.tree.ChatText;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Audit 2026-12-01 batch 2E shared cores: C-24 (ModuleDiagnostics owned by Module), C-25 (ChatText), C-26
 * (JavaStringSemantics), C-27 (ClientThread), C-28 (ModPaths), C-29 (JsonSafe), C-30 (CoinFormat, DurationText),
 * C-31 (ChatNotice) and C-32 (ModuleSounds). Behavior where the code is pure; source pins where it needs a client.
 */
public final class Audit2eChecks {
	private static final String KT = "src/client/kotlin/geiler/addons/client/";

	private Audit2eChecks() {
	}

	public static void main(String[] args) throws Exception {
		run();
	}

	public static void run() throws Exception {
		checkChatText();
		checkJavaStringSemantics();
		checkFormatters();
		checkJsonSafe();
		checkChatNotice();
		checkModPaths();
		checkDiagnosticsLifecycle();
		checkModuleOwnsDiagnostics();
		checkModuleSoundsOutcomes();
		checkNoParallelCopies();
	}

	/** C-25: one section-sign stripper that keeps `&` and spacing alone. */
	private static void checkChatText() {
		eq("Hello World", ChatText.stripSection("§aHello §lWorld"), "colour and style codes are dropped");
		eq("a&bc", ChatText.stripSection("a&bc"), "ampersand codes are not touched by the section stripper");
		eq("tail§", ChatText.stripSection("tail§"), "a trailing section sign has no code and stays");
		eq("x y", ChatText.stripSection("x y"), "spacing is not normalized");
		eq("", ChatText.stripSection(""), "empty stays empty");
		eq("ab", ChatText.stripFormattingCodes("§aa&Lb"), "the code stripper still drops both kinds");
	}

	/** C-26: nullable-friendly Java whitespace semantics in one place. */
	private static void checkJavaStringSemantics() {
		require(JavaStringSemantics.isBlank(null), "null counts as blank");
		require(JavaStringSemantics.isBlank(" \t "), "unicode whitespace is blank");
		require(!JavaStringSemantics.isBlank(" "), "a no-break space is not Java whitespace");
		require(JavaStringSemantics.trimOrNull(null) == null, "trimOrNull keeps null");
		eq("a b", JavaStringSemantics.trimOrNull("  a b\n"), "trimOrNull trims up to U+0020");
		eq(" x", JavaStringSemantics.trimOrNull(" x "), "trim leaves unicode spaces");
		eq("x", JavaStringSemantics.stripOrNull(" x "), "strip removes unicode spaces");
		eq("x ", JavaStringSemantics.stripLeadingOrNull("  x "), "stripLeading keeps the tail");
	}

	/** C-30: one coin formatter and the shared duration styles keep every old output. */
	private static void checkFormatters() {
		eq("1.5k", CoinFormat.coins(1_500), "thousands");
		eq("3.40M", CoinFormat.coins(3_400_000), "millions");
		eq("1.20B", CoinFormat.coins(1_200_000_000.0), "billions");
		eq("987", CoinFormat.coins(987.0), "units");
		eq("-2.0k", CoinFormat.coins(-2_000.0), "negative values keep their sign");
		eq("3.14", CoinFormat.fixed(3.14159), "two decimals by default");
		eq("3.1", CoinFormat.fixed(3.14159, 1), "one decimal on request");
		eq("1h 5m 3s", DurationText.words(3_903L), "words with all parts");
		eq("4m", DurationText.words(240L), "words skip zero parts");
		eq("0s", DurationText.words(0L), "zero shows seconds");
		eq("0s", DurationText.words(-5L), "negative shows zero");
		eq("1h 05m", DurationText.padded(3_900_000L), "padded hours and minutes");
		eq("45s", DurationText.padded(45_000L), "padded seconds");
		eq("12m 05s", DurationText.padded(725_000L), "padded minutes");
		eq("1h 02m 03s", DurationText.padded(3_723_000L, true), "padded with hour seconds");
		eq("0s", DurationText.padded(-9_000L), "padded negative is zero");
	}

	/** C-29: tolerant readers return null for the wrong type and never throw. */
	private static void checkJsonSafe() {
		JsonObject root = JsonParser.parseString(
			"{\"s\":\"text\",\"n\":12.9,\"big\":1700000000123,\"b\":true,\"o\":{\"k\":1},\"a\":[1],\"ns\":\"7\"}").getAsJsonObject();
		eq("text", JsonSafe.str(root, "s"), "string");
		eq("12.9", JsonSafe.str(root, "n"), "a number reads as text");
		require(JsonSafe.str(root, "o") == null && JsonSafe.str(root, "a") == null && JsonSafe.str(root, "missing") == null,
			"objects, arrays and missing keys are not text");
		require(JsonSafe.str((JsonObject) null, "s") == null, "a null object is null");
		require(JsonSafe.obj(root, "o") != null && JsonSafe.obj(root, "s") == null, "obj only accepts objects");
		require(Long.valueOf(12L).equals(JsonSafe.longOrNull(root, "n")), "a fraction is cut off");
		require(Long.valueOf(1_700_000_000_123L).equals(JsonSafe.longOrNull(root, "big")), "a large integer stays exact");
		require(JsonSafe.longOrNull(root, "ns") == null, "a numeric string is not a number");
		require(Integer.valueOf(12).equals(JsonSafe.intOrNull(root, "n")), "int reads a number");
		require(Double.valueOf(12.9).equals(JsonSafe.doubleOrNull(root, "n")), "double reads a number");
		require(JsonSafe.bool(root, "b") && !JsonSafe.bool(root, "s") && !JsonSafe.bool(root, "missing"), "bool is strict");
	}

	/** C-31: the prefix lives in one class. */
	private static void checkChatNotice() {
		eq("[GeilerAddons] hi", ChatNotice.prefixed("hi"), "plain prefix");
		eq("§6[GeilerAddons] §ahi", ChatNotice.goldPrefixed("§ahi"), "gold prefix");
	}

	/** C-28: one resolver for the mod folder. */
	private static void checkModPaths() {
		FabricCheckEnvironment.initializeConfigDirectory();
		Path dir = ModPaths.dir();
		eq("geileraddons", dir.getFileName().toString(), "the mod folder name");
		require(dir.equals(ModPaths.dirOrNull()), "dirOrNull agrees with dir once Fabric has a config path");
		require(dir.resolve("a/b.json").equals(ModPaths.fileOrNull("a/b.json")), "fileOrNull resolves below the folder");
	}

	/** C-24: the diagnostics clock and heartbeat no longer depend on each module's early-return paths. */
	private static void checkDiagnosticsLifecycle() {
		List<String> lines = new ArrayList<>();
		int[] activations = {0};
		ModuleDiagnostics diagnostics = new ModuleDiagnostics(Category.F7, () -> "Probe", 8, 10L, 200,
			(category, module, tick, line) -> lines.add(tick + " " + line),
			(category, module, on) -> activations[0]++);
		diagnostics.endClientTick();
		require(lines.isEmpty() && activations[0] == 0, "a disabled diagnostics writes nothing");

		diagnostics.enable("x=1");
		diagnostics.enable("x=1");
		eq("1", String.valueOf(activations[0]), "enabling twice activates the log source once");
		diagnostics.endClientTick();
		require(diagnostics.getTick() == 0L, "the first end of tick only records the clock");
		require(lines.stream().anyMatch(line -> line.contains("STATUS idle")), "an idle heartbeat is written when no status was");
		for (int i = 0; i < 3; i++) diagnostics.endClientTick();
		require(diagnostics.getTick() == 3L, "a module that never advances is advanced once per client tick");

		// A module that advances itself each tick is left alone.
		diagnostics.advance();
		diagnostics.endClientTick();
		require(diagnostics.getTick() == 4L, "an advancing module is not advanced twice");

		lines.clear();
		for (int i = 0; i < 12; i++) {
			diagnostics.advance();
			diagnostics.endClientTick();
		}
		long idle = lines.stream().filter(line -> line.contains("STATUS idle")).count();
		require(idle == 1L, "the idle heartbeat follows the status interval, saw " + idle);

		for (int i = 0; i < 10; i++) diagnostics.advance();
		diagnostics.status(suppressed -> "own suppressedEvents=" + suppressed);
		lines.clear();
		for (int i = 0; i < 5; i++) {
			diagnostics.advance();
			diagnostics.endClientTick();
		}
		require(lines.stream().noneMatch(line -> line.contains("STATUS idle")), "no idle line while the module's own status is fresh");

		diagnostics.disable();
		diagnostics.disable();
		eq("2", String.valueOf(activations[0]), "disabling twice releases the log source once");
		require(!diagnostics.getActive(), "disabled");
		lines.clear();
		diagnostics.endClientTick();
		require(lines.isEmpty(), "no end-of-tick line once disabled");
	}

	/** C-24: Module registers its diagnostics, ticks them and releases them on disable. */
	private static void checkModuleOwnsDiagnostics() {
		FabricCheckEnvironment.initializeConfigDirectory();
		ModuleDiagnostics[] holder = new ModuleDiagnostics[1];
		Module module = new Module("Audit2e Probe", "probe", Category.F7) {
			{
				holder[0] = moduleDiagnostics(Category.F7, 8, 10L, 200);
			}
		};
		ModuleDiagnostics diagnostics = holder[0];
		module.setEnabled(true);
		diagnostics.enable("probe=1");
		module.endClientTick();
		module.endClientTick();
		require(diagnostics.getTick() == 1L, "Module.endClientTick drives the diagnostics owned by the module");
		module.setEnabled(false);
		require(!diagnostics.getActive(), "disabling the module releases diagnostics it forgot to disable");
	}

	/** C-32: callers get a status instead of re-parsing ids. */
	private static void checkModuleSoundsOutcomes() {
		eq(ModuleSounds.INVALID_ID, ModuleSounds.outcome(null, 1f, 1f), "no id is invalid");
		eq(ModuleSounds.INVALID_ID, ModuleSounds.outcome("Not A Sound!", 1f, 1f), "a malformed id is invalid");
	}

	/** One shared core per behavior: the copies this batch removed do not come back. */
	private static void checkNoParallelCopies() throws IOException {
		Path root = Path.of(KT);
		List<Path> files;
		try (Stream<Path> walk = Files.walk(root)) {
			files = walk.filter(path -> path.toString().endsWith(".kt")).toList();
		}
		for (Path wrapper : new Path[]{root.resolve("macro/MacroJavaStrings.kt"), root.resolve("module/impl/BlockEspStringSemantics.kt")}) {
			require(!Files.exists(wrapper), wrapper.getFileName() + " stays deleted: call JavaStringSemantics directly");
		}
		Pattern sectionRegex = Pattern.compile("Regex\\(\"§\\.\"\\)|Regex\\(\"\"\"§\\.\"\"\"\\)");
		Pattern javaWrapper = Pattern.compile(
			"fun (?:String\\.)?(?:javaTrim|javaStrip|javaIsBlank|isJavaBlank|javaStringTrim|javaStringIsBlank|trimJava|trimLikeJava|stripJavaWhitespace)\\(");
		Pattern hop = Pattern.compile("if \\(!\\w+\\.isSameThread(?:\\(\\))?\\) \\{\\s*\\w+\\.execute \\{[^}]*\\}\\s*return\\s*\\}");
		Pattern configDir = Pattern.compile("FabricLoader\\.getInstance\\(\\)\\.configDir\\??\\s*\\.resolve\\(\"geileraddons[\"/]");
		Pattern sayPrefix = Pattern.compile("(?:PlayerAlerts\\.chat\\(\"§6\\[GeilerAddons\\]|private const val PREFIX = \"§6\\[GeilerAddons\\])");
		Pattern soundLookup = Pattern.compile("BuiltInRegistries\\.SOUND_EVENT\\.getValue\\(");
		Pattern diagnosticsCtor = Pattern.compile("ModuleDiagnostics\\(\\s*Category\\.\\w+,\\s*\\{ name\\(\\) \\}");
		for (Path file : files) {
			String name = file.getFileName().toString();
			String text = Files.readString(file);
			require(!sectionRegex.matcher(text).find(), name + " uses ChatText.stripSection instead of Regex(\"§.\")");
			require(!javaWrapper.matcher(text).find(), name + " calls JavaStringSemantics instead of a local wrapper");
			require(!hop.matcher(text).find(), name + " uses ClientThread.here for the client-thread hand-off");
			if (!name.equals("ModPaths.kt")) {
				require(!configDir.matcher(text).find(), name + " resolves the mod folder through ModPaths");
			}
			require(!sayPrefix.matcher(text).find(), name + " sends its gold prefix through ChatNotice");
			if (!name.equals("ModuleSounds.kt")) {
				require(!soundLookup.matcher(text).find() || name.startsWith("DungeonAssist") || name.equals("EtherwarpModule.kt"),
					name + " plays sounds through ModuleSounds");
			}
			require(!diagnosticsCtor.matcher(text).find(), name + " gets its diagnostics from Module.moduleDiagnostics");
		}
	}

	private static void eq(String expected, String actual, String message) {
		if (!expected.equals(actual)) {
			throw new AssertionError(message + ": expected <" + expected + "> but was <" + actual + ">");
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
