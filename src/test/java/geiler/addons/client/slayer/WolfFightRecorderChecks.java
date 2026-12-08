package geiler.addons.client.slayer;

import java.util.List;

/** Offline checks for the Wolf fight recorder's rules: which quest counts, the sample line shape, and its bounds. */
public final class WolfFightRecorderChecks {
	private WolfFightRecorderChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	private static WolfFightRecorderRules.Mob mob(int id, String name, double dist, float hp) {
		return new WolfFightRecorderRules.Mob(id, "minecraft:wolf", name, dist, 1.0, 64.0, -2.5, 90f, 0f, 0.0, 0.0, 0.0,
			hp, 100f, "glow", "17=true", "head=minecraft:skeleton_skull", -1, "");
	}

	public static void run() {
		require(WolfFightRecorderRules.isWolfQuest("Slayer Quest\nSven Packmaster V\nSlay the boss!"), "a Sven quest sidebar counts");
		require(WolfFightRecorderRules.isWolfQuest("§cSlayer Quest\n§eSVEN PACKMASTER IV"), "colour codes and case do not matter");
		require(!WolfFightRecorderRules.isWolfQuest("Slayer Quest\nRevenant Horror III"), "another slayer does not count");
		require(!WolfFightRecorderRules.isWolfQuest(null) && !WolfFightRecorderRules.isWolfQuest(""), "no sidebar is not a wolf quest");

		String line = WolfFightRecorderRules.sampleLine(1234L, 77L, List.of(mob(9, "Alpha \"Chief\"", 4.0, 10f)), 40);
		require(line.startsWith("{\"k\":\"s\",\"t\":1234,\"tick\":77,"), "a sample starts with kind, time and tick: " + line);
		require(line.contains("\"id\":9") && line.contains("\"type\":\"minecraft:wolf\""), "id and type are written");
		require(line.contains("Alpha \\\"Chief\\\""), "quotes in a name are escaped");
		require(line.contains("\"data\":\"17=true\"") && line.contains("\"gear\":\"head=minecraft:skeleton_skull\""), "state and gear are written");
		require(line.contains("\"hp\":10.0"), "health is written");

		String noHp = WolfFightRecorderRules.sampleLine(0L, 0L, List.of(mob(1, "x", 1.0, Float.NaN)), 40);
		require(noHp.contains("\"hp\":null"), "a mob without health writes null, not NaN");

		var many = new java.util.ArrayList<WolfFightRecorderRules.Mob>();
		for (int i = 0; i < 10; i++) many.add(mob(i, "m" + i, 10.0 - i, 5f));
		String capped = WolfFightRecorderRules.sampleLine(0L, 0L, many, 4);
		require(capped.contains("\"dropped\":6"), "mobs past the cap are counted: " + capped);
		require(capped.indexOf("\"id\":9") < capped.indexOf("\"id\":8") && !capped.contains("\"id\":5,"), "the nearest mobs are kept first");
		System.out.println("Wolf fight recorder checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
