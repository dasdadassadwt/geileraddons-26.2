package geiler.addons.client.utility;

import geiler.addons.client.carnival.CarnivalFruit;
import geiler.addons.client.chat.ChatReplyCommandRules;
import geiler.addons.client.chat.ChatReplyConfigRules;
import geiler.addons.client.chat.ChatReplyEntry;
import geiler.addons.client.cosmetics.RigMath;
import geiler.addons.client.discord.DiscordCore;
import geiler.addons.client.dungeon.f7.RareDropRatRules;
import geiler.addons.client.hunting.ShardPrice;
import geiler.addons.client.module.BooleanSetting;
import geiler.addons.client.module.impl.PartyCommandsModule;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Audit 2026-12-01 batch 5B: duplicate, dead-code and quality cleanups (L-136..L-259, M-119). Behavior checks for the
 * shared cores the duplicates were merged onto.
 */
public final class Audit5bChecks {
	private Audit5bChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkAtomicNbtWriter();
		checkSharedHelpers();
		checkPresetsAreMappedByCommand();
		checkReplyEditsShareOneValidator();
	}

	/** The one NBT writer: writes through a temp file, refuses an oversize payload and leaves no temp file behind. */
	private static void checkAtomicNbtWriter() throws IOException {
		Path dir = Files.createTempDirectory("audit5b");
		try {
			Path target = dir.resolve("data.nbt");
			CompoundTag root = new CompoundTag();
			root.putString("k", "v");
			require(AtomicFiles.writeNbt(target, root, 1_000_000L) && Files.size(target) > 0, "a small tag is written");
			long size = Files.size(target);
			require(!AtomicFiles.writeNbt(target, root, 1L) && Files.size(target) == size, "an oversize tag leaves the file untouched");
			try (Stream<Path> files = Files.list(dir)) {
				require(files.count() == 1, "no temp file survives");
			}
		} finally {
			try (Stream<Path> files = Files.list(dir)) {
				for (Path p : files.toList()) Files.deleteIfExists(p);
			}
			Files.deleteIfExists(dir);
		}
	}

	private static void checkSharedHelpers() {
		require(CarnivalFruit.POMEGRANATE.nextDigMultiplier() == 1.5 && CarnivalFruit.DURIAN.nextDigMultiplier() == 0.5
			&& CarnivalFruit.APPLE.nextDigMultiplier() == 1.0, "the dig multiplier comes from the fruit");
		require("Necron's Handle".equals(RareDropRatRules.chatItem("RARE DROP! Necron's Handle (+120% ✯ Magic Find)")),
			"a rare-drop chat line names its item");
		require(RareDropRatRules.chatItem("<Player> RARE DROP! Necron's Handle") == null, "player chat is not a drop line");
		require("https://cdn.discordapp.com/emojis/123.png?size=32".equals(DiscordCore.customEmojiUrl("123")), "custom emoji url");
		require(RigMath.periodicTime(7.5f, 2f) == 1.5f && RigMath.periodicTime(-0.5f, 2f) == 1.5f, "periodic time wraps both ways");
		ShardPrice price = new ShardPrice(10.0, 12.0);
		require(price.each(true) == 12.0 && price.each(false) == 10.0, "shard price picks sell offer or instant sell");
	}

	/** M-119: each command reads its own switch, not a position in the list. */
	private static void checkPresetsAreMappedByCommand() {
		PartyCommandsModule module = PartyCommandsModule.INSTANCE;
		List<BooleanSetting> toggles = PartyCommandsModule.presetToggles();
		ChatReplyCommandRules.Command[] order = {
			ChatReplyCommandRules.Command.PARTY_WARP, ChatReplyCommandRules.Command.PARTY_ALLINVITE,
			ChatReplyCommandRules.Command.PARTY_TRANSFER, ChatReplyCommandRules.Command.PARTY_QUEUE_INSTANCE,
			ChatReplyCommandRules.Command.PARTY_BOOP, ChatReplyCommandRules.Command.PARTY_KICK,
			ChatReplyCommandRules.Command.PARTY_KICK_OFFLINE, ChatReplyCommandRules.Command.PARTY_PROMOTE,
			ChatReplyCommandRules.Command.PARTY_DEMOTE, ChatReplyCommandRules.Command.PRIVATE_INVITE,
			ChatReplyCommandRules.Command.PARTY_DOWNTIME, ChatReplyCommandRules.Command.PARTY_REINVITE,
			ChatReplyCommandRules.Command.COORDS, ChatReplyCommandRules.Command.COIN_FLIP,
			ChatReplyCommandRules.Command.EIGHT_BALL, ChatReplyCommandRules.Command.DICE,
			ChatReplyCommandRules.Command.PING, ChatReplyCommandRules.Command.TPS,
			ChatReplyCommandRules.Command.FPS, ChatReplyCommandRules.Command.TIME,
			ChatReplyCommandRules.Command.LOBBY, ChatReplyCommandRules.Command.HOLDING,
		};
		require(toggles.size() == order.length, "twenty-two preset switches");
		for (int i = 0; i < order.length; i++) {
			BooleanSetting toggle = toggles.get(i);
			boolean before = toggle.rawValue();
			try {
				toggle.setValue(true);
				boolean on = module.presetEnabled(order[i]);
				toggle.setValue(false);
				boolean off = module.presetEnabled(order[i]);
				require(on && !off, "switch " + toggle.name() + " drives " + order[i]);
				if (order[i] == ChatReplyCommandRules.Command.PARTY_DOWNTIME) {
					require(!module.presetEnabled(ChatReplyCommandRules.Command.PARTY_UNDOWNTIME),
						"undowntime follows the downtime switch");
				}
			} finally {
				toggle.setValue(before);
			}
		}
		require(module.presetEnabled(null) && module.presetEnabled(ChatReplyCommandRules.Command.HELP),
			"the help command and non-commands are always on");
	}

	/** The save button and the live edit share draftError and editedEntry. */
	private static void checkReplyEditsShareOneValidator() {
		ChatReplyEntry current = ChatReplyEntry.of("id1", "hello", ChatReplyEntry.Mode.TEXT_REPLY, "hi", "", null, true);
		ChatReplyEntry edited = ChatReplyConfigRules.editedEntry(current, "!", "hello2", false, " hey ", false);
		require(edited != null && "hello2".equals(edited.command()) && "hey".equals(edited.response())
			&& !edited.enabled() && "id1".equals(edited.id()), "a valid edit keeps the id and trims the text");
		require(ChatReplyConfigRules.editedEntry(current, "!", "", false, "hey", true) == null, "an empty name is skipped");
		require(ChatReplyConfigRules.draftError("!", "hello", false, "!loop") != null
			&& ChatReplyConfigRules.editedEntry(current, "!", "hello", false, "!loop", true) == null,
			"a reply starting with the prefix is rejected by both paths");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("Audit5bChecks: " + message);
	}
}
