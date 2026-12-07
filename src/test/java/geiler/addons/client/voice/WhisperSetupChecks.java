package geiler.addons.client.voice;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Offline checks for Whisper detect and install: pinned downloads, finding the files and unpacking the zip. */
public final class WhisperSetupChecks {
	private WhisperSetupChecks() { }

	public static void run() {
		WhisperSetupRules rules = WhisperSetupRules.INSTANCE;
		for (WhisperSetupRules.Pin pin : List.of(rules.getPROGRAM(), rules.getMODEL())) {
			require(pin.getSha256().matches("[0-9a-f]{64}") && pin.getSize() > 0, "pin has a hash and a size");
			require(rules.trusted(URI.create(pin.getUrl())), "pinned url is trusted");
			require(!pin.getUrl().contains("/main/") && !pin.getUrl().contains("latest"), "pinned url cannot move");
		}
		require(rules.trusted(URI.create("https://release-assets.githubusercontent.com/x"))
			&& rules.trusted(URI.create("https://cas-bridge.xethub.hf.co/x")), "download redirects are trusted");
		require(!rules.trusted(URI.create("http://github.com/x")) && !rules.trusted(URI.create("https://github.com.evil.test/x"))
			&& !rules.trusted(URI.create("https://evilgithub.com/x")) && !rules.trusted(URI.create("https://evilhf.co/x")), "other hosts are refused");
		require(rules.confirmed(1_000, 5_000) && !rules.confirmed(0, 5_000) && !rules.confirmed(1_000, 20_000), "install needs a recent first click");
		try {
			Path root = Files.createTempDirectory("whisper-checks");
			try {
				files(rules, root);
			} finally {
				try (Stream<Path> all = Files.walk(root)) {
					all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
				}
			}
		} catch (IOException error) {
			throw new AssertionError("Whisper setup: " + error);
		}
	}

	private static void files(WhisperSetupRules rules, Path root) throws IOException {
		Path zip = root.resolve("good.zip");
		zip(zip, "Release/whisper-cli.exe", "Release/whisper.dll");
		Path out = root.resolve("bin");
		rules.unzip(zip, out);
		Path program = rules.findProgram(List.of(root.resolve("missing"), out), true, 3);
		require(program != null && program.endsWith(Path.of("Release", "whisper-cli.exe")), "program found inside the unpacked zip");
		require(rules.findProgram(List.of(out), false, 3) == null, "the Windows program is not a Linux one");
		require(rules.findProgram(List.of(out), true, 1) == null, "search depth is bounded");

		Path models = Files.createDirectory(root.resolve("models"));
		Files.writeString(models.resolve("ggml-base.bin.part"), "x");
		require(rules.findModel(List.of(models)) == null, "a half download is not a model");
		Files.writeString(models.resolve("ggml-tiny.bin"), "x");
		require(rules.findModel(List.of(models)).endsWith("ggml-tiny.bin"), "any ggml model counts");
		Files.writeString(models.resolve("ggml-base.bin"), "x");
		require(rules.findModel(List.of(models)).endsWith("ggml-base.bin"), "the base model is preferred");

		Path bad = root.resolve("bad.zip");
		zip(bad, "../escaped.txt");
		boolean refused = false;
		try {
			rules.unzip(bad, root.resolve("bad"));
		} catch (IOException expected) {
			refused = true;
		}
		require(refused && !Files.exists(root.resolve("escaped.txt")), "an entry cannot leave the folder");
	}

	private static void zip(Path target, String... names) throws IOException {
		try (OutputStream file = Files.newOutputStream(target); ZipOutputStream out = new ZipOutputStream(file)) {
			for (String name : names) {
				out.putNextEntry(new ZipEntry(name));
				out.write(1);
				out.closeEntry();
			}
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Whisper setup: " + message);
	}
}
