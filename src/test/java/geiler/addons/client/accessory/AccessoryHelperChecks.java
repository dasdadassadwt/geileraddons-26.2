package geiler.addons.client.accessory;

import com.google.gson.JsonParser;
import geiler.addons.client.pricing.BazaarProduct;
import geiler.addons.client.pricing.NeuRecipes;
import geiler.addons.client.pricing.PriceSnapshot;
import geiler.addons.client.pricing.Recipe;

import java.util.List;
import java.util.Map;

/** Offline checks for Accessory Helper rules, bag scanner, store persistence, optimizer and /recipe quick search. */
public final class AccessoryHelperChecks {
    private AccessoryHelperChecks() {}

    public static void run() {
        checkRarityAndSpecialRules();
        checkEnrichmentAndRecombExceptions();
        checkBagScannerAndStore();
        checkOptimizerAndSorting();
        checkRecipeQuickSearchAndHudClicks();
    }

    private static void checkRarityAndSpecialRules() {
        assertEquals(3, AccessoryRules.mpFor("FARMING_TALISMAN", AccessoryRules.Rarity.COMMON), "common AP");
        assertEquals(5, AccessoryRules.mpFor("MINE_AFFINITY_TALISMAN", AccessoryRules.Rarity.UNCOMMON), "uncommon AP");
        assertEquals(8, AccessoryRules.mpFor("WOLF_PAW", AccessoryRules.Rarity.RARE), "rare AP");
        assertEquals(12, AccessoryRules.mpFor("PRESSURE_ARTIFACT", AccessoryRules.Rarity.EPIC), "epic AP");
        assertEquals(16, AccessoryRules.mpFor("RED_CLAW_ARTIFACT", AccessoryRules.Rarity.LEGENDARY), "legendary AP");
        assertEquals(22, AccessoryRules.mpFor("TITANIUM_RELIC", AccessoryRules.Rarity.MYTHIC), "mythic AP");
        assertEquals(0, AccessoryRules.mpFor("CRAB_HAT_OF_CELEBRATION", AccessoryRules.Rarity.SPECIAL), "special AP is 0");
        assertEquals(0, AccessoryRules.mpFor("CRAB_HAT_OF_CELEBRATION", AccessoryRules.Rarity.VERY_SPECIAL), "very special AP is 0");
        assertEquals(32, AccessoryRules.mpFor("HEGEMONY_ARTIFACT", AccessoryRules.Rarity.LEGENDARY), "hegemony legendary 2x");
        assertEquals(44, AccessoryRules.mpFor("HEGEMONY_ARTIFACT", AccessoryRules.Rarity.MYTHIC), "hegemony mythic 2x");
        assertEquals(12, AccessoryRules.recombMpGain("HEGEMONY_ARTIFACT", AccessoryRules.Rarity.LEGENDARY), "hegemony recomb +12");
        assertEquals(6, AccessoryRules.recombMpGain("RED_CLAW_ARTIFACT", AccessoryRules.Rarity.LEGENDARY), "legendary recomb +6");
        assertEquals(0, AccessoryRules.recombMpGain("CRAB_HAT", AccessoryRules.Rarity.SPECIAL), "special recomb +0");
    }

    private static void checkEnrichmentAndRecombExceptions() {
        assertTrue(AccessoryRules.canEnrich("RED_CLAW_ARTIFACT", AccessoryRules.Rarity.LEGENDARY, false), "legendary enrichable");
        assertFalse(AccessoryRules.canEnrich("RED_CLAW_ARTIFACT", AccessoryRules.Rarity.LEGENDARY, true), "already enriched");
        assertFalse(AccessoryRules.canEnrich("PRESSURE_ARTIFACT", AccessoryRules.Rarity.EPIC, false), "epic not enrichable");
        assertFalse(AccessoryRules.canEnrich("PANDORAS_BOX", AccessoryRules.Rarity.MYTHIC, false), "pandoras box exception");
        assertFalse(AccessoryRules.canEnrich("ODGERS_DIAMOND_TOOTH", AccessoryRules.Rarity.LEGENDARY, false), "odgers tooth exception");
        assertFalse(AccessoryRules.canEnrich("ABICASE", AccessoryRules.Rarity.LEGENDARY, false), "abicase exception");
        assertFalse(AccessoryRules.canRecomb("PANDORAS_BOX", AccessoryRules.Rarity.MYTHIC, false, "Pandora's Box"), "pandoras box not recombable");
        assertFalse(AccessoryRules.canRecomb("RUNEBOOK", AccessoryRules.Rarity.LEGENDARY, false, "Runebook"), "runebook not recombable");
        assertFalse(AccessoryRules.canRecomb("SUPREME_VOTERS_BADGE", AccessoryRules.Rarity.EPIC, false, "Supreme Voter's Badge"), "supreme voters badge not recombable");
        assertTrue(AccessoryRules.canRecomb("SAFETY_BADGE", AccessoryRules.Rarity.COMMON, false, "Safety Badge"), "common recombable");
    }

    private static void checkBagScannerAndStore() {
        AccessoryBagScanner.PageRef ref = AccessoryBagScanner.parseTitle("(1/6) Accessory Bag");
        assertTrue(ref != null && ref.getPage() == 1 && ref.getTotal() == 6, "parse (1/6) title");

        AccessoryBagScanner.BagHeader header = AccessoryBagScanner.parseHeader(
            List.of("Accessory Power: 2,264", "Selected Power: Bloody"),
            List.of("Current Accessory Bag Slots: 161/172")
        );
        assertTrue(header != null && header.getTotalAp() == 2264 && header.getUsedSlots() == 161 && header.getMaxSlots() == 172,
            "parse bag header");

        Object ownedObj = AccessoryBagScanner.parseSlot(
            "minecraft:player_head",
            "\uE068 Soul Campfire God Badge VII",
            List.of(
                "Expert Game Stage",
                "Accessory Power: +22",
                "This has been \uE068 Enriched and will grant an additional Tuning Point.",
                "* Soulbound *",
                "a MYTHIC ACCESSORY a",
                "Upgraded by reaching higher tiers of the Trial of Blue Flames.",
                "Left-click to remove!"
            ),
            "CAMPFIRE_TALISMAN_28",
            false,
            false
        );
        assertTrue(ownedObj instanceof AccessoryBagScanner.OwnedAccessory, "parsed owned accessory");
        AccessoryBagScanner.OwnedAccessory owned = (AccessoryBagScanner.OwnedAccessory) ownedObj;
        assertTrue(owned.getRecombobulated(), "detected recomb from rarity line");
        assertTrue(owned.getEnriched(), "detected enrichment from lore");
        assertTrue(owned.getSoulbound(), "detected soulbound");
        assertTrue(owned.getUpgradeHint().contains("Trial of Blue Flames"), "extracted upgrade hint");

        Object missingObj = AccessoryBagScanner.parseSlot(
            "minecraft:gray_dye",
            "Four-leaf Clover",
            List.of("Master Game Stage", "Purchased from Shen's Auction."),
            "",
            false,
            false
        );
        assertTrue(missingObj instanceof AccessoryBagScanner.MissingPlaceholder, "parsed gray_dye missing placeholder");

        AccessoryBagStore store = new AccessoryBagStore();
        store.update(new AccessoryBagScanner.PageScan(
            1, 6, header, List.of(owned), List.of((AccessoryBagScanner.MissingPlaceholder) missingObj)
        ));
        AccessoryBagStore reloaded = new AccessoryBagStore();
        assertTrue(reloaded.loadJson(store.toJson()), "store json roundtrip");
        assertEquals(1, reloaded.allOwned().size(), "reloaded owned count");
        assertEquals(1, reloaded.allMissingPlaceholders().size(), "reloaded missing count");
    }

    private static void checkOptimizerAndSorting() {
        AccessoryBagScanner.OwnedAccessory cheapUnrecomb = new AccessoryBagScanner.OwnedAccessory(
            "SAFETY_BADGE", "Safety Badge", AccessoryRules.Rarity.COMMON, false, false, true, 3, "", "Starter"
        );
        AccessoryBagScanner.OwnedAccessory unenrichedLeg = new AccessoryBagScanner.OwnedAccessory(
            "RED_CLAW_ARTIFACT", "Red Claw Artifact", AccessoryRules.Rarity.LEGENDARY, true, false, false, 16, "", "Professional"
        );
        AccessoryBagScanner.OwnedAccessory pandora = new AccessoryBagScanner.OwnedAccessory(
            "PANDORAS_BOX", "Pandora's Box", AccessoryRules.Rarity.MYTHIC, false, false, true, 22, "", "Master"
        );

        Map<String, AccessoryOptimizer.CatalogItem> catalog = Map.of(
            "SAFETY_BADGE", new AccessoryOptimizer.CatalogItem("SAFETY_BADGE", "Safety Badge", AccessoryRules.Rarity.COMMON, true, ""),
            "RED_CLAW_ARTIFACT", new AccessoryOptimizer.CatalogItem("RED_CLAW_ARTIFACT", "Red Claw Artifact", AccessoryRules.Rarity.LEGENDARY, false, ""),
            "PANDORAS_BOX", new AccessoryOptimizer.CatalogItem("PANDORAS_BOX", "Pandora's Box", AccessoryRules.Rarity.MYTHIC, true, ""),
            "CHEAP_RING", new AccessoryOptimizer.CatalogItem("CHEAP_RING", "Cheap Ring", AccessoryRules.Rarity.RARE, false, ""),
            "SOULBOUND_RING", new AccessoryOptimizer.CatalogItem("SOULBOUND_RING", "Soulbound Ring", AccessoryRules.Rarity.EPIC, true, "Quest reward")
        );

        PriceSnapshot prices = new PriceSnapshot(
            null, null, null,
            Map.of(
                "RECOMBOBULATOR_3000", new BazaarProduct("RECOMBOBULATOR_3000", 8_000_000.0, 7_900_000.0),
                "ACCESSORY_ENRICHMENT", new BazaarProduct("ACCESSORY_ENRICHMENT", 5_000_000.0, 4_900_000.0),
                "ENCHANTED_GOLD", new BazaarProduct("ENCHANTED_GOLD", 100_000.0, 99_000.0)
            ),
            Map.of("CHEAP_RING", 1_600_000.0),
            null, null
        );
        NeuRecipes.Calculator craft = new NeuRecipes.Calculator(
            Map.of("CHEAP_RING", new Recipe(1.0, Map.of("ENCHANTED_GOLD", 8.0))),
            prices.getBazaar(),
            prices.getLowestBin(),
            false
        );

        // Best MP/Coin with Cheapest picks craft (792k / 8 MP) ahead of Recomb (8M / 2 MP = 4M/MP)
        List<AccessoryOptimizer.Recommendation> best = AccessoryOptimizer.compute(
            List.of(cheapUnrecomb, unenrichedLeg, pandora),
            List.of(),
            catalog,
            JsonParser.parseString("{\"talisman_upgrades\":{},\"ignored_talisman\":[]}").getAsJsonObject(),
            prices,
            craft,
            AccessoryOptimizer.TYPE_BEST,
            AccessoryOptimizer.PRICE_CHEAPEST,
            AccessoryOptimizer.SOULBOUND_BOTTOM,
            AccessoryOptimizer.TIER_MAX,
            false
        );
        assertEquals("CHEAP_RING", best.get(0).getTargetId(), "cheapest MP/coin is first");
        assertEquals(792_000.0, best.get(0).getCost(), "cheapest uses lower craft cost");
        assertTrue(best.get(best.size() - 1).getUnbuyable(), "soulbound placed at bottom");

        // Soulbound Top puts soulbound first
        List<AccessoryOptimizer.Recommendation> top = AccessoryOptimizer.compute(
            List.of(cheapUnrecomb, unenrichedLeg, pandora),
            List.of(),
            catalog,
            null,
            prices,
            craft,
            AccessoryOptimizer.TYPE_BEST,
            AccessoryOptimizer.PRICE_LBIN,
            AccessoryOptimizer.SOULBOUND_TOP,
            AccessoryOptimizer.TIER_MAX,
            false
        );
        assertTrue(top.get(0).getUnbuyable(), "soulbound placed at top");

        // Family compaction: multiple Fish Affinity tiers collapse to 1 row (Max vs Lowest) and are suppressed if Heirloom is owned
        Map<String, AccessoryOptimizer.CatalogItem> fishCat = Map.of(
            "FISH_AFFINITY_TALISMAN", new AccessoryOptimizer.CatalogItem("FISH_AFFINITY_TALISMAN", "Fish Affinity Talisman", AccessoryRules.Rarity.RARE, false, ""),
            "FISH_AFFINITY_RING", new AccessoryOptimizer.CatalogItem("FISH_AFFINITY_RING", "Fish Affinity Ring", AccessoryRules.Rarity.EPIC, false, ""),
            "FISH_AFFINITY_RELIC", new AccessoryOptimizer.CatalogItem("FISH_AFFINITY_RELIC", "Fish Affinity Relic", AccessoryRules.Rarity.LEGENDARY, false, ""),
            "PERSONAL_COMPACTOR_4000", new AccessoryOptimizer.CatalogItem("PERSONAL_COMPACTOR_4000", "Personal Compactor 4000", AccessoryRules.Rarity.UNCOMMON, false, "")
        );
        PriceSnapshot fishPrices = new PriceSnapshot(
            null, null, null, null,
            Map.of("FISH_AFFINITY_TALISMAN", 100_000.0, "FISH_AFFINITY_RING", 500_000.0, "FISH_AFFINITY_RELIC", 2_000_000.0),
            null, null
        );
        List<AccessoryOptimizer.Recommendation> maxFish = AccessoryOptimizer.compute(
            List.of(), List.of(), fishCat, null, fishPrices, null,
            AccessoryOptimizer.TYPE_MISSING, AccessoryOptimizer.PRICE_LBIN, AccessoryOptimizer.SOULBOUND_HIDDEN, AccessoryOptimizer.TIER_MAX, false
        );
        assertEquals(1, maxFish.size(), "family compacted to 1 row");
        assertEquals("FISH_AFFINITY_RELIC", maxFish.get(0).getTargetId(), "Max tier selects highest member");

        List<AccessoryOptimizer.Recommendation> lowFish = AccessoryOptimizer.compute(
            List.of(), List.of(), fishCat, null, fishPrices, null,
            AccessoryOptimizer.TYPE_MISSING, AccessoryOptimizer.PRICE_LBIN, AccessoryOptimizer.SOULBOUND_HIDDEN, AccessoryOptimizer.TIER_LOWEST, false
        );
        assertEquals(1, lowFish.size(), "family compacted to 1 row (lowest)");
        assertEquals("FISH_AFFINITY_TALISMAN", lowFish.get(0).getTargetId(), "Lowest tier selects lowest member");

        // When all pages are scanned and Fish Affinity Heirloom is owned, neither lower Fish Affinity nor removed Personal Compactor 4000 appear
        AccessoryBagScanner.OwnedAccessory heirloom = new AccessoryBagScanner.OwnedAccessory(
            "FISH_AFFINITY_HEIRLOOM", "Fish Affinity Heirloom", AccessoryRules.Rarity.MYTHIC, true, true, false, 22, "", "Master"
        );
        List<AccessoryOptimizer.Recommendation> fullScan = AccessoryOptimizer.compute(
            List.of(heirloom), List.of(), fishCat, null, fishPrices, null,
            AccessoryOptimizer.TYPE_MISSING, AccessoryOptimizer.PRICE_LBIN, AccessoryOptimizer.SOULBOUND_BOTTOM, AccessoryOptimizer.TIER_MAX, true
        );
        assertEquals(0, fullScan.size(), "full scan suppresses owned families and removed NEU items");

        // Enrichments mode includes Red Claw Artifact but skips Pandora's Box
        List<AccessoryOptimizer.Recommendation> enr = AccessoryOptimizer.compute(
            List.of(cheapUnrecomb, unenrichedLeg, pandora),
            List.of(),
            catalog,
            null,
            prices,
            craft,
            AccessoryOptimizer.TYPE_ENRICHMENTS,
            AccessoryOptimizer.PRICE_CHEAPEST,
            AccessoryOptimizer.SOULBOUND_BOTTOM,
            AccessoryOptimizer.TIER_MAX,
            false
        );
        assertEquals(1, enr.size(), "only eligible un-enriched accessory listed");
        assertTrue(enr.get(0).getDisplayLabel().contains("Red Claw Artifact"), "Red Claw Artifact listed for enrichment");
    }

    private static void checkRecipeQuickSearchAndHudClicks() {
        assertTrue(
            AccessoryRules.isRecipeMenu("Crafting Table", List.of("Craft this recipe by using a crafting"), "Supercraft"),
            "detect /recipe screen"
        );
        assertFalse(
            AccessoryRules.isRecipeMenu("Black Stained Glass", List.of(), ""),
            "non-recipe screen rejected"
        );
        assertEquals("/bz Enchanted Mycelium Cube",
            AccessoryRules.recipeRightClickCommand("Enchanted Mycelium Cube", true),
            "recipe right-click bazaar");
        assertEquals("/ahs Shimmering Light Hood",
            AccessoryRules.recipeRightClickCommand("Shimmering Light Hood", false),
            "recipe right-click auction house");
        assertEquals("/ahs Four-leaf Clover",
            AccessoryRules.hudClickCommand("Four-leaf Clover", false, false),
            "hud left-click AH");
        assertEquals("/bz Recombobulator 3000",
            AccessoryRules.hudClickCommand("Recombobulator 3000", true, false),
            "hud left-click BZ");
        assertEquals("/recipe Four-leaf Clover",
            AccessoryRules.hudClickCommand("Four-leaf Clover", false, true),
            "hud right-click /recipe");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError(msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(msg + ": expected " + expected + ", got " + actual);
        }
    }
}
