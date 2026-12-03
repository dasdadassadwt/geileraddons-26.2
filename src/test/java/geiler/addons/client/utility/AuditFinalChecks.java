package geiler.addons.client.utility;

import geiler.addons.client.chat.ChatChannel;
import geiler.addons.client.chat.ChatReplyCommandRules;
import geiler.addons.client.chat.ChatReplyConfigRules;
import geiler.addons.client.cosmetics.CosmeticLoadout;
import geiler.addons.client.cosmetics.CosmeticPiece;
import geiler.addons.client.cosmetics.CosmeticRig;
import geiler.addons.client.cosmetics.CosmeticSlot;
import geiler.addons.client.cosmetics.CosmeticStyle;
import geiler.addons.client.farming.GardenPlotNames;

import java.util.List;

/** Audit 2026-12-01 final pass: behavior checks for the merged plot-name core and the built-in reply command tables. */
public final class AuditFinalChecks {
	private AuditFinalChecks() {
	}

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		checkPlotNamesShareOneCore();
		checkBuiltinReplyCommandTables();
		checkEveryCosmeticStyleIsPlaced();
	}

	/** One normalizer: the dashed and the bare "Plot" prefix both go, so every caller agrees on "Plot 5". */
	private static void checkPlotNamesShareOneCore() {
		require("5".equals(GardenPlotNames.normalize("Plot 5").orElseThrow()), "a bare Plot prefix is stripped");
		require("East Plot".equals(GardenPlotNames.normalize("PLOT - East Plot").orElseThrow()), "the dashed prefix is stripped");
		require("The Barn".equals(GardenPlotNames.normalize("plot - the barn").orElseThrow()), "The Barn stays canonical");
		require(GardenPlotNames.normalize("North/West").isEmpty() && GardenPlotNames.normalize(null).isEmpty(),
			"names with other characters and null are rejected");
		require(GardenPlotNames.key("Plot - 21").equals(GardenPlotNames.key("Plot 21"))
				&& GardenPlotNames.key("Plot 21").equals("21") && GardenPlotNames.key("a/b").isEmpty(),
			"two spellings of one plot share a key and an invalid name has none");
	}

	/** The built-in command names come from the parse tables, and a custom reply may not reuse any of them. */
	private static void checkBuiltinReplyCommandTables() {
		for (String name : List.of("help", "h", "coords", "co", "cf", "8ball", "dice", "ping", "tps", "fps", "time", "lobby",
			"location", "holding", "inv", "invite", "pt", "ptme", "transfer", "warp", "w", "allinvite", "allinv", "boop",
			"kick", "k", "promote", "demote", "kickoffline", "ko", "dt", "downtime", "undt", "undowntime", "reinv",
			"reinvite", "f1", "f7", "m4", "t5")) {
			require(ChatReplyConfigRules.isReservedCommand(name), name + " stays a reserved reply command");
		}
		require(!ChatReplyConfigRules.isReservedCommand("mycmd") && !ChatReplyConfigRules.isReservedCommand("f8"),
			"other names stay free for custom replies");
		require(command("Party > Bob: !w") == ChatReplyCommandRules.Command.PARTY_WARP
				&& command("Party > Bob: !allinv") == ChatReplyCommandRules.Command.PARTY_ALLINVITE
				&& command("Party > Bob: !undt") == ChatReplyCommandRules.Command.PARTY_UNDOWNTIME
				&& command("Party > Bob: !kick Alice") == ChatReplyCommandRules.Command.PARTY_KICK
				&& command("Party > Bob: !k") == ChatReplyCommandRules.Command.PARTY_KICK,
			"party commands parse to their own command");
		require(command("Guild > Bob: !warp") == null && command("Party > Bob: !coords now") == null,
			"party-only commands stay out of other channels and a no-argument command takes none");
		require(command("From Bob: !location") == ChatReplyCommandRules.Command.LOBBY
				&& command("Guild > Bob: !co") == ChatReplyCommandRules.Command.COORDS
				&& command("From Bob: !inv") == ChatReplyCommandRules.Command.PRIVATE_INVITE,
			"channel-independent commands parse in every channel");
		require(ChatReplyCommandRules.parse("Party > Bob: !f7", "!").orElseThrow().channel() == ChatChannel.PARTY,
			"queue commands still answer in the party");
	}

	/** Every style reaches a placer (a slot with none throws) and, outside the live-only trail and cape slots, puts a part on screen. */
	private static void checkEveryCosmeticStyleIsPlaced() {
		for (CosmeticStyle style : CosmeticStyle.values()) {
			boolean liveOnly = style.getSlot() == CosmeticSlot.TRAIL || style.getSlot() == CosmeticSlot.CAPE;
			List<CosmeticRig.Placement> placed = CosmeticRig.place(CosmeticLoadout.of(List.of(CosmeticPiece.of(style))),
				CosmeticRig.Motion.standing(1f, 3));
			require(liveOnly || !placed.isEmpty(), style + " places at least one part");
		}
	}

	private static ChatReplyCommandRules.Command command(String line) {
		return ChatReplyCommandRules.parse(line, "!").map(ChatReplyCommandRules.Request::command).orElse(null);
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("AuditFinalChecks: " + message);
	}
}
