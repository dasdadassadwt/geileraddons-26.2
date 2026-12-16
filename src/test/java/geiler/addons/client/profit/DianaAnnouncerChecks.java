package geiler.addons.client.profit;

import geiler.addons.client.chat.ChatChannel;
import geiler.addons.client.chat.ChatReplyCommandRules;
import geiler.addons.client.chat.ChatReplyEntry;
import geiler.addons.client.module.ModuleSettingsSpec;

import java.util.List;

/** Offline checks for the Diana Drop Announcer and the Diana party commands: drop lines, placeholders, replies. */
public final class DianaAnnouncerChecks {
	private static final String CHIMERA = "&6&lRARE DROP! &dChimera! &b+{mf} ✯ Magic Find &b#{amount}";

	private DianaAnnouncerChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkParse();
		checkFill();
		checkMobsSince();
		checkReplies();
		checkCommands();
		checkSettings();
	}

	private static void checkParse() {
		DianaMessages.Parsed chim = DianaMessages.parseDrop("RARE DROP! Enchanted Book (Chimera I) (+389 ✯ Magic Find)");
		require(chim != null && "chimera".equals(chim.getDrop().getKey()) && chim.getMagicFind() == 389, "a Chimera with its Magic Find");
		require("".equals(chim.getPercentage()), "no drop chance on the line: no percentage");
		DianaMessages.Parsed wool = DianaMessages.parseDrop("RARE DROP! Shimmering Wool (0.5%) (+1,234 ✯ Magic Find)");
		require(wool != null && "wool".equals(wool.getDrop().getKey()) && wool.getMagicFind() == 1234, "Wool with a grouped Magic Find");
		require("0.5%".equals(wool.getPercentage()), "the drop chance from the line");
		DianaMessages.Parsed looting = DianaMessages.parseDrop("RARE DROP! Enchanted Book (Looting VII)");
		require(looting != null && "looting".equals(looting.getDrop().getKey()) && looting.getMagicFind() == 0, "Looting 7 without Magic Find");
		require("ULTIMATE_CHIMERA;1".equals(chim.getDrop().getId()), "the Chimera's tracker id");
		require(DianaMessages.parseDrop("RARE DROP! You dug out a Griffin Feather!") == null, "a burrow drop is not a rare mob drop");
		require(DianaMessages.parseDrop("Party > Steve: RARE DROP! Shimmering Wool") == null, "player chat is not a drop");
		require(DianaMessages.parseDrop("RARE DROP! Enchanted Book (Looting V)") == null, "another book is no drop");
		require(DianaMessages.DROPS.size() == 8, "the eight rare drops with since stats");
		for (DianaMessages.Drop drop : DianaMessages.DROPS) {
			require(DianaRules.sinceOnDrop(drop.getId()).size() == 1, "each drop restarts one since stat: " + drop.getName());
		}
	}

	private static void checkFill() {
		require("§6§lRARE DROP! §dChimera! §b+400 ✯ Magic Find §b#3".equals(
			DianaMessages.fill(CHIMERA, 400, "3", "7", "1.2M", "", false)), "the default Chimera message");
		require("§6§lRARE DROP! §dChimera! §b§b#3".equals(
			DianaMessages.fill(CHIMERA, 0, "3", "7", "1.2M", "", false)), "no Magic Find: its text goes");
		require("Wool (LS) x2 since 5 for 9.1M at 0.5%".equals(
			DianaMessages.fill("Wool{lstext} x{amount} since {since} for {price} at {percentage}", 0, "2", "5", "9.1M", "0.5%", true)),
			"every placeholder");
		require("Fish & Chips &z".equals(DianaMessages.fill("Fish & Chips &z", 0, "", "", "", "", false)), "an ampersand that is no colour code stays");
		require("RARE DROP! Chimera! +400 ✯ Magic Find #3".equals(
			DianaMessages.partyText(DianaMessages.fill(CHIMERA, 400, "3", "7", "", "", false))), "party text has no colours");
	}

	private static void checkMobsSince() {
		require("mobsSinceInq".equals(DianaMessages.rareMobSince("Minos Inquisitor")), "an Inquisitor's since stat");
		require("mobsSinceKing".equals(DianaMessages.rareMobSince("King Minos")), "a King's since stat");
		require(DianaMessages.rareMobSince("Minos Champion") == null, "a Champion is no rare mob");
		require("Took 120 mobs to get a Minos Inquisitor!".equals(
			DianaMessages.partyText(DianaMessages.mobsSinceText("Minos Inquisitor", 120))), "the Mobs Since message");
	}

	private static void checkReplies() {
		ProfitRules.Bucket mayor = new ProfitRules.Bucket();
		mayor.getItems().put("ULTIMATE_CHIMERA;1", 3L);
		mayor.getItems().put("MINOS_RELIC", 1L);
		mayor.getCounters().put(DianaRules.LOOTSHARE + "ULTIMATE_CHIMERA;1", 1.0);
		mayor.getCounters().put(DianaRules.MOB + "Minos Inquisitor", 40.0);
		mayor.getCounters().put(DianaRules.MOB + "Minos Champion", 3.0);
		mayor.getCounters().put(DianaRules.MOB + "Gaia Construct", 957.0);
		mayor.getCounters().put(DianaRules.BURROWS, 1234.0);
		mayor.setActiveMs(3_600_000L);
		ProfitRules.Bucket total = new ProfitRules.Bucket();
		total.getCounters().put(DianaRules.SINCE_PREFIX + "inqsSinceChim", 7.0);

		require("Chimera: 2 (5.00%) +1 LS".equals(DianaMessages.reply("chim", "", mayor, total)), "!chim: own Chimeras per Inquisitor and lootshares");
		require("Inquisitor: 40 (4.00%)".equals(DianaMessages.reply("inq", "", mayor, total)), "!inq: Inquisitors per mob");
		require("Relics: 1 (33.33%)".equals(DianaMessages.reply("relic", "", mayor, total)), "!relic: Relics per Champion");
		require("Sticks: 0 (0.00%)".equals(DianaMessages.reply("stick", "", mayor, total)), "!stick with nothing yet");
		require("Burrows: 1,234 (1234.0/h)".equals(DianaMessages.reply("burrow", "", mayor, total)), "!burrow with its rate");
		require("Mobs: 1000 (1000.0/h)".equals(DianaMessages.reply("mob", "", mayor, total)), "!mob with its rate");
		require("Inqs since chim: 7".equals(DianaMessages.reply("since", "chim", mayor, total)), "!since chim");
		require("Mobs since king: 0".equals(DianaMessages.reply("since", "KING", mayor, total)), "!since in any case");
		require(DianaMessages.reply("since", "chimls", mayor, total) == null, "no lootshare since stats: no answer");
		require(DianaMessages.reply("since", "", mayor, total) == null, "!since needs a stat");
		require("King: 0 (0.00%)".equals(DianaMessages.reply("king", "", null, null)), "nothing counted this term");
		require("0.001".equals(DianaMessages.percent(1, 100_000)), "a tiny share gets more decimals");
		require("0.00".equals(DianaMessages.percent(0, 0)), "no mobs: zero");
	}

	private static void checkCommands() {
		ChatReplyCommandRules.Request chim = ChatReplyCommandRules.parse("Party > [MVP+] Steve: !chims", "!").orElse(null);
		require(chim != null && chim.command() == ChatReplyCommandRules.Command.DIANA && "chim".equals(chim.argument())
			&& chim.channel() == ChatChannel.PARTY, "!chims is the Chimera command");
		ChatReplyCommandRules.Request since = ChatReplyCommandRules.parse("Party > Steve: !since inq", "!").orElse(null);
		require(since != null && "since".equals(since.argument()) && "inq".equals(since.attached()), "!since keeps its stat");
		require(ChatReplyCommandRules.parse("Party > Steve: !burrows", "!").map(r -> r.argument()).orElse("").equals("burrow"), "!burrows");
		require(ChatReplyCommandRules.parse("Party > Steve: !chim please", "!").isEmpty(), "only !since takes words after it");
		require(ChatReplyCommandRules.parse("Guild > Steve: !chim", "!").isEmpty(), "party chat only");
		ChatReplyEntry custom = ChatReplyEntry.of("id", "inq", ChatReplyEntry.Mode.TEXT_REPLY, "mine", "", null, true);
		ChatReplyCommandRules.Request own = ChatReplyCommandRules.parse("Party > Steve: !inq", "!", List.of(custom)).orElse(null);
		require(own != null && own.command() == ChatReplyCommandRules.Command.CUSTOM_REPLY, "a custom reply with the same name wins");
	}

	private static void checkSettings() {
		ModuleSettingsSpec.Spec spec = ModuleSettingsSpec.of("Diana Drop Announcer");
		for (DianaMessages.Drop drop : DianaMessages.DROPS) {
			require(spec.toggle(drop.getKey()).rawValue(), "each drop is announced by default: " + drop.getKey());
			require(!spec.text(drop.getKey() + "Message").value().isBlank(), "each drop has a default message: " + drop.getKey());
		}
		require(CHIMERA.equals(spec.text("chimeraMessage").value()), "the Chimera default message");
		ModuleSettingsSpec.Spec party = ModuleSettingsSpec.of("Party Commands");
		for (String id : List.of("chim", "inq", "king", "manti", "sphinx", "relic", "stick", "since", "burrow", "mob")) {
			require(!party.toggle(id).rawValue(), "Diana party commands start off: " + id);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
