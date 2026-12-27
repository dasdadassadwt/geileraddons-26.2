package geiler.addons.client.utility;

import geiler.addons.client.tiki.TikiSpawnAudio;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Parts of an audio follow each other without a gap, wrap at the end, and close every source they open. */
public final class AudioPartStreamChecks {
	/** 1000 Hz mono: one sample per millisecond, valued by its position. */
	private static final AudioFormat FORMAT = new AudioFormat(1000f, 16, 1, true, false);
	private static int open;

	private AudioPartStreamChecks() { }

	public static void run() throws IOException {
		check(part(100, 0, 20).equals(range(0, 20)), "first part");
		check(part(100, 20, 20).equals(range(20, 40)), "goes on");
		List<Integer> wrapped = range(90, 100);
		wrapped.addAll(range(0, 10));
		check(part(100, 90, 20).equals(wrapped), "wraps at the end");
		check(part(100, 1030, 20).equals(range(30, 50)), "a start past the end wraps");
		check(part(100, 200, 20).equals(range(0, 20)), "a start on the end");
		check(part(10, 0, 20).equals(range(0, 10)) && part(10, 25, 20).equals(range(0, 10)), "short audio plays once");
		check(part(0, 0, 20).isEmpty() && part(0, 50, 20).isEmpty(), "empty audio ends");
		check(open == 0, "every source is closed");

		TikiSpawnAudio audio = new TikiSpawnAudio();
		check(audio.next(100_000, 2000, 8000, false) == 0, "first spawn");
		check(audio.next(105_000, 2000, 8000, false) == 2000, "goes on after the played part");
		check(audio.next(106_000, 2000, 8000, false) == 3000, "goes on from a part cut short");
		check(audio.next(114_000, 2000, 8000, false) == 5000, "exactly in time");
		check(audio.next(122_001, 2000, 8000, false) == 0, "too late starts over");
		check(audio.next(123_001, 2000, 8000, true) == 2000, "overlap leaves the first part whole");
		check(audio.next(123_501, 2000, 8000, true) == 4000, "overlap goes on after the second part");
		check(audio.next(140_000, 2000, 8000, true) == 0, "overlap too late starts over");
		audio.clear();
		check(audio.next(122_002, 2000, 8000, false) == 0, "cleared");

		Path phonk = Path.of("src", "client", "resources", "assets", "geileraddons", "sounds", "tiki", "phonk.ogg");
		try (AudioStream stream = new AudioPartStream(() -> {
			try {
				return new JOrbisAudioStream(Files.newInputStream(phonk));
			} catch (IOException error) {
				throw new java.io.UncheckedIOException(error);
			}
		}, 10_000, 2000)) {
			int total = 0;
			for (ByteBuffer data = stream.read(176_400); data.hasRemaining(); data = stream.read(176_400)) total += data.remaining();
			check(total == 2 * 44_100 * 4, "two seconds of the bundled audio across its end: " + total);
		}
		System.out.println("AudioPartStreamChecks passed");
	}

	private static List<Integer> part(int samples, long start, long length) throws IOException {
		List<Integer> out = new ArrayList<>();
		try (AudioStream stream = new AudioPartStream(() -> source(samples), start, length)) {
			for (ByteBuffer data = stream.read(14); data.hasRemaining(); data = stream.read(14)) {
				check(data.isDirect(), "direct buffer");
				data.order(ByteOrder.nativeOrder());
				while (data.hasRemaining()) out.add((int) data.getShort());
			}
		}
		return out;
	}

	/** Hands out 7 samples per read whatever is asked, as the Ogg decoder ignores the exact size too. */
	private static AudioStream source(int samples) {
		open++;
		return new AudioStream() {
			private int next;
			@Override public AudioFormat getFormat() { return FORMAT; }
			@Override public ByteBuffer read(int size) {
				ByteBuffer data = ByteBuffer.allocateDirect(14).order(ByteOrder.nativeOrder());
				while (data.hasRemaining() && next < samples) data.putShort((short) next++);
				return data.flip();
			}
			@Override public void close() { open--; }
		};
	}

	private static List<Integer> range(int from, int to) {
		List<Integer> out = new ArrayList<>();
		for (int i = from; i < to; i++) out.add(i);
		return out;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
