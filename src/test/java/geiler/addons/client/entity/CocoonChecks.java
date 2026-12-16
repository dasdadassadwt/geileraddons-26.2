package geiler.addons.client.entity;

import geiler.addons.client.fishing.SeaCreatureRules;
import geiler.addons.client.module.Category;
import geiler.addons.client.module.Setting;
import geiler.addons.client.module.impl.CocoonAlertModule;
import java.util.List;

/** Offline checks for Cocoon Alert: the chat lines, name tags, which mob a cocoon holds, its countdown and the module. */
public final class CocoonChecks {
	private CocoonChecks() { }

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		check("Crypt Ghoul".equals(CocoonRules.cocoonedMob("CAUGHT! You cocooned a Crypt Ghoul!"))
			&& "Enderman".equals(CocoonRules.cocoonedMob("CAUGHT! You cocooned an Enderman!")), "the catch line names the mob");
		check(CocoonRules.cocoonedMob("[MVP+] A: CAUGHT! You cocooned a Yeti!") == null, "a player quoting the line does not count");
		check(CocoonRules.isSlayerBoss("  YOU COCOONED YOUR SLAYER BOSS") && !CocoonRules.isSlayerBoss("A: YOU COCOONED YOUR SLAYER BOSS"),
			"only the game's own Slayer line counts");
		check(SeaCreatureRules.byName("Lord Jawbus") != null && SeaCreatureRules.byName("Squid") == null && SeaCreatureRules.byName("Not A Yeti") == null,
			"rare sea creatures are found by their exact name");
		check("Lord Jawbus".equals(CocoonRules.mobName("[Lv600] Lord Jawbus 100M/100M❤")) && "Voidgloom Seraph IV".equals(CocoonRules.mobName("☠ Voidgloom Seraph IV 12.5M❤"))
			&& CocoonRules.mobName("Click to open") == null, "the mob name is the tag without level and health");

		CocoonRules.Tracker tracker = new CocoonRules.Tracker();
		check(tracker.stand(1, 0, 60, 0, 0) == null, "a larva head without a mob is decoration");
		tracker.label(10, "[Lv50] Yeti 2M❤", 0.5, 62, 0, 100);
		tracker.label(11, "[Lv50] Squid 2k❤", 1.5, 62, 0, 100);
		tracker.label(12, "[Lv600] Lord Jawbus 5M❤", 0, 62, 0, 100);
		check(tracker.stand(1, 0, 60, 0, 150) == null, "a stand is judged once");
		CocoonRules.Cocoon cocoon = tracker.stand(2, 0, 60, 0, 200);
		check(cocoon != null && cocoon.getMob().equals("Yeti"), "the nearest mob is inside, a weak Lord Jawbus tag is skipped");
		check(tracker.stand(3, 0.3, 61, 0.3, 200) == null && tracker.getCocoons().size() == 1, "the other heads of the same cocoon add nothing");
		check(tracker.stand(4, 10, 60, 0, 200) == null, "a mob out of reach is not inside");
		check(cocoon.leftMs(200) == CocoonRules.HATCH_MS && cocoon.leftMs(200 + 6_000) == 400 && cocoon.leftMs(60_000) == 0, "the countdown runs down to zero");
		check(CocoonRules.timerColor(CocoonRules.HATCH_MS) == 0xFFFF5555 && CocoonRules.timerColor(0) == 0xFF55FF55, "the timer goes from red to green");
		tracker.prune(8_199, id -> true);
		check(tracker.getCocoons().size() == 1, "a cocoon stays while it can still hatch");
		tracker.prune(8_200, id -> true);
		check(tracker.getCocoons().isEmpty(), "a cocoon goes after eight seconds");
		tracker.label(10, "[Lv50] Yeti 2M❤", 0.5, 62, 0, 9_000);
		check(tracker.stand(5, 0, 60, 0, 9_100) != null, "a new cocoon at the same place counts again");
		tracker.prune(9_200, id -> false);
		check(tracker.getCocoons().isEmpty(), "a cocoon goes with its stand");
		tracker.prune(20_000, id -> true);
		check(tracker.stand(6, 0, 60, 0, 20_000) == null, "an old name tag is forgotten");

		CocoonAlertModule module = CocoonAlertModule.INSTANCE;
		check(module.category() == Category.COMBAT && !module.defaultEnabled(), "a Combat module, off by default");
		check(module.booleanSettings().stream().map(Setting::name).toList().equals(List.of("Slayer Boss Warning", "Sea Creature Warning", "Diana Rare Mob Warning", "Diana Party Message", "Cocoon Overlay")),
			"one module with five toggles");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("Cocoon Alert: " + message);
	}
}
