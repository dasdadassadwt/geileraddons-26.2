package geiler.addons.client.module.impl;

import geiler.addons.client.dungeon.DungeonDoorTracker;
import geiler.addons.client.dungeon.f7.CroesusRules;
import geiler.addons.client.dungeon.secretroutes.SecretRouteSession;
import geiler.addons.client.enchanting.UltrasequencerModel;
import geiler.addons.client.farming.PestSpawnChatParser;
import geiler.addons.client.fishing.FishingHookRules;
import geiler.addons.client.fishing.SeaCreatureRules;
import geiler.addons.client.hud.HudExpiry;
import geiler.addons.client.hunting.CritterChatParser;
import geiler.addons.client.hunting.CritterEvent;
import geiler.addons.client.macros.dojo.DojoGrid;
import geiler.addons.client.itemlist.SearchCalculator;
import geiler.addons.client.update.UpdateChecker;
import geiler.addons.client.waypoint.ChatWaypointParser;
import geiler.addons.client.waypoint.OrderedWaypointRules;
import java.util.List;
import java.util.Map;

/** Regression checks for Audit 2026-12-01 Batch 5A fixes. */
public final class Audit5aChecks {
    private Audit5aChecks() {
    }

    public static void run() {
        checkUpdateCheckerPreReleaseOrdering();
        checkOrderedWaypointRelativeForSmallCounts();
        checkChatWaypointParserCaseInsensitiveChannel();
        checkFishingHookCountdownEscapedDot();
        checkSeaCreatureSeenSetEvictsOldest();
        checkCritterLootShareSparklingPrefixOnly();
        checkCroesusPreviewWithLeadingBlankLine();
        checkHudExpiryClockReadOnlyIsIdle();
        checkSearchCalculatorFormat();
        checkUltrasequencerMarkDirtyIgnoresNull();
        checkSecretItemNamesMatchWholeTrap();
        checkPestSpawnNormalizesNames();
        checkDojoGridCenterFollowsCells();
        checkDoorListIsCachedBetweenChanges();
    }

    private static void checkUltrasequencerMarkDirtyIgnoresNull() {
        new UltrasequencerModel().markDirty(null);
    }

    private static void checkSecretItemNamesMatchWholeTrap() {
        if (!SecretRouteSession.isDungeonSecretItem("Trap") || !SecretRouteSession.isDungeonSecretItem("Healing VIII Splash Potion")) {
            throw new AssertionError("L-28: Trap and substring-matched secret items must still count");
        }
        if (SecretRouteSession.isDungeonSecretItem("Trapper Map") || SecretRouteSession.isDungeonSecretItem("Strapped Belt")) {
            throw new AssertionError("L-28: an item that merely contains 'Trap' must not count as a secret item");
        }
    }

    private static void checkPestSpawnNormalizesNames() {
        PestSpawnChatParser.Spawn none = PestSpawnChatParser.Spawn.of(-2, null, true);
        if (!none.plotNames().isEmpty() || none.knownAmount() != 0 || !none.whileOffline()) {
            throw new AssertionError("L-30: a null plot list must become empty and a negative amount must clamp to 0");
        }
        if (!PestSpawnChatParser.Spawn.of(2, List.of("East"), false).equals(PestSpawnChatParser.Spawn.of(2, List.of("East"), false))) {
            throw new AssertionError("L-30: spawn values must compare by value");
        }
    }

    private static void checkDojoGridCenterFollowsCells() {
        DojoGrid grid = new DojoGrid();
        grid.add(0, 0);
        double[] first = grid.center();
        grid.add(2, 0);
        double[] second = grid.center();
        if (first[0] != 0.5 || second[0] != 1.5 || second[1] != 0.5) {
            throw new AssertionError("L-113: the cached center must be recomputed after the cells change");
        }
        grid.remove(2, 0);
        if (grid.center()[0] != 0.5) {
            throw new AssertionError("L-113: the cached center must be recomputed after a cell is removed");
        }
    }

    private static void checkDoorListIsCachedBetweenChanges() {
        if (DungeonDoorTracker.doors() != DungeonDoorTracker.doors()) {
            throw new AssertionError("L-97: the composed door list must be reused until the snapshot changes");
        }
    }

    private static void checkUpdateCheckerPreReleaseOrdering() {
        if (!UpdateChecker.isNewer("1.4.0", "1.4.0-rc1")) {
            throw new AssertionError("Q-15/L-78: final release 1.4.0 must be newer than 1.4.0-rc1");
        }
        if (UpdateChecker.isNewer("1.4.0-rc1", "1.4.0")) {
            throw new AssertionError("Q-15/L-78: pre-release 1.4.0-rc1 must not be newer than 1.4.0");
        }
        if (UpdateChecker.isNewer("1.4.0", "1.4.0")) {
            throw new AssertionError("Q-15/L-78: equal versions must not be newer");
        }
    }

    private static void checkOrderedWaypointRelativeForSmallCounts() {
        if (OrderedWaypointRules.relative(0, 0, 1) != OrderedWaypointRules.CURRENT) {
            throw new AssertionError("L-75: single waypoint must classify as CURRENT");
        }
        if (OrderedWaypointRules.relative(0, 0, 2) != OrderedWaypointRules.CURRENT) {
            throw new AssertionError("L-75: index 0 of 2 must classify as CURRENT");
        }
        if (OrderedWaypointRules.relative(1, 0, 2) != OrderedWaypointRules.NEXT) {
            throw new AssertionError("L-75: index 1 of 2 must classify as NEXT");
        }
    }

    private static void checkChatWaypointParserCaseInsensitiveChannel() {
        ChatWaypointParser.Parsed party = ChatWaypointParser.parse("PARTY > [MVP+] Player: x: 10, y: 70, z: -20");
        if (party == null || party.getChannel() != ChatWaypointParser.Channel.PARTY) {
            throw new AssertionError("L-77: uppercase PARTY > must classify as PARTY");
        }
        ChatWaypointParser.Parsed guild = ChatWaypointParser.parse("guild > Player: x: 1, y: 64, z: 2");
        if (guild == null || guild.getChannel() != ChatWaypointParser.Channel.GUILD) {
            throw new AssertionError("L-77: lowercase guild > must classify as GUILD");
        }
    }

    private static void checkFishingHookCountdownEscapedDot() {
        if (!FishingHookRules.isHookText("2.4")) {
            throw new AssertionError("L-31: 2.4 must be recognized as hook countdown");
        }
        if (FishingHookRules.isHookText("2x4") || FishingHookRules.isHookText("1:5")) {
            throw new AssertionError("L-31: non-dot separator must not match hook countdown");
        }
    }

    private static void checkSeaCreatureSeenSetEvictsOldest() {
        SeaCreatureRules.SeenSet set = new SeaCreatureRules.SeenSet(1_000_000_000L);
        for (int i = 0; i < 600; i++) {
            set.firstSight(i, 100L + i);
        }
        if (set.firstSight(599, 700L)) {
            throw new AssertionError("L-32: most recently seen id must remain deduplicated");
        }
    }

    private static void checkCritterLootShareSparklingPrefixOnly() {
        CritterEvent event = CritterChatParser.parse("LOOT SHARE! You caught a Foxtrot from SPARKLING!");
        if (event != null && event.getSparkling()) {
            throw new AssertionError("L-40: SPARKLING in catcher name must not mark catch as sparkling");
        }
    }

    private static void checkCroesusPreviewWithLeadingBlankLine() {
        List<String> lore = List.of("", "Contents", "Recombobulator 3000", "", "Cost", "5,000,000 Coins");
        CroesusRules.ChestResult result = CroesusRules.previewChest(
            10,
            "Bedrock Chest",
            lore,
            Map.of("RECOMBOBULATOR_3000", 8_000_000.0),
            true
        );
        if (result == null) {
            throw new AssertionError("L-20: previewChest must handle a blank line before Contents");
        }
    }

    private static void checkHudExpiryClockReadOnlyIsIdle() {
        HudExpiry.Clock clock = new HudExpiry.Clock();
        clock.idle("panel", true, "sig", 0L);
        if (clock.isIdle("panel", 1_000L)) {
            throw new AssertionError("L-39: panel must not be idle immediately");
        }
        if (!clock.isIdle("panel", HudExpiry.IDLE_NANOS + 1L)) {
            throw new AssertionError("L-39: panel must report idle after IDLE_NANOS");
        }
    }

    private static void checkSearchCalculatorFormat() {
        if (!"1,234.5".equals(SearchCalculator.format(1234.5))) {
            throw new AssertionError("L-110: SearchCalculator.format must preserve #,##0.## output");
        }
    }
}
