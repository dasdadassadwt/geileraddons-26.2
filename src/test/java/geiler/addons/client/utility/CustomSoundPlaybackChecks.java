package geiler.addons.client.utility;

import geiler.addons.client.module.impl.ModuleSounds;
import geiler.addons.client.module.impl.SoundHiderModule;
import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A custom sound file becomes 16-bit audio in direct buffers; an unusable one becomes a short silence. */
public final class CustomSoundPlaybackChecks {
	private static final int FRAMES = 100;

	private CustomSoundPlaybackChecks() { }

	public static void run() throws IOException {
		Path dir = Files.createTempDirectory("geileraddons-playback");
		for (int bits : new int[] {8, 16, 24}) {
			try (AudioStream stream = CustomSoundPlayback.openStream(wav(dir, bits, 1))) {
				check(stream.getFormat().getSampleSizeInBits() == 16 && stream.getFormat().getChannels() == 1, "16-bit from " + bits);
				ByteBuffer data = stream.read(65536);
				check(data.isDirect() && data.remaining() == FRAMES * 2, "all frames in a direct buffer from " + bits);
				check(!stream.read(65536).hasRemaining(), "ends");
			}
		}
		Path brokenWav = Files.writeString(dir.resolve("broken.wav"), "ID3 this is an mp3");
		Path brokenOgg = Files.writeString(dir.resolve("broken.ogg"), "not an ogg file");
		for (Path bad : List.of(brokenWav, brokenOgg, wav(dir, 16, 6), dir.resolve("gone.wav"))) {
			try (AudioStream stream = CustomSoundPlayback.openStream(bad)) {
				ByteBuffer data = stream.read(65536);
				check(data.isDirect() && data.hasRemaining(), "short silence instead of a failure: " + bad.getFileName());
				check(!stream.read(65536).hasRemaining(), "silence ends: " + bad.getFileName());
			}
		}
		// The engine never releases a channel whose stream has too many channels or throws unchecked while it is read.
		boolean[] closed = {false};
		try {
			CustomSoundPlayback.playable(fake(6, closed));
			throw new AssertionError("six channels must not reach the engine");
		} catch (IllegalArgumentException expected) {
			check(closed[0], "a rejected stream is closed");
		}
		try (AudioStream stream = CustomSoundPlayback.playable(fake(2, closed))) {
			stream.read(16);
			throw new AssertionError("the failing read must fail");
		} catch (IOException expected) {
			// the engine catches this one, starts the source and frees it
		}
		check(ModuleSounds.outcome("custom:no such file.ogg").equals(ModuleSounds.UNREGISTERED), "missing file");
		SoundHiderModule.INSTANCE.onPlay(CustomSoundPlayback.INSTANCE_ID);
		check(!SoundHiderModule.INSTANCE.getRecent().list().contains(CustomSoundPlayback.INSTANCE_ID), "not in recent sounds");
		System.out.println("CustomSoundPlaybackChecks passed");
	}

	private static AudioStream fake(int channels, boolean[] closed) {
		return new AudioStream() {
			@Override public AudioFormat getFormat() { return new AudioFormat(44100f, 16, channels, true, false); }
			@Override public ByteBuffer read(int size) { throw new IllegalStateException("corrupt page"); }
			@Override public void close() { closed[0] = true; }
		};
	}

	private static Path wav(Path dir, int bits, int channels) throws IOException {
		AudioFormat format = new AudioFormat(44100f, bits, channels, bits > 8, false);
		byte[] data = new byte[FRAMES * format.getFrameSize()];
		Path file = dir.resolve(bits + "x" + channels + ".wav");
		try (AudioInputStream audio = new AudioInputStream(new ByteArrayInputStream(data), format, FRAMES)) {
			AudioSystem.write(audio, AudioFileFormat.Type.WAVE, file.toFile());
		}
		return file;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
