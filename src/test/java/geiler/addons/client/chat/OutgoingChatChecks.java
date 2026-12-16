package geiler.addons.client.chat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline checks for the one paced outgoing chat sender. */
public final class OutgoingChatChecks {
	private static final List<String> MOVED = List.of(
		"module/impl/AutoKickModule.kt",
		"module/impl/DungeonAssistModule.kt",
		"module/impl/DungeonBloodCampModule.kt",
		"module/impl/DungeonInvincibilityTimerModule.kt",
		"module/impl/InstanceRequeueModule.kt",
		"module/impl/QueenAntAlertModule.kt",
		"module/impl/RareMobHighlighterModule.kt",
		"module/impl/SimonSaysModule.kt",
		"module/impl/MelodyMessageModule.kt",
		"chat/ChatCommandReplyBackend.kt",
		"module/impl/SeaCreatureAlertModule.kt",
		"module/impl/SparklingCritterModule.kt"
	);

	private OutgoingChatChecks() {
	}

	public static void run() throws Exception {
		OutgoingChat.Queue q = new OutgoingChat.Queue(200, 2_000, 32);
		require(q.offer("/pc a", 0) && q.offer("/pc b", 0), "two sends in one tick are both kept");
		require(!q.offer("/pc a", 0), "the same text already waiting is dropped");
		require("/pc a".equals(q.poll(0)) && q.poll(100) == null && "/pc b".equals(q.poll(200)), "sends are 200 ms apart, in order");
		OutgoingChat.Queue single = new OutgoingChat.Queue(200, 2_000, 32);
		single.offer("/pc b", 0);
		single.poll(0);
		require("/pc b #2".equals(single.refused(300)), "a refusal right after a lone send resends it once with a mark");
		require(single.refused(400) == null, "only one resend");
		q.offer("/pc c", 3_000);
		q.poll(3_000);
		require(q.refused(5_500) == null, "a refusal more than 2 s after the send resends nothing");
		require(new OutgoingChat.Queue(200, 2_000, 32).refused(0) == null, "a refusal with nothing sent resends nothing");
		q.offer("/pc d", 6_000);
		q.clear();
		require(q.poll(10_000) == null, "clear drops waiting messages (used on a new connection)");
		OutgoingChat.Queue commands = new OutgoingChat.Queue(200, 2_000, 32);
		commands.offer("/party invite Someone", 0);
		commands.poll(0);
		require(commands.refused(100) == null, "a refusal never resends a non-chat command with a mark");
		commands.offer("plain line", 3_000);
		commands.poll(3_000);
		require("plain line #2".equals(commands.refused(3_100)), "a plain chat line is resent");
		OutgoingChat.Queue busy = new OutgoingChat.Queue(200, 2_000, 32);
		busy.offer("/pc first", 0);
		busy.offer("/pc second", 0);
		busy.poll(0);
		busy.poll(200);
		require(busy.refused(250) == null, "a refusal after two sends close together could be for either, so nothing is resent");
		OutgoingChat.Queue small = new OutgoingChat.Queue(200, 2_000, 1);
		require(small.offer("x", 0) && !small.offer("y", 0), "a full queue refuses more");

		for (String file : MOVED) {
			String text = Files.readString(Path.of("src/client/kotlin/geiler/addons/client/" + file));
			require(!text.contains("sendCommand(\"pc "), file + " sends party chat through OutgoingChat");
		}
		String sparkling = Files.readString(Path.of("src/client/kotlin/geiler/addons/client/module/impl/SparklingCritterModule.kt"));
		require(!sparkling.contains("sendCommand(SparklingCritterDecisions.partyCommand"), "Sparkling Critter party announce goes through OutgoingChat");
		String autoKick = Files.readString(Path.of("src/client/kotlin/geiler/addons/client/module/impl/AutoKickModule.kt"));
		require(!autoKick.contains("sendCommand(\"party kick"), "Auto Kick's kick is queued after its reason");
		String client = Files.readString(Path.of("src/client/kotlin/geiler/addons/client/GeilerAddonsClient.kt"));
		require(!client.contains("sendCommand(partyAnnouncement)"), "the leap party announcement goes through OutgoingChat");
		require(!client.contains("OutgoingChat.clear()"), "a new connection already clears the queue; no off-thread clear on disconnect");
		int tickStart = client.indexOf("END_CLIENT_TICK.register");
		require(client.indexOf("EntityGlow.beginTick()", tickStart) < client.indexOf("ConfigTransferService.isBusy()", tickStart), "glow colours clear even while a config transfer pauses the tick");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
