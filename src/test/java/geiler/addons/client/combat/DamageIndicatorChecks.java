package geiler.addons.client.combat;

import geiler.addons.client.combat.DamageIndicatorRules.Area;
import geiler.addons.client.combat.DamageIndicatorRules.BossType;
import geiler.addons.client.combat.DamageIndicatorRules.Kind;

/** Offline checks for the Damage Indicator's name-tag reading, boss matching and text. */
public final class DamageIndicatorChecks {
	private DamageIndicatorChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		checkLabels();
		checkBosses();
		checkText();
		checkPhases();
		checkCounter();
		checkDungeon();
		System.out.println("Damage Indicator checks passed");
	}

	private static void checkLabels() {
		var eman = DamageIndicatorRules.parseLabel("☠ Voidgloom Seraph IV 50M❤");
		require(eman != null && "Voidgloom Seraph".equals(eman.getName()) && eman.getLevelOrTier() == 4, "slayer tag with tier");
		var soul = DamageIndicatorRules.parseLabel("[Lv512]  ☠ Packmaster Soul 39.6M/60M❤");
		require(soul != null && soul.getName().equals("Packmaster Soul") && soul.getLevelOrTier() == 5, "the Tier V wolf label parses");
		require(DamageIndicatorRules.findBoss(Kind.WOLF, soul, "", 1024, Area.OTHER) == DamageIndicatorRules.BossType.SLAYER_WOLF_5,
			"Packmaster Soul is the Tier V wolf boss");
		require(DamageIndicatorRules.findBoss(Kind.WOLF, DamageIndicatorRules.parseLabel("[Lv356]  ☠ Warrior Wolf 8M/8M❤"), "", 1024, Area.OTHER) == null,
			"an Alpha Chief is not a boss");
		var atoned = DamageIndicatorRules.parseLabel("☠ Atoned Horror 10M❤");
		require(atoned != null && "Atoned Horror".equals(atoned.getName()) && atoned.getLevelOrTier() == 5, "Atoned Horror without tier is 5");
		var arachne = DamageIndicatorRules.parseLabel("[Lv300] Arachne 20,000❤");
		require(arachne != null && "Arachne".equals(arachne.getName()) && arachne.getLevelOrTier() == 300, "basic tag with level");
		require(DamageIndicatorRules.parseLabel("Zealot") == null && DamageIndicatorRules.parseLabel(null) == null, "no health, no label");
	}

	private static void checkBosses() {
		require(DamageIndicatorRules.findBoss(Kind.ENDERMAN, DamageIndicatorRules.parseLabel("☠ Voidgloom Seraph IV 50M❤"), "", 0, Area.THE_END)
			== BossType.SLAYER_ENDERMAN_4, "Voidgloom IV");
		require(DamageIndicatorRules.findBoss(Kind.ZOMBIE, DamageIndicatorRules.parseLabel("☠ Revenant Horror II 15k❤"), "", 0, Area.OTHER)
			== BossType.SLAYER_ZOMBIE_2, "Revenant II");
		require(DamageIndicatorRules.findBoss(Kind.SPIDER, DamageIndicatorRules.parseLabel("[Lv500] Arachne 20M❤"), "", 0, Area.SPIDERS_DEN)
			== BossType.ARACHNE_BIG, "level 500 Arachne in the Spider's Den");
		require(DamageIndicatorRules.findBoss(Kind.SPIDER, DamageIndicatorRules.parseLabel("[Lv500] Arachne 20M❤"), "", 0, Area.OTHER) == null,
			"Arachne only in the Spider's Den");
		require(DamageIndicatorRules.findBoss(Kind.PLAYER, null, "DukeBarb", 0, Area.CRIMSON_ISLE) == BossType.NETHER_BARBARIAN_DUKE, "player-model boss by its own name");
		require(DamageIndicatorRules.findBoss(Kind.IRON_GOLEM, null, "", 3_000_000, Area.OTHER) == BossType.GAIA_CONSTRUCT, "Derpy doubles the maximum");
		require(DamageIndicatorRules.findBoss(Kind.ZOMBIE, DamageIndicatorRules.parseLabel("[Lv10] Zombie 100❤"), "", 100, Area.OTHER) == null, "plain mobs are not bosses");
		require(DamageIndicatorRules.findBoss(Kind.OTHER, DamageIndicatorRules.parseLabel("[Lv1] Dummy 1M❤"), "", 0, Area.PRIVATE_ISLAND) == BossType.DUMMY, "Dummy on the island");
	}

	private static void checkText() {
		require("999".equals(DamageIndicatorRules.shortFormat(999)), "under a thousand");
		require("1.2k".equals(DamageIndicatorRules.shortFormat(1_234)) && "12k".equals(DamageIndicatorRules.shortFormat(12_000)), "thousands");
		require("150M".equals(DamageIndicatorRules.shortFormat(150_000_000)) && "12.3M".equals(DamageIndicatorRules.shortFormat(12_345_678)), "millions");
		require("§2".equals(DamageIndicatorRules.percentColor(95, 100)) && "§c".equals(DamageIndicatorRules.percentColor(10, 100)), "share colors");
		require(DamageSplash.matches("86,761") && DamageSplash.matches("✧3470472✧") && !DamageSplash.matches("Zealot"),
			"damage splash names");
		Integer hits = DamageIndicatorRules.hits("☠ Voidgloom Seraph 37 Hits");
		require(hits != null && hits == 37, "hit shield count");
		require("§f4.2s".equals(DamageIndicatorRules.formatDelay(4_200)) && "§50.5s".equals(DamageIndicatorRules.formatDelay(500)), "delay colors");
		require("1m 05.3s".equals(DamageIndicatorRules.formatSeconds(65_300)), "minutes and seconds");
	}

	private static void checkPhases() {
		var first = DamageIndicatorRules.phase(250, 300, 3);
		require("§c1/3 ".equals(first.getPrefix()) && first.getHealth() == 50 && first.getMax() == 100, "first third");
		var last = DamageIndicatorRules.phase(80, 300, 3);
		require("§a3/3 ".equals(last.getPrefix()) && last.getHealth() == 80, "last third");
		require("§c1/6".equals(DamageIndicatorRules.magmaPhase(24)) && DamageIndicatorRules.magmaPhase(12) == null, "Magma Boss phase by size");
		require(DamageIndicatorRules.thorn(false, 100_000, 300_000).endsWith("2/4"), "Thorn lives");
		require(DamageIndicatorRules.noDeathDisplay(BossType.SLAYER_SPIDER_5_1) && !DamageIndicatorRules.noDeathDisplay(BossType.SLAYER_ZOMBIE_5), "no death display");
	}

	private static void checkCounter() {
		var counter = new DamageIndicatorRules.DamageCounter();
		counter.record(1000, 600, BossType.SLAYER_ZOMBIE_1);
		counter.record(600, 700, BossType.SLAYER_ZOMBIE_1);
		require(counter.getCurrentDamage() == 400 && counter.getCurrentHealing() == 100, "damage and healing summed");
		counter.record(700, 715_700, BossType.SLAYER_ZOMBIE_5);
		counter.record(10_000, 25_000, BossType.SLAYER_ZOMBIE_5);
		require(counter.getCurrentHealing() == 100 + 715_000, "Atoned Horror self-heal of 15k is not counted");
		counter.tick(0);
		counter.tick(1_500);
		require(counter.getOldDamages().size() == 1 && counter.getCurrentDamage() == 0, "one second closes into history");
		counter.tick(7_000);
		require(counter.getOldDamages().isEmpty(), "history keeps five seconds");
		require("§c12k/s §7/ §a+3k/s".equals(DamageIndicatorRules.DamageCounter.line(12_000, 3_000, true)), "counter line");
		require(DamageIndicatorRules.DamageCounter.line(0, 0, false).isEmpty(), "nothing to show");
	}

	private static void checkDungeon() {
		var dungeon = new DamageIndicatorDungeon();
		var bonzo = new DamageIndicatorDungeon.Mob(1, Kind.ZOMBIE, "Bonzo", "", 0, 70, 0, 100, false, false, false);
		require(dungeon.find(1, bonzo, 0) == null, "Bonzo only after his line");
		dungeon.handleChat("[BOSS] Bonzo: Gratz for making it this far, but I'm basically unbeatable.", 1_000);
		var found = dungeon.find(1, bonzo, 1_000);
		require(found != null && found.getType() == BossType.DUNGEON_F1_BONZO_FIRST && found.getDelayedStartMillis() == 12_250, "Bonzo with his delay");
		require(DamageIndicatorDungeon.giantSlot(-20, 60).getSecond() == BossType.DUNGEON_F6_GIANT_2, "F6 giant corner");
		require(DamageIndicatorDungeon.isF3GuardianMax(1_000_000) && !DamageIndicatorDungeon.isF3GuardianMax(5), "F3 guardian maximum");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
