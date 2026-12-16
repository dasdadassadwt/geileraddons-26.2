package geiler.addons.client.module.impl;

import geiler.addons.client.config.ModConfigMigrations;
import geiler.addons.client.location.Island;
import geiler.addons.client.module.BooleanSetting;

import java.util.HashMap;
import java.util.Map;

/** Sound Hider's built-in mutes (enderman sounds, pest vacuum) and the migration from the two standalone modules. */
public final class SoundHiderBuiltInChecks {
	private SoundHiderBuiltInChecks() { }

	public static void run() {
		SoundHiderModule module = SoundHiderModule.INSTANCE;
		check(!module.isEnabled(), "off by default");
		check(module.getVacuum().value(), "Mute Vacuum defaults on inside Sound Hider");
		check(!module.getEnderman().value(), "Mute Enderman Sounds defaults off");
		check(module.endermanToggle("minecraft:entity.enderman.ambient").value()
			&& module.endermanToggle("minecraft:entity.enderman.scream").value()
			&& module.endermanToggle("minecraft:entity.enderman.stare").value(), "ambient, scream and stare default on");
		check(!module.endermanToggle("minecraft:entity.enderman.teleport").value()
			&& !module.endermanToggle("minecraft:entity.enderman.hurt").value()
			&& !module.endermanToggle("minecraft:entity.enderman.death").value(), "teleport, hurt and death default off");
		check(module.endermanToggle("minecraft:entity.wither.hurt") == null, "other sounds have no toggle");
		for (Island island : Island.values()) {
			if (island.selectable()) check(module.islandAllowed(island), island + " defaults on");
		}
		check(module.islandAllowed(Island.NONE) && module.islandAllowed(Island.OTHER), "unknown islands are muted too");
		check(!module.onPacketSound("minecraft:entity.wither.shoot"), "disabled module drops no vacuum sound");
		check(!module.getBuggedSpade().value(), "Mute Bugged Spade defaults off");
		check(SoundHiderRules.buggedSpadeMusic("minecraft:music.game", 0.5f, true)
			&& SoundHiderRules.buggedSpadeMusic("minecraft:music.menu", 1f, false),
			"music with a changed pitch or a world position is the bugged spade's");
		check(!SoundHiderRules.buggedSpadeMusic("minecraft:music.game", 1f, true)
			&& !SoundHiderRules.buggedSpadeMusic("minecraft:music_disc.cat", 0.5f, false)
			&& !SoundHiderRules.buggedSpadeMusic("minecraft:entity.player.levelup", 0.5f, false),
			"real music, music discs and other sounds are kept");

		check(!module.shouldMuteEnderman("minecraft:entity.enderman.ambient", Island.THE_END), "disabled module mutes nothing");
		module.setEnabled(true);
		try {
			check(!module.shouldMuteEnderman("minecraft:entity.enderman.ambient", Island.THE_END), "enderman option off mutes nothing");
			module.getEnderman().setValue(true);
			try {
				check(module.shouldMuteEnderman("minecraft:entity.enderman.ambient", Island.THE_END), "ambient muted");
				check(!module.shouldMuteEnderman("minecraft:entity.enderman.teleport", Island.THE_END), "teleport kept");
				check(!module.shouldMuteEnderman("minecraft:block.anvil.land", Island.THE_END), "other sound kept");
				BooleanSetting end = module.islandToggle(Island.THE_END);
				end.setValue(false);
				try {
					check(!module.shouldMuteEnderman("minecraft:entity.enderman.ambient", Island.THE_END), "island switched off");
					check(module.shouldMuteEnderman("minecraft:entity.enderman.ambient", Island.HUB), "other islands unchanged");
				} finally {
					end.setValue(true);
				}
			} finally {
				module.getEnderman().setValue(false);
			}
		} finally {
			module.setEnabled(false);
		}

		migration();
	}

	private static void migration() {
		Map<String, Boolean> enabled = new HashMap<>();
		Map<String, Boolean> toggles = new HashMap<>();
		enabled.put("Mute Vacuum", true);
		enabled.put("Mute Enderman Sounds", false);
		toggles.put("Mute Enderman Sounds.Teleport", true);
		toggles.put("Mute Enderman Sounds.The End", false);
		check(ModConfigMigrations.migrateSoundHiderBuiltIns(enabled, toggles), "old modules migrate");
		check(Boolean.TRUE.equals(toggles.get("Sound Hider.Mute Vacuum")), "vacuum on carries over");
		check(Boolean.FALSE.equals(toggles.get("Sound Hider.Mute Enderman Sounds")), "enderman off carries over");
		check(Boolean.TRUE.equals(enabled.get("Sound Hider")), "an old mute that was on turns Sound Hider on");
		check(Boolean.TRUE.equals(toggles.get("Sound Hider.Enderman Teleport")), "sound switch moves");
		check(Boolean.FALSE.equals(toggles.get("Sound Hider.Enderman Island The End")), "island switch moves");
		check(!enabled.containsKey("Mute Vacuum") && !toggles.containsKey("Mute Enderman Sounds.Teleport"), "old keys removed");
		check(!ModConfigMigrations.migrateSoundHiderBuiltIns(enabled, toggles), "runs once");
		Map<String, Boolean> both = new HashMap<>();
		both.put("Mute Vacuum", false);
		Map<String, Boolean> offToggles = new HashMap<>();
		check(ModConfigMigrations.migrateSoundHiderBuiltIns(both, offToggles)
			&& Boolean.TRUE.equals(offToggles.get("Sound Hider.Mute Vacuum")) && Boolean.TRUE.equals(both.get("Sound Hider")),
			"an old Mute Vacuum that was off still gets the vacuum mute and Sound Hider on");
		Map<String, Boolean> endermanOff = new HashMap<>();
		endermanOff.put("Mute Enderman Sounds", false);
		check(ModConfigMigrations.migrateSoundHiderBuiltIns(endermanOff, new HashMap<>()) && !endermanOff.containsKey("Sound Hider"),
			"an old enderman mute that was off leaves Sound Hider alone");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
