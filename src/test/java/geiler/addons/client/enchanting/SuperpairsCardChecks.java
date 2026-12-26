package geiler.addons.client.enchanting;

import geiler.addons.client.utility.CoinFormat;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Superpairs card captions and prices: enchant short names, lore search, label trimming, price text. */
public final class SuperpairsCardChecks {
	private SuperpairsCardChecks() { }

	public static void run() throws Exception {
		checkList();
		checkEnchantLookup();
		checkLabels();
		checkSellable();
		checkPriceText();
	}

	private static void checkList() throws Exception {
		Set<String> fromData = new HashSet<>();
		try (InputStream in = SuperpairsCardChecks.class.getResourceAsStream("/data/skyblock-enchants.json")) {
			check(in != null, "the enchant data is on the classpath");
			Matcher match = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"")
				.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			while (match.find()) fromData.add(match.group(1).toLowerCase(Locale.ROOT));
		}
		Set<String> shortened = SuperpairsCards.shortNames().keySet();
		for (String name : fromData) check(shortened.contains(name), "every enchant has a short name: " + name);
		Set<String> seen = new HashSet<>();
		for (String value : SuperpairsCards.shortNames().values()) {
			check(seen.add(value.toLowerCase(Locale.ROOT)), "short names are unique ignoring case: " + value);
		}
	}

	private static void checkEnchantLookup() {
		List<String> lore = List.of("", "Fire Protection VII", "Increases fire resistance.", "Combinable in Anvil");
		SuperpairsCards.Enchant found = SuperpairsCards.enchant("Enchanted Book", lore);
		check(found != null && found.getName().equals("Fire Protection") && found.getLevel() == 7, "roman level, enchant on the second line");
		check(SuperpairsCards.enchant("Enchanted Book", List.of("Combinable in Anvil", "Protection 6")).getLevel() == 6,
			"arabic level, enchant on a later line");
		check(SuperpairsCards.enchant("Enchanted Book", List.of("Combinable in Anvil", "Right-click to apply")) == null,
			"no enchant line");
		check(SuperpairsCards.enchant("Enchanted Book", List.of("Quantum X")).getLevel() == 10, "level 10");
		check(SuperpairsCards.enchant("Sharpness VII", List.of()).getName().equals("Sharpness"), "an enchant as the hover name");
		check(SuperpairsCards.enchant("Titanic Experience Bottle", List.of("Experience VII")) == null, "other items never read their lore");
		check(SuperpairsCards.enchant("Enchanted Book", List.of("Zorbulate III")).getName().equals("Zorbulate"), "an unlisted enchant still parses");
	}

	private static void checkLabels() {
		check(SuperpairsCards.label("Fire Protection", 7, s -> true).equals("FP7"), "FP7");
		check(SuperpairsCards.label("Protection", 6, s -> true).equals("P6"), "P6");
		check(SuperpairsCards.label("Quantum", 10, s -> true).equals("Quan10"), "level 10 name");
		check(SuperpairsCards.label("Zorbulate", 3, s -> true).equals("Zorbulate3"), "an unlisted enchant shows its whole name");
		check(SuperpairsCards.label("Zorbulate", 3, s -> s.length() <= 5).equals("Zorb3"), "trimming keeps the level");
		check(SuperpairsCards.label("Quantum", 10, s -> s.length() <= 3).equals("Q10"), "trimming keeps a two-digit level");
		check(SuperpairsCards.label("Fire Protection", 7, s -> false).equals("F7"), "never trimmed below one letter and the level");
	}

	private static void checkSellable() {
		check(SuperpairsCards.sellable("Enchanted Book"), "books are sellable");
		check(SuperpairsCards.sellable("Titanic Experience Bottle"), "bottles are sellable");
		check(!SuperpairsCards.sellable("146k Enchanting Exp"), "Exp cards are not priced");
		check(!SuperpairsCards.sellable("Instant Find"), "Instant Find is not priced");
		check(!SuperpairsCards.sellable("+2 Clicks"), "click cards are not priced");
		check(!SuperpairsCards.sellable(""), "blank names are not priced");
	}

	private static void checkPriceText() {
		check(CoinFormat.shortCoins(60_000_000).equals("60M"), "60M");
		check(CoinFormat.shortCoins(1_200_000).equals("1.2M"), "1.2M");
		check(CoinFormat.shortCoins(850_000).equals("850k"), "850k");
		check(CoinFormat.shortCoins(1_500_000_000).equals("1.5B"), "1.5B");
		check(CoinFormat.shortCoins(1_000_000).equals("1M"), "no trailing .0");
		check(CoinFormat.shortCoins(999_950).equals("1M"), "rounding rolls over to the next unit");
		check(CoinFormat.shortCoins(999_499).equals("999k"), "just under the rollover");
		check(CoinFormat.shortCoins(12_345).equals("12k"), "12k");
		check(CoinFormat.shortCoins(2_340).equals("2.3k"), "2.3k");
		check(CoinFormat.shortCoins(999.7).equals("1k"), "999.7 rounds up to 1k");
		check(CoinFormat.shortCoins(450).equals("450"), "whole coins below a thousand");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("SuperpairsCardChecks: " + message);
	}
}
