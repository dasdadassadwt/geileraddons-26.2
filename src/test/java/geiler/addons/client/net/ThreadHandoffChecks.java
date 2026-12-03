package geiler.addons.client.net;

import geiler.addons.client.spotify.SpotifyAuth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Audit 2026-12-01 C-03 (+ M-47, L-14, L-135): packet hooks run only on the client thread, and worker threads hand
 * their results back without racing the client thread.
 */
public final class ThreadHandoffChecks {
	private static final String MIXINS = "src/client/java/geiler/addons/client/mixin/";
	private static final String KT = "src/client/kotlin/geiler/addons/client/";
	/** HEAD hooks on handlers that never reschedule (or that must see every call, like outgoing sends). */
	private static final Set<String> HEAD_ALLOWED = Set.of("send(Lnet/minecraft/network/protocol/Packet;)V", "close", "handlePongResponse");
	private static final Pattern HEAD_INJECT = Pattern.compile("@Inject\\(method\\s*=\\s*\"([^\"]+)\"[^;{]*?@At\\(\"HEAD\"\\)");

	private ThreadHandoffChecks() {
	}

	public static void main(String[] args) throws Exception { run(); }

	public static void run() throws Exception {
		checkPacketHooks();
		checkWorkers();
		checkSpotifyQuery();
	}

	/** A HEAD hook on a rescheduling handler runs twice, first on the network thread; hooks go after the handoff. */
	private static void checkPacketHooks() throws IOException {
		int scanned = 0;
		for (String file : List.of("ClientPacketListenerMixin.java", "ClientCommonPacketListenerMixin.java",
			"ClientPacketListenerEtherwarpMixin.java", "ClientPacketListenerNoRenderMixin.java", "ClientPacketListenerTweaksMixin.java")) {
			String source = read(MIXINS + file);
			Matcher m = HEAD_INJECT.matcher(source);
			while (m.find()) {
				scanned++;
				String method = m.group(1);
				if (HEAD_ALLOWED.contains(method)) continue;
				int open = source.indexOf('{', m.end());
				String firstLine = source.substring(open, source.indexOf('\n', source.indexOf('\n', open) + 1));
				require(firstLine.contains("isSameThread()"), file + " hooks " + method + " at HEAD without a client-thread guard");
			}
		}
		require(scanned >= 3, "the HEAD scan found the allowed hooks: " + scanned);
		String mixin = read(MIXINS + "ClientPacketListenerMixin.java");
		String close = between(mixin, "geileraddons$clearDungeonMapRosterOnDisconnect", "\n\t}");
		require(close.contains("isSameThread()") && close.contains("execute("), "disconnect cleanup is marshalled to the client thread");
		String dojo = read(KT + "macros/dojo/DojoMacro.kt");
		require(between(dojo, "fun stop(reason: String)", "\n    }").contains("moveBefore = null"), "Dojo stop clears the pending move sample");
	}

	private static void checkWorkers() throws IOException {
		String sync = read(KT + "gui/ConfigSyncFolderScreen.kt");
		require(sync.contains("thenAcceptAsync(") && sync.contains("Minecraft.getInstance())") && !sync.contains(".thenAccept {"),
			"Config Sync folder totals are written on the client thread");

		String store = read(KT + "inventory/PlayerInventoryControlsStore.kt");
		require(store.contains("@Volatile\n    private var persistenceBlocked"), "persistenceBlocked is visible across threads");
		require(store.contains("@Synchronized\n    fun load()") && store.contains("@Synchronized\n    fun readForReload()")
			&& store.contains("@Synchronized\n    fun flushForProfileImport("), "load, reload and flush share the save lock");

		String price = read(KT + "module/impl/PriceDisplayModule.kt");
		require(price.contains("@Volatile\n    private var demands"), "the price demand set is volatile");
		require(!price.contains("${status.entries"), "status is snapshotted under the lock, not iterated on the client thread");
		require(!price.contains("@Synchronized\n    private fun apply("), "price JSON is parsed outside the monitor (L-135)");
		require(price.contains("if (on) ticksSinceRefresh = REFRESH_TICKS"), "turning a price demand on triggers a refresh");

		String shot = read(KT + "module/impl/ScreenshotCopyModule.kt");
		require(shot.indexOf("copied++") > shot.indexOf("Minecraft.getInstance().execute {"), "screenshot counters change on the client thread");

		String spotify = read(KT + "spotify/SpotifyAuth.kt");
		String load = between(spotify, "private fun load()", "\n    }\n");
		require(load.contains("synchronized(this)") && load.indexOf("loaded = true") > load.indexOf("ClientJsonFile.read"),
			"Spotify marks the token loaded only after reading it");
		require(spotify.contains("shutdown()"), "the login timeout scheduler is shut down");

		String discord = read(KT + "discord/DiscordApi.kt");
		require(discord.contains("AtomicInteger") && discord.contains("catch (e: Throwable)") && discord.contains("webhooks.values"),
			"Discord counters are atomic, every failure reaches the callback, and webhook tokens are redacted (L-14)");

		String fusion = read(KT + "module/impl/ShardFusionModule.kt");
		String failed = between(fusion, "catch (e: RuntimeException) {\n                if", "rankFailed = true");
		require(failed.contains("rankGeneration.get()"), "a stale ranking failure does not mark the current one failed (M-47)");
		require(fusion.contains("if (generation == planGeneration.get()) planned = want to result"), "a stale plan does not overwrite a newer one (M-47)");

		String borderless = read(KT + "module/impl/BorderlessFullscreenModule.kt");
		require(between(borderless, "override fun onDisable()", "\n    }").contains("restore()\n")
			&& borderless.contains("savedMaximized"), "Borderless restore logs before diagnostics close and restores maximized");
	}

	private static void checkSpotifyQuery() {
		Map<String, String> params = SpotifyAuth.query("code=%zz&state=abc&x=%41");
		require("abc".equals(params.get("state")) && "A".equals(params.get("x")) && !params.containsKey("code"),
			"a malformed callback parameter is skipped instead of throwing: " + params);
	}

	private static String between(String source, String start, String end) {
		int from = source.indexOf(start);
		require(from >= 0, "missing " + start);
		int to = source.indexOf(end, from + start.length());
		return source.substring(from, to < 0 ? source.length() : to);
	}

	private static int count(String source, String needle) {
		int n = 0;
		for (int i = source.indexOf(needle); i >= 0; i = source.indexOf(needle, i + 1)) n++;
		return n;
	}

	private static String read(String path) throws IOException {
		return Files.readString(Path.of(path)).replace("\r\n", "\n");
	}

	private static void require(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}
}
