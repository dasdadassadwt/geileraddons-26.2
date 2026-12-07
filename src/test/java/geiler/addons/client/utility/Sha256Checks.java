package geiler.addons.client.utility;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The one SHA-256 helper: published test vectors, the shortened forms callers use, and the file form. */
public final class Sha256Checks {
	private Sha256Checks() { }

	private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

	public static void run() throws Exception {
		check(ABC.equals(Sha256.hex("abc")), "text vector");
		check(ABC.equals(Sha256.hex("abc".getBytes(StandardCharsets.UTF_8))), "bytes vector");
		check(ABC.substring(0, 16).equals(Sha256.hex("abc", 8)), "an 8-byte prefix is 16 hex characters");
		check(ABC.substring(0, 24).equals(Sha256.hex("abc", 12)), "a 12-byte prefix is 24 hex characters");
		check("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855".equals(Sha256.hex("")), "empty vector");
		check(ABC.equals(Sha256.hexOf(Sha256.digest("abc".getBytes(StandardCharsets.UTF_8)))), "hex of a finished digest");
		var streaming = Sha256.newDigest();
		streaming.update((byte) 'a');
		streaming.update("bc".getBytes(StandardCharsets.UTF_8));
		check(ABC.equals(Sha256.hexOf(streaming.digest())), "a streaming digest agrees");
		Path file = Files.createTempFile("sha256-check", ".bin");
		try {
			Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));
			check(ABC.equals(Sha256.ofFile(file)), "a file hashes like its bytes");
		} finally {
			Files.deleteIfExists(file);
		}
		System.out.println("Sha256Checks passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
