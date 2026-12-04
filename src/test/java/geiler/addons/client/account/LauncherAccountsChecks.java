package geiler.addons.client.account;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline checks for Account Switcher with made-up accounts: finding the launcher, the fields read and expiry. */
public final class LauncherAccountsChecks {
	private LauncherAccountsChecks() { }

	private static final String FIXTURE = "{\"accounts\":[" +
		"{\"type\":\"MSA\",\"msa\":{\"refresh_token\":\"fake-refresh\"},\"profile\":{\"capes\":[{\"id\":\"c\"}],\"id\":\"0123456789abcdef0123456789abcdef\",\"name\":\"Alpha\"}," +
		"\"ygg\":{\"exp\":2000,\"iat\":1000,\"token\":\"fake-token\"},\"active\":true}," +
		"{\"type\":\"Offline\",\"profile\":{\"id\":\"0123456789abcdef0123456789abcdef\",\"name\":\"Off\"},\"ygg\":{\"token\":\"0\"}}," +
		"{\"type\":\"MSA\",\"profile\":{\"id\":\"broken\",\"name\":\"Bad\"},\"ygg\":{\"exp\":2000,\"token\":\"x\"}}," +
		"{\"type\":\"MSA\",\"profile\":{\"id\":\"ffffffffffffffffffffffffffffffff\",\"name\":\"NoToken\"}}" +
		"],\"formatVersion\":3}";

	public static void run() {
		try {
			checkParse();
			checkFind();
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	private static void checkParse() throws IOException {
		List<LauncherAccounts.Account> accounts = LauncherAccounts.INSTANCE.parse(new StringReader(FIXTURE));
		require(accounts.size() == 1, "only complete Microsoft accounts");
		LauncherAccounts.Account account = accounts.get(0);
		require(account.getName().equals("Alpha") && account.getToken().equals("fake-token") && account.getExpiresSeconds() == 2000, "fields");
		require(account.getId().toString().equals("01234567-89ab-cdef-0123-456789abcdef"), "undashed id");
		require(!account.expired(1000) && account.expired(1950) && account.expired(3000), "expiry with a margin");
		require(!account.toString().contains("fake-token"), "a token never reaches a log through toString");
		require(fails("{\"accounts\":[],\"formatVersion\":9}"), "unknown format is refused");
		require(fails("not json"), "broken file is refused");
	}

	private static boolean fails(String json) {
		try {
			LauncherAccounts.INSTANCE.parse(new StringReader(json));
			return false;
		} catch (IOException e) {
			return true;
		}
	}

	private static void checkFind() throws IOException {
		Path root = Files.createTempDirectory("launcher-checks");
		Path game = Files.createDirectories(root.resolve("AnyFork/instances/My Pack/minecraft"));
		require(LauncherAccounts.INSTANCE.find(game, null) == null, "no accounts file yet");
		Path file = Files.writeString(root.resolve("AnyFork/accounts.json"), "{}");
		require(file.equals(LauncherAccounts.INSTANCE.find(game, null)), "found above the game folder");
		require(file.equals(LauncherAccounts.INSTANCE.find(root, game.getParent().toString())), "found above INST_DIR");
		Path loose = Files.createDirectories(root.resolve("other/minecraft"));
		Files.writeString(root.resolve("other/accounts.json"), "{}");
		require(LauncherAccounts.INSTANCE.find(loose, null) == null, "a folder without instances is not a launcher");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Account Switcher: " + message);
	}
}
