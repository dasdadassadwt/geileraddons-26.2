package geiler.addons.client.module.impl;

import geiler.addons.client.dungeon.DungeonFloor;
import geiler.addons.client.dungeon.helpers.DungeonBloodCampTrackerChecks;
import geiler.addons.client.dungeon.helpers.DungeonMaskProcTimers;
import geiler.addons.client.dungeon.helpers.DungeonSplitTracker;
import geiler.addons.client.hud.TitleAlertStackChecks;
import geiler.addons.client.module.BooleanSetting;
import java.util.List;

/** Focused offline checks for HUD row construction, countdowns, and feature state boundaries. */
public final class HudFeatureChecks {
	private HudFeatureChecks() { }

	public static void run() {
		checkRunSplitRows();
		DungeonBloodCampTrackerChecks.run();
		checkInvincibilityCountdowns();
		TitleAlertStackChecks.run();
		checkHudBackgroundToggles();
	}

	private static void checkHudBackgroundToggles() {
		for (geiler.addons.client.module.Module module : List.of(CarnivalModule.INSTANCE,
				ShardFusionModule.INSTANCE,
				SecretRoutesModule.INSTANCE, VisitorShoppingListModule.INSTANCE)) {
			requireToggle(module, "Background", true);
		}
		// The Bazaar panel uses the profit tracker look, which has no background.
		requireToggle(BazaarModule.INSTANCE, "Background", false);
		requireToggle(CrystalHollowsHelperModule.INSTANCE, "Map Background", true);
		requireToggle(TabWidgetModule.INSTANCE, "Background", false);
	}

	private static void requireToggle(geiler.addons.client.module.Module module, String name, boolean byDefault) {
		BooleanSetting toggle = module.groups().stream().flatMap(group -> group.settings().stream())
			.filter(setting -> setting instanceof BooleanSetting && setting.name().equals(name))
			.map(setting -> (BooleanSetting) setting).findFirst()
			.orElseThrow(() -> new AssertionError(module.name() + " has a " + name + " toggle"));
		boolean saved = toggle.rawValue();
		toggle.reset();
		require(toggle.rawValue() == byDefault, module.name() + " " + name + " defaults to " + byDefault);
		toggle.setValue(saved);
	}

	private static void checkRunSplitRows() {
		DungeonRunSplitsModule module = DungeonRunSplitsModule.INSTANCE;
		boolean oldSplits = DungeonRunSplitsModule.showSplits.value();
		boolean oldCurrent = DungeonRunSplitsModule.showCurrentSplit.value();
		boolean[] oldColumns = savedColumns();
		boolean oldTickTime = DungeonRunSplitsModule.showTickTime.value();
		boolean oldRealTime = DungeonRunSplitsModule.showRealTime.value();
		boolean oldPbPace = DungeonRunSplitsModule.showPbPace.value();
		boolean oldCountValue = DungeonRunSplitsModule.showCountValue.value();
		String oldCountSource = DungeonRunSplitsModule.countSource.value();
		try {
			DungeonRunSplitsModule.showSplits.setValue(true);
			DungeonRunSplitsModule.showCurrentSplit.setValue(true);
			setColumns(false, true, false);
			DungeonRunSplitsModule.showTickTime.setValue(false);
			DungeonRunSplitsModule.showRealTime.setValue(false);
			DungeonRunSplitsModule.showPbPace.setValue(true);
			DungeonRunSplitsModule.showCountValue.setValue(true);
			DungeonRunSplitsModule.countSource.setValue("SERVER_PING_PACKETS");
			require(module.groups().stream().flatMap(group -> group.settings().stream()).noneMatch(setting ->
				setting == DungeonRunSplitsModule.showTickTime || setting == DungeonRunSplitsModule.showRealTime
					|| setting == DungeonRunSplitsModule.showPbPace || setting == DungeonRunSplitsModule.showCountValue
					|| setting == DungeonRunSplitsModule.countSource),
				"legacy completion-summary controls are hidden from split settings");
			require(DungeonRunSplitsModule.showServerTicks.name().equals("Show Server Ticks")
				&& DungeonRunSplitsModule.showLocalPb.name().equals("Show Local PB")
				&& DungeonRunSplitsModule.showTimeLost.name().equals("Show Time Lost"),
				"each extra column has its own toggle");
			setColumns(false, true, false);
			var preview = module.buildRows(true);
			require(preview.size() == 13 && preview.get(0).label().equals("Blood")
				&& preview.get(preview.size() - 1).label().equals("Run"),
				"the Run Splits preview keeps the complete ordered sample");
			require(preview.get(0).primaryValue().equals("13.08s")
				&& preview.get(0).extras().size() == 1 && preview.get(0).extras().getFirst().text().equals("[12.55s]"),
				"the preview always shows real time first and the local PB second");
			require(preview.get(0).labelColor() == 0xFFFF5555
				&& preview.get(0).primaryColor() == 0xFF55FF55
				&& preview.get(0).extras().getFirst().bracketColor() == 0xFFFFAA00
				&& preview.get(0).extras().getFirst().textColor() == 0xFFFFD27F,
				"the preview keeps split and real-time colors; the PB has orange brackets and light-orange text");
			setColumns(true, true, true);
			var all = module.buildRows(true).get(0).extras();
			require(all.size() == 3 && all.get(0).text().equals("[12.55s]") && all.get(0).bracketColor() == 0xFFAAAAAA
				&& all.get(0).textColor() == 0xFFFFFFFF
				&& all.get(1).text().equals("[12.55s]") && all.get(1).bracketColor() == 0xFFFFAA00
				&& all.get(2).text().equals("+0.50s") && all.get(2).bracketColor() == null
				&& all.get(2).textColor() == 0xFFFF5555,
				"all three extras show at once, in the order Server Ticks, Local PB, Time Lost, with their own colors");
			setColumns(false, true, false);

			module.publishSplitRows(DungeonFloor.F7, List.of(
				new DungeonSplitTracker.Split("BLOOD", "Blood", 1_000_000_000L, 200, 0, 20, true),
				new DungeonSplitTracker.Split("CAMP", "Camp", 1_211_000_000L, 0, 0, 24, true),
				new DungeonSplitTracker.Split("PORTAL", "Portal", 1_272_000_000L, 1, 0, 24, true),
				new DungeonSplitTracker.Split("MAXOR", "Maxor", 2_012_000_000L, 40, 0, 40, true),
				new DungeonSplitTracker.Split("STORM", "Storm", 2_061_000_000L, 40, 0, 40, true)));

			setColumns(true, false, false);
			var live = module.buildRows(false);
			var blood = live.stream().filter(row -> row.label().equals("Blood")).findFirst().orElseThrow();
			require(blood.primaryValue().equals("1.00s") && blood.extras().getFirst().text().equals("[1.00s]"),
				"the primary remains real time while 20 server ticks estimate one second despite 200 client ticks");
			var portalEstimate = live.stream().filter(row -> row.label().equals("Portal")).findFirst().orElseThrow();
			require(portalEstimate.primaryValue().equals("1.27s")
				&& portalEstimate.extras().getFirst().text().equals("[1.20s]")
				&& portalEstimate.extras().getFirst().bracketColor() == 0xFFAAAAAA
				&& portalEstimate.extras().getFirst().textColor() == 0xFFFFFFFF,
				"the server-tick estimate is displayed as 50 ms multiples and remains secondary to real time");
			var lostExample = new DungeonSplitTracker.Split("RUN", "Run", 1_200_000_000L,
				0L, 0L, 20L, true);
			require(DungeonRunSplitsModule.serverTickEstimateNanos(20L) == 1_000_000_000L
				&& DungeonRunSplitsModule.formatTimeLost(lostExample).equals("+0.20s")
				&& DungeonRunSplitsModule.timeLostNanos(1_249_000_000L, 20L) == 200_000_000L
				&& DungeonRunSplitsModule.timeLostNanos(900_000_000L, 20L) == 0L,
				"1.20 seconds with 20 server ticks shows +0.20s, floors partial ticks, and clamps negative loss");
			require(live.stream().noneMatch(row -> row.primaryValue().contains("client tick")
				|| row.primaryValue().contains("ping") || row.primaryValue().contains("PB pace")),
				"the real-time column contains no raw ticks, ping counts, or PB-pace details");

			setColumns(false, false, true);
			live = module.buildRows(false);
			var subTickLoss = live.stream().filter(row -> row.label().equals("Camp")).findFirst().orElseThrow();
			var wholeTickLoss = live.stream().filter(row -> row.label().equals("Portal")).findFirst().orElseThrow();
			require(subTickLoss.extras().getFirst().text().equals("+0.00s")
				&& wholeTickLoss.extras().getFirst().text().equals("+0.05s")
				&& wholeTickLoss.primaryValue().equals("1.27s")
				&& subTickLoss.extras().getFirst().textColor() == 0xFFFF5555,
				"time lost is floored to full 50 ms ticks and remains red");

			setColumns(false, false, false);
			live = module.buildRows(false);
			require(live.stream().allMatch(row -> row.extras().isEmpty())
				&& live.stream().filter(row -> row.label().equals("Blood")).findFirst().orElseThrow()
					.primaryValue().equals("1.00s"),
				"every extra column off still shows real time");
		} finally {
			module.clearSnapshots();
			DungeonRunSplitsModule.showSplits.setValue(oldSplits);
			DungeonRunSplitsModule.showCurrentSplit.setValue(oldCurrent);
			setColumns(oldColumns);
			DungeonRunSplitsModule.showTickTime.setValue(oldTickTime);
			DungeonRunSplitsModule.showRealTime.setValue(oldRealTime);
			DungeonRunSplitsModule.showPbPace.setValue(oldPbPace);
			DungeonRunSplitsModule.showCountValue.setValue(oldCountValue);
			DungeonRunSplitsModule.countSource.setValue(oldCountSource);
		}
	}

	private static void checkInvincibilityCountdowns() {
		DungeonMaskProcTimers timers = new DungeonMaskProcTimers();
		require(timers.observeChat("Second Wind Activated! Your Spirit Mask saved your life!", false, null) == null
			&& timers.reading(DungeonMaskProcTimers.Proc.SPIRIT).activeTicks() == 0,
			"invincibility timers ignore proc-like chat outside a dungeon");
		require(timers.observeChat("Second Wind Activated! Your Spirit Mask saved your life!", true, null)
			== DungeonMaskProcTimers.Proc.SPIRIT,
			"Spirit Mask proc starts from its stable server chat signal");
		var spirit = timers.reading(DungeonMaskProcTimers.Proc.SPIRIT);
		require(spirit.activeTicks() == 60 && spirit.cooldownTicks() == 600
			&& DungeonInvincibilityTimerModule.timerText(spirit, true).equals("3.0s active"),
			"Spirit Mask has the expected active and cooldown durations and HUD text");
		timers.tick(false);
		require(timers.reading(DungeonMaskProcTimers.Proc.SPIRIT).activeTicks() == 60,
			"proc countdowns pause when the client is outside the dungeon");
		timers.tick(true);
		for (int tick = 0; tick < 59; tick++) timers.tick(true);
		var cooldown = timers.reading(DungeonMaskProcTimers.Proc.SPIRIT);
		require(cooldown.activeTicks() == 0 && cooldown.cooldownTicks() == 540
			&& DungeonInvincibilityTimerModule.timerText(cooldown, true).equals("27.0s cooldown")
			&& DungeonInvincibilityTimerModule.timerText(cooldown, false) == null,
			"active time transitions to a configurable cooldown display");
		require(timers.observeChat("Your Bonzo's Mask saved your life!", true, 12)
			== DungeonMaskProcTimers.Proc.BONZO
			&& timers.reading(DungeonMaskProcTimers.Proc.BONZO).cooldownTicks() == 240,
			"an observed Bonzo lore override controls its cooldown length");
		require(timers.observeChat("Your Phoenix Pet saved you from certain death!", true, null)
			== DungeonMaskProcTimers.Proc.PHOENIX
			&& timers.reading(DungeonMaskProcTimers.Proc.PHOENIX).activeTicks() == 80,
			"Phoenix proc uses its observed source signal and configured active duration");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static boolean[] savedColumns() {
		return new boolean[] {DungeonRunSplitsModule.showServerTicks.value(), DungeonRunSplitsModule.showLocalPb.value(),
			DungeonRunSplitsModule.showTimeLost.value()};
	}

	private static void setColumns(boolean... on) {
		DungeonRunSplitsModule.showServerTicks.setValue(on[0]);
		DungeonRunSplitsModule.showLocalPb.setValue(on[1]);
		DungeonRunSplitsModule.showTimeLost.setValue(on[2]);
	}}
