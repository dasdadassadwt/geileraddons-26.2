package geiler.addons.client.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Offline checks for the one-line config text and share codes. */
public final class ConfigClipboardChecks {
	private ConfigClipboardChecks() { }

	public static void run() throws IOException {
		byte[] archive = "zip bytes é\u0000ÿ".getBytes(StandardCharsets.UTF_8);
		String text = ConfigClipboard.encode(archive);
		check(text.startsWith("GA1:") && java.util.Arrays.equals(archive, ConfigClipboard.decode(text)), "text round-trips");
		String wrapped = "  " + text.substring(0, 10) + "\n " + text.substring(10) + "\r\n";
		check(java.util.Arrays.equals(archive, ConfigClipboard.decode(wrapped)), "wrapped lines and spaces are ignored");
		rejects(null);
		rejects("");
		rejects("GA1:");
		rejects("hello");
		rejects("GA1:@@@not base64@@@");
		check(ConfigClipboard.isCode("GLYYZHHMB") && ConfigClipboard.isCode(" abc123 "), "short codes are accepted");
		check(!ConfigClipboard.isCode("../x") && !ConfigClipboard.isCode("") && !ConfigClipboard.isCode("a b c d e"), "paths and blanks are not codes");
	}

	private static void rejects(String value) {
		try {
			ConfigClipboard.decode(value);
		} catch (IOException expected) {
			return;
		}
		throw new IllegalStateException("ConfigClipboardChecks: should reject: " + value);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("ConfigClipboardChecks: " + message);
	}
}
