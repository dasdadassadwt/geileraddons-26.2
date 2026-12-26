package geiler.addons.client.pets;

import java.util.List;

/** Offline checks for the Pet Experience Tooltip lines. */
public final class PetExpTooltipChecks {
	private PetExpTooltipChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		var pet = PetExpTooltipRules.readPetInfo("{\"type\":\"ENDERMAN\",\"tier\":\"EPIC\",\"exp\":12676615.04}");
		require(pet != null && "ENDERMAN".equals(pet.getType()) && pet.getExp() == 12676615.0, "petInfo read, exp rounded to one decimal");
		require(PetExpTooltipRules.readPetInfo("{\"type\":\"X\"}") == null && PetExpTooltipRules.readPetInfo("not json") == null, "no exp, no pet");

		var lines = PetExpTooltipRules.lines(pet, "[Lvl 99] Enderman", true);
		require(lines.size() == 3 && " ".equals(lines.get(2)), "three lines with a spacer");
		require("§7Progress to §6Level 100: §e50.00%".equals(lines.get(0)), "below legendary gets the gold level: " + lines.get(0));
		require(lines.get(1).endsWith(" §e12,676,615§6/§e25.3M"), "bar text: " + lines.get(1));

		var egg = new PetExpTooltipRules.Pet("GOLDEN_DRAGON", "LEGENDARY", 1_000_000);
		require(PetExpTooltipRules.lines(egg, "Golden Dragon", true).get(0).contains("Level 100"), "Dragon Egg on: an egg counts to level 100");
		require(PetExpTooltipRules.lines(egg, "Golden Dragon", false).get(0).contains("Level 200"), "Dragon Egg off: level 200");
		var hatched = new PetExpTooltipRules.Pet("GOLDEN_DRAGON", "LEGENDARY", 30_000_000);
		require(PetExpTooltipRules.lines(hatched, "Golden Dragon", true).get(0).contains("Level 200"), "past level 100 the dragon counts to 200");
		var almost = new PetExpTooltipRules.Pet("GOLDEN_DRAGON", "LEGENDARY", 214_023_229);
		require(!PetExpTooltipRules.lines(almost, "Golden Dragon", true).isEmpty(), "one XP short of level 200 still shows progress");
		var maxed = new PetExpTooltipRules.Pet("GOLDEN_DRAGON", "LEGENDARY", 214_023_230);
		require(PetExpTooltipRules.lines(maxed, "Golden Dragon", true).isEmpty(), "level 200 shows no progress");
		require(geiler.addons.client.profileviewer.PvLevels.pet("LEGENDARY", PetExpTooltipRules.LEVEL_200_LEGENDARY, "GOLDEN_DRAGON") == 200,
			"the total matches the Profile Viewer level table");
		require(PetExpTooltipRules.lines(new PetExpTooltipRules.Pet("BEE", "COMMON", 30_000_000), "Bee", true).isEmpty(), "maxed pets get nothing");
		require(PetExpTooltipRules.lines(new PetExpTooltipRules.Pet("BEE", "COMMON", 1_000_000), "[Lvl 50] Bingo Bee", true).get(1).endsWith("5.6M"),
			"Bingo pets level to common 100");

		require(PetExpTooltipRules.insertIndex(List.of("a", "Progress to Level 50: 3%", "bar", "x", "y")) == 4, "three below the progress line");
		require(PetExpTooltipRules.insertIndex(List.of("a", "MAX LEVEL", "b")) == 3, "two below MAX LEVEL");
		require(PetExpTooltipRules.insertIndex(List.of("a")) == null, "no anchor");
		String bar = PetExpTooltipRules.progressBar(0.5, 24);
		require(bar.startsWith("§5§o§2") && bar.endsWith("§r") && bar.split("§l§m ", -1).length == 26, "25 bar steps");
		require(bar.indexOf("§f") == "§5§o§2".length() + 12 * "§l§m ".length(), "white starts at the half");
		System.out.println("Pet Experience Tooltip checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
