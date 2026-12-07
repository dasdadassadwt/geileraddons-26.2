package geiler.addons.client.termsim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import geiler.addons.client.dungeon.f7.ChestRollRules;
import geiler.addons.client.dungeon.f7.ChestRollRules.Card;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Offline checks for `/ga case`: the shipped loot tables, the weighted draw, the saved statistics and the floor menu. */
public final class CaseSimChecks {
	private CaseSimChecks() { }

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		String json = readLoot();
		Map<String, Map<String, List<Card>>> loot = ChestRollRules.parseLoot(json);
		checkTables(json, loot);
		checkDraw(loot);
		checkStats();
		checkMenu(loot);
	}

	private static List<Card> best(Map<String, Map<String, List<Card>>> loot, String floor) {
		return loot.get(floor).get(ChestRollRules.bestTier(loot.get(floor)).getLabel());
	}

	private static void checkTables(String json, Map<String, Map<String, List<Card>>> loot) {
		JsonObject sources = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("sources");
		for (String mode : List.of("F", "M")) {
			for (int i = 1; i <= 7; i++) {
				String floor = mode + i;
				require(sources.get(floor).getAsString().startsWith("https://"), floor + " names its source page");
				require(ChestRollRules.bestTier(loot.get(floor)) == (i <= 4 ? ChestRollRules.Tier.OBSIDIAN : ChestRollRules.Tier.BEDROCK),
					floor + " rolls its best chest");
				double total = best(loot, floor).stream().mapToDouble(Card::getWeight).sum();
				require(total > 98 && total < 100.5, floor + " chances add up to about 100%, got " + total);
			}
		}
		require(ChestRollRules.bestTier(Map.of()) == null, "a floor without tables has no best chest");
		requireDrops(loot, "F1", "Bonzo's Staff", "Recombobulator 3000");
		requireDrops(loot, "M1", "Bonzo's Staff", "Recombobulator 3000");
		requireDrops(loot, "F4", "Spirit Shortbow", "Spirit Sword");
		requireDrops(loot, "F5", "Shadow Fury", "Last Breath", "Livid Dagger");
		requireDrops(loot, "F6", "Giant's Sword", "Necromancer Sword", "Precursor Eye");
		requireDrops(loot, "F7", "Necron's Handle", "Implosion", "Shadow Warp", "Wither Shield", "Auto Recombobulator 3000",
			"Recombobulator 3000", "Wither Chestplate");
		requireDrops(loot, "M7", "Necron's Handle", "Dark Claymore", "Fifth Master Star");
		require(best(loot, "F7").stream().noneMatch(c -> c.getName().equals("Dark Claymore")), "the Master table is separate from the normal one");
		require(rarity(loot, "F7", "Necron's Handle") == ChestRollRules.rarityIndex("LEGENDARY")
			&& rarity(loot, "F7", "Storm the Fish") == ChestRollRules.rarityIndex("SPECIAL")
			&& ChestRollRules.rarityIndex("DIVINE") == 6 && ChestRollRules.rarityIndex("SPECIAL") == 7, "rarities run from common to special");
		for (Map<String, List<Card>> tiers : loot.values()) for (List<Card> pool : tiers.values()) for (Card card : pool) {
			require(!card.getId().isEmpty() || card.getIcon().equals("minecraft:enchanted_book"), card.getName() + " has a real item texture");
		}
	}

	private static int rarity(Map<String, Map<String, List<Card>>> loot, String floor, String name) {
		return best(loot, floor).stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow().getRarity();
	}

	private static void requireDrops(Map<String, Map<String, List<Card>>> loot, String floor, String... names) {
		for (String name : names) {
			require(best(loot, floor).stream().anyMatch(c -> c.getName().equals(name)), floor + " can drop " + name);
		}
	}

	private static void checkDraw(Map<String, Map<String, List<Card>>> loot) {
		List<Card> pool = best(loot, "F7");
		double total = pool.stream().mapToDouble(Card::getWeight).sum();
		java.util.Random rng = new java.util.Random(7);
		int draws = 400_000;
		java.util.HashMap<String, Integer> seen = new java.util.HashMap<>();
		for (int i = 0; i < draws; i++) seen.merge(ChestRollRules.draw(pool, rng).getName(), 1, Integer::sum);
		for (Card card : pool) {
			double expected = draws * card.getWeight() / total;
			int got = seen.getOrDefault(card.getName(), 0);
			require(Math.abs(got - expected) < 6 * Math.sqrt(expected), card.getName() + " drops at its chance: " + got + " of " + expected);
		}
	}

	private static void checkStats() {
		CaseStats stats = new CaseStats();
		stats.record("F7", "Necron's Handle", 5_000L);
		stats.record("F7", "Necron's Handle", 2_500L);
		stats.record("M7", "Dark Claymore", 1_000L);
		CaseStats read = CaseStats.Companion.fromJson(JsonParser.parseString(stats.toJson().toString()).getAsJsonObject());
		require(read.floor("F7").getOpened() == 2 && read.floor("F7").getAnimationMs() == 7_500L
			&& read.floor("F7").getDrops().equals(Map.of("Necron's Handle", 2)), "statistics survive a save and a load");
		require(read.floor("M7").getOpened() == 1 && read.floor("F1").getOpened() == 0, "each floor counts on its own");
		CaseStats broken = CaseStats.Companion.fromJson(JsonParser.parseString(
			"{\"floors\":{\"F1\":5,\"F2\":{\"opened\":-3,\"animationMs\":\"x\",\"drops\":{\"A\":-1,\"B\":2}}}}").getAsJsonObject());
		require(broken.floor("F1").getOpened() == 0 && broken.floor("F2").getOpened() == 0 && broken.floor("F2").getAnimationMs() == 0L
			&& broken.floor("F2").getDrops().equals(Map.of("B", 2)), "bad values are dropped, good ones kept");
		require(CaseStats.Companion.fromJson(null).floor("F1").getOpened() == 0, "a missing file is empty statistics");
		require(CaseStats.Companion.fromJson(null).getAmount() == 1, "one case per click by default");
		stats.setAmount(5);
		require(CaseStats.Companion.fromJson(JsonParser.parseString(stats.toJson().toString()).getAsJsonObject()).getAmount() == 5,
			"the case amount is saved");
		require(CaseStats.Companion.fromJson(JsonParser.parseString("{\"amount\":400}").getAsJsonObject()).getAmount() == 1,
			"an amount the menu cannot pick is ignored");
		require(ChestRollRules.laneScale(1, 80, 270) == 1.0 && ChestRollRules.laneScale(3, 244, 270) == 1.0, "bands that fit are not scaled");
		double scale = ChestRollRules.laneScale(5, 408, 270);
		require(scale < 1.0 && 408 * scale <= 270, "five bands shrink to fit a small window");
	}

	private static void checkMenu(Map<String, Map<String, List<Card>>> loot) {
		CaseStats stats = new CaseStats();
		stats.record("M7", "Dark Claymore", 65_000L);
		stats.record("M7", "Hot Potato Book", 1_000L);
		List<String> rolled = new ArrayList<>();
		int[] saves = {0};
		CaseMenu menu = new CaseMenu(floor -> best(loot, floor), () -> stats, floor -> {
			rolled.add(floor);
			return true;
		}, () -> {
			saves[0]++;
			return kotlin.Unit.INSTANCE;
		}, new kotlin.random.XorWowRandom(1, 2));
		menu.create();
		require(menu.getSize() == 27 && menu.getSlots()[10].getName().contains("F1") && menu.getSlots()[16].getName().contains("F7"), "seven normal floors");
		menu.click(10, 0);
		menu.click(0, 0);
		menu.click(4, 0);
		require(menu.getSlots()[10].getName().contains("M1") && menu.getSlots()[16].getName().contains("M7"), "the toggle turns the floors into Master Mode");
		menu.click(16, 0);
		require(rolled.equals(List.of("F1", "M7")), "a floor button rolls its floor, the border does nothing: " + rolled);
		// Auto Roll replays the last floor after each roll until it is clicked again.
		menu.click(24, 0);
		require(menu.getAuto() && rolled.equals(List.of("F1", "M7", "M7")), "Auto Roll starts with the last floor: " + rolled);
		menu.tick();
		require(rolled.size() == 3, "no new roll while one is playing");
		menu.rollEnded();
		for (int i = 0; i < 30; i++) menu.tick();
		require(rolled.size() == 4 && rolled.get(3).equals("M7"), "after a roll ends and a short pause, the next one starts: " + rolled);
		menu.click(24, 0);
		menu.rollEnded();
		for (int i = 0; i < 40; i++) menu.tick();
		require(!menu.getAuto() && rolled.size() == 4, "a second click stops Auto Roll");
		for (int expected : new int[] {2, 3, 5, 1}) {
			menu.click(22, 0);
			require(stats.getAmount() == expected && menu.getSlots()[22].getName().contains(String.valueOf(expected)),
				"the amount button cycles to " + expected);
		}
		menu.click(22, 1);
		require(stats.getAmount() == 5 && saves[0] == 5, "right click cycles back, and every change is saved");
		stats.setAmount(1);
		List<String> lore = menu.getSlots()[16].getLore();
		require(lore.stream().anyMatch(l -> l.contains("Chests opened") && l.contains("2"))
			&& lore.stream().anyMatch(l -> l.contains("1m 6s")), "the tooltip shows the count and the time: " + lore);
		int rare = indexOf(lore, "Dark Claymore");
		int usual = indexOf(lore, "Hot Potato Book");
		require(rare >= 0 && rare < usual && lore.get(rare).contains("✦") && !lore.get(usual).contains("✦"), "rare drops come first and are marked");
		for (Card card : best(loot, "M7")) stats.record("M7", card.getName(), 1L);
		menu.create();
		List<String> full = menu.getSlots()[16].getLore();
		require(full.size() <= 25 && best(loot, "M7").stream().allMatch(c -> indexOf(full, c.getName()) >= 0), "every drop fits one tooltip: " + full.size());
	}

	private static int indexOf(List<String> lore, String text) {
		for (int i = 0; i < lore.size(); i++) if (lore.get(i).contains(text)) return i;
		return -1;
	}

	private static String readLoot() {
		try (InputStream in = CaseSimChecks.class.getResourceAsStream("/data/chest-roll-loot.json")) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
