package geiler.addons.client.friends;

import java.util.List;
import java.util.Set;

/** Friends Autofill: /fl and friend chat parsing, command argument detection, name matching (pure). */
public final class FriendListChecks {
	private FriendListChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkParse();
		checkPartial();
		checkMatches();
	}

	private static void checkParse() {
		var page = FriendListRules.INSTANCE.parse(String.join("\n",
			"-----------------------------------------------------",
			"            << Friends (Page 1 of 3) >>",
			"[MVP++] Steve_01 is in SkyBlock",
			"Alex is currently offline",
			"[YOUTUBE] Some_Guy is idle in Limbo",
			"not a name line",
			"-----------------------------------------------------"));
		equals(List.of("Steve_01", "Alex", "Some_Guy"), page.getAdded(), "a /fl page yields every friend name");
		equals(List.of(), page.getRemoved(), "a /fl page removes nothing");

		// Raw /fl text as captured in latest.log 2026-11-29: legacy colour codes inline, real newlines.
		var live = FriendListRules.INSTANCE.parse(String.join("\n",
			"-----------------------------------------------------",
			"                           §6Friends (Page 1 of 5) >>",
			"§a§lich_liebe_Pizza1 §eis in SkyBlock - Safari",
			"§b§lJstLnrt §cis currently offline",
			"§b_Raea §cis currently offline",
			"-----------------------------------------------------"));
		equals(List.of("ich_liebe_Pizza1", "JstLnrt", "_Raea"), live.getAdded(), "a live /fl page with colour codes yields names");

		var noHeader = FriendListRules.INSTANCE.parse("Notch is in a Lobby");
		check(noHeader == null, "a name line without the Friends header is not read (could be any chat)");

		equals(List.of("Jeb_"), FriendListRules.INSTANCE.parse("You are now friends with [VIP] Jeb_").getAdded(),
			"a new friend is added with the rank stripped");
		equals(List.of("Dinnerbone"),
			FriendListRules.INSTANCE.parse("----\nYou removed [MVP+] Dinnerbone from your friends list!\n----").getRemoved(),
			"a removed friend is dropped");
		equals(List.of("Grumm"), FriendListRules.INSTANCE.parse("Friend > Grumm joined.").getAdded(),
			"friend join lines confirm a friend");
		check(FriendListRules.INSTANCE.parse("Guild > Grumm joined.") == null, "guild joins are not friends");
		check(FriendListRules.INSTANCE.parse("Hello there") == null, "other chat is ignored");
	}

	private static void checkPartial() {
		equals("St", FriendListRules.INSTANCE.partial("/msg St"), "/msg takes a name first");
		equals("", FriendListRules.INSTANCE.partial("/visit "), "an empty name slot still suggests");
		equals("a", FriendListRules.INSTANCE.partial("/p invite a"), "/p invite takes a name");
		equals("a", FriendListRules.INSTANCE.partial("/P a"), "/p <name> is the invite shorthand, any case");
		equals("x", FriendListRules.INSTANCE.partial("/f remove x"), "/f remove takes a name");
		check(FriendListRules.INSTANCE.partial("/msg Steve hi") == null, "the message text is not a name slot");
		check(FriendListRules.INSTANCE.partial("/warp hu") == null, "other commands are not touched");
		check(FriendListRules.INSTANCE.partial("msg St") == null, "plain chat is not a command");
		check(FriendListRules.INSTANCE.partial("/msg") == null, "the command word itself is not a name slot");
	}

	private static void checkMatches() {
		Set<String> names = new java.util.LinkedHashSet<>(List.of("steve", "Stan", "Alex", "Steve_01"));
		equals(List.of("Stan", "steve", "Steve_01"), FriendListRules.INSTANCE.matches(names, "st", 10),
			"prefix match ignores case and sorts by name");
		equals(List.of("Alex"), FriendListRules.INSTANCE.matches(names, "ALEX", 10), "an exact name matches itself");
		equals(2, FriendListRules.INSTANCE.matches(names, "", 2).size(), "the list is capped");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static void equals(Object expected, Object actual, String message) {
		if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
	}
}
