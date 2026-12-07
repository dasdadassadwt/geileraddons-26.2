package geiler.addons.client.module.impl;

import java.util.List;

public final class SoundHiderChecks {
	private SoundHiderChecks() { }

	public static void run() {
		List<SoundHiderRules.Entry> parsed = SoundHiderRules.parse("minecraft:entity.wither.hurt|40|0,minecraft:block.anvil.land|100|1,,bad|x|0,minecraft:a|999|0");
		check(parsed.size() == 3, "three valid entries, junk skipped: " + parsed.size());
		check(parsed.get(0).getVolume() == 40 && !parsed.get(0).getMuted(), "volume kept");
		check(parsed.get(1).getMuted(), "mute kept");
		check(parsed.get(2).getVolume() == SoundHiderRules.MAX_VOLUME, "volume clamped");
		check(SoundHiderRules.parse(SoundHiderRules.encode(parsed)).equals(parsed), "round trip");
		check(SoundHiderRules.parse("minecraft:a|50|0,minecraft:a|70|0").size() == 1, "duplicate ids collapse");

		check(SoundHiderRules.factor(parsed, "minecraft:entity.wither.hurt") == 0.4f, "40% factor");
		check(SoundHiderRules.factor(parsed, "minecraft:block.anvil.land") == 0f, "muted factor is 0");
		check(SoundHiderRules.factor(parsed, "minecraft:other") == 1f, "unlisted sound unchanged");
		check(SoundHiderRules.isMuted(parsed, "minecraft:block.anvil.land"), "muted");
		check(!SoundHiderRules.isMuted(parsed, "minecraft:entity.wither.hurt"), "quiet is not muted");
		check(SoundHiderRules.isMuted(SoundHiderRules.parse("minecraft:a|0|0"), "minecraft:a"), "0% counts as muted");

		SoundHiderRules.Recent recent = new SoundHiderRules.Recent(3);
		recent.add("a"); recent.add("b"); recent.add("c"); recent.add("a"); recent.add("d");
		check(recent.list().equals(List.of("d", "a", "c")), "newest first, no repeats, bounded: " + recent.list());
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
