package geiler.addons.client.discord;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Offline checks for Discord emoji shortcodes: the bundled table, `:name:` replacement and autocomplete search. */
public final class DiscordEmojiChecks {
	private DiscordEmojiChecks() { }

	public static void main(String[] args) throws Exception { run(); }

	private static final String SMALL = "{\"categories\":[[\"people\",[[\"\\uD83D\\uDE00\",\"grinning\",\"grinning_face\"],"
		+ "[\"\\u270C\\uFE0F\",\"v\"],[\"\\uD83D\\uDC4D\",\"thumbsup\",\"+1\"],[\"\\uD83D\\uDC4D\\uD83C\\uDFFD\",\"thumbsup_tone3\"]]],"
		+ "[\"symbols\",[[\"\\u2764\\uFE0F\",\"heart\"],[\"\\u262E\\uFE0F\",\"peace\",\"peace_symbol\"]]]]}";

	public static void run() throws Exception {
		DiscordEmoji.Index index = DiscordEmoji.parse(SMALL);
		require(index.getEntries().size() == 6 && index.getCategories().equals(List.of("people", "symbols")), "entries and categories");
		require("✌️".equals(index.getByName().get("v")) && "👍".equals(index.getByName().get("+1")), "names and aliases");
		require(DiscordEmoji.parse("junk").getEntries().isEmpty(), "junk data is empty, not a crash");

		Map<String, String> custom = Map.of("pog", "<:pog:77>", "dance", "<a:dance:78>");
		require(DiscordEmoji.replace("peace :v: and :heart:", index, Map.of()).equals("peace ✌️ and ❤️"), "shortcodes become emoji");
		require(DiscordEmoji.replace(":V: :Thumbsup:", index, Map.of()).equals("✌️ 👍"), "case does not matter");
		require(DiscordEmoji.replace(":nope: 10:30: a:b", index, Map.of()).equals(":nope: 10:30: a:b"), "unknown names and times stay");
		require(DiscordEmoji.replace(":pog: <:pog:77> <a:dance:78> :dance:", index, custom).equals("<:pog:77> <:pog:77> <a:dance:78> <a:dance:78>"),
			"server emoji are sent as Discord tokens and existing tokens are untouched");
		require(DiscordEmoji.replace(":v::v:", index, Map.of()).equals("✌️✌️"), "back to back shortcodes");
		require(DiscordEmoji.replace("https://x.com:443:v:", index, Map.of()).contains("x.com:443"), "a port number is not eaten");

		List<DiscordEmoji.Suggestion> pe = DiscordEmoji.search("pe", index, custom, 8);
		require(pe.size() == 1 && "peace".equals(pe.get(0).getName()) && pe.get(0).getEmoji().equals("☮️"), "prefix matches, one row per emoji: " + pe);
		List<DiscordEmoji.Suggestion> th = DiscordEmoji.search("th", index, custom, 8);
		require(th.size() == 1 && "thumbsup".equals(th.get(0).getName()), "skin tone variants hidden unless asked: " + th);
		require(DiscordEmoji.search("tone", index, custom, 8).size() == 1, "asking for a tone shows it");
		List<DiscordEmoji.Suggestion> po = DiscordEmoji.search("po", index, custom, 8);
		require(po.size() == 1 && po.get(0).getCustom() && "https://cdn.discordapp.com/emojis/77.png?size=32".equals(po.get(0).getUrl()), "server emoji in search");
		require(DiscordEmoji.search("ning", index, custom, 8).get(0).getName().equals("grinning"), "contains match after prefix matches");
		require(DiscordEmoji.search("", index, custom, 8).isEmpty(), "empty query has no suggestions");

		require(DiscordEmoji.query("hi :pe", 6).equals("pe") && DiscordEmoji.query("hi :p", 5) == null
			&& DiscordEmoji.query("hi :pe x", 8) == null && DiscordEmoji.query("10:30", 5) == null && DiscordEmoji.query(":v: :he", 7).equals("he"),
			"autocomplete query at the cursor");
		require(DiscordEmoji.accept("hi :pe", 6, "peace").equals(new kotlin.Pair<>("hi :peace: ", 11)), "accepting a suggestion");

		String bundled = Files.readString(Path.of("src/client/resources/geileraddons/discord-emoji.json"), StandardCharsets.UTF_8);
		DiscordEmoji.Index real = DiscordEmoji.parse(bundled);
		require(real.getEntries().size() > 3000 && real.getCategories().size() == 8, "bundled table loads: " + real.getEntries().size());
		require("✌️".equals(real.getByName().get("v")) && "😂".equals(real.getByName().get("joy"))
			&& "🇩🇪".equals(real.getByName().get("flag_de")), "real shortcodes (:v:, :joy:, :flag_de:)");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
