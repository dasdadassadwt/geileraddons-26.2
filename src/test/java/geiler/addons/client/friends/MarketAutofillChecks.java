package geiler.addons.client.friends;

import geiler.addons.client.itemlist.Entry;
import geiler.addons.client.itemlist.ItemListData;
import geiler.addons.client.itemlist.ItemSearch;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** BZ & AH Autofill: command parsing, strict Bazaar/AH filtering, pet/book names, alias and multi-word ranking (pure). */
public final class MarketAutofillChecks {
	private MarketAutofillChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkParse();
		checkMarketFiltering();
		checkRankingAndFormatting();
	}

	private static void checkParse() {
		var ah = MarketAutofillRules.parse("/ah hype");
		check(ah != null && ah.getMarket() == MarketAutofillRules.Market.AUCTION
			&& "hype".equals(ah.getText()) && ah.getRangeStart() == 4 && ah.getKeepServer(),
			"/ah parses as auction query keeping server player suggestions");

		var ahs = MarketAutofillRules.parse("/AHS shadow fu");
		check(ahs != null && ahs.getMarket() == MarketAutofillRules.Market.AUCTION
			&& "shadow fu".equals(ahs.getText()) && ahs.getRangeStart() == 5 && !ahs.getKeepServer(),
			"/ahs parses multi-word auction query without server player suggestions");

		var bz = MarketAutofillRules.parse("/bz ench dia");
		check(bz != null && bz.getMarket() == MarketAutofillRules.Market.BAZAAR
			&& "ench dia".equals(bz.getText()) && bz.getRangeStart() == 4 && !bz.getKeepServer(),
			"/bz parses multi-word bazaar query");

		var bazaar = MarketAutofillRules.parse("/bazaar recomb");
		check(bazaar != null && bazaar.getMarket() == MarketAutofillRules.Market.BAZAAR
			&& "recomb".equals(bazaar.getText()) && bazaar.getRangeStart() == 8 && !bazaar.getKeepServer(),
			"/bazaar parses as bazaar query");

		check(MarketAutofillRules.parse("/ah") == null && MarketAutofillRules.parse("/ah ") == null
			&& MarketAutofillRules.parse("/bz ") == null && MarketAutofillRules.parse("/msg hype") == null
			&& MarketAutofillRules.parse("ah hype") == null,
			"bare commands, blank queries, other commands, and plain chat return null");
	}

	private static void checkMarketFiltering() {
		List<Entry> entries = List.of(
			entry("HYPERION", "§6Hyperion", List.of(), ItemListData.CAT_WEAPON),
			entry("ASPECT_OF_THE_END", "§9Aspect of the End", List.of(), ItemListData.CAT_WEAPON),
			entry("ENCHANTED_DIAMOND", "§aEnchanted Diamond", List.of(), ItemListData.CAT_MATERIAL),
			entry("GOLDEN_DRAGON;4", "§7[Lvl {LVL}] §6Golden Dragon", List.of(), ItemListData.CAT_PET),
			entry("WOLF;3", "§7[Lvl {LVL}] §5Wolf", List.of(), ItemListData.CAT_PET),
			entry("WOLF;4", "§7[Lvl {LVL}] §6Wolf", List.of(), ItemListData.CAT_PET),
			entry("ULTIMATE_WISE;5", "§fEnchanted Book", List.of("§d§lUltimate Wise V", "§7Reduces mana cost."), ItemListData.CAT_BOOK),
			entry("FENLORD_SHARD", "§9Fenlord Shard", List.of(), ItemListData.CAT_MATERIAL),
			entry("SOULBOUND_SWORD", "§6Soulbound Sword", List.of("§8* Co-op Soulbound *"), ItemListData.CAT_WEAPON)
		);
		Set<String> bazaarIds = Set.of("ENCHANTED_DIAMOND", "ENCHANTMENT_ULTIMATE_WISE_5", "SHARD_FENLORD");
		// Skytils lowest-BIN sometimes includes Bazaar items; those must stay out of AH suggestions.
		Set<String> lowestBinIds = Set.of(
			"HYPERION", "ASPECT_OF_THE_END", "ENCHANTED_DIAMOND",
			"LVL_200_LEGENDARY_GOLDEN_DRAGON", "LVL_1_EPIC_WOLF", "LVL_1_LEGENDARY_WOLF"
		);
		Map<String, String> shards = Map.of("Fenlord", "SHARD_FENLORD");

		var bzCandidates = MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.BAZAAR, bazaarIds, lowestBinIds, shards);
		var bzNames = bzCandidates.stream().map(MarketAutofillRules.Candidate::getName).toList();
		equals(List.of("Enchanted Diamond", "Ultimate Wise V", "Fenlord Shard"), bzNames,
			"Bazaar list includes only actual Bazaar items (including books and shards)");

		var ahCandidates = MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.AUCTION, bazaarIds, lowestBinIds, shards);
		var ahNames = ahCandidates.stream().map(MarketAutofillRules.Candidate::getName).toList();
		check(ahNames.contains("Hyperion") && ahNames.contains("Aspect of the End")
			&& ahNames.contains("Golden Dragon") && ahNames.contains("Wolf"),
			"AH list includes actual AH items and strips pet [Lvl {LVL}] prefix: " + ahNames);
		check(!ahNames.contains("Enchanted Diamond") && !ahNames.contains("Ultimate Wise V")
			&& !ahNames.contains("Fenlord Shard") && !ahNames.contains("Soulbound Sword"),
			"AH list excludes Bazaar items and non-market items: " + ahNames);

		check(MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.BAZAAR, null, lowestBinIds, shards).isEmpty(),
			"missing Bazaar dataset yields no Bazaar suggestions");
		check(MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.AUCTION, bazaarIds, null, shards).isEmpty(),
			"missing Lowest BIN dataset yields no AH suggestions");
	}

	private static void checkRankingAndFormatting() {
		List<Entry> entries = List.of(
			entry("HYPERION", "§6Hyperion", List.of(), ItemListData.CAT_WEAPON),
			entry("HYPER_FURNACE", "§aHyper Furnace", List.of(), ItemListData.CAT_MATERIAL),
			entry("ASPECT_OF_THE_END", "§9Aspect of the End", List.of(), ItemListData.CAT_WEAPON),
			entry("GOLDEN_DRAGON;4", "§7[Lvl {LVL}] §6Golden Dragon", List.of(), ItemListData.CAT_PET),
			entry("WOLF;3", "§7[Lvl {LVL}] §5Wolf", List.of(), ItemListData.CAT_PET),
			entry("WOLF;4", "§7[Lvl {LVL}] §6Wolf", List.of(), ItemListData.CAT_PET),
			entry("ENCHANTED_DIAMOND", "§aEnchanted Diamond", List.of(), ItemListData.CAT_MATERIAL),
			entry("ENCHANTED_DIAMOND_BLOCK", "§9Enchanted Diamond Block", List.of(), ItemListData.CAT_MATERIAL),
			entry("ULTIMATE_WISE;5", "§fEnchanted Book", List.of("§d§lUltimate Wise V"), ItemListData.CAT_BOOK)
		);
		Set<String> bazaarIds = Set.of("ENCHANTED_DIAMOND", "ENCHANTED_DIAMOND_BLOCK", "ENCHANTMENT_ULTIMATE_WISE_5");
		Set<String> lowestBinIds = Set.of(
			"HYPERION", "HYPER_FURNACE", "ASPECT_OF_THE_END",
			"LVL_200_LEGENDARY_GOLDEN_DRAGON", "LVL_1_EPIC_WOLF", "LVL_1_LEGENDARY_WOLF"
		);

		var ah = MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.AUCTION, bazaarIds, lowestBinIds, Map.of());
		equals(List.of("Hyperion", "Hyper Furnace"),
			MarketAutofillRules.matches(ah, "hype", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"alias 'hype' ranks Hyperion first");
		equals(List.of("Golden Dragon"),
			MarketAutofillRules.matches(ah, "gdrag", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"alias 'gdrag' matches Golden Dragon");
		equals(List.of("Aspect of the End"),
			MarketAutofillRules.matches(ah, "aote", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"acronym 'aote' matches Aspect of the End");
		equals(List.of("Wolf"),
			MarketAutofillRules.matches(ah, "wolf", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"multiple rarities of the same pet deduplicate to one name");

		var bz = MarketAutofillRules.buildCandidates(entries, MarketAutofillRules.Market.BAZAAR, bazaarIds, lowestBinIds, Map.of());
		equals(List.of("Enchanted Diamond", "Enchanted Diamond Block"),
			MarketAutofillRules.matches(bz, "ench dia", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"multi-word query matches Bazaar items with shorter name first");
		equals(List.of("Ultimate Wise V"),
			MarketAutofillRules.matches(bz, "ultimate wise", ItemSearch.Companion.getDEFAULT_ALIASES(), 10),
			"enchanted book matches by its resolved enchant name");
	}

	private static Entry entry(String id, String name, List<String> lore, String category) {
		return new Entry(id, name, lore, "minecraft:stone", 0, "", "", "", category, null);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static void equals(Object expected, Object actual, String message) {
		if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
	}
}
