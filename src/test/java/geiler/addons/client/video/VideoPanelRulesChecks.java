package geiler.addons.client.video;

import geiler.addons.client.config.ConfigProfileCodec;
import geiler.addons.client.config.ConfigSyncRules;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Offline checks for the Video Panel: the ffmpeg command, frame cutting and that local program paths never travel. */
public final class VideoPanelRulesChecks {
	private VideoPanelRulesChecks() { }

	public static void run() {
		VideoPanelRules.Size size = VideoPanelRules.INSTANCE.size("Medium");
		require(size.getWidth() == 640 && size.getHeight() == 360 && size.bytes() == 640 * 360 * 4, "frame size");
		require(VideoPanelRules.INSTANCE.size("nonsense").getWidth() == 640, "unknown quality is medium");
		List<String> command = VideoPanelRules.INSTANCE.command("ffmpeg", "C:/a b.mp4", size);
		require(command.get(0).equals("ffmpeg") && command.contains("-an") && command.get(command.indexOf("-i") + 1).equals("C:/a b.mp4"), "muted, path is one argument");
		require(command.indexOf("-stream_loop") < command.indexOf("-i") && command.indexOf("-re") < command.indexOf("-i"), "input options before the input");
		require(command.get(command.size() - 1).equals("pipe:1"), "frames go to stdout");
		require(VideoPanelRules.INSTANCE.shortError("C:/a b.mp4: Invalid data", "C:/a b.mp4").equals("<video>: Invalid data"), "paths are not logged");
		List<byte[]> frames = new ArrayList<>();
		try {
			VideoPanelRules.INSTANCE.readFrames(new ByteArrayInputStream(new byte[] {1, 2, 3, 4, 5, 6, 7}), 3, () -> new byte[3], frame -> {
				frames.add(frame);
				return kotlin.Unit.INSTANCE;
			});
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		require(frames.size() == 2 && frames.get(1)[0] == 4, "only whole frames");
		require(ConfigProfileCodec.isLocalOnlyPath("local-paths.json"), "local paths stay out of profiles");
		require(!ConfigSyncRules.isSynced("config/geileraddons/local-paths.json"), "local paths never sync");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("Video Panel: " + message);
	}
}
