package geiler.addons.client.profit;

import geiler.addons.client.farming.PestSpawnChatParser;
import geiler.addons.client.pricing.SkyblockItemIds;

import java.util.List;
import java.util.Set;

/** Offline checks for the universal profit tracker core: clock, ledger, valuation, row window and price ids. */
public final class ProfitChecks {
	private ProfitChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkClock();
		checkLedger();
		checkSummaryAndWindow();
		checkIds();
		checkChat();
		checkActivities();
		checkFishing();
		checkPendingAndImports();
		checkPanelFixes();
		checkPests();
	}

	private static void checkPanelFixes() {
		require(ProfitRules.perHour(10.0, 500L) == 0.0 && ProfitRules.perHour(10.0, 30_000L) == 1_200.0, "rates from the first second");
		require("\u00a7d\u00a7lFirst Impression I".equals(ProfitText.bookLine(List.of("\u00a78Combinable in Anvil", "", "\u00a7d\u00a7lFirst Impression I"))), "a book is named from its lore");
		require(ProfitText.bookLine(List.of("\u00a78Combinable in Anvil", "")) == null, "no book line");
	}

	private static void checkPests() {
		PestSpawnChatParser.Kill kill = PestSpawnChatParser.parseKill("You received 7x Enchanted Potato for killing a Locust!").orElseThrow();
		require(kill.getItem().equals("Enchanted Potato") && kill.getAmount() == 7L && kill.getPest().displayName().equals("Locust"), "pest death line");
		require(PestSpawnChatParser.parseKill("You received 7x Enchanted Potato for killing a Bat!").isEmpty(), "only pests");
		require(ActivityRules.countsKill(kill.getPest(), "ENCHANTED_POTATO"), "a death line is a kill");
		require(!ActivityRules.countsKill(geiler.addons.client.farming.PestKind.FIELD_MOUSE, "COMPOST")
			&& ActivityRules.countsKill(geiler.addons.client.farming.PestKind.FIELD_MOUSE, "DUNG"), "field mice count once");
		require(!ActivityRules.countsKill(geiler.addons.client.farming.PestKind.LUNAR_MOTH, "ENCHANTED_WILD_ROSE")
			&& ActivityRules.countsKill(geiler.addons.client.farming.PestKind.LUNAR_MOTH, "ENCHANTED_SUNFLOWER"), "lunar moths count once");
		require(!ActivityRules.countsKill(kill.getPest(), "OVERCLOCKER_3000"), "overclockers are not kills");
		require(ActivityRules.pestRareDrop("RARE DROP! Squeaky Toy x2 (+97\u2618)").getAmount() == 2L, "overbloom drop");
		require(ActivityRules.pestRareDrop("RARE DROP! Not Just a Pest Vinyl (Cocoaleech)") != null, "cocoaleech drop");
		require(ActivityRules.pestRareDrop("RARE DROP! Revenant Catalyst (+97% Magic Find)") == null, "other rare drops are not pest drops");
		require(ActivityRules.isPestItem("SQUEAKY_TOY") && ActivityRules.isPestItem("RAT;4") && !ActivityRules.isPestItem("DIAMOND"), "pest items");
		require(ActivityRules.isPestShard("ATTRIBUTE_SHARD_CROP_BUG;1") && !ActivityRules.isPestShard("ATTRIBUTE_SHARD_VEIL;1"), "pest shards");
	}

	private static void checkPendingAndImports() {
		ProfitRules.Pending pending = new ProfitRules.Pending(1_000L);
		pending.add("A", 5, 0L);
		require(pending.take("A", 3, 10L) == 0L && pending.take("A", 4, 20L) == 2L, "chat-counted amounts are taken off once");
		pending.add("A", 5, 0L);
		require(pending.take("A", 3, 2_000L) == 3L, "an old chat count expires");

		ProfitRules.Data data = new ProfitRules.Data();
		geiler.addons.client.slayer.SlayerProfitRules.Data slayer = new geiler.addons.client.slayer.SlayerProfitRules.Data();
		geiler.addons.client.slayer.SlayerProfitRules.Stats stats = slayer.of(geiler.addons.client.slayer.SlayerProfitRules.Type.REVENANT);
		stats.getItems().put("REVENANT_FLESH", 40L);
		stats.setBosses(3);
		ProfitImports.slayer(data, slayer);
		require(data.getBuckets().get("REVENANT").getItems().get("REVENANT_FLESH") == 40L
			&& data.getBuckets().get("REVENANT").counter("bosses") == 3.0, "old slayer totals are imported");
	}

	private static void checkClock() {
		ProfitRules.Clock clock = new ProfitRules.Clock();
		require(clock.touch(1_000L, 30_000L) == 0L, "the first activity adds nothing");
		require(clock.touch(11_000L, 30_000L) == 10_000L, "the gap between activities");
		require(clock.touch(200_000L, 30_000L) == 30_000L, "a break counts at most the pause length");
		require(clock.running(205_000L, 30_000L) == 5_000L, "running gap");
		require(clock.pause(206_000L, 30_000L) == 6_000L && clock.getPaused(), "manual pause banks the gap");
		require(clock.touch(300_000L, 30_000L) == 0L && clock.running(300_000L, 30_000L) == 0L, "nothing while paused");
		clock.resume(400_000L);
		require(clock.touch(402_000L, 30_000L) == 2_000L, "time starts at the resume");
		clock.reset();
		require(clock.idle(500_000L) == Long.MAX_VALUE, "reset forgets the last activity");
	}

	private static void checkLedger() {
		ProfitRules.Ledger ledger = new ProfitRules.Ledger(new ProfitRules.Data());
		require(ledger.item("FIG", "Fig", "FIG_LOG", 10, 1_000L), "item counted");
		require(ledger.item("FIG", "Fig", "FIG_LOG", 5, 3_000L), "item counted again");
		require(ledger.count("FIG", "Fig", "gifts", 1, 4_000L), "counter");
		require(ledger.getSession().getBuckets().get("FIG").getItems().get("FIG_LOG") == 15L, "session items");
		require(ledger.getTotal().getBuckets().get("FIG").getActiveMs() == 3_000L, "total time");
		require("FIG".equals(ledger.getCurrent()), "current sub-activity");
		ledger.pause(5_000L);
		require(!ledger.activity("FIG", "Fig", 5_500L) && !ledger.best("FIG", "Fig", "combo", 3, 5_600L),
			"a heartbeat or an ended combo keeps the pause");
		require(!ledger.item("FIG", "Fig", "FIG_LOG", 1, 34_000L, true) && ledger.getClock().getPaused(),
			"a late sack report from before the pause keeps it");
		require(ledger.item("FIG", "Fig", "FIG_LOG", 1, 35_000L, true) && !ledger.getClock().getPaused(),
			"a later sack report resumes");
		ledger.pause(36_000L);
		require(ledger.item("FIG", "Fig", "FIG_LOG", 1, 37_000L, false) && !ledger.getClock().getPaused(),
			"a gain resumes the tracker");
		require(ledger.getTotal().getBuckets().get("FIG").getActiveMs() == 5_000L, "paused time is not counted");
		ledger.resetSession();
		require(ledger.getSession().getBuckets().isEmpty(), "session reset");
		require(ledger.getTotal().getBuckets().get("FIG").getItems().get("FIG_LOG") == 17L, "total survives a session reset");
		ledger.item("FIG", "Fig", "FIG_LOG", 1, 8_000L);
		ledger.toggleHidden("FIG_LOG");
		require(ledger.getTotal().getHidden().contains("FIG_LOG"), "hidden");
		ledger.toggleHidden("FIG_LOG");
		require(ledger.getTotal().getHidden().isEmpty(), "shown again");
		ledger.remove(ProfitRules.SESSION, "FIG_LOG");
		require(ledger.getTotal().getBuckets().get("FIG").getItems().containsKey("FIG_LOG"), "remove in session keeps total");
		ledger.remove(ProfitRules.TOTAL, "FIG_LOG");
		require(!ledger.getTotal().getBuckets().get("FIG").getItems().containsKey("FIG_LOG"), "remove in total");
	}

	private static void checkSummaryAndWindow() {
		ProfitRules.Bucket bucket = new ProfitRules.Bucket();
		bucket.getItems().put("A", 2L);
		bucket.getItems().put("B", 1L);
		bucket.getItems().put("C", 1L);
		bucket.getItems().put("NOPRICE", 4L);
		bucket.getItems().put(ProfitRules.COINS, 50L);
		bucket.getUsed().put("A", 1L);
		bucket.setSpent(5L);
		ProfitRules.Summary summary = ProfitRules.summarize(bucket, Set.of("C"),
			id -> java.util.Map.of("A", 100.0, "B", 1_000.0, "C", 500.0).get(id));
		require(summary.getRows().get(0).getId().equals("B"), "highest value first");
		require(summary.getDrops() == 1_000.0 + 200.0 + 50.0, "hidden rows count nothing, coins count as themselves");
		require(summary.getCosts() == 105.0 && summary.getProfit() == 1_145.0, "spent and used items are costs");
		require(summary.getMissing() == 1, "unpriced items are counted");
		ProfitRules.Window closed = ProfitRules.window(summary.getRows(), 2, false, 5);
		require(closed.getRows().size() == 2 && closed.getOthers() == 2 && closed.getOthersValue() == 50.0, "top N and others");
		ProfitRules.Window open = ProfitRules.window(summary.getRows(), 2, true, 99);
		require(open.getOffset() == 3 && open.getRows().size() == 2 && open.getOthers() == 0, "scroll is clamped");
		require(ProfitRules.window(List.of(), 3, true, 4).getOffset() == 0, "empty list");
		require(ProfitRules.perHour(10.0, 3_600_000L) == 10.0, "hourly rate");
		require(ProfitRules.next(ProfitRules.INSTANCE.getPRICE_MODES(), ProfitRules.NPC).equals(ProfitRules.INSTA_SELL), "price cycles");
	}

	private static void checkIds() {
		require(SkyblockItemIds.priceId("REVENANT_FLESH", false).equals("REVENANT_FLESH"), "plain id");
		require(SkyblockItemIds.priceId("SMITE;6", false).equals("ENCHANTMENT_SMITE_6"), "book");
		require(SkyblockItemIds.priceId("SNAKE_RUNE;1", false).equals("SNAKE_RUNE_1"), "rune");
		require(SkyblockItemIds.priceId("HOUND;4", true).equals("LVL_1_LEGENDARY_HOUND"), "pet");
		require(SkyblockItemIds.priceId("RAW_FISH-1", false).equals("RAW_FISH:1"), "damage value");
		require(SkyblockItemIds.priceId("POTION_SPEED;5", false).equals("SPEED_POTION_5"), "potion");
	}

	private static void checkChat() {
		require(ProfitText.reward("    Tender Wood x3").getAmount() == 3L, "count after");
		require(ProfitText.reward("    7x Enchanted Potato").getName().equals("Enchanted Potato"), "count before");
		require(ProfitText.reward("    ☠ Fine Onyx Gemstone x2").getName().equals("Fine Onyx Gemstone"), "icon dropped");
		require(ProfitText.reward("    Enchanted Book (Karma I) (0.02%)").getName().equals("Karma I"), "book with chance");
		require(ProfitText.reward("   ") == null, "blank");
		require(ProfitText.bookName("First Impression IV").getFirst().equals("FIRST_IMPRESSION"), "book base");
		require(ProfitText.bookName("First Impression IV").getSecond() == 4, "roman");
		require(ProfitText.bookName("Fig Log") == null, "no numeral");
		ProfitText.Block block = new ProfitText.Block(ActivityRules.TREE_GIFT_HEADER, 60);
		String bar = "▬".repeat(64);
		require(block.offer("    stray") == null, "closed block ignores rows");
		block.offer("                    TREE GIFT");
		block.offer("          You helped cut 50% of the Fig Tree.");
		block.offer("            Vinesap (1%)");
		block.offer("                    BONUS GIFT");
		block.offer("            Stretching Sticks (20%)");
		java.util.List<String> rows = block.offer(bar);
		require(rows != null && rows.size() == 4, "block rows");
		ActivityRules.Gift gift = ActivityRules.gift(rows, "Rewards\n Forest Whispers x40\n Tender Wood x0-2\n");
		require(gift != null && gift.getTree().equals("Fig") && gift.getShare() == 0.5, "tree and share");
		require(gift.getRewards().size() == 3, "hover rewards and only rows after the bonus separator");
		require(gift.getRewards().get(1).getAmount() == 2L, "a range counts its upper end");
		require(gift.getRewards().get(0).getAmount() == 40L, "hover amount");
	}

	private static void checkActivities() {
		require(ActivityRules.killsInGain(582L, 582L) == 1L && ActivityRules.killsInGain(1220L, 582L) == 2L
			&& ActivityRules.killsInGain(210L, 582L) == 1L, "kills that arrive as one coin gain");
		require("Fig".equals(ActivityRules.logTree("ENCHANTED_FIG_LOG")) && ActivityRules.logTree("OAK_LOG") == null, "log tree");
		// Logs count only while tree gifts come in (not while hunting Tikis on the same island).
		require(!ActivityRules.inGiftWindow(100_000L, 0L), "no gift yet: logs are not counted");
		require(ActivityRules.inGiftWindow(100_000L, 20_000L), "a gift 80 s ago: logs count");
		require(!ActivityRules.inGiftWindow(200_000L, 20_000L), "a gift 180 s ago: logs are not counted");
		require(ActivityRules.spray("SPRAYONATOR! You sprayed Plot - 5 with Tasty Cheese!").getFirst().equals("CHEESE_FUEL"), "spray");
		require("Wheat".equals(ActivityRules.crop("ENCHANTED_HAY_BALE")), "crop");
		require("Cocoa Beans".equals(ActivityRules.crop("INK_SACK:3")), "damage id");
		require(ActivityRules.crop("DIAMOND") == null, "not a crop");
		require("UMBER_KEY".equals(ActivityRules.corpseKey("UMBER")) && ActivityRules.corpseKey("LAPIS") == null, "corpse keys");
		require(ActivityRules.isMiningSack("Large Gemstones Sack") && !ActivityRules.isMiningSack("Combat Sack"), "sacks");
		require(ActivityRules.ownBal("[MVP+] Steve has obtained [Lvl 1] Bal!", "Steve") && ActivityRules.ownBal("Steve has obtained [Lvl 1] Bal!", "steve"), "own Bal");
		require(!ActivityRules.ownBal("Alex has obtained [Lvl 1] Bal!", "Steve") && !ActivityRules.ownBal("Alex: Steve has obtained [Lvl 1] Bal!", "Steve"), "not yours");
		require(ActivityRules.CORPSE_HEADER.containsMatchIn("  LAPIS CORPSE LOOT!"), "corpse header");
		var over = ActivityRules.experimentOver(java.util.List.of("Stakes: Metaphysical", "", "Rewards:", " +Smite VII (Pairs)",
			" +[Lvl 1] Guardian (Stakes)", " +149k Enchanting Exp", " +30 Superpairs clicks", "", "Click to claim rewards!"));
		require(over != null && over.getStakes().equals("Metaphysical"), "stakes");
		require(over.getRewards().stream().map(r -> r.getName()).toList().equals(java.util.List.of("Smite VII", "Guardian", "149k Enchanting Exp")), "menu rewards");
		require(over.getRewards().get(1).getLine() == 4, "the Guardian line keeps its place for its color");
		require(ActivityRules.experimentOver(java.util.List.of("Rewards:", " +Smite VII")) == null, "not the result item");
		require(ActivityRules.isExpBottle("TITANIC_EXP_BOTTLE") && ActivityRules.isExpBottle("EXP_BOTTLE") && !ActivityRules.isExpBottle("EXP_SHARE"), "bottles");
		require(ActivityRules.dragonWeight(1, 2, 1000, 500) == 450.0 && ActivityRules.dragonWeight(3, 0, 100, 0) == 10.0, "dragon weight");
		var share = ActivityRules.dragonShare(450, 1, "SUPERIOR");
		require(share.get("SUPERIOR_FRAGMENT") == 20L && share.get("ENCHANTED_ENDER_PEARL") == 7L && share.get("ENDER_PEARL") == 32L, "fragments and pearls");
		require(ActivityRules.dragonShare(100, 30, null).size() == 2, "an unknown dragon has no fragments");
		require(ActivityRules.stackName("Ender Pearl x3").getSecond() == 3L && ActivityRules.stackName("Dragon Horn").getFirst().equals("Dragon Horn"), "loot tags");
		require(ActivityRules.LEADER.toPattern().matcher("   1st Damager - [MVP+] Steve - 1,234,567").find(), "top damage");
		require(ActivityRules.YOUR_DAMAGE.toPattern().matcher("  Your Damage: 1,234 (NEW RECORD!) (Position #3)").find(), "your place");
		require(ActivityRules.GHOST_DROP.toPattern().matcher("RARE DROP! Sorrow (+245% \u272f Magic Find)").find(), "ghost drop");
		ProfitRules.Ledger ledger = new ProfitRules.Ledger(new ProfitRules.Data());
		ledger.best("g", "Ghosts", "combo", 40, 1_000);
		ledger.best("g", "Ghosts", "combo", 12, 2_000);
		require(ledger.getTotal().getBuckets().get("g").counter("combo") == 40.0, "best keeps the higher");
		ledger.zero("g", "combo");
		require(ledger.getTotal().getBuckets().get("g").counter("combo") == 0.0 && ledger.getSession().getBuckets().get("g").counter("combo") == 0.0, "zeroed");
		require(ActivityRules.enchantingExp("149k Enchanting Exp") == 149_000L, "enchanting exp");
	}

	private static void checkFishing() {
		var creatures = com.google.gson.JsonParser.parseString(
			"{\"WATER\":{\"sea_creatures\":{\"Squid\":{\"chat_message\":\"A Squid appeared.\"},\"Sea Walker\":{\"chat_message\":\"You caught a Sea Walker.\"}}}}").getAsJsonObject();
		require("Squid".equals(FishingProfitRules.seaCreatures(creatures).get("A Squid appeared.")), "creature by catch line");
		require(FishingProfitRules.isNametag("[Lv20] Sea Walker 1,500/1,500", java.util.List.of("Sea Walker")), "creature name tag");
		require(!FishingProfitRules.isNametag("Someone's Sea Walker", java.util.List.of("Sea Walker")), "a summoned soul");

		var trophy = com.google.gson.JsonParser.parseString(
			"{\"trophy_fish\":{\"sulphurskitter\":{\"fillet\":{\"bronze\":40,\"gold\":80}}}}").getAsJsonObject();
		require(Integer.valueOf(80).equals(FishingProfitRules.fillet("SULPHUR_SKITTER_GOLD", trophy)), "fillets by tier");
		require(FishingProfitRules.fillet("BRONZE_HUNTER_HELMET", trophy) == null && FishingProfitRules.fillet("MAGMA_FISH_GOLD", trophy) == null, "only trophy fish");

		long t = 10_000_000L;
		FishingProfitRules.Watch watch = new FishingProfitRules.Watch();
		require(!watch.fishing(0, 0, 0, false, t), "no cast, not fishing");
		require(watch.fishing(0, 0, 0, true, t), "your sea creature nearby");
		watch.inLiquid(0, 0, 0, t);
		require(watch.fishing(50, 0, 0, false, t + 4_000), "5 s after the cast, anywhere");
		require(watch.fishing(5, 0, 0, false, t + 100_000), "near the cast for 2 minutes");
		require(!watch.fishing(11, 0, 0, false, t + 100_000) && !watch.fishing(5, 0, 0, false, t + 121_000), "too far or too late");
		watch.creatureHere(8, 0, 0, t + 102_000);
		require(watch.fishing(16, 0, 0, false, t + 103_000), "where a sea creature stood");

		require(!watch.reel(t), "a reel without sounds is no catch");
		watch.sound("minecraft:block.note_block.pling", 1f, 1f, 0.5, t + 200_000);
		watch.sound("minecraft:entity.experience_orb.pickup", 0.1f, 0.7f, 0.5, t + 200_800);
		require(watch.reel(t + 201_000), "pling then orb then reel");
		require(!watch.reel(t + 201_200), "counted once");
		watch.sound("minecraft:entity.experience_orb.pickup", 0.1f, 0.7f, 0.5, t + 300_000);
		require(!watch.reel(t + 300_100), "an orb without the pling");
		watch.sound("minecraft:block.note_block.pling", 1f, 1f, 0.5, t + 400_000);
		watch.sound("minecraft:entity.experience_orb.pickup", 0.1f, 0.7f, 0.5, t + 400_100);
		watch.creatureFished(t + 400_100);
		require(!watch.reel(t + 400_200), "a sea creature is counted from its line");
	}

	private static void require(boolean condition, String what) {
		if (!condition) throw new AssertionError("ProfitChecks: " + what);
	}
}
