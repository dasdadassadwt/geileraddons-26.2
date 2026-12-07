package geiler.addons.client.account;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Offline checks for the pure token-decoding helpers behind the Session login screen: the JWT {@code exp} decode, the
 * undashed-id to {@link UUID} conversion and the Fetch-token status line. The network and account-switch paths touch
 * Minecraft and are exercised live, not here.
 */
public final class TokenLoginChecks {
	private TokenLoginChecks() {
	}

	public static void run() {
		checkExpiry();
		checkUuid();
		checkPreview();
	}

	/** A real access token is a JWT whose middle segment carries an epoch-second {@code exp}. */
	private static String jwt(long exp) {
		Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
		String header = encoder.encodeToString("{}".getBytes(StandardCharsets.UTF_8));
		String payload = encoder.encodeToString(("{\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8));
		return header + "." + payload + ".signature";
	}

	private static void checkExpiry() {
		assertEquals(1_700_000_000L, TokenLogin.INSTANCE.expirySeconds(jwt(1_700_000_000L)), "exp is read from the JWT payload");
		assertTrue(TokenLogin.INSTANCE.expirySeconds("not-a-jwt") == null, "a non-JWT token has no readable exp");
		assertTrue(TokenLogin.INSTANCE.expirySeconds("one.two.three") == null, "a non-base64 payload decodes to no exp");
	}

	private static void checkUuid() {
		assertEquals(UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"),
			TokenLogin.INSTANCE.uuidFromUndashed("069a79f444e94726a5befca90e38aaf5"), "an undashed id becomes its UUID");
		assertTrue(TokenLogin.INSTANCE.uuidFromUndashed("069a79f4-44e9-4726-a5be-fca90e38aaf5") == null,
			"a dashed id is not 32 hex characters");
		assertTrue(TokenLogin.INSTANCE.uuidFromUndashed("zz") == null, "a short id is rejected");
	}

	private static void checkPreview() {
		String token = jwt(1_700_000_000L);
		String preview = TokenLogin.INSTANCE.preview(token);
		assertTrue(preview.startsWith(token.substring(0, 12) + "..."), "the preview shows the first 12 characters then an ellipsis");
		assertTrue(preview.endsWith("expires 2023-11-14 22:13 UTC"), "the preview shows the decoded UTC expiry");
		assertTrue(TokenLogin.INSTANCE.preview("short").endsWith("expiry unknown"), "a token with no exp reads as unknown");
	}

	private static void assertTrue(boolean value, String label) {
		if (!value) throw new AssertionError(label);
	}

	private static void assertEquals(Object expected, Object actual, String label) {
		if (!java.util.Objects.equals(expected, actual)) {
			throw new AssertionError(label + ": expected " + expected + ", got " + actual);
		}
	}
}
