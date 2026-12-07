package geiler.addons.client.net;

import java.io.IOException;
import java.net.http.HttpTimeoutException;

public final class HttpTimeoutRulesChecks {
	private HttpTimeoutRulesChecks() { }

	public static void run() {
		check(HttpTimeoutRules.isTimeout(new HttpTimeoutException("request timed out")), "the JDK request timeout is a timeout");
		check(HttpTimeoutRules.isTimeout(new IOException("wrapper", new HttpTimeoutException("request timed out"))),
			"a timeout wrapped in another failure is still a timeout");
		check(!HttpTimeoutRules.isTimeout(new IOException("HTTP 429 (retry after 3)")), "a rate limit is not a timeout");
		check(!HttpTimeoutRules.isTimeout(new IOException("Refusing an untrusted endpoint")), "a refused endpoint is not a timeout");

		String text = HttpTimeoutRules.failureText(new HttpTimeoutException("request timed out"));
		check(text.contains("20 s") && !text.contains("request timed out"), "a timeout reads as the profile server not answering: " + text);
		check(HttpTimeoutRules.failureText(new IOException("HTTP 503")).equals("HTTP 503"), "other failures keep their text");
		check(HttpTimeoutRules.PROFILE_ATTEMPTS == 2, "a timed out profile is asked for once more");
		check(HttpTimeoutRules.attemptSeconds(1) == 7L, "a stalled first try is given up early");
		check(HttpTimeoutRules.attemptSeconds(2) == HttpTimeoutRules.PROFILE_TIMEOUT_SECONDS, "the retry gets the full time");
		gzip();
	}

	private static void gzip() {
		byte[] text = "{\"a\":1}".repeat(200).getBytes(java.nio.charset.StandardCharsets.UTF_8);
		java.io.ByteArrayOutputStream packed = new java.io.ByteArrayOutputStream();
		try (java.util.zip.GZIPOutputStream out = new java.util.zip.GZIPOutputStream(packed)) {
			out.write(text);
			out.finish();
			check(java.util.Arrays.equals(BoundedHttpBodyReader.decode(packed.toByteArray(), "gzip", text.length), text), "a gzip body is unpacked");
			check(BoundedHttpBodyReader.decode(text, null, text.length) == text, "a plain body is passed through");
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		try {
			BoundedHttpBodyReader.decode(packed.toByteArray(), "gzip", text.length - 1);
			check(false, "an unpacked body over the cap is refused");
		} catch (IOException expected) {
			check(expected.getMessage().contains("exceeded"), expected.getMessage());
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("HttpTimeoutRulesChecks: " + message);
	}
}
