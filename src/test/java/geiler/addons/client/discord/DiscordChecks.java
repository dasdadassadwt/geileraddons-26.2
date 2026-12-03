package geiler.addons.client.discord;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Offline checks for Discord Chat: channels and forums, messages, mentions, emoji, layout, uploads and rate limits. */
public final class DiscordChecks {
	private DiscordChecks() { }

	public static void main(String[] args) throws Exception { run(); }

	public static void run() {
		checkVisibility();
		checkMessages();
		checkPayload();
		checkMultipart();
		checkRateLimit();
		checkRedaction();
		checkForum();
		checkSegments();
		checkEmoji();
		checkLayout();
		checkClipboardOutput();
	}

	// PowerShell may print a "#< CLIXML" progress record around the real answer; it must not hide it.
	private static void checkClipboardOutput() {
		String clixml = "#< CLIXML\r\nIMG\r\n<Objs Version=\"1.1.0.1\"><Obj S=\"progress\"></Obj></Objs>";
		require("IMG".equals(DiscordAttachments.clipboardAnswer(clixml)), "image answer survives CLIXML noise");
		require("FILE:C:\\a b.png".equals(DiscordAttachments.clipboardAnswer("#< CLIXML\nFILE:C:\\a b.png\n<Objs/>")), "file answer survives CLIXML noise");
		require("IMG".equals(DiscordAttachments.clipboardAnswer("IMG")), "plain image answer");
		require(DiscordAttachments.clipboardAnswer("") == null, "empty output");
		require(DiscordAttachments.clipboardAnswer("#< CLIXML\n<Objs/>") == null, "noise only");
	}

	private static final String GUILD = "100";
	// @everyone may view, read history and send by default.
	private static final String ROLES = "[{\"id\":\"100\",\"name\":\"@everyone\",\"permissions\":\"" + ((1L << 10) | (1L << 11) | (1L << 16)) + "\"},"
		+ "{\"id\":\"200\",\"name\":\"Mod\",\"permissions\":\"8\"}]";

	private static String channel(String id, int type, String name, int position, String parent, String overwrites) {
		return "{\"id\":\"" + id + "\",\"type\":" + type + ",\"name\":\"" + name + "\",\"position\":" + position
			+ (parent == null ? "" : ",\"parent_id\":\"" + parent + "\"") + ",\"permission_overwrites\":[" + overwrites + "]}";
	}

	private static String everyone(long allow, long deny) {
		return "{\"id\":\"100\",\"type\":0,\"allow\":\"" + allow + "\",\"deny\":\"" + deny + "\"}";
	}

	private static void checkVisibility() {
		String channels = "[" + String.join(",",
			channel("1", 4, "Info", 0, null, ""),
			channel("2", 4, "Staff", 1, null, everyone(0, 1L << 10)),
			channel("10", 5, "announcements", 0, "1", everyone(0, 1L << 11)),
			channel("11", 0, "highlights", 1, "1", ""),
			channel("12", 0, "general", 0, null, ""),
			channel("20", 0, "staff-chat", 0, "2", everyone(0, 1L << 10)),
			channel("21", 0, "opened-up", 1, "2", everyone(1L << 10, 0)),
			channel("30", 2, "Voice", 2, "1", "")) + "]";
		List<DiscordChannel> visible = DiscordCore.visibleChannels(channels, ROLES, GUILD);
		List<String> names = visible.stream().map(DiscordChannel::getName).toList();
		require(names.equals(List.of("general", "announcements", "highlights", "opened-up")),
			"only text/announcement/forum channels @everyone can see, sorted by category then position: " + names);
		DiscordChannel announcements = visible.get(1);
		require(!announcements.getWritable() && "Info".equals(announcements.getCategory()), "announcement with send denied is read-only");
		require(visible.get(2).getWritable() && !visible.get(2).getForum(), "highlights is writable for members");
		require(DiscordCore.visibleChannels("not json", ROLES, GUILD).isEmpty(), "junk channel list shows nothing");
		String noHistory = "[{\"id\":\"100\",\"permissions\":\"" + (1L << 10) + "\"}]";
		require(DiscordCore.visibleChannels(channels, noHistory, GUILD).isEmpty(), "view without read history hides channels");
		require(DiscordCore.channelNames(channels).get("21").equals("opened-up"), "channel names for #mentions");
		require(DiscordCore.roleNames(ROLES).get("200").equals("Mod"), "role names for @role mentions");
		require(DiscordCore.guildEmojis("[{\"id\":\"7\",\"name\":\"pog\"},{\"id\":\"8\",\"name\":\"dance\",\"animated\":true},{\"id\":\"9\",\"name\":\"gone\",\"available\":false}]")
			.equals(Map.of("pog", "<:pog:7>", "dance", "<a:dance:8>")), "server emoji tokens, unavailable ones skipped");
	}

	private static final String MESSAGES = "[" +
		"{\"id\":\"3\",\"type\":19,\"content\":\"reply <@8>\",\"timestamp\":\"2026-11-28T10:00:02.000000+00:00\"," +
		"\"author\":{\"id\":\"9\",\"username\":\"bob\",\"global_name\":\"Bob\",\"avatar\":\"abc\"},\"attachments\":[]," +
		"\"mentions\":[{\"id\":\"8\",\"username\":\"amy\",\"global_name\":null}]," +
		"\"referenced_message\":{\"id\":\"1\",\"content\":\"hi\",\"author\":{\"id\":\"8\",\"username\":\"amy\"}},\"extra\":{\"x\":1}}," +
		"{\"id\":\"2\",\"type\":0,\"content\":\"\",\"timestamp\":\"2026-11-28T10:00:01.000000+00:00\",\"webhook_id\":\"77\"," +
		"\"author\":{\"id\":\"77\",\"username\":\"Steve\",\"avatar\":null,\"bot\":true}," +
		"\"attachments\":[{\"id\":\"5\",\"filename\":\"shot.png\",\"url\":\"https://cdn/x.png\",\"proxy_url\":\"https://media/x.png\"," +
		"\"content_type\":\"image/png\",\"width\":800,\"height\":450,\"size\":12345}]," +
		"\"embeds\":[{\"image\":{\"url\":\"https://e/i.png\",\"proxy_url\":\"https://media/i.png\",\"width\":10,\"height\":20}}]}," +
		"{\"id\":\"1\",\"type\":0,\"content\":\"hi\",\"timestamp\":\"2026-11-28T10:00:00.000000+00:00\",\"author\":{\"id\":\"8\",\"username\":\"amy\",\"discriminator\":\"0\"}}," +
		"{\"id\":\"0\",\"type\":7,\"content\":\"\",\"author\":{\"id\":\"8\",\"username\":\"amy\"}}]";

	private static void checkMessages() {
		List<DiscordMessage> list = DiscordCore.parseMessages(MESSAGES);
		require(list.size() == 3, "join/system messages are dropped, size=" + list.size());
		require("1".equals(list.get(0).getId()) && "3".equals(list.get(2).getId()), "oldest message first");
		DiscordMessage amy = list.get(0);
		require("amy".equals(amy.getAuthor()) && amy.getAvatarUrl().contains("embed/avatars/"), "no avatar uses a default avatar");
		DiscordMessage hook = list.get(1);
		require(hook.getWebhook() && "Steve".equals(hook.getAuthor()) && hook.getContent().isEmpty(), "webhook author and empty text");
		require(hook.getImages().size() == 2 && hook.getImages().get(0).getWidth() == 800
			&& "https://media/x.png".equals(hook.getImages().get(0).getUrl()), "attachment and embed images use the media proxy");
		DiscordMessage bob = list.get(2);
		require("Bob".equals(bob.getAuthor()) && bob.getAvatarUrl().equals("https://cdn.discordapp.com/avatars/9/abc.png?size=32"),
			"global name and avatar hash");
		require("amy".equals(bob.getReplyTo()), "reply shows who it answers");
		require("amy".equals(bob.getMentions().get("8")), "mentioned users are named from the message");
		require(bob.getTimeMs() > amy.getTimeMs(), "timestamps are parsed");
		require(DiscordCore.parseMessages("{}").isEmpty() && DiscordCore.parseMessages("").isEmpty(), "junk bodies show nothing");
		require(DiscordCore.canLoadOlder(10, true) && !DiscordCore.canLoadOlder(0, true)
			&& !DiscordCore.canLoadOlder(DiscordCore.MAX_HISTORY, true) && !DiscordCore.canLoadOlder(10, false),
			"older-history loading stops at MAX_HISTORY or when no older messages remain");
		List<DiscordMessage> existing = new java.util.ArrayList<>();
		for (int i = 100; i < 100 + DiscordCore.MAX_HISTORY; i++) {
			existing.add(new DiscordMessage(String.valueOf(i), "a", "", false, "", 0L, List.of(), null, Map.of()));
		}
		List<DiscordMessage> older = List.of(new DiscordMessage("1", "a", "", false, "", 0L, List.of(), null, Map.of()));
		List<DiscordMessage> mergedOlder = DiscordCore.mergeOlder(existing, older);
		require(mergedOlder.size() == DiscordCore.MAX_HISTORY && mergedOlder.get(0).getId().equals("100"),
			"merging older at cap stays bounded at MAX_HISTORY");
		List<DiscordMessage> newer = List.of(new DiscordMessage("9999", "a", "", false, "", 0L, List.of(), null, Map.of()));
		List<DiscordMessage> mergedNewer = DiscordCore.mergeNewer(existing, newer);
		require(mergedNewer.size() == DiscordCore.MAX_HISTORY && mergedNewer.get(mergedNewer.size() - 1).getId().equals("9999"),
			"merging newer keeps unified MAX_HISTORY instead of truncating back to half");
	}

	private static void checkPayload() {
		String json = DiscordCore.webhookPayload("Notch", "069a79f444e94726a5befca90e38aaf5", "hello @everyone");
		require(json.contains("\"allowed_mentions\":{\"parse\":[]}"), "no mention pings: " + json);
		require(json.contains("\"username\":\"Notch\"") && json.contains("mc-heads.net/avatar/069a79f444e94726a5befca90e38aaf5"),
			"Minecraft name and face: " + json);
		require("Player".equals(DiscordCore.webhookName("")) && !DiscordCore.webhookName("DiscordFan").toLowerCase().contains("discord")
			&& !DiscordCore.webhookName("clydeX").toLowerCase().contains("clyde"), "names Discord refuses are changed");
		require(DiscordCore.trimContent("x".repeat(2500)).length() == 2000, "text is cut to 2000 characters");
		require(DiscordCore.scaledUrl(new DiscordImage("https://media.discordapp.net/a.webp?ex=1", 800, 400), 240)
			.equals("https://media.discordapp.net/a.webp?ex=1&width=240&height=120&format=png"), "proxy images are scaled and served as PNG");
	}

	private static void checkMultipart() {
		byte[] png = new byte[] {1, 2, 3};
		byte[] body = DiscordCore.multipart("BOUND", "{\"content\":\"x\"}", List.of(new DiscordUpload("a.png", "image/png", png)));
		String text = new String(body, StandardCharsets.ISO_8859_1);
		require(text.startsWith("--BOUND\r\n") && text.endsWith("--BOUND--\r\n"), "boundaries");
		require(text.contains("name=\"payload_json\"") && text.contains("name=\"files[0]\"; filename=\"a.png\"")
			&& text.contains("Content-Type: image/png"), "payload and file parts");
		require(DiscordCore.uploadProblem(List.of(new DiscordUpload("big.png", "image/png", new byte[DiscordCore.MAX_UPLOAD_BYTES + 1]))) != null,
			"uploads over 10 MB are refused");
		require(DiscordCore.uploadProblem(List.of(new DiscordUpload("a.png", "image/png", png))) == null, "small upload is fine");
		require(DiscordCore.safeFileName("my \"shot\".png").equals("my_shot_.png"), "file names cannot break the header");
	}

	private static void checkRateLimit() {
		DiscordRateLimiter limiter = new DiscordRateLimiter();
		require(limiter.waitMs(0L) == 0L, "no wait at start");
		limiter.onResponse(429, Map.of(), "{\"retry_after\":1.5,\"global\":false}", 1_000L);
		require(limiter.waitMs(1_000L) == 1_500L, "429 waits retry_after");
		limiter.onResponse(200, Map.of("x-ratelimit-remaining", "0", "x-ratelimit-reset-after", "2"), "", 5_000L);
		require(limiter.waitMs(5_000L) == 2_000L && limiter.waitMs(8_000L) == 0L, "remaining 0 waits until the bucket resets");
		limiter.onResponse(200, Map.of("x-ratelimit-remaining", "4", "x-ratelimit-reset-after", "2"), "", 9_000L);
		require(limiter.waitMs(9_000L) == 0L, "remaining requests do not wait");
		require(limiter.getLimited() == 2, "limited count for diagnostics");
	}

	private static void checkRedaction() {
		// Fake token built from parts so secret scanners do not flag the test.
		String token = String.join(".", "MTIzNDU2Nzg5MDEyMzQ1Njc4", "GabcDE", "xyz".repeat(11) + "x");
		String line = DiscordCore.safe("HTTP fail Authorization: Bot " + token + " body", token);
		require(!line.contains(token) && line.contains("***"), "token never reaches a log line");
		require(DiscordCore.safe("plain", "").equals("plain"), "no token, no change");
		require(DiscordCore.maskToken(token).length() < token.length() && !DiscordCore.maskToken(token).contains("xyzxyz"), "masked token");
	}

	private static void checkForum() {
		String channels = "[" + String.join(",",
			channel("40", 15, "mod-ideas", 5, null, ""),
			channel("41", 15, "staff-forum", 6, null, everyone(0, 1L << 10)),
			channel("42", 15, "no-replies", 7, null, everyone(0, 1L << 38))) + "]";
		String roles = "[{\"id\":\"100\",\"permissions\":\"" + ((1L << 10) | (1L << 11) | (1L << 16) | (1L << 38)) + "\"}]";
		List<DiscordChannel> visible = DiscordCore.visibleChannels(channels, roles, GUILD);
		require(visible.size() == 2 && visible.get(0).getForum() && visible.get(0).getReplyable(), "forums are listed like channels: " + visible);
		require(!visible.get(1).getReplyable() && visible.get(1).getWritable(), "reply permission is separate from new posts");
		String active = "{\"threads\":[{\"id\":\"500\",\"name\":\"Old\",\"parent_id\":\"40\",\"message_count\":3,\"last_message_id\":\"1000\"},"
			+ "{\"id\":\"501\",\"name\":\"Other forum\",\"parent_id\":\"99\",\"last_message_id\":\"9000\"},"
			+ "{\"id\":\"502\",\"name\":\"New\",\"parent_id\":\"40\",\"message_count\":7,\"last_message_id\":\"5000\",\"thread_metadata\":{\"locked\":true}}]}";
		String archived = "{\"threads\":[{\"id\":\"503\",\"name\":\"Archived\",\"parent_id\":\"40\",\"last_message_id\":\"2000\",\"thread_metadata\":{\"archived\":true}},"
			+ "{\"id\":\"500\",\"name\":\"Old\",\"parent_id\":\"40\",\"last_message_id\":\"1000\"}]}";
		List<DiscordThread> threads = DiscordCore.parseThreads(List.of(active, archived, "junk"), "40");
		require(threads.stream().map(DiscordThread::getName).toList().equals(List.of("New", "Archived", "Old")),
			"posts of this forum only, newest activity first, no duplicates: " + threads);
		require(threads.get(0).getLocked() && threads.get(0).getMessages() == 7 && threads.get(1).getArchived(), "locked, archived and count");
		String payload = DiscordCore.webhookPayload("Notch", "u", "body", "My idea");
		require(payload.contains("\"thread_name\":\"My idea\""), "new forum post carries its title: " + payload);
		require(!DiscordCore.webhookPayload("Notch", "u", "x").contains("thread_name"), "normal message has no title");
	}

	private static String kinds(List<DiscordSeg> segs) {
		StringBuilder b = new StringBuilder();
		for (DiscordSeg s : segs) b.append(s.getKind().name().charAt(0)).append(':').append(s.getText()).append('|');
		return b.toString();
	}

	private static List<DiscordSeg> segs(String text) {
		return DiscordCore.segments(text, Map.of(), Map.of(), Map.of());
	}

	private static void checkSegments() {
		Map<String, String> users = Map.of("1", "lnrt");
		Map<String, String> roles = Map.of("2", "Mod");
		Map<String, String> channels = Map.of("3", "general");
		List<DiscordSeg> segs = DiscordCore.segments("<@1> hi <@!1> <@&2> <#3> <@9> @everyone <:pog:77> <a:dance:78>", users, roles, channels);
		String k = kinds(segs);
		require(k.equals("M:@lnrt|T: hi |M:@lnrt|T: |M:@Mod|T: |M:#general|T: |M:@unknown-user|T: |M:@everyone|T: |E::pog:|T: |E::dance:|"), k);
		require("9".equals(segs.get(8).getRef()), "unknown user keeps its id so the name can be fetched");
		require(segs.get(12).getUrl().equals("https://cdn.discordapp.com/emojis/77.png?size=32"), "custom emoji image: " + segs.get(12).getUrl());
		List<DiscordSeg> time = segs("at <t:0:R>");
		require(time.size() == 2 && time.get(1).getKind() == DiscordSeg.Kind.MENTION, "timestamps are shown as dates");
		require(segs("").isEmpty(), "empty text");
		require(DiscordCore.mentionNames("[{\"id\":\"5\",\"username\":\"amy\",\"global_name\":\"Amy\"}]").equals(Map.of("5", "Amy")), "mention names");
	}

	private static void checkEmoji() {
		String k = kinds(segs("hi \uD83D\uDE00!"));
		require(k.equals("T:hi |E:\uD83D\uDE00|T:!|"), k);
		require(DiscordCore.twemojiUrl("\uD83D\uDE00").endsWith("/1f600.png"), "basic emoji");
		require(DiscordCore.twemojiUrl("\u2764\uFE0F").endsWith("/2764.png"), "variation selector dropped without ZWJ");
		String family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67";
		require(segs(family).size() == 1 && DiscordCore.twemojiUrl(family).endsWith("/1f468-200d-1f469-200d-1f467.png"), "ZWJ sequence is one emoji");
		String flag = "\uD83C\uDDE9\uD83C\uDDEA";
		require(segs(flag).size() == 1 && DiscordCore.twemojiUrl(flag).endsWith("/1f1e9-1f1ea.png"), "flag pair");
		require(DiscordCore.twemojiUrl("#\uFE0F\u20E3").endsWith("/23-20e3.png") && segs("#\uFE0F\u20E3").size() == 1, "keycap");
		require(segs("\uD83D\uDC4D\uD83C\uDFFD").size() == 1, "skin tone stays with its emoji");
		require(kinds(segs("a\u2192b \u00A9 #1")).equals("T:a\u2192b \u00A9 #1|"), "text arrows, (c) and # stay text");
		require(kinds(segs("\u2600\uFE0F\u2B50")).equals("E:\u2600\uFE0F|E:\u2B50|"), "symbol emoji");
	}

	private static void checkLayout() {
		kotlin.jvm.functions.Function1<String, Integer> w = s -> s.length() * 6;
		List<List<DiscordPlaced>> lines = DiscordCore.layout(segs("aaa bbb ccc \uD83D\uDE00"), 48, w, 10);
		require(lines.size() == 2, "wraps at word ends: " + lines);
		String first = lines.get(0).stream().map(DiscordPlaced::getText).reduce("", String::concat).trim();
		require(lines.get(0).get(0).getX() == 0 && "aaa bbb".equals(first), "first line: " + lines.get(0));
		DiscordPlaced emoji = lines.get(1).get(lines.get(1).size() - 1);
		require(emoji.getSeg().getKind() == DiscordSeg.Kind.EMOJI && emoji.getX() == 24, "emoji placed after text: " + lines.get(1));
		require(DiscordCore.layout(segs("x".repeat(20)), 48, w, 10).size() == 3, "long words break");
		require(DiscordCore.layout(segs("a\nb"), 480, w, 10).size() == 2, "newlines break");
		require(DiscordCore.layout(List.of(), 48, w, 10).isEmpty(), "empty text has no lines");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
